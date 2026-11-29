package com.example.ai

import com.example.autonomous.ReleaseVoiceAction
import com.example.control.DeviceActionExecutor
import com.example.control.NotificationInbox
import com.example.data.AiProvider
import com.example.data.ApiQuotaTracker
import com.example.data.ApiSlot
import com.example.data.ApiSlotManager
import com.example.data.IntelligenceMode
import com.example.data.OmegaSettings
import com.example.data.SlotProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

data class AgentReplyResult(
    val replyText: String,
    val executedTools: List<String> = emptyList(),
    val sources: List<WebSourceReference> = emptyList(),
    val latencyMs: Long = 0L,
    val usedModel: String = "",
    val providerUsed: String = "",
    val domain: KnowledgeDomain = KnowledgeDomain.GENERAL_KNOWLEDGE,
    val intelligenceMode: IntelligenceMode = IntelligenceMode.SMART,
    val releaseAction: ReleaseVoiceAction? = null
)

data class ActiveBrainModel(val modelId: String = "", val shiftReason: String = "", val shiftAtMs: Long = 0L)

data class ConnectionDiagnosticResult(
    val isSuccess: Boolean,
    val providerLabel: String,
    val modelId: String,
    val latencyMs: Long,
    val summary: String,
    val httpCode: Int = 0
)

/**
 * V110 Master AI Repository (Sections 3, 4, 5, 10, 11, 15, 16, 17):
 * - Supports ONLY Google Gemini Direct & OpenAI GPT (plus Sarvam Voice slots)
 * - Uses temporary in-memory live-session context ONLY (no persistent Personal Memory/Chat DB bloat)
 * - Real live Internet Search (Gemini Google Search Grounding, Deep Research, OpenAI Web Search)
 * - Safe website extraction with untrusted-content prompt boundaries
 * - Automatic provider switching with strict Free Priority & Paid Authorization enforcement
 */
