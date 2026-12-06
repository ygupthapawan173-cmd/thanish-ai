package com.example.ai

/**
 * Hard separation between conversation and engineering.
 *
 * Gemini (including Gemini Live) stays the conversation/voice pipeline. Coding
 * generation, repair and repository editing are not sent to Gemini from the
 * app: they belong to the free coding network on an authorized runner. This
 * policy is intentionally conservative and only blocks clear generation work,
 * never ordinary questions about code.
 */
object CodingRequestPolicy {

    /** Marker verified by `ci/check-omega-singularity.py`; must never be removed. */
    const val GEMINI_CODING_PROHIBITED = true

    private val generationVerb = Regex(
        "\\b(?:write|create|implement|generate|refactor|rewrite|patch|fix|optimi[sz]e|convert|port|migrate|scaffold|debug)\\b"
    )
    private val codeSubject = Regex(
        "\\b(?:code|function|class|method|module|composable|kotlin|java|python|javascript|typescript|" +
            "sql|gradle|xml|json|api|algorithm|unit\\s*tests?|test\\s*case|exception|stack\\s*trace)\\b"
    )
    private val explicitCoding = Regex(
        "\\b(?:coding task|write code|generate code|code generation|fix this bug|fix the bug|" +
            "implement this feature|add this feature)\\b"
    )
    private val releaseOrReview = Regex(
        "\\b(?:check for updates?|install (?:the )?(?:latest )?update|read your (?:code|source|repository)|" +
            "review your (?:code|source)|audit your (?:code|source)|your (?:codebase|architecture))\\b"
    )
    private val codeFence = Regex("```+\\s*(?:kotlin|java|python|javascript|typescript|sql|gradle|xml|json)?")
    // Telugu and Telugu-English mixed coding requests must not slip through the English-only patterns.
    private val teluguGeneration = Regex("(రాయి|రాయండి|రాయాలి|రాసి|సృష్టించు|సృష్టించండి|మార్చు|మార్చండి|ఫిక్స్|బాగుచేయి|ఇంప్లిమెంట్|జనరేట్)")
    private val teluguSubject = Regex("(కోడ్|కోడింగ్|ఫంక్షన్|ప్రోగ్రామ్|బగ్|టెస్ట్|క్లాస్|మాడ్యూల్|స్క్రిప్ట్)")

    fun isCodingRequest(raw: String): Boolean {
        val text = raw.trim()
        if (text.isEmpty()) return false
        // Oversized messages are scanned end-to-end (head + tail beyond the bound) so a
        // large coding request can never be silently forwarded to the conversation model.
        val scanned = if (text.length <= 100_000) text
            else text.take(50_000) + " " + text.takeLast(50_000)
        val lower = scanned.lowercase(java.util.Locale.ROOT).replace(Regex("\\s+"), " ")
        // Release/update and read-only source review have their own verified routes.
        if (releaseOrReview.containsMatchIn(lower)) return false
        if (explicitCoding.containsMatchIn(lower)) return true
        if (teluguGeneration.containsMatchIn(lower) && teluguSubject.containsMatchIn(lower)) return true
        if (codeFence.containsMatchIn(lower) && generationVerb.containsMatchIn(lower)) return true
        return generationVerb.containsMatchIn(lower) && codeSubject.containsMatchIn(lower)
    }

    fun refusal(languageTag: String): String =
        if (languageTag.startsWith("te")) {
            "కోడింగ్ అభ్యర్థనలు Gemini కు పంపబడవు. అధీకృత ఇంజనీరింగ్ పని ఉచిత కోడింగ్ నెట్‌వర్క్ ద్వారా Evolution వర్క్‌ఫ్లోలో నడుస్తుంది. Settings లో Evolution Actions టోకెన్ ఇవ్వండి; APK లో రిపాజిటరీ రైట్ టోకెన్ నిల్వ ఉండదు."
        } else {
            "Coding requests are not sent to Gemini. Authorized engineering runs on the verified free coding network through the Evolution workflow; add the owner Evolution Actions token in Settings to enable submission. No repository write token is stored in the APK."
        }
}
