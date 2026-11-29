package com.example.voice

/** Shared foreground rearm gate. Live connection setup owns the session as well as connected audio. */
object ForegroundFollowUpPolicy {
    fun canRearm(enabled: Boolean, muted: Boolean, foreground: Boolean, thinking: Boolean,
                 liveBusy: Boolean, micBusy: Boolean, ttsBusy: Boolean, turnsRemaining: Int): Boolean =
        enabled && !muted && foreground && !thinking && !liveBusy && !micBusy && !ttsBusy && turnsRemaining in 1..5
}
