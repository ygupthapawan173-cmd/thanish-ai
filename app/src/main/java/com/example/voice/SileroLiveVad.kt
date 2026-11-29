package com.example.voice

import android.content.Context

/** Compatibility adapter for capture VAD. Uses Kotlin PCM energy tracking, not a native model. */
internal class SileroLiveVad private constructor() : AutoCloseable {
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

    companion object {
        fun open(context: Context): SileroLiveVad = SileroLiveVad()
    }
}
