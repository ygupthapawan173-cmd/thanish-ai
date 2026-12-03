package com.example.cognitive

import kotlinx.coroutines.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Unified Dual-Core Cognitive Brain for JARVIS (System 1) & FRIDAY (System 2).
 * Implements F.R.I.D.A.Y.'s 7-Stage Cognitive Cycle natively on Android with
 * zero-billing model fallback (gemini-3.1-flash-lite -> gemma-4-26b-a4b).
 */
class FridayCognitiveCore(
    private val geminiApiKey: String,
    private val searchRouter: FreeTriSourceSearchRouter,
    private val primaryModel: String = "gemini-3.1-flash-lite",
    private val fallbackModel: String = "gemma-4-26b-a4b"
) {
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private val associativeMemory = ConcurrentHashMap<String, CognitiveMemoryNode>()

    fun seedMemory(key: String, value: String) {
        val prev = associativeMemory[key]
        associativeMemory[key] = CognitiveMemoryNode(
            key = key,
            content = value,
            timestampMs = System.currentTimeMillis(),
            strength = (prev?.strength ?: 0.8f) + 0.2f
        )
    }

    fun exportAllMemory(): List<CognitiveMemoryNode> =
        associativeMemory.values.sortedByDescending { it.strength }

    private fun recallMemory(query: String): String {
        val tokens = query.lowercase().split(" ").filter { it.length > 2 }.toSet()
        val hits = associativeMemory.values
            .filter { node ->
                tokens.any { t ->
                    node.key.lowercase().contains(t) || node.content.lowercase().contains(t)
                }
            }
            .sortedByDescending { it.strength }
            .take(5)

        return if (hits.isEmpty()) "No prior memory match."
        else hits.joinToString("\n") { "- [${it.key}]: ${it.content}" }
    }

    suspend fun processCognitiveCycle(
        query: String,
        mode: AssistantPersonaMode,
        lat: Double = 16.9565,
        lon: Double = 81.1167,
        onStageUpdate: (String) -> Unit = {}
    ): CognitiveTrace = withContext(Dispatchers.IO) {
        val startMs = System.currentTimeMillis()

        // Stage 1: Associative Memory Recall
        onStageUpdate("Recalling associative memory...")
        val memoryContext = recallMemory(query)

        // Stage 2: Complexity Assessment
        val complexity = assessComplexity(query, mode)

        // SYSTEM 1 FAST PATH (JARVIS Mode OR Low-Complexity Queries)
        if (mode == AssistantPersonaMode.JARVIS || complexity <= 4) {
            onStageUpdate("System 1 Fast Retrieval...")
            val bundle = searchRouter.smartSearch(query, lat, lon)
            val answer = generateWithQuotaFallback(
                systemInstruction = buildSystemPrompt(mode, memoryContext),
                userPrompt = """
                    User Query: $query
                    Live Retrieved Context (${bundle.engineUsed}):
                    ${bundle.formattedContext}
                    
                    Respond concisely and accurately in the exact language used by the user (Telugu, English, or Tenglish).
                """.trimIndent()
            )
            consolidateMemory(query, answer)
            return@withContext CognitiveTrace(
                mode = mode,
                complexityScore = complexity,
                systemPath = "SYSTEM_1_FAST",
                subGoalsExecuted = listOf("Direct ${bundle.engineUsed} Lookup"),
                citations = bundle.citations,
                confidenceScore = 0.92,
                finalAnswer = answer,
                latencyMs = System.currentTimeMillis() - startMs
            )
        }

        // SYSTEM 2 DEEP COGNITIVE PIPELINE (FRIDAY Mode)
        // Stage 3: Goal Decomposition
        onStageUpdate("System 2: Decomposing goal into research vectors...")
        val subQueries = decomposeIntoSubQueries(query)

        // Stage 4: Parallel Multi-Vector Research
        onStageUpdate("Researching ${subQueries.size} sub-queries in parallel...")
        val allCitations = mutableListOf<SearchCitation>()
        val combinedEvidence = coroutineScope {
            subQueries.map { subQ ->
                async {
                    val bundle = searchRouter.smartSearch(subQ, lat, lon)
                    synchronized(allCitations) {
                        allCitations.addAll(bundle.citations)
                    }
                    "Sub-Query: $subQ (${bundle.engineUsed})\n${bundle.formattedContext}"
                }
            }.awaitAll().joinToString("\n---\n")
        }

        // Stage 5: Analytical Synthesis
        onStageUpdate("Synthesizing cognitive response...")
        val draftResponse = generateWithQuotaFallback(
            systemInstruction = buildSystemPrompt(AssistantPersonaMode.FRIDAY, memoryContext),
            userPrompt = """
                User Request: $query
                Memory Context:
                $memoryContext
                
                Gathered Live Evidence:
                $combinedEvidence
                
                Synthesize a thorough, well-structured, factual response in the user's language (Telugu, English, or Tenglish).
            """.trimIndent()
        )

        // Stage 6: Skeptic & Self-Verification Pass
        onStageUpdate("Running skeptic verification & confidence calibration...")
        val verificationRaw = generateWithQuotaFallback(
            systemInstruction = "You are FRIDAY's Skeptic Verification Core. Audit the draft response against the live evidence to remove any unsupported claims. Reply strictly as JSON: {\"confidence\": 0.90, \"verified_text\": \"...\"}",
            userPrompt = "Live Evidence:\n$combinedEvidence\n\nDraft Response:\n$draftResponse"
        )
        val (confidence, verifiedAnswer) = parseVerificationJson(verificationRaw, draftResponse)

        // Stage 7: Episodic Memory Consolidation
        consolidateMemory(query, verifiedAnswer)

        CognitiveTrace(
            mode = mode,
            complexityScore = complexity,
            systemPath = "SYSTEM_2_COGNITIVE",
            subGoalsExecuted = subQueries,
            citations = allCitations.distinctBy { it.url }.take(6),
            confidenceScore = confidence,
            finalAnswer = verifiedAnswer,
            latencyMs = System.currentTimeMillis() - startMs
        )
    }

    private fun assessComplexity(query: String, mode: AssistantPersonaMode): Int {
        if (mode == AssistantPersonaMode.JARVIS) return 3
        val analyticalTriggers = listOf(
            "plan", "compare", "analyze", "architecture", "research", "strategy", "why", "build",
            "ప్లాన్", "విశ్లేషించు", "తేడా", "ఎలా", "పరిశోధన"
        )
        val words = query.trim().split("\\s+".toRegex()).size
        var score = if (words > 9) 6 else 4
        if (analyticalTriggers.any { query.lowercase().contains(it) }) score += 3
        return score.coerceIn(1, 10)
    }

    private suspend fun decomposeIntoSubQueries(query: String): List<String> {
        val raw = generateWithQuotaFallback(
            systemInstruction = "Decompose the user request into 2 or 3 crisp search queries for live fact verification. Return one query per line without bullets or numbers.",
            userPrompt = query
        )
        val parsed = raw.lines().map { it.trim() }.filter { it.isNotBlank() }.take(3)
        return parsed.ifEmpty { listOf(query) }
    }

    private suspend fun generateWithQuotaFallback(systemInstruction: String, userPrompt: String): String =
        withContext(Dispatchers.IO) {
            callGenerateContent(primaryModel, systemInstruction, userPrompt)
                ?: callGenerateContent(fallbackModel, systemInstruction, userPrompt)
                ?: "క్షమించండి, ప్రస్తుతం AI మోడల్స్ అందుబాటులో లేవు. దయచేసి కొద్దిసేపటి తర్వాత మళ్లీ ప్రయత్నించండి."
        }

    private fun callGenerateContent(modelId: String, systemInstruction: String, userPrompt: String): String? =
        runCatching {
            val url = "https://generativelanguage.googleapis.com/v1beta/models/$modelId:generateContent?key=$geminiApiKey"
            val payload = JSONObject().apply {
                put("systemInstruction", JSONObject().apply {
                    put("parts", JSONArray().put(JSONObject().put("text", systemInstruction)))
                })
                put("contents", JSONArray().put(JSONObject().apply {
                    put("role", "user")
                    put("parts", JSONArray().put(JSONObject().put("text", userPrompt)))
                }))
            }.toString()

            val request = Request.Builder()
                .url(url)
                .post(payload.toRequestBody("application/json".toMediaType()))
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val body = response.body?.string() ?: return null
                JSONObject(body)
                    .getJSONArray("candidates")
                    .getJSONObject(0)
                    .getJSONObject("content")
                    .getJSONArray("parts")
                    .getJSONObject(0)
                    .getString("text")
            }
        }.getOrNull()

    private fun parseVerificationJson(raw: String, fallback: String): Pair<Double, String> = runCatching {
        val jsonSlice = raw.substringAfter("{").substringBeforeLast("}")
        val obj = JSONObject("{$jsonSlice}")
        val conf = obj.optDouble("confidence", 0.88).coerceIn(0.1, 1.0)
        val text = obj.optString("verified_text", fallback).ifBlank { fallback }
        conf to text
    }.getOrElse { 0.85 to fallback }

    private fun consolidateMemory(query: String, response: String) {
        seedMemory(query.take(45), response.take(240))
    }

    private fun buildSystemPrompt(mode: AssistantPersonaMode, memory: String): String {
        return when (mode) {
            AssistantPersonaMode.JARVIS -> """
                You are JARVIS — fast, decisive, tactical Android AI assistant.
                Reply clearly and concisely in the user's spoken language (Telugu, English, or Tenglish).
                Associative Memory:
                $memory
            """.trimIndent()
            AssistantPersonaMode.FRIDAY -> """
                You are F.R.I.D.A.Y. — Autonomous Cognitive AI Operating System.
                Provide structured, verified, deeply reasoned guidance in the user's spoken language (Telugu, English, or Tenglish).
                Associative Memory:
                $memory
            """.trimIndent()
        }
    }
}
