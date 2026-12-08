package com.example.ai

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/** Coordinates existing authorized paths. No extra model requests or independent tool authorization. */
internal object OmegaSupremeOrchestrator {
    enum class Pillar(val label: String, val engines: List<EngineId>) {
        COGNITIVE("Cognitive & Finance", listOf(EngineId.AI_BRAIN)),
        OMNI_WEB("Omni-Web Swarm", listOf(EngineId.INTERNET_SEARCH)),
        EVOLUTION("Autonomous Evolution", listOf(EngineId.TESTING)),
        CYBER("Cyber-Shield & Survival", listOf(EngineId.SECURITY, EngineId.API, EngineId.RECOVERY, EngineId.BATTERY, EngineId.PERFORMANCE)),
        SENSORY("Neural-Sensory & Control", listOf(EngineId.VOICE, EngineId.SPEECH_RECOGNITION, EngineId.MOBILE_CONTROL, EngineId.VISION, EngineId.UI_RENDERING, EngineId.BACKGROUND, EngineId.AUTOMATION))
    }
    data class Decision(val pillar: Pillar, val stage: String, val sequence: Long)
    data class PillarHealthScoreboard(val pillar: Pillar, val observed: Int, val healthy: Int,
        val degraded: Int, val latencyMs: Long?, val total: Int)
    private val _events = MutableSharedFlow<Decision>(extraBufferCapacity = 32)
    val events = _events.asSharedFlow()
    private val _lastDecision = MutableStateFlow<Decision?>(null)
    val lastDecision = _lastDecision.asStateFlow()
    private var sequence = 0L

    @Synchronized private fun publish(pillar: Pillar, stage: String) {
        val event = Decision(pillar, stage, ++sequence)
        _lastDecision.value = event
        _events.tryEmit(event)
    }

    fun pillarForPlan(plan: BrainTaskPlan): Pillar = when {
        plan.releaseAction != null -> Pillar.EVOLUTION
        plan.requiresWebSearch || plan.prefersDeepResearch -> Pillar.OMNI_WEB
        plan.domain == KnowledgeDomain.IMAGE_UNDERSTANDING -> Pillar.SENSORY
        else -> Pillar.COGNITIVE
    }

    fun recordVoiceInput() = publish(Pillar.SENSORY, "Confirmed voice input")
    fun recordTextInput() = publish(Pillar.COGNITIVE, "Text request received")
    fun recordPlan(plan: BrainTaskPlan) = publish(pillarForPlan(plan), "Classified")

    fun recordRoute(plan: BrainTaskPlan, route: SmartRouteResult) {
        val pillar = when (route.target) {
            RouteTarget.ANDROID_DIRECT_EXECUTION -> Pillar.SENSORY
            RouteTarget.LOCAL_RELEASE_UPDATE -> Pillar.EVOLUTION
            RouteTarget.LIVE_WEB_SEARCH, RouteTarget.DEEP_RESEARCH_ENGINE -> Pillar.OMNI_WEB
            RouteTarget.BLOCKED_ZERO_CREDITS -> Pillar.CYBER
            else -> pillarForPlan(plan)
        }
        publish(pillar, if (route.target == RouteTarget.BLOCKED_ZERO_CREDITS) "Blocked by policy" else "Route selected")
    }

    /** Shared style mandate for the brain and the existing optional answer reviewer. */
    fun conversationStyle(locale: String): String = com.example.voice.VoiceSpeechPolicy.responseStyle(locale)

    /** Local utilities are deterministic. Never race network requests or dispatch device actions here. */
    fun localAnswer(q: String, locale: String, webEnabled: Boolean, geminiEnabled: Boolean): String? {
        JarvisCapabilityManifest.deviceRegistryAnswer(q, locale)?.let {
            publish(Pillar.SENSORY, "Local device route registry"); return it
        }
        JarvisCapabilityManifest.answer(q, locale, webEnabled, geminiEnabled)?.let {
            publish(Pillar.OMNI_WEB, "Local capability inventory"); return it
        }
        CyberSentinelEngine.answer(q, locale)?.let {
            publish(Pillar.CYBER, "Local safety check"); return it
        }
        OfflineUnitConverter.referenceAnswer(q, locale == "te-IN")?.let {
            publish(Pillar.COGNITIVE, "Offline reference answer"); return it
        }
        FinancialPulseEngine.compareQuotes(q, locale == "te-IN")?.let {
            publish(Pillar.COGNITIVE, "Local supplied quote comparison"); return it
        }
        FinancialPulseEngine.answer(q)?.let {
            publish(Pillar.COGNITIVE, "Local calculator"); return it
        }
        return null
    }

    fun scoreboard(snapshot: MasterCoreSnapshot): List<PillarHealthScoreboard> = Pillar.entries.map { pillar ->
        val observed = pillar.engines.mapNotNull(snapshot.engines::get).filter { it.updatedAtMs > 0L }
        val latency = observed.filter { it.latencySamples > 0 && it.emaLatencyMs > 0L }.map { it.emaLatencyMs }
        PillarHealthScoreboard(pillar, observed.size,
            observed.count { it.health == EngineHealthState.OPTIMAL },
            observed.count { it.health == EngineHealthState.DEGRADED || it.health == EngineHealthState.ISOLATED },
            latency.takeIf { it.isNotEmpty() }?.average()?.toLong(), pillar.engines.size)
    }

    /** No raw diagnostic message reaches the notification shade. */
    fun notificationStatus(message: String): String = when {
        message == "Listening • Offline local wake (Vosk)" || message == "Listening for Hey JARVIS" -> "Neural Core Online • Say 'Hey JARVIS'"
        message == "Acknowledging" || message == "Local voice acknowledgement" -> "Wake acknowledged"
        message == "Listening for command..." || message == "Live" -> "Listening..."
        message == "Thinking..." || message == "Thinking…" -> "Thinking..."
        message == "Speaking Telugu/English reply" -> "Speaking..."
        message == "Connecting Gemini Live native audio" -> "Connecting..."
        message == "Completed" -> "Ready"
        message.startsWith("Starting") || message.startsWith("Wake loading") -> "Initializing neural core"
        message.startsWith("Offline wake paused") || message.contains("privacy", true) || message.contains("permission", true) -> "Wake paused • Check settings"
        else -> "Standby • Check voice status in app"
    }
}
