package com.example.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaDataSource
import android.media.MediaPlayer
import android.media.SoundPool
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlin.math.sin

/** Local pre-generated wake acknowledgment with chime fallback. No provider requests on wake. */
object PreloadedAckPlayer {

    private val main = Handler(Looper.getMainLooper())
    private var soundPool: SoundPool? = null
    private var soundId = 0
    private var soundReady = false
    private var premiumId = 0
    @Volatile var premiumAckReady = false
        private set
    private var premiumDurationMs = 0L
    @Volatile private var selectedVoice = "Puck"
    private var loadedVoice = ""
    private var premiumLoadSucceeded = false
    private var refreshPremiumPending = false
    private fun premiumFile(context: Context, voice: String = selectedVoice) =
        java.io.File(context.applicationContext.noBackupFilesDir, AckCachePolicy.premiumFileName(voice))

    // Voice-specific cache identity; don't unload an active SoundPool stream.
    fun selectVoice(context: Context, voice: String) {
        val normalized = VoiceSpeechPolicy.geminiVoice(voice)
        selectedVoice = normalized
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { if (selectedVoice == normalized) selectVoice(context.applicationContext, normalized) }
            return
        }
        if (loadedVoice != normalized || refreshPremiumPending) {
            premiumAckReady = false
            if (com.example.control.AgentHudBus.isTtsBusy.value) return
            val pool = soundPool
            if (premiumId != 0) runCatching { pool?.unload(premiumId) }
            premiumId = 0
            premiumLoadSucceeded = false
            refreshPremiumPending = false
            loadedVoice = normalized
            if (pool != null) loadPremium(context, pool)
        } else {
            premiumAckReady = premiumId != 0 && premiumLoadSucceeded
        }
    }

    private fun loadPremium(context: Context, pool: SoundPool) {
        if (premiumId != 0) return
        premiumLoadSucceeded = false
        premiumAckReady = false
        val file = premiumFile(context)
        val bytes = runCatching { file.takeIf { it.length() in 46L..AckCachePolicy.MAX_PREMIUM_BYTES }?.readBytes() }.getOrNull()
        val duration = AckCachePolicy.premiumDurationMs(bytes) ?: return
        premiumDurationMs = duration
        loadedVoice = selectedVoice
        premiumId = runCatching { pool.load(file.absolutePath, 1) }.getOrDefault(0)
    }

    /** Foreground consent-gated preparation of a fixed phrase; never microphone input. */
    suspend fun installPremiumAck(context: Context, bytes: ByteArray, voice: String = selectedVoice): Boolean {
        if (AckCachePolicy.premiumDurationMs(bytes) == null) return false
        val stored = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val atomic = android.util.AtomicFile(premiumFile(context, voice))
                val stream = atomic.startWrite()
                try { stream.write(bytes); atomic.finishWrite(stream) }
                catch (e: Exception) { atomic.failWrite(stream); throw e }
                true
            }.getOrDefault(false)
        }
        if (!stored) return false
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
            if (VoiceSpeechPolicy.geminiVoice(voice) != selectedVoice) return@withContext false
            refreshPremiumPending = true
            selectVoice(context, voice)
            if (refreshPremiumPending) return@withContext false // An active acknowledgement must finish first.
            prepareSoundPool(context)
            val pool = soundPool ?: return@withContext false
            if (premiumId == 0) loadPremium(context, pool)
            repeat(20) {
                if (premiumAckReady) return@withContext true
                kotlinx.coroutines.delay(50L)
            }
            premiumAckReady
        }
    }
    // Locally synthesized 684 ms female-style fixed phrase; no network on wake.
    private val fridayAckBytes by lazy {
        android.util.Base64.decode("//MoxAANInKgc0gQAA8ABhHd3d3gOAFwFwbi7v6O73f+c///////////nf///znf5DnO//6EOc75CAAGBiz+H8EFotttttAA//MoxAYOqhMiX4sQAgAAALRGrIAOP7KhySyGF55ztWZNtjf//////////+v61Z//+T6XHiPKLb1zbwfec07CfdySGe1/4AES//MoxAYOgU7+W89oAsf+izXNTDMhixBR1/DCoCcGHGux28dXCuF4J5sin//////7/W6i47OazPLFHYbD9Zb/9RoVqV7//yAM//MoxAcN+U8eXD4Kxj34nfm54CgRfiGe5hNAbMs2/9vBXAQPFzNz/zt9UFDN4QaJm7znCAfOYq7//////zOQAgz//kB/L2/k//MoxAoPMSbmWFhZJAr/u+SIWx6L7DADY6yaeRprg8CY7XKJDD/C/2x6ZbXL1SFUAJlb+VESf/9Yi///KxM0Udt5MtvqAwDg//MoxAgO+JLeXlmGJCZ3yjhI8G2fhgyC7D9WGzGX0NCIZFhY8MQ83VZYoC///Smpv///MLfZN3OBdQ84XaZduEBxS22SSOMC//MoxAcOMHLmWBsGTrA5hpXJ+OVs+5VMBhr7OaxAMediLPFjaGiJ8SmUFQmAQF+w6pJdyyRhOSFulv////hqDkkkkkjA6i2R//MoxAkM2ML6WAvYNrLkro3zSOSBCVq9bS3CrIcYijXrGzsAcjnjeewSDA83Nsvf90WYCYz9/XV85OuOBhbfAJNXLQYMSl6b//MoxBAMuM7YwjmSbCAFzksdYrMmkOMFwTDYwo1S7czX////+QHm6/8RlEp+se8wFljpeABVhwKUOjfaSwjEXeoILN/kYU3y//MoxBgM8NcSPBISPva/pROJcXzig6eRUwwJf////6Lhn+u9zm9S7r5IRFWAEsBqRYbhK3uDlLvLSJVXiLIzXiyaETGZyoGC//MoxB8MOLb2xjmGUGaNt/////1Q2h/8pYpXqSVtLyrYtaAKCyqAK1kuwBI/ukRioCACRmFLIo+LRw2TEyKSQJjAfZf////6//MoxCkMiL7Z4CpMQNR5V/+Vur9zDSoYEzCeQh5C5h97NEJ4p/wk5h5P8RSN+v///6kP//11//t/p27VZWBNIB7PjnC59QGN//MoxDELur7NUggFwaKR3YAAYL4vIa8xfRHXuhTk3hTKGsnmeKY6jWudZV///9dv/oWPamwKTgqwwFirWeWVAF3stltkyDKW//MoxD0M0PbSXgBGNKNAwC8TjH4AKKDsTNIDEShUe4OMOEgqdXEX1u/a9Bb5XO+tyzP//zvDXUjN1AWWqr80ytIkAW7kkVNq//MoxEQNAJ7uXAFGTuZhuSTYuChY7g54qAt////9aj0RI6pxtcl1S0OpqWBHKOKcUQDAF1SA//7IiL///////6tWzK6TIyov//MoxEsM8NJ8AACQDEbQ+9rnuyMqM4Nkt7boQWKtigqxU+EQg4eIVVL9HP+dwdjP4SWHXESvylpXdz2q8xvXzz/7f//f/3////MoxFIMqiqIX0AQAP/bfbekws/18/7dry9cTMMu5hjRVQwziov51GKNBuNUWBtRgfhyMHsO0dQ/BqeJghDw0G46I2kkVjtZ//MoxFoXCxJkAYFAATXTVf//MP8Qv//Uv8xs3//////ob///+Y2Z9SlqVuUrylzBhTBRwrkV2T+BTYLyKb//C/wpTEFNRTMu//MoxDgMcmoIAcEQATEwMFVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVVV", android.util.Base64.NO_WRAP)
    }
    private fun localAckBytes() = if (selectedVoice == "Aoede") fridayAckBytes else ramAckCache
    private const val ACK_PLAYBACK_RATE = 1f
    private const val ACK_HANDOFF_MS = 900L
    private val ackAttributes = AudioAttributes.Builder()
        .setUsage(if (Build.VERSION.SDK_INT >= 26) AudioAttributes.USAGE_ASSISTANT else AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()

    // A single app-scoped predecoded clip; no network or TTS on wake.
    private fun prepareSoundPool(context: Context) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { prepareSoundPool(context.applicationContext) }
            return
        }
        if (soundPool != null) return
        runCatching {
            val pool = SoundPool.Builder().setMaxStreams(1).setAudioAttributes(ackAttributes).build()
            soundPool = pool
            pool.setOnLoadCompleteListener { loadedPool, id, status ->
                if (loadedPool === soundPool && id == premiumId && premiumId != 0) {
                    premiumLoadSucceeded = status == 0
                    premiumAckReady = premiumLoadSucceeded && loadedVoice == selectedVoice && !refreshPremiumPending
                    if (status != 0) premiumId = 0
                } else if (loadedPool === soundPool && id == soundId) {
                    soundReady = status == 0
                    if (!soundReady) {
                        com.example.security.CrashRecoveryHandler.recordAudioFocus("Wake acknowledgement: preload failed ($status)")
                        main.post {
                            if (soundPool === loadedPool) {
                                runCatching { loadedPool.release() }
                                soundPool = null
                                premiumId = 0
                                premiumLoadSucceeded = false
                                premiumAckReady = false
                            }
                        }
                    }
                }
            }
            soundId = pool.load(context.applicationContext, com.example.R.raw.yes_boss, 1)
            check(soundId != 0) { "SoundPool failed to queue local acknowledgement" }
            loadPremium(context, pool)
        }.onFailure {
            runCatching { soundPool?.release() }
            soundPool = null
            soundReady = false
            premiumId = 0
            premiumLoadSucceeded = false
            premiumAckReady = false
        }
    }

    // SoundPool has no completion callback. CI verifies the clip is <=800ms.
    // Allow the verified <=800ms clip and 100ms output drain margin before mic handoff.
    @Suppress("DEPRECATION")
    private fun playPreloaded(context: Context, detectedAt: Long, onDone: () -> Unit, retryFocus: Boolean = true): Boolean {
        val pool = soundPool ?: return false
        val premium = premiumAckReady && premiumId != 0 && loadedVoice == selectedVoice
        if (!premium && (selectedVoice == "Aoede" || !soundReady)) return false
        val clipId = if (premium) premiumId else soundId
        val playbackRate = if (premium) 1f else ACK_PLAYBACK_RATE
        val handoffMs = if (premium) premiumDurationMs + 25L else ACK_HANDOFF_MS
        val audio = context.applicationContext.getSystemService(AudioManager::class.java) ?: return false
        val owner = Any()
        var stream = 0
        var done = false
        var request: AudioFocusRequest? = null
        var completion: Runnable? = null
        lateinit var listener: AudioManager.OnAudioFocusChangeListener
        fun clear() {
            completion?.let { main.removeCallbacks(it) }
            if (stream != 0) runCatching { pool.stop(stream) }
            if (Build.VERSION.SDK_INT >= 26) request?.let { runCatching { audio.abandonAudioFocusRequest(it) } }
            else runCatching { audio.abandonAudioFocus(listener) }
            com.example.control.AgentHudBus.setTtsBusy(owner, false, applyEchoCooldown = false)
        }
        fun finish() {
            if (done) return
            done = true
            clear()
            onDone()
        }
        listener = AudioManager.OnAudioFocusChangeListener { change ->
            if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) main.post { finish() }
        }
        return try {
            val granted = if (Build.VERSION.SDK_INT >= 26) {
                val r = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(ackAttributes).setOnAudioFocusChangeListener(listener, main).build()
                request = r
                audio.requestAudioFocus(r)
            } else audio.requestAudioFocus(listener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            if (granted != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                com.example.security.CrashRecoveryHandler.recordAudioFocus("Wake acknowledgement: audio focus denied" + if (retryFocus) " — retrying once" else " — skipped safely")
                usingCachedLocalAudio = false
                if (retryFocus) {
                    done = true
                    clear()
                    com.example.control.AgentHudBus.setTtsBusy(owner, true)
                    main.postDelayed({
                        try {
                            if (!playPreloaded(context, detectedAt, onDone, retryFocus = false)) {
                                playCachedMp3(context, localAckBytes(), detectedAt, onDone)
                            }
                        } finally {
                            com.example.control.AgentHudBus.setTtsBusy(owner, false, applyEchoCooldown = false)
                        }
                    }, 100L)
                } else finish()
                true
            } else {
                com.example.control.AgentHudBus.setTtsBusy(owner, true)
                stream = pool.play(clipId, 1f, 1f, 1, 0, playbackRate)
                if (stream == 0) {
                    done = true
                    clear()
                    false
                } else {
                    usingCachedLocalAudio = true
                    lastUsedPremiumAck = premium
                    lastMeasuredAckMs = (SystemClock.elapsedRealtime() - detectedAt).coerceAtLeast(1L)
                    if (detectedAt > 0L) com.example.ai.MasterIntelligenceCore.recordVoiceAckScheduled(SystemClock.elapsedRealtime() - detectedAt)
                    com.example.security.CrashRecoveryHandler.recordAudioFocus("Wake acknowledgement: SoundPool audio focus granted")
                    com.example.ai.MasterIntelligenceCore.recordSuccess(com.example.ai.EngineId.VOICE,
                        lastMeasuredAckMs, "${if (premium) "Premium cached" else "Bundled"} Yes Boss scheduled (${lastMeasuredAckMs}ms)")
                    completion = Runnable { finish() }.also { main.postDelayed(it, handoffMs) }
                    true
                }
            }
        } catch (error: Exception) {
            if (done) true else {
                done = true
                clear()
                false
            }
        }
    }

    @Volatile var lastMeasuredAckMs: Long = 0L
        private set

    @Volatile var usingCachedLocalAudio: Boolean = false
        private set
    @Volatile var lastUsedPremiumAck = false
        private set

    // Fixed, locally generated English "Yes boss." (eSpeak, 0.684s mono MP3).
    // Keep the small asset in this existing source file; no TTS or network call on wake.
    private const val YES_BOSS_MP3 = "//MoxAANCAKxlUAAAAKBapQwIIAgCCnTgIA+fB8HwcBCUBAHwfB8HwcBA5IA/wICDhBA4Pg+8oc/l/8oCBzf/ggqrAv/AAEH//MoxAYOEhrdiYkQAEFR71UCIiVG3vJTaEXVWfd////////pEL0OVOijrXcjMp1QgzpcgRw45Uupzs//B++G6hqZNGAOiDQB//MoxAgPQXbuX884AP9kd/KKcPVWY58il2iDDHGq2OzzWNGf////0V44aN3Hwdkrk85pz9+r1JwE4O/6jhJ//sWNNSM2EIAh//MoxAYNkRb5ulYOxsMDMX8Y6jKYHpFikF0yGVLBhwZZDTP6bMUFamf/1Q24QDGPvic7Hv+xZ5Tv/22equo0AKbQgAgAmGKl//MoxAoPUQbxvAHYEh8llSNVvTQP4vTmSlITD69yUfXijmbzN//Fm8squSIwIB9jDOZSjzxL/5UaKf/3r/4be6pv2hd1UOeU//MoxAcNsO7MAEgFBL3HLIUVpAGE0Uibdv//0DFZQESHQl/9UQw0z/8RHv6HJQc+FpQMASQECJQPrB8fqmAIBABIB/T/9L////MoxAsPqxrZp0I4AOb//////////////////p+6TD0Sd6oHC8XA8Gg0HxWAwAUmJxKHXEsbiosIh5w8dOVR1E1gWCAUCgUC//MoxAcOopsCXYIQAoFAtGFAA/wjl6/Vf6KYT/saRf/o2X/98tn//1yi3Mq11//v3ndnOF////RJDtHFMTMe2SWG/a1juF6n//MoxAcNcPrIAY9QAIqZpVt+fiojFVwkAgGgtAgBt4XhrxND4RZb+0/6GfLHEd8/sMVAMwi+np0s/V+tZ2dt1KIQGqTtCiZG//MoxAwNeMrUAYZIAAIjPGzBsIiJAqaNePFQrUmBzE/+KZb+IT3/9/5DuEbaQKx8P1+414sRMLJHa7wDcAA9B8EJod9BO4YM//MoxBENALcWP8MYAgBG4aCHWiRYuQjJAyDOAhFHNs2z//+qgu78IphE2yBwwG1IqBQgAEMKPJtI9jcPjsl5CpEVcYNYg3te//MoxBgMwLLh+jmSTJDyi7YXHUBh4O2f//9RhoHu7C8aAS9jB54AmOkYAjAH536sMS5VNP6WmEmA0RASpABYhkVlMQYMQWUP//MoxCANKY7lXUYQAHLv//////+h1CvFMn84xTnJVCaQPS/7/SgQP23wAL6aeLESMhNiqzbZvUhEFsC5iZDmDUDtLhmOFbmw//MoxCYWqlLdlYloAewyMjIwLzjtE+HxT5UcfHMdV////X/f9azqDdSZ82T1nTsyLzUkWMjF3QV/vUbGzfskYmtKQw8M/MP8//MoxAYOIK7dlYIYAL9QAEXwjeONNwKCh39jIpM/bNQs2/qfZ5XZ4VzJ5mhaWx4of9M/spOSH/idEU0nA0LCegBIBBJJBI2g//MoxAgPEarYfYAQAAD/y9n/9Nn+6DLWi/T22Si//kM6s/uKISU3aMoJ2puOPAjVIStYCS4qCQsRbMKpXbuBUKIqFtKP//////MoxAYNEvqMG8AQAflKWUpWQwEBFmM/6/yl0MY39eUpWmMX6GN///6lKX/+UpaG/qylKWYCAgIuQUNqTEFNRTMuMTAwqqqq//MoxAwAAANIAAAAAKqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqq//MoxEcAAANIAAAAAKqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqq"
    private val ramAckCache: ByteArray by lazy {
        android.util.Base64.decode(YES_BOSS_MP3, android.util.Base64.NO_WRAP)
    }
    private val _spokenReady = kotlinx.coroutines.flow.MutableStateFlow(false)
    val spokenReady: kotlinx.coroutines.flow.StateFlow<Boolean> = _spokenReady
    @Volatile var predictiveReady: Boolean = false
        private set(value) {
            field = value
            _spokenReady.value = value
        }

    private const val CHIME_SAMPLE_RATE = 44_100
    private const val CHIME_SAMPLES = 11_907
    // Recovered Elite CAM 90ms + 20ms silence + 160ms two-tone envelope.
    private val warmChimePcm: ShortArray by lazy {
        ShortArray(CHIME_SAMPLES) { i ->
            val value = when {
                i < 3969 -> {
                    val t = i.toDouble() / CHIME_SAMPLE_RATE
                    val attack = (i / 352.0).coerceAtMost(1.0)
                    val decay = ((3969 - i) / 1323.0).coerceIn(0.0, 1.0)
                    (sin(t * 7380.606452931574) * 0.3 + sin(t * 3690.303226465787)) * decay * attack * 22000.0
                }
                i < 4851 -> 0.0
                else -> {
                    val n = i - 4851
                    val t = n.toDouble() / CHIME_SAMPLE_RATE
                    val attack = (n / 264.0).coerceAtMost(1.0)
                    val decay = ((7056 - n) / (7056 * 0.75)).coerceIn(0.0, 1.0)
                    (sin(t * 16587.609210954106) * 0.15 + sin(t * 11058.406140636072) * 0.35 +
                        sin(t * 5529.203070318036)) * attack * decay * decay * 25000.0
                }
            }
            value.toInt().coerceIn(-32767, 32767).toShort()
        }
    }

    fun preparePredictiveReadiness(context: Context) {
        warmChimePcm.size
        fridayAckBytes.size
        prepareSoundPool(context)
        predictiveReady = runCatching { ramAckCache.size == 1368 }.getOrDefault(false)
    }

    fun warmLocalAckCache(context: Context) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { warmLocalAckCache(context.applicationContext) }
            return
        }
        selectVoice(context, selectedVoice)
        preparePredictiveReadiness(context)
        if (!refreshPremiumPending && premiumId == 0 && !com.example.control.AgentHudBus.isTtsBusy.value) {
            soundPool?.let { loadPremium(context, it) }
        }
    }

    fun playWakeChime(context: Context, detectedAtMs: Long, onDone: () -> Unit) {
        lastMeasuredAckMs = 0L
        lastUsedPremiumAck = false
        playInstantChime(context, detectedAtMs, onDone)
    }

    fun playImmediateAck(
        context: Context,
        languageTag: String,
        wakeDetectedAtElapsedMs: Long = SystemClock.elapsedRealtime(),
        onDone: () -> Unit
    ) {
        val play = Runnable {
            lastMeasuredAckMs = 0L
            lastUsedPremiumAck = false
            // Try the already decoded clip before doing any disk-backed preload work.
            // The service and configure() normally warm this before wake.
            if (playPreloaded(context, wakeDetectedAtElapsedMs, onDone)) return@Runnable
            selectVoice(context, selectedVoice)
            preparePredictiveReadiness(context)
            usingCachedLocalAudio = predictiveReady
            if (playPreloaded(context, wakeDetectedAtElapsedMs, onDone)) return@Runnable
            // Fixed local audio fallback if SoundPool is still loading.
            if (predictiveReady) playCachedMp3(context, localAckBytes(), wakeDetectedAtElapsedMs, onDone)
            else playInstantChime(context, wakeDetectedAtElapsedMs, onDone)
        }
        if (Looper.myLooper() == Looper.getMainLooper()) play.run() else main.post(play)
    }

    private fun playCachedMp3(context: Context, bytes: ByteArray, wakeDetectedAtMs: Long, onDone: () -> Unit, allowChimeFallback: Boolean = true) {
        main.post {
            val player = runCatching { MediaPlayer() }.getOrElse {
                usingCachedLocalAudio = false
                if (allowChimeFallback) playInstantChime(context, wakeDetectedAtMs, onDone) else onDone()
                return@post
            }
            com.example.control.AgentHudBus.setTtsBusy(player, true)
            var finished = false
            var started = false
            var prepareTimer: Runnable? = null
            var completionTimer: Runnable? = null
            val audio = context.applicationContext.getSystemService(AudioManager::class.java)
            var focusRequest: AudioFocusRequest? = null
            var legacyListener: AudioManager.OnAudioFocusChangeListener? = null
            fun doneOnce(failed: Boolean = false) {
                if (finished) return
                finished = true
                prepareTimer?.let { main.removeCallbacks(it) }
                completionTimer?.let { main.removeCallbacks(it) }
                runCatching { player.release() }
                @Suppress("DEPRECATION") // Required for API 24–25.
                if (Build.VERSION.SDK_INT >= 26) focusRequest?.let { runCatching { audio.abandonAudioFocusRequest(it) } }
                else legacyListener?.let { runCatching { audio.abandonAudioFocus(it) } }
                focusRequest = null
                legacyListener = null
                com.example.control.AgentHudBus.setTtsBusy(player, false, applyEchoCooldown = false)
                if (failed && !started) {
                    usingCachedLocalAudio = false
                    if (allowChimeFallback) {
                        playInstantChime(context, wakeDetectedAtMs, onDone)
                        return
                    }
                }
                onDone()
            }
            runCatching {
                val attrs = ackAttributes
                val listener = AudioManager.OnAudioFocusChangeListener { change ->
                    if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) main.post { doneOnce() }
                }
                @Suppress("DEPRECATION")
                val granted = if (Build.VERSION.SDK_INT >= 26) {
                    val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                        .setAudioAttributes(attrs).setOnAudioFocusChangeListener(listener, main).build()
                    focusRequest = request
                    audio.requestAudioFocus(request)
                } else {
                    legacyListener = listener
                    audio.requestAudioFocus(listener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                }
                if (granted != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                    com.example.security.CrashRecoveryHandler.recordAudioFocus("Wake acknowledgement: audio focus denied")
                    usingCachedLocalAudio = false
                    doneOnce(); return@post
                }
                com.example.security.CrashRecoveryHandler.recordAudioFocus("Wake acknowledgement: audio focus granted")
                player.setAudioAttributes(attrs)
                player.setDataSource(object : MediaDataSource() {
                    override fun getSize(): Long = bytes.size.toLong()
                    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
                        if (position < 0 || position >= bytes.size) return -1
                        val n = minOf(size, bytes.size - position.toInt())
                        bytes.copyInto(buffer, offset, position.toInt(), position.toInt() + n)
                        return n
                    }
                    override fun close() {}
                })
                player.setOnPreparedListener { mp ->
                    if (!finished) {
                        prepareTimer?.let { main.removeCallbacks(it) }
                        runCatching {
                            completionTimer?.let { main.removeCallbacks(it) }
                            completionTimer = Runnable { doneOnce() }.also { main.postDelayed(it, ((mp.duration / ACK_PLAYBACK_RATE).toLong() + 750L).coerceIn(1000L, 4000L)) }
                            if (Build.VERSION.SDK_INT >= 23 && allowChimeFallback) {
                                runCatching { mp.playbackParams = mp.playbackParams.setSpeed(ACK_PLAYBACK_RATE).setPitch(1f) }
                            }
                            mp.start()
                            started = true
                            val elapsed = (SystemClock.elapsedRealtime() - wakeDetectedAtMs).coerceAtLeast(1L)
                            lastMeasuredAckMs = elapsed
                            if (allowChimeFallback && wakeDetectedAtMs > 0L) com.example.ai.MasterIntelligenceCore.recordVoiceAckScheduled(SystemClock.elapsedRealtime() - wakeDetectedAtMs)
                            com.example.ai.MasterIntelligenceCore.recordSuccess(
                                com.example.ai.EngineId.VOICE, elapsed,
                                if (allowChimeFallback) "Yes Boss playback scheduled (${elapsed}ms)" else "Chime playback scheduled (${elapsed}ms)"
                            )
                        }.onFailure { doneOnce(true) }
                    }
                }
                player.setOnCompletionListener { doneOnce() }
                player.setOnErrorListener { _, _, _ -> doneOnce(true); true }
                prepareTimer = Runnable { if (!started) doneOnce(true) }.also {
                    main.postDelayed(it, 750L)
                }
                completionTimer = Runnable { doneOnce(!started) }.also {
                    main.postDelayed(it, if (allowChimeFallback) 2_000L else 1_000L)
                }
                player.prepareAsync()
            }.onFailure { doneOnce(true) }
        }
    }

    private fun playInstantChime(context: Context, wakeDetectedAtMs: Long, onDone: () -> Unit) {
        main.post {
            usingCachedLocalAudio = false
            val audio = context.applicationContext.getSystemService(AudioManager::class.java) ?: run { onDone(); return@post }
            var track: AudioTrack? = null
            var request: AudioFocusRequest? = null
            var listener: AudioManager.OnAudioFocusChangeListener? = null
            var done = false
            var poll: Runnable? = null
            fun finish() {
                if (done) return
                done = true
                poll?.let { main.removeCallbacks(it) }
                track?.let { t ->
                    runCatching { t.stop() }
                    runCatching { t.release() }
                    com.example.control.AgentHudBus.setTtsBusy(t, false, applyEchoCooldown = false)
                }
                @Suppress("DEPRECATION") // Required for API 24–25.
                if (Build.VERSION.SDK_INT >= 26) request?.let { runCatching { audio.abandonAudioFocusRequest(it) } }
                else listener?.let { runCatching { audio.abandonAudioFocus(it) } }
                onDone()
            }
            runCatching {
                val attrs = AudioAttributes.Builder()
                    .setUsage(if (Build.VERSION.SDK_INT >= 26) AudioAttributes.USAGE_ASSISTANT else AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
                val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
                    if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) main.post { finish() }
                }
                listener = focusListener
                @Suppress("DEPRECATION")
                val granted = if (Build.VERSION.SDK_INT >= 26) {
                    val r = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                        .setAudioAttributes(attrs).setOnAudioFocusChangeListener(focusListener, main).build()
                    request = r
                    audio.requestAudioFocus(r)
                } else audio.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                if (granted != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) { finish(); return@post }
                val pcm = warmChimePcm
                val t = AudioTrack.Builder().setAudioAttributes(attrs)
                    .setAudioFormat(AudioFormat.Builder().setSampleRate(CHIME_SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                    .setBufferSizeInBytes(pcm.size * 2).setTransferMode(AudioTrack.MODE_STATIC).build()
                track = t
                check(t.state == AudioTrack.STATE_NO_STATIC_DATA || t.state == AudioTrack.STATE_INITIALIZED)
                check(t.write(pcm, 0, pcm.size) == pcm.size && t.state == AudioTrack.STATE_INITIALIZED)
                com.example.control.AgentHudBus.setTtsBusy(t, true)
                t.play()
                check(t.playState == AudioTrack.PLAYSTATE_PLAYING)
                val deadline = SystemClock.elapsedRealtime() + 1_000L
                poll = object : Runnable {
                    override fun run() {
                        if (done) return
                        val played = runCatching { t.playbackHeadPosition }.getOrDefault(0)
                        // Playback-head advancement is a device playback proxy, not an acoustic measurement.
                        if (played > 0 && lastMeasuredAckMs == 0L) {
                            lastMeasuredAckMs = (SystemClock.elapsedRealtime() - wakeDetectedAtMs).coerceAtLeast(1L)
                        }
                        if (played >= pcm.size || SystemClock.elapsedRealtime() >= deadline) finish()
                        else main.postDelayed(this, 10L)
                    }
                }
                main.post(poll!!)
            }.onFailure {
                com.example.security.CrashRecoveryHandler.reportEngineFailure("Local wake chime", it)
                finish()
            }
        }
    }

}
