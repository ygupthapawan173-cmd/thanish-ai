package com.example.ai

import com.example.data.AiProvider
import com.example.data.IntelligenceMode

enum class RouteTarget {
    ANDROID_DIRECT_EXECUTION,
    LOCAL_RELEASE_UPDATE,
    OFFICIAL_GEMINI_FREE_TIER,
    DEEP_THINKING_ENGINE,
    LIVE_WEB_SEARCH,
    DEEP_RESEARCH_ENGINE,
    AUTHORIZED_PAID_FALLBACK,
    BLOCKED_ZERO_CREDITS
}

data class SmartRouteResult(
    val target: RouteTarget,
    val preferredModel: String,
    val fallbackModels: List<String>,
    val reason: String
)

/**
 * V110 Master AI Task Router (Sections 3, 4, 5, 10, 16):
 * Coordinates Fast / Smart / Deep Intelligence modes, Live Internet Search,
 * Gemini Direct free-tier priority and paid authorization checks.
 */
object SmartAiTaskRouter {
    private val searchWakePrefix = Regex("(?i)^(?:hey jarvis|hi jarvis|jarvis|హే జార్విస్|జార్విస్)[, :]+")
    private val explicitSearchPrefix = Regex(
        """(?i)^(?:please\s+)?(?:search\s+(?:online|the\s+web|the\s+internet|on\s+the\s+internet)(?:\s+for)?|(?:look|find)\s+up(?:\s+online)?|search\s+for|(?:online|internet|web)\s+(?:lo\s+)?search\s+(?:chey(?:i|andi)?|cheyyi|chesi|cheyyandi)|(?:ఆన్‌లైన్‌లో|ఆన్లైన్లో|ఆన్‌లైన్లో|ఇంటర్నెట్‌లో|ఇంటర్నెట్లో|వెబ్‌లో|వెబ్లో)\s+(?:సెర్చ్\s+చేయి|సెర్చ్\s+చెయ్|వెతుకు|వెతకండి)|సెర్చ్\s+చేయి)\s+""")
    private val explicitSearchSuffix = Regex(
        """(?i)\s+(?:(?:online|internet|web)\s+(?:lo\s+)?search\s+(?:chey(?:i|andi)?|cheyyi|chesi|cheyyandi)(?:\s+(?:cheppu|tell\s+me))?|(?:ఆన్‌లైన్‌లో|ఆన్లైన్లో|ఆన్‌లైన్లో|ఇంటర్నెట్‌లో|ఇంటర్నెట్లో|వెబ్‌లో|వెబ్లో)\s+(?:సెర్చ్\s+(?:చేయి|చెయ్|చేసి\s+చెప్పు)|వెతుకు|వెతకండి)|సెర్చ్\s+(?:చేసి\s+చెప్పు|చేయి|చెయ్)|search\s+online|look\s+it\s+up\s+online)\s*[.!?]*$""")

    internal fun explicitExpenseQuery(raw: String): String? =
        raw.trim().replace(searchWakePrefix, "").trim().takeIf(VoiceExpenseLedger::isRequest)

    // Explicit user request only. Do not generate or expand private search queries.
    private val fridayResearchPrefix = Regex("(?i)^(?:friday compare research|ఫ్రైడే పరిశోధన పోలిక|friday research|ఫ్రైడే పరిశోధన|friday news timeline|ఫ్రైడే వార్తల క్రమం)\\s+")
    private val fridayComparePrefix = Regex("(?i)^(?:friday compare research|ఫ్రైడే పరిశోధన పోలిక)\\s+")
    private val fridayTimelinePrefix = Regex("(?i)^(?:friday news timeline|ఫ్రైడే వార్తల క్రమం)\\s+")
    internal fun fridayTimelineRequest(raw: String): Boolean =
        fridayTimelinePrefix.containsMatchIn(raw.trim().replace(searchWakePrefix, "").trim())
    internal fun fridayResearchRequest(raw: String): Boolean =
        fridayResearchPrefix.containsMatchIn(raw.trim().replace(searchWakePrefix, "").trim())

    internal fun fridayCompareRequest(raw: String): Boolean =
        fridayComparePrefix.containsMatchIn(raw.trim().replace(searchWakePrefix, "").trim())

