package com.example.security

import com.example.ai.EngineId
import com.example.ai.MasterIntelligenceCore

internal object DiagnosticRedaction {
    private val secret = Regex("(?i)(?:github_pat_[A-Za-z0-9_]{16,}|gh[pousr]_[A-Za-z0-9]{16,}|AIza[0-9A-Za-z_-]{25,}|sk-[A-Za-z0-9_-]{16,}|Bearer\\s+[^\\s,;]+)")
    fun clean(text: String): String = secret.replace(text, "[REDACTED]")
}

/**
 * Security Engine runtime validation policy: verifies privacy gates,
 * lock-screen cloud isolation, and permission prerequisites before execution.
 */
object SecurityExecutionPolicy {
    fun validateCloudAudioAccess(
        micGranted: Boolean,
        micMuted: Boolean,
        deviceLocked: Boolean,
        cloudConsentGranted: Boolean
    ): Boolean {
        val allowed = micGranted && !micMuted && !deviceLocked && cloudConsentGranted
        if (allowed) {
            MasterIntelligenceCore.recordSuccess(EngineId.SECURITY, 0L, "Cloud audio policy verified")
        } else {
            MasterIntelligenceCore.recordSuccess(
                EngineId.SECURITY,
                0L,
                "Cloud audio blocked (mic=$micGranted, muted=$micMuted, locked=$deviceLocked, consent=$cloudConsentGranted)"
            )
        }
        return allowed
    }
}
