package com.example
import com.example.voice.VoiceHealthPolicy
import com.example.ai.GeminiCompatibility
import org.junit.Test
import org.junit.Assert.*
class EliteCamVoiceRestoreTest {
    @org.junit.Test fun nativeWakeGreetingIsOneTextTurn() {
        val content = com.example.ai.LiveSearchProtocol.wakeGreetingFrame().getJSONObject("clientContent")
        org.junit.Assert.assertTrue(content.getBoolean("turnComplete"))
        val turn = content.getJSONArray("turns").getJSONObject(0)
        org.junit.Assert.assertEquals("user", turn.getString("role"))
        org.junit.Assert.assertEquals("Hey Jarvis", turn.getJSONArray("parts").getJSONObject(0).getString("text"))
    }

    @Test fun lockedVoiceNeedsSeparateConsentAndFreshWake() {
        val p = com.example.voice.HandsFreeWakePolicy
        assertTrue(p.lockedConversationAllowed(true, true, true, true, true, false))
        assertFalse(p.lockedConversationAllowed(true, true, false, true, true, false))
        assertFalse(p.lockedConversationAllowed(false, true, true, true, true, false))
        assertFalse(p.lockedConversationAllowed(true, false, true, true, true, false))
        assertFalse(p.lockedConversationAllowed(true, true, true, false, true, false))
        assertFalse(p.lockedConversationAllowed(true, true, true, true, false, false))
        assertFalse(p.lockedConversationAllowed(true, true, true, true, true, true))
        assertFalse(p.onlineConversationAllowed(false, false, true))
        assertTrue(p.onlineConversationAllowed(false, true, true))
        assertFalse(p.onlineConversationAllowed(false, true, false))
        assertFalse(p.onlineConversationAllowed(true, true, false))
        assertTrue(p.onlineConversationAllowed(true, false, false))
        assertFalse(p.localActionAllowed(false, true, false))
        assertFalse(p.localActionAllowed(true, true, false))
        assertFalse(p.localActionAllowed(true, false, true))
        assertTrue(p.localActionAllowed(true, false, false))
        assertTrue(p.BACKGROUND_COMMAND_CAPTURE_MS > p.COMMAND_CAPTURE_MS)
        assertTrue(p.BACKGROUND_COMMAND_DEADLINE_MS > p.BACKGROUND_COMMAND_CAPTURE_MS)
    }

