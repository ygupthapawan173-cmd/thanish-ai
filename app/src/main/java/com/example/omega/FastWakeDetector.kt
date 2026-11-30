package com.example.omega

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import com.example.voice.VoiceMic
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import java.nio.FloatBuffer
import java.nio.LongBuffer
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.example.voice.AudioCapturePolicy
import com.example.voice.HandsFreeWakePolicy
import com.example.voice.MicLease
import org.json.JSONObject

/**
 * Wake coordinator integrated into OnlineBackgroundVoiceService:
 * - Uses MicLease (VoiceMic.lease) for exclusive single-owner microphone access.
 * - Guarantees idempotent cleanup: cancel(), shutdown(), closeRecognizer(), and MicLease.release()
 *   each execute at most ONCE per session.
 * - Fixed "Hey JARVIS" detection (no owner voice profile or custom wake word).
 */
internal class FastWakeDetector(
    private val lease: MicLease,
    private val leaseOwner: Any,
    private val sensitivityProvider: () -> Float
) {
    interface Session {
        fun cancel()
        fun shutdown()
        fun closeRecognizer()
    }

    @Volatile
    private var activeSession: Session? = null
    private val lock = Any()

    fun bindSession(session: Session) {
        synchronized(lock) {
            activeSession = session
        }
    }

    fun acquireAndBind(session: Session): Boolean {
        synchronized(lock) {
            if (!lease.acquire(leaseOwner)) return false
            activeSession = session
            return true
        }
    }

    /**
     * Atomically detaches the bound wake session, cleans up the speech/recognizer resources
     * exactly once, and releases the microphone lease exactly once if currently owned.
     *
     * @return true if a bound session was present and cleaned up; false if already clean/unbound.
     */
    fun stopAndReleaseMic(
        releaseLease: () -> Unit = { lease.release(leaseOwner) }
    ): Boolean {
        val old: Session?
        val shouldReleaseLease: Boolean
        synchronized(lock) {
            old = activeSession
            activeSession = null
            shouldReleaseLease = lease.owns(leaseOwner)
        }
        if (old != null) {
            runCatching { old.cancel() }
            runCatching { old.shutdown() }
            runCatching { old.closeRecognizer() }
        }
        if (shouldReleaseLease && lease.owns(leaseOwner)) {
            releaseLease()
        }
        return old != null
    }

    fun evaluateResult(hypothesisJson: String, isPartial: Boolean): Boolean {
        val json = runCatching { JSONObject(hypothesisJson) }.getOrNull() ?: return false
        val text = if (isPartial) json.optString("partial") else json.optString("text")
        if (text.isBlank()) return false

        if (isPartial) {
            return HandsFreeWakePolicy.matchesPartialWake(text)
        }

        val words = json.optJSONArray("result") ?: return false
        val confidence = (0 until words.length()).map {
            words.optJSONObject(it)?.optDouble("conf", Double.NaN) ?: Double.NaN
        }
        val threshold = AudioCapturePolicy.wakeThreshold(sensitivityProvider())
        return HandsFreeWakePolicy.accept(
            text = text,
            confidence = confidence,
            threshold = threshold
        )
    }
}

/** OpenWakeWord v0.5.1 CPU inference. Persistent sessions per service lifetime,
 * raw 16-bit PCM, 80ms hops, no cloud audio before wake.
 */
internal class OfflineWakeSession(private val bank: ModelBank) {
    data class Metrics(val score: Float = 0f, val peak: Float = 0f, val vad: Float = 0f,
        val rms: Int = 0, val inferenceMs: Long = 0, val hits: Long = 0, val loads: Int = 0)
    companion object {
        private val _metrics = kotlinx.coroutines.flow.MutableStateFlow(Metrics())
        val metrics: kotlinx.coroutines.flow.StateFlow<Metrics> = _metrics
    }

    internal class ModelBank(private val context: Context) {
        private val lock = Mutex()
        private var models: Models? = null
        private var loads = 0
        private var retired = false
        suspend fun capture(block: suspend (Models) -> Unit) = lock.withLock {
            check(!retired) { "Offline model bank closed" }
            val m = models ?: Models(context).also {
                models = it
                loads++
                _metrics.value = Metrics(loads = loads)
            }
            m.reset()
            block(m)
        }
        suspend fun close() = lock.withLock {
            retired = true
            models?.close()
            models = null
        }
    }
    private val gate = Any()
    @Volatile private var stopped = false
    private var recorder: AudioRecord? = null

