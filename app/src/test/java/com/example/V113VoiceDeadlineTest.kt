package com.example

import com.example.voice.VoiceSessionDeadlinePolicy as P
import org.junit.Assert.*
import org.junit.Test

class V113VoiceDeadlineTest {
    @Test fun retryConsumesOriginalMonotonicBudget() {
        assertEquals(15000L, P.remaining(20000L, 5000L))
        assertEquals(600L, P.remaining(20000L, 19400L))
        assertFalse(P.canRetry(600L, 600L))
        assertTrue(P.canRetry(601L, 600L))
        assertEquals(0L, P.remaining(20000L, 21000L))
        assertFalse(P.canRetry(0L, 1200L))
    }
    @Test fun stalledCloudSetupAndCaptureExpireWithinBudget() {
        assertFalse(P.cloudExpired(7999L, 15000L, false))
        assertTrue(P.cloudExpired(8000L, 15000L, false))
        assertFalse(P.cloudExpired(8000L, 15000L, true))
        assertTrue(P.cloudExpired(15000L, 15000L, true))
        assertTrue(P.cloudExpired(3000L, 3000L, false))
    }
}
