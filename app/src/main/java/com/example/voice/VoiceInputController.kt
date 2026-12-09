package com.example.voice

import android.Manifest
import android.app.KeyguardManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.control.AgentHudBus
import com.example.security.CrashRecoveryHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class VoiceInputState(
    val isListening: Boolean = false,
    val partialTranscript: String = "",
    val audioAmplitude: Float = 0f,
    val lastErrorCode: Int = 0,
    val errorMessage: String? = null,
    val activeLocale: String = "te-IN",
    val activeEngine: String = "Standby",
    val diagnosticsNote: String = "Ready"
)

/** Gemini command capture and exclusive microphone ownership. */
class VoiceInputController(
    private val context: Context,
    private val owner: String = "manual",
    private val geminiKeyProvider: () -> String = { "" },
    private val cloudConsentProvider: () -> Boolean = { false },
    private val lockedSessionAllowed: () -> Boolean = { false },
    // True only while an already-authorized foreground turn is finishing after a lock.
    private val lockContinuityAllowed: () -> Boolean = { false },
    private val localConsentProvider: () -> Boolean = { false },
    private val onFinalTranscript: (String) -> Unit
) {
    private val appContext = context.applicationContext
    private var diagnosticChain = ""
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate +
        com.example.security.CrashRecoveryHandler.engineExceptionHandler("Voice recognition") { error -> main.post { if (!released) finishError(8, "Voice engine failed — see Diagnostics") } })

    private var cloudClient: CloudTranscribeClient? = null
    private val tried = mutableSetOf<StreamingVoiceEngineKind>()
    private val excludedSttModels = mutableSetOf<String>()
    private var setupRetryUsed = false
    private var micBusyRetryUsed = false
    private var micWaitDeadlineMs = 0L
    private var cloudCollectorJob: Job? = null
    private var offlineJob: Job? = null

    @Volatile
    private var released = false
    @Volatile private var generation = 0L
    private var language = "auto"
    private var lastLocale = AutoLanguageSession.DEFAULT_AUTO_LOCALE
    private var sessionTimeoutMs = 45_000L
    private var sessionDeadlineMs = 0L
    private fun remainingSessionMs() = VoiceSessionDeadlinePolicy.remaining(sessionDeadlineMs, SystemClock.elapsedRealtime())
    private var startedAtMs = 0L
    @Volatile var lastSpeechEndedAtMs = 0L
        private set

    private val _state = MutableStateFlow(VoiceInputState())
    val state: StateFlow<VoiceInputState> = _state.asStateFlow()

    fun startListening(languageTag: String = "auto", preferOffline: Boolean = false, timeoutMs: Long = 45_000L) {
        main.post {
            if (released || (owner == "foreground-main" && !AgentHudBus.isAppInForeground.value && !continuityActive())) return@post
            stopInternal()
            _state.value = VoiceInputState()
            diagnosticChain = java.util.UUID.randomUUID().toString()
            lastSpeechEndedAtMs = 0L
            language = VoiceSpeechPolicy.mode(languageTag)
            tried.clear()
            excludedSttModels.clear()
            setupRetryUsed = false
            micBusyRetryUsed = false
            micWaitDeadlineMs = 0L
            sessionTimeoutMs = timeoutMs.coerceIn(5_000L, 60_000L)
            startedAtMs = SystemClock.elapsedRealtime()
            sessionDeadlineMs = startedAtMs + sessionTimeoutMs

            if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                _state.value = VoiceInputState(
                    errorMessage = "Allow microphone permission first",
                    diagnosticsNote = "Permission denied"
                )
                return@post
            }

            // Every model/mic handoff shares this deadline. Stop even when a provider
            // never emits another state; late callbacks cannot revive this session.
            val deadline = sessionDeadlineMs
            main.postDelayed({
                if (!released && sessionDeadlineMs == deadline && remainingSessionMs() == 0L)
                    finishError(6, "Speech session timed out")
            }, remainingSessionMs())

            // Prevent wake reacquisition while command capture awaits its lease.
            AgentHudBus.setMainMicBusy(true, this)
            if (owner != "background-capture") {
                com.example.omega.OnlineBackgroundVoiceService.yieldToForeground(appContext)
            }

            if (preferOffline || (owner == "foreground-main" && !hasValidatedInternet())) {
                when {
                    !localCaptureAllowed() -> finishError(8, "Offline commands require an authorized unlocked session and microphone permission")
                    language == "te-IN" -> finishError(12, "Offline Telugu recognition unavailable; type a local command or reconnect")
                    else -> startOfflineCommands()
                }
            } else tryNextCloudEngine()
        }
    }

    private fun localCaptureAllowed(): Boolean =
        !released && ((owner == "foreground-main" && AgentHudBus.isAppInForeground.value) ||
            (owner == "background-capture" && !AgentHudBus.isAppInForeground.value)) &&
            runCatching { localConsentProvider() }.getOrDefault(false) &&
            !runCatching { appContext.getSystemService(KeyguardManager::class.java).isDeviceLocked ||
                !appContext.getSystemService(PowerManager::class.java).isInteractive }.getOrDefault(true) &&
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /** Restricted English commands using the already installed wake model.
     * A background session additionally requires the service's explicit local policy.
     * No cloud upload, Android recognizer or parallel microphone capture.
     */
    @android.annotation.SuppressLint("MissingPermission")
    private fun startOfflineCommands() {
        val token = ++generation
        val deadline = sessionDeadlineMs
        val leaseOwner = Any()
        _state.value = VoiceInputState(isListening = true, activeEngine = "Offline Vosk commands",
            diagnosticsNote = "English only: torch on/off, volume up/down, battery level")
        offlineJob = scope.launch {
            val result = try {
                kotlinx.coroutines.withContext(Dispatchers.IO) {
                    fun allowed() = token == generation && localCaptureAllowed() &&
                        VoiceSessionDeadlinePolicy.remaining(deadline, SystemClock.elapsedRealtime()) > 0L
                    val modelDir = java.io.File(appContext.noBackupFilesDir, "vosk-wake-en-us-0.15")
                    check(java.io.File(modelDir, ".complete").isFile) { "Offline model is not initialized" }
                    val waitUntil = minOf(deadline, SystemClock.elapsedRealtime() + 1500L)
                    while (allowed() && VoiceMic.lease.isBusy() && SystemClock.elapsedRealtime() < waitUntil)
                        kotlinx.coroutines.delay(50L)
                    check(allowed() && VoiceMic.lease.acquire(leaseOwner, "Offline command ($owner)")) { "Microphone unavailable" }
                    try {
                        val model = org.vosk.Model(modelDir.absolutePath)
                        try {
                            val grammar = org.json.JSONArray(VoiceSessionDeadlinePolicy.offlineCommands + "[unk]").toString()
                            val recognizer = org.vosk.Recognizer(model, 16000f, grammar)
                            try {
                                recognizer.setWords(true)
                                check(allowed())
                                val minimum = android.media.AudioRecord.getMinBufferSize(16000,
                                    android.media.AudioFormat.CHANNEL_IN_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT)
                                check(minimum > 0)
                                val recorder = android.media.AudioRecord(android.media.MediaRecorder.AudioSource.VOICE_RECOGNITION,
                                    16000, android.media.AudioFormat.CHANNEL_IN_MONO,
                                    android.media.AudioFormat.ENCODING_PCM_16BIT, maxOf(minimum, 6400))
                                try {
                                    check(recorder.state == android.media.AudioRecord.STATE_INITIALIZED)
                                    check(allowed())
                                    recorder.startRecording()
                                    check(recorder.recordingState == android.media.AudioRecord.RECORDSTATE_RECORDING)
                                    val frame = ShortArray(1600)
                                    var heard: String? = null
                                    while (allowed() && heard == null) {
                                        kotlinx.coroutines.currentCoroutineContext().ensureActive()
                                        val n = recorder.read(frame, 0, frame.size, android.media.AudioRecord.READ_NON_BLOCKING)
                                        check(n >= 0)
                                        if (n > 0 && recognizer.acceptWaveForm(frame, n)) {
                                            heard = VoiceSessionDeadlinePolicy.confirmOfflineCommand(org.json.JSONObject(recognizer.result))
                                        }
                                        kotlinx.coroutines.delay(15L)
                                    }
                                    heard
                                } finally {
                                    runCatching { recorder.stop() }
                                    recorder.release()
                                }
                            } finally { recognizer.close() }
                        } finally { model.close() }
                    } finally { VoiceMic.lease.release(leaseOwner) }
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { null }
            if (token != generation || released) return@launch
            if (result == null || !localCaptureAllowed() || remainingSessionMs() == 0L) {
                finishError(7, "No verified offline English command; type the command or reconnect")
            } else {
                // Clear this job first so stopInternal cannot cancel its own final callback.
                offlineJob = null
                stopInternal()
                lastSpeechEndedAtMs = SystemClock.elapsedRealtime()
                _state.value = VoiceInputState(partialTranscript = result, activeLocale = "en-IN",
                    activeEngine = "Offline Vosk commands", diagnosticsNote = "Captured local command")
                onFinalTranscript(result)
            }
        }
    }

    private fun cloudBlockReason(): String? = when {
        released -> "Cloud audio stopped — session released"
        owner == "foreground-main" && !AgentHudBus.isAppInForeground.value && !continuityActive() ->
            "Cloud audio stopped — foreground capture no longer active"
        !cloudConsentProvider() -> "Cloud audio stopped — microphone privacy or cloud consent disabled"
        privacyRestricted() -> "Cloud audio stopped — screen off or device locked"
        !hasValidatedInternet() -> "Cloud audio stopped — validated internet unavailable"
        else -> null
    }

    private fun cloudAllowed() = cloudBlockReason() == null

    private fun tryNextCloudEngine() {
        if (remainingSessionMs() == 0L) { finishError(6, "Speech session timed out"); return }
        val blocked = cloudBlockReason()
        if (blocked != null) {
            finishError(8, blocked)
            return
        }
        // Never seize another capture owner's lease. Wait briefly for the prior
        // Live/Vosk/foreground session to release, within the original deadline.
        if (VoiceMic.lease.isBusy()) {
            val now = SystemClock.elapsedRealtime()
            if (micWaitDeadlineMs == 0L) micWaitDeadlineMs = minOf(sessionDeadlineMs, now + 1_500L)
            if (now >= micWaitDeadlineMs) {
                val label = VoiceMic.lease.ownership()?.label ?: "released"
                finishError(8, "Microphone busy — handoff deadline exceeded ($label)")
                return
            }
            val token = generation
            _state.value = VoiceInputState(isListening = true, diagnosticsNote = "Waiting for microphone handoff")
            main.postDelayed({
                if (!released && generation == token) tryNextCloudEngine()
            }, 50L)
            return
        }
        micWaitDeadlineMs = 0L
        val engine = VoiceEngineSelector.selectBest(true, false, true,
            geminiKeyProvider().isNotBlank() && StreamingVoiceEngineKind.GEMINI_TRANSCRIBE_LIVE !in tried).selectedEngine
        if (engine == StreamingVoiceEngineKind.LOCAL_KEYWORD_WAKE) {
            finishError(12, if (tried.isEmpty()) "No configured online speech engine available" else "Configured speech engines exhausted — see diagnostics"); return
        }
        tried += engine
        startedAtMs = SystemClock.elapsedRealtime()
        startCloudStreaming(engine)
    }

    private fun startCloudStreaming(engine: StreamingVoiceEngineKind) {
        val token = ++generation
        val finalTranscript: (String) -> Unit = { transcript ->
            main.post {
                if (token != generation || released) return@post
                if (!VoiceSessionDeadlinePolicy.acceptFinal(token, generation, sessionDeadlineMs, SystemClock.elapsedRealtime())) {
                    finishError(6, "Speech session timed out")
                    return@post
                }
                if (!cloudAllowed()) return@post
                val recognized = AutoLanguageSession.recordRecognizedText(transcript)
                val locale = VoiceSpeechPolicy.responseLocale(transcript, language, recognized)
                lastLocale = locale
                val latency = (SystemClock.elapsedRealtime() - startedAtMs).coerceAtLeast(1L)
                com.example.ai.MasterIntelligenceCore.recordSuccess(
                    com.example.ai.EngineId.SPEECH_RECOGNITION,
                    latency,
                    "${engine.label} ($locale • ${latency}ms)"
                )
                stopInternal()
                _state.value = VoiceInputState(partialTranscript = transcript, activeLocale = locale, activeEngine = engine.label, diagnosticsNote = "Captured")
                if (lastSpeechEndedAtMs == 0L) lastSpeechEndedAtMs = SystemClock.elapsedRealtime()
                com.example.ai.MasterIntelligenceCore.recordVerified(com.example.ai.EngineId.SPEECH_RECOGNITION)
                onFinalTranscript(transcript)
            }
        }
        val client = CloudTranscribeClient(engine, geminiKeyProvider(), ::cloudAllowed,
            excludedModels = excludedSttModels.toSet(), onFinal = finalTranscript)
        cloudClient = client
        val states = client.state
        var connectionSampleRecorded = false
        cloudCollectorJob = scope.launch {
            states.collect { st ->
                if (token != generation || released) return@collect
                if (remainingSessionMs() == 0L) { finishError(6, "Speech session timed out"); return@collect }
                if (st.error != null) {
                    CrashRecoveryHandler.recordProviderFailure(diagnosticChain, engine.label, st.error)
                    ++generation
                    cloudClient?.release(); cloudClient = null
                    cloudCollectorJob?.cancel(); cloudCollectorJob = null
                    val blocked = cloudBlockReason()
                    if (blocked != null || st.error.startsWith("Cloud audio stopped") || st.error.startsWith("Cloud audio not permitted")) finishError(8, blocked ?: st.error)
                    else if (VoiceSessionDeadlinePolicy.providerRejectedSpeech(st.error)) finishError(8, st.error)
                    else if (st.error == "Microphone busy" && !micBusyRetryUsed && remainingSessionMs() > 1_500L) {
                        micBusyRetryUsed = true
                        tried.remove(engine)
                        val retryToken = generation
                        _state.value = VoiceInputState(isListening = true, diagnosticsNote = "Recovering microphone handoff")
                        main.postDelayed({
                            if (!released && generation == retryToken) tryNextCloudEngine()
                        }, 50L)
                    }
                    else if (st.error == "Microphone busy") finishError(8, "Microphone busy — handoff retry exhausted")
                    else if (st.error.startsWith("No speech detected") || st.error.contains("microphone capture silenced")) finishError(7, st.error)
                    else if (VoiceSessionDeadlinePolicy.setupFallbackAllowed(st.error, st.measuredConnectLatencyMs,
                        st.partialTranscript, client.attemptedModel, remainingSessionMs(), setupRetryUsed) ||
                        VoiceSessionDeadlinePolicy.finalRecaptureAllowed(st.error, client.attemptedModel, remainingSessionMs(), setupRetryUsed)) {
                        // The previous recorder/socket is closed. Recapture once using a different verified
                        // model; never replay a partial transcript or extend the original deadline.
                        setupRetryUsed = true
                        excludedSttModels.add(client.attemptedModel)
                        tried.remove(engine)
                        _state.value = VoiceInputState(isListening = true, diagnosticsNote = "Recovering speech capture — please repeat your command")
                        tryNextCloudEngine()
                    }
                    else if (st.error.contains("timed out", ignoreCase = true)) finishError(6, st.error)
                    else tryNextCloudEngine()
                } else {
                    if (!connectionSampleRecorded && st.measuredConnectLatencyMs > 0L) {
                        connectionSampleRecorded = true
                        VoiceEngineSelector.recordLatency(engine, st.measuredConnectLatencyMs)
                    }
                    _state.value = VoiceInputState(isListening = st.isListening, partialTranscript = st.partialTranscript,
                        audioAmplitude = st.amplitude, activeLocale = lastLocale, activeEngine = engine.label, diagnosticsNote = st.diagnosticsNote)
                }
            }
        }
        client.start(language, remainingSessionMs(), backgroundCommand = owner == "background-capture")
    }

    private fun hasValidatedInternet(): Boolean {
        val cm = appContext.getSystemService(ConnectivityManager::class.java) ?: return false
        val network = cm.activeNetwork ?: return false
        return cm.getNetworkCapabilities(network)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    }

    private fun privacyRestricted(): Boolean {
        val km = runCatching { appContext.getSystemService(KeyguardManager::class.java).isDeviceLocked }.getOrDefault(true)
        val pm = runCatching { !appContext.getSystemService(PowerManager::class.java).isInteractive }.getOrDefault(true)
        return (km || pm) && !continuityActive() &&
            !(owner == "background-capture" && runCatching { lockedSessionAllowed() }.getOrDefault(false))
    }

    private fun continuityActive(): Boolean =
        runCatching { lockContinuityAllowed() }.getOrDefault(false)

    private fun finishError(code: Int, message: String) {
        CrashRecoveryHandler.recordProviderFailure(diagnosticChain, "Online STT", "$message (recognizer code $code)")
        com.example.ai.MasterIntelligenceCore.recordFailure(com.example.ai.EngineId.SPEECH_RECOGNITION, message)
        stopInternal()
        _state.value = VoiceInputState(
            lastErrorCode = code,
            errorMessage = message,
            activeEngine = "Stopped",
            diagnosticsNote = message
        )
    }

    fun stopListening() {
        if (Looper.myLooper() == Looper.getMainLooper()) stopInternal()
        else main.post { stopInternal() }
    }

    fun release() {
        released = true
        stopListening()
        scope.cancel()
    }

    private fun stopInternal() {
        ++generation
        main.removeCallbacksAndMessages(null)
        offlineJob?.cancel()
        offlineJob = null
        cloudCollectorJob?.cancel()
        cloudCollectorJob = null
        cloudClient?.release()
        cloudClient = null
        VoiceMic.lease.release(this)
        AgentHudBus.setMainMicBusy(false, this)
        _state.value = VoiceInputState()
        micWaitDeadlineMs = 0L
        sessionDeadlineMs = 0L
    }


}