    internal fun fridayCompareQueries(raw: String): List<String>? {
        val text = raw.trim().replace(searchWakePrefix, "").trim()
        if (text.length > 440 || !fridayCompareRequest(text)) return null
        val queries = text.replaceFirst(fridayComparePrefix, "").split('|').map { it.trim() }
        if (queries.size != 2 || queries.distinctBy { it.lowercase(java.util.Locale.ROOT) }.size != 2 ||
            queries.any { it.length !in 3..200 || !safeAutomaticVoiceSearch(it) ||
                com.example.security.DiagnosticRedaction.clean(it) != it }) return null
        return queries
    }

    internal fun fridayResearchQuery(raw: String): String? {
        val text = raw.trim().replace(searchWakePrefix, "").trim()
        if (!fridayResearchPrefix.containsMatchIn(text) || fridayCompareRequest(text)) return null
        val q = text.replaceFirst(fridayResearchPrefix, "").trim()
        return q.takeIf { it.length in 3..400 && safeAutomaticVoiceSearch(it) &&
            com.example.security.DiagnosticRedaction.clean(it) == it }
    }

    /** Local explicit utilities take precedence over model routing; no credential or web access. */
    internal fun localUtilityAnswer(raw: String, configuredLanguage: String, webEnabled: Boolean, geminiEnabled: Boolean): String? {
        val q = raw.trim().replace(searchWakePrefix, "").trim()
        val locale = MasterAiBrain.detectResponseLanguage(q, configuredLanguage)
        com.example.cognitive.FridayTaskEngines.localReply(q, locale == "te-IN")?.let { return it }
        return OmegaSupremeOrchestrator.localAnswer(q, locale, webEnabled, geminiEnabled)
    }

    // Exact conversational requests are not public knowledge searches.
    internal fun isCasualConversation(raw: String): Boolean {
        val q = raw.trim().replace(searchWakePrefix, "").trim().trimEnd('?', '!', '.', ' ').lowercase(java.util.Locale.ROOT)
        return q in setOf("hi", "hello", "hey", "good morning", "good evening", "good night", "thanks",
            "thank you", "how are you", "how are you doing", "what's up", "what is your name",
            "who are you", "are you there", "can you hear me", "are you listening", "what can you do",
            "హలో", "హాయ్", "నమస్కారం", "ఎలా ఉన్నావు", "ఎలా ఉన్నారు", "నీ పేరు ఏంటి",
            "నీ పేరు ఏమిటి", "నువ్వు ఎవరు", "నువ్వు ఉన్నావా", "వినిపిస్తుందా", "వింటున్నావా",
            "ధన్యవాదాలు", "థాంక్స్", "బాగున్నావా", "ela unnavu", "ela unnaru", "nee peru enti", "nuvvu evaru")
    }

    private val followUpPrefix = Regex(
        """(?i)^(?:మరి|ఇంకా|ఇంకేంటి|ఇంకేమైనా|అలాగే|అయితే|దాని|దానిని|దానిపై|దానికి|దీని|దీనిని|దీనిపై|దీనికి|mari|inka|inkenti|inkemaina|aithe|ayithe|alage|dani|deeni|dini|what\s+about|how\s+about|tell\s+me\s+more|and\s+then|what\s+else|why\s+is\s+that|explain\s+that)(?![\p{L}\p{M}\p{N}_])""")

    /** Lexical hint only; a caller must still establish context and authorize any action. */
    internal fun isFollowUpQuestion(raw: String): Boolean {
        val q = raw.trim().replace(searchWakePrefix, "").trim()
        if (q.length !in 3..400 || q.any { it.isISOControl() && !it.isWhitespace() }) return false
        return !isCasualConversation(q) && followUpPrefix.containsMatchIn(q)
    }

    private val googleAnswerPrefix = Regex("""(?i)^(?:please\s+)?(?:google search for|search google for|google\s+(?:lo\s+)?search\s+(?:chesi\s+cheppu|chey(?:i|andi)?|cheyyi)|గూగుల్(?:లో|\s+లో)\s+(?:సెర్చ్\s+(?:చేసి చెప్పు|చేయి|చెయ్)|వెతుకు|వెతకండి))\s+""")
    private val googleAnswerSuffix = Regex("""(?i)\s+(?:google\s+(?:lo\s+)?search\s+(?:chesi\s+cheppu|chey(?:i|andi)?|cheyyi)|గూగుల్(?:లో|\s+లో)\s+(?:సెర్చ్\s+(?:చేసి చెప్పు|చేయి|చెయ్)|వెతుకు|వెతకండి))\s*[.!?]*$""")

