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
    private val grammar = JSONArray((AudioCapturePolicy.eliteWakePhrases + AudioCapturePolicy.FRIDAY_WAKE_PHRASE + listOf(customPhrase).filter { it.isNotBlank() } + "[unk]").distinct()).toString()
    @Volatile var detectedFriday: Boolean = false
        private set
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
        private var retiredModelCleaned = false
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

        // Only delete the retired, app-owned model directories after the update.
        private fun cleanRetiredModel() {
            if (retiredModelCleaned) return
            retiredModelCleaned = runCatching {
                val root = context.noBackupFilesDir.canonicalFile
                for (name in listOf("vosk-wake-te-0.42", "vosk-wake-te-0.42-staging")) {
                    val dir = File(root, name)
                    if (dir.exists()) {
                        check(dir.canonicalFile == dir && dir.isDirectory) { "Invalid retired wake model path" }
                        check(dir.deleteRecursively()) { "Cannot remove retired wake model" }
                    }
                }
                true
            }.getOrElse {
                android.util.Log.w("JarvisWake", "Retired wake model cleanup deferred", it)
                false
            }
        }

        suspend fun capture(block: suspend (Model) -> Unit) = lock.withLock {
            check(!retired) { "Offline model bank closed" }
            cleanRetiredModel()
            val m = model ?: Model(modelDir("vosk-wake", "vosk-wake-en-us-0.15").absolutePath).also {
                model = it
                loads++
                _metrics.value = Metrics(loads = loads)
            }
            block(m)
        }

        suspend fun close() = lock.withLock {
            retired = true
            try { model?.close() } finally {
                model = null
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
        check(VoiceMic.lease.acquire(this, "Offline Vosk wake")) { "Microphone busy" }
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
            bank.capture { model ->
                currentCoroutineContext().ensureActive()
                if (!allowed() || stopped) return@capture
                val recognizer = Recognizer(model, 16000f, grammar)
                try {
                    recognizer.setWords(true)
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
                        val rms = kotlin.math.sqrt(frame.sumOf { it.toDouble() * it } / frame.size).toInt()
                        val startedAt = SystemClock.elapsedRealtime()
                        val final = recognizer.acceptWaveForm(frame, frame.size)
                        val json = JSONObject(if (final) recognizer.result else recognizer.partialResult)
                        val phrase = json.optString(if (final) "text" else "partial")
                        val words = if (final) json.optJSONArray("result") else null
                        val scored = if (words != null) (0 until words.length()).map { i ->
                            val word = words.optJSONObject(i)
                            (word?.optString("word").orEmpty()) to (word?.optDouble("conf", Double.NaN) ?: Double.NaN)
                        } else emptyList()
                        val confidence = scored.filter { it.first.equals("jarvis", true) || it.first.equals("friday", true) || (customPhrase.isNotBlank() && phrase.equals(customPhrase, true)) }
                            .maxOfOrNull { it.second }?.takeIf { it.isFinite() && it in 0.0..1.0 }?.toFloat() ?: 0f
                        // Restore the #281 configured grammar/confidence gate.
                        val fridayHit = AudioCapturePolicy.acceptsFridayWake(final, phrase, scored)
                        val hit = AudioCapturePolicy.acceptsConfiguredWake(final, phrase, scored, customPhrase) || fridayHit
                        if (!ready) { ready = true; onReady() }
                        val finishedAt = SystemClock.elapsedRealtime()
                        if (final && phrase.isNotBlank()) {
                            finalConfidence = confidence
                            peak = maxOf(peak, confidence)
                        }
                        if (hit || final || finishedAt - lastMetric >= 250L) {
                            val old = _metrics.value
                            _metrics.value = old.copy(score = finalConfidence, peak = peak, rms = rms,
                                inferenceMs = finishedAt - startedAt, hits = old.hits + if (hit) 1 else 0,
                                capturedFrames = capturedFrames, lastFrameAtMs = now, captureActive = true)
                            lastMetric = finishedAt
                        }
                        if (hit && !stopped && allowed()) {
                            val detectedAt = SystemClock.elapsedRealtime()
                            detectedFriday = fridayHit
                            closeMic()
                            onWake(detectedAt)
                            return@capture
                        }
                    }
                } finally {
                    // Leave native capture before potentially slow recognizer destruction.
                    closeMic()
                    recognizer.close()
                }
            }
        } finally {
            closeMic()
        }
    }
}

/** Opt-in local voice enrollment and interruption verification. Not a device authentication method. */
internal object OwnerBargeInProfile {
    private val modelLock = Any()
    private var speechModel: org.vosk.Model? = null
    private var speakerModel: org.vosk.SpeakerModel? = null
    private fun profile(context: Context) =
        android.util.AtomicFile(File(context.noBackupFilesDir, "owner-barge-in-v1.enc"))

