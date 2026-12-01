package com.example.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.ui.theme.OmegaColors
import com.example.ui.theme.omegaGlassCard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.security.KeyFactory
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.RSAPublicKeySpec
import java.math.BigInteger
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Foreground-only, explicit coding prompts. No terminal, device tools, repo writes or voice hooks. */
internal class ChatGptCodingClient(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("jarvis_chatgpt_connection", Context.MODE_PRIVATE)
    private val alias = "jarvis_chatgpt_session_v1"
    private val auth = "https://auth.openai.com"
    private val resource = "https://api.openai.com/v1"
    private val permission = "chatgpt.tokens.use.direct"
    private val http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS).callTimeout(100, TimeUnit.SECONDS).build()
    private val lock = sessionLock

    companion object {
        private val sessionLock = kotlinx.coroutines.sync.Mutex()
        private val cooldownUntil = mutableMapOf<String, Long>()
    }
    data class Model(val id: String, val title: String)
    private fun random() = encode(ByteArray(32).also { SecureRandom().nextBytes(it) })
    private fun encode(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
    private fun decode(s: String) = Base64.decode(s, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return (store.getKey(alias, null) as? SecretKey) ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }
    private fun read(): JSONObject? {
        val stored = prefs.getString("session", null) ?: return null
        return try {
            val parts = stored.split('.', limit = 2)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, decode(parts[0])))
            JSONObject(String(cipher.doFinal(decode(parts[1])), Charsets.UTF_8))
        } catch (_: Exception) { throw IOException("Saved account cannot be decrypted; sign out and reconnect.") }
    }
    private fun save(value: JSONObject) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val stored = encode(cipher.iv) + "." + encode(cipher.doFinal(value.toString().toByteArray(Charsets.UTF_8)))
        if (!prefs.edit().putString("session", stored).commit()) throw IOException("Secure session storage failed")
    }
    private fun allowed(s: JSONObject) = permission in s.optString("scope").split(' ')
    private fun now() = System.currentTimeMillis() / 1000L
    private fun getJson(req: Request): JSONObject = http.newCall(req).execute().use { response ->
        if (!response.isSuccessful) throw IOException("ChatGPT HTTP ${response.code}")
        val source = response.body?.source() ?: throw IOException("Empty ChatGPT response")
        val buffer = okio.Buffer()
        while (true) {
            val n = source.read(buffer, 8192)
            if (n < 0) break
            if (buffer.size > 2_000_000L) throw IOException("ChatGPT response exceeds limit")
        }
        JSONObject(buffer.readUtf8())
    }
    private fun get(url: String) = getJson(Request.Builder().url(url).build())
    private fun token(form: FormBody) = getJson(Request.Builder().url("$auth/api/accounts/oauth/token").post(form).build())
    private fun discovery() = get("$auth/.well-known/openid-configuration")
    private fun authEndpoint(value: String): String {
        val u = Uri.parse(value)
        require(u.scheme == "https" && u.host == "auth.openai.com" && u.userInfo == null && u.port in listOf(-1, 443))
        return value
    }
    private fun verifyId(jwt: String, client: String, nonce: String): JSONObject {
        val parts = jwt.split('.')
        require(parts.size == 3)
        val h = JSONObject(String(decode(parts[0]), Charsets.UTF_8))
        require(h.optString("alg") == "RS256")
        val jwks = get(authEndpoint(discovery().getString("jwks_uri"))).getJSONArray("keys")
        val jwk = (0 until jwks.length()).map { jwks.getJSONObject(it) }.singleOrNull {
            it.optString("kid") == h.optString("kid") && it.optString("kty") == "RSA"
        } ?: throw IOException("Unknown ID token signing key")
        val publicKey = KeyFactory.getInstance("RSA").generatePublic(RSAPublicKeySpec(
            BigInteger(1, decode(jwk.getString("n"))), BigInteger(1, decode(jwk.getString("e")))))
        require(Signature.getInstance("SHA256withRSA").run {
            initVerify(publicKey); update((parts[0] + "." + parts[1]).toByteArray(Charsets.US_ASCII)); verify(decode(parts[2]))
        })
        val claims = JSONObject(String(decode(parts[1]), Charsets.UTF_8))
        val aud = claims.opt("aud")
        val validAudience = aud == client || (aud is org.json.JSONArray && aud.length() == 1 && aud.optString(0) == client)
        require(claims.optString("iss") == auth && validAudience && claims.optLong("exp") > now() &&
            claims.optString("nonce") == nonce && claims.optString("sub").isNotBlank())
        return claims
    }
    private fun session(old: JSONObject?, t: JSONObject, client: String, identity: JSONObject? = null): JSONObject {
        val scopes = t.optString("scope", old?.optString("scope").orEmpty())
        val access = t.getString("access_token")
        require(access.isNotBlank() && t.optString("token_type").equals("Bearer", true))
        val refresh = t.optString("refresh_token")
        if ("offline_access" in scopes.split(' ')) require(refresh.isNotBlank())
        return JSONObject().put("client", client).put("sub", identity?.getString("sub") ?: old!!.getString("sub"))
            .put("email", identity?.optString("email") ?: old?.optString("email").orEmpty())
            .put("access", access).put("refresh", refresh).put("scope", scopes)
            .put("id", if (identity != null) t.getString("id_token") else old?.optString("id").orEmpty())
            .put("expires", now() + t.getLong("expires_in").coerceIn(1L, 3600L))
    }
    suspend fun status(): String = locked {
        val s = read() ?: return@locked "Not connected"
        if (s.optString("access").isBlank()) "Signed out" else if (!allowed(s)) "Signed in; plan use not granted"
        else if (s.optLong("expires") <= now()) "Session renewal needed" else "Connected: ${s.optString("email").ifBlank { "ChatGPT" }}"
    }
    private suspend fun <T> locked(block: suspend () -> T): T = withContext(Dispatchers.IO) {
        lock.lock()
        try { block() } finally { lock.unlock() }
    }
    suspend fun signIn() = locked {
        val old = read()
        val client = old?.optString("client").orEmpty().ifBlank { "dynamic_agent_client" }
        val host = prefs.getString("host", null) ?: UUID.randomUUID().toString().also {
            if (!prefs.edit().putString("host", it).commit()) throw IOException("Host storage failed")
        }
        val state = random(); val nonce = random(); val verifier = random()
        ServerSocket().use { server ->
            server.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0))
            server.soTimeout = 1000
            val redirect = "http://127.0.0.1:${server.localPort}/auth/callback"
            val url = Uri.parse("$auth/api/accounts/authorize").buildUpon()
                .appendQueryParameter("client_id", client).appendQueryParameter("ext_agent_host_id", host)
                .appendQueryParameter("response_type", "code").appendQueryParameter("redirect_uri", redirect)
                .appendQueryParameter("scope", "openid profile email offline_access resource.invoke $permission")
                .appendQueryParameter("resource", resource).appendQueryParameter("state", state)
                .appendQueryParameter("nonce", nonce).appendQueryParameter("code_challenge_method", "S256")
                .appendQueryParameter("code_challenge", encode(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))))
            if (client == "dynamic_agent_client") url.appendQueryParameter("agent_name_hint", "JARVIS INFINITY")
            else {
                old?.optString("id")?.takeIf { it.isNotBlank() }?.let { url.appendQueryParameter("id_token_hint", it) }
                old?.optString("email")?.takeIf { it.isNotBlank() }?.let { url.appendQueryParameter("login_hint", it) }
            }
            withContext(Dispatchers.Main) { app.startActivity(Intent(Intent.ACTION_VIEW, url.build()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            val deadline = android.os.SystemClock.elapsedRealtime() + 180_000L
            var callback: Uri? = null
            while (callback == null && android.os.SystemClock.elapsedRealtime() < deadline) {
                kotlin.coroutines.coroutineContext.ensureActive()
                val socket = try { server.accept() } catch (_: SocketTimeoutException) { continue }
                socket.use { conn ->
                    conn.soTimeout = 3000
                    // Limit the first HTTP line; don't log or store the callback URL.
                    val line = StringBuilder()
                    try {
                        val input = conn.getInputStream()
                        while (line.length < 16_384) { val ch = input.read(); if (ch < 0 || ch == 10) break; if (ch != 13) line.append(ch.toChar()) }
                        val target = line.toString().split(' ').let { if (it.size == 3 && it[0] == "GET") it[1] else "" }
                        val parsed = if (target.startsWith("/auth/callback?")) Uri.parse("http://127.0.0.1$target") else null
                        if (parsed?.path == "/auth/callback" && parsed.getQueryParameter("state") == state) callback = parsed
                        val message = if (callback != null) "Return to JARVIS to see the result." else "Invalid callback."
                        val body = message.toByteArray(Charsets.UTF_8)
                        conn.getOutputStream().apply {
                            write(("HTTP/1.1 " + (if (callback != null) "200 OK" else "400 Bad Request") + "\r\nContent-Type: text/plain\r\nCache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nConnection: close\r\nContent-Length: ${body.size}\r\n\r\n").toByteArray(Charsets.US_ASCII)); write(body); flush()
                        }
                    } catch (_: IOException) { /* Ignore unrelated local connections. */ }
                }
            }
            val cb = callback ?: throw IOException("Sign-in timed out")
            if (cb.getQueryParameter("error") != null) throw IOException("ChatGPT authorization not granted")
            val issued = cb.getQueryParameter("client_id") ?: client
            require(issued.startsWith("oaiapp_") && (client == "dynamic_agent_client" || client == issued))
            val code = cb.getQueryParameter("code")?.takeIf { it.isNotBlank() } ?: throw IOException("Missing authorization code")
            val t = token(FormBody.Builder().add("grant_type", "authorization_code").add("client_id", issued)
                .add("code", code).add("code_verifier", verifier).add("redirect_uri", redirect).add("resource", resource).build())
            val identity = verifyId(t.getString("id_token"), issued, nonce)
            if (old != null && old.optString("sub") != identity.getString("sub")) throw IOException("Account mismatch; existing session unchanged")
            kotlin.coroutines.coroutineContext.ensureActive()
            save(session(old, t, issued, identity))
        }
    }
    private fun access(): String {
        val s = read() ?: throw IOException("Connect ChatGPT first")
        if (!allowed(s) || s.optString("access").isBlank()) throw IOException("ChatGPT plan use is not enabled")
        if (s.optLong("expires") > now() + 60) return s.getString("access")
        val refresh = s.optString("refresh").takeIf { it.isNotBlank() } ?: throw IOException("Reconnect ChatGPT")
        val t = token(FormBody.Builder().add("grant_type", "refresh_token").add("client_id", s.getString("client"))
            .add("refresh_token", refresh).add("resource", resource).build())
        val next = session(s, t, s.getString("client")); save(next)
        if (!allowed(next)) throw IOException("ChatGPT plan permission removed")
        return next.getString("access")
    }
    suspend fun signOut(): Boolean = locked {
        val s = try { read() } catch (_: Exception) { null }
        val refresh = s?.optString("refresh").orEmpty()
        var revoked = refresh.isBlank() && s != null
        if (refresh.isNotBlank() && s != null) {
            try {
                val url = authEndpoint(discovery().getString("revocation_endpoint"))
                revoked = http.newCall(Request.Builder().url(url).post(FormBody.Builder().add("token", refresh)
                    .add("token_type_hint", "refresh_token").add("client_id", s.getString("client")).build()).build()).execute().use { it.isSuccessful }
            } catch (_: Exception) { revoked = false }
        }
        if (s != null) { listOf("access", "refresh", "id", "scope", "expires").forEach { s.remove(it) }; save(s) }
        else if (!prefs.edit().remove("session").commit()) throw IOException("Unable to clear local session")
        revoked
    }
    suspend fun models(): List<Model> = locked {
        val arr = getJson(Request.Builder().url("$resource/models").header("Authorization", "Bearer ${access()}").build()).getJSONArray("models")
        (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.filter { it.optString("visibility") == "list" }
            .map { Model(it.optString("slug"), it.optString("display_name")) }.filter { it.id.isNotBlank() }.distinctBy { it.id }
    }
    suspend fun code(model: String, prompt: String, onPartial: suspend (String) -> Unit): String = locked {
        require(model.isNotBlank() && prompt.isNotBlank() && prompt.length <= 24_000)
        if ((cooldownUntil[model] ?: 0L) > android.os.SystemClock.elapsedRealtime()) throw IOException("ChatGPT HTTP 429 (model cooling down)")
        val payload = JSONObject().put("model", model).put("store", false).put("stream", true)
            .put("input", org.json.JSONArray().put(JSONObject().put("role", "user")
                .put("content", "Provide coding assistance, code, explanations and tests only. Do not claim to have run tests or edited files.\n\n$prompt")))
        val request = Request.Builder().url("$resource/responses").header("Authorization", "Bearer ${access()}")
            .post(payload.toString().toRequestBody("application/json".toMediaType())).build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                if (response.code == 429) cooldownUntil[model] = android.os.SystemClock.elapsedRealtime() + 60_000L
                throw IOException("ChatGPT HTTP ${response.code}")
            }
            val source = response.body?.source() ?: throw IOException("No response stream")
            val out = StringBuilder(); var complete = false; var lastUpdate = 0L
            while (!source.exhausted()) {
                kotlin.coroutines.coroutineContext.ensureActive()
                val line = source.readUtf8LineStrict(256_000)
                if (!line.startsWith("data:")) continue
                val data = line.removePrefix("data:").trim()
                if (data.isEmpty() || data == "[DONE]") continue
                val event = JSONObject(data)
                when (event.optString("type")) {
                    "response.output_text.delta" -> {
                        out.append(event.optString("delta"))
                        if (out.length > 150_000) throw IOException("Output limit reached")
                        val tick = android.os.SystemClock.elapsedRealtime()
                        if (tick - lastUpdate >= 100L) { lastUpdate = tick; onPartial(out.toString()) }
                    }
                    "response.completed" -> { complete = true; break }
                    "response.failed", "response.incomplete", "error" -> throw IOException("ChatGPT response failed or incomplete")
                }
            }
            if (!complete || out.isBlank()) throw IOException("ChatGPT response did not complete")
            out.toString()
        }
    }
}