    /** Extract only a current, explicitly requested public lookup; never a model-invented query. */
    internal fun explicitPublicSearchQuery(raw: String): String? {
        val text = raw.trim().replace(searchWakePrefix, "").trim()
        if (text.length !in 3..1000 || text.any { it.isISOControl() && !it.isWhitespace() }) return null
        if (Regex("""(?i)^(?:please\s+)?(?:do\s+not|don't|dont|never|stop)\s+(?:search|look|find)\b""").containsMatchIn(text) ||
            text.endsWith("సెర్చ్ చేయకు") || text.endsWith("వెతకవద్దు")) return null
        if (!safeAutomaticVoiceSearch(text)) return null
        val query = when {
            googleAnswerPrefix.containsMatchIn(text) -> text.replaceFirst(googleAnswerPrefix, "")
            googleAnswerSuffix.containsMatchIn(text) -> text.replaceFirst(googleAnswerSuffix, "")
            explicitSearchPrefix.containsMatchIn(text) -> text.replaceFirst(explicitSearchPrefix, "")
            explicitSearchSuffix.containsMatchIn(text) -> text.replaceFirst(explicitSearchSuffix, "")
            else -> return null
        }.trim().replace(Regex("\\s+"), " ").take(400)
        return query.replaceFirst(Regex("""(?i)^(?:నాకు|మాకు|naaku|naku|maaku|maku)\s+"""), "")
            .trim().takeIf { it.isNotBlank() && safeAutomaticVoiceSearch(it) }
    }

    /** Keep Telugu vowel marks, dates, units, place names and negation intact. */
    internal fun cleanPublicSearchQuery(raw: String): String =
        explicitPublicSearchQuery(raw) ?: raw.trim().replace(searchWakePrefix, "")
            .replace(Regex("(?i)^(?:please search (?:the web )?for|search (?:the web )?for|google search for|వెబ్‌లో వెతుకు|సెర్చ్ చేయి)\\s+"), "")
            .replace(Regex("\\s+"), " ").trim().take(400)

    internal fun isExplicitSearchRefresh(query: String): Boolean =
        Regex("""(?i)\b(?:refresh|recheck|check again|right now|live now)\b|మళ్లీ|మళ్ళీ|ఇప్పుడే|మరలా""").containsMatchIn(query)

    /** Current facts must never be served from the public evidence caches. */
    internal fun requiresFreshEvidence(query: String): Boolean =
        Regex("""(?i)\b(?:today|current|currently|latest|live|now|breaking|real[- ]time|price|prices|rates?|weather|forecast|scores?|exchange rate|eroju|ivala|ippudu|dhara)\b|ఈరోజు|ఈ రోజు|నేడు|ప్రస్తుతం|ఇప్పుడు|తాజా|లైవ్|ధర|రేటు|రేట్|ప్రైస్|వాతావరణం|ఉష్ణోగ్రత|స్కోర్""")
            .containsMatchIn(query)

    // A voice lookup is public information, not a request to inspect the user's phone.
    internal fun safeAutomaticVoiceSearch(raw: String): Boolean {
        val q = raw.trim()
        if (q.length !in 3..400 || q.any { it.isISOControl() && !it.isWhitespace() }) return false
        if (explicitExpenseQuery(q) != null || DirectDeviceCommand.parsePlan(q) != null) return false
        if (com.example.security.DiagnosticRedaction.clean(q).contains("[REDACTED]")) return false
        val privateOrOptOut = Regex("""(?i)\b(?:my|mine|our|password|passcode|otp|api\s*key|contacts?|messages?|notifications?|bank account|don't search|do not search|never search|offline only)\b|(?<![\p{L}\p{M}\p{N}_])(?:నా|మా)(?!కు)\s*(?:ఫోన్|మెసేజ్|కాల్|కాంటాక్ట్|బ్యాంక్|పాస్‌వర్డ్|అకౌంట్|స్క్రీన్)|పాస్‌వర్డ్|పాస్వర్డ్|ఓటీపీ|ఓటిపి|సెర్చ్ చేయకు|వెతకవద్దు|వెతకకు|ఆఫ్‌లైన్ మాత్రమే""")
        return !privateOrOptOut.containsMatchIn(q)
    }

