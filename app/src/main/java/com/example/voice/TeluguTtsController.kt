package com.example.voice

import android.app.KeyguardManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaDataSource
import android.media.MediaPlayer
import android.media.audiofx.Visualizer
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.example.control.AgentHudBus
import com.example.security.CrashRecoveryHandler
import com.example.data.ApiSlotManager
import com.example.data.OmegaSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Gemini command speech, with verified local Android voice fallback. */
class TeluguTtsController(
    context: Context,
    private val backgroundOwned: Boolean = false,
    private val cloudSettings: (() -> OmegaSettings)? = null,
    private val slotManager: ApiSlotManager? = null,
    private val backgroundCloudAllowed: () -> Boolean = { false },
    // True only while an already-authorized foreground reply is finishing after a lock.
    private val lockContinuityAllowed: () -> Boolean = { false }
) {
    private val appContext = context.applicationContext
    private val audio = appContext.getSystemService(AudioManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate +
        com.example.security.CrashRecoveryHandler.engineExceptionHandler("Speech output") { error -> main.post { if (!released) { stop(); _ttsStatus.value = "Speech engine failed — see Diagnostics" } } })

    private var focus: AudioFocusRequest? = null
    private var legacyFocusListener: AudioManager.OnAudioFocusChangeListener? = null
    private var mediaPlayer: MediaPlayer? = null
    private var spectrumTap: Visualizer? = null
    private var resonanceEq: android.media.audiofx.Equalizer? = null
    private var activeJob: Job? = null
    private var playbackWatchdog: Runnable? = null
    private var privacyMonitor: Runnable? = null
    private var generation = 0L
    private var cooldownUntil = 0L
    private var localOnly = false
    private var configuredLocale = AutoLanguageSession.DEFAULT_AUTO_LOCALE

    @Volatile
    private var released = false

    @Volatile
    var lastSpeechSucceeded: Boolean = false
        private set

    // Tracks the whole reply, including earlier chunks of a sentence stream.
    @Volatile
    var hasSpeechPlaybackStarted: Boolean = false
        private set

    private var onSpeechFinishedCallback: (() -> Unit)? = null

    // Main-thread owned sentence queue. A new query or stop invalidates the entire stream.
    private val streamQueue = ArrayDeque<String>()
    private data class PreparedSentence(val clean: String, val locale: String, val key: String, val speaker: String, val model: String, val audio: Deferred<Result<ByteArray>>)
    private var preparedSentence: PreparedSentence? = null
    private var streamActive = false
    val isSentenceStreamActive: Boolean get() = streamActive
    private var streamPlaying = false
    private var streamFinal = false
    private var streamText = ""
    private var streamCursor = 0
    private val sentenceEnd = Regex("(?:[!?।॥]|(?<![0-9])\\.)(?=\\s|$)")

    fun beginSentenceStream() {
        stop()
        streamActive = true
        hasSpeechPlaybackStarted = false
        lastSpeechSucceeded = false
    }

    fun offerSentenceStream(cumulative: String, final: Boolean = false) {
        if (!streamActive || streamFinal || released) return
        if (cumulative.startsWith(streamText) || (final && cumulative.startsWith(streamText.substring(0, streamCursor)))) {
            streamText = cumulative
            while (streamCursor < streamText.length) {
                val match = sentenceEnd.find(streamText, streamCursor) ?: break
                val end = match.range.last + 1
                val sentence = streamText.substring(streamCursor, end).trim()
                streamCursor = end
                if (sentence.isNotBlank()) streamQueue.addLast(sentence)
            }
        }
        if (final) {
            // Final response is trimmed by providers; keep already queued text, never replay it.
            val tail = streamText.substring(streamCursor).trim()
            if (tail.isNotBlank()) streamQueue.addLast(tail)
            streamCursor = streamText.length
            streamFinal = true
        }
        pumpSentenceStream()
        prepareNextSentence()
    }

    private fun clearPreparedSentence() {
        preparedSentence?.audio?.cancel()
        preparedSentence = null
    }

    // Prepare at most one queued sentence using Gemini only. Keep privacy and quota gates.
    private fun prepareNextSentence() {
        if (!streamActive || !streamPlaying || released || preparedSentence != null ||
            !runCatching { mediaPlayer?.isPlaying == true }.getOrDefault(false)) return
        val raw = streamQueue.firstOrNull() ?: return
        val s = cloudSettings?.invoke() ?: return
        if (s.offlineVoicePreferred || localOnly || privacyBlocked(s) ||
            SystemClock.elapsedRealtime() < cooldownUntil) return
        val online = runCatching {
            val cm = appContext.getSystemService(android.net.ConnectivityManager::class.java)
            cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        }.getOrDefault(false)
        if (!online) return
        val key = effectiveGeminiKey(s)
        if (key.isBlank()) return
        val speech = VoiceSpeechPolicy.prepareSpeech(raw, configuredLocale)
        val locale = speech.locale
        val clean = speech.text
        if (clean.isBlank()) return
        val speaker = VoiceSpeechPolicy.geminiVoice(s.geminiTtsVoice)
        val audio = scope.async(start = CoroutineStart.LAZY) {
            if (privacyBlocked(cloudSettings?.invoke() ?: s)) Result.failure<ByteArray>(java.io.IOException("Speech preparation paused for privacy"))
            else withTimeoutOrNull(24_000L) { GeminiSpeechOutput.synthesize(key, clean, speaker, locale) }
                ?: Result.failure<ByteArray>(java.io.IOException("Gemini voice timed out"))
        }
        preparedSentence = PreparedSentence(clean, locale, key, speaker, "gemini", audio)
        audio.start()
    }

    private fun pumpSentenceStream() {
        if (!streamActive || streamPlaying) return
        val next = streamQueue.removeFirstOrNull()
        if (next != null) {
            streamPlaying = true
            speakChunk(next)
        } else if (streamFinal) {
            clearPreparedSentence()
            streamActive = false
            AgentHudBus.setTtsBusy(this, false)
            onSpeechFinishedCallback?.invoke()
        } else {
            // Prevent the wake engine from acquiring the mic between streamed sentences.
            AgentHudBus.setTtsBusy(this, true)
        }
    }

    private fun notifySpeechFinished() {
        if (!streamActive) {
            onSpeechFinishedCallback?.invoke()
            return
        }
        streamPlaying = false
        if (!lastSpeechSucceeded) {
            clearPreparedSentence()
            streamActive = false
            streamQueue.clear()
            AgentHudBus.setTtsBusy(this, false)
            onSpeechFinishedCallback?.invoke()
        } else pumpSentenceStream()
    }

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    private val _ttsStatus = MutableStateFlow("Gemini / Android command reply voice")
    val ttsStatus: StateFlow<String> = _ttsStatus.asStateFlow()

    fun setOnSpeechFinished(callback: (() -> Unit)?) {
        onSpeechFinishedCallback = callback
    }

    fun configure(localeTag: String, localOnly: Boolean = false) {
        this.localOnly = localOnly
        this.configuredLocale = AutoLanguageSession.resolveEffectiveLocale(localeTag)
        cloudSettings?.invoke()?.let { PreloadedAckPlayer.warmLocalAckCache(appContext) }
    }

    private fun effectiveGeminiKey(s: OmegaSettings): String = if (slotManager != null) slotManager.getOrderedChatSlots().firstOrNull()?.apiKey.orEmpty() else s.effectiveGeminiKey()

    private fun privacyBlocked(s: OmegaSettings, cloud: Boolean = true): Boolean {
        val locked = runCatching {
            appContext.getSystemService(KeyguardManager::class.java).isDeviceLocked
        }.getOrDefault(true)
        if ((cloud && (localOnly || !s.cloudAudioConsentGranted)) || s.micPrivacyMuted) return true
        val continuity = !backgroundOwned && runCatching { lockContinuityAllowed() }.getOrDefault(false)
        // Only the already running service may authorize a fresh lock-screen wake session;
        // an authorized in-flight foreground reply may finish instead of being cut off.
        if (locked && !continuity && !(backgroundOwned && s.lockedVoiceConversationEnabled && runCatching { backgroundCloudAllowed() }.getOrDefault(false))) return true
        val ownerAllowed = (!backgroundOwned && (AgentHudBus.isAppInForeground.value || continuity)) ||
            (backgroundOwned && backgroundCloudAllowed())
        return !ownerAllowed || AgentHudBus.isMainMicBusy.value
    }

    fun speak(rawText: String, offlinePreview: Boolean = false, previewLanguage: String? = null, cloudPreview: Boolean = false) {
        stop()
        hasSpeechPlaybackStarted = false
        speakChunk(rawText, offlinePreview, previewLanguage, cloudPreview)
    }

    private fun speakChunk(rawText: String, offlinePreview: Boolean = false, previewLanguage: String? = null, cloudPreview: Boolean = false) {
        stopPlayback()
        if (released) return
        lastSpeechSucceeded = false
        val s = cloudSettings?.invoke() ?: OmegaSettings()
        val speech = VoiceSpeechPolicy.prepareSpeech(rawText, configuredLocale, previewLanguage)
        val langCode = speech.locale
        val clean = speech.text
        if (clean.isBlank()) {
            notifySpeechFinished()
            return
        }
        val geminiKey = effectiveGeminiKey(s)
        if (cloudPreview && geminiKey.isBlank()) {
            _ttsStatus.value = "Add a Gemini API key for voice preview"
            notifySpeechFinished()
            return
        }
        val cooling = SystemClock.elapsedRealtime() < cooldownUntil
        val online = runCatching {
            val cm = appContext.getSystemService(android.net.ConnectivityManager::class.java)
            cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        }.getOrDefault(false)
        val useLocal = !cloudPreview && (s.offlineVoicePreferred || localOnly || offlinePreview || !online || !s.cloudAudioConsentGranted || geminiKey.isBlank() || cooling)
        if (privacyBlocked(s, cloud = !useLocal)) {
            lastSpeechSucceeded = false
            _ttsStatus.value = "Speech paused for privacy / lock-screen policy"
            notifySpeechFinished()
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (!useLocal && now < cooldownUntil) {
            lastSpeechSucceeded = false
            _ttsStatus.value = "Cloud voice cooling down for ${(cooldownUntil - now) / 1000L + 1L}s. Android local speech is available when installed."
            notifySpeechFinished()
            return
        }

        val prefetched = preparedSentence?.takeIf {
            !useLocal && !offlinePreview && !cloudPreview && it.key == geminiKey &&
                it.clean == clean && it.locale == langCode && it.speaker == VoiceSpeechPolicy.geminiVoice(s.geminiTtsVoice) && it.model == "gemini"
        }
        if (prefetched == null) clearPreparedSentence()
        val token = ++generation
        val diagnosticChain = java.util.UUID.randomUUID().toString()
        lastSpeechSucceeded = false
        _isSpeaking.value = true
        AgentHudBus.setTtsBusy(this, true)
        if (!backgroundOwned) {
            com.example.omega.OnlineBackgroundVoiceService.yieldToForeground(appContext)
        }
        var speaker = if (useLocal) "Android installed local voice" else VoiceSpeechPolicy.geminiVoice(s.geminiTtsVoice)
        var voiceProvider = if (useLocal) "Offline" else "Gemini"
        var cloudInUse = !useLocal
        _ttsStatus.value = "$voiceProvider ($speaker) synthesizing $langCode..."

        val monitor = object : Runnable {
            override fun run() {
                if (token != generation) return
                val curSettings = cloudSettings?.invoke() ?: s
                if (privacyBlocked(curSettings, cloud = cloudInUse)) {
                    complete(token, success = false, status = "Voice stopped for privacy")
                } else {
                    main.postDelayed(this, 250L)
                }
            }
        }
        privacyMonitor = monitor
        main.postDelayed(monitor, 250L)

        activeJob = scope.launch {
            try {
                val timeoutMs = 24_000L
                // Native Live search bypasses the separate TTS route. Give other
                // routed replies a bounded cloud window with the existing local backup.
                val cloudTimeoutMs = if (backgroundOwned && !cloudPreview) 9_000L else timeoutMs
                // Prepare a local fallback during the cloud wait, not after it.
                // Child of the active playback job: cancellation/consent stops both.
                val localBackup: Deferred<Result<ByteArray>>? =
                    if (backgroundOwned && !useLocal && !cloudPreview && !offlinePreview &&
                        !privacyBlocked(s, cloud = false)) {
                        async<Result<ByteArray>> {
                            kotlinx.coroutines.delay(250L)
                            val fallback: Result<ByteArray> =
                                if (token != generation || privacyBlocked(cloudSettings?.invoke() ?: s, cloud = false)) {
                                    Result.failure<ByteArray>(java.io.IOException("Local fallback cancelled by policy"))
                                } else {
                                    withTimeoutOrNull<Result<ByteArray>>(timeoutMs) {
                                        OfflineHdVoicePacks.synthesizeSystem(appContext, clean, langCode)
                                    } ?: Result.failure<ByteArray>(java.io.IOException("Offline synthesis timed out"))
                                }
                            fallback
                        }
                    } else {
                        null
                    }
                var result: Result<ByteArray> = Result.failure(java.io.IOException("No installed voice pack or configured API"))
                if (useLocal) {
                    result = withTimeoutOrNull(timeoutMs) {
                        OfflineHdVoicePacks.synthesizeSystem(appContext, clean, langCode)
                    } ?: Result.failure(java.io.IOException("Offline synthesis timed out"))
                    if (result.isFailure) {
                        result.exceptionOrNull()?.let { CrashRecoveryHandler.recordProviderFailure(diagnosticChain, "Android offline TTS", it.message ?: "Offline voice failed", it) }
                        _ttsStatus.value = "Offline voice unavailable; checking permitted fallback"
                    }
                }
                if (result.isFailure && !offlinePreview && !localOnly && online && (SystemClock.elapsedRealtime() >= cooldownUntil) && token == generation && !privacyBlocked(cloudSettings?.invoke() ?: s)) {
                    cloudInUse = true
                    if (result.isFailure && geminiKey.isNotBlank() && SystemClock.elapsedRealtime() >= cooldownUntil && token == generation && !privacyBlocked(cloudSettings?.invoke() ?: s)) {
                        voiceProvider = "Gemini"
                        speaker = VoiceSpeechPolicy.geminiVoice(s.geminiTtsVoice)
                        result = withTimeoutOrNull(cloudTimeoutMs) {
                            if (prefetched != null) {
                                try { prefetched.audio.await() } finally {
                                    if (preparedSentence === prefetched) clearPreparedSentence()
                                    else prefetched.audio.cancel()
                                }
                            } else GeminiSpeechOutput.synthesize(geminiKey, clean, speaker, langCode)
                        } ?: Result.failure(java.io.IOException("Gemini voice timed out"))
                        result.exceptionOrNull()?.let { CrashRecoveryHandler.recordProviderFailure(diagnosticChain, "Gemini TTS", it.message ?: "Gemini voice failed", it) }
                    }
                    val cloudError = result.exceptionOrNull()
                    val rateLimit = (cloudError as? GeminiVoiceRateLimitException)
                        ?: (cloudError?.cause as? GeminiVoiceRateLimitException)
                    if (rateLimit != null) {
                        cooldownUntil = SystemClock.elapsedRealtime() + rateLimit.retryAfterMs
                    } else if (cloudError?.message?.contains("Free Gemini speech unavailable", ignoreCase = true) == true) {
                        // Exhausted local/provider budgets: keep ordinary speech on installed voices.
                        cooldownUntil = maxOf(cooldownUntil, SystemClock.elapsedRealtime() + 60_000L)
                    } else if (cloudError?.message?.contains("timed out", ignoreCase = true) == true) {
                        // Do not pay repeated cloud timeouts on immediately following turns.
                        cooldownUntil = maxOf(cooldownUntil, SystemClock.elapsedRealtime() + 30_000L)
                    }
                }
                if (result.isFailure && !cloudPreview && !useLocal && token == generation && !privacyBlocked(cloudSettings?.invoke() ?: s, cloud = false)) {
                    cloudInUse = false
                    voiceProvider = "Offline"
                    speaker = "Android installed local voice"
                    result = localBackup?.await() ?: (withTimeoutOrNull(timeoutMs) {
                        OfflineHdVoicePacks.synthesizeSystem(appContext, clean, langCode)
                    } ?: Result.failure(java.io.IOException("Offline synthesis timed out")))
                    if (result.isSuccess) CrashRecoveryHandler.recordRecoverable(appContext, "Android offline TTS",
                        "Local fallback audio ready")
                    result.exceptionOrNull()?.let { CrashRecoveryHandler.recordProviderFailure(diagnosticChain, "Android offline TTS", it.message ?: "Offline voice failed", it) }
                }
                localBackup?.cancel()

                if (token != generation) return@launch
                val curSettings = cloudSettings?.invoke() ?: s
                if (privacyBlocked(curSettings, cloud = cloudInUse)) {
                    complete(token, success = false, status = "Voice stopped for privacy")
                    return@launch
                }

                val naturalBytes = result.getOrElse { err ->
                    val msg = err.message.orEmpty()
                    if (err is GeminiVoiceRateLimitException) {
                        cooldownUntil = maxOf(cooldownUntil, SystemClock.elapsedRealtime() + err.retryAfterMs)
                    } else if ("timed out" in msg.lowercase()) {
                        cooldownUntil = maxOf(cooldownUntil, SystemClock.elapsedRealtime() + 8_000L)
                    }
                    complete(token, success = false, status = msg.ifBlank { "Voice synthesis failed" })
                    return@launch
                }

                val bytes = if (curSettings.roboticCommandVoice) kotlinx.coroutines.withContext(Dispatchers.Default) {
                    VoiceSpeechPolicy.roboticWav(naturalBytes)
                } else naturalBytes
                if (token != generation || privacyBlocked(cloudSettings?.invoke() ?: s, cloud = cloudInUse)) {
                    if (token == generation) complete(token, false, "Voice paused for privacy")
                    return@launch
                }
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()

                if (!requestSpeechFocus(attrs) {
                    CrashRecoveryHandler.recordAudioFocus("Interrupted")
                    complete(token, false, "Audio focus interrupted")
                }) {
                    complete(token, success = false, status = "Audio focus denied")
                    CrashRecoveryHandler.recordAudioFocus("Denied")
                    return@launch
                }
                CrashRecoveryHandler.recordAudioFocus("Granted")

                val mp = MediaPlayer()
                mediaPlayer = mp
                mp.setAudioAttributes(attrs)
                mp.setDataSource(object : MediaDataSource() {
                    override fun getSize(): Long = bytes.size.toLong()
                    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
                        if (position < 0 || position >= bytes.size) return -1
                        val n = minOf(size, bytes.size - position.toInt())
                        bytes.copyInto(buffer, offset, position.toInt(), position.toInt() + n)
                        return n
                    }
                    override fun close() = Unit
                })

                mp.setOnPreparedListener { player ->
                    if (token != generation) return@setOnPreparedListener
                    runCatching {
                        playbackWatchdog?.let { main.removeCallbacks(it) }
                        val speed = s.voicePlaybackSpeed.takeIf { it.isFinite() }?.coerceIn(0.8f, 1.2f) ?: 1f
                        playbackWatchdog?.let { main.postDelayed(it, maxOf(VoiceSessionPolicy.ttsTimeoutMs(clean.length), (player.duration / speed).toLong() + 10_000L)) }
                        if (speed != 1f) runCatching { player.playbackParams = player.playbackParams.setSpeed(speed) }
                            .onFailure { com.example.security.CrashRecoveryHandler.reportEngineFailure("Voice playback speed", it) }
                        // The existing robotic-voice toggle controls the local effect only.
                        if (curSettings.roboticCommandVoice && player.audioSessionId > 0) {
                            resonanceEq = runCatching {
                                val eq = android.media.audiofx.Equalizer(0, player.audioSessionId)
                                try {
                                    val range = eq.bandLevelRange
                                    for (i in 0 until eq.numberOfBands.toInt()) {
                                        val band = i.toShort()
                                        val gain = when (eq.getCenterFreq(band)) {
                                            in 900_000..3_500_000 -> 100
                                            in 0..250_000 -> -50
                                            else -> 0
                                        }
                                        eq.setBandLevel(band, gain.coerceIn(range[0].toInt(), range[1].toInt()).toShort())
                                    }
                                    check(eq.setEnabled(true) == android.media.audiofx.AudioEffect.SUCCESS)
                                    eq
                                } catch (e: Exception) { eq.release(); throw e }
                            }.getOrNull()
                        }
                        val nightGain = VocalStressRadar.currentNightGain((cloudSettings?.invoke() ?: s).nightWhisperEnabled)
                        player.setVolume(nightGain, nightGain)
                        player.start()
                        hasSpeechPlaybackStarted = true
                        prepareNextSentence()
                        spectrumTap = runCatching {
                            val effect = Visualizer(player.audioSessionId)
                            try {
                                effect.captureSize = Visualizer.getCaptureSizeRange()[0].coerceAtLeast(128).coerceAtMost(1024)
                                val status = effect.setDataCaptureListener(object : Visualizer.OnDataCaptureListener {
                                    override fun onWaveFormDataCapture(v: Visualizer?, waveform: ByteArray?, samplingRate: Int) = Unit
                                    override fun onFftDataCapture(v: Visualizer?, fft: ByteArray?, samplingRate: Int) {
                                        if (fft != null && token == generation) AudioSpectrumBus.feedVisualizer(fft)
                                    }
                                }, minOf(Visualizer.getMaxCaptureRate(), 20000), false, true)
                                check(status == Visualizer.SUCCESS)
                                effect.enabled = true
                                effect
                            } catch (e: Exception) { effect.release(); throw e }
                        }.getOrNull()
                        _ttsStatus.value = "$voiceProvider ($speaker • $langCode) playing"
                    }.onFailure {
                        com.example.security.CrashRecoveryHandler.reportEngineFailure("Voice playback", it)
                        complete(token, success = false, status = "Voice playback start failed")
                    }
                }
                mp.setOnCompletionListener {
                    complete(token, success = true, status = "$voiceProvider ($speaker • $langCode) complete")
                }
                mp.setOnErrorListener { _, _, _ ->
                    complete(token, success = false, status = "Voice audio playback error")
                    true
                }

                val watchdog = Runnable {
                    if (token == generation) {
                        complete(token, success = false, status = "Voice playback timed out")
                    }
                }
                playbackWatchdog = watchdog
                main.postDelayed(watchdog, VoiceSessionPolicy.ttsTimeoutMs(clean.length))
                mp.prepareAsync()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                CrashRecoveryHandler.recordProviderFailure(diagnosticChain, "TTS playback", e.message ?: "Speech failure", e)
                Log.w("JarvisTtsController", "Speech failure: ${e.message}")
                complete(token, success = false, status = e.message ?: "Voice error")
            }
        }
    }

    private fun complete(token: Long, success: Boolean, status: String) {
        if (token != generation) return
        ++generation
        cleanupPlayback()
        lastSpeechSucceeded = success
        if (!success) clearPreparedSentence()
        if (success) com.example.ai.MasterIntelligenceCore.recordVerified(com.example.ai.EngineId.VOICE)
        else com.example.ai.MasterIntelligenceCore.recordFailure(com.example.ai.EngineId.VOICE, status)
        _isSpeaking.value = false
        _ttsStatus.value = status
        AgentHudBus.setTtsBusy(this, false)
        notifySpeechFinished()
    }

    fun stop() {
        clearPreparedSentence()
        streamActive = false
        streamPlaying = false
        streamFinal = false
        streamText = ""
        streamCursor = 0
        streamQueue.clear()
        stopPlayback()
    }

    private fun stopPlayback() {
        ++generation
        cleanupPlayback()
        _isSpeaking.value = false
        AgentHudBus.setTtsBusy(this, false)
    }

    fun release() {
        released = true
        stop()
        scope.cancel()
    }

    private fun cleanupPlayback() {
        playbackWatchdog?.let { main.removeCallbacks(it) }
        playbackWatchdog = null
        privacyMonitor?.let { main.removeCallbacks(it) }
        privacyMonitor = null
        activeJob?.cancel()
        activeJob = null
        runCatching { spectrumTap?.enabled = false; spectrumTap?.release() }
        spectrumTap = null
        runCatching { resonanceEq?.setEnabled(false) }
        runCatching { resonanceEq?.release() }
        resonanceEq = null
        mediaPlayer?.let {
            runCatching { it.stop() }
            runCatching { it.release() }
        }
        mediaPlayer = null
        abandonFocus()
    }

    @Suppress("DEPRECATION")
    private fun abandonFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focus?.let { runCatching { audio.abandonAudioFocusRequest(it) } }
        } else {
            legacyFocusListener?.let { runCatching { audio.abandonAudioFocus(it) } }
            legacyFocusListener = null
        }
        focus = null
        if (CrashRecoveryHandler.audioFocus.value == "Granted") CrashRecoveryHandler.recordAudioFocus("Released")
    }

    @Suppress("DEPRECATION")
    private fun requestSpeechFocus(attrs: AudioAttributes, onLoss: () -> Unit): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(attrs)
                .setOnAudioFocusChangeListener({ change ->
                    if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                        onLoss()
                    }
                }, main)
                .build()
            focus = request
            runCatching { audio.requestAudioFocus(request) }
                .getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        } else {
            val listener = AudioManager.OnAudioFocusChangeListener { change ->
                if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) main.post { onLoss() }
            }
            legacyFocusListener = listener
            runCatching {
                audio.requestAudioFocus(
                    listener,
                    AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
                )
            }.getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
    }
}
