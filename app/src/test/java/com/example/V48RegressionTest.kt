package com.example

import com.example.ai.LiveRetryPolicy
import com.example.omega.WakeRetryPolicy
import com.example.voice.VoiceRecoveryPolicy
import org.junit.Assert.*
import org.junit.Test

class V48RegressionTest {
    @Test fun speechLocale() {
        assertEquals("te-IN", VoiceRecoveryPolicy.localeFromText("నమస్తే", "en-IN"))
        assertEquals("en-IN", VoiceRecoveryPolicy.localeFromText("hello", "te-IN"))
    }

    @Test fun wakeRetry() {
        assertEquals(1000L, WakeRetryPolicy.delayMs(1))
        assertEquals(32000L, WakeRetryPolicy.delayMs(100))
    }

    @Test fun liveRetry() {
        assertTrue(LiveRetryPolicy.mayRetry("HTTP 400", 0, "a", "b"))
        assertFalse(LiveRetryPolicy.mayRetry("HTTP 400", 0, "models/b", "b"))
        assertFalse(LiveRetryPolicy.mayRetry("HTTP 401", 0, "a", "b"))
        assertEquals(30000L, LiveRetryPolicy.delayMs("HTTP 429", 2))
    }


}