@Composable
internal fun ChatGptCodingPanel(viewModel: PanduViewModel) {
    val context = LocalContext.current
    val client = remember(context.applicationContext) { ChatGptCodingClient(context) }
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("Checking account…") }
    var busy by remember { mutableStateOf(false) }
    var models by remember { mutableStateOf(emptyList<ChatGptCodingClient.Model>()) }
    var selected by remember { mutableStateOf("") }
    var prompt by remember { mutableStateOf("") }
    var output by remember { mutableStateOf("") }
    var notice by remember { mutableStateOf("") }
    var fallback by remember { mutableStateOf(false) }
    fun perform(action: suspend () -> Unit) {
        if (busy) return
        busy = true; notice = ""
        scope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { notice = if (e is IOException && e.message.orEmpty().startsWith("ChatGPT HTTP ")) e.message.orEmpty() else "Operation unsuccessful. Reconnect or retry." }
            finally { busy = false }
        }
    }
    suspend fun loadModels() {
        models = emptyList(); selected = ""
        models = client.models(); selected = models.firstOrNull { it.id.contains("gpt-6.2") }?.id ?: models.firstOrNull()?.id.orEmpty()
        if (models.isEmpty()) notice = "No eligible models returned by ChatGPT."
    }
    LaunchedEffect(client) { try { status = client.status() } catch (e: CancellationException) { throw e } catch (_: Exception) { status = "Reconnect required" } }
    Column(Modifier.fillMaxWidth().omegaGlassCard(16.dp).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("ChatGPT Coding", color = OmegaColors.IceWhite)
        Text(status, color = OmegaColors.NeonCyan)
        Text("Your ChatGPT plan must authorize usage. Prompts are sent only when you request code. No automatic file changes or shell execution.", color = OmegaColors.MutedSlate)
        Button(enabled = !busy, onClick = { perform { client.signIn(); status = client.status(); loadModels() } }) { Text("Continue with ChatGPT") }
        OutlinedButton(enabled = !busy, onClick = { perform { status = client.status(); loadModels() } }) { Text("Refresh models") }
        OutlinedButton(enabled = !busy, onClick = { perform { val revoked = client.signOut(); status = client.status(); models = emptyList(); selected = ""; output = ""; if (!revoked) notice = "Local sign-out complete; remote revocation not confirmed. Disconnect in ChatGPT Settings." } }) { Text("Sign out") }
        models.forEach { model ->
            OutlinedButton(enabled = !busy, onClick = { selected = model.id }, modifier = Modifier.fillMaxWidth()) { Text((if (selected == model.id) "✓ " else "") + model.title.ifBlank { model.id }) }
        }
        OutlinedTextField(enabled = !busy, value = prompt, onValueChange = { prompt = it.take(24_000) }, modifier = Modifier.fillMaxWidth(), label = { Text("Coding request") }, minLines = 3)
        androidx.compose.material3.Switch(checked = fallback, onCheckedChange = { fallback = it }, enabled = !busy)
        Text("Allow automatic Gemini fallback on ChatGPT failure (sends this prompt to Gemini).", color = OmegaColors.MutedSlate)
        Button(enabled = !busy && prompt.isNotBlank() && (selected.isNotBlank() || fallback), onClick = { perform {
            output = ""
            try { if (selected.isBlank()) throw IOException("Select a ChatGPT model first"); output = client.code(selected, prompt) { partial -> withContext(Dispatchers.Main) { output = partial } }; notice = "ChatGPT completed" }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { output = ""; if (!fallback) throw e; output = viewModel.codingFallback(prompt); notice = "Gemini fallback completed" }
        } }) { Text(if (busy) "Working…" else "Generate code") }
        if (notice.isNotBlank()) Text(notice, color = OmegaColors.NeonCyan)
        OutlinedButton(onClick = { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://chatgpt.com/#settings/Usage"))) } }) { Text("Manage ChatGPT usage") }
        if (output.isNotBlank()) SelectionContainer { Text(output, color = OmegaColors.IceWhite) }
    }
}
