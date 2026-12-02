package com.example.security

import com.example.ai.EngineId
import com.example.ai.MasterIntelligenceCore

internal object DiagnosticRedaction {
    private val secret = Regex("(?i)(?:github_pat_[A-Za-z0-9_]{16,}|gh[pousr]_[A-Za-z0-9_]{16,}|AIza[0-9A-Za-z_-]{20,}|sk-[A-Za-z0-9_-]{8,}|tvly-[A-Za-z0-9_-]{8,})")
    private val headers = Regex("(?im)([\"']?(?:authorization|proxy-authorization|x-goog-api-key|x-api-key|api-subscription-key|api[_-]?key|access[_-]?key)[\"']?\\s*[:=]\\s*)(?:\"[^\"\\r\\n]*\"|'[^'\\r\\n]*'|[^\\r\\n,;}]+)")
    private val query = Regex("(?i)((?:[?&]|\\b)(?:key|token|api_key|access_token|apiKey)=)[^\\s&#\"'<>]+")
    private val bearer = Regex("(?i)\\bBearer\\s+[^\\s,;\"'<>]+")
    private val labeledCredential = Regex("""(?im)((?:\b(?:password|passcode|otp|one[- ]time (?:password|code))\b|పాస్‌వర్డ్|పాస్వర్డ్|ఓటీపీ|ఓటిపి)(?:\s*[:=]\s*|\s+is\s+|\s+))(?:(?:"[^"\r\n]*"|'[^'\r\n]*')|[^\r\n,;}]+)""")
    fun clean(text: String): String {
        val a = headers.replace(text) { it.groupValues[1] + "[REDACTED]" }
        val b = query.replace(a) { it.groupValues[1] + "[REDACTED]" }
        val c = labeledCredential.replace(b) { it.groupValues[1] + "[REDACTED]" }
        return secret.replace(bearer.replace(c, "[REDACTED]"), "[REDACTED]")
    }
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
