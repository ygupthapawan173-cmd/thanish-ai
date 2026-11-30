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
import kotlin.math.PI
import kotlin.math.sin

/** Local pre-generated wake acknowledgment with chime fallback. No provider requests on wake. */
object PreloadedAckPlayer {

    private val main = Handler(Looper.getMainLooper())
    private var soundPool: SoundPool? = null
    private var soundId = 0
    private var soundReady = false
    private val ackAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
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
                if (loadedPool === soundPool && id == soundId) {
                    soundReady = status == 0
                    if (!soundReady) {
                        com.example.security.CrashRecoveryHandler.recordAudioFocus("Wake acknowledgement: preload failed ($status)")
                        main.post {
                            if (soundPool === loadedPool) {
                                runCatching { loadedPool.release() }
                                soundPool = null
                            }
                        }
                    }
                }
            }
            soundId = pool.load(context.applicationContext, com.example.R.raw.yes_boss, 1)
            check(soundId != 0) { "SoundPool failed to queue local acknowledgement" }
        }.onFailure {
            runCatching { soundPool?.release() }
            soundPool = null
            soundReady = false
        }
    }

    // SoundPool has no completion callback. CI verifies the clip is <=800ms.
    // The 900ms handoff includes a short tail before the command mic starts.
    @Suppress("DEPRECATION")
    private fun playPreloaded(context: Context, detectedAt: Long, onDone: () -> Unit, retryFocus: Boolean = true): Boolean {
        val pool = soundPool ?: return false
        if (!soundReady) return false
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
            com.example.control.AgentHudBus.setTtsBusy(owner, false)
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
                usingCachedSarvamAudio = false
                if (retryFocus) {
                    done = true
                    clear()
                    com.example.control.AgentHudBus.setTtsBusy(owner, true)
                    main.postDelayed({
                        try {
                            if (!playPreloaded(context, detectedAt, onDone, retryFocus = false)) {
                                playCachedMp3(context, ramAckCache, detectedAt, onDone)
                            }
                        } finally {
                            com.example.control.AgentHudBus.setTtsBusy(owner, false)
                        }
                    }, 100L)
                } else finish()
                true
            } else {
                com.example.control.AgentHudBus.setTtsBusy(owner, true)
                stream = pool.play(soundId, 1f, 1f, 1, 0, 1f)
                if (stream == 0) {
                    done = true
                    clear()
                    false
                } else {
                    usingCachedSarvamAudio = true
                    lastMeasuredAckMs = (SystemClock.elapsedRealtime() - detectedAt).coerceAtLeast(1L)
                    com.example.security.CrashRecoveryHandler.recordAudioFocus("Wake acknowledgement: SoundPool audio focus granted")
                    com.example.ai.MasterIntelligenceCore.recordSuccess(com.example.ai.EngineId.VOICE,
                        lastMeasuredAckMs, "Preloaded Yes Boss scheduled (${lastMeasuredAckMs}ms)")
                    completion = Runnable { finish() }.also { main.postDelayed(it, 900L) }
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

    @Volatile var usingCachedSarvamAudio: Boolean = false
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

    private val warmChimePcm: ShortArray by lazy {
        val sampleRate = 22050
        val count = (sampleRate * 0.22).toInt()
        ShortArray(count) { i ->
            val t = i.toDouble() / sampleRate
            val env = kotlin.math.sin(PI * i / count)
            val freq = if (i < count / 2) 680.0 else 920.0
            (sin(2.0 * PI * freq * t) * env * 9000.0).toInt().toShort()
        }
    }

    fun preparePredictiveReadiness(context: Context) {
        warmChimePcm.size
        prepareSoundPool(context)
        predictiveReady = runCatching { ramAckCache.size == 1368 }.getOrDefault(false)
    }

    fun warmLocalAckCache(context: Context, english: String, speaker: Int) {
        preparePredictiveReadiness(context)
    }

    fun playImmediateAck(
        context: Context,
        languageTag: String,
        wakeDetectedAtElapsedMs: Long = SystemClock.elapsedRealtime(),
        onDone: () -> Unit
    ) {
        val play = Runnable {
            lastMeasuredAckMs = 0L
            preparePredictiveReadiness(context)
            usingCachedSarvamAudio = predictiveReady
            if (playPreloaded(context, wakeDetectedAtElapsedMs, onDone)) return@Runnable
            // Fixed local audio fallback if SoundPool is still loading.
            if (predictiveReady) playCachedMp3(context, ramAckCache, wakeDetectedAtElapsedMs, onDone)
            else playInstantChime(context, wakeDetectedAtElapsedMs, onDone)
        }
        if (Looper.myLooper() == Looper.getMainLooper()) play.run() else main.post(play)
    }

    private fun playCachedMp3(context: Context, bytes: ByteArray, wakeDetectedAtMs: Long, onDone: () -> Unit, allowChimeFallback: Boolean = true) {
        main.post {
            val player = runCatching { MediaPlayer() }.getOrElse {
                usingCachedSarvamAudio = false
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
                if (Build.VERSION.SDK_INT >= 26) focusRequest?.let { runCatching { audio.abandonAudioFocusRequest(it) } }
                else legacyListener?.let { runCatching { audio.abandonAudioFocus(it) } }
                focusRequest = null
                legacyListener = null
                com.example.control.AgentHudBus.setTtsBusy(player, false)
                if (failed && !started) {
                    usingCachedSarvamAudio = false
                    if (allowChimeFallback) {
                        playInstantChime(context, wakeDetectedAtMs, onDone)
                        return
                    }
                }
                onDone()
            }
            runCatching {
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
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
                            completionTimer = Runnable { doneOnce() }.also { main.postDelayed(it, (mp.duration.toLong() + 750L).coerceIn(1000L, 4000L)) }
                            mp.start()
                            started = true
                            val elapsed = (SystemClock.elapsedRealtime() - wakeDetectedAtMs).coerceAtLeast(1L)
                            lastMeasuredAckMs = elapsed
                            com.example.ai.MasterIntelligenceCore.recordSuccess(
                                com.example.ai.EngineId.VOICE, elapsed,
                                if (allowChimeFallback) "Fixed Yes Boss (${elapsed}ms)" else "Instant Chime (${elapsed}ms)"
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
        // PCM WAV uses the same MediaPlayer path as the tested neural voice playback.
        // Report latency only when MediaPlayer.start() succeeds.
        val pcm = warmChimePcm
        val bytes = java.nio.ByteBuffer.allocate(44 + pcm.size * 2)
            .order(java.nio.ByteOrder.LITTLE_ENDIAN)
        bytes.put("RIFF".toByteArray(Charsets.US_ASCII))
        bytes.putInt(36 + pcm.size * 2)
        bytes.put("WAVEfmt ".toByteArray(Charsets.US_ASCII))
        bytes.putInt(16)
        bytes.putShort(1)
        bytes.putShort(1)
        bytes.putInt(22050)
        bytes.putInt(44100)
        bytes.putShort(2)
        bytes.putShort(16)
        bytes.put("data".toByteArray(Charsets.US_ASCII))
        bytes.putInt(pcm.size * 2)
        pcm.forEach { bytes.putShort(it) }
        playCachedMp3(context, bytes.array(), wakeDetectedAtMs, onDone, allowChimeFallback = false)
    }
}
