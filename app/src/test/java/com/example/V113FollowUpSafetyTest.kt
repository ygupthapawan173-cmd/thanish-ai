package com.example

import com.example.voice.ForegroundFollowUpPolicy
import org.junit.Assert.*
import org.junit.Test

class V113FollowUpSafetyTest {
    @Test fun foregroundRearmRejectsPrivacyAndConcurrentOwners() {
        fun allowed(enabled: Boolean = true, muted: Boolean = false, foreground: Boolean = true,
                    thinking: Boolean = false, live: Boolean = false, mic: Boolean = false,
                    tts: Boolean = false, turns: Int = 5) =
            ForegroundFollowUpPolicy.canRearm(enabled, muted, foreground, thinking, live, mic, tts, turns)
        assertTrue(allowed())
        assertFalse(allowed(enabled = false))
        assertFalse(allowed(muted = true))
        assertFalse(allowed(foreground = false))
        assertFalse(allowed(thinking = true))
        assertFalse(allowed(live = true))
        assertFalse(allowed(mic = true))
        assertFalse(allowed(tts = true))
        assertFalse(allowed(turns = 0))
        assertFalse(allowed(turns = 6))
        for (turn in 1..5) assertTrue(allowed(turns = turn))
    }
}
