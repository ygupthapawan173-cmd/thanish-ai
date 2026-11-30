package com.example.voice

import android.util.Base64
import com.example.ai.awaitParsed
import com.example.ai.boundedJsonText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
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
    private val http = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS)
        .callTimeout(22, TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false).build()
    private val cooldowns = com.example.ai.ModelCooldownLedger()
    private val discovery = com.example.ai.ModelDiscoveryService()
    private val policy = com.example.ai.GeminiModelSelectionPolicy
    private data class Catalog(val hash: String, val models: List<String>, val time: Long)
    @Volatile private var catalog: Catalog? = null
    suspend fun synthesize(key: String, text: String, voice: String = "Charon", language: String = VoiceSpeechPolicy.language(text, "auto")): Result<ByteArray> = withContext(Dispatchers.IO) {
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
    private suspend fun synthesizeModel(key: String, text: String, voice: String, language: String, model: String): Result<ByteArray> {
        return runCatching {
            val body = JSONObject().put("contents", JSONArray().put(JSONObject().put("parts",
                JSONArray().put(JSONObject().put("text", VoiceSpeechPolicy.geminiPrompt(text, language))))))
                .put("generationConfig", JSONObject().put("responseModalities", JSONArray().put("AUDIO"))
                    .put("speechConfig", JSONObject().put("voiceConfig", JSONObject()
                        .put("prebuiltVoiceConfig", JSONObject().put("voiceName", voice.takeIf { it in setOf("Fenrir", "Charon", "Kore", "Aoede") } ?: "Charon")))))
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
                    if (String(bytes, 0, 4, Charsets.US_ASCII) == "RIFF") return@awaitParsed bytes
                    if (mime.contains("l16") || mime.contains("pcm")) {
                        val rate = Regex("rate=(\\d+)").find(mime)?.groupValues?.get(1)?.toIntOrNull() ?: 24000
                        return@awaitParsed wav(bytes, rate)
                    }
                    if (mime.contains("mpeg") || mime.contains("mp3") || mime.contains("wav")) return@awaitParsed bytes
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
