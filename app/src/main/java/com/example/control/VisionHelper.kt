package com.example.control

import android.graphics.Bitmap
import android.util.Base64
import com.example.ai.EngineId
import com.example.ai.MasterIntelligenceCore
import java.io.ByteArrayOutputStream

object VisionHelper {
    fun bitmapToBase64Jpeg(
        bitmap: Bitmap,
        maxDimension: Int = -1,
        quality: Int = -1,
        highDetailText: Boolean = false
    ): String {
        val startedNs = System.nanoTime()
        require(!bitmap.isRecycled) { "Image is no longer available" }
        val profile = VisionEncodingPolicy.adaptiveProfile(MasterIntelligenceCore.currentBudget(), highDetailText)
        val effectiveMaxDim = if (maxDimension > 0) maxDimension else profile.maxDimension
        val effectiveQuality = if (quality > 0) quality else profile.jpegQuality
        val (width, height) = VisionEncodingPolicy.dimensions(bitmap.width, bitmap.height, effectiveMaxDim)
        val scaled = if (width != bitmap.width || height != bitmap.height) {
            Bitmap.createScaledBitmap(
                bitmap,
                width,
                height,
                true
            )
        } else bitmap

        val out = ByteArrayOutputStream()
        try {
            check(scaled.compress(Bitmap.CompressFormat.JPEG, effectiveQuality.coerceIn(1, 100), out)) { "Image encoding failed" }
            require(VisionEncodingPolicy.acceptsSize(out.size())) { "Encoded image exceeds safe size; reduce image quality" }
            val encoded = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
            val elapsedMs = ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(1L)
            MasterIntelligenceCore.recordSuccess(
                EngineId.VISION,
                elapsedMs,
                "${width}x$height q=$effectiveQuality (${out.size() / 1024}KB)"
            )
            return encoded
        } finally { if (scaled !== bitmap) scaled.recycle() }
    }
}
