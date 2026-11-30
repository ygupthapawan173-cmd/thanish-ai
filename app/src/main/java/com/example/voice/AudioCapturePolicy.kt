package com.example.voice

/** Shared bounded recovery rules for PCM capture and wake confidence. */
internal object AudioCapturePolicy {
    // Three seconds of PCM while a consented speech session connects; never persisted.
    const val PRECONNECT_SECONDS = 3
    fun speechEnergy(rms: Double, floor: Double): Boolean = rms.isFinite() && floor.isFinite() && rms > maxOf(90.0, floor * 1.65)
    fun nextNoiseFloor(rms: Double, floor: Double): Double = if (rms.isFinite()) (floor * 0.95 + rms * 0.05).coerceIn(20.0, 600.0) else floor
    const val MAX_EMPTY_READS = 100
    const val EMPTY_READ_DELAY_MS = 20L
    fun validPcmRead(read: Int, capacity: Int) = read > 0 && read <= capacity && read % 2 == 0
    fun emptyReadLimit(count: Int) = count >= MAX_EMPTY_READS
    fun wakeThreshold(sensitivity: Float): Double {
        val safe = if (sensitivity.isFinite()) sensitivity.coerceIn(0.2f, 1f) else 0.5f
        return (0.85 - 0.35 * safe.toDouble()).coerceIn(0.5, 0.8)
    }
    fun confidenceAccepted(confidence: Double, threshold: Double) =
        confidence.isFinite() && threshold.isFinite() && confidence in 0.0..1.0 && threshold in 0.0..1.0 && confidence >= threshold
    // Vosk word confidence is meaningful only for a finalized hypothesis.
    fun acceptsFinalJarvisWord(final: Boolean, confidence: Double) =
        final && confidenceAccepted(confidence, 0.70)
    fun ownerWakeAllowed(filterEnabled: Boolean, verified: Boolean) = !filterEnabled || verified
}

/** Capture-thread-only FIFO. Bounded memory, chronological frames, no disk or retained audio. */
internal class PreconnectPcmBuffer(private val maxBytes: Int) {
    private val frames = ArrayDeque<ByteArray>()
    private var bytes = 0
    fun offer(pcm: ByteArray, count: Int) {
        if (!AudioCapturePolicy.validPcmRead(count, pcm.size) || count > maxBytes) return
        while (bytes + count > maxBytes && frames.isNotEmpty()) bytes -= frames.removeFirst().size
        frames.addLast(pcm.copyOf(count))
        bytes += count
    }
    fun drain(send: (ByteArray) -> Boolean): Boolean {
        while (frames.isNotEmpty()) {
            val frame = frames.removeFirst()
            bytes -= frame.size
            if (!send(frame)) { frames.clear(); bytes = 0; return false }
        }
        return true
    }
}
