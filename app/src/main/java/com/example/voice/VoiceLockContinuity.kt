package com.example.voice

/**
 * Bounded process-wide hand-off for a turn that was already authorized before the
 * screen locked or turned off.
 *
 * Every consumer must still re-check cloud consent, privacy mute, lock-screen
 * opt-in and MicLease ownership. This flag only prevents the screen transition
 * from tearing down an in-flight microphone / Live / TTS session; it never starts
 * a new capture session and expires on its own so a lost unlock cannot leave an
 * indefinite background microphone.
 */
object VoiceLockContinuity {
    /** Hard ceiling for a lock continuation; the owner re-arms on every new turn. */
    const val MAX_CONTINUATION_MS = 10L * 60L * 1000L

    @Volatile private var startedAtMs = 0L

    fun begin(nowMs: Long) {
        startedAtMs = nowMs
    }

    fun active(nowMs: Long, maxMs: Long = MAX_CONTINUATION_MS): Boolean {
        val start = startedAtMs
        if (start == 0L) return false
        val elapsed = nowMs - start
        if (elapsed < 0L || elapsed > maxMs) {
            startedAtMs = 0L
            return false
        }
        return true
    }

    fun isArmed(): Boolean = startedAtMs != 0L

    fun end() {
        startedAtMs = 0L
    }
}
