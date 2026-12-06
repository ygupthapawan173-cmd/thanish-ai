package com.example.voice

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.*

/** 256-point Hann-window radix-2 FFT, 16 frequency bands; never opens another microphone. */
object AudioSpectrumBus {
    data class Frame(val bands: List<Float> = List(16) { 0f }, val playback: Boolean = false, val time: Long = 0L,
        val vocalPitchHz: Int = 0, val pitchVariationPercent: Int = 0, val pitchAtMs: Long = 0L)
    private var lastPitchAtMs = 0L
    private var lastPitchHz = 0
    private val fftWindow = DoubleArray(256) { 0.5 - 0.5 * cos(2.0 * PI * it / 255) }
    private val fftCos = DoubleArray(256) { cos(-2.0 * PI * it / 256) }
    private val fftSin = DoubleArray(256) { sin(-2.0 * PI * it / 256) }
    private val _frame = MutableStateFlow(Frame())
    val frame = _frame.asStateFlow()
    @Synchronized fun feed(pcm: ByteArray, size: Int, rate: Int, playback: Boolean) {
        if (!com.example.control.AgentHudBus.isAppInForeground.value) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - _frame.value.time < 40L && _frame.value.playback == playback) return
        if (!playback && _frame.value.playback && now - _frame.value.time < 180L) return
        val bands = analyze(pcm, size, rate)
        if (playback) {
            lastPitchAtMs = 0L
            lastPitchHz = 0
            _frame.value = Frame(bands, true, now)
        } else {
            val old = _frame.value
            val reading = if (lastPitchAtMs == 0L || now - lastPitchAtMs >= 250L) {
                val pitch = VocalStressRadar.pitch(pcm, size, rate)
                val result = VocalStressRadar.reading(pitch, lastPitchHz)
                lastPitchAtMs = now
                lastPitchHz = pitch
                result
            } else VocalStressRadar.Reading(old.vocalPitchHz, old.pitchVariationPercent)
            _frame.value = Frame(bands, false, now, reading.pitchHz, reading.variationPercent, lastPitchAtMs)
        }
    }
    @Synchronized fun feedVisualizer(fft: ByteArray) {
        if (!com.example.control.AgentHudBus.isAppInForeground.value) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (fft.size < 32 || now - _frame.value.time < 40L) return
        val bins = fft.size / 2
        val values = List(16) { b ->
            val lo = (1 + b * (bins - 1) / 16).coerceAtMost(bins-1)
            val hi = (1 + (b+1) * (bins-1) / 16).coerceIn(lo+1,bins)
            var sum = 0.0
            for (k in lo until hi) { val re = fft[2*k].toDouble(); val im = fft[2*k+1].toDouble(); sum += re*re+im*im }
            (sqrt(sum / (hi-lo)) / 64.0).toFloat().coerceIn(0f,1f)
        }
        lastPitchAtMs = 0L
        lastPitchHz = 0
        _frame.value = Frame(values, true, now)
    }
    fun analyze(pcm: ByteArray, size: Int, rate: Int): List<Float> {
        val n = 256
        val available = minOf(size, pcm.size) / 2
        if (available < n || rate <= 0) return List(16) { 0f }
        val re = DoubleArray(n); val im = DoubleArray(n)
        for (i in 0 until n) {
            val offset = (available - n + i) * 2
            val v = ((pcm[offset+1].toInt() shl 8) or (pcm[offset].toInt() and 255)).toShort() / 32768.0
            val k = Integer.reverse(i) ushr 24
            re[k] = v * fftWindow[i]
        }
        var len = 2
        while (len <= n) {
            val half = len / 2
            for (i in 0 until n step len) for (j in 0 until half) {
                val twiddle = j * n / len
                val c = fftCos[twiddle]; val s = fftSin[twiddle]
                val k = i+j; val l=k+half
                val x=re[l]*c-im[l]*s; val y=re[l]*s+im[l]*c
                re[l]=re[k]-x; im[l]=im[k]-y; re[k]+=x; im[k]+=y
            }
            len *= 2
        }
        return List(16) { b ->
            val lo = (1 + b * 4).coerceAtMost(n/2-1)
            val hi = (lo + 4).coerceAtMost(n/2)
            var energy = 0.0
            for (i in lo until hi) energy += re[i]*re[i]+im[i]*im[i]
            (sqrt(energy) / (n * 0.1)).toFloat().coerceIn(0f, 1f)
        }
    }
}
