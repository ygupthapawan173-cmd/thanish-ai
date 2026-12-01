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
    @Test fun premiumCacheVersionAndVoiceIdentityAreDistinct() {
        assertEquals("premium_yes_boss_live_v3_Puck.wav", AckCachePolicy.premiumFileName("Puck"))
        assertEquals("premium_yes_boss_live_v3_Charon.wav", AckCachePolicy.premiumFileName("Charon"))
        assertEquals(AckCachePolicy.premiumFileName("Puck"), AckCachePolicy.premiumFileName("../invalid"))
        assertTrue(AckCachePolicy.canAutoPrepare(null, 0L))
        assertFalse(AckCachePolicy.canAutoPrepare(10L, 300_009L))
        assertTrue(AckCachePolicy.canAutoPrepare(10L, 300_010L))
        assertFalse(AckCachePolicy.canAutoPrepare(100L, 1L))
        assertTrue(com.example.voice.VoiceSpeechPolicy.geminiPrompt("Yes Boss.", "en-IN").contains("under two seconds"))
    }
    @Test fun liveGreetingTrimsOnlySilenceAndRejectsUnsafeAudio() {
        val pcm = java.nio.ByteBuffer.allocate(144000).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        for (i in 24000 until 48000) pcm.putShort(i * 2, 1000.toShort())
        val trimmed = requireNotNull(AckCachePolicy.trimLivePcm(pcm.array()))
        assertEquals(27840 * 2, trimmed.size)
        assertEquals(1160L, AckCachePolicy.premiumDurationMs(GeminiSpeechOutput.wav(trimmed, 24000)))
        assertNull(AckCachePolicy.trimLivePcm(ByteArray(48000)))
        assertNull(AckCachePolicy.trimLivePcm(ByteArray(144000) { 20 }))
        assertNull(AckCachePolicy.trimLivePcm(ByteArray(192002)))
        assertNull(AckCachePolicy.trimLivePcm(ByteArray(5)))
    }
}
