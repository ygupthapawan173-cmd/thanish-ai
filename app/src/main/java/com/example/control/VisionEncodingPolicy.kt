package com.example.control

import com.example.ai.ComputeBudget

internal data class VisionProfile(val maxDimension: Int, val jpegQuality: Int)

internal object VisionEncodingPolicy {
    const val MAX_JPEG_BYTES = 4 * 1024 * 1024

    fun adaptiveProfile(budget: ComputeBudget, highDetailText: Boolean = false): VisionProfile = when (budget) {
        ComputeBudget.FULL -> if (highDetailText) VisionProfile(1280, 84) else VisionProfile(1024, 78)
        ComputeBudget.BALANCED -> if (highDetailText) VisionProfile(1024, 78) else VisionProfile(896, 72)
        ComputeBudget.ECO -> VisionProfile(768, 68)
        ComputeBudget.THERMAL_GUARD -> VisionProfile(640, 62)
    }

    fun dimensions(width: Int, height: Int, maximum: Int): Pair<Int, Int> {
        require(width > 0 && height > 0)
        val scale = minOf(1.0, maximum.coerceIn(128, 2048).toDouble() / maxOf(width, height))
        return (width * scale).toInt().coerceAtLeast(1) to (height * scale).toInt().coerceAtLeast(1)
    }
    fun acceptsSize(size: Int): Boolean = size in 1..MAX_JPEG_BYTES
}