    internal fun isPublicVoiceLookup(raw: String): Boolean {
        if (!safeAutomaticVoiceSearch(raw) || isCasualConversation(raw)) return false
        val q = raw.trim().replace(searchWakePrefix, "").trim()
        if (DirectDeviceCommand.parsePlan(q) != null || OfflineUnitConverter.answer(q) != null ||
            JarvisCapabilityManifest.isDeviceRegistryRequest(q)) return false
        if (explicitPublicSearchQuery(q) != null) return true
        val publicFact = Regex("""(?i)\b(?:what|who|when|where|why|how many|how much|which|explain|tell me about|look up|search|check|price|prices|rate|rates|news|weather|score|latest|current|today|live|now|temperature|forecast|real[- ]time|entha|emiti|enti|evaru|eppudu|epudu|ekkada|enduku)\b|(?:ఎంత|ఏమిటి|ఏంటి|ఎవరు|ఎప్పుడు|ఎక్కడ|ఎందుకు|గురించి|వివరించు|చెక్|సెర్చ్|వెతుకు|వెతికి|ధర|రేటు|రేట్|ప్రైస్|వార్తలు|న్యూస్|వాతావరణం|వెదర్|స్కోర్|తాజా|ఈరోజు|ఈ రోజు|ఇప్పుడు|లైవ్|ఉష్ణోగ్రత)""")
        return publicFact.containsMatchIn(q)
    }

    // Deterministic, quota-free spelling normalization for common ASR terms.
    // Preserve locations, purity, dates, negation and the original query for language selection.
    private val searchAliases = listOf(
        Regex("""(?i)\b(?:bangaram|gold)\b|గోల్డు|గోల్డ్|బంగారం""") to "gold",
        Regex("""(?i)\b(?:vendi|silver)\b|సిల్వర్|వెండి""") to "silver",
        Regex("""(?i)\b(?:petrol|petroll?u)\b|పెట్రోలు|పెట్రోల్""") to "petrol",
        Regex("""(?i)\b(?:diesel|dieselu|deesel|dizel)\b|డీజిలు|డీజిల్""") to "diesel",
        Regex("""(?i)\b(?:dollar|dollaru|dalar|dalaru)\b|డాలరు|డాలర్""") to "dollar",
        Regex("""(?i)\b(?:weather|vathavaranam|vatavaranam|vaathavaranam)\b|వాతావరణం|వెదర్|వెదరు""") to "weather",
        // Rain is a specific weather event; do not broaden it to generic weather.
        Regex("""(?i)\b(?:rain|varsham|varshamu|varsam)\b|వర్షం|వర్షము""") to "rain",
        Regex("""(?i)\b(?:news|varthalu|vaartalu|vartalu|vaarthalu)\b|వార్తలు|న్యూస్""") to "news"
    )
    private val marketTerms = Regex("""(?i)\b(?:gold|silver|petrol|diesel|dollar)\b""")

    internal fun normalizeVoiceSearchQuery(raw: String): String {
        val q = cleanPublicSearchQuery(raw)
        if (!safeAutomaticVoiceSearch(q) || searchAliases.none { (pattern, _) -> pattern.containsMatchIn(q) }) return q
        var normalized = q
        for ((pattern, replacement) in searchAliases) normalized = pattern.replace(normalized, replacement)
        if (marketTerms.containsMatchIn(normalized)) {
            normalized = normalized.replace(Regex("""(?i)\b(?:price|rate|dhar(a|alu))\b|ప్రైసు|ప్రైస్|రేటు|రేట్|ధర"""), "price")
        }
        return normalized
            .replace(Regex("""(?i)\b(?:check|search)\s+(?:chesi|cheysi)\s+(?:cheppu|cheppandi)\b|చెక్\s*చేసి\s*చెప్పు|సెర్చ్\s*చేసి\s*చెప్పు|వెతికి\s*చెప్పు"""), "")
            .replace(Regex("""\s+"""), " ").trim()
    }

