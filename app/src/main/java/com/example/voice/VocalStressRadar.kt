package com.example.voice

import kotlin.math.sqrt
import kotlin.math.roundToInt
import kotlin.math.abs

/** Acoustic pitch estimate only, not emotion, medical diagnosis or identity inference. */
internal object VocalStressRadar {
    data class Reading(val pitchHz: Int = 0, val variationPercent: Int = 0)
    fun pitch(pcm: ByteArray, count: Int, rate: Int): Int {
        if (count !in 2..pcm.size || count % 2 != 0 || rate !in 8000..48000) return 0
        val n = minOf(count / 2, rate / 16)
        val maxLag = rate / 70
        val minLag = rate / 400
        if (n < maxLag * 2) return 0
        val start = count - n * 2
        val x = DoubleArray(n) { i ->
            val j = start + i * 2
            ((pcm[j + 1].toInt() shl 8) or (pcm[j].toInt() and 255)).toShort().toDouble()
        }
        val mean = x.average()
        var energy = 0.0
        for (i in x.indices) { x[i] -= mean; energy += x[i] * x[i] }
        if (sqrt(energy / n) < 420.0) return 0
        val scores = DoubleArray(maxLag + 1)
        for (lag in minLag..maxLag) {
            var cross = 0.0; var left = 0.0; var right = 0.0
            for (i in 0 until n - lag) {
                val a = x[i]; val b = x[i + lag]
                cross += a * b; left += a * a; right += b * b
            }
            scores[lag] = if (left > 0 && right > 0) cross / sqrt(left * right) else 0.0
        }
        val best = scores.maxOrNull() ?: return 0
        if (best < 0.80) return 0
        val lag = (minLag until maxLag).firstOrNull { i ->
            scores[i] >= best * 0.94 && scores[i] >= scores[i - 1] && scores[i] >= scores[i + 1]
        } ?: return 0
        return (rate.toDouble() / lag).roundToInt().takeIf { it in 70..400 } ?: 0
    }
    fun reading(pitch: Int, previous: Int): Reading {
        if (pitch !in 70..400) return Reading()
        val variation = if (previous in 70..400) (100.0 * abs(pitch - previous) / previous).roundToInt().coerceIn(0, 100) else 0
        return Reading(pitch, variation)
    }
    fun nightGain(enabled: Boolean, hour: Int): Float = if (enabled && (hour in 22..23 || hour in 0..5)) 0.45f else 1f
    fun currentNightGain(enabled: Boolean): Float = nightGain(enabled, java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY))
}
