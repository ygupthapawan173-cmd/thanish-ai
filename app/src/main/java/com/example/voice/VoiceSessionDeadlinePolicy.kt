package com.example.voice

/** One monotonic time budget shared by recognition attempts. No wall-clock dependency. */
internal object VoiceSessionDeadlinePolicy {
    fun remaining(deadlineMs: Long, nowMs: Long): Long = (deadlineMs - nowMs).coerceAtLeast(0L)
    fun canRetry(remainingMs: Long, retryDelayMs: Long): Boolean =
        retryDelayMs >= 0L && remainingMs > retryDelayMs
    fun cloudExpired(elapsedMs: Long, budgetMs: Long, captureStarted: Boolean): Boolean =
        elapsedMs >= budgetMs || (!captureStarted && elapsedMs >= 8_000L)
}
