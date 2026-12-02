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
        """(?i)\s+(?:(?:online|internet|web)\s+(?:lo\s+)?search\s+(?:chey(?:i|andi)?|cheyyi|chesi|cheyyandi)(?:\s+(?:cheppu|tell\s+me))?|(?:ఆన్‌లైన్‌లో|ఆన్లైన్లో|ఆన్‌లైన్లో|ఇంటర్నెట్‌లో|ఇంటర్నెట్లో|వెబ్‌లో|వెబ్లో)\s+(?:సెర్చ్\s+(?:చేయి|చెయ్|చేసి\s+చెప్పు)|వెతుకు|వెతకండి)|search\s+online|look\s+it\s+up\s+online)\s*[.!?]*$""")

    /** Extract only a current, explicitly requested public lookup; never a model-invented query. */
    internal fun explicitPublicSearchQuery(raw: String): String? {
        val text = raw.trim().replace(searchWakePrefix, "").trim()
        if (text.length !in 3..1000 || text.any { it.isISOControl() && !it.isWhitespace() }) return null
        if (Regex("""(?i)^(?:please\s+)?(?:do\s+not|don't|dont|never|stop)\s+(?:search|look|find)\b""").containsMatchIn(text) ||
            text.endsWith("సెర్చ్ చేయకు") || text.endsWith("వెతకవద్దు")) return null
        val query = when {
            explicitSearchPrefix.containsMatchIn(text) -> text.replaceFirst(explicitSearchPrefix, "")
            explicitSearchSuffix.containsMatchIn(text) -> text.replaceFirst(explicitSearchSuffix, "")
            else -> return null
        }.trim().replace(Regex("\\s+"), " ").take(400)
        return query.takeIf { it.isNotBlank() }
    }

    /** Keep Telugu vowel marks, dates, units, place names and negation intact. */
    internal fun cleanPublicSearchQuery(raw: String): String =
        explicitPublicSearchQuery(raw) ?: raw.trim().replace(searchWakePrefix, "")
            .replace(Regex("(?i)^(?:please search (?:the web )?for|search (?:the web )?for|google search for|వెబ్‌లో వెతుకు|సెర్చ్ చేయి)\\s+"), "")
            .replace(Regex("\\s+"), " ").trim().take(400)

    /** Restrict speculative/streamed voice requests to ordinary questions, not phone actions. */
    internal fun isFastVoiceQuestion(question: String, plan: BrainTaskPlan): Boolean {
        if (plan.requiresWebSearch || plan.extractedUrl != null || plan.releaseAction != null ||
            plan.intelligenceMode == IntelligenceMode.DEEP) return false
        val q = question.trim()
        if (q.length !in 3..400 || SmartModelPolicy.task(q, false) != SmartModelPolicy.Task.CHAT) return false
        val begins = Regex("^(?:what is|what are|who is|who was|when was|where is|explain|define|tell me about)\\b", RegexOption.IGNORE_CASE)
        val actions = Regex("\\b(?:my|phone|screen|open|launch|send|call|message|delete|install|turn|set|notification|camera|settings)\\b", RegexOption.IGNORE_CASE)
        return !actions.containsMatchIn(q) && (begins.containsMatchIn(q) ||
            listOf("అంటే ఏమిటి", "అంటే ఏంటి", "ఎవరు", "గురించి చెప్పు", "వివరించు").any { it in q } &&
            listOf("నా", "ఫోన్", "మెసేజ్", "కాల్", "తెరువు", "ఆన్ చేయి", "ఆఫ్ చేయి").none { it in q })
    }


    fun route(
        plan: BrainTaskPlan,
        activeProvider: AiProvider,
        hasGeminiKey: Boolean,
        freePriority: Boolean,
        allowPaidModels: Boolean,
        preferredGeminiModel: String,
        isDirectCommand: Boolean = false
    ): SmartRouteResult {
        if (plan.releaseAction != null) {
            return SmartRouteResult(
                target = RouteTarget.LOCAL_RELEASE_UPDATE,
                preferredModel = "local-self-upgrade",
                fallbackModels = emptyList(),
                reason = "Voice release check / upgrade handled securely via Self-Upgrade Center"
            )
        }

        if (isDirectCommand) {
            return SmartRouteResult(
                target = RouteTarget.ANDROID_DIRECT_EXECUTION,
                preferredModel = "android-direct",
                fallbackModels = emptyList(),
                reason = "Explicit Android device control executed directly"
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
                (if (allowPaidModels) policy.requestedSearchOrder else policy.freeSearchOrder).filter { policy.runtimeEligible(it) }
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
