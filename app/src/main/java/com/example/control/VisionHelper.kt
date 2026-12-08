package com.example.control

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import android.util.Base64
import com.example.ai.EngineId
import com.example.ai.MasterIntelligenceCore
import java.io.ByteArrayOutputStream

object VisionHelper {
    private const val MAX_CODE_DIMENSION = 2048
    internal data class DecodedCode(val format: String, val text: String)

    /** Pure bounded pixel decoder. Never follows a link or interprets a payload as a command. */
    internal fun decodeCodePixels(width: Int, height: Int, pixels: IntArray): DecodedCode? {
        if (width !in 1..MAX_CODE_DIMENSION || height !in 1..MAX_CODE_DIMENSION ||
            pixels.size != width * height) return null
        val source = RGBLuminanceSource(width, height, pixels)
        val reader = MultiFormatReader()
        val hints = mapOf<DecodeHintType, Any>(DecodeHintType.TRY_HARDER to true)
        for (luminance in listOf(source, source.invert())) {
            try {
                val result = reader.decode(BinaryBitmap(HybridBinarizer(luminance)), hints)
                val text = result.text ?: return null
                if (text.isNotEmpty()) return DecodedCode(result.barcodeFormat.name, text)
            } catch (_: com.google.zxing.ReaderException) {
                // Try inverted contrast; absence of a result is not a guessed code.
            } finally { reader.reset() }
        }
        return null
    }

    internal fun decodeAttachedCode(base64: String): DecodedCode? {
        if (!VisionEncodingPolicy.acceptsJpegPayload(base64)) return null
        return runCatching {
            val bytes = Base64.decode(base64, Base64.NO_WRAP)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0 ||
                bounds.outWidth > 16384 || bounds.outHeight > 16384) return null
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > MAX_CODE_DIMENSION) sample *= 2
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
                BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 })
                ?: return null
            try {
                if (bitmap.width !in 1..MAX_CODE_DIMENSION || bitmap.height !in 1..MAX_CODE_DIMENSION) return null
                val pixels = IntArray(bitmap.width * bitmap.height)
                bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                decodeCodePixels(bitmap.width, bitmap.height, pixels)
            } finally { bitmap.recycle() }
        }.getOrNull()
    }

    /** Only bounded, redacted text leaves the local decoder. No credentials or automatic actions. */
    internal fun codeReply(decoded: DecodedCode?, telugu: Boolean): String {
        if (decoded == null) return if (telugu) "QR / barcode చదవలేకపోయాను. స్పష్టమైన ఫోటోతో మళ్లీ ప్రయత్నించండి."
            else "No readable QR or barcode detected. Try a clearer photo."
        val raw = decoded.text
        val sensitive = raw.trimStart().startsWith("WIFI:", true) ||
            raw.trimStart().startsWith("otpauth:", true) ||
            raw.any { it.isISOControl() } ||
            com.example.security.DiagnosticRedaction.clean(raw) != raw
        val value = when {
            sensitive -> if (telugu) "[ప్రైవేట్ లేదా నియంత్రణ డేటా దాచబడింది]" else "[Private or control data hidden]"
            raw.length > 512 -> if (telugu) "[512 అక్షరాలకు మించిన డేటా చూపించలేదు]" else "[Payload exceeds 512 characters; not displayed]"
            else -> raw
        }
        return if (telugu) "పరికరంలో ${decoded.format} డీకోడ్ అయింది: $value. లింక్ తెరవలేదు; ఏ చర్య చేయలేదు."
            else "Locally decoded ${decoded.format}: $value. No link opened and no action performed."
    }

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
            val qualitySteps = listOf(effectiveQuality.coerceIn(1, 100), minOf(effectiveQuality, 70).coerceIn(1, 100), minOf(effectiveQuality, 50).coerceIn(1, 100)).distinct()
            var usedQuality = qualitySteps.first()
            for (candidate in qualitySteps) {
                out.reset()
                check(scaled.compress(Bitmap.CompressFormat.JPEG, candidate, out)) { "Image encoding failed" }
                usedQuality = candidate
                if (VisionEncodingPolicy.acceptsSize(out.size())) break
            }
            require(VisionEncodingPolicy.acceptsSize(out.size())) { "Encoded image exceeds safe size; reduce image dimensions" }
            val encoded = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
            val elapsedMs = ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(1L)
            MasterIntelligenceCore.recordSuccess(
                EngineId.VISION,
                elapsedMs,
                "${width}x$height q=$usedQuality (${out.size() / 1024}KB)"
            )
            return encoded
        } finally { if (scaled !== bitmap) scaled.recycle() }
    }
}
