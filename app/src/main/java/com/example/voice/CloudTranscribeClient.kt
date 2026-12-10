package com.example.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.NoiseSuppressor
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.os.SystemClock
import android.util.Base64
import com.example.control.AgentHudBus
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.*
import okio.ByteString
import org.json.JSONObject
import org.json.JSONArray
import java.util.concurrent.TimeUnit
import kotlin.math.sqrt

data class StreamSttState(
    val isListening: Boolean = false,
    val partialTranscript: String = "",
    val amplitude: Float = 0f,
    val measuredConnectLatencyMs: Long = 0L,
    val engineName: String = "Gemini Live transcription",
    val diagnosticsNote: String = "Ready",
    val error: String? = null,
    val captureQualityNote: String = "",
    val finalResultLatencyMs: Long? = null
)

/** One microphone lease, one provider; supports bounded continuous online wake sessions. No cloud audio before consent. */
internal class CloudTranscribeClient(
    private val engine: StreamingVoiceEngineKind,
    private val key: String,
    private val allowed: () -> Boolean,
    private val continuousWake: Boolean = false,
    private val excludedModels: Set<String> = emptySet(),
    private val onFinal: (String) -> Unit
) {
    private val gemini = engine == StreamingVoiceEngineKind.GEMINI_TRANSCRIBE_LIVE
    private companion object {
        val sharedHttp: OkHttpClient = OkHttpClient.Builder().readTimeout(0, TimeUnit.MILLISECONDS).pingInterval(20, TimeUnit.SECONDS).build()
    }
    private val rate = 16000
    private val transcriptBuffer = StringBuilder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO +
        com.example.security.CrashRecoveryHandler.engineExceptionHandler("Cloud STT") { error -> fail("Capture coroutine failed") })
    private val http = sharedHttp
    private val _state = MutableStateFlow(StreamSttState(engineName = engine.label))
    val state = _state.asStateFlow()
    @Volatile private var socket: WebSocket? = null
    @Volatile private var finished = false
    @Volatile private var captureStarted = false
    @Volatile private var micRecording = false
    @Volatile private var record: AudioRecord? = null
    private var capture: Job? = null
    private var watchdog: Job? = null
    private var ns: NoiseSuppressor? = null
    private var aec: AcousticEchoCanceler? = null
    private var agc: AutomaticGainControl? = null
    @Volatile private var setupStartedMs = 0L
    @Volatile private var finalizingAtMs = 0L
    @Volatile var attemptedModel = ""
        private set
    // receive() is synchronized; emit only one wake event per microphone session.
    private var wakeDelivered = false
    private var earlyWakeJob: Job? = null
    private var earlyWakeText = ""
    private var startMs = 0L
    @Volatile private var backgroundCommand = false
    private var lease = false
    @Volatile private var lastFrameAt = 0L
    @Volatile private var captureQualityNote = ""
    @Volatile private var speechWithoutTranscriptAt = 0L
    @Volatile private var lastTranscriptAt = 0L

    @Synchronized
    fun start(languageTag: String, remainingMs: Long = 35_000L, backgroundCommand: Boolean = false) {
        if (finished) return
        this.backgroundCommand = backgroundCommand
        if (remainingMs <= 0L) { fail("Speech session timed out"); return }
        val captureBudget = if (continuousWake) remainingMs.coerceIn(15_000L, 300_000L) else remainingMs.coerceAtMost(35_000L)
        if (!gemini || key.isBlank() || !allowed()) { fail("Cloud transcription unavailable"); return }
        val label = if (backgroundCommand) "Background Cloud STT" else "Foreground Cloud STT"
        if (!VoiceMic.lease.acquire(this, label)) { fail("Microphone busy"); return }
        lease = true
        if (!continuousWake) AgentHudBus.setMainMicBusy(true, this)
        startMs = SystemClock.elapsedRealtime()
        _state.value = StreamSttState(isListening = true, engineName = engine.label, diagnosticsNote = "Connecting")
        scope.launch {
            val discovery = withTimeoutOrNull(minOf(captureBudget, VoiceSessionDeadlinePolicy.SETUP_TIMEOUT_MS)) {
                com.example.ai.ModelDiscoveryService().discoverGeminiModels(key)
            }
            val catalog = discovery?.getOrNull()
            val policy = com.example.ai.GeminiModelSelectionPolicy
            // Use only authenticated bidi audio models, not REST or speculative transcription IDs.
            val model = policy.liveQueue(catalog?.liveVoiceModels.orEmpty(), "gemini-2.5-flash-native-audio-dialog")
                .firstOrNull { it !in excludedModels && !policy.requestBudget.providerBlocked(it) }
            synchronized(this@CloudTranscribeClient) {
                if (finished) return@synchronized
                if (!allowed()) fail("Cloud audio stopped for privacy")
                else if (model == null) fail("No verified Gemini Live transcription model available")
                else if (SystemClock.elapsedRealtime() - startMs >= captureBudget) fail("Transcription discovery exhausted speech deadline")
                else {
                    attemptedModel = model
                    _state.value = _state.value.copy(diagnosticsNote = "Connecting: $model")
                    connect(model, captureBudget, languageTag)
                }
            }
        }
    }

    private fun connect(model: String, captureBudget: Long, languageTag: String) {
        setupStartedMs = SystemClock.elapsedRealtime()
        val req = Request.Builder().url("wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key=" + key).build()
        socket = http.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                if (finished || !allowed()) { fail("Cloud consent changed"); return }
                val languageHint = VoiceSpeechPolicy.transcriptionInstruction(languageTag)
                val setup = JSONObject().put("setup", JSONObject()
                    .put("model", "models/" + model.removePrefix("models/"))
                    .put("generationConfig", JSONObject().put("responseModalities", JSONArray().put("AUDIO")))
                    .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject()
                        .put("text", "Transcribe user speech accurately. $languageHint Keep any spoken response brief."))))
                    .put("inputAudioTranscription", JSONObject()))
                if (!ws.send(setup.toString())) fail("Transcription setup failed")
            }
            override fun onMessage(ws: WebSocket, text: String) = receive(ws, text)
            override fun onMessage(ws: WebSocket, bytes: ByteString) = receive(ws, bytes.utf8())
            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) { if (!finished && socket === ws) { com.example.security.CrashRecoveryHandler.reportEngineFailure(engine.label, t); fail("Transcription connection failed" + (response?.let { " HTTP " + it.code } ?: "")) } }
            override fun onClosing(ws: WebSocket, code: Int, reason: String) {
                if (!finished && socket === ws) fail("Transcription closed ($code)")
            }
            override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                if (!finished && socket === ws) fail("Transcription closed ($code)")
            }
        })
        // Start PCM capture immediately; setup acknowledgement gates network transmission.
        val activeSocket = socket ?: run { fail("Transcription socket unavailable"); return }
        capture = scope.launch { recordAudio(activeSocket) }
        watchdog = scope.launch {
            while (isActive && !finished) {
                delay(100)
                if (!allowed()) { fail("Cloud audio stopped for privacy"); break }
                val elapsed = SystemClock.elapsedRealtime() - startMs
                if (continuousWake) {
                    if (elapsed >= captureBudget || (!captureStarted && SystemClock.elapsedRealtime() - setupStartedMs >= VoiceSessionDeadlinePolicy.SETUP_TIMEOUT_MS)) {
                        fail(if (captureStarted) "Online wake session renewal" else "Transcription connection timed out"); break
                    }
                    val now = SystemClock.elapsedRealtime()
                    if (micRecording && now - lastFrameAt > 3_500L) { fail("Online wake microphone stalled"); break }
                    if (HandsFreeWakePolicy.transcriptStalled(speechWithoutTranscriptAt, lastTranscriptAt, now)) {
                        fail("Online wake transcription stalled"); break
                    }
                } else {
                    val now = SystemClock.elapsedRealtime()
                    if (micRecording && lastFrameAt > 0L && now - lastFrameAt > 3_500L) {
                        fail("Microphone PCM capture stalled"); break
                    }
                    if (VoiceSessionDeadlinePolicy.finalResultExpired(now, finalizingAtMs, backgroundCommand)) {
                        fail("Transcription final result timed out"); break
                    }
                    if (VoiceSessionDeadlinePolicy.cloudPhaseExpired(elapsed, now - setupStartedMs, captureBudget, captureStarted)) {
                        fail(if (captureStarted) "Transcription final result timed out" else "Transcription setup timed out"); break
                    }
                }
            }
        }
    }

    @Synchronized
    private fun receive(ws: WebSocket, text: String) {
        if (finished || socket !== ws) return
        if (!allowed()) { fail("Cloud audio stopped for privacy"); return }
        val j = try { JSONObject(text) } catch (e: Exception) {
            com.example.security.CrashRecoveryHandler.reportEngineFailure(engine.label, e)
            fail("Invalid transcription response")
            return
        }
        val type = j.optString("type")
        if (continuousWake && j.has("goAway")) { fail("Online wake session renewal"); return }
        if (j.has("error") || type == "error" || type.endsWith("transcription.failed")) { val code = j.optJSONObject("error")?.optInt("code", 0) ?: 0; fail("Transcription provider rejected session (code $code)"); return }
        if (j.has("setupComplete")) {
            if (!captureStarted) {
                captureStarted = true
                _state.value = _state.value.copy(measuredConnectLatencyMs = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(1L), diagnosticsNote = if (micRecording) "Listening" else "Starting microphone")
            }
            return
        }
        if (gemini) {
            val content = j.optJSONObject("serverContent") ?: j.optJSONObject("server_content") ?: return
            val interim = (content.optJSONObject("interimInputTranscription") ?: content.optJSONObject("interim_input_transcription"))?.optString("text").orEmpty()
            val inputEvent = content.optJSONObject("inputTranscription") ?: content.optJSONObject("input_transcription")
            val final = VoiceSessionDeadlinePolicy.transcriptionText(inputEvent)
            if (continuousWake) {
                if (interim.isNotBlank() || final.isNotBlank()) {
                    lastTranscriptAt = SystemClock.elapsedRealtime()
                    speechWithoutTranscriptAt = 0L
                }
                if (wakeDelivered) return
                // Let a standalone interim settle briefly; an extending partial or a final
                // supersedes it, so "Hey JARVIS open camera" is not cut at the wake prefix.
                val candidate = HandsFreeWakePolicy.wakeCandidate(interim, final)
                if (final.isNotBlank()) {
                    earlyWakeJob?.cancel(); earlyWakeJob = null; earlyWakeText = ""
                    if (candidate != null) emitWake(candidate)
                } else if (interim.isNotBlank()) {
                    if (candidate == null) {
                        earlyWakeJob?.cancel(); earlyWakeJob = null; earlyWakeText = ""
                    } else if (earlyWakeText != candidate) {
                        earlyWakeJob?.cancel()
                        earlyWakeText = candidate
                        earlyWakeJob = scope.launch {
                            delay(HandsFreeWakePolicy.EARLY_WAKE_GRACE_MS)
                            synchronized(this@CloudTranscribeClient) {
                                if (!finished && !wakeDelivered && allowed() && earlyWakeText == candidate) emitWake(candidate)
                            }
                        }
                    }
                }
            } else {
                if (content.optBoolean("interrupted", false)) {
                    transcriptBuffer.clear()
                    _state.value = _state.value.copy(partialTranscript = "")
                    return
                }
                if (final.isNotBlank()) {
                    VoiceSessionDeadlinePolicy.mergeTranscript(transcriptBuffer, final)
                }
                val textSoFar = transcriptBuffer.toString()
                if (textSoFar.isNotBlank() || interim.isNotBlank()) {
                    _state.value = _state.value.copy(partialTranscript = textSoFar.ifBlank { interim })
                }
                // Wait for a completed utterance before routing a device command.
                if (com.example.ai.LiveSearchProtocol.inputComplete(content, inputEvent)) {
                    if (textSoFar.isNotBlank()) complete(textSoFar)
                    else if (finalizingAtMs > 0L) fail("Transcription completed without text")
                }
            }
        }
    }

    @Synchronized private fun emitWake(text: String) {
        if (finished || wakeDelivered || !allowed()) return
        wakeDelivered = true
        onFinal(text)
    }

    // If enabling a supported session effect fails, release its handle immediately.
    private fun <T : android.media.audiofx.AudioEffect> enabledEffect(create: () -> T?): T? {
        val effect = runCatching { create() }.getOrNull() ?: return null
        if (runCatching { effect.setEnabled(true) == android.media.audiofx.AudioEffect.SUCCESS && effect.enabled }.getOrDefault(false)) {
            return effect
        }
        runCatching { effect.release() }
        return null
    }

    @SuppressLint("MissingPermission")
    private suspend fun recordAudio(ws: WebSocket) {
        try {
            val rec = synchronized(this) {
                if (finished || !allowed()) return
                val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                check(min > 0)
                val source = MediaRecorder.AudioSource.VOICE_RECOGNITION
                val r = AudioRecord(source, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 32_768))
                record = r
                check(r.state == AudioRecord.STATE_INITIALIZED)
                ns = enabledEffect { if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(r.audioSessionId) else null }
                aec = enabledEffect { if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(r.audioSessionId) else null }
                agc = enabledEffect { if (AutomaticGainControl.isAvailable()) AutomaticGainControl.create(r.audioSessionId) else null }
                r.startRecording()
                check(r.recordingState == AudioRecord.RECORDSTATE_RECORDING)
                lastFrameAt = SystemClock.elapsedRealtime()
                micRecording = true
                _state.value = _state.value.copy(diagnosticsNote = if (captureStarted) "Listening" else "Capturing • connecting")
                r
            }
            val pcm = ByteArray(640)
            val start = SystemClock.elapsedRealtime()
            var lastSpeech = start
            var voiced = 0
            var empty = 0
            var floor = 60.0
            val commandActivity = CommandSpeechActivity()
            var peakRms = 0.0
            // Local scalar diagnostics only: no retained PCM, transcript or credentials.
            val effectNote = "AEC=${aec != null}, NS=${ns != null}, AGC=${agc != null}"
            captureQualityNote = effectNote
            var lastQualitySampleAt = 0L
            var silencedSince = 0L
            var lastSilenceCheck = 0L
            val pending = PreconnectPcmBuffer(rate * 2 * AudioCapturePolicy.PRECONNECT_SECONDS)
            fun sendPcm(data: ByteArray, count: Int): Boolean {
                if (finished || !allowed()) return false
                val b64 = Base64.encodeToString(data, 0, count, Base64.NO_WRAP)
                val event = JSONObject().put("realtimeInput", JSONObject().put("audio", JSONObject().put("mimeType", "audio/pcm;rate=16000").put("data", b64)))
                return ws.queueSize() <= 256 * 1024L && ws.send(event.toString())
            }
            var consecutiveSpeechFrames = 0
            while (!finished && allowed()) {
                val n = rec.read(pcm, 0, pcm.size)
                if (finished) return
                if (n <= 0) {
                    if (n < 0 || ++empty > 60) error("Microphone read failed")
                    delay(15); continue
                }
                empty = 0
                if (n > pcm.size || n % 2 != 0) error("Invalid PCM frame")
                var sum = 0.0
                var signedSum = 0.0
                for (i in 0 until n step 2) {
                    val v = ((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 255)).toShort().toDouble()
                    sum += v * v
                    signedSum += v
                }
                val rms = sqrt(sum / (n / 2.0))
                val now = SystemClock.elapsedRealtime()
                lastFrameAt = now
                peakRms = maxOf(peakRms, rms)
                if (android.os.Build.VERSION.SDK_INT >= 29 && now - lastSilenceCheck >= 500L) {
                    lastSilenceCheck = now
                    val silenced = runCatching { rec.activeRecordingConfiguration?.isClientSilenced == true }.getOrDefault(false)
                    if (silenced) {
                        if (silencedSince == 0L) silencedSince = now
                        if (now - silencedSince >= 1_500L) error("Android microphone capture silenced")
                    } else silencedSince = 0L
                }
                // Continuous online wake retains its existing energy policy. Command capture
                // uses DC-corrected activity evidence, without filtering transmitted PCM.
                val speech = if (continuousWake) AudioCapturePolicy.speechEnergy(rms, floor)
                    else commandActivity.observe(rms, signedSum / (n / 2.0))
                if (speech) {
                    voiced = (voiced + 1).coerceAtMost(100)
                    lastSpeech = now
                } else if (continuousWake) floor = AudioCapturePolicy.nextNoiseFloor(rms, floor)
                if (continuousWake) {
                    // Only monitor speech activity here. No hidden UI waveform or per-frame state churn.
                    consecutiveSpeechFrames = if (speech) (consecutiveSpeechFrames + 1).coerceAtMost(10) else 0
                    if (consecutiveSpeechFrames >= 5 && speechWithoutTranscriptAt == 0L && now - lastTranscriptAt > 1_000L) {
                        speechWithoutTranscriptAt = now
                    }
                    if (speechWithoutTranscriptAt != 0L && lastTranscriptAt >= speechWithoutTranscriptAt) speechWithoutTranscriptAt = 0L
                } else {
                    _state.value = _state.value.copy(amplitude = (rms / 3000.0).toFloat().coerceIn(0f, 1f))
                    AudioSpectrumBus.feed(pcm, n, rate, false)
                    if (now - lastQualitySampleAt >= 500L) {
                        lastQualitySampleAt = now
                        captureQualityNote = "peak RMS ${peakRms.toInt()} • floor ${commandActivity.noiseFloorRms.toInt()} • $effectNote"
                    }
                }
                if (!allowed() || finished) { fail("Cloud audio stopped"); return }
                if (!captureStarted) { pending.offer(pcm, n); continue }
                if (!pending.drain { sendPcm(it, it.size) } || !sendPcm(pcm, n)) error("Transcription socket stalled")
                if (!continuousWake && voiced >= 3 && (now - lastSpeech > (if (backgroundCommand) 900L else VoiceSessionDeadlinePolicy.END_SILENCE_MS) || now - start > 22000L)) {
                    finalizingAtMs = now
                    val end = JSONObject().put("realtimeInput", JSONObject().put("audioStreamEnd", true))
                    if (!allowed() || finished || !ws.send(end.toString())) error("Transcription commit failed")
                    captureQualityNote = "peak RMS ${peakRms.toInt()} • floor ${commandActivity.noiseFloorRms.toInt()} • $effectNote"
                    synchronized(this) {
                        if (finished) return
                        releaseRecorder()
                        _state.value = _state.value.copy(amplitude = 0f, diagnosticsNote = "Finalizing transcript • $captureQualityNote",
                            captureQualityNote = captureQualityNote)
                    }
                    return
                }
                if (!continuousWake && voiced < 3 && now - start > (if (backgroundCommand) 8_000L else 10_000L) && _state.value.partialTranscript.isBlank()) error("No speech detected (peak PCM RMS " + peakRms.toInt() + ")")
            }
            if (!finished) fail("Cloud audio stopped")
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { if (!finished) { com.example.security.CrashRecoveryHandler.reportEngineFailure(engine.label, e); fail(e.message ?: "Capture failed") } }
        catch (e: LinkageError) { if (!finished) { com.example.security.CrashRecoveryHandler.reportEngineFailure(engine.label, e); fail("Native capture unavailable") } }
    }

    @Synchronized private fun complete(text: String) {
        if (finished || !allowed()) { release(); return }
        val finalLatency = finalizingAtMs.takeIf { it > 0L }?.let {
            (SystemClock.elapsedRealtime() - it).coerceAtLeast(0L)
        }
        release()
        _state.value = _state.value.copy(captureQualityNote = captureQualityNote, finalResultLatencyMs = finalLatency)
        onFinal(text.trim())
    }
    @Synchronized private fun fail(message: String) {
        if (finished) return
        val previous = _state.value
        release()
        // Preserve handshake and partial evidence: never treat an interrupted utterance as an unused setup.
        _state.value = previous.copy(isListening = false, amplitude = 0f,
            error = message, diagnosticsNote = message)
    }
    private fun releaseRecorder() {
        micRecording = false
        runCatching { ns?.release() }; ns = null
        runCatching { aec?.release() }; aec = null
        runCatching { agc?.release() }; agc = null
        runCatching { record?.stop() }; runCatching { record?.release() }; record = null
    }
    @Synchronized fun release() {
        if (finished) return
        finished = true
        capture?.cancel(); watchdog?.cancel(); earlyWakeJob?.cancel()
        earlyWakeJob = null; earlyWakeText = ""
        releaseRecorder()
        val old = socket; socket = null; old?.cancel()
        if (lease) { VoiceMic.lease.release(this); if (!continuousWake) AgentHudBus.setMainMicBusy(false, this); lease = false }
        scope.cancel()
        _state.value = _state.value.copy(isListening = false, amplitude = 0f)
    }
}