    @SuppressLint("MissingPermission")
    private fun openMic(): Boolean = synchronized(gate) {
        if (stopped) return@synchronized false
        check(VoiceMic.lease.acquire(this)) { "Microphone busy" }
        val minimum = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        check(minimum > 0) { "Invalid wake microphone buffer" }
        val rec = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minimum, 1280 * 4))
        recorder = rec
        check(rec.state == AudioRecord.STATE_INITIALIZED) { "Wake microphone initialization failed" }
        rec.startRecording()
        check(rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "Wake microphone not recording" }
        true
    }

    // Non-blocking reads and synchronous stop share the same lock, so handoff
    // releases AudioRecord before returning ownership to the command listener.
    fun stop() = synchronized(gate) {
        stopped = true
        val rec = recorder
        recorder = null
        runCatching { rec?.stop() }
        runCatching { rec?.release() }
        VoiceMic.lease.release(this)
    }

    suspend fun capture(allowed: () -> Boolean, onReady: () -> Unit, onWake: (Long) -> Unit) {
        try {
            if (stopped || !allowed()) return
            bank.capture { models ->
                currentCoroutineContext().ensureActive()
                if (!allowed() || !openMic()) return@capture
                val frame = ShortArray(1280)
                var filled = 0
                var ready = false
                var lastRead = SystemClock.elapsedRealtime()
                var lastSilenceCheck = 0L
                var silencedAt = 0L
                var previousHit = false
                var speechFrames = 0
                var lastMetric = 0L
                var peakScore = 0f
                var discardHistory = false
                while (!stopped && allowed()) {
                    currentCoroutineContext().ensureActive()
                    val n = synchronized(gate) {
                        recorder?.read(frame, filled, frame.size - filled, AudioRecord.READ_NON_BLOCKING) ?: 0
                    }
                    if (stopped) return@capture
                    val now = SystemClock.elapsedRealtime()
                    if (Build.VERSION.SDK_INT >= 29 && now - lastSilenceCheck >= 500L) {
                        lastSilenceCheck = now
                        val silenced = synchronized(gate) {
                            runCatching { recorder?.activeRecordingConfiguration?.isClientSilenced == true }.getOrDefault(false)
                        }
                        if (silenced) {
                            if (silencedAt == 0L) silencedAt = now
                            // Do not repeatedly destroy the mic merely because Android temporarily silences it.
                            discardHistory = true
                            check(now - silencedAt < 15_000L) { "Android wake microphone silenced for 15 seconds" }
                        } else {
                            if (discardHistory) {
                                models.reset()
                                filled = 0
                                previousHit = false
                                speechFrames = 0
                                discardHistory = false
                                silencedAt = 0L
                                lastRead = now
                                // Discard the read made before the reset; it used the old frame offset.
                                continue
                            }
                            silencedAt = 0L
                        }
                    }
                    check(n >= 0 && n <= frame.size - filled) { "Wake microphone read failed ($n)" }
                    if (n == 0) {
                        check(now - lastRead < 3500L) { "Wake microphone stalled" }
                        delay(8)
                        continue
                    }
                    lastRead = now
                    filled += n
                    if (filled < frame.size) continue
                    filled = 0
                    if (silencedAt != 0L) continue
                    val startedAt = SystemClock.elapsedRealtime()
                    val vad = models.speechProbability(frame)
                    // The wake classifier sees a longer rolling acoustic history than VAD.
                    // Retain recent voiced evidence for 960 ms instead of 560 ms.
                    if (vad >= 0.45f) speechFrames = 12 else if (speechFrames > 0) speechFrames--
                    // Always advance the acoustic history; skipping frames would corrupt the rolling window.
                    val score = models.predict(frame) ?: continue
                    if (!ready) { ready = true; onReady() }
                    peakScore = maxOf(peakScore, score)
                    val hit = HandsFreeWakePolicy.acceptsCalibratedWake(score, previousHit, speechFrames > 0)
                    previousHit = score >= HandsFreeWakePolicy.CALIBRATED_WAKE_THRESHOLD
                    val finishedAt = SystemClock.elapsedRealtime()
                    if (hit || finishedAt - lastMetric >= 250L) {
                        val rms = kotlin.math.sqrt(frame.sumOf { it.toDouble() * it } / frame.size).toInt()
                        val old = _metrics.value
                        _metrics.value = old.copy(score = score, peak = peakScore, vad = vad,
                            rms = rms, inferenceMs = finishedAt - startedAt, hits = old.hits + if (hit) 1 else 0)
                        lastMetric = finishedAt
                    }
                    if (hit && !stopped && allowed()) {
                        val detectedAt = SystemClock.elapsedRealtime()
                        stop()
                        onWake(detectedAt)
                        return@capture
                    }
                }
            }
        } finally {
            stop()
        }
    }

    internal class Models(context: Context) : AutoCloseable {
        private val env = OrtEnvironment.getEnvironment()
        private val sessions = ArrayList<OrtSession>(4)
        private val pcm = FloatArray(1760)
        private val mel = FloatArray(76 * 32) { 1f }
        private val features = FloatArray(16 * 96)
        private var frames = 0
        private val vadInput = FloatArray(576)
        private val vadState = FloatArray(256)
        private var vadUsed = 0
        private var lastVad = 0f
        private val silenceEmbedding = FloatArray(96)
        private val silenceMel = FloatArray(76 * 32)

        init {
            try {
                for (name in listOf("melspectrogram.onnx", "embedding_model.onnx", "hey_jarvis_v0.1.onnx", "silero_vad_v5.onnx")) {
                    val bytes = context.assets.open("neural-wake/$name").use { it.readBytes() }
                    OrtSession.SessionOptions().use { options ->
                        options.setIntraOpNumThreads(1)
                        options.setInterOpNumThreads(1)
                        sessions.add(env.createSession(bytes, options))
                    }
                }
                // Seed the feature history with an actual silence embedding once, not zero logits.
                val spec = infer(0, pcm, longArrayOf(1, 1760))
                check(spec.size >= 8 * 32 && spec.size % 32 == 0)
                for (i in mel.indices) mel[i] = spec[spec.size - 32 + i % 32] / 10f + 2f
                mel.copyInto(silenceMel)
                infer(1, mel, longArrayOf(1, 76, 32, 1)).also {
                    check(it.size == 96 && it.all { value -> value.isFinite() })
                    it.copyInto(silenceEmbedding)
                }
                reset()
            } catch (error: Throwable) {
                close()
                throw error
            }
        }

        private fun infer(index: Int, input: FloatArray, shape: LongArray): FloatArray {
            val session = sessions[index]
            return OnnxTensor.createTensor(env, FloatBuffer.wrap(input), shape).use { tensor ->
                session.run(mapOf(session.inputNames.first() to tensor)).use { result ->
                    val buffer = requireNotNull((result[0] as OnnxTensor).floatBuffer)
                    FloatArray(buffer.remaining()).also { buffer.get(it) }
                }
            }
        }

        fun reset() {
            pcm.fill(0f)
            silenceMel.copyInto(mel)
            for (i in 0 until 16) silenceEmbedding.copyInto(features, i * 96)
            frames = 0
            vadInput.fill(0f)
            vadState.fill(0f)
            vadUsed = 0
            lastVad = 0f
        }

        // Silero v5.1.2: 512 normalized PCM samples + 64 context, recurrent state, scalar 16kHz.
        // WakeWord itself still consumes unnormalized PCM.
        fun speechProbability(frame: ShortArray): Float {
            var peak = 0f
            for (sample in frame) {
                vadInput[64 + vadUsed++] = sample / 32768f
                if (vadUsed == 512) {
                    OnnxTensor.createTensor(env, FloatBuffer.wrap(vadInput), longArrayOf(1, 576)).use { audio ->
                        OnnxTensor.createTensor(env, FloatBuffer.wrap(vadState), longArrayOf(2, 1, 128)).use { state ->
                            OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(16000L)), longArrayOf()).use { rate ->
                                sessions[3].run(mapOf("input" to audio, "state" to state, "sr" to rate)).use { out ->
                                    val probability = requireNotNull((out[0] as OnnxTensor).floatBuffer).get()
                                    val next = requireNotNull((out[1] as OnnxTensor).floatBuffer)
                                    check(probability.isFinite() && next.remaining() == vadState.size)
                                    next.get(vadState)
                                    lastVad = probability.coerceIn(0f, 1f)
                                    peak = maxOf(peak, lastVad)
                                }
                            }
                        }
                    }
                    vadInput.copyInto(vadInput, 0, 512, 576)
                    vadUsed = 0
                }
            }
            return maxOf(lastVad, peak)
        }

        fun predict(frame: ShortArray): Float? {
            // Use raw PCM magnitude as in upstream AudioFeatures, not +/-1.
            pcm.copyInto(pcm, 0, 1280, 1760)
            for (i in frame.indices) pcm[480 + i] = frame[i].toFloat()
            val spec = infer(0, pcm, longArrayOf(1, 1760))
            check(spec.size >= 8 * 32 && spec.size % 32 == 0) { "Unexpected mel model shape" }
            mel.copyInto(mel, 0, 8 * 32, mel.size)
            for (i in 0 until 8 * 32) mel[mel.size - 8 * 32 + i] = spec[spec.size - 8 * 32 + i] / 10f + 2f
            val embedding = infer(1, mel, longArrayOf(1, 76, 32, 1))
            check(embedding.size == 96 && embedding.all { it.isFinite() }) { "Unexpected embedding model output" }
            features.copyInto(features, 0, 96, features.size)
            embedding.copyInto(features, features.size - 96)
            // History is silence-seeded. Ignore the first 400ms of real capture.
            frames = (frames + 1).coerceAtMost(5)
            if (frames < 5) return null
            val score = infer(2, features, longArrayOf(1, 16, 96))
            check(score.size == 1 && score[0].isFinite()) { "Unexpected wake model output" }
            return score[0]
        }

        override fun close() {
            sessions.asReversed().forEach { runCatching { it.close() } }
            sessions.clear()
        }
    }
}
