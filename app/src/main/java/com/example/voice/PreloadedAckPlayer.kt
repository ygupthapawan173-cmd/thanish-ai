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
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.PI
import kotlin.math.sin

/** Local pre-generated wake acknowledgment with chime fallback. No provider requests on wake. */
object PreloadedAckPlayer {

    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile var lastMeasuredAckMs: Long = 0L
        private set

    @Volatile var usingCachedSarvamAudio: Boolean = false
        private set

    private val warmLock = Mutex()
    private val ramAckCache = ConcurrentHashMap<String, ByteArray>()
    @Volatile private var profile = "legacy"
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

    @Volatile private var selectedPack: OfflineHdVoicePacks.Pack? = null
    private fun cacheFile(context: Context, key: String): File {
        val dir = File(context.applicationContext.filesDir, "local_ack_cache").apply { mkdirs() }
        return File(dir, "yes_boss_" + key + ".wav")
    }

    fun preparePredictiveReadiness(context: Context) {
        val pack = selectedPack
        val key = profile
        if (pack != null && OfflineHdVoicePacks.installed(context, pack) && AckCachePolicy.validWav(ramAckCache[key])) {
            if (profile == key) predictiveReady = true
            return
        }
        if (pack != null && OfflineHdVoicePacks.installed(context, pack)) {
            val f = cacheFile(context, key)
            if (f.isFile && f.length() in 101L..2_000_000L) {
                runCatching { f.readBytes() }.getOrNull()?.let { bytes ->
                    if (AckCachePolicy.validWav(bytes)) {
                        ramAckCache[key] = bytes
                        if (profile == key) predictiveReady = true
                    }
                }
            }
        }
        // Touch chime buffer so lazy PCM synthesis is ready in RAM before wake
        warmChimePcm.size
    }

    fun warmLocalAckCache(context: Context, english: String, speaker: Int) {
        val pack = OfflineHdVoicePacks.choose(context, "en-IN", english)
        selectedPack = pack
        val requestedProfile = (pack?.id ?: "none") + "_" + speaker
        if (profile != requestedProfile || pack == null) predictiveReady = false
        profile = requestedProfile
        if (pack == null) {
            preparePredictiveReadiness(context)
            return
        }
        val target = File(File(context.applicationContext.filesDir, "local_ack_cache").apply { mkdirs() }, "yes_boss_" + requestedProfile + ".wav")
        scope.launch { warmLock.withLock {
            val existing = runCatching { target.takeIf { it.isFile && it.length() in 45L..2_000_000L }?.readBytes() }.getOrNull()
            if (!AckCachePolicy.validWav(existing)) {
                runCatching { target.delete() }
                ramAckCache.remove(requestedProfile)
                if (profile == requestedProfile) predictiveReady = false
                OfflineHdVoicePacks.synthesize(context, pack, "Yes Boss.", speaker).onSuccess { bytes ->
                    if (!AckCachePolicy.validWav(bytes)) return@onSuccess
                    ramAckCache[requestedProfile] = bytes
                    if (profile == requestedProfile) predictiveReady = true
                    runCatching {
                        val tmp = File(target.parentFile, target.name + ".tmp")
                        tmp.writeBytes(bytes)
                        check(tmp.renameTo(target))
                    }
                }
            } else {
                if (profile == requestedProfile) preparePredictiveReadiness(context)
            }
        } }
    }

    fun playImmediateAck(
        context: Context,
        languageTag: String,
        wakeDetectedAtElapsedMs: Long = SystemClock.elapsedRealtime(),
        onDone: () -> Unit
    ) {
        lastMeasuredAckMs = 0L
        val key = profile
        val pack = selectedPack
        val installed = pack != null && OfflineHdVoicePacks.installed(context, pack)
        val ramBytes = if (installed) ramAckCache[key] else null
        if (ramBytes != null && AckCachePolicy.validWav(ramBytes)) {
            usingCachedSarvamAudio = true
            playCachedMp3(context, ramBytes, wakeDetectedAtElapsedMs, onDone)
            return
        }
        val cached = if (installed) cacheFile(context, key).takeIf { it.isFile && it.length() > 100L } else null

        if (cached != null) {
            val bytes = runCatching { cached.takeIf { it.length() <= 2_000_000 }?.readBytes() }.getOrNull()
            if (bytes != null && AckCachePolicy.validWav(bytes)) {
                ramAckCache[key] = bytes
                if (profile == key) predictiveReady = true
                usingCachedSarvamAudio = true
                playCachedMp3(context, bytes, wakeDetectedAtElapsedMs, onDone)
                return
            }
        }
        usingCachedSarvamAudio = false
        if (profile == key) predictiveReady = false
        playInstantChime(context, wakeDetectedAtElapsedMs, onDone)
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
                if (granted != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) { doneOnce(); return@post }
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
                                if (allowChimeFallback) "RAM HD Ack (${elapsed}ms)" else "Instant Chime (${elapsed}ms)"
                            )
                        }.onFailure { doneOnce(true) }
                    }
                }
                player.setOnCompletionListener { doneOnce() }
                player.setOnErrorListener { _, _, _ -> doneOnce(true); true }
                prepareTimer = Runnable { if (!started) doneOnce(true) }.also {
                    main.postDelayed(it, if (allowChimeFallback) 1_000L else 750L)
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