    /** English-only index bridge; retain the original for language and Unicode-capable search. */
    internal fun englishIndexSearchQuery(raw: String): String? {
        if (!safeAutomaticVoiceSearch(raw)) return null
        val normalized = normalizeVoiceSearchQuery(raw)
        if (!safeAutomaticVoiceSearch(normalized)) return null
        val clean = cleanPublicSearchQuery(raw)
        // Prefer a fully mapped original Telugu query so adjacent ASR terms and
        // plural suffixes cannot be lost by earlier spelling normalization.
        val bridged = if (clean.any { it in '\u0C00'..'\u0C7F' })
            OmniWebSwarmEngine.englishIndexQuery(clean) ?: OmniWebSwarmEngine.englishIndexQuery(normalized)
        else OmniWebSwarmEngine.englishIndexQuery(normalized)
        // Restrict translation to known market phrases. Keep technical nouns and identifiers.
        return bridged?.let { query ->
            val market = Regex("""(?i)\b(gold|silver|petrol|diesel|dollar)\s+rates?\b""")
            val canonical = market.replace(query) { it.groupValues[1] + " price" }
            if (Regex("""(?i)\b(?:gold|silver|petrol|diesel|dollar)\s+prices?\b""").containsMatchIn(canonical))
                canonical.replace(Regex("""(?i)\s+how much\s*\?*\s*$"""), "").trim()
            else canonical.trim()
        }
    }

    /** Retired engineering commands are intercepted locally, never speculative model routing. */
    internal fun isEngineeringCommand(raw: String): Boolean =
        CodingRequestPolicy.selfCodingAction(raw) != null || CodingRequestPolicy.isCodingRequest(raw)

    /** Confirmed local phone commands and engineering requests take precedence over Live model replies. */
    internal fun requiresPriorityLocalRoute(raw: String): Boolean =
        DirectDeviceCommand.priorityLocalCommand(raw) || isEngineeringCommand(raw) || JarvisCapabilityManifest.isEngineeringCapabilityQuestion(raw) ||
            JarvisCapabilityManifest.isDeviceRegistryRequest(raw) ||
            PhoneHealthQuery.parse(raw) != null || SelfUpgradeManager.isSourceReviewRequest(raw) || DirectDeviceCommand.parsePlan(raw)?.let { plan ->
            plan.isNotEmpty() && plan.all { it.tool in DirectDeviceCommand.liveHardwareTools ||
                it.tool in DirectDeviceCommand.explicitCommunicationTools ||
                it.tool in setOf("open_app", "open_app_instance", "youtube_play", "youtube_search",
                    "browser_search", "set_alarm", "set_timer", "open_system_settings", "open_app_info", "get_app_version",
                    "navigate_device", "scroll_screen", "press_key", "click_ui_element", "type_text",
                    "get_app_package", "get_app_permissions", "get_app_install_details", "get_app_signing_certificate", "get_app_splits",
                    "get_app_components", "app_management", "open_app_deep_link",
                    "get_backend_status", "request_bluetooth_enable", "managed_device_action",
                    "inspect_app_intents", "verify_app_integrity", "inspect_multi_window",
                    "set_call_audio_route", "long_press_screen", "pinch_zoom_screen",
                    "edit_focused_text", "workflow_control") }
        } == true

