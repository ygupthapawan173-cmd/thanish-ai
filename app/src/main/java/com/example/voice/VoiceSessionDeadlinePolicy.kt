package com.example.voice

/** One monotonic time budget shared by recognition attempts. No wall-clock dependency. */
internal object VoiceSessionDeadlinePolicy {
    const val SETUP_TIMEOUT_MS = 2_500L
    const val FINAL_RESULT_TIMEOUT_MS = 3_500L
    const val END_SILENCE_MS = 2_200L
    fun remaining(deadlineMs: Long, nowMs: Long): Long =
        if (nowMs < 0L || deadlineMs <= nowMs) 0L else deadlineMs - nowMs
    fun canRetry(remainingMs: Long, retryDelayMs: Long): Boolean =
        retryDelayMs >= 0L && remainingMs > retryDelayMs
    fun cloudExpired(elapsedMs: Long, budgetMs: Long, captureStarted: Boolean): Boolean =
        elapsedMs >= budgetMs || (!captureStarted && elapsedMs >= SETUP_TIMEOUT_MS)

    fun cloudPhaseExpired(totalMs: Long, setupMs: Long, budgetMs: Long, captureStarted: Boolean): Boolean =
        totalMs >= budgetMs || (!captureStarted && setupMs >= SETUP_TIMEOUT_MS)

    fun setupFallbackAllowed(error: String, connectedMs: Long, partial: String,
        attemptedModel: String, remainingMs: Long, alreadyRetried: Boolean): Boolean =
        !alreadyRetried && connectedMs == 0L && partial.isBlank() && attemptedModel.isNotBlank() &&
            remainingMs >= 6_500L && (error == "Transcription setup timed out" ||
            error == "Transcription connection failed HTTP 404" ||
            error == "Transcription connection failed HTTP 503" ||
            error == "Transcription provider rejected session (code 404)" ||
            error == "Transcription provider rejected session (code 503)")

    fun finalResultExpired(nowMs: Long, finalizingAtMs: Long): Boolean =
        finalizingAtMs > 0L && nowMs >= finalizingAtMs && nowMs - finalizingAtMs >= FINAL_RESULT_TIMEOUT_MS

    /** Recapture, never replay an incomplete transcript; no quota/auth retries. */
    fun finalRecaptureAllowed(error: String, attemptedModel: String, remainingMs: Long, alreadyRetried: Boolean): Boolean =
        !alreadyRetried && attemptedModel.isNotBlank() && remainingMs >= 6_500L &&
            error in setOf("Transcription final result timed out", "Transcription completed without text")

    fun transcriptionText(input: org.json.JSONObject?): String {
        if (input == null) return ""
        val text = input.optString("text")
        if (text.isNotBlank()) return text.take(2000)
        val parts = input.optJSONArray("parts") ?: return ""
        val joined = StringBuilder()
        for (i in 0 until minOf(parts.length(), 128)) {
            val part = parts.optJSONObject(i)?.optString("text").orEmpty()
            if (part.isBlank()) continue
            if (joined.isNotEmpty() && joined.length < 2000) joined.append(' ')
            val room = 2000 - joined.length
            if (room <= 0) break
            joined.append(part.take(room))
        }
        return joined.toString()
    }

    fun mergeTranscript(target: StringBuilder, text: String) {
        if (text.isBlank()) return
        val old = target.toString()
        if (old == text || old.endsWith(text)) return
        if (text.startsWith(old)) target.clear()
        val room = 2000 - target.length
        if (room > 0) target.append(text.take(room))
    }
}
