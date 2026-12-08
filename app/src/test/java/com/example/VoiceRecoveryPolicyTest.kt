package com.example

import com.example.voice.VoiceRecoveryPolicy
import org.junit.Assert.*
import org.junit.Test

class VoiceRecoveryPolicyTest {
    @Test fun recoveryIsBounded() {
        for (code in listOf(5,8,11)) {
            assertTrue(VoiceRecoveryPolicy.retryable(code,true,0))
            assertTrue(VoiceRecoveryPolicy.retryable(code,true,1))
            assertFalse(VoiceRecoveryPolicy.retryable(code,true,2))
        }
    }
    @Test fun permissionFailureNeverRetries() { assertFalse(VoiceRecoveryPolicy.retryable(9,true,0)) }
    @Test fun autoModeAlternatesLanguage() {
        assertEquals("te-IN",VoiceRecoveryPolicy.nextLocale("en-IN"))
        assertEquals("en-IN",VoiceRecoveryPolicy.nextLocale("te-IN"))
        assertTrue(VoiceRecoveryPolicy.retryable(7,true,0))
        assertFalse(VoiceRecoveryPolicy.retryable(7,false,0))
    }
    @Test fun mixedLanguageAndRetryEvidenceRemainBounded() {
        val language = com.example.voice.AutoLanguageSession
        try {
            language.reset()
            assertEquals("te-IN", language.recordRecognizedText("ఈరోజు battery health", "invalid"))
            assertEquals("en-IN", language.recordRecognizedText("Open camera", "test"))
            assertEquals("te-IN", language.recordRecognizedText("hello", "te-IN"))
            assertEquals("en-IN", language.recordRecognizedText("", "en_US"))
        } finally { language.reset() }
        val retry = com.example.ai.LiveRetryPolicy
        assertFalse(retry.mayRetry("http 403", 0, "a", "b"))
        assertFalse(retry.mayRetry("HTTP 402", 0, "a", "b"))
        assertFalse(retry.mayRetry("HTTP 429", 0, "a", "a"))
        assertFalse(retry.mayRetry("HTTP 404", 0, "a", ""))
        assertFalse(retry.mayRetry("connection", -1, "a", "b"))
        assertFalse(retry.mayRetry("connection", 2, "a", "b"))
        assertTrue(retry.mayRetry("HTTP 404", 0, "models/a", "b"))
        assertTrue(retry.mayRetry("connection reset", 1, "a", "a"))
    }
}
