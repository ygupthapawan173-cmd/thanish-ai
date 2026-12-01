package com.example.ai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

data class DiscoveredModelsResult(
    val chatModels: List<String>,
    val liveVoiceModels: List<String>,
    val freeModelsCount: Int,
    val message: String,
    val ttsModels: List<String> = emptyList(),
    val transcriptionModels: List<String> = emptyList()
)

/**
 * Dynamic Real API Model Discovery (Sections 3, 10, 14):
 * - Queries authenticated Google Gemini `/v1beta/models`
 * - Filters authenticated Gemini model families
 * - Never fabricates model availability.
 */
class ModelDiscoveryService {

    private companion object {
        data class CatalogCache(val keyHash: String, val created: Long, val result: DiscoveredModelsResult)
        val cached = java.util.concurrent.ConcurrentHashMap<String, CatalogCache>()
        val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(35, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()
    }

    suspend fun discoverGeminiModels(apiKey: String): Result<DiscoveredModelsResult> = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) return@withContext Result.failure(IllegalArgumentException("Enter Gemini API key first."))
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(apiKey.trim().toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        cached[digest]?.takeIf { it.keyHash == digest && System.nanoTime() - it.created in 0L..300_000_000_000L }
            ?.let { return@withContext Result.success(it.result) }
        try {
            val chatList = mutableListOf<String>()
            val liveList = mutableListOf<String>()
            val ttsList = mutableListOf<String>()
            val transcriptionList = mutableListOf<String>()
            val seenTokens = mutableSetOf<String>()
            var pageToken = ""
            do {
                val url = requireNotNull("https://generativelanguage.googleapis.com/v1beta/models".toHttpUrlOrNull())
                    .newBuilder().addQueryParameter("pageSize", "100").apply {
                        if (pageToken.isNotBlank()) addQueryParameter("pageToken", pageToken)
                    }.build()
                val req = Request.Builder().url(url).addHeader("x-goog-api-key", apiKey.trim()).get().build()
                val page = client.newCall(req).awaitParsed { resp ->
                    val raw = resp.boundedJsonText(2L * 1024L * 1024L)
                    if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}: Gemini discovery failed")
                    JSONObject(raw)
                }
                val modelsArr = page.optJSONArray("models") ?: throw IOException("No models returned by Gemini.")
                for (i in 0 until modelsArr.length()) {
                    val m = modelsArr.optJSONObject(i) ?: continue
                    val id = m.optString("name").removePrefix("models/")
                    if (!SmartModelPolicy.validId(id)) continue
                    val methods = m.optJSONArray("supportedGenerationMethods") ?: continue
                    val supportsGen = (0 until methods.length()).any { methods.optString(it) == "generateContent" }
                    val supportsBidi = (0 until methods.length()).any { methods.optString(it) == "bidiGenerateContent" }
                    if (supportsGen && !GeminiModelSelectionPolicy.isZeroQuota(id) && GeminiModelSelectionPolicy.isFreeTextModel(id)) chatList.add(id)
                    if (supportsBidi && GeminiModelSelectionPolicy.liveQueue(listOf(id)).isNotEmpty()) liveList.add(id)
                    if (supportsBidi && GeminiModelSelectionPolicy.transcriptionQueue(listOf(id)).isNotEmpty()) transcriptionList.add(id)
                    if (supportsGen && GeminiModelSelectionPolicy.ttsQueue(listOf(id)).isNotEmpty()) ttsList.add(id)
                }
                pageToken = page.optString("nextPageToken")
                if (pageToken.isNotBlank() && (!seenTokens.add(pageToken) || seenTokens.size >= 100)) {
                    throw IOException("Gemini catalog pagination exceeded safety limit")
                }
            } while (pageToken.isNotBlank())
            val sortedChat = chatList.distinct().sortedByDescending { scoreGeminiRecency(it) }
            val sortedLive = liveList.distinct().sortedByDescending { scoreGeminiRecency(it) }
            val result = DiscoveredModelsResult(sortedChat, sortedLive,
                GeminiModelSelectionPolicy.freeQueue(sortedChat).size,
                "Discovered ${sortedChat.size} chat and ${sortedLive.size} live models. Free eligibility is not account billing verification.", GeminiModelSelectionPolicy.ttsQueue(ttsList), GeminiModelSelectionPolicy.transcriptionQueue(transcriptionList))
            synchronized(cached) {
                val now = System.nanoTime()
                cached.entries.removeIf { now - it.value.created !in 0L..300_000_000_000L }
                if (cached.size >= 4 && !cached.containsKey(digest)) {
                    cached.entries.minByOrNull { it.value.created }?.let { cached.remove(it.key, it.value) }
                }
                cached[digest] = CatalogCache(digest, now, result)
            }
            Result.success(result)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Result.failure(e)
        }
    }

    private fun scoreGeminiRecency(id: String): Int {
        var score = 0
        when {
            "gemini-4" in id -> score += 600
            "3.8" in id -> score += 500
            "3.5" in id -> score += 450
            "3.0" in id -> score += 400
            "2.5" in id -> score += 300
        }
        when {
            "carbon" in id -> score += 90
            "neon" in id -> score += 80
            "argon" in id -> score += 70
            "hydrogen" in id -> score += 65
            "pro" in id -> score += 60
            "flash" in id -> score += 50
        }
        return score
    }


}
