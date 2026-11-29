package com.example.ai

/** Prefer the current key's actual discovered chat models. Do not inject unlisted IDs
 * into a successful discovery result. Use documented current defaults only without discovery. */
internal object GeminiModelSelectionPolicy {
    val VERIFIED_FALLBACK_MODELS = listOf("gemini-3.5-flash-lite", "gemini-3.8-flash")

    data class Limits(val rpm: Int, val tpm: Int, val rpd: Int)
    val requestedFreeOrder = listOf("gemini-3.5-flash-lite", "gemini-3.1-flash-lite",
        "gemma-4-31b-it", "gemma-4-26b-it", "gemini-4-hydrogen", "gemini-3.8-flash",
        "gemini-3.6-flash", "gemini-3-flash", "gemini-2.5-flash", "gemini-2.5-flash-lite")
    val requestedLiveOrder = listOf("gemini-3.8-live", "gemini-3-flash-live",
        "gemini-2.5-flash-native-audio-dialog", "gemini-3.8-live-extended-thinking")
    val requestedTtsOrder = listOf("gemini-3.8-flash-lite-tts", "gemini-3.8-flash-tts",
        "gemini-3.1-flash-tts", "gemini-2.5-flash-tts")
    private val aliases = mapOf("gemma-4-31b" to "gemma-4-31b-it", "gemma-4-26b" to "gemma-4-26b-it",
        "gemini-2.5-flash-native-audio-preview-12-2025" to "gemini-2.5-flash-native-audio-dialog",
        "gemini-2.5-flash-preview-tts" to "gemini-2.5-flash-tts")
    fun canonical(id: String): String {
        val clean = id.trim().removePrefix("models/")
        return aliases[clean] ?: clean
    }
    fun isFreeTextModel(id: String) = canonical(id) in requestedFreeOrder
    fun isZeroQuota(id: String): Boolean {
        val clean = canonical(id).lowercase(java.util.Locale.ROOT)
        return clean in setOf("gemini-4-neon", "gemini-4-carbon", "gemini-4-argon", "gemini-3.1-pro",
            "gemini-2.5-pro", "gemini-2.5-pro-tts", "gemini-2-flash", "gemini-2-flash-lite",
            "genie-4", "gemini-omni-1.1-flash", "gemini-omni-1.2-flash", "lyria-3-pro", "lyria-3-clip",
            "deep-research-pro-preview", "computer-use-preview") || clean.contains("nano-banana") ||
            clean.startsWith("gemini-2.5-pro-") || clean.startsWith("gemini-3.1-pro-")
    }
    private fun queue(order: List<String>, discovered: List<String>): List<String> {
        val available = discovered.map { it.trim().removePrefix("models/") }.toSet()
        return order.mapNotNull { target -> if (target in available) target else available.firstOrNull { canonical(it) == target } }
    }
    fun orderedFreeQueue(discovered: List<String>) = queue(requestedFreeOrder, discovered)
    fun freeQueue(discovered: List<String>) = orderedFreeQueue(discovered)
    fun liveQueue(discovered: List<String>) = queue(requestedLiveOrder, discovered)
    fun ttsQueue(discovered: List<String>) = queue(requestedTtsOrder, discovered)
    // Public free-tier grounding is limited to eligible 2.5 models, and consumes text budget.
    fun searchQueue(discovered: List<String>, allowPaid: Boolean) = queue(
        if (allowPaid) requestedFreeOrder.filter { it.startsWith("gemini-") }
        else listOf("gemini-2.5-flash", "gemini-2.5-flash-lite"), discovered)
    private fun limits(model: String): Limits? = when (canonical(model)) {
        "gemini-3.5-flash-lite", "gemini-3.1-flash-lite" -> Limits(15, 250_000, 500)
        "gemma-4-31b-it", "gemma-4-26b-it" -> Limits(30, 16_000, 14_400)
        "gemini-2.5-flash-lite" -> Limits(10, 250_000, 20)
        in requestedFreeOrder -> Limits(5, 250_000, 20)
        in requestedTtsOrder -> Limits(3, 10_000, 10)
        else -> null
    }
    // Local conservative estimates, shared across credentials with unknown project identity.
    class RequestBudget {
        private data class Event(val time: Long, val tokens: Int)
        private data class Usage(var day: Long, var requests: Int = 0,
            val events: java.util.ArrayDeque<Event> = java.util.ArrayDeque())
        private val usage = mutableMapOf<String, Usage>()
        @Synchronized fun reserve(model: String, tokens: Int, nowMs: Long = System.currentTimeMillis()): Boolean {
            val cap = limits(model) ?: return false
            if (tokens < 0 || tokens > cap.tpm) return false
            val id = canonical(model)
            val day = java.time.Instant.ofEpochMilli(nowMs).atZone(java.time.ZoneId.of("America/Los_Angeles")).toLocalDate().toEpochDay()
            val current = usage.getOrPut(id) { Usage(day) }
            if (current.day != day) { current.day = day; current.requests = 0 }
            while (true) {
                val oldest = current.events.peekFirst() ?: break
                if (oldest.time > nowMs - 60_000L) break
                current.events.removeFirst()
            }
            if (current.requests >= cap.rpd || current.events.size >= cap.rpm ||
                current.events.sumOf { it.tokens.toLong() } + tokens > cap.tpm) return false
            current.requests++
            current.events.addLast(Event(nowMs, tokens))
            return true
        }
    }
    val requestBudget = RequestBudget()
    fun estimatedTokens(text: String): Int = text.toByteArray(Charsets.UTF_8).size

