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
import kotlinx.coroutines.delay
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
    private val sarvamKeyProvider: () -> String = { "" },
    private val geminiKeyProvider: () -> String = { "" },
    private val cloudConsentProvider: () -> Boolean = { false },
    private val onSarvamRejected: (String, Int) -> Unit = { _, _ -> },
    private val onFinalTranscript: (String) -> Unit
) {
    private val appContext = context.applicationContext
    private var diagnosticChain = ""
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate +
        com.example.security.CrashRecoveryHandler.engineExceptionHandler("Voice recognition") { error -> main.post { if (!released) finishError(8, "Voice engine failed — see Diagnostics") } })

    private var cloudClient: CloudTranscribeClient? = null
    private var sarvamClient: SarvamRealtimeSttClient? = null
    private var engineDeadlineJob: Job? = null
    private val tried = mutableSetOf<StreamingVoiceEngineKind>()
    private var cloudCollectorJob: Job? = null

    @Volatile
    private var released = false
    private var generation = 0L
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
            if (released || (owner == "foreground-main" && !AgentHudBus.isAppInForeground.value)) return@post
            stopInternal()
            _state.value = VoiceInputState()
            diagnosticChain = java.util.UUID.randomUUID().toString()
            lastSpeechEndedAtMs = 0L
            language = VoiceSpeechPolicy.mode(languageTag)
            if (preferOffline) { finishError(12, "Offline speech engine removed; enable online recognition"); return@post }
            tried.clear()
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

            if (owner != "background-capture") {
                com.example.omega.OnlineBackgroundVoiceService.yieldToForeground(appContext)
            }

            tryNextCloudEngine()
        }
    }

    private fun cloudBlockReason(): String? = when {
        released -> "Cloud audio stopped — session released"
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
        val engine = VoiceEngineSelector.selectBest(true, false, true,
            sarvamKeyProvider().isNotBlank() && StreamingVoiceEngineKind.SARVAM_SAARAS_V4 !in tried,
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
                if (token != generation || !cloudAllowed()) return@post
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
        val states: StateFlow<StreamSttState>
        val start: () -> Unit
        val sarvamSessionKey = if (engine == StreamingVoiceEngineKind.SARVAM_SAARAS_V4) sarvamKeyProvider() else ""
        if (engine == StreamingVoiceEngineKind.SARVAM_SAARAS_V4) {
            val client = SarvamRealtimeSttClient(context = appContext, apiKeyProvider = { sarvamSessionKey },
                captureAllowed = ::cloudAllowed, diagnosticChainId = { diagnosticChain },
                captureBlockReason = ::cloudBlockReason, onFinalTranscript = finalTranscript)
            sarvamClient = client
            states = client.state
            start = { client.start(language) }
        } else {
            val client = CloudTranscribeClient(engine, geminiKeyProvider(), ::cloudAllowed, onFinal = finalTranscript)
            cloudClient = client
            states = client.state
            start = { client.start(language, remainingSessionMs()) }
        }
        cloudCollectorJob = scope.launch {
            states.collect { st ->
                if (token != generation || released) return@collect
                if (st.error != null) {
                    CrashRecoveryHandler.recordProviderFailure(diagnosticChain, engine.label, st.error)
                    if (sarvamSessionKey.isNotBlank()) {
                        listOf(401, 403, 429).firstOrNull { st.error.contains("HTTP $it", true) }
                            ?.let { onSarvamRejected(sarvamSessionKey, it) }
                    }
                    ++generation
                    engineDeadlineJob?.cancel(); engineDeadlineJob = null
                    cloudClient?.release(); cloudClient = null
                    sarvamClient?.release(); sarvamClient = null
                    cloudCollectorJob?.cancel(); cloudCollectorJob = null
                    val blocked = cloudBlockReason()
                    if (blocked != null || st.error.startsWith("Cloud audio stopped") || st.error.startsWith("Cloud audio not permitted")) finishError(8, blocked ?: st.error)
                    else if (st.error.startsWith("No speech detected") || st.error.contains("microphone capture silenced")) finishError(7, st.error)
                    else tryNextCloudEngine()
                } else {
                    if (st.measuredConnectLatencyMs > 0L) VoiceEngineSelector.recordLatency(engine, st.measuredConnectLatencyMs)
                    _state.value = VoiceInputState(isListening = st.isListening, partialTranscript = st.partialTranscript,
                        audioAmplitude = st.amplitude, activeLocale = lastLocale, activeEngine = engine.label, diagnosticsNote = st.diagnosticsNote)
                }
            }
        }
        if (engine == StreamingVoiceEngineKind.SARVAM_SAARAS_V4) {
            val remaining = remainingSessionMs()
            val fallbackAvailable = geminiKeyProvider().isNotBlank() && StreamingVoiceEngineKind.GEMINI_TRANSCRIBE_LIVE !in tried
            engineDeadlineJob = scope.launch {
                // Preserve an actual setup and utterance budget for the secondary recognizer.
                val reserve = minOf(12_000L, remaining / 2)
                delay(if (fallbackAvailable && reserve >= 5_000L) remaining - reserve else remaining)
                if (token == generation && !released) {
                    if (_state.value.partialTranscript.isBlank() && fallbackAvailable && remainingSessionMs() >= 5_000L) {
                        cloudCollectorJob?.cancel(); cloudCollectorJob = null
                        sarvamClient?.release(); sarvamClient = null
                        engineDeadlineJob = null
                        tryNextCloudEngine()
                    } else {
                        delay(remainingSessionMs())
                        if (token == generation && !released) finishError(6, "Speech session timed out")
                    }
                }
            }
        }
        start()
    }

    private fun hasValidatedInternet(): Boolean {
        val cm = appContext.getSystemService(ConnectivityManager::class.java) ?: return false
        val network = cm.activeNetwork ?: return false
        return cm.getNetworkCapabilities(network)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    }

    private fun privacyRestricted(): Boolean {
        val km = runCatching { appContext.getSystemService(KeyguardManager::class.java).isDeviceLocked }.getOrDefault(false)
        val pm = runCatching { !appContext.getSystemService(PowerManager::class.java).isInteractive }.getOrDefault(false)
        return km || pm
    }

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
        cloudCollectorJob?.cancel()
        cloudCollectorJob = null
        cloudClient?.release()
        cloudClient = null
        sarvamClient?.release()
        sarvamClient = null
        engineDeadlineJob?.cancel()
        engineDeadlineJob = null
        VoiceMic.lease.release(this)
        AgentHudBus.setMainMicBusy(false, this)
        _state.value = _state.value.copy(isListening = false, audioAmplitude = 0f)
    }


}
