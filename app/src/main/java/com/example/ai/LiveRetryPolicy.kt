package com.example.ai

internal object LiveRetryPolicy {
    fun mayRetry(message: String, attempt: Int, selected: String, fallback: String): Boolean {
        val reason = message.lowercase(java.util.Locale.ROOT)
        // The Live engine already tried recorder recreation twice. Do not open another
        // Live recorder in the same failed turn; its caller can perform bounded STT recovery.
        if (reason.startsWith("microphone recovery exhausted") ||
            reason.startsWith("microphone recreation failed") ||
            reason.contains("sent ping but didn\u0027t receive pong")) return false
        if (attempt !in 0..1 || listOf("http 401", "http 402", "http 403", "(1008)",
                "permission", "consent", "device locked", "cancelled", "canceled").any { it in reason }) return false
        val differentModel = selected.isNotBlank() && fallback.isNotBlank() &&
            selected.removePrefix("models/") != fallback.removePrefix("models/")
        if ("http 400" in reason || "http 404" in reason) return attempt == 0 && differentModel
        if ("http 429" in reason || "resource_exhausted" in reason || "quota" in reason) return false
        return true
    }
    fun delayMs(message: String, attempt: Int): Long = if (message.contains("HTTP 429", ignoreCase = true)) 2_000L * attempt.coerceIn(1,2) else if (attempt == 1) 1000L else 2500L
}
