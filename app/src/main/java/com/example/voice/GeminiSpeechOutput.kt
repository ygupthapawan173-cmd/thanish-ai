package com.example.voice

import android.util.Base64
import com.example.ai.awaitParsed
import com.example.ai.boundedJsonText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit

internal class GeminiVoiceRateLimitException(val retryAfterMs: Long, val projectWide: Boolean = false) : IOException("Gemini speech HTTP 429 — rate limited; offline voice recommended")

/** Gemini direct speech generation. Never sends a gateway credential to Google. */
internal object GeminiSpeechOutput {
    private val http = com.example.ai.ConnectionRecoveryManager.providerBuilder().connectTimeout(10, TimeUnit.SECONDS)
        .callTimeout(22, TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false).build()
    private val cooldowns = com.example.ai.ModelCooldownLedger()
    private val discovery = com.example.ai.ModelDiscoveryService()
    private val policy = com.example.ai.GeminiModelSelectionPolicy
    private data class Catalog(val hash: String, val models: List<String>, val time: Long)
    @Volatile private var catalog: Catalog? = null
    suspend fun synthesize(key: String, text: String, voice: String = "Puck", language: String = VoiceSpeechPolicy.language(text, "auto")): Result<ByteArray> = withContext(Dispatchers.IO) {
        val hash = java.security.MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString("") { "%02x".format(it.toInt() and 255) }
        val now = System.currentTimeMillis()
        val cached = catalog?.takeIf { it.hash == hash && now - it.time in 0L..300_000L }
        val models = cached?.models ?: discovery.discoverGeminiModels(key).getOrNull()?.ttsModels.orEmpty().also {
            if (it.isNotEmpty()) catalog = Catalog(hash, it, now)
        }
        var last: Throwable = IOException("No available free Gemini TTS model")
        val scope = "gemini-tts-project"
        for (model in policy.ttsQueue(models)) {
            val nowMs = System.currentTimeMillis()
            val canonical = policy.canonical(model)
            if (cooldowns.blocked(scope, canonical, nowMs) || cooldowns.blocked(scope, "*", nowMs)) continue
            if (!policy.requestBudget.reserve(model, policy.estimatedTokens(VoiceSpeechPolicy.geminiPrompt(text, language)) + 128)) continue
            val result = synthesizeModel(key, text, voice, language, model)
            if (result.isSuccess) return@withContext result
            last = result.exceptionOrNull() ?: last
            if (last is CancellationException) throw last
            if (last is GeminiVoiceRateLimitException) {
                cooldowns.mark(scope, canonical, System.currentTimeMillis(), last.retryAfterMs)
                policy.requestBudget.markProviderCooldown(canonical, System.currentTimeMillis(), last.retryAfterMs)
                if (last.projectWide) {
                    cooldowns.mark(scope, "*", System.currentTimeMillis(), last.retryAfterMs)
                    policy.requestBudget.markProviderCooldown("*", System.currentTimeMillis(), last.retryAfterMs)
                    break
                }
                continue
            }
            if ("HTTP 404" in last.message.orEmpty()) catalog = null
            if (last.message.orEmpty().let { "HTTP 401" in it || "HTTP 403" in it }) break
            if (com.example.ai.GeminiCompatibility.tryAnotherModel(last.message.orEmpty())) {
                cooldowns.mark(scope, canonical, System.currentTimeMillis(), 60_000L)
            }
        }
        Result.failure(IOException("Free Gemini speech unavailable; use installed voice", last))
    }
    // A text-only Live session for the fixed greeting. No microphone, playback, tools,
    // conversation history, or changes to the active duplex engine's lifecycle.
    suspend fun synthesizeLiveAck(key: String, voice: String, preferredModel: String): Result<ByteArray> = withContext(Dispatchers.IO) {
        runCatching {
            require(key.isNotBlank()) { "No free Gemini key for greeting" }
            val catalog = discovery.discoverGeminiModels(key).getOrThrow()
            val model = policy.liveQueue(catalog.liveVoiceModels, preferredModel)
                .firstOrNull { !policy.requestBudget.providerBlocked(it) }
                ?: throw IOException("No eligible discovered Live greeting model")
            val result = kotlinx.coroutines.CompletableDeferred<ByteArray>()
            val pcm = java.io.ByteArrayOutputStream()
            val request = Request.Builder()
                .url("wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key=${key.trim()}").build()
            val socket = http.newWebSocket(request, object : okhttp3.WebSocketListener() {
                private var greetingSent = false
                private fun reject(message: String) {
                    result.completeExceptionally(IOException(message))
                }
                private fun rateLimit(delayMs: Long = 60_000L, projectWide: Boolean = false) {
                    val now = System.currentTimeMillis()
                    policy.requestBudget.markProviderCooldown(model, now, delayMs)
                    if (projectWide) policy.requestBudget.markProviderCooldown("*", now, delayMs)
                    reject("Live greeting HTTP 429; provider cooldown applied")
                }
                override fun onOpen(webSocket: okhttp3.WebSocket, response: okhttp3.Response) {
                    if (result.isCompleted) { webSocket.cancel(); return }
                    val generation = JSONObject().put("responseModalities", JSONArray().put("AUDIO"))
                        .put("speechConfig", JSONObject().put("voiceConfig", JSONObject()
                            .put("prebuiltVoiceConfig", JSONObject().put("voiceName", VoiceSpeechPolicy.geminiVoice(voice)))))
                    val setup = JSONObject().put("setup", JSONObject()
                        .put("model", "models/" + model.removePrefix("models/"))
                        .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject()
                            .put("text", "On the synthetic wake cue only, say exactly Yes Boss once, warmly and naturally, like a calm Indian personal assistant speaking to a familiar person. Use a relaxed conversational cadence, clear pronunciation, gentle energy, no theatrical or robotic tone, no long pauses and no extra words. Do not invoke tools."))))
                        .put("generationConfig", generation))
                    if (!webSocket.send(setup.toString())) reject("Live greeting setup send failed")
                }
                override fun onMessage(webSocket: okhttp3.WebSocket, text: String) {
                    if (result.isCompleted) return
                    try {
                        require(text.length <= 512_000) { "Live greeting message too large" }
                        val json = JSONObject(text)
                        val error = json.optJSONObject("error")
                        if (error != null) {
                            val code = error.optInt("code")
                            if (code == 429) {
                                val details = error.toString()
                                rateLimit(policy.quotaDelayMs(details), policy.isProjectWideQuota(details))
                            } else reject("Live greeting server error ($code)")
                            return
                        }
                        if (json.has("setupComplete") || json.has("setup_complete")) {
                            if (!greetingSent) {
                                greetingSent = true
                                if (!webSocket.send(com.example.ai.LiveSearchProtocol.wakeGreetingFrame().toString())) reject("Live greeting cue send failed")
                            }
                            return
                        }
                        val content = json.optJSONObject("serverContent") ?: json.optJSONObject("server_content") ?: return
                        if (!greetingSent || content.optBoolean("interrupted")) {
                            reject("Live greeting interrupted or unexpected")
                            return
                        }
                        val parts = (content.optJSONObject("modelTurn") ?: content.optJSONObject("model_turn"))?.optJSONArray("parts")
                        if (parts != null) for (i in 0 until parts.length()) {
                            val part = parts.optJSONObject(i) ?: continue
                            val inline = part.optJSONObject("inlineData") ?: part.optJSONObject("inline_data") ?: continue
                            val mime = inline.optString("mimeType", inline.optString("mime_type"))
                            if (!mime.startsWith("audio/pcm")) continue
                            val rate = Regex("rate=(\\d+)").find(mime)?.groupValues?.get(1)?.toIntOrNull() ?: 24000
                            require(rate == 24000) { "Unsupported Live greeting sample rate" }
                            val encoded = inline.optString("data")
                            require(encoded.length <= 256_000) { "Live greeting chunk too large" }
                            val bytes = Base64.decode(encoded, Base64.DEFAULT)
                            require(bytes.isNotEmpty() && bytes.size % 2 == 0 && pcm.size() + bytes.size <= AckCachePolicy.MAX_LIVE_PCM_BYTES) { "Live greeting PCM exceeds safety limit" }
                            pcm.write(bytes)
                        }
                        if (content.optBoolean("turnComplete") || content.optBoolean("turn_complete")) {
                            val trimmed = AckCachePolicy.trimLivePcm(pcm.toByteArray())
                                ?: throw IOException("Live greeting silent or outside safe duration")
                            val clip = wav(trimmed, 24000)
                            require(AckCachePolicy.premiumDurationMs(clip) != null)
                            result.complete(clip)
                        }
                    } catch (_: Exception) {
                        reject("Live greeting audio or protocol rejected")
                    }
                }
                override fun onMessage(webSocket: okhttp3.WebSocket, bytes: okio.ByteString) = onMessage(webSocket, bytes.utf8())
                override fun onFailure(webSocket: okhttp3.WebSocket, t: Throwable, response: okhttp3.Response?) {
                    if (result.isCompleted) return
                    if (response?.code == 429) rateLimit(response.header("Retry-After")?.toLongOrNull()?.coerceIn(15L, 604800L)?.times(1000L) ?: 60_000L)
                    else reject("Live greeting connection failed" + (response?.code?.let { " (HTTP $it)" } ?: ""))
                }
                override fun onClosing(webSocket: okhttp3.WebSocket, code: Int, reason: String) {
                    reject("Live greeting closed before completion ($code)")
                }
                override fun onClosed(webSocket: okhttp3.WebSocket, code: Int, reason: String) {
                    reject("Live greeting closed ($code)")
                }
            })
            try {
                kotlinx.coroutines.withTimeoutOrNull(22_000L) { result.await() }
                    ?: throw IOException("Live greeting preparation timed out")
            } finally {
                result.cancel()
                socket.cancel()
            }
        }.onFailure { if (it is CancellationException) throw it }
    }

    private suspend fun synthesizeModel(key: String, text: String, voice: String, language: String, model: String): Result<ByteArray> {
        return runCatching {
            val body = JSONObject().put("contents", JSONArray().put(JSONObject().put("parts",
                JSONArray().put(JSONObject().put("text", VoiceSpeechPolicy.geminiPrompt(text, language))))))
                .put("generationConfig", JSONObject().put("responseModalities", JSONArray().put("AUDIO"))
                    .put("speechConfig", JSONObject().put("voiceConfig", JSONObject()
                        .put("prebuiltVoiceConfig", JSONObject().put("voiceName", VoiceSpeechPolicy.geminiVoice(voice))))))
            val req = Request.Builder()
                .url("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
                .header("x-goog-api-key", key)
                .post(body.toString().toRequestBody("application/json".toMediaType())).build()
            http.newCall(req).awaitParsed { response ->
                com.example.security.CrashRecoveryHandler.recordHttpStatus("Gemini TTS", response.code)
                if (response.code == 429) {
                    val error = response.boundedJsonText(256L * 1024L)
                    val seconds = response.header("Retry-After")?.toLongOrNull()?.coerceIn(15L, 604800L) ?: 60L
                    throw GeminiVoiceRateLimitException(maxOf(seconds * 1000L, policy.quotaDelayMs(error)), policy.isProjectWideQuota(error))
                }
                if (!response.isSuccessful) throw IOException("Gemini speech HTTP ${response.code}")
                val json = JSONObject(response.boundedJsonText(20L * 1024 * 1024))
                val parts = json.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
                    ?: throw IOException("Gemini returned no speech")
                for (i in 0 until parts.length()) {
                    val inline = parts.optJSONObject(i)?.optJSONObject("inlineData") ?: continue
                    val mime = inline.optString("mimeType").lowercase()
                    if (!mime.startsWith("audio/")) continue
                    val encoded = inline.optString("data")
                    if (encoded.length > 16_000_000) throw IOException("Speech response too large")
                    val bytes = Base64.decode(encoded, Base64.DEFAULT)
                    if (bytes.size < 4) continue
                    if (String(bytes, 0, 4, Charsets.US_ASCII) == "RIFF") {
                        if (VoiceSpeechPolicy.usableSynthesizedWave(bytes)) return@awaitParsed bytes
                        continue
                    }
                    if (mime.contains("l16") || mime.contains("pcm")) {
                        val rate = Regex("rate=(\\d+)").find(mime)?.groupValues?.get(1)?.toIntOrNull() ?: 24000
                        if (!VoiceSpeechPolicy.usableSynthesizedPcm(bytes, rate)) continue
                        return@awaitParsed wav(bytes, rate)
                    }
                    if (mime.contains("mpeg") || mime.contains("mp3")) return@awaitParsed bytes
                    // WAV MIME without a valid RIFF header is not a supported speech result.
                }
                throw IOException("Gemini returned no supported audio")
            }
        }.onFailure { if (it is CancellationException) throw it }
    }

    internal fun wav(pcm: ByteArray, rate: Int): ByteArray {
        require(rate in 8000..48000 && pcm.size % 2 == 0)
        val b = ByteBuffer.allocate(44 + pcm.size).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + pcm.size).put("WAVEfmt ".toByteArray()).putInt(16)
        b.putShort(1.toShort()).putShort(1.toShort()).putInt(rate).putInt(rate * 2)
        b.putShort(2.toShort()).putShort(16.toShort()).put("data".toByteArray()).putInt(pcm.size).put(pcm)
        return b.array()
    }
}
