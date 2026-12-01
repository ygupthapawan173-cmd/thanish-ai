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

    @Test fun externalNativePacksCannotBeEnabled() {
        assertFalse(com.example.voice.OfflineHdVoicePacks.externalPacksEnabled)
    }

    @Test fun offlineSpeechNeverFallsBackToNetworkRecognizer() {
        val policy = com.example.voice.OnlineSpeechPolicy
        assertEquals(true, policy.useLocal(true, true, true, 0))
        assertNull(policy.useLocal(true, true, false, 0))
        assertEquals(false, policy.useLocal(false, true, true, 0))
    }

    @Test fun premiumAckRequiresBoundedCanonicalPcm() {
        assertEquals(1000L, AckCachePolicy.premiumDurationMs(GeminiSpeechOutput.wav(ByteArray(48000), 24000)))
        assertNull(AckCachePolicy.premiumDurationMs(GeminiSpeechOutput.wav(ByteArray(4), 24000)))
        assertNull(AckCachePolicy.premiumDurationMs(GeminiSpeechOutput.wav(ByteArray(144000), 24000)))
        assertNull(AckCachePolicy.premiumDurationMs(ByteArray(48044)))
    }
}
