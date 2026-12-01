package com.example.voice

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Validate the canonical PCM WAV emitted by the local neural voice engine before caching. */
internal object AckCachePolicy {
    // Version the generated phrase so the old pronunciation is not reused after upgrading.
    fun premiumFileName(voice: String): String = "premium_yes_boss_v2_" + VoiceSpeechPolicy.geminiVoice(voice) + ".wav"
    const val MAX_PREMIUM_BYTES = 192_044L
    const val AUTO_RETRY_MS = 300_000L
    fun canAutoPrepare(lastAttemptMs: Long?, nowMs: Long): Boolean =
        nowMs >= 0L && (lastAttemptMs == null || (nowMs >= lastAttemptMs && nowMs - lastAttemptMs >= AUTO_RETRY_MS))

    // Maximum 2 seconds of canonical mono PCM. Preserve bounded wake handoff.
    fun premiumDurationMs(bytes: ByteArray?): Long? {
        if (!validWav(bytes) || bytes == null) return null
        val rate = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getInt(24)
        val duration = (bytes.size - 44L) * 1000L / (rate * 2L)
        return duration.takeIf { it in 250L..2000L }
    }

    fun validWav(bytes: ByteArray?): Boolean {
        if (bytes == null || bytes.size !in 46..2_000_000 || bytes.size % 2 != 0) return false
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        fun tag(offset: Int, expected: String) = expected.indices.all { bytes[offset + it] == expected[it].code.toByte() }
        val rate = b.getInt(24)
        return tag(0, "RIFF") && tag(8, "WAVEfmt ") && tag(36, "data") &&
            b.getInt(4) == bytes.size - 8 && b.getInt(16) == 16 &&
            b.getShort(20).toInt() == 1 && b.getShort(22).toInt() == 1 &&
            rate in 8000..48000 && b.getInt(28) == rate * 2 &&
            b.getShort(32).toInt() == 2 && b.getShort(34).toInt() == 16 &&
            b.getInt(40) == bytes.size - 44
    }
}