    @Test fun voskFinalWakeRejectsPartialAndWeakJarvisWords() {
        assertFalse(com.example.voice.AudioCapturePolicy.acceptsFinalJarvisWord(false, 0.99))
        assertFalse(com.example.voice.AudioCapturePolicy.acceptsFinalJarvisWord(true, 0.69))
        assertFalse(com.example.voice.AudioCapturePolicy.acceptsFinalJarvisWord(true, Double.NaN))
        assertFalse(com.example.voice.AudioCapturePolicy.acceptsFinalJarvisWord(true, 1.01))
        assertTrue(com.example.voice.AudioCapturePolicy.acceptsFinalJarvisWord(true, 0.70))
        assertTrue(com.example.voice.AudioCapturePolicy.acceptsFinalJarvisWord(true, 0.95))
    }
    @Test fun eliteCamFinalGrammarAndConfidenceAreEnforced() {
        val p = com.example.voice.AudioCapturePolicy
        assertFalse(p.acceptsEliteWake(false, "hey jarvis", listOf("hey" to 0.99, "jarvis" to 0.99)))
        assertTrue(p.acceptsEliteWake(true, "hey jarvis", listOf("hey" to 0.60, "jarvis" to 0.80)))
        assertFalse(p.acceptsEliteWake(true, "hey jarvis", listOf("hey" to 0.99, "jarvis" to 0.69)))
        assertFalse(p.acceptsEliteWake(true, "hey jarvis", listOf("hey" to 0.20, "jarvis" to 0.80)))
        assertFalse(p.acceptsEliteWake(true, "jarvis", listOf("jarvis" to 0.74)))
        assertTrue(p.acceptsEliteWake(true, "jarvis", listOf("jarvis" to 0.75)))
        assertFalse(p.acceptsEliteWake(true, "hello jarvis extra", listOf("hello" to 1.0, "jarvis" to 1.0, "extra" to 1.0)))
        assertFalse(p.acceptsEliteWake(true, "hey jarvis", listOf("hey" to Double.NaN, "jarvis" to 0.99)))
    }
    @Test fun customWakeRequiresExactFinalPhraseAndStrongConfidence() {
        val p = com.example.voice.AudioCapturePolicy
        assertEquals("hello captain", p.normalizeCustomWake(" HELLO  Captain "))
        assertEquals("", p.normalizeCustomWake("captain"))
        // Telugu is opt-in and must never be accepted through the English recognizer.
        val telugu = "హలో కెప్టెన్"
        val teluguWords = listOf("హలో" to 0.90, "కెప్టెన్" to 0.92)
        assertEquals(telugu, p.normalizeCustomWake(telugu))
        assertFalse(p.acceptsConfiguredWake(true, telugu, teluguWords, telugu))
        assertTrue(p.acceptsTeluguWake(true, telugu, teluguWords, telugu))
        assertFalse(p.acceptsTeluguWake(false, telugu, teluguWords, telugu))
        assertFalse(p.acceptsTeluguWake(true, telugu, listOf("హలో" to 0.79, "కెప్టెన్" to 0.99), telugu))
        assertFalse(p.acceptsTeluguWake(true, telugu, teluguWords, "హలో మిత్రమా"))
        assertEquals("", p.normalizeCustomWake("హలో captain"))
        assertTrue(p.acceptsConfiguredWake(true, "hey jarvis", listOf("hey" to 0.60, "jarvis" to 0.80), telugu))
        val words = listOf("hello" to 0.90, "captain" to 0.90)
        assertTrue(p.acceptsConfiguredWake(true, "hello captain", words, "hello captain"))
        assertFalse(p.acceptsConfiguredWake(false, "hello captain", words, "hello captain"))
        assertFalse(p.acceptsConfiguredWake(true, "hello captain", listOf("hello" to 0.99, "captain" to 0.69), "hello captain"))
        assertFalse(p.acceptsConfiguredWake(true, "hello captain", words, ""))
        assertTrue(p.acceptsConfiguredWake(true, "hey jarvis", listOf("hey" to 0.60, "jarvis" to 0.80), "hello captain"))
    }
    @Test fun continuousWakeOnlyRecoversActualPcmStall() {
        val p = com.example.voice.AudioCapturePolicy
        assertFalse(p.wakeCaptureStalled(0L, 90_000L))
        assertFalse(p.wakeCaptureStalled(20_000L, 19_000L))
        assertFalse(p.wakeCaptureStalled(20_000L, 27_999L))
        assertTrue(p.wakeCaptureStalled(20_000L, 28_000L))
        // Ten minutes of continuous silent frames are still valid PCM.
        assertFalse(p.wakeCaptureStalled(619_900L, 620_000L))
    }
    @Test fun zeroFramesAndDeadRecorderAreDetected() {
        assertFalse(VoiceHealthPolicy.stalled(12000,11900,0))
        assertTrue(VoiceHealthPolicy.stalled(12001,11900,0))
        assertTrue(VoiceHealthPolicy.stalled(9000,0,0))
        assertFalse(VoiceHealthPolicy.stalled(18000,17999,17900))
    }
    @Test fun cloudPrivacy() {
        assertTrue(VoiceHealthPolicy.canUseCloud(false,false,false))
        assertFalse(VoiceHealthPolicy.canUseCloud(true,false,false))
        assertFalse(VoiceHealthPolicy.canUseCloud(false,true,false))
        assertFalse(VoiceHealthPolicy.canUseCloud(false,false,true))
    }
    @Test fun capabilityRetryIsNotAuthenticationRetry() {
        assertTrue(GeminiCompatibility.canDowngrade("HTTP 400: model does not support tools",true,false))
        assertFalse(GeminiCompatibility.canDowngrade("HTTP 400: invalid API key",true,false))
        assertFalse(GeminiCompatibility.canDowngrade("HTTP 400: model does not support tools",true,true))
        assertTrue(GeminiCompatibility.tryAnotherModel("HTTP 502: bad gateway"))
        assertFalse(GeminiCompatibility.tryAnotherModel("HTTP 403: forbidden"))
    }
}
