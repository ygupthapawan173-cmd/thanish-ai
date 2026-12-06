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

    fun isCodingRequest(raw: String): Boolean {
        val text = raw.trim()
        if (text.isEmpty() || text.length > 8_000) return false
        val lower = text.lowercase(java.util.Locale.ROOT).replace(Regex("\\s+"), " ")
        // Release/update and read-only source review have their own verified routes.
        if (releaseOrReview.containsMatchIn(lower)) return false
        if (explicitCoding.containsMatchIn(lower)) return true
        if (codeFence.containsMatchIn(lower) && generationVerb.containsMatchIn(lower)) return true
        return generationVerb.containsMatchIn(lower) && codeSubject.containsMatchIn(lower)
    }

    fun refusal(languageTag: String): String =
        if (languageTag.startsWith("te")) {
            "కోడింగ్ అభ్యర్థనలు Gemini కు పంపబడవు. ఇంజనీరింగ్ పని ఉచిత కోడింగ్ నెట్‌వర్క్ ద్వారా అధీకృత రన్నర్‌లో నిర్వహించబడుతుంది."
        } else {
            "Coding requests are not sent to Gemini. Engineering work runs through the verified free coding network on an authorized runner, never on the conversation quota."
        }
}
