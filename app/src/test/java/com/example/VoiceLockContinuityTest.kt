package com.example

import com.example.voice.VoiceLockContinuity
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class VoiceLockContinuityTest {

    @After fun tearDown() = VoiceLockContinuity.end()

    @Test fun armedContinuationExpiresInsteadOfRunningForever() {
        VoiceLockContinuity.begin(1_000L)
        assertTrue(VoiceLockContinuity.active(1_000L))
        assertTrue(VoiceLockContinuity.active(1_000L + VoiceLockContinuity.MAX_CONTINUATION_MS))
        assertFalse(VoiceLockContinuity.active(1_001L + VoiceLockContinuity.MAX_CONTINUATION_MS))
        assertFalse(VoiceLockContinuity.isArmed())
    }

    @Test fun unlockEndsTheContinuationImmediately() {
        VoiceLockContinuity.begin(5_000L)
        assertTrue(VoiceLockContinuity.isArmed())
        VoiceLockContinuity.end()
        assertFalse(VoiceLockContinuity.active(5_000L))
        assertFalse(VoiceLockContinuity.isArmed())
    }

    @Test fun clockResetCannotResurrectAContinuation() {
        VoiceLockContinuity.begin(50_000L)
        assertFalse(VoiceLockContinuity.active(10_000L))
        assertFalse(VoiceLockContinuity.active(50_000L))
    }

    @Test fun idleProcessHasNoContinuation() {
        VoiceLockContinuity.end()
        assertFalse(VoiceLockContinuity.active(0L))
        assertFalse(VoiceLockContinuity.active(1_000_000L))
    }
}
