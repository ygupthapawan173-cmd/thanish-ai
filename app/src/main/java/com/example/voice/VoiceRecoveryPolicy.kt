package com.example.voice

internal object VoiceRecoveryPolicy {
    fun retryable(code: Int, automatic: Boolean, attempts: Int): Boolean = attempts in 0..1 &&
        (code in setOf(1,2,3,5,8,11,12,13) || (automatic && code in setOf(6,7)))
    fun localeFromText(text: String, previous: String): String {
        return VoiceSpeechPolicy.recognizedLocale(text, previous)
    }
    fun nextLocale(locale: String): String = if (locale.startsWith("en", ignoreCase = true)) "te-IN" else "en-IN"
}
