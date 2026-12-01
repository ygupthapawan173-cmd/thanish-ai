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
internal class OfflineWakeSession(private val bank: ModelBank, requestedPhrase: String = "") {
    val customPhrase = AudioCapturePolicy.normalizeCustomWake(requestedPhrase)
    private val teluguSelected = AudioCapturePolicy.isTeluguWake(customPhrase)
    private val englishCustom = customPhrase.takeUnless { teluguSelected }.orEmpty()
    private val grammar = JSONArray((AudioCapturePolicy.eliteWakePhrases + listOf(englishCustom).filter { it.isNotBlank() } + "[unk]").distinct()).toString()
    data class Metrics(val score: Float = 0f, val peak: Float = 0f, val vad: Float = 0f,
        val rms: Int = 0, val inferenceMs: Long = 0, val hits: Long = 0, val loads: Int = 0,
        val capturedFrames: Long = 0, val lastFrameAtMs: Long = 0, val captureActive: Boolean = false,
        val androidSilenced: Boolean = false)
    companion object {
        private val _metrics = kotlinx.coroutines.flow.MutableStateFlow(Metrics())
        val metrics: kotlinx.coroutines.flow.StateFlow<Metrics> = _metrics
    }

    internal class ModelBank(private val context: Context) {
        private val lock = Mutex()
        private var model: Model? = null
        private var teluguModel: Model? = null
        private var teluguLoadFailed = false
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

        private fun modelFilesReady(dir: File): Boolean =
            listOf("am/final.mdl", "conf/model.conf").all { File(dir, it).let { f -> f.isFile && f.length() > 0L } } &&
                (File(dir, "graph/HCLG.fst").let { it.isFile && it.length() > 0L } ||
                    listOf("graph/HCLr.fst", "graph/Gr.fst").all { File(dir, it).let { f -> f.isFile && f.length() > 0L } })

        private fun modelDir(asset: String, version: String): File {
            val dir = File(context.noBackupFilesDir, version)
            val marker = File(dir, ".complete")
            if (marker.isFile && modelFilesReady(dir)) return dir
            val staging = File(context.noBackupFilesDir, "$version-staging")
            staging.deleteRecursively()
            try {
                copyAsset(asset, staging)
                check(modelFilesReady(staging)) { "Vosk wake model incomplete" }
                File(staging, ".complete").writeText(version)
                if (dir.exists()) check(dir.deleteRecursively()) { "Cannot replace incomplete Vosk model" }
                check(staging.renameTo(dir)) { "Cannot install Vosk model" }
                return dir
            } finally {
                staging.deleteRecursively()
            }
        }

        suspend fun capture(includeTelugu: Boolean, block: suspend (Model, Model?) -> Unit) = lock.withLock {
            check(!retired) { "Offline model bank closed" }
            val m = model ?: Model(modelDir("vosk-wake", "vosk-wake-en-us-0.15").absolutePath).also {
                model = it
                loads++
                _metrics.value = Metrics(loads = loads)
            }
            if (!includeTelugu) {
                teluguModel?.close()
                teluguModel = null
            } else if (teluguModel == null && !teluguLoadFailed) {
                try {
                    teluguModel = Model(modelDir("vosk-wake-te", "vosk-wake-te-0.42").absolutePath)
                    loads++
                    _metrics.value = _metrics.value.copy(loads = loads)
                } catch (e: Exception) {
                    teluguLoadFailed = true
                    android.util.Log.w("JarvisWake", "Optional Telugu model unavailable; English wake retained", e)
                }
            }
            block(m, teluguModel)
        }

        suspend fun close() = lock.withLock {
            retired = true
            try { model?.close() } finally {
                model = null
                teluguModel?.close()
                teluguModel = null
            }
        }
    }

    private val gate = Any()
    @Volatile private var stopped = false
    @Volatile private var lastReadAtMs = 0L
    private var recorder: AudioRecord? = null

    fun captureStalled(now: Long): Boolean = !stopped &&
        AudioCapturePolicy.wakeCaptureStalled(lastReadAtMs, now)