    fun quotaDelayMs(message: String, nowMs: Long = System.currentTimeMillis()): Long {
        val m = message.lowercase(java.util.Locale.ROOT)
        val daily = listOf("perday", "per_day", "per day", "daily", "requestsperday", "rpd", "tokensperday").any { it in m }
        val base = if (daily) {
            val zone = java.time.ZoneId.of("America/Los_Angeles")
            val now = java.time.Instant.ofEpochMilli(nowMs).atZone(zone)
            (now.toLocalDate().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - nowMs).coerceAtLeast(60_000L)
        } else 60_000L
        val retry = Regex("retry(?:after|delay)[^0-9]{0,12}([0-9]{1,6})", RegexOption.IGNORE_CASE)
            .find(message)?.groupValues?.getOrNull(1)?.toLongOrNull()?.times(1000L) ?: 0L
        return maxOf(base, retry)
    }

    fun isQuota(message: String): Boolean = ConnectionRecoveryManager.isQuotaError(message)

    // Generic quota messages routinely mention billing; that is not a project-wide block.
    fun isProjectWideQuota(message: String): Boolean {
        val m = message.lowercase(java.util.Locale.ROOT)
        return listOf("project-wide", "project wide", "billing disabled", "billing is disabled", "spend limit").any { it in m }
    }

    fun buildCandidates(
        primary: String,
        discoveredModels: List<String>,
        maxDiscovered: Int = Int.MAX_VALUE
    ): List<String> {
        val cleanPrimary = primary.trim().removePrefix("models/")
        val valid = discoveredModels
            .map { it.trim().removePrefix("models/") }
            .filter { SmartModelPolicy.validId(it) && !isZeroQuota(it) && (GeminiCompatibility.isChat(it) || (it.startsWith("gemma-") && isFreeTextModel(it))) }
            .distinct()
        if (valid.isNotEmpty()) {
            val ordered = LinkedHashSet<String>()
            if (cleanPrimary in valid) ordered.add(cleanPrimary)
            ordered.addAll(valid)
            return ordered.take(maxDiscovered.coerceAtLeast(1))
        }
        // A nonempty discovery result containing only excluded models must fail closed.
        if (discoveredModels.isNotEmpty()) return emptyList()
        val defaults = LinkedHashSet<String>()
        if (cleanPrimary in VERIFIED_FALLBACK_MODELS) defaults.add(cleanPrimary)
        defaults.addAll(VERIFIED_FALLBACK_MODELS)
        return defaults.toList()
    }
}