    fun enabled(context: Context): Boolean =
        profile(context).baseFile.exists() || File(context.noBackupFilesDir, "owner-barge-in-v1.enc.bak").exists()

    private fun visibleUnlocked(context: Context): Boolean =
        com.example.control.AgentHudBus.isAppInForeground.value &&
            com.example.security.PrivateNoteVault.deviceUnlocked(context)

    private fun authorized(context: Context): Boolean =
        visibleUnlocked(context) &&
            androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED

    private fun copyAsset(context: Context, path: String, dest: File) {
        val children = context.assets.list(path).orEmpty()
        if (children.isEmpty()) {
            dest.parentFile?.mkdirs()
            context.assets.open(path).use { source -> dest.outputStream().use { source.copyTo(it) } }
        } else {
            check(dest.isDirectory || dest.mkdirs())
            children.forEach { copyAsset(context, "$path/$it", File(dest, it)) }
        }
    }

    // Independent versioned installation; never write to the running wake model directory.
    private fun assetDir(context: Context, asset: String, version: String, required: List<String>): File {
        val dest = File(context.noBackupFilesDir, version)
        fun ready(dir: File) = required.all { File(dir, it).let { f -> f.isFile && f.length() > 0L } }
        if (File(dest, ".complete").isFile && ready(dest)) return dest
        val stage = File(context.noBackupFilesDir, "$version-staging")
        stage.deleteRecursively()
        try {
            copyAsset(context, asset, stage)
            check(ready(stage)) { "Voice verification model unavailable" }
            File(stage, ".complete").writeText(version)
            if (dest.exists()) check(dest.deleteRecursively())
            check(stage.renameTo(dest))
            return dest
        } finally { stage.deleteRecursively() }
    }

    private fun extract(context: Context, pcm: ByteArray): DoubleArray? = synchronized(modelLock) {
        if (pcm.size !in com.example.voice.OwnerSpeakerPolicy.SAMPLE_BYTES..com.example.voice.OwnerSpeakerPolicy.ENROLLMENT_BYTES ||
            pcm.size % 2 != 0) return@synchronized null
        val requiredSpeech = listOf("am/final.mdl", "conf/model.conf", "graph/HCLr.fst", "graph/Gr.fst")
        val existing = File(context.noBackupFilesDir, "vosk-wake-en-us-0.15")
        val asr = speechModel ?: org.vosk.Model(
            (if (File(existing, ".complete").isFile && requiredSpeech.all { File(existing, it).let { f -> f.isFile && f.length() > 0L } }) existing
            else assetDir(context, "vosk-wake", "owner-asr-en-0.15", requiredSpeech)).absolutePath
        ).also { speechModel = it }
        val spk = speakerModel ?: org.vosk.SpeakerModel(assetDir(context, "vosk-speaker",
            "owner-speaker-0.4", listOf("mfcc.conf", "final.ext.raw", "mean.vec", "transform.mat")).absolutePath
        ).also { speakerModel = it }
        val recognizer = org.vosk.Recognizer(asr, 16000f, spk)
        try {
            // Feed the finite clip once, then finalize. Ignore all decoded words.
            val ended = recognizer.acceptWaveForm(pcm, pcm.size)
            val result = JSONObject(if (ended) recognizer.result else recognizer.finalResult)
            if (result.optInt("spk_frames", 0) < com.example.voice.OwnerSpeakerPolicy.MIN_SPEAKER_FRAMES) return@synchronized null
            val values = result.optJSONArray("spk") ?: return@synchronized null
            if (values.length() !in 64..512) return@synchronized null
            com.example.voice.OwnerSpeakerPolicy.normalized(DoubleArray(values.length()) { values.optDouble(it, Double.NaN) })
        } finally { recognizer.close() }
    }

    private fun read(context: Context): List<DoubleArray> {
        val encrypted = profile(context).openRead().use {
            require(it.available() in 1..64_000)
            val bytes = it.readBytes()
            require(bytes.size in 1..64_000)
            bytes.toString(Charsets.UTF_8)
        }
        val array = JSONArray(com.example.security.KeystoreCryptoManager.decryptStrict(encrypted))
        require(array.length() == com.example.voice.OwnerSpeakerPolicy.ENROLLMENT_SAMPLES)
        return List(array.length()) { i ->
            val vector = array.getJSONArray(i)
            require(vector.length() in 64..512)
            DoubleArray(vector.length()) { vector.getDouble(it) }
        }.also { require(com.example.voice.OwnerSpeakerPolicy.validEnrollment(it)) }
    }