    @SuppressLint("MissingPermission")
    private fun openMic(): Boolean = synchronized(gate) {
        if (stopped) return@synchronized false
        check(VoiceMic.lease.acquire(this)) { "Microphone busy" }
        val minimum = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        check(minimum > 0) { "Invalid wake microphone buffer" }
        val rec = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minimum * 4, 32_000))
        recorder = rec
        check(rec.state == AudioRecord.STATE_INITIALIZED) { "Wake microphone initialization failed" }
        rec.startRecording()
        check(rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "Wake microphone not recording" }
        lastReadAtMs = SystemClock.elapsedRealtime()
        _metrics.value = _metrics.value.copy(captureActive = true, androidSilenced = false)
        true
    }

    // Stop wakes a blocking AudioRecord read. Only the capture worker releases
    // the recorder and lease, after the read returns; no read/release race.
    fun stop() = synchronized(gate) {
        if (!stopped) {
            stopped = true
            runCatching { recorder?.stop() }
        }
    }

    private fun closeMic() = synchronized(gate) {
        stopped = true
        val rec = recorder
        recorder = null
        if (rec != null) {
            runCatching { rec.stop() }
            runCatching { rec.release() }
        }
        if (VoiceMic.lease.owns(this)) {
            _metrics.value = _metrics.value.copy(captureActive = false)
            VoiceMic.lease.release(this)
        }
    }

    suspend fun capture(allowed: () -> Boolean, onReady: () -> Unit, onWake: (Long) -> Unit) {
        try {
            if (stopped || !allowed()) return
            bank.capture(teluguSelected) { model, localTeluguModel ->
                currentCoroutineContext().ensureActive()
                if (!allowed() || stopped) return@capture
                val recognizer = Recognizer(model, 16000f, grammar)
                var teluguRecognizer: Recognizer? = null
                try {
                    recognizer.setWords(true)
                    if (localTeluguModel != null) {
                        try {
                            val te = Recognizer(localTeluguModel, 16000f)
                            teluguRecognizer = te
                            te.setWords(true)
                        } catch (e: Exception) {
                            runCatching { teluguRecognizer?.close() }
                            teluguRecognizer = null
                            android.util.Log.w("JarvisWake", "Optional Telugu recognizer unavailable; English wake retained", e)
                        }
                    }
                    if (!allowed() || !openMic()) return@capture
                    // ELITE CAM's Vosk SpeechService capture contract: blocking 200 ms
                    // PCM frames, no speech/standby timeout, one service-owned microphone.
                    val frame = ShortArray(3200)
                    var filled = 0
                    var capturedFrames = _metrics.value.capturedFrames
                    var lastSilenceCheck = 0L
                    var silencedAt = 0L
                    var lastMetric = 0L
                    var peak = 0f
                    var finalConfidence = 0f
                    var ready = false
                    while (!stopped && allowed()) {
                        currentCoroutineContext().ensureActive()
                        // Do not hold the lifecycle lock across a blocking native read.
                        // The stop signal may interrupt recording, but only this worker releases it.
                        val rec = synchronized(gate) { recorder } ?: return@capture
                        val n = rec.read(frame, filled, frame.size - filled, AudioRecord.READ_BLOCKING)
                        if (stopped) return@capture
                        val now = SystemClock.elapsedRealtime()
                        if (Build.VERSION.SDK_INT >= 29 && now - lastSilenceCheck >= 500L) {
                            lastSilenceCheck = now
                            val silenced = synchronized(gate) {
                                runCatching { recorder?.activeRecordingConfiguration?.isClientSilenced == true }.getOrDefault(false)
                            }
                            if (silenced) {
                                if (silencedAt == 0L) {
                                    silencedAt = now
                                    _metrics.value = _metrics.value.copy(androidSilenced = true)
                                }
                                check(now - silencedAt < 15_000L) { "Android wake microphone silenced for 15 seconds" }
                            } else if (silencedAt != 0L) {
                                recognizer.reset()
                                teluguRecognizer?.let { te ->
                                    try { te.reset() } catch (e: Exception) {
                                        runCatching { te.close() }
                                        teluguRecognizer = null
                                    }
                                }
                                filled = 0
                                silencedAt = 0L
                                lastReadAtMs = now
                                _metrics.value = _metrics.value.copy(androidSilenced = false)
                                continue
                            }
                        }
                        check(n >= 0 && n <= frame.size - filled) { "Wake microphone read failed ($n)" }
                        if (n == 0) {
                            check(!AudioCapturePolicy.wakeCaptureStalled(lastReadAtMs, now)) { "Wake microphone stalled" }
                            delay(8)
                            continue
                        }
                        lastReadAtMs = now
                        filled += n
                        if (filled < frame.size) continue
                        filled = 0
                        if (silencedAt != 0L) continue
                        capturedFrames++
                        val startedAt = SystemClock.elapsedRealtime()
                        val final = recognizer.acceptWaveForm(frame, frame.size)
                        val json = JSONObject(if (final) recognizer.result else recognizer.partialResult)
                        val phrase = json.optString(if (final) "text" else "partial")
                        val words = if (final) json.optJSONArray("result") else null
                        val scored = if (words != null) (0 until words.length()).map { i ->
                            val word = words.optJSONObject(i)
                            (word?.optString("word").orEmpty()) to (word?.optDouble("conf", Double.NaN) ?: Double.NaN)
                        } else emptyList()
                        val confidence = scored.filter { it.first.equals("jarvis", true) || (customPhrase.isNotBlank() && phrase.equals(customPhrase, true)) }
                            .maxOfOrNull { it.second }?.takeIf { it.isFinite() && it in 0.0..1.0 }?.toFloat() ?: 0f
                        val englishHit = AudioCapturePolicy.acceptsConfiguredWake(final, phrase, scored, englishCustom)
                        var teluguHit = false
                        if (!englishHit) teluguRecognizer?.let { te ->
                            try {
                                if (te.acceptWaveForm(frame, frame.size)) {
                                    val result = JSONObject(te.result)
                                    val array = result.optJSONArray("result")
                                    val tokens = if (array != null) (0 until array.length()).map { i ->
                                        val word = array.optJSONObject(i)
                                        word?.optString("word").orEmpty() to (word?.optDouble("conf", Double.NaN) ?: Double.NaN)
                                    } else emptyList()
                                    teluguHit = AudioCapturePolicy.acceptsTeluguWake(true, result.optString("text"), tokens, customPhrase)
                                    if (teluguHit) {
                                        finalConfidence = tokens.map { it.second }.average().toFloat()
                                        peak = maxOf(peak, finalConfidence)
                                    }
                                }
                            } catch (e: Exception) {
                                runCatching { te.close() }
                                teluguRecognizer = null
                                android.util.Log.w("JarvisWake", "Optional Telugu recognition stopped; English wake retained", e)
                            }
                        }
                        val hit = englishHit || teluguHit
                        if (!ready) { ready = true; onReady() }
                        val finishedAt = SystemClock.elapsedRealtime()
                        if (!teluguHit && final && phrase.isNotBlank()) {
                            finalConfidence = confidence
                            peak = maxOf(peak, confidence)
                        }
                        if (hit || final || finishedAt - lastMetric >= 250L) {
                            val rms = kotlin.math.sqrt(frame.sumOf { it.toDouble() * it } / frame.size).toInt()
                            val old = _metrics.value
                            _metrics.value = old.copy(score = finalConfidence, peak = peak, rms = rms,
                                inferenceMs = finishedAt - startedAt, hits = old.hits + if (hit) 1 else 0,
                                capturedFrames = capturedFrames, lastFrameAtMs = now, captureActive = true)
                            lastMetric = finishedAt
                        }
                        if (hit && !stopped && allowed()) {
                            val detectedAt = SystemClock.elapsedRealtime()
                            closeMic()
                            onWake(detectedAt)
                            return@capture
                        }
                    }
                } finally {
                    try { teluguRecognizer?.close() } finally { recognizer.close() }
                }
            }
        } finally {
            closeMic()
        }
    }
}
