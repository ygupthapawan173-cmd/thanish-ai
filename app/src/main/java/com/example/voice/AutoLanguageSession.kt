package com.example.voice

/**
 * Tracks the last successfully recognized spoken language for Auto language mode.
 * - Initial default in Auto mode is Telugu ("te-IN").
 * - Updated only on successful speech recognition or OS language detection callbacks
 *   (never overwritten by temporary retry locale flips).
 */
internal object AutoLanguageSession {
    const val DEFAULT_AUTO_LOCALE = "te-IN"

    @Volatile
    private var lastRecognizedLocale: String = DEFAULT_AUTO_LOCALE

    @Volatile private var lockedLocale: String? = null

    fun currentLockLocale(): String? = lockedLocale
    fun currentLastLocale(): String = lockedLocale ?: lastRecognizedLocale

    fun resolveEffectiveLocale(
        languageTag: String,
        lastRecognized: String = currentLastLocale()
    ): String {
        val clean = languageTag.trim()
        if (clean.isBlank() || clean.equals("auto", ignoreCase = true)) {
            return normalizeSupportedLocale(lastRecognized)
        }
        return clean
    }

    @Synchronized fun recordRecognizedText(text: String, explicitLocale: String? = null): String {
        val explicit = supportedLocale(explicitLocale.orEmpty())
        val requested = VoiceSpeechPolicy.requestedLocale(text)
        val lockRequest = VoiceSpeechPolicy.languageLockRequest(text)
        if (VoiceSpeechPolicy.languageUnlockRequest(text)) lockedLocale = null
        if (lockRequest != null) lockedLocale = lockRequest
        else if (requested != null && lockedLocale != null) lockedLocale = requested
        val updated = when {
            lockRequest != null -> lockRequest
            requested != null -> requested
            VoiceSpeechPolicy.languageUnlockRequest(text) -> lastRecognizedLocale
            explicit != null -> explicit
            text.isNotBlank() -> normalizeSupportedLocale(
                VoiceRecoveryPolicy.localeFromText(text, lastRecognizedLocale)
            )
            else -> lastRecognizedLocale
        }
        lastRecognizedLocale = updated
        // Return the effective session locale; retain the observed language separately for unlock.
        return lockedLocale ?: updated
    }

    @Synchronized fun reset(initialLocale: String = DEFAULT_AUTO_LOCALE) {
        lockedLocale = null
        lastRecognizedLocale = normalizeSupportedLocale(initialLocale)
    }

    private fun supportedLocale(locale: String): String? = when (
        locale.trim().substringBefore('-').substringBefore('_').lowercase(java.util.Locale.ROOT)
    ) {
        "te" -> "te-IN"
        "en" -> "en-IN"
        else -> null
    }

    private fun normalizeSupportedLocale(locale: String): String =
        supportedLocale(locale) ?: DEFAULT_AUTO_LOCALE
}
