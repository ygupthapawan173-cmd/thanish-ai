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

    fun currentLastLocale(): String = lastRecognizedLocale

    fun resolveEffectiveLocale(
        languageTag: String,
        lastRecognized: String = lastRecognizedLocale
    ): String {
        val clean = languageTag.trim()
        if (clean.isBlank() || clean.equals("auto", ignoreCase = true)) {
            return normalizeSupportedLocale(lastRecognized)
        }
        return clean
    }

    @Synchronized fun recordRecognizedText(text: String, explicitLocale: String? = null): String {
        val explicit = supportedLocale(explicitLocale.orEmpty())
        val updated = when {
            explicit != null -> explicit
            text.isNotBlank() -> normalizeSupportedLocale(
                VoiceRecoveryPolicy.localeFromText(text, lastRecognizedLocale)
            )
            else -> lastRecognizedLocale
        }
        lastRecognizedLocale = updated
        return updated
    }

    @Synchronized fun reset(initialLocale: String = DEFAULT_AUTO_LOCALE) {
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