class PanduAiRepository(
    private val settingsProvider: () -> OmegaSettings,
    private val slotManager: ApiSlotManager,
    private val actionExecutor: DeviceActionExecutor
) {
    private val localRouter = LocalCommandRouter(actionExecutor)
    private val discoveryService = ModelDiscoveryService()
    private val openAiClient = SmartGatewayClient()
    private val webResearch = WebResearchClient()

    private val httpClient = ConnectionRecoveryManager.providerBuilder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(50, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .callTimeout(60, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    // Temporary live-session context only (explicitly permitted & cleared on exit per Section 16)
    private val liveSessionHistory = mutableListOf<Pair<String, String>>()

    private data class CachedGeminiCatalog(val catalog: DiscoveredModelsResult, val verifiedAtMs: Long)
    private val geminiCatalogs = java.util.concurrent.ConcurrentHashMap<String, CachedGeminiCatalog>()
    private val catalogRefreshMs = 5 * 60_000L
    private fun geminiKeyId(key: String) = java.security.MessageDigest.getInstance("SHA-256").digest(key.trim().toByteArray()).joinToString("") { "%02x".format(it.toInt() and 255) }
    private fun modelsFor(key: String) = geminiCatalogs[geminiKeyId(key)]?.catalog?.chatModels.orEmpty()
    private fun rememberCatalog(key: String, catalog: DiscoveredModelsResult) {
        if (geminiCatalogs.size >= 16) geminiCatalogs.clear()
        geminiCatalogs[geminiKeyId(key)] = CachedGeminiCatalog(catalog, android.os.SystemClock.elapsedRealtime())
        cachedGeminiModels = catalog.chatModels
        cachedGeminiLiveModels = catalog.liveVoiceModels
    }
    private val _activeBrainModel = MutableStateFlow(ActiveBrainModel())
    val activeBrainModel = _activeBrainModel.asStateFlow()
    private val modelCooldown = GeminiModelSelectionPolicy.textCooldown
    // Project identity is not exposed by the key's model list. Conservatively share
    // a model cooldown across Gemini keys, so another key cannot bypass the same quota.
    private val sharedQuotaScope = "gemini-project-unknown"
    private fun scopeFor(slot: ApiSlot) = slot.id + ":" + geminiKeyId(slot.apiKey)
    private fun cooling(slot: ApiSlot, model: String): Boolean {
        val now = System.currentTimeMillis()
        val canonical = GeminiModelSelectionPolicy.canonical(model)
        return modelCooldown.blocked(scopeFor(slot), canonical, now) || modelCooldown.blocked(sharedQuotaScope, canonical, now) ||
            modelCooldown.blocked(sharedQuotaScope, "*", now) ||
            GeminiModelSelectionPolicy.requestBudget.providerBlocked(model, now)
    }
    private fun markQuota(slot: ApiSlot, model: String, message: String) {
        val now = System.currentTimeMillis()
        val delay = GeminiModelSelectionPolicy.quotaDelayMs(message, now)
        val canonical = GeminiModelSelectionPolicy.canonical(model)
        modelCooldown.mark(scopeFor(slot), canonical, now, delay)
        modelCooldown.mark(sharedQuotaScope, canonical, now, delay)
        GeminiModelSelectionPolicy.requestBudget.markProviderCooldown(canonical, now, delay)
        if (GeminiModelSelectionPolicy.isProjectWideQuota(message)) {
            modelCooldown.mark(sharedQuotaScope, "*", now, delay)
            GeminiModelSelectionPolicy.requestBudget.markProviderCooldown("*", now, delay)
        }
    }
    private fun markUnavailable(slot: ApiSlot, model: String, message: String) {
        if (parseHttpCode(message) in setOf(404, 500, 502, 503, 504) ||
            GeminiCompatibility.isModelAccessDenied(message) ||
            (parseHttpCode(message) == 400 && GeminiCompatibility.tryAnotherTextModel(message)) ||
            message.contains("Empty Gemini model response", true) ||
            GeminiCompatibility.isIncompleteStream(message)) {
            modelCooldown.mark(scopeFor(slot), GeminiModelSelectionPolicy.canonical(model), System.currentTimeMillis(), 60_000L)
        }
    }
    private fun activateModel(model: String, quotaShift: Boolean = false) {
        val old = _activeBrainModel.value
        if (old.modelId != model) {
            _activeBrainModel.value = ActiveBrainModel(model, if (quotaShift) "Free quota limit" else "", if (quotaShift) System.currentTimeMillis() else 0L)
        }
    }
    private suspend fun geminiQueue(slot: ApiSlot, preferred: String, freePriority: Boolean): List<String> {
        val id = geminiKeyId(slot.apiKey)
        val cached = geminiCatalogs[id]
        if (cached == null || android.os.SystemClock.elapsedRealtime() - cached.verifiedAtMs >= catalogRefreshMs) {
            val result = discoveryService.discoverGeminiModels(slot.apiKey)
            val catalog = result.getOrNull()
            if (catalog != null) {
                rememberCatalog(slot.apiKey, catalog)
            } else {
                val error = result.exceptionOrNull()
                if (error is CancellationException) throw error
                if (cached == null || parseHttpCode(error?.message) in setOf(401, 403)) {
                    throw IOException(error?.message ?: "Gemini model discovery failed", error)
                }
            }
        }
        val catalog = modelsFor(slot.apiKey)
        // Gemini is restricted to the account's free allowlist, even on a paid-authorized slot.
        return GeminiModelSelectionPolicy.orderedFreeQueue(catalog)
    }

    @Volatile var cachedGeminiModels: List<String> = emptyList()
        private set
    @Volatile var cachedGeminiLiveModels: List<String> = emptyList()
        private set
    @Volatile var cachedOpenAiModels: List<String> = emptyList()
        private set
    @Volatile var lastBrainPlan: BrainTaskPlan? = null
        private set
    @Volatile var lastRouteResult: SmartRouteResult? = null
        private set
    @Volatile var lastActivityState: AiActivityState = AiActivityState.STANDBY
        private set

    /** Called only while foreground and online. No credentials in warm-up requests. */
    internal suspend fun warmConnections() = coroutineScope {
        val s = settingsProvider()
        val urls = slotManager.getOrderedChatSlots().map { slot ->
            if (slot.provider == SlotProvider.GEMINI) "https://generativelanguage.googleapis.com" else slot.baseUrl
        }.toMutableList()
        if (s.cloudAudioConsentGranted && s.effectiveSarvamKey().isNotBlank()) urls.add("https://api.sarvam.ai")
        urls.distinct().take(3).forEach { url -> launch { ConnectionRecoveryManager.prewarm(url) } }
    }

    fun clearSessionContext() {
        synchronized(liveSessionHistory) { liveSessionHistory.clear() }
    }

    private fun rememberSessionTurn(userText: String, replyText: String) {
        synchronized(liveSessionHistory) {
            liveSessionHistory.add("user" to userText.take(1000))
            liveSessionHistory.add("assistant" to replyText.take(1500))
            while (liveSessionHistory.size > 12) liveSessionHistory.removeAt(0)
        }
    }

    suspend fun discoverAllConfiguredModels(): Result<Pair<DiscoveredModelsResult?, DiscoveredModelsResult?>> =
        withContext(Dispatchers.IO) {
            val s = settingsProvider()
            slotManager.syncPrimarySettingsToSlots()
            val geminiKey = s.effectiveGeminiKey().ifBlank {
                slotManager.slots.value.firstOrNull { it.provider == SlotProvider.GEMINI && it.enabled }?.apiKey.orEmpty()
            }
            val openAiSlot = slotManager.slots.value.firstOrNull { it.provider == SlotProvider.OPENAI && it.enabled && it.apiKey.isNotBlank() }
            val openAiKey = s.effectiveOpenAiKey().ifBlank { openAiSlot?.apiKey.orEmpty() }
            val openAiBase = openAiSlot?.baseUrl ?: s.openAiBaseUrl

            if (geminiKey.isBlank() && openAiKey.isBlank()) {
                return@withContext Result.failure(IllegalArgumentException("Add at least one Gemini or OpenAI API key to discover models."))
            }

            var gemRes: DiscoveredModelsResult? = null
            var oaiRes: DiscoveredModelsResult? = null
            var firstError: Throwable? = null

            if (geminiKey.isNotBlank()) {
                discoveryService.discoverGeminiModels(geminiKey)
                    .onSuccess {
                        rememberCatalog(geminiKey, it)
                        gemRes = it
                    }
                    .onFailure { firstError = it }
            }
            if (openAiKey.isNotBlank()) {
                discoveryService.discoverOpenAiModels(openAiKey, openAiBase)
                    .onSuccess {
                        cachedOpenAiModels = it.chatModels
                        oaiRes = it
                    }
                    .onFailure { if (firstError == null) firstError = it }
            }
            if (gemRes == null && oaiRes == null) {
                Result.failure(firstError ?: IOException("Model discovery failed"))
            } else {
                Result.success(gemRes to oaiRes)
            }
        }

    suspend fun testSlotConnection(slot: ApiSlot): ConnectionDiagnosticResult = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        if (slot.apiKey.isBlank()) {
            return@withContext ConnectionDiagnosticResult(false, slot.provider.label, slot.preferredModel, 0L, "API key is empty.", 0)
        }
        return@withContext when (slot.provider) {
            SlotProvider.GEMINI -> {
                try {
                    val discovered = discoveryService.discoverGeminiModels(slot.apiKey).getOrNull()
                    if (discovered != null) {
                        rememberCatalog(slot.apiKey, discovered)
                    }
                    val model = GeminiModelSelectionPolicy.orderedFreeQueue(modelsFor(slot.apiKey)).firstOrNull {
                        GeminiModelSelectionPolicy.canonical(it) == GeminiModelSelectionPolicy.canonical(slot.preferredModel)
                    } ?: throw IOException("Selected model not in authenticated free model catalog")
                    if (cooling(slot, model)) throw IOException("HTTP 429 local model cooldown")
                    val payload = JSONObject().put(
                        "contents",
                        JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", "Reply OK."))))
                    )
                    val used = model
                    val res = try { postGemini(slot.apiKey, used, payload) } catch (e: IOException) {
                        if (GeminiModelSelectionPolicy.isQuota(e.message.orEmpty()) && !e.message.orEmpty().contains("local model")) markQuota(slot, used, e.message.orEmpty())
                        throw e
                    }
                    val text = extractGeminiText(res).ifBlank { throw IOException("No text returned by $used") }
                    val latency = (System.currentTimeMillis() - started).coerceAtLeast(1L)
                    slotManager.recordOutcome(slot.id, 200, latency, null)
                    ConnectionDiagnosticResult(true, slot.provider.label, used, latency, "CONNECTED (${latency}ms) • $used • $text", 200)
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    val code = parseHttpCode(e.message)
                    val latency = (System.currentTimeMillis() - started).coerceAtLeast(1L)
                    // A single model's failure is not proof that this key is invalid.
                    if (code == 401) slotManager.recordOutcome(slot.id, code, latency, e.message)
                    ConnectionDiagnosticResult(false, slot.provider.label, slot.preferredModel, latency, e.message ?: "Gemini test failed", code)
                }
            }
            SlotProvider.OPENAI -> {
                try {
                    val reply = openAiClient.answerOpenAi(
                        baseUrl = slot.baseUrl,
                        apiKey = slot.apiKey,
                        preferredModel = slot.preferredModel,
                        intelligenceMode = IntelligenceMode.FAST,
                        freePriority = false,
                        question = "Reply OK.",
                        system = "Be concise."
                    )
                    val latency = (System.currentTimeMillis() - started).coerceAtLeast(1L)
                    slotManager.recordOutcome(slot.id, 200, latency, null)
                    ConnectionDiagnosticResult(true, slot.provider.label, reply.model, latency, "CONNECTED (${latency}ms) • ${reply.model} • ${reply.text}", 200)
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    val code = parseHttpCode(e.message)
                    val latency = (System.currentTimeMillis() - started).coerceAtLeast(1L)
                    slotManager.recordOutcome(slot.id, code, latency, e.message)
                    ConnectionDiagnosticResult(false, slot.provider.label, slot.preferredModel, latency, e.message ?: "OpenAI test failed", code)
                }
            }
            SlotProvider.SARVAM -> {
                try {
                    val res = com.example.voice.SarvamVoiceClient.testConnection(slot.apiKey)
                    val latency = (System.currentTimeMillis() - started).coerceAtLeast(1L)
                    res.fold(
                        onSuccess = { info ->
                            slotManager.recordOutcome(slot.id, 200, latency, null)
                            ConnectionDiagnosticResult(true, slot.provider.label, slot.preferredModel, latency, "CONNECTED (${latency}ms) • $info", 200)
                        },
                        onFailure = { err ->
                            val code = parseHttpCode(err.message)
                            slotManager.recordOutcome(slot.id, code, latency, err.message)
                            ConnectionDiagnosticResult(false, slot.provider.label, slot.preferredModel, latency, err.message ?: "Sarvam connection failed", code)
                        }
                    )
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    val latency = (System.currentTimeMillis() - started).coerceAtLeast(1L)
                    slotManager.recordOutcome(slot.id, 0, latency, e.message)
                    ConnectionDiagnosticResult(false, slot.provider.label, slot.preferredModel, latency, e.message ?: "Sarvam test failed", 0)
                }
            }
        }
    }

    suspend fun answerBackgroundQuestion(prompt: String, onSpeechPartial: (String) -> Unit = {}): Result<String> = withContext(Dispatchers.IO) {
        CreatorIdentity.reply(prompt)?.let { return@withContext Result.success(it) }
        val s = settingsProvider()
        val plan = MasterAiBrain.classifyAndPlan(
            userMessage = prompt,
            configuredMode = s.intelligenceMode,
            hasImage = false,
            configuredLanguage = s.languageTag,
            webSearchEnabled = s.webSearchGrounding,
            deepResearchEnabled = false
        )
        val slots = slotManager.getOrderedChatSlots()
        val first = slots.firstOrNull()
            ?: return@withContext Result.failure(IllegalStateException("Configure a Gemini or OpenAI API key first."))

        val bgInstruction = "${plan.workflowInstruction} No mobile control tools or private actions run during background Q&A."
        return@withContext runCatching {
            if (plan.requiresWebSearch) {
                runSearchPipeline(slots, prompt, plan, s) { _, _ -> }
                    .fold(onSuccess = { it.answerText }, onFailure = { liveSearchUnavailable(plan) })
            } else if (SmartAiTaskRouter.isFastVoiceQuestion(prompt, plan)) {
                // Background replies remain a single text result; the service itself is unchanged.
                fastVoiceReply(slots, prompt, plan, s, {}, onSpeechPartial).getOrThrow().replyText
            } else if (first.provider == SlotProvider.GEMINI) {
                val payload = JSONObject()
                    .put("system_instruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", bgInstruction))))
                    .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", prompt)))))
                val (json, _) = postGeminiWithFallback(first, GeminiModelSelectionPolicy.buildCandidates(s.geminiChatModel, modelsFor(first.apiKey)), payload, s.freeModelPriority)
                extractGeminiText(json).ifBlank { throw IOException("Empty reply") }
            } else {
                openAiClient.answerOpenAi(
                    baseUrl = first.baseUrl,
                    apiKey = first.apiKey,
                    preferredModel = first.preferredModel.ifBlank { s.openAiModel },
                    intelligenceMode = plan.intelligenceMode,
                    freePriority = s.freeModelPriority,
                    question = prompt,
                    system = bgInstruction
                ).text
            }
        }.onFailure { if (it is CancellationException) throw it }
    }

    suspend fun sendMessage(
        userMessage: String,
        attachedImageBase64: String? = null,
        onActivityChange: (AiActivityState, String) -> Unit = { _, _ -> },
        onPartialReply: (String) -> Unit = {}
    ): Result<AgentReplyResult> = sendInteractiveMessage(userMessage, attachedImageBase64, false, onActivityChange, onPartialReply)

    internal suspend fun sendInteractiveMessage(
        userMessage: String,
        attachedImageBase64: String? = null,
        fastVoice: Boolean = false,
        onActivityChange: (AiActivityState, String) -> Unit = { _, _ -> },
        onPartialReply: (String) -> Unit = {},
        onSpeechPartial: (String) -> Unit = {}
    ): Result<AgentReplyResult> = withContext(Dispatchers.IO) {
        val s = settingsProvider()
        val started = System.currentTimeMillis()
        val plan = MasterAiBrain.classifyAndPlan(
            userMessage = userMessage,
            configuredMode = s.intelligenceMode,
            hasImage = !attachedImageBase64.isNullOrBlank(),
            configuredLanguage = s.languageTag,
            webSearchEnabled = s.webSearchGrounding,
            deepResearchEnabled = s.deepResearchEnabled
        )
        lastBrainPlan = plan
        val isDirect = attachedImageBase64.isNullOrBlank() && DirectDeviceCommand.parse(userMessage) != null
        lastRouteResult = SmartAiTaskRouter.route(
            plan = plan,
            activeProvider = s.activeProvider,
            hasGeminiKey = s.effectiveGeminiKey().isNotBlank() || slotManager.getOrderedChatSlots().any { it.provider == SlotProvider.GEMINI },
            hasOpenAiKey = s.effectiveOpenAiKey().isNotBlank() || slotManager.slots.value.any { it.provider == SlotProvider.OPENAI && it.enabled && it.apiKey.isNotBlank() },
            freePriority = s.freeModelPriority,
            allowPaidModels = s.allowPaidModels,
            preferredGeminiModel = s.geminiChatModel,
            preferredOpenAiModel = s.openAiModel,
            isDirectCommand = isDirect
        )

        // 1. Self-upgrade / Release Update voice commands (Section 15)
        if (attachedImageBase64.isNullOrBlank() && plan.releaseAction != null) {
            val reply = when (plan.releaseAction) {
                ReleaseVoiceAction.CHECK_FOR_UPDATES -> "Checking verified release updates in Self-Upgrade Center."
                ReleaseVoiceAction.UPGRADE_SELF -> "Checking and verifying the latest signed release for upgrade."
            }
            return@withContext Result.success(
                AgentReplyResult(
                    replyText = reply,
                    latencyMs = 1L,
                    usedModel = "local-self-upgrade",
                    providerUsed = "JARVIS Self-Upgrade",
                    domain = plan.domain,
                    intelligenceMode = plan.intelligenceMode,
                    releaseAction = plan.releaseAction
                )
            )
        }

        // 2. Developer Identity (Section 17)
        if (attachedImageBase64.isNullOrBlank()) {
            CreatorIdentity.reply(userMessage)?.let { reply ->
                rememberSessionTurn(userMessage, reply)
                return@withContext Result.success(
                    AgentReplyResult(
                        replyText = reply,
                        latencyMs = 1L,
                        usedModel = "local-identity",
                        providerUsed = "JARVIS Core",
                        domain = plan.domain,
                        intelligenceMode = plan.intelligenceMode
                    )
                )
            }
        }

        // 3. Direct Android Device Control fast-path (no AI roundtrip latency)
        if (attachedImageBase64.isNullOrBlank()) {
            localRouter.executeExplicit(userMessage)?.let { hit ->
                coroutineContext.ensureActive()
                onActivityChange(AiActivityState.EXECUTING, "Executed: ${hit.executedTool}")
                rememberSessionTurn(userMessage, hit.replyText)
                return@withContext Result.success(
                    AgentReplyResult(
                        replyText = hit.replyText,
                        executedTools = listOf(hit.executedTool),
                        latencyMs = (System.currentTimeMillis() - started).coerceAtLeast(1L),
                        usedModel = "android-direct",
                        providerUsed = "Android Direct Control",
                        domain = plan.domain,
                        intelligenceMode = plan.intelligenceMode
                    )
                )
            }
        }

        // 4. Cost Protection Guard
        val snap = ApiQuotaTracker.snapshot.value
        val costGuard = CostProtectionPolicy.evaluateRequest(
            totalRequests = ApiQuotaTracker.requestsToday(),
            knownCostUsd = snap.knownCostUsd,
            providerBudgetUsd = 0.0,
            isFreeMode = !s.allowPaidModels || s.freeModelPriority
        )
        if (!costGuard.allowed) {
            return@withContext Result.failure(IllegalStateException(costGuard.reason ?: "Request quota cap reached"))
        }

        val orderedSlots = slotManager.getOrderedChatSlots()
        if (orderedSlots.isEmpty()) {
            val paidLockedHint = if (!s.allowPaidModels && s.effectiveOpenAiKey().isNotBlank() && s.effectiveGeminiKey().isBlank()) {
                "Paid OpenAI models require explicit Paid Models authorization in Settings."
            } else {
                "Configure a Gemini or OpenAI API key in Settings to use AI features."
            }
            return@withContext Result.failure(IllegalStateException(paidLockedHint))
        }

        // 5. Website Extraction (Untrusted content fenced cleanly)
        var effectivePrompt = userMessage
        val extractedSources = mutableListOf<WebSourceReference>()
        if (plan.extractedUrl != null) {
            onActivityChange(AiActivityState.SEARCHING, "Extracting public HTTPS website...")
            webResearch.fetchUntrustedWebsiteSummary(plan.extractedUrl).onSuccess { fenced ->
                effectivePrompt = "$userMessage\n\n$fenced"
                extractedSources.add(WebSourceReference(plan.extractedUrl.removePrefix("https://").substringBefore('/'), plan.extractedUrl, "Website"))
            }.onFailure { err ->
                effectivePrompt = "$userMessage\n[Note: Website fetch blocked or failed: ${err.message}]"
            }
        }

        // 6. Live Internet Search & Deep Research (Section 5)
        if (attachedImageBase64.isNullOrBlank() && plan.requiresWebSearch && plan.extractedUrl == null) {
            val search = runSearchPipeline(orderedSlots, effectivePrompt, plan, s, onActivityChange)
            val res = search.getOrNull()
            if (res != null) {
                if (res.sources.isNotEmpty()) MasterIntelligenceCore.recordVerified(EngineId.INTERNET_SEARCH)
                rememberSessionTurn(userMessage, res.answerText)
                val allSources = (extractedSources + res.sources).distinctBy { it.url }
                return@withContext Result.success(
                    AgentReplyResult(
                        replyText = res.answerText,
                        executedTools = listOf(if (res.usedDeepResearch) "deep_research" else "live_web_search"),
                        sources = allSources,
                        latencyMs = (System.currentTimeMillis() - started).coerceAtLeast(1L),
                        usedModel = res.engineUsed,
                        providerUsed = res.engineUsed,
                        domain = plan.domain,
                        intelligenceMode = plan.intelligenceMode
                    )
                )
            }
            // A failed live lookup must not silently become an ungrounded current-facts answer.
            return@withContext Result.success(AgentReplyResult(
                replyText = liveSearchUnavailable(plan),
                providerUsed = "Live web search unavailable: " + WebResearchClient.searchFailureDetail(search.exceptionOrNull()),
                domain = plan.domain, intelligenceMode = plan.intelligenceMode,
                latencyMs = (System.currentTimeMillis() - started).coerceAtLeast(1L)
            ))
        }

        // Only ordinary Q&A uses a speculative fast path; tool calls keep the established route.
        if (fastVoice && attachedImageBase64.isNullOrBlank() && SmartAiTaskRouter.isFastVoiceQuestion(userMessage, plan)) {
            onActivityChange(AiActivityState.THINKING, "Fast voice response")
            val fast = fastVoiceReply(orderedSlots, effectivePrompt, plan, s, onPartialReply, onSpeechPartial)
            fast.onSuccess { rememberSessionTurn(userMessage, it.replyText) }
            return@withContext fast
        }

        // 7. Execute AI Brain across ordered slots with automatic HTTP recovery & provider switching
        val diagnosticChain = java.util.UUID.randomUUID().toString()
        var lastErr: Exception? = null
        for (slot in orderedSlots) {
            coroutineContext.ensureActive()
            val slotStarted = System.currentTimeMillis()
            val attempt = ConnectionRecoveryManager.runWithAutoRecovery(maxAttempts = 2) {
                runCatching {
                    when (slot.provider) {
                        SlotProvider.GEMINI -> executeGeminiTurn(
                            slot = slot,
                            prompt = effectivePrompt,
                            settings = s,
                            plan = plan,
                            imageBase64 = attachedImageBase64,
                            onActivityChange = onActivityChange
                        )
                        SlotProvider.OPENAI -> {
                            onActivityChange(AiActivityState.THINKING, "Thinking (${slot.preferredModel})...")
                            val historyCopy = synchronized(liveSessionHistory) { liveSessionHistory.toList() }
                            val sys = "${plan.workflowInstruction}\nDevice Context: ${actionExecutor.getDeviceContextLine()}"
                            val reply = openAiClient.answerOpenAi(
                                baseUrl = slot.baseUrl,
                                apiKey = slot.apiKey,
                                preferredModel = slot.preferredModel.ifBlank { s.openAiModel },
                                intelligenceMode = plan.intelligenceMode,
                                freePriority = s.freeModelPriority,
                                question = effectivePrompt,
                                system = sys,
                                previous = historyCopy,
                                imageBase64 = attachedImageBase64,
                                onPartial = onPartialReply
                            )
                            AgentReplyResult(
                                replyText = reply.text,
                                sources = extractedSources,
                                latencyMs = System.currentTimeMillis() - started,
                                usedModel = reply.model,
                                providerUsed = "OpenAI GPT (${reply.model})",
                                domain = plan.domain,
                                intelligenceMode = plan.intelligenceMode
                            )
                        }
                        SlotProvider.SARVAM -> throw IOException("Sarvam slot is dedicated to Voice engine")
                    }
                }
            }
            if (attempt.isSuccess) {
                val out = attempt.getOrThrow()
                if (out.usedModel.isNotBlank()) activateModel(out.usedModel)
                MasterIntelligenceCore.recordVerified(EngineId.AI_BRAIN)
                MasterIntelligenceCore.recordVerified(EngineId.API)
                slotManager.recordOutcome(slot.id, 200, System.currentTimeMillis() - slotStarted, null)
                rememberSessionTurn(userMessage, out.replyText)
                return@withContext Result.success(out)
            }
            val err = attempt.exceptionOrNull() as? Exception
            if (err is CancellationException) throw err
            lastErr = err
            val code = parseHttpCode(err?.message)
            com.example.security.CrashRecoveryHandler.recordProviderFailure(diagnosticChain, slot.provider.label, err?.message ?: "AI provider failed", err, code.takeIf { it > 0 })
            slotManager.recordOutcome(slot.id, code, System.currentTimeMillis() - slotStarted, err?.message)
            if (code == 401 || code == 403 || code == 429 || code in listOf(500, 502, 503, 504)) {
                continue
            }
        }
        MasterIntelligenceCore.recordFailure(EngineId.AI_BRAIN, "All configured AI providers failed")
        Result.failure(lastErr ?: IOException("All configured AI providers failed"))
    }

    private fun liveSearchUnavailable(plan: BrainTaskPlan): String =
        if (plan.responseLanguage == "te-IN") "ప్రస్తుతం తాజా సమాచారాన్ని నిర్ధారించలేకపోయాను. దయచేసి మళ్లీ అడగండి."
        else "I couldn't verify the latest information right now. Please try again."

    private suspend fun fastVoiceReply(
        slots: List<ApiSlot>, query: String, plan: BrainTaskPlan, s: OmegaSettings,
        onPartial: (String) -> Unit, onSpeech: (String) -> Unit
    ): Result<AgentReplyResult> {
        val diagnosticChain = java.util.UUID.randomUUID().toString()
        var failure: Throwable = IOException("No available AI slot")
        val started = System.currentTimeMillis()
        val history = synchronized(liveSessionHistory) { liveSessionHistory.toList() }
        val instruction = plan.workflowInstruction + " Speak naturally. Default to two or three short sentences; expand when the user explicitly requests detail. Start with the direct answer. No markdown or tool calls."
        val eligible = slots.filter { it.provider == SlotProvider.GEMINI || it.provider == SlotProvider.OPENAI }
        for ((index, slot) in eligible.withIndex()) {
            coroutineContext.ensureActive()
            val emitted = AtomicBoolean(false)
            val slotStarted = System.currentTimeMillis()
            val result = ConnectionRecoveryManager.firstTextDeadline(index < eligible.lastIndex && !(slot.provider == SlotProvider.GEMINI && !slot.isPaidTier), { text ->
                emitted.set(true)
                onPartial(text)
                onSpeech(text)
            }) { partial ->
                val reply = when (slot.provider) {
                    SlotProvider.GEMINI -> streamGeminiVoice(slot, query, instruction, history, s, partial)
                    SlotProvider.OPENAI -> openAiClient.answerOpenAi(
                        baseUrl = slot.baseUrl, apiKey = slot.apiKey,
                        preferredModel = slot.preferredModel.ifBlank { s.openAiModel },
                        intelligenceMode = IntelligenceMode.FAST, freePriority = s.freeModelPriority,
                        question = query, system = instruction, previous = history, onPartial = partial, fastStart = true
                    )
                    else -> throw IOException("Voice-only slot")
                }
                AgentReplyResult(replyText = reply.text, usedModel = reply.model,
                    providerUsed = slot.provider.label, domain = plan.domain, intelligenceMode = plan.intelligenceMode,
                    latencyMs = (System.currentTimeMillis() - started).coerceAtLeast(1L))
            }
            if (result.isSuccess) {
                result.getOrNull()?.usedModel?.takeIf { it.isNotBlank() }?.let { activateModel(it) }
                MasterIntelligenceCore.recordVerified(EngineId.AI_BRAIN)
                MasterIntelligenceCore.recordVerified(EngineId.API)
                slotManager.recordOutcome(slot.id, 200, System.currentTimeMillis() - slotStarted, null)
                return result
            }
            failure = result.exceptionOrNull() ?: IOException("AI slot failed")
            if (failure is CancellationException) throw failure
            com.example.security.CrashRecoveryHandler.recordProviderFailure(diagnosticChain, slot.provider.label, failure.message ?: "AI slot failed", failure)
            slotManager.recordOutcome(slot.id, parseHttpCode(failure.message), System.currentTimeMillis() - slotStarted, failure.message)
            // Never replay a request after exposing partial output.
            if (emitted.get()) return Result.failure(IOException("Voice response interrupted; please ask again."))
        }
        MasterIntelligenceCore.recordFailure(EngineId.AI_BRAIN, failure.message ?: "AI slot failed")
        return Result.failure(failure)
    }

    private suspend fun streamGeminiVoice(
        slot: ApiSlot, query: String, instruction: String, history: List<Pair<String, String>>,
        s: OmegaSettings, onPartial: (String) -> Unit
    ): SmartGatewayClient.Reply {
        val chain = geminiQueue(slot, s.geminiChatModel.ifBlank { slot.preferredModel }, s.freeModelPriority)
        val contents = JSONArray()
        history.takeLast(8).forEach { (role, value) ->
            contents.put(JSONObject().put("role", if (role == "user") "user" else "model")
                .put("parts", JSONArray().put(JSONObject().put("text", value))))
        }
        contents.put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", query))))
        val payload = JSONObject().put("system_instruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", instruction))))
            .put("contents", contents).put("generationConfig", JSONObject().put("maxOutputTokens", 768))
        var last: IOException? = null
        var quotaShift = false
        for (model in chain) {
            coroutineContext.ensureActive()
            if (cooling(slot, model)) { quotaShift = true; continue }
            val requestPayload = if (model.startsWith("gemma-")) gemmaTextPayload(payload) ?: continue else payload
            if (GeminiModelSelectionPolicy.isFreeTextModel(model) && !GeminiModelSelectionPolicy.requestBudget.reserve(model, GeminiModelSelectionPolicy.estimatedTokens(requestPayload.toString()))) { quotaShift = true; continue }
            var exposed = false
            val req = Request.Builder()
                .url("https://generativelanguage.googleapis.com/v1beta/models/${model.removePrefix("models/")}:streamGenerateContent?alt=sse")
                .header("x-goog-api-key", slot.apiKey.trim())
                .post(requestPayload.toString().toRequestBody("application/json; charset=utf-8".toMediaType())).build()
            try {
                val streamStarted = System.currentTimeMillis()
                val text = httpClient.newCall(req).awaitParsed { resp ->
                    if (!resp.isSuccessful) throw geminiHttpError(resp.code, resp.boundedJsonText(2L * 1024L * 1024L), resp.header("Retry-After"))
                    val source = resp.body?.source() ?: throw IOException("Empty Gemini stream")
                    val answer = StringBuilder()
                    var bytes = 0L
                    var complete = false
                    var promptTokens: Long? = null
                    var outputTokens: Long? = null
                    while (!source.exhausted()) {
                        val line = source.readUtf8LineStrict(262144L)
                        bytes += line.toByteArray(Charsets.UTF_8).size + 1L
                        if (bytes > 4L * 1024 * 1024) throw IOException("Gemini stream exceeds limit")
                        if (!line.startsWith("data:")) continue
                        val data = line.substring(5).trim()
                        if (data.isBlank() || data == "[DONE]") continue
                        val json = try { JSONObject(data) } catch (e: org.json.JSONException) {
                            throw IOException("Invalid Gemini stream frame", e)
                        }
                        val block = json.optJSONObject("promptFeedback")?.optString("blockReason").orEmpty()
                        if (block.isNotBlank() && block != "BLOCK_REASON_UNSPECIFIED") throw IOException("Gemini response blocked by provider policy")
                        if (json.has("error")) throw geminiHttpError(json.optJSONObject("error")?.optInt("code", 0) ?: 0, json.toString(), null)
                        json.optJSONObject("usageMetadata")?.let { usage ->
                            promptTokens = usage.optLong("promptTokenCount", -1).takeIf { it >= 0 } ?: promptTokens
                            outputTokens = usage.optLong("candidatesTokenCount", -1).takeIf { it >= 0 } ?: outputTokens
                        }
                        val candidate = json.optJSONArray("candidates")?.optJSONObject(0) ?: continue
                        if (candidate.optString("finishReason") in setOf("SAFETY", "RECITATION", "BLOCKLIST", "PROHIBITED_CONTENT", "SPII", "IMAGE_SAFETY")) {
                            throw IOException("Gemini response blocked by provider policy")
                        }
                        val parts = candidate.optJSONObject("content")?.optJSONArray("parts") ?: JSONArray()
                        for (i in 0 until parts.length()) {
                            val part = parts.optJSONObject(i) ?: continue
                            if (part.optBoolean("thought", false)) continue
                            val delta = part.optString("text")
                            if (answer.length + delta.length > 65536) throw IOException("Gemini answer exceeds limit")
                            answer.append(delta)
                            if (delta.isNotBlank()) { exposed = true; onPartial(answer.toString()) }
                        }
                        if (candidate.optString("finishReason") == "STOP") complete = true
                    }
                    if (!complete || answer.isBlank()) throw IOException("Incomplete Gemini stream")
                    ApiQuotaTracker.recordSuccess(model, promptTokens, outputTokens, (System.currentTimeMillis() - streamStarted).coerceAtLeast(1L))
                    answer.toString().trim()
                }
                activateModel(model, quotaShift)
                return SmartGatewayClient.Reply(text, model)
            } catch (e: IOException) {
                ApiQuotaTracker.recordFailure(model)
                last = e
                if (GeminiModelSelectionPolicy.isQuota(e.message.orEmpty())) {
                    if (!e.message.orEmpty().contains("local model budget")) markQuota(slot, model, e.message.orEmpty())
                    quotaShift = true
                    if (exposed) throw e
                    continue
                }
                markUnavailable(slot, model, e.message.orEmpty())
                if (exposed || !GeminiCompatibility.tryAnotherTextModel(e.message.orEmpty())) throw e
            }
        }
        if (GeminiCompatibility.isModelAccessDenied(last?.message.orEmpty())) {
            throw IOException("No eligible free model has access to streaming", last)
        }
        throw last ?: IOException(if (quotaShift) "HTTP 429: All eligible free models cooling down" else "Gemini streaming unavailable")
    }

    private suspend fun searchGeminiWithFallback(slot: ApiSlot, query: String, instruction: String, allowPaid: Boolean): Result<WebResearchResult> {
        geminiQueue(slot, slot.preferredModel, true)
        val authorized = allowPaid && slot.isPaidTier
        if (slot.isPaidTier && !authorized) return Result.failure(IOException("No eligible authorized Search slot"))
        val models = GeminiModelSelectionPolicy.searchQueue(modelsFor(slot.apiKey), authorized)
        var last: Throwable = IOException(if (models.isEmpty()) "No eligible Google Search model" else "Search models in cooldown")
        for (model in models) {
            coroutineContext.ensureActive()
            if (cooling(slot, model)) continue
            val searchId = "search:" + GeminiModelSelectionPolicy.canonical(model)
            if (modelCooldown.blocked(sharedQuotaScope, searchId, System.currentTimeMillis())) continue
            val result = webResearch.searchGeminiGrounded(slot.apiKey, model, query, instruction, requireGrounding = true, allowPaid = authorized)
            if (result.isSuccess) return result
            last = result.exceptionOrNull() ?: last
            if (last is CancellationException) throw last
            val message = last.message.orEmpty()
            // A model-specific 403 must not suppress other eligible models.
            if ("HTTP 401" in message) break
            if (GeminiModelSelectionPolicy.isQuota(message) && !message.contains("local model budget")) {
                val now = System.currentTimeMillis()
                modelCooldown.mark(sharedQuotaScope, searchId, now, GeminiModelSelectionPolicy.quotaDelayMs(message, now))
                if (GeminiModelSelectionPolicy.isProjectWideQuota(message)) {
                    markQuota(slot, model, message)
                    break
                }
            } else if ((GeminiCompatibility.tryAnotherModel(message) || parseHttpCode(message) in setOf(400, 403)) && !GeminiModelSelectionPolicy.isQuota(message)) {
                modelCooldown.mark(sharedQuotaScope, searchId, System.currentTimeMillis(), 60_000L)
            }
        }
        return Result.failure(last)
    }

    private suspend fun runSearchPipeline(
        orderedSlots: List<ApiSlot>,
        query: String,
        plan: BrainTaskPlan,
        s: OmegaSettings,
        onActivityChange: (AiActivityState, String) -> Unit
    ): Result<WebResearchResult> {
        val instruction = plan.workflowInstruction +
            " Search the web for current facts before answering. Use only supported, cited results." +
            (if (!plan.prefersDeepResearch || !s.deepResearchEnabled) " Answer in two or three short natural spoken sentences." else "")
        var failure: Throwable = IOException("No eligible search provider")
        // An explicitly configured search-only key bypasses unavailable Gemini 2.5 grounding.
        // Send the current search query only; never attach private history or other credentials.
        if (s.tavilySearchKey.isNotBlank() && ApiQuotaTracker.reserveSearch("tavily")) {
            onActivityChange(AiActivityState.SEARCHING, "Searching the live web via Tavily...")
            val search = webResearch.searchTavily(s.tavilySearchKey, query)
            if (search.isSuccess) return search
            val error = search.exceptionOrNull()
            if (error is CancellationException) throw error
            if (error != null) failure = error
            ApiQuotaTracker.coolSearch("tavily", error)
        }
        if (s.exaSearchKey.isNotBlank() && ApiQuotaTracker.reserveSearch("exa")) {
            coroutineContext.ensureActive()
            onActivityChange(AiActivityState.SEARCHING, "Searching cached web sources via Exa...")
            val search = webResearch.searchExa(s.exaSearchKey, query)
            if (search.isSuccess) return search
            val error = search.exceptionOrNull()
            if (error is CancellationException) throw error
            if (error != null) failure = error
            ApiQuotaTracker.coolSearch("exa", error)
        }
        onActivityChange(AiActivityState.SEARCHING, "Searching authorized Gemini models...")
        for (slot in orderedSlots.filter { it.provider == SlotProvider.GEMINI && (!it.isPaidTier || s.allowPaidModels) }) {
            coroutineContext.ensureActive()
            val result = try { searchGeminiWithFallback(slot, query, instruction, s.allowPaidModels) }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { Result.failure<WebResearchResult>(e) }
            if (result.isSuccess) return result
            val error = result.exceptionOrNull()
            if (error is CancellationException) throw error
            if (s.tavilySearchKey.isBlank() && s.exaSearchKey.isBlank() && error != null && (!error.message.orEmpty().startsWith("No eligible") || failure.message.orEmpty().startsWith("No eligible"))) failure = error
            // Unknown project identity: never rotate keys to bypass project quota.
            if (GeminiModelSelectionPolicy.isProjectWideQuota(error?.message.orEmpty())) break
        }
        // A paid key alone is not authorization. Use only an explicitly paid slot with global opt-in.
        if (s.allowPaidModels) {
            val slot = orderedSlots.firstOrNull { it.provider == SlotProvider.OPENAI && it.isPaidTier }
            if (slot != null) {
                coroutineContext.ensureActive()
                onActivityChange(AiActivityState.SEARCHING, "Searching via authorized OpenAI...")
                val result = webResearch.searchOpenAiWeb(slot.apiKey, slot.baseUrl, slot.preferredModel,
                    query, instruction, requireGrounding = true)
                if (result.isSuccess) return result
                val error = result.exceptionOrNull()
                if (error is CancellationException) throw error
                if (error != null) failure = error
            }
        }
        if (!s.allowPaidModels && s.tavilySearchKey.isBlank() && s.exaSearchKey.isBlank() &&
            (parseHttpCode(failure.message) in setOf(400, 403, 404, 429) || failure.message.orEmpty().startsWith("No eligible"))) {
            failure = IOException("Configure a Tavily free Search key", failure)
        }
        val detail = WebResearchClient.searchFailureDetail(failure)
        MasterIntelligenceCore.recordFailure(EngineId.INTERNET_SEARCH, detail)
        return Result.failure(failure)
    }

    private suspend fun executeGeminiTurn(
        slot: ApiSlot,
        prompt: String,
        settings: OmegaSettings,
        plan: BrainTaskPlan,
        imageBase64: String?,
        onActivityChange: (AiActivityState, String) -> Unit
    ): AgentReplyResult {
        val started = System.currentTimeMillis()
        val apiKey = slot.apiKey.trim()
        val chain = geminiQueue(slot, settings.geminiChatModel.ifBlank { slot.preferredModel }, settings.freeModelPriority)
        if (chain.isEmpty()) throw IOException("No discovered compatible Gemini text models available")
        val executedTools = mutableListOf<String>()
        val collectedSources = mutableListOf<WebSourceReference>()
        var activeModel = chain.first()

        val contents = JSONArray()
        synchronized(liveSessionHistory) {
            liveSessionHistory.forEach { (role, txt) ->
                contents.put(
                    JSONObject()
                        .put("role", if (role == "user") "user" else "model")
                        .put("parts", JSONArray().put(JSONObject().put("text", txt)))
                )
            }
        }
        val userParts = JSONArray().put(JSONObject().put("text", prompt))
        if (!imageBase64.isNullOrBlank()) {
            userParts.put(JSONObject().put("inline_data", JSONObject().put("mime_type", "image/jpeg").put("data", imageBase64)))
        }
        contents.put(JSONObject().put("role", "user").put("parts", userParts))

        val systemText = buildSystemPrompt(settings, plan)
        var finalText = ""

        for (hop in 0 until 6) {
            onActivityChange(AiActivityState.THINKING, "Thinking (${activeModel})...")
            val payload = JSONObject()
                .put("system_instruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemText))))
                .put("contents", contents)
                .put("tools", buildGeminiToolsSchema(includeWebSearch = settings.webSearchGrounding))

            val (resJson, usedModel) = postGeminiWithFallback(slot, chain, payload, settings.freeModelPriority)
            activeModel = usedModel
            val cand = resJson.optJSONArray("candidates")?.optJSONObject(0) ?: break
            collectedSources.addAll(WebResearchClient.parseGeminiGroundingSources(cand.optJSONObject("groundingMetadata")))
            val modelContent = cand.optJSONObject("content") ?: break
            val parts = modelContent.optJSONArray("parts") ?: JSONArray()
            contents.put(modelContent)

            val calls = mutableListOf<JSONObject>()
            val sb = StringBuilder()
            for (i in 0 until parts.length()) {
                val p = parts.getJSONObject(i)
                if (p.has("functionCall")) calls.add(p.getJSONObject("functionCall"))
                val t = if (p.optBoolean("thought", false)) "" else p.optString("text", "")
                if (t.isNotBlank()) {
                    if (sb.isNotEmpty()) sb.append("\n")
                    sb.append(t)
                }
            }

            if (calls.isEmpty()) {
                finalText = sb.toString().trim()
                break
            }

            if (!AgentExecutionPolicy.batchAllowed(executedTools.size, calls.size)) {
                finalText = "Action batch limit reached safely."
                break
            }
            val respParts = JSONArray()
            var pendingScreenB64: String? = null
            for (call in calls) {
                val toolName = call.optString("name")
                val args = call.optJSONObject("args") ?: JSONObject()
                executedTools.add(toolName)
                onActivityChange(
                    if (toolName == "live_web_search") AiActivityState.SEARCHING else AiActivityState.EXECUTING,
                    "Running $toolName..."
                )
                val out = actionExecutor.executeTool(
                    name = toolName,
                    args = args,
                    webSearchRunner = { q ->
                        val sr = runSearchPipeline(listOf(slot), q, plan, settings, onActivityChange)
                        sr.onSuccess { collectedSources.addAll(it.sources) }
                        sr.fold(onSuccess = { it.answerText }, onFailure = { "Live search unavailable: " + WebResearchClient.searchFailureDetail(it) })
                    }
                )
                if (out.capturedImageBase64 != null) pendingScreenB64 = out.capturedImageBase64
                respParts.put(JSONObject().put("functionResponse", JSONObject().put("name", toolName).put("response", out.responseJson)))
            }
            contents.put(JSONObject().put("role", "user").put("parts", respParts))
            if (!pendingScreenB64.isNullOrBlank()) {
                contents.put(
                    JSONObject().put("role", "user").put(
                        "parts",
                        JSONArray()
                            .put(JSONObject().put("text", "Captured live screenshot attached for visual verification."))
                            .put(JSONObject().put("inline_data", JSONObject().put("mime_type", "image/jpeg").put("data", pendingScreenB64)))
                    )
                )
            }
        }

        if (finalText.isBlank()) throw IOException("Empty Gemini response from $activeModel")
        return AgentReplyResult(
            replyText = finalText,
            executedTools = executedTools.distinct(),
            sources = collectedSources.distinctBy { it.url },
            latencyMs = (System.currentTimeMillis() - started).coerceAtLeast(1L),
            usedModel = activeModel,
            providerUsed = "Gemini Direct ($activeModel)",
            domain = plan.domain,
            intelligenceMode = plan.intelligenceMode
        )
    }

    private suspend fun postGeminiWithFallback(slot: ApiSlot, chain: List<String>, payload: JSONObject, freePriority: Boolean, reportActive: Boolean = true): Pair<JSONObject, String> {
        val models = geminiQueue(slot, chain.firstOrNull().orEmpty(), freePriority)
        if (models.isEmpty()) throw IOException("No discovered free-tier Gemini text models available")
        var lastErr: IOException? = null
        var quotaShift = false
        for (model in models) {
            coroutineContext.ensureActive()
            if (cooling(slot, model)) { quotaShift = true; continue }
            // Gemma is intentionally text-only here; retain supported system instructions.
            val requestPayload = if (model.startsWith("gemma-")) gemmaTextPayload(payload) ?: continue else payload
            try {
                val response = postGemini(slot.apiKey, model, requestPayload)
                if (reportActive) activateModel(model, quotaShift)
                return response to model
            } catch (e: IOException) {
                lastErr = e
                val msg = e.message.orEmpty()
                if (GeminiModelSelectionPolicy.isQuota(msg)) {
                    if (!msg.contains("local model budget")) markQuota(slot, model, msg)
                    quotaShift = true
                    continue
                }
                val hasToolHistory = payload.toString().contains("\"functionCall\"") || payload.toString().contains("\"functionResponse\"")
                if (GeminiCompatibility.canDowngrade(msg, requestPayload.has("tools"), hasToolHistory)) {
                    val stripped = JSONObject(requestPayload.toString()).apply { remove("tools") }
                    try {
                        val response = postGemini(slot.apiKey, model, stripped)
                        if (reportActive) activateModel(model, quotaShift)
                        return response to model
                    } catch (retry: IOException) {
                        lastErr = retry
                        val reason = retry.message.orEmpty()
                        if (GeminiModelSelectionPolicy.isQuota(reason)) {
                            if (!reason.contains("local model budget")) markQuota(slot, model, reason)
                            quotaShift = true
                            continue
                        }
                        markUnavailable(slot, model, reason)
                        if (!GeminiCompatibility.tryAnotherTextModel(reason)) throw retry
                    }
                } else {
                    markUnavailable(slot, model, msg)
                    if (!GeminiCompatibility.tryAnotherTextModel(msg)) throw e
                }
            }
        }
        if (GeminiCompatibility.isModelAccessDenied(lastErr?.message.orEmpty())) {
            throw IOException("No eligible free model has access to text generation", lastErr)
        }
        throw lastErr ?: IOException(if (quotaShift) "HTTP 429: All eligible free models cooling down" else "No compatible Gemini text model available")
    }

    private fun gemmaTextPayload(payload: JSONObject): JSONObject? {
        val contents = payload.optJSONArray("contents") ?: return null
        for (i in 0 until contents.length()) {
            val parts = contents.optJSONObject(i)?.optJSONArray("parts") ?: return null
            for (j in 0 until parts.length()) {
                val part = parts.optJSONObject(j) ?: return null
                if (!part.has("text") || part.length() != 1) return null
            }
        }
        val result = JSONObject(payload.toString())
        // Gemma 4 supports native systemInstruction. Keep device tools excluded
        // until cross-model function-call history is explicitly validated.
        result.remove("tools")
        val turns = result.optJSONArray("contents") ?: return null
        while (GeminiModelSelectionPolicy.estimatedTokens(result.toString()) > 11_500 && turns.length() > 2) {
            turns.remove(0)
            if (turns.optJSONObject(0)?.optString("role") == "model") turns.remove(0)
        }
        if (turns.length() == 0 || turns.optJSONObject(0)?.optString("role") != "user") return null
        return result.takeIf { GeminiModelSelectionPolicy.estimatedTokens(it.toString()) <= 11_500 }
    }

    private suspend fun postGemini(apiKey: String, model: String, payload: JSONObject): JSONObject {
        if (!GeminiModelSelectionPolicy.isFreeTextModel(model)) throw IOException("Gemini model excluded by free account policy")
        if (!GeminiModelSelectionPolicy.requestBudget.reserve(model, GeminiModelSelectionPolicy.estimatedTokens(payload.toString()))) throw IOException("HTTP 429 local model budget exhausted")
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"
        val req = Request.Builder()
            .url(url)
            .addHeader("x-goog-api-key", apiKey.trim())
            .addHeader("Content-Type", "application/json")
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        val started = System.currentTimeMillis()
        return try {
            httpClient.newCall(req).awaitParsed { resp ->
                val raw = resp.boundedJsonText(2L * 1024L * 1024L)
                if (!resp.isSuccessful) {
                    throw geminiHttpError(resp.code, raw, resp.header("Retry-After"))
                }
                val json = JSONObject(raw)
                val candidate = json.optJSONArray("candidates")?.optJSONObject(0)
                val finish = candidate?.optString("finishReason").orEmpty()
                val block = json.optJSONObject("promptFeedback")?.optString("blockReason").orEmpty()
                if (block.isNotBlank() && block != "BLOCK_REASON_UNSPECIFIED" ||
                    finish in setOf("SAFETY", "RECITATION", "BLOCKLIST", "PROHIBITED_CONTENT", "SPII", "IMAGE_SAFETY")) {
                    throw IOException("Gemini response blocked by provider policy")
                }
                val parts = candidate?.optJSONObject("content")?.optJSONArray("parts") ?: JSONArray()
                val usable = (0 until parts.length()).any { i ->
                    val part = parts.optJSONObject(i)
                    part != null && !part.optBoolean("thought", false) &&
                        (part.optString("text").isNotBlank() || part.optJSONObject("functionCall") != null)
                }
                if (!usable) throw IOException("Empty Gemini model response")
                val usage = json.optJSONObject("usageMetadata")
                val p = usage?.optLong("promptTokenCount", -1)?.takeIf { it >= 0 }
                val o = usage?.optLong("candidatesTokenCount", -1)?.takeIf { it >= 0 }
                ApiQuotaTracker.recordSuccess(model, p, o, System.currentTimeMillis() - started)
                json
            }
        } catch (e: IOException) {
            ApiQuotaTracker.recordFailure(model)
            throw e
        }
    }

    private fun buildSystemPrompt(s: OmegaSettings, plan: BrainTaskPlan): String {
        val ctx = actionExecutor.getDeviceContextLine()
        val unread = NotificationInbox.items.value.size
        return "${plan.workflowInstruction}\nUser: ${s.userName} | Assistant: ${s.assistantName} | Device: $ctx | UnreadNotifications=$unread"
    }

    private fun extractGeminiText(json: JSONObject): String {
        val parts = json.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
            ?: return ""
        return (0 until parts.length())
            .mapNotNull { parts.optJSONObject(it)?.takeUnless { part -> part.optBoolean("thought", false) }?.optString("text")?.takeIf { t -> t.isNotBlank() } }
            .joinToString("\n")
            .trim()
    }

    private fun buildGeminiToolsSchema(includeWebSearch: Boolean): JSONArray {
        val declarations = JSONArray()
        fun add(name: String, desc: String, props: Map<String, Pair<String, String>> = emptyMap(), req: List<String> = emptyList()) {
            val d = JSONObject().put("name", name).put("description", desc)
            if (props.isNotEmpty()) {
                val pObj = JSONObject()
                props.forEach { (k, v) -> pObj.put(k, JSONObject().put("type", v.first).put("description", v.second)) }
                val params = JSONObject().put("type", "OBJECT").put("properties", pObj)
                if (req.isNotEmpty()) params.put("required", JSONArray(req))
                d.put("parameters", params)
            }
            declarations.put(d)
        }
        if (includeWebSearch) {
            add("live_web_search", "Search live Google Search for current facts, news, weather, prices.", mapOf("query" to ("STRING" to "Search query")), listOf("query"))
        }
        add("open_app", "Launch an installed Android app.", mapOf("app_name" to ("STRING" to "App name")), listOf("app_name"))
        add("toggle_flashlight", "Turn flashlight ON or OFF.", mapOf("enabled" to ("BOOLEAN" to "true or false")), listOf("enabled"))
        add("set_media_volume", "Set media volume percentage 0..100.", mapOf("percent" to ("INTEGER" to "0-100")), listOf("percent"))
        add("adjust_media_volume", "Adjust media volume up or down.", mapOf("direction" to ("STRING" to "up or down")), listOf("direction"))
        add("dial_contact", "Open dialer with contact or number for explicit call confirmation.", mapOf("contact_or_number" to ("STRING" to "Contact or phone number")), listOf("contact_or_number"))
        add("tap_ui_text", "Tap visible UI button via Accessibility automation.", mapOf("target_text" to ("STRING" to "Button text")), listOf("target_text"))
        add("tap_screen_coordinates", "Tap normalized coordinates 0..1000 via Accessibility.", mapOf("x_norm" to ("INTEGER" to "0-1000"), "y_norm" to ("INTEGER" to "0-1000"), "label" to ("STRING" to "Label")), listOf("x_norm", "y_norm"))
        add("type_screen_text", "Type text into focused editable box.", mapOf("text" to ("STRING" to "Text")), listOf("text"))
        add("scroll_screen", "Scroll active screen up or down.", mapOf("direction" to ("STRING" to "up or down")), listOf("direction"))
        add("navigate_device", "Perform back, home, recents, notifications.", mapOf("action" to ("STRING" to "back, home, recents, or notifications")), listOf("action"))
        add("capture_screen_vision", "Capture live screenshot for visual inspection.")
        add("read_notifications", "Read recent smart notifications.", mapOf("limit" to ("INTEGER" to "Max items")))
        add("reply_notification", "Draft confirmed reply to incoming notification.", mapOf("sender_or_app" to ("STRING" to "Sender/app"), "reply_text" to ("STRING" to "Message")), listOf("sender_or_app", "reply_text"))
        add("set_alarm", "Set an alarm.", mapOf("hour_24" to ("INTEGER" to "0-23"), "minute" to ("INTEGER" to "0-59"), "label" to ("STRING" to "Label")), listOf("hour_24", "minute"))
        add("set_timer", "Start countdown timer.", mapOf("seconds" to ("INTEGER" to "Seconds"), "label" to ("STRING" to "Label")), listOf("seconds"))
        add("get_battery_status", "Read phone battery percentage and charging state.")
        add("open_system_settings", "Open Android system settings section.", mapOf("section" to ("STRING" to "Section")), listOf("section"))
        add("run_routine", "Execute a scheduled automation.", mapOf("routine_name" to ("STRING" to "Automation name")), listOf("routine_name"))
        return JSONArray().put(JSONObject().put("function_declarations", declarations))
    }

    private fun geminiHttpError(code: Int, raw: String, retryAfter: String?): IOException {
        val error = runCatching { JSONObject(raw).optJSONObject("error") }.getOrNull()
        val status = error?.optString("status").orEmpty()
        val text = error?.optString("message").orEmpty()
        val details = error?.optJSONArray("details")?.toString().orEmpty()
        // Keep quota evidence for cooldown decisions, but never expose raw provider bodies.
        val evidence = (text + " " + details).lowercase(java.util.Locale.ROOT)
        val daily = listOf("perday", "per_day", "per day", "daily", "rpd", "tokensperday").any { it in evidence }
        val broad = GeminiModelSelectionPolicy.isProjectWideQuota(evidence)
        val retry = retryAfter?.toLongOrNull() ?: Regex("retryDelay[^0-9]{0,12}([0-9]{1,6})", RegexOption.IGNORE_CASE)
            .find(details)?.groupValues?.getOrNull(1)?.toLongOrNull()
        val quota = code == 429 || status == "RESOURCE_EXHAUSTED"
        if (quota) return IOException("HTTP 429 RESOURCE_EXHAUSTED" +
            (if (daily) " daily quota" else " quota") + (if (broad) " project-wide" else "") +
            (retry?.let { " retryAfter ${it.coerceIn(0L, 604800L)}" } ?: ""))
        return IOException("HTTP $code: " + com.example.security.DiagnosticRedaction.clean(text).take(300))
    }

    private fun parseHttpCode(message: String?): Int {
        if (message.isNullOrBlank()) return 0
        return Regex("HTTP\\s+(\\d{3})").find(message)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
    }
}
