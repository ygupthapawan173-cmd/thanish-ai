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
    const val MAX_REQUEST_CHARS = 15_000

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

    enum class SelfCodingAction { SUBMIT, STATUS, CANCEL }

    internal fun protectedCoreSource(spec: String): Boolean =
        SelfUpgradeManager.allowedReviewSpec(spec) && spec.substringBefore(':') in setOf(
            "app/src/main/java/com/example/omega/OnlineBackgroundVoiceService.kt",
            "app/src/main/java/com/example/voice/MicLease.kt",
            "app/src/main/java/com/example/voice/TeluguTtsController.kt",
            "app/src/main/java/com/example/ai/GeminiLiveDuplexEngine.kt",
            "app/src/main/java/com/example/WakeOrbActivity.kt")

    /** Explicit owner-approved protected-core proposal: review only, no privileged write grant. */
    internal fun protectedCoreReviewTarget(raw: String): String? {
        if (raw.length !in 1..400 || raw.any { it.isISOControl() }) return null
        val command = com.example.voice.HandsFreeWakePolicy.commandAfterWake(raw)
            .replace(Regex("(?i)^(?:jarvis|friday|జార్విస్|ఫ్రైడే)[,:\\s]+"), "").trim()
        val target = Regex("(?i)^protected core review\\s*:\\s*(.+)$")
            .matchEntire(command)?.groupValues?.get(1)?.trim() ?: return null
        return target.takeIf(::protectedCoreSource)
    }

    /** Explicit read-only AI analysis uses the existing reviewed workflow, never a write proposal. */
    internal fun sourceAnalysisTarget(raw: String): String? {
        protectedCoreReviewTarget(raw)?.let { return it }
        if (raw.length !in 1..400 || raw.any { it.isISOControl() }) return null
        val command = com.example.voice.HandsFreeWakePolicy.commandAfterWake(raw)
            .replace(Regex("(?i)^(?:jarvis|friday|జార్విస్|ఫ్రైడే)[,:\\s]+"), "")
            .trim().trimEnd('.', '!', '?').trim()
        val lower = command.lowercase(java.util.Locale.ROOT)
        if (SmartActionPolicy.permits(command) && lower in setOf("ai review your code", "ai analyze your code", "ai analyse your code",
                "నీ కోడ్ ఏఐ విశ్లేషణ చేయి", "నీ కోడ్ ai విశ్లేషణ చేయి", "సెల్ఫ్ కోడ్ విశ్లేషణ",
                "detect your bugs", "detect bugs in your code", "scan your code for bugs",
                "full source audit", "scan all source files", "audit all source files", "మొత్తం సోర్స్ కోడ్ ఆడిట్ చేయి",
                "detect issues in jarvis", "నీ సమస్యలు గుర్తించు", "నీ కోడ్ లో బగ్స్ గుర్తించు",
                "నీ కోడ్‌లో బగ్స్ గుర్తించు", "సెల్ఫ్ బగ్ డిటెక్షన్"))
            return com.example.autonomous.CodingDispatchPolicy.REPOSITORY_OVERVIEW
        val match = Regex("(?i)^(?:self code analysis|ai source review|సెల్ఫ్ కోడ్ విశ్లేషణ)\\s*:\\s*(.+)$")
            .matchEntire(command) ?: return null
        // The exact allowlisted prefix is a command, not the path. The generic
        // action filter rejects the word "example", which is part of our package.
        if (!SmartActionPolicy.permits(command.substringBefore(':').trim())) return null
        val path = match.groupValues[1].trim()
        return path.takeIf(SelfUpgradeManager::allowedReviewSpec)
    }

    /** Explicit owner feature requests enter the verified engineering execution queue.
     * A capability question, hypothetical request or negation cannot submit a task. */
    internal fun featureProposalRequest(raw: String): String? {
        if (raw.length !in 1..(MAX_REQUEST_CHARS + 128) ||
            raw.any { it.isISOControl() && it != '\n' && it != '\r' && it != '\t' } ||
            com.example.security.DiagnosticRedaction.clean(raw) != raw) return null
        val q = com.example.voice.HandsFreeWakePolicy.commandAfterWake(raw)
            .replace(Regex("(?i)^(?:jarvis|friday|జార్విస్|ఫ్రైడే)[,:\\s]+"), "")
            .trim().trimEnd('.', '!').trim()
        if (q.endsWith('?') || q.lowercase(java.util.Locale.ROOT) in setOf(
                "self feature status", "self-feature status", "self feature adding", "self-feature-adding",
                "self feature", "self-feature", "add feature", "feature task status")) return null
        val match = Regex("""(?is)^(?:please\s+)?(?:add[- ](?:a )?(?:new )?feature|implement (?:a )?(?:new )?feature|self[- ]feature(?:[- ]adding)?|self development|సెల్ఫ్ డెవలప్మెంట్|కొత్త ఫీచర్ యాడ్ చేయి|కొత్త ఫీచర్ జోడించు)(?:\s*:\s*|\s+)(.+)$""").matchEntire(q)
        // An anchored explicit owner instruction carries requirements as data, not phone commands.
        if (match != null) return match.groupValues[1].trim().takeIf { it.length in 3..MAX_REQUEST_CHARS && !it.startsWith(":") }
        if (!SmartActionPolicy.permitsEngineering(SelfUpgradeManager.sourcePathGuardText(raw))) return null
        val natural = Regex("""(?i)^(?:please\s+)?(?:add|implement)\s+(.{3,15000}?)\s+(?:to|in)\s+your (?:app|codebase|repository)$""").matchEntire(q)
        if (natural != null) return natural.groupValues[1].trim()
        val telugu = Regex("""^(?:నీ యాప్‌లో|నీ యాప్లో|నీ యాప్ లో|నీలో|నీ కోడ్‌లో|నీ కోడ్లో|నీ కోడ్ లో)\s+(.{3,15000}?)\s+(?:(?:ఫీచర్|ఫ్యూచర్|ఫీచర్స్|ఫ్యూచర్స్)\s+)?(?:(?:యాడ్|ఆడ్|అడ్|ఇంప్లిమెంట్)\s+(?:చేయి|చెయ్|చేయండి|చేసుకో|చేసుకోండి)|జోడించు|చేర్చుకో)$""").matchEntire(q)
        return telugu?.groupValues?.get(1)?.trim()
    }

    /** General coding produces inert text only; it never edits the repository. */
    internal fun codeDraftAllowed(raw: String): Boolean = raw.length in 1..MAX_REQUEST_CHARS &&
        SmartActionPolicy.permitsEngineering(SelfUpgradeManager.sourcePathGuardText(raw)) && isCodingRequest(raw) &&
        com.example.security.DiagnosticRedaction.clean(raw) == raw && selfCodingAction(raw) == null

    internal fun isUndescribedFeatureRequest(raw: String): Boolean {
        val q = com.example.voice.HandsFreeWakePolicy.commandAfterWake(raw)
            .lowercase(java.util.Locale.ROOT)
            .replace(Regex("^(?:jarvis|friday|జార్విస్|ఫ్రైడే)[,:\\s]+"), "")
            .trim().trimEnd('.', '!').trim().removePrefix("please ").removeSuffix(" please")
            .replace(Regex("\\s+"), " ")
        return q in setOf("add feature", "add-feature", "add a feature", "add new feature", "add a new feature", "self feature", "self-feature", "self feature adding", "self-feature-adding", "కొత్త ఫీచర్ యాడ్ చేయి", "కొత్త ఫీచర్ జోడించు")
    }

    fun selfCodingAction(raw: String): SelfCodingAction? {
        if (sourceAnalysisTarget(raw) != null || featureProposalRequest(raw) != null) return SelfCodingAction.SUBMIT
        if (!SmartActionPolicy.permitsEngineering(SelfUpgradeManager.sourcePathGuardText(raw)) || raw.length > MAX_REQUEST_CHARS || raw.trimEnd().endsWith('?')) return null
        val q = com.example.voice.HandsFreeWakePolicy.commandAfterWake(raw)
            .lowercase(java.util.Locale.ROOT)
            .replace(Regex("^(?:jarvis|friday|జార్విస్|ఫ్రైడే)[,:\\s]+"), "")
            .trim().trimEnd('.', '!', '?').trim()
            .removePrefix("please ").removeSuffix(" please")
            .replace(Regex("\\s+"), " ")
        if (isUndescribedFeatureRequest(raw)) return SelfCodingAction.SUBMIT
        if (q in setOf("self coding status", "coding task status", "self repair status", "self-repair status", "self upgrade status", "self-upgrade status", "evolution task status", "self feature status", "self-feature status", "feature task status",
                "సెల్ఫ్ కోడింగ్ స్టేటస్", "కోడింగ్ టాస్క్ స్టేటస్")) return SelfCodingAction.STATUS
        if (q in setOf("cancel self coding", "cancel coding task", "stop self coding",
                "సెల్ఫ్ కోడింగ్ ఆపు", "కోడింగ్ టాస్క్ ఆపు", "సెల్ఫ్ కోడింగ్ క్యాన్సిల్ చేయి")) return SelfCodingAction.CANCEL
        if (q in setOf("self coding", "self-coding", "start self coding", "self repair", "self-repair", "start self repair",
                "repair yourself", "repair your code", "repair your detected bugs", "fix your own code", "fix your code", "fix yourself",
                "self upgrade", "self-upgrade", "upgrade yourself", "improve yourself", "upgrade your own code", "self upgrade code", "self-upgrade code", "start self upgrade", "start self-upgrade", "automatic bug repair", "auto repair your code",
                "సెల్ఫ్ అప్‌గ్రేడ్ కోడ్", "సెల్ఫ్ అప్ గ్రేడ్ కోడ్", "సెల్ఫ్ అప్గ్రేడ్ కోడ్", "self upgrade cheyi",
                "సెల్ఫ్ కోడింగ్", "సెల్ఫ్ కోడింగ్ చేయి", "సెల్ఫ్ రిపేర్", "సెల్ఫ్ రిపేర్ చేయి",
                "కోడ్ ఫిక్స్ చేయి", "నీ కోడ్ ఫిక్స్ చేసుకో", "నీ కోడ్ ని ఫిక్స్ చేసుకో",
                "నీ కోడింగ్ నువ్వే చేసుకో", "నిన్ను నువ్వు ఫిక్స్ చేసుకో", "నిన్ను నువ్వు అప్‌గ్రేడ్ చేసుకో", "నిన్ను నువ్వు అప్గ్రేడ్ చేసుకో", "సెల్ఫ్ అప్‌గ్రేడ్ చేయి", "సెల్ఫ్ అప్గ్రేడ్ చేయి", "self repair chey", "self upgrade chey",
                "self coding chey", "self coding cheyi", "self repair cheyi", "self upgrade chesuko",
                "నీ కోడ్ లో బగ్స్ గుర్తించి ఫిక్స్ చేసుకో", "నీ కోడ్‌లో బగ్స్ గుర్తించి ఫిక్స్ చేసుకో",
                "find and fix bugs in your code", "నీ కోడ్ ని అప్‌గ్రేడ్ చేసుకో", "నీ కోడ్ ని అప్గ్రేడ్ చేసుకో"))
            return SelfCodingAction.SUBMIT
        if (q.startsWith("self coding:") || q.startsWith("self repair:") || q.startsWith("self-repair:") ||
            q.startsWith("self upgrade:") || q.startsWith("self-upgrade:") ||
            q.startsWith("సెల్ఫ్ కోడింగ్:") || q.startsWith("సెల్ఫ్ రిపేర్:") || q.startsWith("సెల్ఫ్ అప్‌గ్రేడ్:"))
            return SelfCodingAction.SUBMIT
        val own = listOf("your code", "your own code", "your source", "your own source",
            "your repository", "your codebase", "నీ కోడ్", "నీ సొంత కోడ్", "నీ సోర్స్",
            "నీ రిపోజిటరీ", "నీ బగ్", "నీ code", "నీ app", "your app").any { q.contains(it) }
        return if (own && isCodingRequest(q)) SelfCodingAction.SUBMIT else null
    }

    fun isCodingRequest(raw: String): Boolean {
        val text = raw.trim()
        if (text.isEmpty()) return false
        // Oversized messages are scanned end-to-end (head + tail beyond the bound) so a
        // large coding request can never be silently forwarded to the conversation model.
        val scanned = if (text.length <= 100_000) text
            else text.take(50_000) + " " + text.takeLast(50_000)
        val lower = scanned.lowercase(java.util.Locale.ROOT).replace(Regex("\\s+"), " ")
        // Mixed review/repair requests must not bypass the engineering guard.
        if (explicitCoding.containsMatchIn(lower)) return true
        val generates = generationVerb.containsMatchIn(lower) || teluguGeneration.containsMatchIn(lower)
        val subject = codeSubject.containsMatchIn(lower) || teluguSubject.containsMatchIn(lower)
        if (generates && (subject || codeFence.containsMatchIn(lower))) return true
        if (releaseOrReview.containsMatchIn(lower)) return false
        return false
    }

    fun refusal(languageTag: String): String =
        if (languageTag.startsWith("te")) {
            "కోడింగ్ అభ్యర్థనలు Gemini కు పంపబడవు. అధీకృత ఇంజనీరింగ్ పని ఉచిత కోడింగ్ నెట్‌వర్క్ ద్వారా Evolution వర్క్‌ఫ్లోలో నడుస్తుంది. Settings లో Evolution Actions టోకెన్ ఇవ్వండి; APK లో రిపాజిటరీ రైట్ టోకెన్ నిల్వ ఉండదు."
        } else {
            "Coding requests are not sent to Gemini. Authorized engineering runs on the verified free coding network through the Evolution workflow; add the owner Evolution Actions token in Settings to enable submission. No repository write token is stored in the APK."
        }
}
