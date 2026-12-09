package com.example.data

import android.content.Context
import com.example.ai.CodingProvider
import com.example.ai.CodingProviderCatalog
import com.example.ai.CodingProviderPolicy
import com.example.ai.awaitParsed
import com.example.ai.boundedJsonText
import kotlinx.coroutines.CancellationException
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit
import com.example.security.KeystoreCryptoManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

enum class CodingCredentialStatus(val label: String) {
    UNVERIFIED("Not verified"),
    VERIFIED("Connection verified"),
    INVALID_AUTH("Invalid key"),
    RATE_LIMITED("Rate limited"),
    UNREACHABLE("Unreachable");

    companion object {
        fun fromStored(raw: String?): CodingCredentialStatus =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: UNVERIFIED
    }
}

data class CodingCredential(
    val provider: CodingProvider,
    val apiKey: String = "",
    val enabled: Boolean = true,
    val status: CodingCredentialStatus = CodingCredentialStatus.UNVERIFIED,
    val lastHttpCode: Int = 0,
    val lastLatencyMs: Long = 0L,
    val lastDetail: String = ""
) {
    fun maskedKey(): String = CodingProviderPolicy.maskedKey(apiKey)
}

/**
 * Compact, Keystore-encrypted credentials for the free coding network.
 *
 * Documented automated providers may have required or optional key slots. Gemini conversation
 * credentials stay in [ApiSlotManager]; no key is ever written in plaintext,
 * logged, embedded in BuildConfig, or sent to a model prompt.
 */
class CodingKeyStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _credentials = MutableStateFlow(load())
    val credentials: StateFlow<List<CodingCredential>> = _credentials.asStateFlow()

    fun credentialFor(slug: String): CodingCredential? = _credentials.value.firstOrNull { it.provider.slug == slug }

    @Synchronized fun saveKey(slug: String, rawKey: String): Result<Unit> = runCatching {
        val provider = CodingProviderCatalog.bySlug(slug)
            ?: error("Unknown provider")
        require(provider.supportsKeySlot) { "Provider does not use a key slot" }
        val key = rawKey.trim()
        CodingProviderPolicy.validateKey(key)?.let { error(it) }
        val encrypted = KeystoreCryptoManager.encrypt(key)
        check(encrypted.startsWith("ENC1:")) { "Secure storage unavailable" }
        val existing = _credentials.value.firstOrNull { it.provider.slug == slug }
        upsert(
            CodingCredential(
                provider = provider,
                apiKey = key,
                enabled = existing?.enabled ?: true,
                status = CodingCredentialStatus.UNVERIFIED,
                lastDetail = "Saved • not yet verified"
            ),
            encrypted
        )
    }

    @Synchronized fun removeKey(slug: String) {
        val next = _credentials.value.filterNot { it.provider.slug == slug }
        persist(next)
    }

    @Synchronized fun setEnabled(slug: String, enabled: Boolean) {
        val next = _credentials.value.map { if (it.provider.slug == slug) it.copy(enabled = enabled) else it }
        persist(next)
    }

    /** Record a real probe/build outcome; never upgrades an unverified slot to VERIFIED by assumption. */
    @Synchronized fun recordOutcome(slug: String, httpCode: Int, latencyMs: Long, detail: String = "") {
        val status = when {
            httpCode in 200..299 -> CodingCredentialStatus.VERIFIED
            httpCode == 401 || httpCode == 403 -> CodingCredentialStatus.INVALID_AUTH
            httpCode == 429 -> CodingCredentialStatus.RATE_LIMITED
            httpCode == 0 || httpCode in 100..599 -> CodingCredentialStatus.UNREACHABLE
            else -> return
        }
        val next = _credentials.value.map { credential ->
            if (credential.provider.slug != slug) credential
            else credential.copy(
                status = status,
                lastHttpCode = httpCode,
                lastLatencyMs = latencyMs.coerceAtLeast(0L),
                lastDetail = safeDetail(detail, credential.apiKey)
            )
        }
        persist(next)
    }

    /** Test only the documented model-catalog endpoint, without inference or workflow credentials. */
    suspend fun testConnection(slug: String): String {
        val provider = CodingProviderCatalog.bySlug(slug) ?: return "Unknown provider"
        if (!provider.automated || !provider.supportsKeySlot) return "No supported API route"
        val saved = credentialFor(slug)
        val key = saved?.apiKey.orEmpty()
        if (saved?.enabled == false) return "Provider disabled locally"
        if (provider.requiresKey && key.isBlank()) return "Save an API key first"
        val started = android.os.SystemClock.elapsedRealtime()
        val request = Request.Builder().url(provider.baseUrl.trimEnd('/') + "/models")
            .apply { if (key.isNotBlank()) header("Authorization", "Bearer $key") }
            .get().build()
        val (code, detail) = try {
            connectionClient.newCall(request).awaitParsed { response ->
                if (!response.isSuccessful) response.code to "Connection failed (HTTP ${response.code})"
                else {
                    val data = JSONObject(response.boundedJsonText(2L * 1024 * 1024)).optJSONArray("data")
                    val ids = (0 until (data?.length() ?: 0)).mapNotNull { i ->
                        data?.optJSONObject(i)?.optString("id")?.trim()?.takeIf { it.isNotBlank() }
                    }
                    if (ids.isEmpty()) 502 to "No usable model catalog returned"
                    else {
                        val free = CodingProviderPolicy.freeModels(provider, ids).size
                        200 to "Catalog connection OK: ${ids.size} models, $free free-suffix models. Runner credentials and allowlist are separate; inference not tested."
                    }
                }
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { 503 to "Connection or model catalog unavailable" }
        return synchronized(this) {
            val current = credentialFor(slug)
            if (current != saved) "Credential changed; test again"
            else {
                if (current != null) recordOutcome(slug, code, android.os.SystemClock.elapsedRealtime() - started, detail)
                detail
            }
        }
    }

    /** Explicit phone-only diagnostic. Never sends personal prompts or GitHub credentials. */
    suspend fun testCodingResponse(slug: String, ownerFreeModel: String = ""): String {
        val provider = CodingProviderCatalog.bySlug(slug) ?: return "Unknown provider"
        if (!provider.automated) return "No supported coding API"
        val saved = credentialFor(slug)
        val key = saved?.apiKey.orEmpty()
        if (saved?.enabled == false) return "Provider disabled locally"
        if (provider.requiresKey && key.isBlank()) return "Save an API key first"
        val started = android.os.SystemClock.elapsedRealtime()
        fun request(path: String): Request.Builder = Request.Builder().url(provider.baseUrl.trimEnd('/') + path)
            .apply { if (key.isNotBlank()) header("Authorization", "Bearer $key") }
        return try {
            val catalog = inferenceClient.newCall(request("/models").get().build()).awaitParsed { response ->
                if (!response.isSuccessful) return@awaitParsed response.code to emptyList<String>()
                val rows = JSONObject(response.boundedJsonText(2L * 1024 * 1024)).optJSONArray("data")
                response.code to (0 until (rows?.length() ?: 0)).mapNotNull { i ->
                    rows?.optJSONObject(i)?.optString("id")?.takeIf { it.isNotBlank() }
                }
            }
            if (catalog.first !in 200..299) return "Model catalog HTTP ${catalog.first}; inference not sent"
            val model = CodingProviderPolicy.phoneProbeModel(provider, catalog.second, ownerFreeModel)
                ?: return "No eligible free model. Enter an exact owner-confirmed free catalog ID; no inference sent."
            if (credentialFor(slug) != saved) return "Credential changed; test again"
            val payload = JSONObject().put("model", model).put("temperature", 0)
                .put("max_tokens", 256).put("stream", false)
                .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content",
                    "Return only Python source for def add(a, b): followed by an indented return a + b. No other code or prose.")))
            val outcome = inferenceClient.newCall(request("/chat/completions")
                .post(payload.toString().toRequestBody("application/json".toMediaType())).build()).awaitParsed { response ->
                if (!response.isSuccessful) return@awaitParsed "Coding inference HTTP ${response.code}"
                val content = JSONObject(response.boundedJsonText(512L * 1024)).optJSONArray("choices")
                    ?.optJSONObject(0)?.optJSONObject("message")?.optString("content").orEmpty()
                if (CodingProviderPolicy.phoneProbePassed(content))
                    "Phone coding response PASS • $model • ${android.os.SystemClock.elapsedRealtime() - started}ms"
                else "Coding response received; fixed source check FAILED"
            }
            if (credentialFor(slug) == saved) outcome else "Credential changed; test result discarded"
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { "Phone coding inference unavailable or timed out" }
    }

    @Synchronized fun clearAll() = persist(emptyList())

    private fun upsert(credential: CodingCredential, encrypted: String) {
        val current = _credentials.value
        val list = current.filterNot { it.provider.slug == credential.provider.slug } + credential
        // Preserve every other provider credential when adding or replacing one key.
        val encryptedKeys = list.associate { entry ->
            entry.provider.slug to if (entry.provider.slug == credential.provider.slug) encrypted
            else KeystoreCryptoManager.encrypt(entry.apiKey)
        }
        writeEncrypted(list, encryptedKeys)
    }

    private fun persist(credentials: List<CodingCredential>) {
        val encrypted = credentials.associate { credential ->
            credential.provider.slug to KeystoreCryptoManager.encrypt(credential.apiKey)
        }
        writeEncrypted(credentials, encrypted)
    }

    private fun writeEncrypted(credentials: List<CodingCredential>, encrypted: Map<String, String>) {
        val array = JSONArray()
        credentials.forEach { credential ->
            val storedKey = encrypted[credential.provider.slug].orEmpty()
            check(credential.apiKey.isBlank() || storedKey.startsWith("ENC1:")) { "Secure credential storage unavailable" }
            array.put(
                JSONObject().apply {
                    put("slug", credential.provider.slug)
                    put("key", storedKey)
                    put("enabled", credential.enabled)
                    put("status", credential.status.name)
                    put("lastHttpCode", credential.lastHttpCode)
                    put("lastLatencyMs", credential.lastLatencyMs)
                    put("lastDetail", credential.lastDetail)
                }
            )
        }
        check(prefs.edit().putString(KEY_CREDENTIALS, array.toString()).commit()) { "Credential storage failed" }
        _credentials.value = credentials.toList()
    }

    private fun safeDetail(detail: String, key: String): String {
        val masked = if (key.isNotBlank()) detail.replace(key, "[REDACTED]") else detail
        return com.example.security.DiagnosticRedaction.clean(masked).take(120)
    }

    private fun load(): List<CodingCredential> {
        val raw = prefs.getString(KEY_CREDENTIALS, "").orEmpty()
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val provider = CodingProviderCatalog.bySlug(item.optString("slug"))
                    ?.takeIf { it.supportsKeySlot } ?: return@mapNotNull null
                val key = KeystoreCryptoManager.decrypt(item.optString("key"))
                CodingCredential(
                    provider = provider,
                    apiKey = key,
                    enabled = item.optBoolean("enabled", true),
                    status = if (provider.requiresKey && key.isBlank()) CodingCredentialStatus.UNVERIFIED
                        else CodingCredentialStatus.fromStored(item.optString("status")),
                    lastHttpCode = item.optInt("lastHttpCode", 0).takeIf { it in 100..599 } ?: 0,
                    lastLatencyMs = item.optLong("lastLatencyMs", 0L).coerceAtLeast(0L),
                    lastDetail = if (provider.requiresKey && key.isBlank()) "Key unavailable; save and verify again"
                        else safeDetail(item.optString("lastDetail"), key)
                )
            }
        }.getOrDefault(emptyList())
    }

    companion object {
        private val connectionClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS).readTimeout(12, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).build()
        private val inferenceClient = connectionClient.newBuilder()
            .readTimeout(40, TimeUnit.SECONDS).callTimeout(45, TimeUnit.SECONDS).build()
        private const val PREFS_NAME = "jarvis_coding_network_v1"
        private const val KEY_CREDENTIALS = "credentials_json"
    }
}
