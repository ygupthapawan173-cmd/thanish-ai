package com.example.voice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Base64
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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import kotlin.math.sqrt

data class StreamSttState(
    val isListening: Boolean = false,
    val partialTranscript: String = "",
    val amplitude: Float = 0f,
    val measuredConnectLatencyMs: Long = 0L,
    val engineName: String = "Sarvam Saaras V4",
    val diagnosticsNote: String = "Ready",
    val error: String? = null
)

/**
 * Real-Time Streaming STT & Online Wake Client for Sarvam Saaras V4 (Sections 6, 8, 9):
 * - Endpoint: `wss://api.sarvam.ai/speech-to-text-realtime/ws?model=saaras:v4&language_code=te-IN&mode=codemix`
 * - Integrates Silero VAD + AEC + Noise Suppression + AGC + Mic Stall Recovery
 * - Detects "Hey JARVIS" in partial & final transcripts for online wake priority
 */
class SarvamRealtimeSttClient(
    private val context: Context,
    private val apiKeyProvider: () -> String,
    private val wakeMode: Boolean = false,
    private val captureAllowed: () -> Boolean = { true },
    private val onWakeDetected: (inlineCommand: String) -> Unit = {},
    private val diagnosticChainId: () -> String = { "" },
    private val captureBlockReason: () -> String? = { null },
    private val onFinalTranscript: (String) -> Unit = {}
) {
    private val appContext = context.applicationContext
    private var diagnosticChain = ""
    private val httpClient = OkHttpClient.Builder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO +
        com.example.security.CrashRecoveryHandler.engineExceptionHandler("Sarvam STT") { error -> fail(sessionToken, "Capture coroutine failed", error) })
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var webSocket: WebSocket? = null
    @Volatile private var sessionToken = 0L
    private var captureJob: Job? = null
    private var watchdogJob: Job? = null
    private var audioRecord: AudioRecord? = null
    private var ns: NoiseSuppressor? = null
    private var agc: AutomaticGainControl? = null
    private var aec: AcousticEchoCanceler? = null
    private var vad: SileroLiveVad? = null
    private var connectTimeoutJob: Job? = null
    @Volatile private var lastSpeechAt = 0L
    @Volatile private var lastFrameAt = 0L
    @Volatile private var latestPartial = ""
    @Volatile private var startedAtMs = 0L
    @Volatile private var socketReady = false
    @Volatile private var peakPcmRms = 0.0

    private val _state = MutableStateFlow(StreamSttState())
    val state: StateFlow<StreamSttState> = _state.asStateFlow()

    @Synchronized
    fun start(languageTag: String = "auto") {
        stop()
        diagnosticChain = diagnosticChainId().ifBlank { java.util.UUID.randomUUID().toString() }
        if (!captureAllowed()) { _state.value = StreamSttState(error = captureBlockReason() ?: "Cloud audio not permitted"); return }
        val key = apiKeyProvider().trim()
        if (key.isBlank()) {
            _state.value = StreamSttState(error = "Sarvam API key required for Saaras V4 streaming")
            return
        }
        AgentHudBus.setMainMicBusy(!wakeMode, this)
        if (!VoiceMic.lease.acquire(this)) {
            if (!wakeMode) AgentHudBus.setMainMicBusy(false, this)
            _state.value = StreamSttState(error = "Microphone busy with another session")
            return
        }

        val token = ++sessionToken
        latestPartial = ""
        peakPcmRms = 0.0
        socketReady = false
        startedAtMs = SystemClock.elapsedRealtime()
        val lang = when (languageTag) { "en-IN" -> "en-IN"; "te-IN" -> "te-IN"; else -> "auto" }
        val mode = if (wakeMode) "transcribe" else "codemix"
        val url = "wss://api.sarvam.ai/speech-to-text-realtime/ws?model=saaras:v4&language_code=$lang&mode=$mode&sample_rate=16000&encoding=linear16&endpointing=vad"
        _state.value = StreamSttState(isListening = true, engineName = "Sarvam Saaras V4", diagnosticsNote = "Connecting Saaras V4...")

        val req = Request.Builder()
            .url(url)
            .header("Api-Subscription-Key", key)
            .build()

        webSocket = httpClient.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                synchronized(this@SarvamRealtimeSttClient) {
                if (token != sessionToken || this@SarvamRealtimeSttClient.webSocket !== webSocket) return
                CrashRecoveryHandler.recordHttpStatus("Sarvam STT", response.code)
                connectTimeoutJob?.cancel(); connectTimeoutJob = null
                if (!captureAllowed()) { fail(token, captureBlockReason() ?: "Cloud audio not permitted"); return }
                val connectMs = (SystemClock.elapsedRealtime() - startedAtMs).coerceAtLeast(1L)
                socketReady = true
                _state.value = _state.value.copy(measuredConnectLatencyMs = connectMs, diagnosticsNote = if (audioRecord?.recordingState == AudioRecord.RECORDSTATE_RECORDING) "Listening (Saaras V4 • ${connectMs}ms)" else "Starting microphone")
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String): Unit = synchronized(this@SarvamRealtimeSttClient) {
                if (token != sessionToken || this@SarvamRealtimeSttClient.webSocket !== webSocket) return@synchronized
                val json = try { JSONObject(text) } catch (e: Exception) {
                    fail(token, "Invalid Sarvam response", e)
                    return@synchronized
                }
                val event = json.optString("event")
                if (event == "error") {
                    val code = json.optString("code").take(40)
                    if (json.optBoolean("is_fatal", true)) fail(token, "Saaras V4 provider error: " + code)
                    else CrashRecoveryHandler.recordProviderFailure(diagnosticChain, "Sarvam STT", "Nonfatal provider event: " + code)
                    return@synchronized
                }
                val err = json.optString("error").ifBlank { json.optJSONObject("data")?.optString("error").orEmpty() }.ifBlank { if (json.optString("event") == "error") "Provider error" else "" }
                if (err.isNotBlank()) {
                    fail(token, "Saaras V4 provider error")
                    return@synchronized
                }
                val transcript = json.optString("transcript").ifBlank {
                    json.optJSONObject("data")?.optString("transcript").orEmpty()
                }.ifBlank {
                    json.optString("text").ifBlank { json.optJSONObject("data")?.optString("text").orEmpty() }
                }.trim()
                val data = json.optJSONObject("data")
                val explicitFinal = when {
                    json.has("is_final") && !json.isNull("is_final") -> json.optBoolean("is_final", false)
                    data?.has("is_final") == true && !data.isNull("is_final") -> data.optBoolean("is_final", false)
                    else -> null
                }
                val isFinal = when (event) {
                    "transcript.partial" -> false
                    "transcript.final" -> true
                    else -> HandsFreeWakePolicy.finalCommandTranscript(explicitFinal, json.optString("type").equals("transcript", true))
                }

                if (transcript.isNotBlank()) {
                    lastSpeechAt = SystemClock.elapsedRealtime()
                    latestPartial = transcript
                    _state.value = _state.value.copy(
                        partialTranscript = transcript,
                        diagnosticsNote = "Saaras V4 ($lang): listening"
                    )
                    if (wakeMode && isFinal && HandsFreeWakePolicy.matchesOnlineWake(transcript)) {
                        val inline = HandsFreeWakePolicy.stripWakePrefix(transcript)
                        deliver(token, inline, true)
                        return@synchronized
                    }
                    if (!wakeMode && isFinal) {
                        deliver(token, transcript, false)
                    }
                }
                Unit
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val code = response?.code ?: 0
                fail(token, "Saaras V4 failure${if (code > 0) " (HTTP $code)" else ""}: ${t.javaClass.simpleName}: ${t.message.orEmpty()}", t, code.takeIf { it > 0 })
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                synchronized(this@SarvamRealtimeSttClient) {
                    if (token != sessionToken) return
                    // A partial transcript is never a confirmed command after a lost connection.
                    fail(token, "Sarvam connection closed ($code)")
                }
            }
        })
        connectTimeoutJob = scope.launch { delay(8_000L); if (!socketReady) fail(token, "Sarvam connection timed out") }
        val ws = webSocket ?: return
        scope.launch {
            synchronized(this@SarvamRealtimeSttClient) {
                if (token != sessionToken || webSocket !== ws || !captureAllowed()) return@synchronized
                runCatching {
                    vad = SileroLiveVad.open(appContext)
                    startMicCapture(ws, token)
                }.onFailure { err -> fail(token, err.message ?: "Saaras V4 mic start failed", err) }
            }
        }
    }

    @Synchronized
    private fun deliver(token: Long, text: String, wake: Boolean) {
        if (token != sessionToken || !captureAllowed()) return
        stopInternal()
        _state.value = _state.value.copy(isListening = false, amplitude = 0f)
        val completedToken = sessionToken
        main.post {
            if (sessionToken != completedToken || !captureAllowed()) return@post
            if (wake) onWakeDetected(text) else onFinalTranscript(text)
        }
    }

    @SuppressLint("MissingPermission")
    private fun startMicCapture(ws: WebSocket, token: Long) {
        val rate = 16000
        val minimum = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        check(minimum > 0) { "Unsupported Sarvam 16 kHz mono PCM16 input: AudioRecord.getMinBufferSize=$minimum" }
        val min = minimum.coerceAtLeast(3200)
        val rec = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, min)
        audioRecord = rec
        check(rec.state == AudioRecord.STATE_INITIALIZED) { "AudioRecord failed to initialize" }

        val sid = rec.audioSessionId
        ns = runCatching { if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(sid)?.apply { enabled = true } else null }.getOrNull()
        agc = runCatching { if (AutomaticGainControl.isAvailable()) AutomaticGainControl.create(sid)?.apply { enabled = true } else null }.getOrNull()
        aec = runCatching { if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(sid)?.apply { enabled = true } else null }.getOrNull()

        rec.startRecording()
        check(rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "Microphone failed to record" }

        val now = SystemClock.elapsedRealtime()
        lastFrameAt = now
        lastSpeechAt = now
        _state.value = _state.value.copy(
            diagnosticsNote = if (socketReady) "Listening (Saaras V4)" else "Capturing • connecting"
        )

        watchdogJob = scope.launch {
            while (isActive && token == sessionToken && webSocket === ws) {
                delay(400L)
                if (!captureAllowed()) { fail(token, captureBlockReason() ?: "Cloud audio stopped — capture permission changed"); break }
                val cur = SystemClock.elapsedRealtime()
                if (cur - lastFrameAt > 3_500L) {
                    fail(token, "Microphone stall detected")
                    break
                }
                if (!wakeMode && cur - lastSpeechAt > 3_200L && latestPartial.isNotBlank()) {
                    fail(token, "No final command transcript — retry recognition")
                    break
                }
                if (!wakeMode && socketReady && cur - lastSpeechAt > 12_000L && latestPartial.isBlank()) {
                    fail(token, "No speech detected (peak PCM RMS " + peakPcmRms.toInt() + ")")
                    break
                }
            }
        }

        captureJob = scope.launch {
            val buf = ByteArray(1024)
            var empty = 0
            var floor = 60.0
            var silencedSince = 0L
            var lastSilenceCheck = 0L
            val pending = PreconnectPcmBuffer(rate * 2 * AudioCapturePolicy.PRECONNECT_SECONDS)
            fun sendPcm(pcm: ByteArray, count: Int): Boolean {
                if (token != sessionToken || !captureAllowed()) return false
                val chunkMsg = JSONObject().put("event", "audio_input").put("audio", Base64.encodeToString(pcm, 0, count, Base64.NO_WRAP))
                return ws.queueSize() <= 256 * 1024L && ws.send(chunkMsg.toString())
            }
            while (isActive && token == sessionToken && webSocket === ws) {
                val read = try { rec.read(buf, 0, buf.size) } catch (e: Exception) {
                    fail(token, "Sarvam microphone read failed", e)
                    break
                }
                if (token != sessionToken) break
                if (AudioCapturePolicy.validPcmRead(read, buf.size)) {
                    empty = 0
                    lastFrameAt = SystemClock.elapsedRealtime()
                    var sum = 0.0
                    var i = 0
                    while (i < read - 1) {
                        val s = ((buf[i + 1].toInt() shl 8) or (buf[i].toInt() and 255)).toShort()
                        sum += s * s
                        i += 2
                    }
                    val rms = sqrt(sum / (read / 2.0)).toFloat()
                    peakPcmRms = maxOf(peakPcmRms, rms.toDouble())
                    if (android.os.Build.VERSION.SDK_INT >= 29 && lastFrameAt - lastSilenceCheck >= 500L) {
                        lastSilenceCheck = lastFrameAt
                        val silenced = runCatching { rec.activeRecordingConfiguration?.isClientSilenced == true }.getOrDefault(false)
                        if (silenced) {
                            if (silencedSince == 0L) silencedSince = lastFrameAt
                            if (lastFrameAt - silencedSince >= 1_500L) { fail(token, "Android microphone capture silenced"); break }
                        } else silencedSince = 0L
                    }
                    val speechVad = synchronized(this@SarvamRealtimeSttClient) {
                        if (token != sessionToken) return@launch
                        vad?.update(buf, read) == true || AudioCapturePolicy.speechEnergy(rms.toDouble(), floor)
                    }
                    if (speechVad) lastSpeechAt = SystemClock.elapsedRealtime() else floor = AudioCapturePolicy.nextNoiseFloor(rms.toDouble(), floor)
                    _state.value = _state.value.copy(amplitude = (rms / 2800f).coerceIn(0f, 1f))

                    // Preserve the PCM timeline: server-side VAD needs silence as well as speech.
                    // Cloud capture is enabled only by the caller after explicit consent.
                    if (!captureAllowed()) { fail(token, captureBlockReason() ?: "Cloud audio stopped — capture permission changed"); break }
                    if (!wakeMode) AudioSpectrumBus.feed(buf, read, rate, false)
                    if (!socketReady) { pending.offer(buf, read); continue }
                    if (!pending.drain { sendPcm(it, it.size) } || !sendPcm(buf, read)) {
                        fail(token, "Audio streaming connection stalled")
                        break
                    }
                } else if (read == 0) {
                    if (AudioCapturePolicy.emptyReadLimit(++empty)) {
                        fail(token, "Audio capture stall")
                        break
                    }
                    delay(AudioCapturePolicy.EMPTY_READ_DELAY_MS)
                } else {
                    fail(token, "Microphone read failed ($read)")
                    break
                }
            }
        }
    }

    @Synchronized
    private fun fail(token: Long, message: String, cause: Throwable? = null, httpCode: Int? = null) {
        if (token != sessionToken) return
        CrashRecoveryHandler.recordProviderFailure(diagnosticChain, "Sarvam STT", message, cause, httpCode)
        stopInternal()
        _state.value = StreamSttState(isListening = false, error = message, diagnosticsNote = message)
    }

    @Synchronized
    private fun stopInternal() {
        ++sessionToken
        socketReady = false
        connectTimeoutJob?.cancel(); connectTimeoutJob = null
        watchdogJob?.cancel(); watchdogJob = null
        captureJob?.cancel(); captureJob = null
        runCatching { vad?.close() }; vad = null
        runCatching { ns?.release() }; ns = null
        runCatching { agc?.release() }; agc = null
        runCatching { aec?.release() }; aec = null
        runCatching { audioRecord?.stop() }; runCatching { audioRecord?.release() }; audioRecord = null
        runCatching { webSocket?.cancel() }; webSocket = null
        VoiceMic.lease.release(this)
        if (!wakeMode) AgentHudBus.setMainMicBusy(false, this)
    }

    @Synchronized
    fun stop() {
        stopInternal()
        _state.value = _state.value.copy(isListening = false, amplitude = 0f)
    }

    fun release() {
        stop()
        scope.cancel()
    }
}
