package com.example

import com.example.voice.AckCachePolicy
import com.example.voice.GeminiSpeechOutput
import org.junit.Assert.*
import org.junit.Test

class V113AckCacheTest {
    @Test fun validNeuralWavAcceptedAndCorruptCacheRejected() {
        val wav = GeminiSpeechOutput.wav(ByteArray(256) { 10 }, 22050)
        assertTrue(AckCachePolicy.validWav(wav))
        assertFalse(AckCachePolicy.validWav(null))
        assertFalse(AckCachePolicy.validWav(ByteArray(256)))
        assertFalse(AckCachePolicy.validWav(wav.copyOf(wav.size - 2)))
        assertFalse(AckCachePolicy.validWav(wav.copyOf().apply { this[40] = 0x7f }))
        assertFalse(AckCachePolicy.validWav(wav.copyOf().apply { this[0] = 0 }))
    }

    @Test fun nativeModelPreflightRejectsMissingAndTruncatedWeights() {
        val dir = java.nio.file.Files.createTempDirectory("voice-preflight").toFile()
        try {
            val pack = com.example.voice.OfflineHdVoicePacks.Pack.TELUGU
            fun problem() = com.example.voice.OfflineHdVoicePacks.invalidFile(dir, pack)
            assertTrue(problem().orEmpty().contains("model.onnx"))
            java.io.File(dir, "model.onnx").writeBytes(ByteArray(1024))
            assertTrue(problem().orEmpty().contains("model.onnx"))
            java.io.File(dir, "model.onnx").writeBytes(ByteArray(1025))
            assertTrue(problem().orEmpty().contains("tokens.txt"))
            java.io.File(dir, "tokens.txt").writeText("అ 1")
            assertNull(problem())
        } finally { dir.deleteRecursively() }
    }
}
