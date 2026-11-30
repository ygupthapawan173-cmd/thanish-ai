package com.example.omega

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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.example.voice.AudioCapturePolicy
import com.example.voice.HandsFreeWakePolicy
import com.example.voice.MicLease
import org.json.JSONObject
import org.json.JSONArray
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.util.Locale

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

/** Local Vosk grammar recognition, with the same exclusive microphone/service contract.
 * Only explicit greetings can wake the assistant; no speaker identification or cloud wake.
 */
internal class OfflineWakeSession(private val bank: ModelBank) {
    data class Metrics(val score: Float = 0f, val peak: Float = 0f, val vad: Float = 0f,
        val rms: Int = 0, val inferenceMs: Long = 0, val hits: Long = 0, val loads: Int = 0)
    companion object {
        private val _metrics = kotlinx.coroutines.flow.MutableStateFlow(Metrics())
        val metrics: kotlinx.coroutines.flow.StateFlow<Metrics> = _metrics
        private val greetings = listOf("hey jarvis", "hi jarvis", "hello jarvis", "ok jarvis", "okay jarvis", "hey jervis", "hey jar vis", "hey jarvish")
        private val grammar = JSONArray(greetings + "[unk]").toString()
        private fun explicitWake(text: String): Boolean = text.trim().lowercase(Locale.ROOT) in greetings
    }

    internal class ModelBank(private val context: Context) {
        private val lock = Mutex()
        private var model: Model? = null
        private var loads = 0
        private var retired = false

        private fun copyAsset(path: String, dest: File) {
            val children = context.assets.list(path).orEmpty()
            if (children.isEmpty()) {
                dest.parentFile?.mkdirs()
                context.assets.open(path).use { input -> dest.outputStream().use { input.copyTo(it) } }
            } else {
                check(dest.isDirectory || dest.mkdirs()) { "Cannot create Vosk model directory" }
                children.forEach { copyAsset("$path/$it", File(dest, it)) }
            }
        }

        private fun modelDir(): File {
            val dir = File(context.noBackupFilesDir, "vosk-wake-en-us-0.15")
            val marker = File(dir, ".complete")
            if (marker.isFile && File(dir, "am/final.mdl").isFile && File(dir, "graph/HCLr.fst").isFile) return dir
            val staging = File(context.noBackupFilesDir, "vosk-wake-en-us-0.15-staging")
            staging.deleteRecursively()
            try {
                copyAsset("vosk-wake", staging)
                check(File(staging, "am/final.mdl").isFile && File(staging, "graph/HCLr.fst").isFile &&
                    File(staging, "graph/Gr.fst").isFile) { "Vosk wake model incomplete" }
                File(staging, ".complete").writeText("0.15")
                if (dir.exists()) check(dir.deleteRecursively()) { "Cannot replace incomplete Vosk model" }
                check(staging.renameTo(dir)) { "Cannot install Vosk model" }
                return dir
            } finally {
                staging.deleteRecursively()
            }
        }

        suspend fun capture(block: suspend (Model) -> Unit) = lock.withLock {
            check(!retired) { "Offline model bank closed" }
            val m = model ?: Model(modelDir().absolutePath).also {
                model = it
                loads++
                _metrics.value = Metrics(loads = loads)
            }
            block(m)
        }

        suspend fun close() = lock.withLock {
            retired = true
            model?.close()
            model = null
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
            bank.capture { model ->
                currentCoroutineContext().ensureActive()
                if (!allowed() || stopped) return@capture
                val recognizer = Recognizer(model, 16000f, grammar)
                try {
                    recognizer.setWords(true)
                    if (!allowed() || !openMic()) return@capture
                    val frame = ShortArray(1280)
                    var filled = 0
                    var lastRead = SystemClock.elapsedRealtime()
                    var lastSilenceCheck = 0L
                    var silencedAt = 0L
                    var lastMetric = 0L
                    var peak = 0f
                    var ready = false
                    var lastPartial = ""
                    var partialFrames = 0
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
                                check(now - silencedAt < 15_000L) { "Android wake microphone silenced for 15 seconds" }
                            } else if (silencedAt != 0L) {
                                recognizer.reset()
                                lastPartial = ""
                                partialFrames = 0
                                filled = 0
                                silencedAt = 0L
                                lastRead = now
                                continue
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
                        val final = recognizer.acceptWaveForm(frame, frame.size)
                        val json = JSONObject(if (final) recognizer.result else recognizer.partialResult)
                        val phrase = json.optString(if (final) "text" else "partial")
                        var confidence = 0f
                        if (final) {
                            val words = json.optJSONArray("result")
                            if (words != null) {
                                for (i in 0 until words.length()) {
                                    val word = words.optJSONObject(i) ?: continue
                                    if (word.optString("word").equals("jarvis", ignoreCase = true)) {
                                        confidence = word.optDouble("conf", 0.0).toFloat()
                                    }
                                }
                            }
                        }
                        if (final) {
                            lastPartial = ""
                            partialFrames = 0
                        } else {
                            partialFrames = if (explicitWake(phrase)) {
                                if (phrase == lastPartial) partialFrames + 1 else 1
                            } else 0
                            lastPartial = phrase
                        }
                        val hit = explicitWake(phrase) && (
                            (final && confidence >= 0.70f && confidence <= 1f) ||
                                (!final && partialFrames >= 3))
                        if (!ready) { ready = true; onReady() }
                        val finishedAt = SystemClock.elapsedRealtime()
                        peak = maxOf(peak, confidence)
                        if (hit || final || finishedAt - lastMetric >= 250L) {
                            val rms = kotlin.math.sqrt(frame.sumOf { it.toDouble() * it } / frame.size).toInt()
                            val old = _metrics.value
                            _metrics.value = old.copy(score = confidence, peak = peak, rms = rms,
                                inferenceMs = finishedAt - startedAt, hits = old.hits + if (hit) 1 else 0)
                            lastMetric = finishedAt
                        }
                        if (hit && !stopped && allowed()) {
                            val detectedAt = SystemClock.elapsedRealtime()
                            stop()
                            onWake(detectedAt)
                            return@capture
                        }
                    }
                } finally {
                    recognizer.close()
                }
            }
        } finally {
            stop()
        }
    }
}