    // Called on a background worker only. A missing/corrupt profile or native error never matches.
    fun verify(context: Context, pcm: ByteArray): Boolean = try {
        if (!enabled(context)) false
        else {
            val samples = read(context)
            val candidate = extract(context, pcm)
            candidate != null && enabled(context) && com.example.voice.OwnerSpeakerPolicy.matches(samples, candidate)
        }
    } catch (_: Exception) { false } catch (_: LinkageError) { false }

    @SuppressLint("MissingPermission")
    suspend fun enroll(context: Context, permissionAllowed: () -> Boolean): String {
        val app = context.applicationContext
        if (!authorized(app) || !permissionAllowed()) return "Unlock JARVIS and allow the microphone first."
        val owner = Any()
        com.example.control.AgentHudBus.setMainMicBusy(true, owner)
        try {
            OnlineBackgroundVoiceService.yieldToForeground(app)
            return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val clips = List(com.example.voice.OwnerSpeakerPolicy.ENROLLMENT_SAMPLES) {
                    ByteArray(com.example.voice.OwnerSpeakerPolicy.ENROLLMENT_BYTES)
                }
                try {
                    val leaseDeadline = SystemClock.elapsedRealtime() + 2_000L
                    while (!VoiceMic.lease.acquire(owner, "Owner voice enrollment")) {
                        check(authorized(app) && permissionAllowed() && SystemClock.elapsedRealtime() < leaseDeadline) {
                            "Stop the current voice session before enrollment."
                        }
                        delay(40L)
                    }
                    try {
                        check(authorized(app) && permissionAllowed()) { "Microphone unavailable" }
                        val minimum = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                        check(minimum > 0)
                        val recorder = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000,
                            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(32_000, minimum))
                        try {
                            check(recorder.state == AudioRecord.STATE_INITIALIZED)
                            recorder.startRecording()
                            check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING)
                            val deadline = SystemClock.elapsedRealtime() + 20_000L
                            for (clip in clips) {
                                var used = 0
                                while (used < clip.size) {
                                    currentCoroutineContext().ensureActive()
                                    check(authorized(app) && permissionAllowed() && SystemClock.elapsedRealtime() < deadline) {
                                        "Enrollment stopped or timed out."
                                    }
                                    val n = recorder.read(clip, used, minOf(640, clip.size - used), AudioRecord.READ_NON_BLOCKING)
                                    check(n >= 0 && n % 2 == 0 && n <= clip.size - used) { "Microphone read failed" }
                                    if (n == 0) delay(10L) else used += n
                                }
                            }
                        } finally {
                            runCatching { recorder.stop() }
                            recorder.release()
                        }
                    } finally { VoiceMic.lease.release(owner) }
                    val vectors = clips.map {
                        currentCoroutineContext().ensureActive()
                        extract(app, it) ?: error("Not enough clear speech. Speak continuously in a quiet room for 12 seconds.")
                    }
                    check(com.example.voice.OwnerSpeakerPolicy.validEnrollment(vectors)) { "Samples did not match. Enroll again using only your voice." }
                    check(authorized(app) && permissionAllowed()) { "Enrollment cancelled" }
                    val json = JSONArray()
                    vectors.forEach { vector -> json.put(JSONArray().apply { vector.forEach { put(it) } }) }
                    val encrypted = com.example.security.KeystoreCryptoManager.encrypt(json.toString())
                    val atomic = profile(app)
                    val stream = atomic.startWrite()
                    try {
                        stream.write(encrypted.toByteArray(Charsets.UTF_8))
                        currentCoroutineContext().ensureActive()
                        check(authorized(app) && permissionAllowed()) { "Enrollment cancelled" }
                        atomic.finishWrite(stream)
                    } catch (e: Throwable) {
                        atomic.failWrite(stream)
                        throw e
                    }
                    "Owner filter enrolled. Start a new Live session. Speak a short phrase for 3 seconds to interrupt."
                } finally { clips.forEach { it.fill(0) } }
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { return e.message?.take(160) ?: "Enrollment failed; existing profile unchanged." }
        catch (_: LinkageError) { return "Local speaker model unavailable." }
        finally {
            VoiceMic.lease.release(owner)
            com.example.control.AgentHudBus.setMainMicBusy(false, owner)
            OnlineBackgroundVoiceService.foregroundReleased()
        }
    }

    suspend fun remove(context: Context): Boolean = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        if (!visibleUnlocked(context)) return@withContext false
        profile(context).delete()
        val removed = !enabled(context)
        synchronized(modelLock) {
            runCatching { speakerModel?.close() }; speakerModel = null
            runCatching { speechModel?.close() }; speechModel = null
        }
        removed
    }
}