    /** Restrict speculative/streamed voice requests to ordinary questions, not phone actions. */
    internal fun isFastVoiceQuestion(question: String, plan: BrainTaskPlan): Boolean {
        if (requiresPriorityLocalRoute(question) || JarvisCapabilityManifest.engineeringAnswer(question, "en-IN") != null) return false
        if (plan.requiresWebSearch || plan.extractedUrl != null || plan.releaseAction != null ||
            plan.intelligenceMode == IntelligenceMode.DEEP) return false
        val q = question.trim().replace(Regex("""\s+"""), " ")
        if (q.length !in 3..400 || isCasualConversation(q) || SmartModelPolicy.task(q, false) != SmartModelPolicy.Task.CHAT) return false
        val begins = Regex("""(?i)^(?:what is|what are|who is|who was|when was|where is|explain|define|tell me about|ela|enduku|ante enti|vivarinchu)(?![\p{L}\p{M}\p{N}_])""")
        val actions = Regex("""(?i)\b(?:my|mine|our|phone|screen|open|launch|send|call|message|messages|delete|install|turn|set|notification|notifications|camera|settings|naa|naaku|naku|na|teruvu|theruvu|on\s+chey\w*|off\s+chey\w*)\b""")
        val teluguActions = listOf("నా", "ఫోన్", "మెసేజ్", "కాల్", "తెరువు", "ఆన్ చేయి", "ఆఫ్ చేయి")
        if (actions.containsMatchIn(q) || teluguActions.any { it in q }) return false
        val teluguExplanation = Regex("""^(?:ఎలా|ఎందుకు)(?![\p{L}\p{M}\p{N}_])""")
        val romanExplanation = Regex("""(?i)\b(?:ante\s+enti|vivarinchu)\b""")
        return begins.containsMatchIn(q) || teluguExplanation.containsMatchIn(q) || romanExplanation.containsMatchIn(q) ||
            listOf("అంటే ఏమిటి", "అంటే ఏంటి", "ఎవరు", "గురించి చెప్పు", "వివరించు").any { it in q }
    }


    fun route(
        plan: BrainTaskPlan,
        activeProvider: AiProvider,
        hasGeminiKey: Boolean,
        freePriority: Boolean,
        allowPaidModels: Boolean,
        preferredGeminiModel: String,
        isDirectCommand: Boolean = false
    ): SmartRouteResult = routeAuthorized(plan, activeProvider, hasGeminiKey, freePriority,
        allowPaidModels, preferredGeminiModel, isDirectCommand)
        .also { OmegaSupremeOrchestrator.recordRoute(plan, it) }

    private fun routeAuthorized(
        plan: BrainTaskPlan,
        activeProvider: AiProvider,
        hasGeminiKey: Boolean,
        freePriority: Boolean,
        allowPaidModels: Boolean,
        preferredGeminiModel: String,
        isDirectCommand: Boolean
    ): SmartRouteResult {
        if (plan.releaseAction != null) {
            return SmartRouteResult(
                target = RouteTarget.LOCAL_RELEASE_UPDATE,
                preferredModel = "local-signed-update",
                fallbackModels = emptyList(),
                reason = "Signed APK release check handled securely via App Updates"
            )
        }

        if (isDirectCommand) {
            return SmartRouteResult(
                target = RouteTarget.ANDROID_DIRECT_EXECUTION,
                preferredModel = "android-direct",
                fallbackModels = emptyList(),
                reason = "Explicit Android device control selected; execution outcome not yet verified"
            )
        }

        if (plan.requiresWebSearch && !hasGeminiKey) {
            return SmartRouteResult(RouteTarget.LIVE_WEB_SEARCH, "native-public-search", emptyList(),
                "Public web retrieval does not require a Gemini API key")
        }

        if (hasGeminiKey) {
            val policy = GeminiModelSelectionPolicy
            val available = policy.requestedFreeOrder.filter { policy.runtimeEligible(it) }
            val target = when {
                plan.prefersDeepResearch -> RouteTarget.DEEP_RESEARCH_ENGINE
                plan.requiresWebSearch -> RouteTarget.LIVE_WEB_SEARCH
                plan.intelligenceMode == IntelligenceMode.DEEP -> RouteTarget.DEEP_THINKING_ENGINE
                else -> RouteTarget.OFFICIAL_GEMINI_FREE_TIER
            }
            val models = if (plan.requiresWebSearch || plan.prefersDeepResearch) {
                // The execution pipeline explicitly restricts grounding to free models.
                policy.freeSearchOrder.filter { policy.runtimeEligible(it) }
            } else policy.rankForTask(plan, available, publish = false)
            return SmartRouteResult(target, models.firstOrNull().orEmpty(), models.drop(1),
                "Gemini capability and free-quota routing; authenticated discovery required")
        }

        return SmartRouteResult(
            target = RouteTarget.BLOCKED_ZERO_CREDITS,
            preferredModel = "",
            fallbackModels = emptyList(),
            reason = "No authorized Gemini API slot configured"
        )
    }
}
