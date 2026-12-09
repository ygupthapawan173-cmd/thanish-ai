package com.example.ui

import android.Manifest
import android.app.Application
import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.BuildConfig
import com.example.ai.AiActivityState
import com.example.ai.ConnectionDiagnosticResult
import com.example.ai.GeminiLiveDuplexEngine
import com.example.ai.KnowledgeDomain
import com.example.ai.LiveDuplexState
import com.example.ai.ModelCatalogPolicy
import com.example.ai.PanduAiRepository
import com.example.ai.ResolvedBrainModelStatus
import com.example.ai.SmartActionPolicy
import com.example.ai.WebSourceReference
import com.example.autonomous.ReleaseUpdateInfo
import com.example.autonomous.ReleaseVoiceAction
import com.example.autonomous.SecureSelfUpdater
import com.example.control.AgentHudBus
import com.example.control.BiometricSafetyGate
import com.example.control.DeviceActionExecutor
import com.example.control.HapticFeedbackHelper
import com.example.control.NotificationInbox
import com.example.control.PanduAccessibilityService
import com.example.control.PendingNotificationReply
import com.example.control.VisionHelper
import com.example.data.AiProvider
import com.example.data.ApiQuotaTracker
import com.example.data.ApiSlot
import com.example.data.ApiSlotManager
import com.example.data.ApiSlotSelectionPolicy
import com.example.data.ApiTelemetrySnapshot
import com.example.data.AppDatabase
import com.example.data.AuditLogEntry
import com.example.data.IntelligenceMode
import com.example.data.OmegaPreferences
import com.example.data.OmegaSettings
import com.example.data.SlotProvider
import com.example.data.SlotStatus
import com.example.data.VoiceRoutine
import com.example.omega.OnlineBackgroundVoiceService
import com.example.omega.SmartTriggerBus
import com.example.omega.TimeAutomationScheduler
import com.example.voice.PreloadedAckPlayer
import com.example.voice.StreamingVoiceEngineKind
import com.example.voice.TeluguTtsController
import com.example.voice.TeluguVoiceReplies
import com.example.voice.VoiceEngineBenchmark
import com.example.voice.VoiceEngineSelector
import com.example.voice.VoiceInputController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class JarvisTab(val label: String) {
    HOME("Home"),
    DASHBOARD("Dashboard"),
    AI_BRAIN("AI Brain"),
    VOICE("Voice"),
    CONTROL("Control"),
    SETTINGS("Settings")
}

data class DashboardIndicator(
    val id: String,
    val title: String,
    val value: String,
    val detail: String,
    val healthy: Boolean,
    val targetTab: JarvisTab,
    val settingsPage: Int = -1
)

data class PanduUiState(
    val currentTab: JarvisTab = JarvisTab.HOME,
    val settingsCategoryPage: Int = -1,
    val settings: OmegaSettings = OmegaSettings(),
    val slots: List<ApiSlot> = emptyList(),
    val catalogStatuses: List<ResolvedBrainModelStatus> = emptyList(),
    val indicators: List<DashboardIndicator> = emptyList(),
    val aiActivityState: AiActivityState = AiActivityState.STANDBY,
    val lastBrainRouteSummary: String = "Master AI Brain Ready",
    val lastQuery: String = "",
    val lastAiReply: String = "",
    val streamingReply: String = "",
    val lastSources: List<WebSourceReference> = emptyList(),
    val lastDomainLabel: String = KnowledgeDomain.GENERAL_KNOWLEDGE.label,
    val lastModelUsed: String = "",
    val activeBrainModel: com.example.ai.ActiveBrainModel = com.example.ai.ActiveBrainModel(),
    val lastLatencyMs: Long = 0L,
    val isListening: Boolean = false,
    val isThinking: Boolean = false,
    val isSpeaking: Boolean = false,
    val liveTranscript: String = "",
    val audioAmplitude: Float = 0f,
    val voiceDiagNote: String = "Voice Engine Ready",
    val ttsStatusNote: String = "Gemini voice ready when key configured",
    val bgServiceStatus: String = "Idle",
    val voiceBenchmark: VoiceEngineBenchmark = VoiceEngineBenchmark(),
    val measuredAckLatencyMs: Long = 0L,
    val ackUsingLocalCache: Boolean = false,
    val liveDuplexState: LiveDuplexState = LiveDuplexState(),
    val discoveredGeminiModels: List<String> = emptyList(),
    val discoveredGeminiLiveModels: List<String> = emptyList(),
    val telemetry: ApiTelemetrySnapshot = ApiTelemetrySnapshot(),
    val isTestingConnection: Boolean = false,
    val isDiscoveringModels: Boolean = false,
    val diagnosticResult: ConnectionDiagnosticResult? = null,
    val voiceTestStatus: String? = null,
    val isPreparingAck: Boolean = false,
    val isCheckingUpdate: Boolean = false,
    val availableRelease: ReleaseUpdateInfo? = null,
    val updateStatusMessage: String? = null,
    val updateBuildSummary: String? = null,
    val batteryPercent: Int = 100,
    val isCharging: Boolean = false,
    val mediaVolumePercent: Int = 50,
    val flashlightOn: Boolean = false,
    val installedApps: List<SmartActionPolicy.App> = emptyList(),
    val ramFreeMb: Long = 0L,
    val ramTotalMb: Long = 0L,
    val internetValidated: Boolean = false,
    val networkLabel: String = "Checking...",
    val accessibilityConnected: Boolean = false,
    val notificationAccessGranted: Boolean = false,
    val notificationListenerConnected: Boolean = false,
    val usageAccessGranted: Boolean = false,
    val unreadNotifCount: Int = 0,
    val pendingNotifReply: PendingNotificationReply? = null,
    val routines: List<VoiceRoutine> = emptyList(),
    val auditLogs: List<AuditLogEntry> = emptyList(),
    val visionBitmap: Bitmap? = null,
    val cameraLaunchRequestCount: Int = 0,
    val batteryOptIgnored: Boolean = false,
    val micPermGranted: Boolean = false,
    val notifPermGranted: Boolean = false,
    val cameraPermGranted: Boolean = false,
    val contactsPermGranted: Boolean = false,
    val phonePermGranted: Boolean = false,
    val calendarPermGranted: Boolean = false,
    val statusBanner: String? = null,
    val phoneHealth: com.example.ai.PhoneHealthReading? = null,
    val healthObservedAtMs: Long = 0L
)

class PanduViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val preferences = OmegaPreferences(appContext)
    private val slotManager = ApiSlotManager(appContext, preferences)
    private val database = AppDatabase(appContext)
    private val actionExecutor = DeviceActionExecutor(appContext, database, preferences)
    private val repository = PanduAiRepository({ preferences.settings.value }, slotManager, actionExecutor)
    private val updater = SecureSelfUpdater(appContext, preferences)
    private val evolutionEngine = com.example.autonomous.AutonomousEvolutionEngine(appContext, preferences)
    private val codingBridge = com.example.autonomous.CodingDispatchBridge(appContext, preferences)
    internal val codingTaskReceipts = codingBridge.observeReceipt()
    private val haptics = runCatching { HapticFeedbackHelper(appContext) }.getOrNull()

    private val ttsController = TeluguTtsController(
        context = appContext,
        backgroundOwned = false,
        cloudSettings = { preferences.settings.value },
        slotManager = slotManager,
        lockContinuityAllowed = { foregroundLockContinuityActive() }
    )

    /**
     * Foreground voice owner is available either because the app is visible or
     * because an already-authorized turn is finishing after the screen locked.
     * Consent and privacy are re-checked here; MicLease still governs the mic.
     */
    private fun foregroundLockContinuityActive(): Boolean {
        if (AgentHudBus.isAppInForeground.value) return true
        val s = preferences.settings.value
        return com.example.voice.VoiceLockContinuity.active(android.os.SystemClock.elapsedRealtime()) &&
            com.example.voice.HandsFreeWakePolicy.activeTurnSurvivesLock(
                true, s.cloudAudioConsentGranted, s.lockedVoiceConversationEnabled, s.micPrivacyMuted)
    }

    private fun foregroundScreensReady(): Boolean = AgentHudBus.isAppInForeground.value || runCatching {
        appContext.getSystemService(PowerManager::class.java).isInteractive &&
            !appContext.getSystemService(KeyguardManager::class.java).isDeviceLocked
    }.getOrDefault(false) || foregroundLockContinuityActive()

    private var wakeCommandPending = false

    private val voiceInputController = VoiceInputController(
        context = appContext,
        owner = "foreground-main",
        geminiKeyProvider = { slotManager.getOrderedChatSlots().firstOrNull()?.apiKey.orEmpty() },
        cloudConsentProvider = { preferences.settings.value.cloudAudioConsentGranted && !preferences.settings.value.micPrivacyMuted },
        lockContinuityAllowed = { foregroundLockContinuityActive() },
        localConsentProvider = { !preferences.settings.value.micPrivacyMuted }
    ) { spokenText ->
        val command = com.example.voice.HandsFreeWakePolicy.commandAfterWake(spokenText)
        val afterWake = wakeCommandPending
        wakeCommandPending = false
        if (command.isBlank()) {
            if (afterWake) {
                clearFollowUp()
                _uiState.update { it.copy(statusBanner = "Wake-only transcript — ready for Hey JARVIS") }
                OnlineBackgroundVoiceService.foregroundReleased()
            } else handleInlineWakeCommand("")
        } else askAssistant(command, voiceTurn = true, acknowledge = false)
    }

    private val geminiLiveEngine = GeminiLiveDuplexEngine(
        context = appContext,
        apiKeyProvider = { slotManager.getOrderedChatSlots().firstOrNull()?.apiKey.orEmpty() },
        liveModelProvider = { preferences.settings.value.geminiLiveVoiceModel },
        backgroundOwned = false,
        playbackGainProvider = { com.example.voice.VocalStressRadar.currentNightGain(preferences.settings.value.nightWhisperEnabled) },
        allowedProvider = { preferences.settings.value.cloudAudioConsentGranted && !preferences.settings.value.micPrivacyMuted &&
            foregroundScreensReady() },
        voiceNameProvider = { preferences.settings.value.geminiTtsVoice },
        personaProvider = { preferences.settings.value.activePersona },
        languageProvider = { preferences.settings.value.languageTag },
        onTurnFinished = { OnlineBackgroundVoiceService.foregroundReleased() },
        shouldRouteConfirmedInput = { repository.requiresCommandRouting(it) },
        shouldRouteWithNativeSearch = { repository.requiresCommandRouting(it, preferNativeSearch = true) },
        searchEnabledProvider = { preferences.settings.value.webSearchGrounding },
        searchTool = { query -> repository.searchLiveWeb(query) },
        deviceEnabledProvider = { preferences.settings.value.nativeLiveDeviceControl && preferences.settings.value.geminiEnabled &&
            foregroundScreensReady() },
        deviceTool = { command, allowed -> repository.executeLiveDeviceCommand(command, allowed) },
        silentExecutionProvider = { preferences.settings.value.silentExecution },
        liveToolEnabledProvider = { preferences.settings.value.nativeLiveDeviceControl && preferences.settings.value.geminiEnabled &&
            foregroundScreensReady() },
        liveTool = { name, args, allowed -> repository.executeLiveTool(name, args, allowed) },
        onRoutedInput = { command -> askAssistant(command, voiceTurn = true, acknowledge = false) },
        onAuthRejected = { key, code ->
            slotManager.slots.value.filter { it.provider == SlotProvider.GEMINI && it.apiKey == key }
                .forEach { slotManager.recordOutcome(it.id, code, 0L) }
        }
    )

    val foregroundLiveState = geminiLiveEngine.state
    fun sendLiveVisionFrame(jpeg: ByteArray): Boolean = geminiLiveEngine.sendVisionFrame(jpeg)

    private val _uiState = MutableStateFlow(PanduUiState())
    val uiState: StateFlow<PanduUiState> = _uiState.asStateFlow()

    private val engineHandler = com.example.security.CrashRecoveryHandler.engineExceptionHandler("App engine")
    private var metricsJob: Job? = null
    private var connectionJob: Job? = null
    private var catalogJob: Job? = null
    private var maintenanceJob: Job? = null
    private var lastCacheMaintenanceMs = Long.MIN_VALUE
    private var activeQueryJob: Job? = null
    private var ackPrepareJob: Job? = null
    private val ackAutoAttempts = mutableMapOf<String, Long>()
    private var querySpeechGeneration = 0L
    private var preparedAutoVoice: Pair<com.example.cognitive.AssistantPersonaMode, String>? = null
    private var followUpTurns = 0
    private var followUpAfterReply = false
    private var followUpGeneration = 0L

    private fun clearFollowUp() {
        followUpTurns = 0
        followUpAfterReply = false
        followUpGeneration++
    }

    init {
        slotManager.syncPrimarySettingsToSlots()
        refreshLocalAck()
        viewModelScope.launch(engineHandler) {
            val health = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { evolutionEngine.postUpdateHealth() }
            if (health.suspectedCrashLoop) {
                _uiState.update { it.copy(statusBanner = "Post-update crash loop suspected (" + health.fatalExitCount + " fatal exits). Review Diagnostics before installing another update.") }
            }
        }
        viewModelScope.launch(engineHandler) {
            AgentHudBus.isAppInForeground.collectLatest { active ->
                val settings = preferences.settings.value
                if (active && settings.automaticDiagnostics && actionExecutor.foregroundActionAllowed()) {
                    val previousRun = codingBridge.storedReceipt()?.runId
                    com.example.security.CrashSelfRepairHandler.submitPending(appContext, codingBridge, settings.evolutionActionsToken) {
                        val current = preferences.settings.value
                        current.automaticDiagnostics && current.evolutionActionsToken == settings.evolutionActionsToken
                    }
                    val newRun = codingBridge.storedReceipt()?.runId
                    if (newRun != null && newRun != previousRun && preferences.settings.value.evolutionActionsToken == settings.evolutionActionsToken) {
                        evolutionEngine.reconnect(settings.evolutionActionsToken, autoStageRelease = false)
                    }
                }
            }
        }
        viewModelScope.launch(engineHandler) {
            AgentHudBus.isAppInForeground.collectLatest { active ->
                if (active) while (AgentHudBus.isAppInForeground.value) {
                    val cm = appContext.getSystemService(ConnectivityManager::class.java)
                    val options = preferences.settings.value
                    val busy = AgentHudBus.isMainMicBusy.value || AgentHudBus.isTtsBusy.value || _uiState.value.isThinking
                    val budget = com.example.ai.MasterIntelligenceCore.currentBudget()
                    if (options.geminiEnabled && com.example.ai.EnergyThermalPolicy.allowOptionalNetworkWarmup(budget, busy) &&
                        cm?.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true) {
                        repository.warmConnections()
                    }
                    if (!busy) {
                        testYesBossAck(playAfter = false)
                        if (options.automaticDiagnostics) inspectCoreHealth()
                        if (options.smartOptimization) maintainCacheIfIdle()
                        if (!maybeCheckEvolutionRelease()) maybeCheckVerifiedUpdates()
                    }
                    delay(if (options.smartOptimization) com.example.ai.EnergyThermalPolicy.optionalMaintenanceIntervalMs(budget) else 120_000L)
                }
            }
        }
        com.example.ai.MasterIntelligenceCore.runSelfDiagnostics()
        ttsController.setOnSpeechFinished {
            val rearm = followUpAfterReply && ttsController.lastSpeechSucceeded && followUpTurns > 0
            followUpAfterReply = false
            if (rearm) {
                val token = followUpGeneration
                viewModelScope.launch(engineHandler) {
                    kotlinx.coroutines.delay(250L)
                    val s = preferences.settings.value
                    val cur = _uiState.value
                    if (token != followUpGeneration) return@launch
                    if (com.example.voice.ForegroundFollowUpPolicy.canRearm(
                            enabled = s.continuousConversation, muted = s.micPrivacyMuted,
                            foreground = AgentHudBus.isAppInForeground.value, thinking = cur.isThinking,
                            liveBusy = cur.liveDuplexState.isConnected || cur.liveDuplexState.isConnecting,
                            micBusy = cur.isListening || AgentHudBus.isMainMicBusy.value,
                            ttsBusy = AgentHudBus.isTtsBusy.value, turnsRemaining = followUpTurns
                        )) {
                        followUpTurns--
                        voiceInputController.startListening(s.languageTag, timeoutMs = 15_000L)
                    } else clearFollowUp()
                }
            } else clearFollowUp()
        }

        viewModelScope.launch(engineHandler) {
            var observedEvolutionToken = preferences.settings.value.evolutionActionsToken
            preferences.settings.collect { s ->
                val previous = _uiState.value.settings
                if (observedEvolutionToken != s.evolutionActionsToken) {
                    com.example.autonomous.EvolutionSessionVault.clear(appContext)
                    observedEvolutionToken = s.evolutionActionsToken
                }
                val prepared = preparedAutoVoice
                val ownAutoChange = prepared != null && s.assistantSelection == com.example.cognitive.AssistantSelection.AUTO &&
                    prepared == (s.activePersona to s.geminiTtsVoice)
                preparedAutoVoice = null // Consume exactly one settings emission; never retain stale authorization.
                if (previous.geminiEnabled && !s.geminiEnabled) {
                    connectionJob?.cancel()
                    catalogJob?.cancel()
                    stopAllActivity()
                    _uiState.update { it.copy(isTestingConnection = false, isDiscoveringModels = false) }
                }
                if ((previous.geminiApiKey != s.geminiApiKey && previous.geminiApiKey.isNotBlank()) ||
                    (!previous.micPrivacyMuted && s.micPrivacyMuted) ||
                    (previous.cloudAudioConsentGranted && !s.cloudAudioConsentGranted) ||
                    previous.languageTag != s.languageTag || (previous.geminiTtsVoice != s.geminiTtsVoice && !ownAutoChange)) releaseForegroundVoice()
                PreloadedAckPlayer.selectVoice(appContext, s.geminiTtsVoice)
                _uiState.update { it.copy(settings = s) }
                if (previous.geminiTtsVoice != s.geminiTtsVoice) {
                    ackPrepareJob?.cancel()
                    ackPrepareJob = null
                }
                if (mayPrepareAck()) testYesBossAck(playAfter = false)
                refreshDerivedMetrics()
            }
        }
        viewModelScope.launch(engineHandler) {
            repository.activeBrainModel.collectLatest { model ->
                _uiState.update { it.copy(activeBrainModel = model) }
                if (model.shiftReason.isNotBlank()) {
                    delay(5_000L)
                    _uiState.update { if (it.activeBrainModel == model) it.copy(activeBrainModel = model.copy(shiftReason = "")) else it }
                }
            }
        }
        viewModelScope.launch(engineHandler) {
            slotManager.slots.collect { list ->
                _uiState.update { it.copy(slots = list) }
                if (mayPrepareAck()) testYesBossAck(playAfter = false)
                refreshDerivedMetrics()
            }
        }
        viewModelScope.launch(engineHandler) {
            voiceInputController.state.collect { st ->
                val previous = _uiState.value
                if (st.errorMessage != null) { wakeCommandPending = false; clearFollowUp() }
                _uiState.update { cur ->
                    val activity = when {
                        st.isListening -> AiActivityState.LISTENING
                        cur.isThinking -> cur.aiActivityState
                        cur.isSpeaking -> AiActivityState.SPEAKING
                        else -> AiActivityState.STANDBY
                    }
                    cur.copy(
                        isListening = st.isListening,
                        liveTranscript = st.partialTranscript,
                        audioAmplitude = maxOf(st.audioAmplitude, cur.liveDuplexState.amplitude),
                        voiceDiagNote = st.diagnosticsNote,
                        statusBanner = st.errorMessage ?: cur.statusBanner,
                        aiActivityState = activity
                    )
                }
                if (previous.isListening != st.isListening || previous.voiceDiagNote != st.diagnosticsNote || st.errorMessage != null) refreshDerivedMetrics()
            }
        }
        viewModelScope.launch(engineHandler) {
            ttsController.isSpeaking.collect { speaking ->
                _uiState.update { cur ->
                    val nextState = when {
                        speaking -> AiActivityState.SPEAKING
                        cur.isListening -> AiActivityState.LISTENING
                        cur.isThinking -> cur.aiActivityState
                        else -> AiActivityState.STANDBY
                    }
                    cur.copy(isSpeaking = speaking, aiActivityState = nextState)
                }
                refreshDerivedMetrics()
            }
        }
        viewModelScope.launch(engineHandler) {
            ttsController.ttsStatus.collect { note ->
                _uiState.update { it.copy(ttsStatusNote = note) }
                refreshDerivedMetrics()
            }
        }
        viewModelScope.launch(engineHandler) {
            OnlineBackgroundVoiceService.status.collect { st ->
                _uiState.update { it.copy(bgServiceStatus = st) }
                // Observe existing watchdog signals; never restart the microphone from this observer.
                when {
                    st.startsWith("Wake start failed") || st.startsWith("Wake library unavailable") ||
                        st.startsWith("Wake service failed") -> com.example.ai.MasterIntelligenceCore.recordFailure(
                            com.example.ai.EngineId.BACKGROUND, st)
                    st.startsWith("Listening • Offline local wake") -> com.example.ai.MasterIntelligenceCore.recordSuccess(
                        com.example.ai.EngineId.BACKGROUND, 0L, "Offline wake listener reports active")
                }
                if (st.startsWith("Wake start failed") || st.startsWith("Wake library unavailable") || st.startsWith("Wake service failed") || st.startsWith("Stopped by privacy") || st.startsWith("Android foreground") || st.startsWith("Grant Microphone")) {
                    if (preferences.settings.value.wakeWordEnabled) preferences.update { it.copy(wakeWordEnabled = false) }
                }
                refreshDerivedMetrics()
            }
        }
        viewModelScope.launch(engineHandler) {
            var previousManual = geminiLiveEngine.state.value
            combine(geminiLiveEngine.state, OnlineBackgroundVoiceService.serviceLiveState) { manual, wake ->
                manual to (wake ?: manual)
            }.collect { (manual, live) ->
                val previousLive = _uiState.value.liveDuplexState
                val wasActive = previousLive.isConnected || previousLive.isConnecting
                val manualEnded = (previousManual.isConnected || previousManual.isConnecting) &&
                    !manual.isConnected && !manual.isConnecting
                previousManual = manual
                _uiState.update { cur ->
                    val nextState = when {
                        live.isAiSpeaking -> AiActivityState.SPEAKING
                        live.isConnected -> AiActivityState.LISTENING
                        live.isConnecting -> AiActivityState.LISTENING
                        cur.liveDuplexState.isConnected || cur.liveDuplexState.isConnecting -> when {
                            cur.isListening -> AiActivityState.LISTENING
                            cur.isThinking -> cur.aiActivityState
                            cur.isSpeaking -> AiActivityState.SPEAKING
                            else -> AiActivityState.STANDBY
                        }
                        else -> cur.aiActivityState
                    }
                    cur.copy(liveDuplexState = live, aiActivityState = nextState,
                        audioAmplitude = if (live.isConnected || live.isConnecting) live.amplitude else 0f,
                        statusBanner = live.error?.let { "Gemini Live: $it" } ?: cur.statusBanner)
                }
                if (wasActive && !live.isConnected && !live.isConnecting) {
                    val s = preferences.settings.value
                    // Only the foreground engine can start foreground recovery; the service owns its fallback.
                    if (manualEnded && manual.error != null && manual.recaptureAllowed &&
                        OnlineBackgroundVoiceService.serviceLiveState.value == null &&
                        geminiLiveEngine.state.value == manual && foregroundScreensReady() &&
                        s.geminiEnabled && s.cloudAudioConsentGranted && !s.micPrivacyMuted &&
                        !AgentHudBus.isTtsBusy.value) {
                        geminiLiveEngine.disconnect()
                        _uiState.update { it.copy(statusBanner = "Recovering command capture — please repeat") }
                        voiceInputController.startListening(s.languageTag, timeoutMs = com.example.voice.HandsFreeWakePolicy.COMMAND_CAPTURE_MS)
                    } else OnlineBackgroundVoiceService.foregroundReleased()
                }
                if (previousLive.copy(amplitude = live.amplitude) != live) refreshDerivedMetrics()
            }
        }
        viewModelScope.launch(engineHandler) {
            PanduAccessibilityService.isConnected.collect { connected ->
                _uiState.update { it.copy(accessibilityConnected = connected) }
                refreshDerivedMetrics()
            }
        }
        viewModelScope.launch(engineHandler) {
            NotificationInbox.items.collect { items ->
                _uiState.update { it.copy(unreadNotifCount = items.size) }
                refreshDerivedMetrics()
            }
        }
        viewModelScope.launch(engineHandler) {
            NotificationInbox.connection.collect { connected ->
                _uiState.update { it.copy(notificationListenerConnected = connected) }
                refreshDerivedMetrics()
            }
        }
        viewModelScope.launch(engineHandler) {
            NotificationInbox.priorityAlerts.collect { alert ->
                // Only generic, opted-in alerts. Wait for idle foreground audio; expire
                // after 60 seconds and never interrupt a call or another microphone owner.
                fun ready(): Boolean {
                    val s = preferences.settings.value
                    val cur = _uiState.value
                    val safe = runCatching {
                        appContext.getSystemService(KeyguardManager::class.java)?.isDeviceLocked == false &&
                            appContext.getSystemService(PowerManager::class.java)?.isInteractive == true &&
                            appContext.getSystemService(android.media.AudioManager::class.java)?.mode == android.media.AudioManager.MODE_NORMAL
                    }.getOrDefault(false)
                    return s.privatePriorityAlerts && s.autoSpeak && !s.micPrivacyMuted && !s.silentExecution &&
                        NotificationInbox.listenerConnected &&
                        AgentHudBus.isAppInForeground.value && safe &&
                        !cur.isThinking && !cur.isListening && !cur.isSpeaking &&
                        !cur.liveDuplexState.isConnected && !cur.liveDuplexState.isConnecting &&
                        !AgentHudBus.isMainMicBusy.value && !AgentHudBus.isTtsBusy.value &&
                        !com.example.voice.VoiceMic.lease.isBusy()
                }
                val permitted = withTimeoutOrNull(60_000L) {
                    while (!ready()) {
                        val s = preferences.settings.value
                        if (!s.privatePriorityAlerts || !s.autoSpeak || s.micPrivacyMuted || s.silentExecution ||
                            !NotificationInbox.listenerConnected) return@withTimeoutOrNull false
                        delay(500L)
                    }
                    true
                } == true
                if (permitted && ready()) {
                    val settings = preferences.settings.value
                    val telugu = settings.languageTag.startsWith("te", true) ||
                        (settings.languageTag == "auto" && java.util.Locale.getDefault().language == "te")
                    ttsController.configure(if (telugu) "te-IN" else "en-IN")
                    ttsController.speak(alert.message(telugu), offlinePreview = true)
                }
            }
        }
        viewModelScope.launch(engineHandler) {
            NotificationInbox.pendingReply.collect { pending ->
                _uiState.update { it.copy(pendingNotifReply = pending) }
            }
        }
        viewModelScope.launch(engineHandler) {
            ApiQuotaTracker.snapshot.collect { snap ->
                _uiState.update { it.copy(telemetry = snap) }
            }
        }
        viewModelScope.launch(engineHandler) {
            SmartTriggerBus.events.collect { ev ->
                _uiState.update { it.copy(statusBanner = "${ev.title}: ${ev.message}") }
            }
        }
        viewModelScope.launch(engineHandler) {
            OnlineBackgroundVoiceService.wakeAckResult.collect { (ms, spoken) ->
                _uiState.update { it.copy(measuredAckLatencyMs = ms, ackUsingLocalCache = spoken) }
            }
        }
        viewModelScope.launch(engineHandler) {
            AgentHudBus.timedWakeTriggers.collect { event ->
                handleInlineWakeCommand(event.inlineCommand, event.detectedAtElapsedMs)
            }
        }

        refreshSystemMetrics()
    }

    private fun effectiveGeminiKey(): String = preferences.settings.value.effectiveGeminiKey()




    private val navigationHistory = java.util.ArrayDeque<Pair<JarvisTab, Int>>()

    fun navigateTo(tab: JarvisTab, settingsCategory: Int = -1) {
        navigationHistory.clear()
        _uiState.update { it.copy(currentTab = tab, settingsCategoryPage = settingsCategory) }
    }

    fun openSettingsPage(pageIndex: Int) {
        val current = _uiState.value
        if (current.currentTab == JarvisTab.SETTINGS && current.settingsCategoryPage == pageIndex) return
        if (pageIndex >= 0) {
            if (navigationHistory.size >= 24) navigationHistory.removeFirst()
            navigationHistory.addLast(current.currentTab to current.settingsCategoryPage)
        }
        _uiState.update { it.copy(currentTab = JarvisTab.SETTINGS, settingsCategoryPage = pageIndex) }
    }

    fun openCorePage(pageIndex: Int) {
        val current = _uiState.value
        if (current.currentTab == JarvisTab.DASHBOARD && current.settingsCategoryPage == pageIndex) return
        if (navigationHistory.size >= 24) navigationHistory.removeFirst()
        navigationHistory.addLast(current.currentTab to current.settingsCategoryPage)
        _uiState.update { it.copy(currentTab = JarvisTab.DASHBOARD, settingsCategoryPage = pageIndex) }
    }

    fun navigateBack() {
        val current = _uiState.value
        val prior = navigationHistory.pollLast()
        val destination = prior ?: if (current.currentTab == JarvisTab.SETTINGS && current.settingsCategoryPage >= 0)
            JarvisTab.SETTINGS to -1 else if (current.currentTab == JarvisTab.VOICE && current.settingsCategoryPage >= 0)
            JarvisTab.VOICE to -1 else if (current.currentTab == JarvisTab.DASHBOARD && current.settingsCategoryPage >= 0)
            JarvisTab.DASHBOARD to -1 else JarvisTab.HOME to -1
        _uiState.update { it.copy(currentTab = destination.first, settingsCategoryPage = destination.second) }
    }

    fun clearBanner() {
        _uiState.update { it.copy(statusBanner = null) }
    }

    fun updateSettings(transform: (OmegaSettings) -> OmegaSettings) {
        preferences.update(transform)
        slotManager.syncPrimarySettingsToSlots()
        refreshLocalAck()
        refreshDerivedMetrics()
    }

    private fun selectedSlotKey(provider: SlotProvider): String {
        val s = preferences.settings.value
        return when (provider) {
            SlotProvider.GEMINI -> s.geminiApiKey.trim()
        }
    }

    private fun setSelectedSlot(provider: SlotProvider, slot: ApiSlot?) {
        preferences.update { s ->
            when (provider) {
                SlotProvider.GEMINI -> s.copy(geminiApiKey = slot?.apiKey.orEmpty(), geminiChatModel = slot?.preferredModel ?: s.geminiChatModel)
            }
        }
    }

    private fun performSlotAction(action: () -> Unit): Boolean {
        return try {
            action()
            refreshDerivedMetrics()
            true
        } catch (_: Exception) {
            _uiState.update { it.copy(statusBanner = "API slot change failed. Check slot limit, duplicate keys and secure storage.") }
            false
        }
    }

    fun setGeminiEnabled(enabled: Boolean) {
        updateSettings { it.copy(geminiEnabled = enabled) }
        if (enabled) {
            val selected = slotManager.getOrderedChatSlots().firstOrNull()
            if (selected == null) openSettingsPage(0) else testSlotConnection(selected)
        }
    }

    fun setAutomaticDiagnostics(enabled: Boolean) {
        updateSettings { it.copy(automaticDiagnostics = enabled) }
        if (enabled) inspectCoreHealth()
    }

    fun setSmartOptimization(enabled: Boolean) {
        updateSettings { it.copy(smartOptimization = enabled) }
        if (!enabled) { maintenanceJob?.cancel(); return }
        lastCacheMaintenanceMs = Long.MIN_VALUE
        maintainCacheIfIdle()
    }

    private fun maintainCacheIfIdle() {
        if (!preferences.settings.value.smartOptimization || maintenanceJob?.isActive == true ||
            AgentHudBus.isMainMicBusy.value || AgentHudBus.isTtsBusy.value || _uiState.value.isThinking ||
            updateDownloadRunning || _uiState.value.isCheckingUpdate) return
        val now = android.os.SystemClock.elapsedRealtime()
        val interval = com.example.ai.EnergyThermalPolicy.optionalMaintenanceIntervalMs(com.example.ai.MasterIntelligenceCore.currentBudget())
        if (lastCacheMaintenanceMs != Long.MIN_VALUE && now - lastCacheMaintenanceMs in 0L until interval) return
        lastCacheMaintenanceMs = now
        maintenanceJob = viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO + engineHandler) {
            val result = runCatching { com.example.autonomous.UpdateTransferPolicy.maintainCache(appContext.cacheDir) }.getOrElse {
                com.example.ai.MasterIntelligenceCore.recordFailure(com.example.ai.EngineId.PERFORMANCE, "Owned cache maintenance failed")
                return@launch
            }
            val summary = "Normal cache " + (result.normalBytes / 1_048_576L) + " MiB; protected updates " +
                (result.protectedUpdateBytes / 1_048_576L) + " MiB; removed " + result.removedFiles +
                (if (result.withinTarget) "; within 50 MiB target" else "; above target or scan incomplete (protected files retained)") +
                "; active voice scratch reservations " + com.example.autonomous.UpdateTransferPolicy.activeVoiceReservations()
            if (result.withinTarget) {
                com.example.ai.MasterIntelligenceCore.recordSuccess(com.example.ai.EngineId.PERFORMANCE, 0L, summary)
            } else {
                com.example.ai.MasterIntelligenceCore.recordFailure(com.example.ai.EngineId.PERFORMANCE, summary)
            }
            if (preferences.settings.value.smartOptimization && (result.removedFiles > 0 || !result.withinTarget)) {
                _uiState.update { it.copy(statusBanner = summary) }
            }
        }
    }

    fun upsertSlot(slot: ApiSlot, verifyConnection: Boolean = true): Boolean = performSlotAction {
        val old = slotManager.slots.value.firstOrNull { it.id == slot.id }
        val selected = selectedSlotKey(slot.provider)
        val shouldSelect = selected.isBlank() || (old != null && old.apiKey == selected)
        val normalized = slot.copy(apiKey = slot.apiKey.trim())
        val updated = if (old != null && (old.apiKey != normalized.apiKey || old.preferredModel != normalized.preferredModel || old.baseUrl != normalized.baseUrl)) {
            normalized.copy(status = SlotStatus.UNVERIFIED, lastHttpCode = 0, lastLatencyMs = 0L, lastError = "", cooldownUntilMs = 0L)
        } else normalized
        slotManager.upsertSlot(updated)
        if (shouldSelect && updated.enabled) {
            setSelectedSlot(updated.provider, updated)
            slotManager.syncPrimarySettingsToSlots()
        }
        if (verifyConnection && preferences.settings.value.geminiEnabled && updated.enabled && !updated.isPaidTier && updated.status == SlotStatus.UNVERIFIED) testSlotConnection(updated)
    }

    fun selectSlot(id: String): Boolean = performSlotAction {
        val slot = requireNotNull(slotManager.slots.value.firstOrNull { it.id == id })
        require(slot.apiKey.isNotBlank() && !slot.isCoolingDown() && slot.status != SlotStatus.INVALID_AUTH)
        if (!slot.enabled) slotManager.toggleSlot(id, true)
        setSelectedSlot(slot.provider, slot)
        slotManager.syncPrimarySettingsToSlots()
    }

    fun toggleSlot(id: String, enabled: Boolean) {
        slotManager.toggleSlot(id, enabled)
        refreshDerivedMetrics()
    }

    fun deleteSlot(id: String): Boolean = performSlotAction {
        val slot = requireNotNull(slotManager.slots.value.firstOrNull { it.id == id })
        if (slot.apiKey.isNotBlank() && slot.apiKey == selectedSlotKey(slot.provider)) {
            setSelectedSlot(slot.provider, null)
        }
        slotManager.deleteSlot(id)
    }

    fun testSlotConnection(slot: ApiSlot) {
        if (!preferences.settings.value.geminiEnabled || connectionJob?.isActive == true) return
        connectionJob = viewModelScope.launch(engineHandler) {
            _uiState.update { it.copy(isTestingConnection = true, diagnosticResult = null) }
            val result = repository.testSlotConnection(slot)
            _uiState.update {
                it.copy(
                    isTestingConnection = false,
                    diagnosticResult = result,
                    discoveredGeminiModels = repository.cachedGeminiModels,
                    discoveredGeminiLiveModels = repository.cachedGeminiLiveModels,
                    statusBanner = result.summary
                )
            }
            refreshDerivedMetrics()
            if (result.isSuccess && preferences.settings.value.geminiEnabled) testYesBossAck(playAfter = false)
        }
    }

    fun discoverAllModels() {
        if (!preferences.settings.value.geminiEnabled || catalogJob?.isActive == true) return
        catalogJob = viewModelScope.launch(engineHandler) {
            _uiState.update { it.copy(isDiscoveringModels = true) }
            val res = repository.discoverAllConfiguredModels()
            _uiState.update {
                it.copy(
                    isDiscoveringModels = false,
                    discoveredGeminiModels = repository.cachedGeminiModels,
                    discoveredGeminiLiveModels = repository.cachedGeminiLiveModels,
                    statusBanner = res.fold(
                        onSuccess = { (g, _) ->
                            "Discovered ${g?.chatModels?.size ?: 0} Gemini models"
                        },
                        onFailure = { err -> err.message ?: "Model discovery failed" }
                    )
                )
            }
            refreshDerivedMetrics()
        }
    }

    fun askAssistant(rawPrompt: String, overrideBitmap: Bitmap? = null, voiceTurn: Boolean = false, acknowledge: Boolean = true) {
        if (!voiceTurn) clearFollowUp()
        followUpAfterReply = false
        followUpGeneration++
        val text = rawPrompt.trim()
        if (text.isBlank()) return
        val mode = com.example.cognitive.AssistantSelection.parseCommand(text)
        if (mode != null) {
            preparedAutoVoice = null
            activeQueryJob?.cancel()
            ttsController.stop()
            voiceInputController.stopListening()
            releaseForegroundVoice()
            updateSettings { it.selectAssistant(mode) }
            _uiState.update { it.copy(statusBanner = "${mode.name} mode selected") }
            return
        }
        if (preferences.settings.value.assistantSelection == com.example.cognitive.AssistantSelection.AUTO) {
            val current = preferences.settings.value
            val next = current.selectTaskPersona(text)
            if (next != current) {
                activeQueryJob?.cancel()
                releaseForegroundVoice() // Old session/audio first; no new recorder.
                preparedAutoVoice = next.activePersona to next.geminiTtsVoice
                preferences.update { it.selectTaskPersona(text) }
                PreloadedAckPlayer.selectVoice(appContext, preferences.settings.value.geminiTtsVoice)
            }
        }
        val s = preferences.settings.value
        // Explicit voice commands must not inherit an unrelated pending image.
        val imgBitmap = if (voiceTurn && overrideBitmap == null &&
            (com.example.ai.DirectDeviceCommand.parsePlan(text) != null ||
                com.example.ai.SmartAiTaskRouter.requiresPriorityLocalRoute(text))) null
            else overrideBitmap ?: _uiState.value.visionBitmap

        activeQueryJob?.cancel()
        ttsController.stop()
        voiceInputController.stopListening()
        val speechToken = ++querySpeechGeneration
        val ackReady = CompletableDeferred<Unit>()
        val canSpeak = { speechToken == querySpeechGeneration && foregroundLockContinuityActive() &&
            !preferences.settings.value.micPrivacyMuted && preferences.settings.value.autoSpeak &&
            !AgentHudBus.isMainMicBusy.value }
        if (voiceTurn && acknowledge && canSpeak() && !AgentHudBus.isMainMicBusy.value && !AgentHudBus.isTtsBusy.value) {
            val now = android.os.SystemClock.elapsedRealtime()
            val ended = voiceInputController.lastSpeechEndedAtMs.takeIf { it > 0L && now - it in 0L..10_000L } ?: now
            PreloadedAckPlayer.playImmediateAck(appContext, s.languageTag, ended) { ackReady.complete(Unit) }
        } else ackReady.complete(Unit)

        activeQueryJob = viewModelScope.launch(engineHandler) {
            var streamStarted = false
            var streamFinalized = false
            _uiState.update {
                it.copy(
                    lastQuery = text,
                    isThinking = true,
                    streamingReply = "",
                    aiActivityState = AiActivityState.THINKING,
                    visionBitmap = null
                )
            }

            try {
                val imgBase64 = try {
                    imgBitmap?.let { bitmap ->
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                            VisionHelper.bitmapToBase64Jpeg(bitmap,
                                highDetailText = com.example.control.VisionEncodingPolicy.needsTextDetail(text))
                        }
                    }
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) {
                    _uiState.update { it.copy(isThinking = false, aiActivityState = AiActivityState.STANDBY,
                        statusBanner = "Image encoding failed — attach a smaller or clearer photo") }
                    return@launch
                }
                coroutineContext.ensureActive()
                val res = repository.sendInteractiveMessage(
                    userMessage = text,
                    attachedImageBase64 = imgBase64,
                    fastVoice = voiceTurn,
                    onActivityChange = { actState, detail ->
                        _uiState.update { it.copy(aiActivityState = actState, lastBrainRouteSummary = detail) }
                    },
                    onPartialReply = { partial ->
                        _uiState.update { it.copy(streamingReply = partial) }
                    },
                    onSpeechPartial = { partial ->
                        viewModelScope.launch(engineHandler) {
                            if (withTimeoutOrNull(5_500L) { ackReady.await(); true } != true) return@launch
                            if (streamFinalized || !canSpeak()) return@launch
                            if (!streamStarted) {
                                if (AgentHudBus.isTtsBusy.value) return@launch
                                ttsController.configure(TeluguVoiceReplies.effectiveLocale(s.languageTag, utterance = partial))
                                ttsController.beginSentenceStream()
                                streamStarted = true
                            }
                            ttsController.offerSentenceStream(partial)
                        }
                    }
                )
                coroutineContext.ensureActive()

                res.onSuccess { reply ->
                    val routeSummary = repository.lastRouteResult?.reason ?: reply.providerUsed
                    _uiState.update {
                        it.copy(
                            isThinking = false,
                            aiActivityState = AiActivityState.STANDBY,
                            lastAiReply = reply.replyText,
                            streamingReply = "",
                            lastSources = reply.sources,
                            lastDomainLabel = reply.domain.label,
                            lastModelUsed = if (reply.usedModel.isBlank() || reply.providerUsed.contains(reply.usedModel)) reply.providerUsed else "${reply.providerUsed} (${reply.usedModel})",
                            lastLatencyMs = reply.latencyMs,
                            lastBrainRouteSummary = routeSummary
                        )
                    }
                    when (reply.releaseAction) {
                        ReleaseVoiceAction.CHECK_FOR_UPDATES -> {
                            openSettingsPage(6)
                            checkSignedUpdates()
                        }
                        ReleaseVoiceAction.UPGRADE_SELF -> {
                            openSettingsPage(6)
                            checkSignedUpdates(autoInstallIfNewer = true)
                        }
                        null -> Unit
                    }
                    if (s.autoSpeak && withTimeoutOrNull(5_500L) { ackReady.await(); true } == true && canSpeak()) {
                        followUpAfterReply = voiceTurn && followUpTurns > 0 && preferences.settings.value.continuousConversation && reply.releaseAction == null
                        streamFinalized = true
                        if (streamStarted) {
                            if (ttsController.isSentenceStreamActive) ttsController.offerSentenceStream(reply.replyText, final = true)
                            else clearFollowUp()
                        } else if (!AgentHudBus.isTtsBusy.value) {
                            ttsController.configure(TeluguVoiceReplies.effectiveLocale(s.languageTag, utterance = reply.replyText))
                            ttsController.speak(
                                if (reply.nativeWebReply) com.example.ai.formatForSpeech(reply.replyText) else reply.replyText,
                                offlinePreview = reply.offlineSpeechOnly
                            )
                        } else clearFollowUp()
                    } else {
                        streamFinalized = true
                        if (streamStarted && speechToken == querySpeechGeneration) ttsController.stop()
                    }
                    refreshSystemMetrics()
                }.onFailure { err ->
                    streamFinalized = true
                    if (streamStarted && speechToken == querySpeechGeneration) ttsController.stop()
                    clearFollowUp()
                    _uiState.update {
                        it.copy(
                            isThinking = false,
                            aiActivityState = AiActivityState.STANDBY,
                            lastAiReply = err.message ?: "Request failed",
                            streamingReply = "",
                            statusBanner = err.message ?: "Request failed"
                        )
                    }
                }
            } catch (e: CancellationException) {
                streamFinalized = true
                if (streamStarted && speechToken == querySpeechGeneration) ttsController.stop()
                throw e
            } catch (e: Exception) {
                com.example.security.CrashRecoveryHandler.reportEngineFailure("AI streaming", e)
                streamFinalized = true
                if (speechToken == querySpeechGeneration) {
                    ttsController.stop()
                    clearFollowUp()
                    _uiState.update { it.copy(isThinking = false, streamingReply = "", aiActivityState = AiActivityState.STANDBY, statusBanner = "AI request failed — see Diagnostics") }
                }
            }
        }
    }

    fun clearSessionContext() {
        repository.clearSessionContext()
        _uiState.update {
            it.copy(
                lastQuery = "",
                lastAiReply = "",
                streamingReply = "",
                lastSources = emptyList(),
                statusBanner = "Live session context cleared"
            )
        }
    }

    fun startVoiceListening() = startVoiceListening(afterWake = false)

    private fun startVoiceListening(afterWake: Boolean, allowNativeAudio: Boolean = true) {
        val s = preferences.settings.value
        val validated = runCatching {
            val cm = appContext.getSystemService(ConnectivityManager::class.java)
            cm?.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        }.getOrDefault(false)
        if (validated && allowNativeAudio && s.useLiveSessionAudio && s.autoSpeak &&
            s.cloudAudioConsentGranted && !s.micPrivacyMuted &&
            AgentHudBus.isAppInForeground.value && effectiveGeminiKey().isNotBlank()) {
            wakeCommandPending = false
            ++querySpeechGeneration
            clearFollowUp()
            voiceInputController.stopListening()
            ttsController.stop()
            geminiLiveEngine.connect(singleTurnMode = true)
            return
        }
        wakeCommandPending = afterWake
        ++querySpeechGeneration
        clearFollowUp()
        if (preferences.settings.value.continuousConversation) followUpTurns = 5
        if (preferences.settings.value.micPrivacyMuted) {
            _uiState.update { it.copy(statusBanner = "Microphone privacy mute is ON") }
            return
        }
        ttsController.stop()
        voiceInputController.startListening(preferences.settings.value.languageTag, timeoutMs = if (afterWake) com.example.voice.HandsFreeWakePolicy.COMMAND_CAPTURE_MS else 45_000L)
    }

    // Explicit command mode preserves local phone controls and verified web research.
    fun startCommandVoiceListening() {
        if (wakeAckInProgress) return
        stopAllActivity()
        startVoiceListening(afterWake = false, allowNativeAudio = false)
    }

    fun toggleVoiceListening() {
        val current = _uiState.value
        if (OnlineBackgroundVoiceService.serviceLiveState.value != null) {
            AgentHudBus.triggerAbort()
            return
        }
        if (geminiLiveEngine.state.value.isConnected || geminiLiveEngine.state.value.isConnecting) {
            geminiLiveEngine.disconnect()
            OnlineBackgroundVoiceService.foregroundReleased()
            return
        }
        if (current.isListening) { wakeCommandPending = false; clearFollowUp(); voiceInputController.stopListening() }
        else {
            if (wakeAckInProgress) return
            if (current.isThinking || current.isSpeaking || current.liveDuplexState.isConnected ||
                current.liveDuplexState.isConnecting) stopAllActivity()
            startVoiceListening()
        }
    }

    private var wakeAckInProgress = false
    private var wakeAckGeneration = 0L

    internal fun resumeLockedEvolutionCommand(command: String, tokenDigest: String) {
        val s = preferences.settings.value
        if (!AgentHudBus.isAppInForeground.value || !actionExecutor.foregroundActionAllowed() ||
            !s.lockedVoiceConversationEnabled || !s.screenLockWakeEnabled ||
            !s.cloudAudioConsentGranted || s.micPrivacyMuted ||
            com.example.autonomous.CodingDispatchPolicy.sha256(s.evolutionActionsToken) != tokenDigest ||
            com.example.ai.CodingRequestPolicy.selfCodingAction(command) != com.example.ai.CodingRequestPolicy.SelfCodingAction.SUBMIT) return
        askAssistant(command, acknowledge = false)
    }

    fun handleInlineWakeCommand(inlineCmd: String, ackAt: Long = android.os.SystemClock.elapsedRealtime()) {
        if (wakeAckInProgress || preferences.settings.value.micPrivacyMuted || !AgentHudBus.isAppInForeground.value) return
        wakeAckInProgress = true
        val ackGeneration = ++wakeAckGeneration
        _uiState.update { it.copy(aiActivityState = AiActivityState.SPEAKING, statusBanner = null) }
        val settings = preferences.settings.value
        if (_uiState.value.internetValidated && settings.useLiveSessionAudio && settings.autoSpeak &&
            settings.cloudAudioConsentGranted && !settings.micPrivacyMuted) {
            geminiLiveEngine.prewarmCatalog(effectiveGeminiKey())
        }
        PreloadedAckPlayer.playImmediateAck(appContext, preferences.settings.value.languageTag, ackAt) {
            if (ackGeneration != wakeAckGeneration) return@playImmediateAck
            _uiState.update {
                it.copy(
                    measuredAckLatencyMs = PreloadedAckPlayer.lastMeasuredAckMs,
                    ackUsingLocalCache = PreloadedAckPlayer.usingCachedLocalAudio
                )
            }
            wakeAckInProgress = false
            _uiState.update { it.copy(aiActivityState = AiActivityState.STANDBY) }
            if (preferences.settings.value.micPrivacyMuted || !AgentHudBus.isAppInForeground.value) return@playImmediateAck
            val command = com.example.voice.HandsFreeWakePolicy.commandAfterWake(inlineCmd)
            if (command.isNotBlank()) {
                clearFollowUp()
                if (preferences.settings.value.continuousConversation) followUpTurns = 5
                askAssistant(command, voiceTurn = true, acknowledge = false)
            } else startVoiceListening(afterWake = true)
        }
    }

    private fun mayPrepareAck(): Boolean {
        val settings = preferences.settings.value
        return settings.geminiEnabled && settings.cloudAudioConsentGranted && !settings.micPrivacyMuted &&
            AgentHudBus.isAppInForeground.value && runCatching {
                appContext.getSystemService(PowerManager::class.java).isInteractive &&
                    !appContext.getSystemService(KeyguardManager::class.java).isDeviceLocked &&
                    appContext.getSystemService(ConnectivityManager::class.java).let { cm ->
                        cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
                    }
            }.getOrDefault(false)
    }

    fun testYesBossAck(playAfter: Boolean = true) {
        if (wakeAckInProgress || ackPrepareJob?.isActive == true || AgentHudBus.isMainMicBusy.value || AgentHudBus.isTtsBusy.value) return
        PreloadedAckPlayer.selectVoice(appContext, preferences.settings.value.geminiTtsVoice)
        PreloadedAckPlayer.warmLocalAckCache(appContext)
        val key = slotManager.getOrderedChatSlots().firstOrNull { !it.isPaidTier }?.apiKey.orEmpty()
        if (!PreloadedAckPlayer.premiumAckReady && mayPrepareAck() && key.isNotBlank()) {
            val voice = com.example.voice.VoiceSpeechPolicy.geminiVoice(preferences.settings.value.geminiTtsVoice)
            val now = android.os.SystemClock.elapsedRealtime()
            if (!playAfter && !com.example.voice.AckCachePolicy.canAutoPrepare(ackAutoAttempts[voice], now)) return
            ackAutoAttempts[voice] = now
            _uiState.update { it.copy(isPreparingAck = true, voiceTestStatus = "Preparing cached Gemini Live Yes Boss audio…") }
            ackPrepareJob = viewModelScope.launch(engineHandler) {
                try {
                    // A short wait lets an existing cached clip finish preloading without a new API request.
                    delay(350L)
                    if (!PreloadedAckPlayer.premiumAckReady && mayPrepareAck()) {
                        val preferredModel = preferences.settings.value.geminiLiveVoiceModel
                        val result = withTimeoutOrNull(40_000L) {
                            com.example.voice.GeminiSpeechOutput.synthesizeLiveAck(key, voice, preferredModel)
                        }
                        if (mayPrepareAck() && com.example.voice.VoiceSpeechPolicy.geminiVoice(preferences.settings.value.geminiTtsVoice) == voice &&
                            slotManager.getOrderedChatSlots().any { !it.isPaidTier && it.apiKey == key }) {
                            val bytes = result?.getOrNull()
                            if (bytes != null && !PreloadedAckPlayer.installPremiumAck(appContext, bytes, voice)) {
                                com.example.security.CrashRecoveryHandler.recordProviderFailure("premium-ack", "Gemini acknowledgement", "Premium clip rejected or preload deferred; local fallback retained")
                            } else if (bytes == null) {
                                com.example.security.CrashRecoveryHandler.recordProviderFailure("premium-ack", "Gemini acknowledgement", result?.exceptionOrNull()?.message ?: "Premium audio preparation timed out")
                            }
                        }
                    }
                    if (playAfter && mayPrepareAck() && !wakeAckInProgress && !AgentHudBus.isMainMicBusy.value && !AgentHudBus.isTtsBusy.value) playAckTest()
                } finally {
                    _uiState.update { it.copy(isPreparingAck = false, voiceTestStatus = if (PreloadedAckPlayer.premiumAckReady)
                        "Gemini Live acknowledgement cached for offline wake" else "Premium clip unavailable; local fallback retained") }
                }
            }
        } else if (playAfter) playAckTest()
    }

    private fun playAckTest() {
        val started = android.os.SystemClock.elapsedRealtime()
        PreloadedAckPlayer.playImmediateAck(appContext, preferences.settings.value.languageTag, started) {
            _uiState.update {
                it.copy(
                    measuredAckLatencyMs = PreloadedAckPlayer.lastMeasuredAckMs,
                    ackUsingLocalCache = PreloadedAckPlayer.usingCachedLocalAudio,
                    voiceTestStatus = when {
                        PreloadedAckPlayer.lastMeasuredAckMs <= 0L -> "Acknowledgement playback not verified"
                        PreloadedAckPlayer.usingCachedLocalAudio && PreloadedAckPlayer.lastUsedPremiumAck -> "Premium spoken ack scheduled in ${PreloadedAckPlayer.lastMeasuredAckMs}ms"
                        PreloadedAckPlayer.usingCachedLocalAudio -> "Bundled spoken fallback scheduled in ${PreloadedAckPlayer.lastMeasuredAckMs}ms"
                        else -> "Local spoken acknowledgement unavailable — chime fallback"
                    }
                )
            }
            refreshDerivedMetrics()
        }
    }

    fun previewOfflineVoice(telugu: Boolean) = previewVoice(telugu, true)

    fun previewVoice(telugu: Boolean, offline: Boolean) {
        clearFollowUp()
        val locale = if (telugu) "te-IN" else "en-IN"
        ttsController.configure(locale)
        ttsController.speak(if (telugu) "నమస్కారం బాస్! నేను మీ జార్విస్‌ని. మీకు ఎలా సహాయం చేయగలను?" else "Yes boss! All systems are ready. How can I help you?", offlinePreview = offline, previewLanguage = locale, cloudPreview = !offline)
    }

    fun refreshLocalAck() {
        PreloadedAckPlayer.warmLocalAckCache(appContext)
    }

    fun toggleLiveSession() {
        clearFollowUp()
        if (OnlineBackgroundVoiceService.serviceLiveState.value != null) {
            AgentHudBus.triggerAbort()
            return
        }
        if (_uiState.value.liveDuplexState.isConnected || _uiState.value.liveDuplexState.isConnecting) {
            geminiLiveEngine.disconnect()
        } else {
            voiceInputController.stopListening()
            ttsController.stop()
            OnlineBackgroundVoiceService.yieldToForeground(appContext)
            geminiLiveEngine.connect()
        }
    }

    fun toggleBackgroundWake(enable: Boolean) {
        if (enable) {
            // Persist only after requesting service startup; do not auto-restart a crashing native engine.
            startBackgroundWakeService()
        } else {
            preferences.update { it.copy(wakeWordEnabled = false) }
            stopBackgroundVoiceService()
        }
    }

    fun startBackgroundWakeService() {
        val s = preferences.settings.value
        if (!s.onlineWakePriority) {
            preferences.update { it.copy(wakeWordEnabled = false) }
            _uiState.update { it.copy(statusBanner = "Enable local microphone wake consent in Wake & Listening first") }
            return
        }
        appContext.getSharedPreferences("wake_recovery_guard", android.content.Context.MODE_PRIVATE).edit().putBoolean("pending", true).commit()
        val ok = OnlineBackgroundVoiceService.startWake(appContext)
        if (!ok) appContext.getSharedPreferences("wake_recovery_guard", android.content.Context.MODE_PRIVATE).edit().putBoolean("pending", false).apply()
        preferences.update { it.copy(wakeWordEnabled = ok) }
        _uiState.update {
            it.copy(statusBanner = if (ok) "Starting Hey JARVIS — check live service status" else "Allow Microphone & Notifications first")
        }
    }

    fun stopBackgroundVoiceService() {
        appContext.getSharedPreferences("wake_recovery_guard", android.content.Context.MODE_PRIVATE).edit().putBoolean("pending", false).apply()
        OnlineBackgroundVoiceService.stop(appContext)
        _uiState.update { it.copy(statusBanner = "Background voice service stopped") }
    }

    fun restoreWakeIfEnabled() {
        // Android can kill a microphone process after a native fault. Require a fresh user tap
        // after a cold process start rather than entering a crash/restart loop.
        if (preferences.settings.value.wakeWordEnabled && OnlineBackgroundVoiceService.status.value in setOf("Idle", "Stopped")) {
            val guard = appContext.getSharedPreferences("wake_recovery_guard", android.content.Context.MODE_PRIVATE)
            if (guard.getBoolean("pending", false)) {
                _uiState.update { it.copy(statusBanner = "Previous wake start interrupted; tap Hey JARVIS to retry safely") }
                preferences.update { it.copy(wakeWordEnabled = false) }
            } else {
                guard.edit().putBoolean("pending", true).commit()
                if (!OnlineBackgroundVoiceService.startWake(appContext)) {
                    guard.edit().putBoolean("pending", false).apply()
                    _uiState.update { it.copy(statusBanner = "Wake restart requires microphone and notification permission") }
                }
            }
        }
    }

    /** True only for an already-authorized in-progress turn; never starts listening. */
    fun shouldPreserveVoiceAcrossLock(): Boolean {
        val s = preferences.settings.value
        val state = _uiState.value
        val active = activeQueryJob?.isActive == true || state.isListening ||
            state.isThinking || state.isSpeaking || state.aiActivityState != AiActivityState.STANDBY ||
            geminiLiveEngine.state.value.isConnected || geminiLiveEngine.state.value.isConnecting
        // A foreground microphone service must exist or be startable, otherwise Android
        // blocks background capture and a "continuation" would only look alive.
        val foregroundMicAvailable = s.onlineWakePriority ||
            OnlineBackgroundVoiceService.status.value !in setOf("Idle", "Stopped")
        return foregroundMicAvailable && com.example.voice.HandsFreeWakePolicy.activeTurnSurvivesLock(
            active = active,
            cloudConsent = s.cloudAudioConsentGranted,
            lockedConversationConsent = s.lockedVoiceConversationEnabled,
            micMuted = s.micPrivacyMuted
        )
    }

    fun releaseForegroundVoice(preservePendingPermissionReply: Boolean = false) {
        ackPrepareJob?.cancel()
        ackPrepareJob = null
        ++wakeAckGeneration
        wakeAckInProgress = false
        wakeCommandPending = false
        if (!preservePendingPermissionReply) ++querySpeechGeneration
        clearFollowUp()
        voiceInputController.stopListening()
        geminiLiveEngine.disconnect()
        ttsController.stop()
    }

    fun stopAllActivity() {
        wakeCommandPending = false
        activeQueryJob?.cancel()
        activeQueryJob = null
        releaseForegroundVoice()
        AgentHudBus.triggerAbort()
        haptics?.abortPulse()
        _uiState.update {
            it.copy(
                isListening = false,
                isThinking = false,
                isSpeaking = false,
                streamingReply = "",
                aiActivityState = AiActivityState.STANDBY,
                statusBanner = "Stopped all voice & AI tasks"
            )
        }
    }

    // ---- Device Control, Notifications, Vision, Scheduled Automation ----
    fun launchAppByName(name: String) {
        if (!manualControlAllowed()) return
        viewModelScope.launch(engineHandler) {
            if (!manualControlAllowed()) return@launch
            val result = actionExecutor.phoneControl.openAppVerified(name)
            _uiState.update { it.copy(statusBanner = result) }
        }
    }

    private fun manualControlAllowed(): Boolean {
        val allowed = AgentHudBus.isAppInForeground.value && actionExecutor.foregroundActionAllowed()
        if (!allowed) _uiState.update { it.copy(statusBanner = "Unlock and open JARVIS for this action.") }
        return allowed
    }

    fun toggleFlashlight(enable: Boolean) {
        if (!manualControlAllowed()) return
        viewModelScope.launch(engineHandler) {
            if (!manualControlAllowed()) return@launch
            val msg = actionExecutor.phoneControl.setFlashlightVerified(enable)
            val verified = com.example.ai.AgentExecutionPolicy.resultStatus("toggle_flashlight", msg) == "verified"
            _uiState.update { it.copy(flashlightOn = if (verified) enable else it.flashlightOn, statusBanner = msg) }
        }
    }

    fun setMediaVolume(percent: Int) {
        if (!manualControlAllowed()) return
        val msg = actionExecutor.phoneControl.setMediaVolume(percent)
        _uiState.update { it.copy(mediaVolumePercent = actionExecutor.phoneControl.getMediaVolumePercent(), statusBanner = msg) }
    }

    fun dialContact(target: String) {
        if (!manualControlAllowed()) return
        _uiState.update { it.copy(statusBanner = actionExecutor.phoneControl.dialForConfirmation(target)) }
    }

    fun openSmsDraft(target: String, message: String) {
        if (!manualControlAllowed()) return
        _uiState.update { it.copy(statusBanner = actionExecutor.phoneControl.sendSmsDraft(target, message)) }
    }

    fun openSystemSettingsSection(section: String) {
        if (!manualControlAllowed()) return
        actionExecutor.phoneControl.openSystemSetting(section)
    }

    fun openAccessibilitySettings() {
        actionExecutor.phoneControl.openSystemSetting("accessibility")
    }

    fun openGoogleSearchInBrowser(query: String) {
        val clean = com.example.ai.SmartAiTaskRouter.cleanPublicSearchQuery(query)
        if (clean.isBlank() || com.example.security.DiagnosticRedaction.clean(clean) != clean ||
            !actionExecutor.foregroundActionAllowed()) {
            _uiState.update { it.copy(statusBanner = "Google search blocked: empty/private query or device locked.") }
            return
        }
        val url = Uri.Builder().scheme("https").authority("www.google.com").appendPath("search")
            .appendQueryParameter("q", clean).appendQueryParameter("gl", "IN")
            .appendQueryParameter("hl", if (clean.any { it in '\u0C00'..'\u0C7F' }) "te" else "en").build()
        runCatching { appContext.startActivity(Intent(Intent.ACTION_VIEW, url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { _uiState.update { it.copy(statusBanner = "No browser available for Google Search.") } }
    }

    fun openCallScreeningRole(context: android.content.Context) {
        if (Build.VERSION.SDK_INT < 29 || !actionExecutor.foregroundActionAllowed()) return
        val roles = context.getSystemService(android.app.role.RoleManager::class.java)
        if (roles == null || !roles.isRoleAvailable(android.app.role.RoleManager.ROLE_CALL_SCREENING)) {
            _uiState.update { it.copy(statusBanner = "Call screening is unavailable on this device.") }
            return
        }
        if (roles.isRoleHeld(android.app.role.RoleManager.ROLE_CALL_SCREENING)) {
            _uiState.update { it.copy(statusBanner = "Call verification role enabled; manage it in Android default apps.") }
            return
        }
        var host = context
        while (host is android.content.ContextWrapper && host !is android.app.Activity) {
            val next = host.baseContext
            if (next === host) break
            host = next
        }
        val activity = host as? android.app.Activity
        if (activity == null || activity.isFinishing || activity.isDestroyed) {
            _uiState.update { it.copy(statusBanner = "Open JARVIS Control to select call screening.") }
            return
        }
        @Suppress("DEPRECATION")
        val request = runCatching { activity.startActivityForResult(roles.createRequestRoleIntent(android.app.role.RoleManager.ROLE_CALL_SCREENING), 1943) }
        request.onFailure { _uiState.update { it.copy(statusBanner = "Open Android default apps to select call screening.") } }
    }

    fun openUsageAccessSettings() {
        if (!manualControlAllowed()) return
        runCatching {
            appContext.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { _uiState.update { it.copy(statusBanner = "Usage Access settings unavailable on this device.") } }
    }

    fun openNotificationListenerSettings() {
        runCatching {
            appContext.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    fun openBatteryOptimizationSettings() {
        runCatching {
            val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            appContext.startActivity(intent)
        }.onFailure { actionExecutor.phoneControl.openSystemSetting("battery") }
    }

    fun openAppDetailsSettings() {
        runCatching {
            appContext.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${appContext.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    fun requestCameraLaunchFromWidget() {
        _uiState.update { it.copy(cameraLaunchRequestCount = it.cameraLaunchRequestCount + 1) }
    }

    fun attachVisionBitmap(bitmap: Bitmap) {
        _uiState.update { it.copy(visionBitmap = bitmap, statusBanner = "Photo ready — type or speak a Vision question in Brain") }
        navigateTo(JarvisTab.AI_BRAIN)
    }

    fun clearVisionBitmap() {
        _uiState.update { it.copy(visionBitmap = null) }
    }

    fun captureScreenVisionAndAsk(question: String = "What is shown on my screen right now? Summarize clearly.") {
        val svc = PanduAccessibilityService.instance
        if (svc == null) {
            _uiState.update { it.copy(statusBanner = "Enable Accessibility Service first for screen capture") }
            return
        }
        viewModelScope.launch(engineHandler) {
            val b64 = svc.captureScreenBase64Jpeg()
            if (b64.isNullOrBlank()) {
                _uiState.update { it.copy(statusBanner = "Screen capture failed or blocked") }
            } else {
                navigateTo(JarvisTab.AI_BRAIN)
                _uiState.update { it.copy(aiActivityState = AiActivityState.THINKING, isThinking = true, lastQuery = question) }
                repository.sendMessage(question, attachedImageBase64 = b64)
                    .onSuccess { reply ->
                        _uiState.update {
                            it.copy(
                                isThinking = false,
                                aiActivityState = AiActivityState.STANDBY,
                                lastAiReply = reply.replyText,
                                lastModelUsed = if (reply.usedModel.isBlank() || reply.providerUsed.contains(reply.usedModel)) reply.providerUsed else "${reply.providerUsed} (${reply.usedModel})",
                                lastLatencyMs = reply.latencyMs
                            )
                        }
                    }
                    .onFailure { err ->
                        _uiState.update { it.copy(isThinking = false, aiActivityState = AiActivityState.STANDBY, statusBanner = err.message) }
                    }
            }
        }
    }

    fun confirmPendingNotifReply(activityContext: android.content.Context) {
        val pending = _uiState.value.pendingNotifReply ?: return
        val runAction = {
            val msg = NotificationInbox.sendApprovedReply(appContext, pending)
            _uiState.update { it.copy(statusBanner = msg) }
        }
        if (preferences.settings.value.biometricSafetyLock) {
            BiometricSafetyGate.authenticate(activityContext, onSuccess = runAction, onError = { err ->
                _uiState.update { it.copy(statusBanner = err) }
            })
        } else runAction()
    }

    fun cancelPendingNotifReply() = NotificationInbox.clearPendingReply()

    fun saveLocalMacro(name: String, commands: String) {
        val clean = name.trim()
        val compiled = com.example.ai.AutomationWorkflowCompiler.compile(clean, commands)
        if (!com.example.ai.DirectDeviceCommand.validMacroName(clean) || compiled == null) {
            _uiState.update { it.copy(statusBanner = "Use a unique name and up to three distinct torch, volume or brightness commands separated by semicolons.") }
            return
        }
        val actions = compiled.nodes.map { it.action }
        viewModelScope.launch(engineHandler) {
            if (!AgentHudBus.isAppInForeground.value || !actionExecutor.foregroundActionAllowed()) {
                _uiState.update { it.copy(statusBanner = "Unlock and open JARVIS to save a macro.") }
                return@launch
            }
            val steps = org.json.JSONArray()
            for (action in actions) {
                steps.put(org.json.JSONObject().put("tool", action.tool)
                    .put("args", com.example.ai.LocalCommandRouter.arguments(action)))
            }
            val summary = actions.joinToString(" | ") { action ->
                when (action.tool) {
                    "toggle_flashlight" -> if (action.argument == true) "Torch ON" else "Torch OFF"
                    "set_media_volume" -> "Volume " + action.argument + "%"
                    else -> "Brightness " + action.argument + "%"
                }
            }
            val saved = try {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    AgentHudBus.isAppInForeground.value && actionExecutor.foregroundActionAllowed() &&
                        database.createRoutineIfAbsent(VoiceRoutine(name = clean, triggerPhrase = clean,
                            actionsSummary = summary, stepsJson = steps.toString()))
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { false }
            refreshSystemMetrics()
            _uiState.update { it.copy(statusBanner = if (saved) "Macro saved. Say Run macro " + clean + ". No actions executed."
                else "Macro not saved: duplicate name or storage unavailable.") }
        }
    }

    fun saveFlashlightSchedule(name: String, hour24: Int, minute: Int, turnOn: Boolean) {
        viewModelScope.launch(engineHandler) {
            val clean = name.trim().ifBlank { "Scheduled Flashlight" }
            val steps = """[{"tool":"toggle_flashlight","args":{"enabled":$turnOn}}]"""
            database.saveRoutine(
                VoiceRoutine(
                    name = clean,
                    triggerPhrase = clean.lowercase(),
                    actionsSummary = if (turnOn) "Turn flashlight ON daily" else "Turn flashlight OFF daily",
                    stepsJson = steps
                )
            )
            val status = runCatching { TimeAutomationScheduler.scheduleDailyRoutine(appContext, clean, hour24, minute) }
                .getOrElse { it.message ?: "Saved routine" }
            refreshSystemMetrics()
            _uiState.update { it.copy(statusBanner = status) }
        }
    }

    fun cancelDailySchedule(name: String) {
        val msg = runCatching { TimeAutomationScheduler.cancel(appContext, name) }.getOrElse { it.message ?: "Cancelled" }
        refreshSystemMetrics()
        _uiState.update { it.copy(statusBanner = msg) }
    }

    fun deleteRoutine(id: Long, name: String) {
        runCatching { TimeAutomationScheduler.cancel(appContext, name) }
        database.deleteRoutine(id)
        refreshSystemMetrics()
    }

    private var routineAuthorizationPending = false

    fun runRoutineByName(name: String, activityContext: android.content.Context) {
        if (routineAuthorizationPending) return
        routineAuthorizationPending = true
        viewModelScope.launch(engineHandler) {
            try {
                val routine = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    database.findRoutineByNameOrTrigger(name)
                }
                if (routine == null || !actionExecutor.foregroundActionAllowed()) {
                    _uiState.update { it.copy(statusBanner = "Routine unavailable or authorization blocked.") }
                    return@launch
                }
                val needsBiometric = preferences.settings.value.biometricSafetyLock
                val expiry = if (needsBiometric) {
                    if (!BiometricSafetyGate.authenticateAwait(activityContext,
                        "JARVIS Routine Authorization", "Verify identity for " + routine.name)) {
                        _uiState.update { it.copy(statusBanner = "Routine cancelled: biometric approval unavailable.") }
                        return@launch
                    }
                    android.os.SystemClock.elapsedRealtime() + 30_000L
                } else 0L
                val msg = actionExecutor.executeRoutineByName(name, approvedRoutine = routine, biometricExpiresAt = expiry)
                refreshSystemMetrics()
                _uiState.update { it.copy(statusBanner = msg) }
            } finally {
                routineAuthorizationPending = false
            }
        }
    }

    // ---- Self-Upgrade Center (Section 15) ----
    private var lastAutomaticUpdateCheck: Long? = null
    private var updateDownloadRunning = false

    fun setAutomaticVerifiedUpdates(enabled: Boolean) {
        updateSettings { it.copy(autoCheckVerifiedUpdates = enabled) }
        if (enabled) maybeCheckVerifiedUpdates()
    }

    private var evolutionReleaseRunId = -1L
    private var evolutionReleaseAttempts = 0
    private var lastEvolutionReleaseCheckMs = 0L

    /** An opt-in foreground metadata check prompted by a verified mutation run.
     * Release publication is separate and may arrive later; never auto-install here.
     */
    private suspend fun maybeCheckEvolutionRelease(): Boolean {
        val settings = preferences.settings.value
        if (!settings.autoCheckVerifiedUpdates || !AgentHudBus.isAppInForeground.value ||
            !actionExecutor.foregroundActionAllowed()) return false
        val state = _uiState.value
        if (state.isCheckingUpdate || updateDownloadRunning || state.isListening || state.isSpeaking ||
            state.isThinking || state.liveDuplexState.isConnected || state.liveDuplexState.isConnecting ||
            AgentHudBus.isMainMicBusy.value || AgentHudBus.isTtsBusy.value || state.availableRelease != null) return false
        val receipt = codingBridge.storedReceipt() ?: return false
        if (receipt.readOnly || receipt.phase != com.example.autonomous.CodingRunPhase.VERIFIED) return false
        if (receipt.runId != evolutionReleaseRunId) {
            evolutionReleaseRunId = receipt.runId
            evolutionReleaseAttempts = 0
            lastEvolutionReleaseCheckMs = 0L
        }
        val now = android.os.SystemClock.elapsedRealtime()
        if (evolutionReleaseAttempts >= 5 || (evolutionReleaseAttempts > 0 &&
                now - lastEvolutionReleaseCheckMs < 60_000L)) return false
        val online = runCatching {
            val cm = appContext.getSystemService(ConnectivityManager::class.java)
            cm?.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        }.getOrDefault(false)
        if (!online || !evolutionEngine.releaseCheckRequested(receipt.runId)) return false
        kotlin.coroutines.coroutineContext.ensureActive()
        val current = _uiState.value
        if (!preferences.settings.value.autoCheckVerifiedUpdates || !AgentHudBus.isAppInForeground.value ||
            !actionExecutor.foregroundActionAllowed() || codingBridge.storedReceipt() != receipt ||
            current.isCheckingUpdate || updateDownloadRunning || current.isListening || current.isSpeaking ||
            current.isThinking || current.liveDuplexState.isConnected || current.liveDuplexState.isConnecting ||
            AgentHudBus.isMainMicBusy.value || AgentHudBus.isTtsBusy.value || current.availableRelease != null) return false
        evolutionReleaseAttempts++
        lastEvolutionReleaseCheckMs = now
        lastAutomaticUpdateCheck = now
        checkSignedUpdates(automatic = true)
        return true
    }

    fun maybeCheckVerifiedUpdates() {
        if (!AgentHudBus.isAppInForeground.value) return
        val state = _uiState.value
        val online = runCatching {
            val cm = appContext.getSystemService(ConnectivityManager::class.java)
            cm?.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        }.getOrDefault(false)
        val busy = state.isCheckingUpdate || updateDownloadRunning || state.isListening || state.isSpeaking || state.isThinking ||
            state.liveDuplexState.isConnected || state.liveDuplexState.isConnecting || AgentHudBus.isMainMicBusy.value || AgentHudBus.isTtsBusy.value
        val now = android.os.SystemClock.elapsedRealtime()
        if (!com.example.autonomous.AutoUpdateCheckPolicy.shouldCheck(preferences.settings.value.autoCheckVerifiedUpdates, online, busy, lastAutomaticUpdateCheck, now)) return
        lastAutomaticUpdateCheck = now
        checkSignedUpdates(automatic = true)
    }

    suspend fun exportExpensesTo(uri: android.net.Uri): Boolean =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            if (uri.scheme != "content" || !actionExecutor.foregroundActionAllowed()) return@withContext false
            try {
                val csv = repository.exportExpenseCsv() ?: return@withContext false
                if (!actionExecutor.foregroundActionAllowed()) return@withContext false
                val output = appContext.contentResolver.openOutputStream(uri, "wt") ?: return@withContext false
                output.use { it.write(csv.toByteArray(Charsets.UTF_8)); it.flush() }
                true
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { false }
        }

    suspend fun testLlmGateway(): String = repository.testLlmGateway()

    suspend fun requestEvolutionProposalResult(actionToken: String, task: String, source: String): Result<String> {
        if (!actionExecutor.foregroundActionAllowed() || preferences.settings.value.evolutionActionsToken != actionToken ||
            ((source.isBlank() || com.example.ai.CodingRequestPolicy.protectedCoreSource(source.trim())) &&
                !com.example.MainActivity.confirmEvolutionAuthorization(task))) {
            return Result.failure(IllegalStateException("Evolution owner authorization required."))
        }
        val authorized = { preferences.settings.value.evolutionActionsToken == actionToken }
        return if (source.isBlank() && task.trim().startsWith(com.example.autonomous.CodingDispatchPolicy.FEATURE_EXECUTE_PREFIX)) {
            evolutionEngine.executeFeatureUpgrade(actionToken, task.trim(), authorized = authorized)
        } else codingBridge.submit(actionToken, task, source, queueIfBusy = true, authorized = authorized)
    }

    suspend fun requestEvolutionProposal(actionToken: String, task: String, source: String): String =
        requestEvolutionProposalResult(actionToken, task, source).getOrElse {
            it.message ?: "Coding task was not submitted."
        }

    /** Reconnects to the tracked cloud run after a restart and reports GitHub's actual state. */
    suspend fun refreshCodingTask(actionToken: String): String {
        val authorized = {
            actionExecutor.foregroundActionAllowed() && preferences.settings.value.evolutionActionsToken == actionToken
        }
        val resumed = if (authorized()) {
            evolutionEngine.reconnect(actionToken)
            codingBridge.resumePending(actionToken, authorized)
        } else "Queue not resumed."
        return codingBridge.refresh(actionToken).getOrElse { it.message ?: "Tracked coding task not readable." } +
            "\n" + resumed + "\n" + codingBridge.queueSummary()
    }

    suspend fun cancelCodingTask(actionToken: String): String =
        codingBridge.cancel(actionToken).getOrElse { it.message ?: "Cancellation was not confirmed." }

    fun trackedCodingTaskSummary(): String = codingBridge.storedReceipt()?.let { receipt ->
        "#${receipt.runId} · ${receipt.phase.name.lowercase()} · " +
            (if (receipt.readOnly) "read-only review" else "repair / feature request") +
            " · " + receipt.branch + " · " + codingBridge.queueSummary()
    } ?: ("No tracked cloud coding task. " + codingBridge.queueSummary())

    suspend fun requestBuildDiagnosis(actionToken: String, runId: String): String =
        updater.requestBuildDiagnosis(actionToken, runId)

    suspend fun requestBaselineQa(actionToken: String): String =
        updater.requestBaselineQa(actionToken)

    fun checkSignedUpdates(autoInstallIfNewer: Boolean = false, automatic: Boolean = false) {
        if ((automatic && !preferences.settings.value.autoCheckVerifiedUpdates) || _uiState.value.isCheckingUpdate || updateDownloadRunning) return
        _uiState.update { it.copy(isCheckingUpdate = true, availableRelease = null, updateStatusMessage = "Checking verified release...") }
        viewModelScope.launch(engineHandler) {
            try {
            val repo = "ygupthapawan173-cmd/thanish-ai"
            val token = preferences.settings.value.releaseAuthToken
            if (!automatic) {
                val mainBuild = async { updater.latestWorkflowStatus(repo, "build-apk.yml", token) }
                val evolution = async { updater.latestWorkflowStatus(repo, "autonomous-self-upgrade.yml", token) }
                val qaApk = async { updater.latestWorkflowStatus(repo, "build-apk.yml", token, isolatedQa = true) }
                val qaEvolution = async { updater.latestWorkflowStatus(repo, "autonomous-self-upgrade.yml", token, isolatedQa = true) }
                val summary = "JARVIS V1000 APK CI: " + (mainBuild.await() ?: "unavailable") +
                    " • Evolution CI: " + (evolution.await() ?: "no accessible run") +
                    "\nFRIDAY QA APK (not a signed release): " + (qaApk.await() ?: "unavailable") +
                    "\nFRIDAY Evolution QA (newest first, up to 5 runs): " + (qaEvolution.await() ?: "no accessible run")
                _uiState.update { it.copy(updateBuildSummary = summary) }
            }
            val res = updater.checkLatestRelease(repo, token)
            res.onSuccess { info ->
                val ready = info.isNewerThanInstalled &&
                    com.example.autonomous.UpdateTransferPolicy.validHash(info.expectedSha256) &&
                    info.apkBytes in 1L..com.example.autonomous.UpdateTransferPolicy.MAX_APK_BYTES
                _uiState.update {
                    it.copy(
                        isCheckingUpdate = false,
                        availableRelease = info.takeIf { ready },
                        statusBanner = if (automatic && ready) "Update metadata available: ${info.tagName}. Open Evolution Hub to download and approve." else it.statusBanner,
                        updateStatusMessage = if (info.isNewerThanInstalled) {
                            if (ready) "Signed ${info.tagName} available; checksum and signer verification required" else "Update blocked: missing verified APK metadata"
                        } else {
                            "Already up to date (${BuildConfig.VERSION_NAME})"
                        }
                    )
                }
                if (autoInstallIfNewer && !automatic && ready) downloadVerifyAndInstall()
            }.onFailure { err ->
                _uiState.update { it.copy(isCheckingUpdate = false, updateStatusMessage = err.message ?: "Release check failed") }
            }
            refreshDerivedMetrics()
            } finally {
                if (!updateDownloadRunning) _uiState.update { it.copy(isCheckingUpdate = false) }
            }
        }
    }

    fun downloadVerifyAndInstall() {
        if (updateDownloadRunning || _uiState.value.isCheckingUpdate) return
        val rel = _uiState.value.availableRelease ?: return
        val host = com.example.MainActivity.verifiedUpdateHost()
        if (host == null) {
            _uiState.update { it.copy(updateStatusMessage = "Open and unlock JARVIS before installing the verified update.") }
            return
        }
        updateDownloadRunning = true
        _uiState.update { it.copy(isCheckingUpdate = true) }
        viewModelScope.launch(engineHandler) {
            try {
            evolutionEngine.installSelectedRelease(host, rel) { progress ->
                _uiState.update { it.copy(updateStatusMessage = progress) }
            }.onSuccess { msg ->
                _uiState.update { it.copy(updateStatusMessage = msg) }
            }.onFailure { err ->
                _uiState.update { it.copy(updateStatusMessage = err.message ?: "Update verification failed") }
            }
            } finally {
                updateDownloadRunning = false
                _uiState.update { it.copy(isCheckingUpdate = false) }
            }
        }
    }

    /** Explicit foreground reset. Never override privacy mute or microphone consent. */
    fun calibrateOmega(): String {
        if (_uiState.value.isCheckingUpdate || updateDownloadRunning) return "Update verification is in progress."
        if (!AgentHudBus.isAppInForeground.value ||
            runCatching { appContext.getSystemService(android.app.KeyguardManager::class.java).isDeviceLocked }.getOrDefault(true))
            return "Unlock and open JARVIS before calibration."
        stopAllActivity()
        inspectCoreHealth()
        refreshLocalAck()
        val s = preferences.settings.value
        if (s.micPrivacyMuted || !s.onlineWakePriority) return "Diagnostics started. Wake remains paused by privacy or consent settings."
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED ||
            appContext.getSystemService(android.app.NotificationManager::class.java)?.areNotificationsEnabled() != true)
            return "Diagnostics started. Grant Microphone and Notifications in settings."
        startBackgroundWakeService()
        return "Calibration requested • Check live voice diagnostics for the result."
    }

    fun inspectCoreHealth() {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.Default + engineHandler) {
            com.example.ai.MasterIntelligenceCore.runSelfDiagnostics()
        }
        refreshSystemMetrics()
    }

    fun refreshSystemMetrics() {
        if (metricsJob?.isActive == true) return
        metricsJob = viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO + engineHandler) {
            collectSystemMetrics()
        }
    }

    private suspend fun collectSystemMetrics() {
        val pm = appContext.getSystemService(PowerManager::class.java)
        val health = com.example.ai.DeviceContextProvider.captureHealth(appContext)
        val healthObservedAt = System.currentTimeMillis()

        val cm = appContext.getSystemService(ConnectivityManager::class.java)
        val net = cm?.activeNetwork
        val caps = net?.let { cm.getNetworkCapabilities(it) }
        val validated = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        val netType = when {
            !validated -> "Offline"
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true -> "Wi-Fi Validated"
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true -> "Mobile 5G/4G Validated"
            else -> "Online Validated"
        }

        val listenerComponent = android.content.ComponentName(appContext, com.example.control.AssistantNotificationListener::class.java)
        val notifListenerEnabled = Settings.Secure.getString(appContext.contentResolver, "enabled_notification_listeners")
            .orEmpty().split(':').any { android.content.ComponentName.unflattenFromString(it) == listenerComponent }

        val micPerm = ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val notifPerm = Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(appContext, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        val camPerm = ContextCompat.checkSelfPermission(appContext, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        val contactPerm = ContextCompat.checkSelfPermission(appContext, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
        val phonePerm = ContextCompat.checkSelfPermission(appContext, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
        val calPerm = ContextCompat.checkSelfPermission(appContext, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

        // Preserve the existing resource-policy defaults; the dashboard shows nullable actual readings.
        val batteryPct = health.batteryPercent ?: 100
        val charging = health.charging == true
        val freeRam = health.ramAvailableMb ?: 0L
        val totalRam = health.ramTotalMb ?: 0L
        val powerSave = health.powerSave == true
        val thermalSevere = (health.thermalStatus ?: 0) >= 3

        com.example.ai.MasterIntelligenceCore.updateResources(
            com.example.ai.SystemResourceSnapshot(
                batteryPercent = batteryPct,
                isCharging = charging,
                powerSaveMode = powerSave,
                thermalSevere = thermalSevere,
                freeRamMb = freeRam,
                totalRamMb = totalRam
            )
        )
        com.example.security.SecurityExecutionPolicy.validateCloudAudioAccess(
            micGranted = micPerm,
            micMuted = _uiState.value.settings.micPrivacyMuted,
            deviceLocked = runCatching { appContext.getSystemService(KeyguardManager::class.java).isDeviceLocked }.getOrDefault(false),
            cloudConsentGranted = _uiState.value.settings.cloudAudioConsentGranted
        )

        val installed = actionExecutor.phoneControl.getInstalledLauncherApps()
        val volume = actionExecutor.phoneControl.getMediaVolumePercent()
        val routines = database.getAllRoutines()
        val logs = database.getRecentAuditLogs(15)
        kotlin.coroutines.coroutineContext.ensureActive()
        _uiState.update {
            it.copy(
                batteryPercent = batteryPct,
                isCharging = charging,
                mediaVolumePercent = volume,
                installedApps = installed,
                ramFreeMb = freeRam,
                ramTotalMb = totalRam,
                internetValidated = validated,
                networkLabel = netType,
                notificationAccessGranted = notifListenerEnabled,
                usageAccessGranted = com.example.ai.DeviceContextProvider.usageAccessGranted(appContext),
                routines = routines,
                auditLogs = logs,
                batteryOptIgnored = pm?.isIgnoringBatteryOptimizations(appContext.packageName) == true,
                micPermGranted = micPerm,
                notifPermGranted = notifPerm,
                cameraPermGranted = camPerm,
                contactsPermGranted = contactPerm,
                phonePermGranted = phonePerm,
                calendarPermGranted = calPerm,
                phoneHealth = health,
                healthObservedAtMs = healthObservedAt
            )
        }
        refreshDerivedMetrics()
    }

    private fun refreshDerivedMetrics() {
        val cur = _uiState.value
        val s = cur.settings
        val hasGem = effectiveGeminiKey().isNotBlank()
        val catalog = ModelCatalogPolicy.evaluateCatalog(
            discoveredGemini = cur.discoveredGeminiModels,
            hasGeminiKey = hasGem
        ).filter { it.spec.provider == "GEMINI" }

        val locked = runCatching { appContext.getSystemService(KeyguardManager::class.java).isDeviceLocked }.getOrDefault(false)
        val voiceBench = VoiceEngineSelector.selectBest(
            hasInternet = cur.internetValidated,
            isLocked = locked,
            cloudConsentGranted = s.cloudAudioConsentGranted,
            hasGeminiKey = hasGem
        )

        val enabledSlots = cur.slots.filter { it.enabled && it.apiKey.isNotBlank() }
        val nowMs = System.currentTimeMillis()
        val healthySlots = enabledSlots.count { it.status == SlotStatus.VERIFIED && !it.isCoolingDown(nowMs) }
        val armedSchedules = cur.routines.count { TimeAutomationScheduler.status(appContext, it.name) != null }
        val permsReadyCount = listOf(cur.micPermGranted, cur.notifPermGranted, cur.cameraPermGranted, cur.contactsPermGranted, cur.accessibilityConnected).count { it }
        val liveConnected = cur.liveDuplexState.isConnected

        val indicators = listOf(
            DashboardIndicator("1", "Active Provider", s.activeProvider.displayName, if (healthySlots > 0) "Verified slot available" else if (hasGem) "Configured — unverified" else "Add key in Settings", healthySlots > 0, JarvisTab.AI_BRAIN),
            DashboardIndicator("2", "Brain Model", s.activeChatModel(), cur.lastModelUsed.ifBlank { "Click Discover to verify" }, true, JarvisTab.AI_BRAIN),
            DashboardIndicator("3", "Discovered Catalog", "${cur.discoveredGeminiModels.size} live", "${cur.discoveredGeminiModels.size} Gemini models", cur.discoveredGeminiModels.isNotEmpty(), JarvisTab.AI_BRAIN),
            DashboardIndicator("4", "Free Model Priority", "Always ON", "Paid models blocked", true, JarvisTab.SETTINGS, 2),
            DashboardIndicator("5", "Gemini API", "$healthySlots/${enabledSlots.size} Ready", "Encrypted slots • automatic model switching", healthySlots > 0, JarvisTab.SETTINGS, 0),
            DashboardIndicator("6", "Master Intelligence", "${s.intelligenceMode.label} Mode", cur.lastDomainLabel, true, JarvisTab.AI_BRAIN),
            DashboardIndicator("7", "Live Internet Search", if (s.webSearchGrounding) "Keyless search ON" else "Keyless search OFF", if (s.webSearchGrounding && s.deepResearchEnabled) "Multi-Source Research Enabled" else "Standard Search", s.webSearchGrounding, JarvisTab.AI_BRAIN),
            DashboardIndicator("8", "Streaming Voice STT", voiceBench.selectedEngine.label, if (voiceBench.geminiLatencyMs > 0L) "Gemini ${voiceBench.geminiLatencyMs}ms" else voiceBench.reason, voiceBench.selectedEngine != StreamingVoiceEngineKind.LOCAL_KEYWORD_WAKE || !cur.internetValidated, JarvisTab.VOICE),
            DashboardIndicator("9", "Wake Engine (FGS)", if (s.wakeWordEnabled) "Enabled" else "Off", cur.bgServiceStatus, cur.bgServiceStatus.startsWith("Listening • Offline local wake"), JarvisTab.VOICE),
            DashboardIndicator("10", "Yes Boss Ack Latency", if (PreloadedAckPlayer.lastMeasuredAckMs > 0L) "${PreloadedAckPlayer.lastMeasuredAckMs}ms" else "Tap Test Ack", if (PreloadedAckPlayer.usingCachedLocalAudio) "Preloaded offline voice" else "Instant local tone", PreloadedAckPlayer.lastMeasuredAckMs in 1L..500L, JarvisTab.VOICE),
            DashboardIndicator("11", "Telugu Voice", if (hasGem) "Cloud configured" else "Android offline fallback", cur.ttsStatusNote, com.example.ai.MasterIntelligenceCore.snapshot.value.engines[com.example.ai.EngineId.VOICE]?.verifiedAtMs?.let { it > 0L } == true, JarvisTab.VOICE),
            DashboardIndicator("12", "Live Duplex Audio", if (liveConnected) "Connected" else "Standby", if (cur.liveDuplexState.isConnected) cur.liveDuplexState.activeModel else s.geminiLiveVoiceModel, liveConnected, JarvisTab.VOICE),
            DashboardIndicator("13", "Internet Health", cur.networkLabel, if (cur.internetValidated) "Ready for live research" else "Offline fallback mode", cur.internetValidated, JarvisTab.SETTINGS, 2),
            DashboardIndicator("14", "Battery Telemetry", "${cur.batteryPercent}%", if (cur.isCharging) "Charging now" else "Discharging", cur.batteryPercent > 20 || cur.isCharging, JarvisTab.CONTROL),
            DashboardIndicator("15", "Memory Available", "${cur.ramFreeMb} MB free", "Total ${cur.ramTotalMb} MB RAM", cur.ramFreeMb > 350L, JarvisTab.SETTINGS, 3),
            DashboardIndicator("16", "Accessibility Control", if (cur.accessibilityConnected) "Connected" else "Disabled", "Cross-app taps & screen vision", cur.accessibilityConnected, JarvisTab.CONTROL),
            DashboardIndicator("17", "Smart Notifications", if (cur.notificationListenerConnected) "${cur.unreadNotifCount} captured" else if (cur.notificationAccessGranted) "Disconnected" else "Permission Needed", if (cur.notificationListenerConnected) "Reader connected" else if (cur.notificationAccessGranted) "Reconnect notification access" else "Tap to grant listener", cur.notificationListenerConnected, JarvisTab.CONTROL),
            DashboardIndicator("18", "Scheduled Automation", "$armedSchedules armed", "${cur.routines.size} saved routines", cur.routines.isNotEmpty(), JarvisTab.CONTROL),
            DashboardIndicator("19", "Permissions Health", "$permsReadyCount/5 Ready", if (cur.micPermGranted) "Mic granted" else "Mic permission needed", cur.micPermGranted && cur.notifPermGranted, JarvisTab.SETTINGS, 4),
            DashboardIndicator("20", "Self-Upgrade Build", BuildConfig.VERSION_NAME, cur.availableRelease?.let { if (it.isNewerThanInstalled) "Update ${it.tagName} ready" else "Signed v${BuildConfig.VERSION_CODE}" } ?: "Build #${BuildConfig.VERSION_CODE}", true, JarvisTab.SETTINGS, 6)
        )

        _uiState.update {
            it.copy(
                catalogStatuses = catalog,
                voiceBenchmark = voiceBench,
                measuredAckLatencyMs = PreloadedAckPlayer.lastMeasuredAckMs,
                ackUsingLocalCache = PreloadedAckPlayer.usingCachedLocalAudio,
                indicators = indicators
            )
        }
    }

    override fun onCleared() {
        activeQueryJob?.cancel()
        metricsJob?.cancel()
        listOf<() -> Unit>({ voiceInputController.release() }, { ttsController.release() },
            { geminiLiveEngine.release() }, { slotManager.close() }, { preferences.close() }, { database.close() })
            .forEach { cleanup ->
                runCatching { cleanup() }.onFailure { com.example.security.CrashRecoveryHandler.reportEngineFailure("Lifecycle cleanup", it) }
            }
        super.onCleared()
    }
}
