package com.example.voice

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Adaptive acoustic preprocessor: DC-offset removal, noise-floor tracking,
 * and bounded gain normalization for noisy Telugu/English capture.
 */
internal class AdaptiveAcousticProcessor {
    private var dcOffset = 0f
    private var noiseFloorRms = 0.004f

    fun processFrame(samples: FloatArray): Float {
        if (samples.isEmpty()) return 0f
        var sum = 0f
        for (s in samples) sum += s
        val mean = sum / samples.size
        dcOffset = dcOffset * 0.9f + mean * 0.1f

        var sq = 0f
        for (i in samples.indices) {
            val cleaned = samples[i] - dcOffset
            samples[i] = cleaned
            sq += cleaned * cleaned
        }
        val rms = sqrt(sq / samples.size)
        if (rms < noiseFloorRms * 1.8f) {
            noiseFloorRms = (noiseFloorRms * 0.92f + rms * 0.08f).coerceIn(0.001f, 0.05f)
        }
        val gateThreshold = noiseFloorRms * 1.25f
        val gain = if (rms in 0.002f..0.18f) (0.20f / rms).coerceAtMost(3.5f) else 1.0f
        for (i in samples.indices) {
            val v = samples[i]
            val gated = if (abs(v) < gateThreshold) v * 0.25f else v
            samples[i] = (gated * gain).coerceIn(-0.98f, 0.98f)
        }
        return rms
    }
}

/** 16 kHz mono PCM16 little-endian -> stateful 512-sample windows with 64 samples of context. */
internal class PcmVadWindow {
    private val frame = FloatArray(512)
    private val context = FloatArray(64)
    private val acoustic = AdaptiveAcousticProcessor()
    private var used = 0
    private var lowByte = -1
    var lastFrameRms: Float = 0f
        private set

    fun feed(bytes: ByteArray, length: Int, consume: (FloatArray) -> Unit) {
        require(length in 0..bytes.size)
        for (i in 0 until length) {
            val b = bytes[i].toInt() and 255
            if (lowByte < 0) { lowByte = b; continue }
            frame[used++] = ((b shl 8) or lowByte).toShort() / 32768f
            lowByte = -1
            if (used == frame.size) {
                lastFrameRms = acoustic.processFrame(frame.copyOf())
                val input = FloatArray(576)
                context.copyInto(input)
                frame.copyInto(input, 64)
                frame.copyInto(context, 0, 448, 512)
                used = 0
                consume(input)
            }
        }
    }
}

/** Kotlin PCM energy VAD; same capture thresholds and hangover. */
internal class KotlinPcmVad() : AutoCloseable {
    private val processor = AdaptiveAcousticProcessor()
    private val frame = FloatArray(512)
    private var used = 0
    private var hangover = 0
    private var closed = false

    @Synchronized
    fun update(pcm: ByteArray, size: Int): Boolean {
        if (closed) return false
        val limit = minOf(size, pcm.size)
        var i = 0
        while (i + 1 < limit) {
            frame[used++] = ((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 255)).toShort() / 32768f
            i += 2
            if (used == frame.size) {
                val rms = processor.processFrame(frame)
                if (rms > 0.012f) hangover = 8 else if (hangover > 0) hangover--
                used = 0
            }
        }
        return hangover > 0
    }
    @Synchronized
    override fun close() { closed = true; used = 0; hangover = 0 }

}
