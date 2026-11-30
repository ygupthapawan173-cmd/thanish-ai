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

/**
 * V110 Streaming + Fallback Speech Input Controller (Sections 6, 7, 8):
 * - Selects best streaming engine via `VoiceEngineSelector`:
 *   1. `Sarvam Saaras V4` (`wss://api.sarvam.ai/speech-to-text-realtime/ws`) with Telugu+English codemix,
 *      Kotlin acoustic VAD, AEC, Noise Suppression, AGC & mic stall recovery when Sarvam key + consent + network exist.
 *   2. Online-only failover between configured cloud providers; no Android speech recognizer fallback.
 * - Guarantees exclusive single-mic ownership via `VoiceMic.lease`.
 */
class VoiceInputController(
    private val context: Context,
    private val owner: String = "manual",
    private val sarvamKeyProvider: () -> String = { "" },
    private val geminiKeyProvider: () -> String = { "" },
    private val cloudConsentProvider: () -> Boolean = { false },
    private val openAiKeyProvider: () -> String = { "" },
    private val onFinalTranscript: (String) -> Unit
) {
    private val appContext = context.applicationContext
    private var diagnosticChain = ""
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate +
        com.example.security.CrashRecoveryHandler.engineExceptionHandler("Voice recognition") { error -> main.post { if (!released) finishError(8, "Voice engine failed — see Diagnostics") } })

    private var sarvamClient: SarvamRealtimeSttClient? = null
    private var cloudClient: CloudTranscribeClient? = null
    private val tried = mutableSetOf<StreamingVoiceEngineKind>()
    private var sarvamCollectorJob: Job? = null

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
            language = languageTag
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
            geminiKeyProvider().isNotBlank() && StreamingVoiceEngineKind.GEMINI_TRANSCRIBE_LIVE !in tried,
            openAiKeyProvider().isNotBlank() && StreamingVoiceEngineKind.OPENAI_LIVE_TRANSCRIBE !in tried).selectedEngine
        if (engine == StreamingVoiceEngineKind.LOCAL_KEYWORD_WAKE) {
            finishError(12, if (tried.isEmpty()) "No configured online speech engine available" else "Configured speech engines exhausted — see diagnostics"); return
        }
        tried += engine
        startedAtMs = SystemClock.elapsedRealtime()
        if (engine == StreamingVoiceEngineKind.SARVAM_SAARAS_V4) startSarvamStreaming(language)
        else startCloudStreaming(engine)
    }

    private fun startCloudStreaming(engine: StreamingVoiceEngineKind) {
        val token = ++generation
        val key = if (engine == StreamingVoiceEngineKind.GEMINI_TRANSCRIBE_LIVE) geminiKeyProvider() else openAiKeyProvider()
        val client = CloudTranscribeClient(engine, key, ::cloudAllowed) { transcript ->
            main.post {
                if (token != generation || !cloudAllowed()) return@post
                val locale = AutoLanguageSession.recordRecognizedText(transcript)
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
        cloudClient = client
        sarvamCollectorJob = scope.launch {
            client.state.collect { st ->
                if (token != generation || released) return@collect
                if (st.error != null) {
                    CrashRecoveryHandler.recordProviderFailure(diagnosticChain, engine.label, st.error)
                    cloudClient?.release(); cloudClient = null
                    sarvamCollectorJob?.cancel(); sarvamCollectorJob = null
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
        client.start(language, remainingSessionMs())
    }

    private fun startSarvamStreaming(languageTag: String) {
        val token = ++generation
        val stt = SarvamRealtimeSttClient(
            context = appContext,
            apiKeyProvider = sarvamKeyProvider,
            wakeMode = false,
            captureAllowed = ::cloudAllowed,
            captureBlockReason = ::cloudBlockReason,
            diagnosticChainId = { diagnosticChain },
            onFinalTranscript = { transcript ->
                if (token != generation || released || !cloudAllowed()) return@SarvamRealtimeSttClient
                val elapsed = (SystemClock.elapsedRealtime() - startedAtMs).coerceAtLeast(1L)
                com.example.ai.MasterIntelligenceCore.recordVerified(com.example.ai.EngineId.SPEECH_RECOGNITION)
                val resolvedLocale = AutoLanguageSession.recordRecognizedText(transcript)
                lastLocale = resolvedLocale
                stopInternal()
                _state.value = VoiceInputState(
                    isListening = false,
                    partialTranscript = transcript,
                    activeLocale = resolvedLocale,
                    activeEngine = "Sarvam Saaras V4",
                    diagnosticsNote = "Saaras V4 captured (${elapsed}ms)"
                )
                if (lastSpeechEndedAtMs == 0L) lastSpeechEndedAtMs = SystemClock.elapsedRealtime()
                onFinalTranscript(transcript)
            }
        )
        sarvamClient = stt
        sarvamCollectorJob = scope.launch {
            stt.state.collect { s ->
                if (token != generation || released) return@collect
                if (s.measuredConnectLatencyMs > 0L) {
                    VoiceEngineSelector.recordLatency(StreamingVoiceEngineKind.SARVAM_SAARAS_V4, s.measuredConnectLatencyMs)
                }
                if (s.error != null) {
                    CrashRecoveryHandler.recordProviderFailure(diagnosticChain, "Sarvam STT", s.error)
                    Log.w("OmegaVoice", "Saaras V4 fallback -> next online engine (${s.error})")
                    sarvamClient?.release()
                    sarvamClient = null
                    sarvamCollectorJob?.cancel(); sarvamCollectorJob = null
                    val blocked = cloudBlockReason()
                    if (blocked != null || s.error.startsWith("Cloud audio stopped") || s.error.startsWith("Cloud audio not permitted")) finishError(8, blocked ?: s.error)
                    else if (s.error.startsWith("No speech detected") || s.error.contains("microphone capture silenced")) finishError(7, s.error)
                    else tryNextCloudEngine()
                } else {
                    _state.value = VoiceInputState(
                        isListening = s.isListening,
                        partialTranscript = s.partialTranscript,
                        audioAmplitude = s.amplitude,
                        activeLocale = AutoLanguageSession.resolveEffectiveLocale(languageTag, lastLocale),
                        activeEngine = s.engineName,
                        diagnosticsNote = s.diagnosticsNote
                    )
                }
            }
        }
        stt.start(languageTag)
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
        sarvamCollectorJob?.cancel()
        sarvamCollectorJob = null
        sarvamClient?.release()
        sarvamClient = null
        cloudClient?.release()
        cloudClient = null
        VoiceMic.lease.release(this)
        AgentHudBus.setMainMicBusy(false, this)
        _state.value = _state.value.copy(isListening = false, audioAmplitude = 0f)
    }


}
