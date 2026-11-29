package com.example.ai

/** Prefer the current key's actual discovered chat models. Do not inject unlisted IDs
 * into a successful discovery result. Use documented current defaults only without discovery. */
internal object GeminiModelSelectionPolicy {
    val VERIFIED_FALLBACK_MODELS = listOf("gemini-3.5-flash-lite", "gemini-3.8-flash")

    // Published free-tier text families; discovery confirms availability, not billing status.
    // Fail closed on unknown model families rather than silently invoke paid-only models.
    private val freeGemini = Regex("^gemini-(?:2\\.5-(?:flash-lite|flash)|3\\.1-flash-lite|3\\.5-(?:flash-lite|flash)|3\\.6-flash|3\\.8-flash|3-flash|4-hydrogen)(?:-preview(?:-[0-9-]+)?|-[0-9]{3})?$")
    private val freeGemma = Regex("^gemma-(?:3|4)-[a-z0-9-]+$")
    fun isFreeTextModel(id: String): Boolean {
        val clean = id.trim().removePrefix("models/").lowercase(java.util.Locale.ROOT)
        return SmartModelPolicy.validId(clean) && (freeGemini.matches(clean) ||
            (freeGemma.matches(clean) && listOf("embedding", "image", "audio", "tts", "live").none { it in clean }))
    }

    val requestedFreeOrder = listOf("gemini-3.5-flash-lite", "gemini-3.1-flash-lite",
        "gemma-4-31b", "gemma-4-26b", "gemini-4-hydrogen", "gemini-3.8-flash",
        "gemini-3.6-flash", "gemini-3-flash", "gemini-2.5-flash", "gemini-2.5-flash-lite")

    fun orderedFreeQueue(discovered: List<String>): List<String> {
        val available = discovered.map { it.trim().removePrefix("models/") }.toSet()
        // Requested account catalog is authoritative for availability; unknown IDs are never injected.
        return (requestedFreeOrder.filter { it in available } + freeQueue(discovered)).distinct()
    }

    val requestedLiveOrder = listOf("gemini-3.8-live", "gemini-3-flash-live", "gemini-2.5-flash-native-audio-dialog",
        "gemini-2.5-flash-native-audio-preview-12-2025")

    fun liveQueue(discovered: List<String>): List<String> {
        val available = discovered.map { it.trim().removePrefix("models/") }.toSet()
        return requestedLiveOrder.filter { it in available }
    }

    fun freeQueue(discovered: List<String>): List<String> = discovered
        .map { it.trim().removePrefix("models/") }.filter(::isFreeTextModel).distinct()
        .sortedWith(compareBy<String> { when {
            "flash-lite" in it -> 0
            "flash" in it -> 1
            it.startsWith("gemma-") -> 2
            else -> 3
        } }.thenBy { if ("preview" in it) 1 else 0 }.thenByDescending { it })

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
            .filter { SmartModelPolicy.validId(it) && (GeminiCompatibility.isChat(it) || (it.startsWith("gemma-") && isFreeTextModel(it))) }
            .distinct()
        if (valid.isNotEmpty()) {
            val ordered = LinkedHashSet<String>()
            if (cleanPrimary in valid) ordered.add(cleanPrimary)
            ordered.addAll(valid)
            return ordered.take(maxDiscovered.coerceAtLeast(1))
        }
        val defaults = LinkedHashSet<String>()
        if (cleanPrimary in VERIFIED_FALLBACK_MODELS) defaults.add(cleanPrimary)
        defaults.addAll(VERIFIED_FALLBACK_MODELS)
        return defaults.toList()
    }
}
