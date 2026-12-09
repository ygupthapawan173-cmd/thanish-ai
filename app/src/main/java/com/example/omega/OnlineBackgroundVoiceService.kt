package com.example.omega

import android.media.AudioManager
import android.Manifest
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.ai.PanduAiRepository
import com.example.ai.GeminiLiveDuplexEngine
import com.example.ai.LiveDuplexState
import com.example.control.AgentHudBus
import com.example.control.AgentHudState
import com.example.control.DeviceActionExecutor
import com.example.data.ApiSlotManager
import com.example.data.AppDatabase
import com.example.data.OmegaPreferences
import com.example.voice.HandsFreeWakePolicy
import com.example.voice.PreloadedAckPlayer
import com.example.voice.TeluguTtsController
import com.example.voice.TeluguVoiceReplies
import com.example.voice.VoiceInputController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import java.util.concurrent.Executors
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * V110 Unified Native Microphone Foreground Service (Sections 6, 7, 8, 9, 11):
 * - Offline Vosk inference; online speech begins after wake
 * - Preloaded instant "Yes Boss" response measuring actual device latency (`PreloadedAckPlayer`)
 * - Explicit local wake and separate locked conversation opt-in; device actions still require unlock
 * - Stops microphone capture immediately when listening is disabled or privacy muted
 */
class OnlineBackgroundVoiceService : Service() {

    private val exceptionHandler = CoroutineExceptionHandler { _, error ->
        com.example.security.CrashRecoveryHandler.reportEngineFailure("Background wake", error)
        Log.e("OmegaWake", "Background service coroutine failed", error)
        main.post { if (!closed) finish("Wake service failed — see Android log") }
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + exceptionHandler)
    private val main = Handler(Looper.getMainLooper())
    private var screenReceiverRegistered = false
    private var continuityOnly = false
    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (!started || closed || !wakeMode) return
            if (intent?.action == Intent.ACTION_SCREEN_OFF && phase == "Live" && lockedConversationAllowed()) lockedVoiceSession = true
            if (intent?.action == Intent.ACTION_SCREEN_OFF && !lockedVoiceSession && !lockContinuityActive() &&
                phase !in setOf("Wake idle", "Locked acknowledgement")) {
                returnToWake("Screen off — restoring offline wake")
            }
            // A screen transition must not stop an already armed offline recognizer.
            // Reassert the service-owned CPU lease even during a transient audio handoff.
            if (wakeAllowed() && (screenReady() || prefs.settings.value.screenLockWakeEnabled)) holdWakeCpu()
            if (phase == "Wake idle" && offlineWake == null) resumeAfterForeground()
        }
    }

    private lateinit var prefs: OmegaPreferences
    private lateinit var slotManager: ApiSlotManager
    private lateinit var db: AppDatabase
    private lateinit var repository: PanduAiRepository
    private lateinit var input: VoiceInputController
    private lateinit var tts: TeluguTtsController
    private lateinit var live: GeminiLiveDuplexEngine
    @Volatile private var liveKey = ""
    private var liveLanguageAtStart = "auto"
    private var liveVoiceAtStart = ""
    @Volatile private var ackPlaying = false
    @Volatile private var lockedVoiceSession = false
    @Volatile private var offlineCommandTurn = false

    private var offlineWake: OfflineWakeSession? = null
    private val wakeModelBank by lazy { OfflineWakeSession.ModelBank(applicationContext) }
    private var wakeCollector: Job? = null
    private val wakeDispatcher = Executors.newSingleThreadExecutor { task ->
        Thread({
            runCatching { android.os.Process.setThreadPriority(-19) }
            task.run()
        }, "JARVIS-Vosk-Wake")
    }.asCoroutineDispatcher()
    private var listeningWakeLock: PowerManager.WakeLock? = null
    private var listeningWifiLock: WifiManager.WifiLock? = null
    private var forceTranscriptionAfterAck = false
    private var powerRenewAt = 0L
    private var wifiCheckAt = 0L
    private var wakeSessionDeadline = 0L

    @Volatile private var started = false
    @Volatile private var wakeMode = false
    @Volatile private var closed = false
    @Volatile private var wakeGeneration = 0L
    private var retryAt = 0L
    private var wakeFailures = 0
    private var lastBlockedOwner = ""
    private var lastBlockedReportAt = 0L
    private var ackDeadline = 0L
    private var lastIdlePrewarmAtMs = 0L
    private var listenDeadline = 0L
    private var replyDeadline = 0L
    @Volatile private var phase = "Idle"
    private var responseJob: Job? = null
    @Volatile private var responseGeneration = 0L
    private var awaitingFinalReply = false
    private var liveSetupDeadline = 0L
    private var voiceDiagnosticChain = ""

    private fun voiceStage(stage: String) {
        com.example.security.CrashRecoveryHandler.recordRecoverable(this, "Voice session", stage)
    }

    private fun voiceFailure(stage: String) {
        com.example.security.CrashRecoveryHandler.recordProviderFailure(
            voiceDiagnosticChain.ifBlank { "voice-session" }, "Voice session", stage)
    }

    private fun foregroundBusy(): Boolean = HandsFreeWakePolicy.foregroundBusy(
        AgentHudBus.isAppInForeground.value,
        AgentHudBus.isMainMicBusy.value,
        AgentHudBus.isTtsBusy.value,
        (AgentHudBus.state.value as? AgentHudState.Active)?.isThinking == true
    )

    private fun screenReady(): Boolean {
        val interactive = runCatching { getSystemService(PowerManager::class.java).isInteractive }.getOrDefault(true)
        val unlocked = runCatching { !getSystemService(KeyguardManager::class.java).isDeviceLocked }.getOrDefault(false)
        return interactive && unlocked
    }

    private fun hasValidatedInternet(): Boolean {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return false
        val net = cm.activeNetwork ?: return false
        return cm.getNetworkCapabilities(net)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    }


    private fun wakeAllowed(): Boolean {
        val s = prefs.settings.value
        val hasMic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val hasNotif = getSystemService(NotificationManager::class.java).areNotificationsEnabled()
        return started && !closed && !s.micPrivacyMuted && hasMic && hasNotif &&
            (!wakeMode || s.onlineWakePriority)
    }

    private fun lockedConversationAllowed(): Boolean {
        val s = prefs.settings.value
        return HandsFreeWakePolicy.lockedConversationAllowed(wakeMode, s.screenLockWakeEnabled,
            s.lockedVoiceConversationEnabled, s.cloudAudioConsentGranted, s.onlineWakePriority, s.micPrivacyMuted)
    }

    /**
     * True only while an already-authorized turn is finishing after the screen
     * locked. Consent, privacy mute, lock-screen opt-in and MicLease still apply;
     * this never authorizes a new wake, device action or biometric bypass.
     */
    private fun lockContinuityActive(): Boolean {
        val s = prefs.settings.value
        return com.example.voice.VoiceLockContinuity.active(SystemClock.elapsedRealtime()) &&
            HandsFreeWakePolicy.activeTurnSurvivesLock(
                true, s.cloudAudioConsentGranted, s.lockedVoiceConversationEnabled, s.micPrivacyMuted)
    }

    private fun allowedOnlineAction(): Boolean = wakeAllowed() &&
        (lockContinuityActive() ||
            HandsFreeWakePolicy.onlineConversationAllowed(screenReady(), lockedVoiceSession, lockedConversationAllowed())) &&
        prefs.settings.value.geminiEnabled && prefs.settings.value.cloudAudioConsentGranted && hasValidatedInternet()

    private fun backgroundOfflineCommandAllowed(): Boolean {
        val settings = prefs.settings.value
        val audioMode = runCatching { getSystemService(AudioManager::class.java)?.mode }.getOrNull()
        return !continuityOnly && audioMode == AudioManager.MODE_NORMAL &&
            com.example.voice.VoiceSessionDeadlinePolicy.backgroundOfflineAllowed(
                wakeAllowed() && wakeMode, screenReady(), AgentHudBus.isAppInForeground.value,
                hasValidatedInternet(), settings.nativeLiveDeviceControl,
                settings.biometricSafetyLock, com.example.voice.VoiceSpeechPolicy.mode(settings.languageTag))
    }

    private fun offlineWakeAllowed(): Boolean {
        val s = prefs.settings.value
        return wakeAllowed() && wakeMode && HandsFreeWakePolicy.offlineCaptureAllowed(
            s.onlineWakePriority, screenReady(), s.screenLockWakeEnabled, wakeAudioBusy()
        )
    }

    private fun onForegroundVoiceContinuing() {
        if (!started || closed) return
        // Keep the existing bounded wake CPU lease; never start a new capture session.
        if (prefs.settings.value.screenLockWakeEnabled || lockContinuityActive()) holdWakeCpu()
    }

    private fun resumeAfterForeground() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { resumeAfterForeground() }
            return
        }
        if (!started || closed || !wakeMode || phase != "Wake idle") return
        if (offlineWake == null) {
            if (SystemClock.elapsedRealtime() >= retryAt && offlineWakeAllowed()) armWake()
        }
    }

    @Suppress("DEPRECATION")
    private fun holdWakeCpu() {
        if (!started || closed || (!wakeMode && !lockContinuityActive()) || !wakeAllowed() ||
            (!screenReady() && !prefs.settings.value.screenLockWakeEnabled && !lockContinuityActive())) return
        runCatching {
            val lock = listeningWakeLock ?: getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:offline-wake").apply {
                    setReferenceCounted(false)
                    listeningWakeLock = this
                }
            val now = SystemClock.elapsedRealtime()
            if (!lock.isHeld || now >= powerRenewAt) {
                lock.acquire(WAKE_CPU_LEASE_MS)
                powerRenewAt = now + WAKE_CPU_RENEW_MS
            }
        }.onFailure { Log.w("OmegaWake", "Unable to hold bounded wake CPU lock", it) }
        wifiCheckAt = SystemClock.elapsedRealtime() + 10_000L
        runCatching {
            val wifi = applicationContext.getSystemService(WifiManager::class.java)
            if (wifi == null || !wifi.isWifiEnabled) releaseWifiLock()
            else {
                // Best-effort Wi-Fi lease across screen-off. Android may ignore or remap
                // this mode on newer releases; offline wake remains independent.
                val lock = listeningWifiLock ?: wifi.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "$packageName:voice-wifi").apply {
                    setReferenceCounted(false)
                    listeningWifiLock = this
                }
                if (!lock.isHeld) lock.acquire()
            }
        }.onFailure { Log.w("OmegaWake", "Unable to hold voice Wi-Fi lock", it) }
    }

    private fun releaseWifiLock() {
        val lock = listeningWifiLock
        listeningWifiLock = null
        runCatching { if (lock?.isHeld == true) lock.release() }
    }

    private fun releaseWake(keepCpuAwake: Boolean = false) {
        ++wakeGeneration
        val client = offlineWake
        offlineWake = null
        wakeSessionDeadline = 0L
        // Stop the blocking read before cancelling its worker.
        client?.stop()
        wakeCollector?.cancel()
        wakeCollector = null

        // Keep the CPU available across a short, bounded handoff / reconnect gap.
        if (keepCpuAwake && started && !closed && wakeMode && wakeAllowed() &&
            (screenReady() || prefs.settings.value.screenLockWakeEnabled)) {
            holdWakeCpu()
        } else {
            releasePowerLocks()
        }
    }

    private fun releasePowerLocks() {
        val lock = listeningWakeLock
        listeningWakeLock = null
        powerRenewAt = 0L
        wifiCheckAt = 0L
        releaseWifiLock()
        runCatching { if (lock?.isHeld == true) lock.release() }
    }

    private fun returnToWake(message: String, rearmDelayMs: Long = 0L) {
        if (!wakeMode) { finish(message); return }
        if (!started || closed || phase == "Releasing") return
        // Suppress reentrant state collectors until turn teardown completes.
        phase = "Releasing"
        offlineCommandTurn = false
        lockedVoiceSession = false
        forceTranscriptionAfterAck = false
        ackPlaying = false
        ackDeadline = 0L
        listenDeadline = 0L
        replyDeadline = 0L
        liveSetupDeadline = 0L
        awaitingFinalReply = false
        ++responseGeneration
        responseJob?.cancel()
        responseJob = null
        if (::live.isInitialized) live.disconnect()
        _serviceLiveState.value = null
        liveKey = ""
        input.stopListening()
        tts.stop()
        releaseWake(keepCpuAwake = true)
        retryAt = SystemClock.elapsedRealtime() + rearmDelayMs
        phase = "Wake idle"
        voiceStage("Turn teardown completed; rearm requested")
        publish("Rearming offline wake")
        if (rearmDelayMs == 0L && offlineWakeAllowed()) armWake()
        else if (rearmDelayMs > 0L) publish(message)
        else publish("Offline wake standby — waiting for audio cooldown")
    }

    private fun yieldForeground() {
        if (!started || !wakeMode) return
        returnToWake("Wake standby — foreground active", rearmDelayMs = 300L)
    }

    // Passive capture does not request playback focus or change the global audio mode.
    // Yield during calls and our own TTS/foreground mic; the existing ack player owns playback focus.
    private fun wakeAudioBusy(): Boolean {
        val mode = runCatching { getSystemService(AudioManager::class.java)?.mode }.getOrNull()
        return foregroundBusy() || AgentHudBus.wakeAcousticBlocked() || AgentHudBus.isMainMicBusy.value ||
            mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION ||
            mode == AudioManager.MODE_RINGTONE
    }

    private fun armWake() {
        val now = SystemClock.elapsedRealtime()
        if (!offlineWakeAllowed()) {
            retryAt = now + 1_000L
            val message = if (!screenReady() && !prefs.settings.value.screenLockWakeEnabled)
                "Offline wake paused — screen lock disabled" else "Offline wake standby — microphone busy"
            if (_status.value != message) publish(message)
            return
        }
        val owner = com.example.voice.VoiceMic.lease.ownership()
        if (owner != null) {
            retryAt = now + 150L
            publish("Offline wake standby — microphone owned by ${owner.label}")
            if (lastBlockedOwner != owner.label || now - lastBlockedReportAt >= 15_000L) {
                lastBlockedOwner = owner.label
                lastBlockedReportAt = now
                voiceStage("Wake handoff waiting: ${owner.label}, held ${owner.heldMs} ms")
            }
            return
        }
        lastBlockedOwner = ""
        val token = ++wakeGeneration
        fun current() = started && !closed && wakeMode && token == wakeGeneration && phase == "Wake idle"
        val session = OfflineWakeSession(wakeModelBank, prefs.settings.value.customWakePhrase)
        offlineWake = session
        wakeSessionDeadline = now + WAKE_CPU_RENEW_MS
        holdWakeCpu()
        publish("Loading • Offline Vosk")
        wakeCollector = scope.launch(wakeDispatcher) {
            try {
                session.capture(
                    allowed = { current() && offlineWakeAllowed() },
                    onReady = {
                        main.post {
                            if (current()) {
                                wakeFailures = 0
                                lastBlockedOwner = ""
                                voiceStage("Offline wake recorder active; microphone rearm complete")
                                publish("Listening • Offline local wake (Vosk)")
                            }
                        }
                    },
                    onWake = { detected ->
                        main.post {
                            // A finalized local wake is owned by this service, not an
                            // activity event that can be lost during minimize/lock.
                            if (!current() || !wakeAllowed() ||
                                (!screenReady() && !prefs.settings.value.screenLockWakeEnabled)) return@post
                            if (session.customPhrase != prefs.settings.value.customWakePhrase) {
                                retryOfflineWake(250L, "Wake phrase changed — rearming")
                                return@post
                            }
                            if (wakeAudioBusy()) {
                                retryOfflineWake(250L, "Wake deferred — another audio session owns the microphone")
                                return@post
                            }
                            releaseWake(keepCpuAwake = true)
                            wakeFailures = 0
                            val selection = if (session.detectedFriday) com.example.cognitive.AssistantSelection.FRIDAY
                                else com.example.cognitive.AssistantSelection.JARVIS
                            if (prefs.settings.value.assistantSelection != selection) {
                                prefs.update { it.selectAssistant(selection) }
                            }
                            handleWakeTriggered(detected, "")
                        }
                    }
                )
                main.post {
                    if (current()) retryOfflineWake(250L, "Offline wake paused — rearming")
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                main.post {
                    if (current()) {
                        wakeFailures = (wakeFailures + 1).coerceAtMost(10)
                        com.example.security.CrashRecoveryHandler.reportEngineFailure("Offline wake", error)
                        retryOfflineWake(HandsFreeWakePolicy.retryDelay(wakeFailures),
                            "Offline wake retry — " + com.example.security.DiagnosticRedaction.clean(error.message ?: "Capture failed").take(120))
                    }
                }
            } catch (error: LinkageError) {
                main.post {
                    if (current()) {
                        com.example.security.CrashRecoveryHandler.reportEngineFailure("Offline wake runtime", error)
                        finish("Wake library unavailable — Vosk runtime")
                    }
                }
            }
        }
    }

    private fun retryOfflineWake(delayMs: Long, message: String) {
        releaseWake(keepCpuAwake = true)
        retryAt = SystemClock.elapsedRealtime() + delayMs
        publish(message)
    }

    private fun handleWakeTriggered(wakeDetectedAtMs: Long, inlineCommand: String) {
        val settings = prefs.settings.value
        val locked = !screenReady()
        lockedVoiceSession = locked && lockedConversationAllowed()
        forceTranscriptionAfterAck = false
        if (Build.VERSION.SDK_INT >= 26) runCatching {
            val vibrator = getSystemService(Vibrator::class.java)
            if (vibrator?.hasVibrator() == true) vibrator.vibrate(VibrationEffect.createOneShot(40L, VibrationEffect.DEFAULT_AMPLITUDE))
        }
        phase = if (locked && !lockedVoiceSession) "Locked acknowledgement" else "Acknowledging"
        ackPlaying = true
        ackDeadline = SystemClock.elapsedRealtime() + 4_500L
        val token = wakeGeneration
        PreloadedAckPlayer.selectVoice(this, settings.geminiTtsVoice)
        val finishAck: () -> Unit = {
            main.post {
                if (closed || !started || token != wakeGeneration) return@post
                ackPlaying = false
                ackDeadline = 0L
                voiceStage("Acknowledgement completed")
                _wakeAckResult.value = PreloadedAckPlayer.lastMeasuredAckMs to
                    (PreloadedAckPlayer.usingCachedLocalAudio && PreloadedAckPlayer.lastMeasuredAckMs > 0L)
                when (phase) {
                    "Live" -> publish("Listening for command...") // Acknowledgement is not a completed reply.
                    "Locked acknowledgement" -> returnToWake("Listening for Hey JARVIS")
                    "Acknowledging" -> {
                        if (!allowedOnlineAction()) {
                            if (backgroundOfflineCommandAllowed()) listenOfflineCommand()
                            else returnToWake("Local wake acknowledged — online voice requires internet and consent")
                        } else if (inlineCommand.isNotBlank()) accept(inlineCommand) else listen(forceTranscriptionAfterAck)
                    }
                }
            }
        }
        // Speak once from the preloaded local cache. Network setup runs in parallel,
        // but the existing capture gate keeps the mic closed until acknowledgement ends.
        publish(if (locked) "Local voice acknowledgement" else "Acknowledging")
        PreloadedAckPlayer.playImmediateAck(this, settings.languageTag, wakeDetectedAtMs, finishAck)
        // Acknowledge on the #281 fast path before diagnostic allocation/formatting.
        // The completion callback is posted to main, so the chain is ready before it runs.
        voiceDiagnosticChain = "wake-${wakeDetectedAtMs}-${token}"
        voiceStage("Wake detected; acknowledgement scheduled")
        if ((!locked || lockedVoiceSession) && inlineCommand.isBlank()) startNativeLiveIfAllowed()
    }

    // One wake-triggered conversation owner across foreground, background and offline transitions.
    // Manual in-app microphone actions retain their existing explicit handoff.
    private fun startNativeLiveIfAllowed(): Boolean {
        val settings = prefs.settings.value
        if (!wakeMode || !allowedOnlineAction() || !settings.useLiveSessionAudio || !settings.autoSpeak) return false
        // Both personas use native Gemini Live capture. Gateway routing happens only after confirmed text.
        liveKey = slotManager.getOrderedChatSlots().firstOrNull()?.apiKey.orEmpty()
        if (liveKey.isBlank()) return false
        phase = "Live"
        // Direct-native parity trial: permit discovery and the original socket budget.
        liveSetupDeadline = SystemClock.elapsedRealtime() + 24_000L
        voiceStage("Opening Gemini Live command session (direct-native parity trial)")
        liveLanguageAtStart = settings.languageTag
        liveVoiceAtStart = settings.geminiTtsVoice
        listenDeadline = 0L
        // An explicit wake opens a multi-turn session, including consented lock-screen voice.
        // The existing idle watchdog, privacy gate and stop command return it to Vosk.
        val continuous = true
        replyDeadline = if (continuous) 0L else SystemClock.elapsedRealtime() + HandsFreeWakePolicy.REPLY_DEADLINE_MS
        _serviceLiveState.value = LiveDuplexState(isConnecting = true, statusText = "Connecting Gemini Live")
        publish("Connecting Gemini Live native audio")
        live.connect(singleTurnMode = !continuous)
        return true
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        screenReceiverRegistered = runCatching {
            ContextCompat.registerReceiver(this, screenReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF).apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            }, ContextCompat.RECEIVER_NOT_EXPORTED)
        }.isSuccess
        runCatching { getSystemService(NotificationManager::class.java).cancel(WAKE_ALERT_ID) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, "JARVIS Voice Background Service", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    private fun initializeVoice() {
        prefs = OmegaPreferences(this)
        slotManager = ApiSlotManager(this, prefs)
        db = AppDatabase(this)
        repository = PanduAiRepository({ prefs.settings.value }, slotManager, DeviceActionExecutor(this, db, prefs))
        input = VoiceInputController(
            context = this,
            owner = "background-capture",
            geminiKeyProvider = { slotManager.getOrderedChatSlots().firstOrNull()?.apiKey.orEmpty() },
            cloudConsentProvider = { prefs.settings.value.cloudAudioConsentGranted && !prefs.settings.value.micPrivacyMuted },
            lockedSessionAllowed = { lockedVoiceSession && allowedOnlineAction() },
            localConsentProvider = { offlineCommandTurn && phase == "Listening" && backgroundOfflineCommandAllowed() }
        ) { text -> if (offlineCommandTurn) acceptOfflineCommand(text) else accept(text) }

        tts = TeluguTtsController(
            context = this,
            backgroundOwned = true,
            cloudSettings = { prefs.settings.value },
            slotManager = slotManager,
            backgroundCloudAllowed = { (phase == "Speaking" || phase == "Acknowledging") && allowedOnlineAction() }
        )
        tts.setOnSpeechFinished {
            if (phase == "Speaking") {
                if (tts.lastSpeechSucceeded) voiceStage("Voice playback completed")
                else voiceFailure("Voice playback failed — " + tts.ttsStatus.value)
                // An early streaming speech failure must not cancel the AI request.
                if (awaitingFinalReply && !tts.lastSpeechSucceeded) {
                    phase = "Thinking"
                    publish("Voice stream interrupted — waiting for final reply")
                } else if (offlineCommandTurn) {
                    returnToWake("Offline command finished — wake rearmed")
                } else if (tts.lastSpeechSucceeded && !awaitingFinalReply && wakeMode && allowedOnlineAction()) {
                    // Routed search/device replies temporarily leave Live. Reopen only
                    // after playback has finished and its echo window has elapsed.
                    val token = responseGeneration
                    main.postDelayed({
                        if (started && !closed && phase == "Speaking" && token == responseGeneration) {
                            input.stopListening()
                            if (!startNativeLiveIfAllowed()) returnToWake("Listening for Hey JARVIS")
                        }
                    }, com.example.voice.AntiGhostWakePolicy.POST_TTS_COOLDOWN_MS)
                } else returnToWake(if (tts.lastSpeechSucceeded) "Listening for Hey JARVIS" else "Voice reply unavailable — wake rearmed")
            }
        }

        live = GeminiLiveDuplexEngine(
            context = this,
            apiKeyProvider = { liveKey },
            liveModelProvider = { prefs.settings.value.geminiLiveVoiceModel },
            backgroundOwned = true,
            allowedProvider = { started && !closed && phase == "Live" && allowedOnlineAction() &&
                prefs.settings.value.useLiveSessionAudio && prefs.settings.value.autoSpeak &&
                slotManager.slots.value.any { it.provider == com.example.data.SlotProvider.GEMINI && it.enabled && it.apiKey == liveKey && it.status != com.example.data.SlotStatus.INVALID_AUTH } },
            captureStartAllowed = { !ackPlaying },
            requireConfirmedWakeCommand = { false }, // Direct native voice trial; action authorization unchanged.
            playbackGainProvider = { com.example.voice.VocalStressRadar.currentNightGain(prefs.settings.value.nightWhisperEnabled) },
            voiceNameProvider = { prefs.settings.value.geminiTtsVoice },
            personaProvider = { prefs.settings.value.activePersona },
            languageProvider = { prefs.settings.value.languageTag },
            singleTurn = true,
            onTurnFinished = {
                if (phase == "Live" && !ackPlaying) {
                    voiceStage("Gemini Live turn finished")
                    returnToWake("Listening for Hey JARVIS")
                }
            },
            shouldRouteConfirmedInput = { repository.requiresCommandRouting(it) },
            shouldRouteWithNativeSearch = { repository.requiresCommandRouting(it, preferNativeSearch = true) },
            searchEnabledProvider = { prefs.settings.value.webSearchGrounding && allowedOnlineAction() },
            searchTool = { query -> repository.searchLiveWeb(query) },
            // The confirmed-device tool accepts only locally parsed ordinary commands.
            // A saved biometric preference must not gate these low-risk explicit actions.
            deviceEnabledProvider = { prefs.settings.value.nativeLiveDeviceControl && allowedOnlineAction() &&
                HandsFreeWakePolicy.localActionAllowed(screenReady(), lockedVoiceSession, false) },
            deviceTool = { command, allowed -> repository.executeLiveDeviceCommand(command, allowed) },
            silentExecutionProvider = { prefs.settings.value.silentExecution },
            liveToolEnabledProvider = { prefs.settings.value.nativeLiveDeviceControl && allowedOnlineAction() &&
                HandsFreeWakePolicy.localActionAllowed(screenReady(), lockedVoiceSession, prefs.settings.value.biometricSafetyLock) },
            liveTool = { name, args, allowed -> repository.executeLiveTool(name, args, allowed) },
            onRoutedInput = { command ->
                if (phase == "Live" && allowedOnlineAction()) {
                    liveSetupDeadline = 0L
                    phase = "Listening"
                    _serviceLiveState.value = null
                    liveKey = ""
                    accept(command, "Confirmed Live transcript routed to command pipeline")
                }
            },
            onBufferedCommand = { pcm -> recoverBufferedCommand(pcm) },
            onAuthRejected = { key, code ->
                slotManager.slots.value.filter { it.provider == com.example.data.SlotProvider.GEMINI && it.apiKey == key }
                    .forEach { slotManager.recordOutcome(it.id, code, 0L) }
            }
        )
        scope.launch {
            live.state.collect { state ->
                if (started && phase == "Live") {
                    if (state.error != null) {
                        voiceFailure("Live session interrupted — " + state.error)
                        if (!allowedOnlineAction() || !state.recaptureAllowed) {
                            returnToWake("Live reply interrupted — wake rearmed")
                        } else recoverLiveCapture()
                    }
                    else {
                        if (state.isConnected && liveSetupDeadline != 0L) {
                            liveSetupDeadline = 0L
                            voiceStage("Gemini Live connected")
                        }
                        _serviceLiveState.value = state
                        publish(state.statusText)
                    }
                }
            }
        }

        PreloadedAckPlayer.selectVoice(this, prefs.settings.value.geminiTtsVoice)
        PreloadedAckPlayer.warmLocalAckCache(this)

        scope.launch {
            input.state.collect { st ->
                if (started && phase == "Listening" && st.errorMessage != null) {
                    voiceFailure("Command transcription failed — " + st.errorMessage)
                    returnToWake("Listening for Hey JARVIS")
                }
            }
        }
        scope.launch {
            AgentHudBus.isAppInForeground.collect { foreground ->
                if (started && wakeMode && phase == "Wake idle") resumeAfterForeground()
            }
        }
        scope.launch {
            AgentHudBus.abortSignal.collect {
                if (started) {
                    if (wakeMode) returnToWake("Command cancelled — wake rearmed") else finish("Stopped")
                }
            }
        }

    }

    private fun voiceForegroundTypes(): Int = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
        ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
    else 0

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val recovery = getSharedPreferences("wake_recovery_guard", MODE_PRIVATE)
        val stickyRestart = intent == null && recovery.getBoolean("sticky_wake", false) && !recovery.getBoolean("pending", false)
        if (!stickyRestart && intent?.action != START && intent?.action != START_WAKE && intent?.action != START_CONTINUITY) {
            finish("Stopped")
            return START_NOT_STICKY
        }
        if (started) {
            if (intent?.action == START_WAKE && !wakeMode) {
                if (continuityOnly) {
                    try {
                        prefs.close()
                        initializeVoice()
                    } catch (error: Exception) {
                        Log.e("OmegaWake", "Wake initialization failed after continuity", error)
                        finish("Wake initialization failed", disablePreference = false)
                        return START_NOT_STICKY
                    }
                }
                continuityOnly = false
                wakeMode = true
                recovery.edit().putBoolean("sticky_wake", true).apply()
                returnToWake("Wake enabled")
            }
            return if (wakeMode) START_STICKY else START_NOT_STICKY
        }

        continuityOnly = intent?.action == START_CONTINUITY
        wakeMode = stickyRestart || intent?.action == START_WAKE
        if (wakeMode) recovery.edit().putBoolean("pending", true).commit()
        started = true
        try {
            ServiceCompat.startForeground(this, ID, notification("Starting JARVIS Voice Engine"), voiceForegroundTypes())
            if (continuityOnly) prefs = OmegaPreferences(this) else initializeVoice()
            if ((continuityOnly && !lockContinuityActive()) || !wakeAllowed() || (stickyRestart && !prefs.settings.value.wakeWordEnabled)) {
                finish("Grant Microphone, Notification & local wake consent first")
                return START_NOT_STICKY
            }
        } catch (error: Exception) {
            Log.e("OmegaWake", "Foreground voice initialization failed", error)
            finish("Wake start failed — check permissions or Android log", disablePreference = false)
            return START_NOT_STICKY
        } catch (error: LinkageError) {
            Log.e("OmegaWake", "Voice library initialization failed", error)
            finish("Wake library unavailable")
            return START_NOT_STICKY
        }

        scope.launch {
            while (started) {
                delay(if (phase == "Wake idle" && offlineWake != null) 300L else 150L)
                if (continuityOnly && !lockContinuityActive()) {
                    finish("Voice continuity ended", disablePreference = false)
                    break
                }
                if (!wakeAllowed()) {
                    finish("Stopped by privacy / permission setting")
                    break
                }
                if (!screenReady() && !lockContinuityActive() && !(lockedVoiceSession && lockedConversationAllowed()) &&
                    (!wakeMode || phase !in listOf("Wake idle", "Wake loading", "Locked acknowledgement"))) {
                    if (!wakeMode) {
                        finish("Stopped on screen lock")
                        break
                    }
                    returnToWake("Screen locked — offline wake standby")
                }
                if (lockedVoiceSession && !lockedConversationAllowed()) returnToWake("Locked voice consent revoked — wake rearmed")
                val now = SystemClock.elapsedRealtime()
                if (!screenReady() && !lockContinuityActive() && !prefs.settings.value.screenLockWakeEnabled) releasePowerLocks()
                if ((wakeMode || lockContinuityActive()) && (screenReady() || lockContinuityActive() || prefs.settings.value.screenLockWakeEnabled) &&
                    (listeningWakeLock?.isHeld != true || now >= powerRenewAt || now >= wifiCheckAt)) holdWakeCpu()
                if (ackPlaying && ackDeadline != 0L && now >= ackDeadline) {
                    voiceFailure("Acknowledgement completion callback timed out")
                    // Recover a missing callback only once playback is actually idle.
                    if (!AgentHudBus.isTtsBusy.value && allowedOnlineAction() && phase in setOf("Live", "Acknowledging")) {
                        ackPlaying = false
                        ackDeadline = 0L
                        if (phase == "Acknowledging") listen(forceTranscription = true)
                    } else returnToWake("Acknowledgement timed out — rearming wake")
                }
                if (phase == "Live" && liveSetupDeadline != 0L && now >= liveSetupDeadline) {
                    voiceFailure("Gemini Live connection setup exceeded wake budget")
                    recoverLiveCapture()
                }
                if (phase == "Buffered transcription" && !allowedOnlineAction()) returnToWake("Voice paused by privacy or network policy")
                if (phase in listOf("Listening", "Buffered transcription") && listenDeadline != 0L && now >= listenDeadline) {
                    voiceFailure("Command capture deadline exceeded")
                    returnToWake("Listening for Hey JARVIS")
                }
                if (phase == "Live" && (!allowedOnlineAction() || !prefs.settings.value.useLiveSessionAudio || !prefs.settings.value.autoSpeak ||
                    prefs.settings.value.languageTag != liveLanguageAtStart || prefs.settings.value.geminiTtsVoice != liveVoiceAtStart))
                    returnToWake("Live audio paused")
                if (offlineCommandTurn && !backgroundOfflineCommandAllowed())
                    returnToWake("Offline command authorization changed — wake rearmed")
                if (!offlineCommandTurn && !prefs.settings.value.geminiEnabled && phase in listOf("Listening", "Thinking", "Speaking", "Live"))
                    returnToWake("Gemini disabled — offline wake standby")
                if (phase in listOf("Thinking", "Speaking") && replyDeadline != 0L && now >= replyDeadline) {
                    voiceFailure("Reply deadline exceeded during " + phase)
                    returnToWake("Reply timed out — rearming wake")
                }
                if (wakeMode) {
                    if (phase == "Wake idle") {
                        val budget = com.example.ai.MasterIntelligenceCore.currentBudget()
                        val busy = wakeAudioBusy()
                        val warmInterval = maxOf(240_000L, com.example.ai.EnergyThermalPolicy.optionalMaintenanceIntervalMs(budget))
                        if (now - lastIdlePrewarmAtMs >= warmInterval &&
                            com.example.ai.EnergyThermalPolicy.allowOptionalNetworkWarmup(budget, busy) &&
                            prefs.settings.value.geminiEnabled && prefs.settings.value.cloudAudioConsentGranted &&
                            !prefs.settings.value.micPrivacyMuted && hasValidatedInternet()) {
                            lastIdlePrewarmAtMs = now
                            live.prewarmCatalog(slotManager.getOrderedChatSlots().firstOrNull()?.apiKey.orEmpty())
                        }
                        val hasActiveWake = offlineWake != null
                        if (hasActiveWake && offlineWake?.customPhrase != prefs.settings.value.customWakePhrase) {
                            releaseWake(keepCpuAwake = true)
                            retryAt = now + 250L
                            publish("Wake phrase updated — rearming")
                        } else if ((!offlineWakeAllowed() || busy) && hasActiveWake) {
                            // Retain the bounded lock across our own transient mic/TTS handoff.
                            val appAudioHandoff = AgentHudBus.isMainMicBusy.value || AgentHudBus.isTtsBusy.value
                            releaseWake(keepCpuAwake = appAudioHandoff)
                            retryAt = now + 250L
                            val reason = when {
                                !screenReady() && !prefs.settings.value.screenLockWakeEnabled -> "lock wake disabled"
                                AgentHudBus.isMainMicBusy.value -> "command microphone busy"
                                AgentHudBus.isTtsBusy.value -> "voice playback busy"
                                else -> "audio mode ${runCatching { getSystemService(AudioManager::class.java)?.mode }.getOrNull() ?: -1} or privacy restriction"
                            }
                            publish("Offline wake paused — " + reason)
                        } else if (offlineWake?.captureStalled(now) == true) {
                            wakeFailures = (wakeFailures + 1).coerceAtMost(10)
                            val error = IllegalStateException("Offline wake PCM stopped arriving")
                            com.example.security.CrashRecoveryHandler.reportEngineFailure("Offline wake watchdog", error)
                            retryOfflineWake(HandsFreeWakePolicy.retryDelay(wakeFailures), "Wake PCM stalled — recovering microphone")
                        } else if (hasActiveWake && wakeSessionDeadline != 0L && now >= wakeSessionDeadline) {
                            // Renew the bounded lock without restarting audio or inference.
                             wakeSessionDeadline = now + WAKE_CPU_RENEW_MS
                             holdWakeCpu()
                        } else if (!busy && !hasActiveWake && now >= retryAt) {
                            armWake()
                        }
                    }
                }
            }
        }

        if (wakeMode) {
            recovery.edit().putBoolean("sticky_wake", true).apply()
            phase = "Wake idle"
            retryAt = 0L
            if (com.example.ai.EnergyThermalPolicy.allowOptionalNetworkWarmup(
                    com.example.ai.MasterIntelligenceCore.currentBudget(), wakeAudioBusy()) &&
                prefs.settings.value.geminiEnabled && prefs.settings.value.cloudAudioConsentGranted &&
                !prefs.settings.value.micPrivacyMuted && hasValidatedInternet()) {
                lastIdlePrewarmAtMs = SystemClock.elapsedRealtime()
                live.prewarmCatalog(slotManager.getOrderedChatSlots().firstOrNull()?.apiKey.orEmpty())
            }
        } else if (continuityOnly) {
            phase = "Foreground continuity"
            holdWakeCpu()
            publish("Voice continuity active")
        } else {
            listen()
        }
        return if (wakeMode) START_STICKY else START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Reassert the existing foreground notification and bounded CPU lease.
        // Never launch a new microphone FGS from an alarm or a killed process.
        super.onTaskRemoved(rootIntent)
        if (started && wakeMode && !closed && wakeAllowed()) {
            holdWakeCpu()
            runCatching {
                // Reassert only this already-running, permitted foreground service. Never resurrect a stopped process.
                ServiceCompat.startForeground(this, ID, notification(_status.value), voiceForegroundTypes())
            }.onFailure { error ->
                com.example.security.CrashRecoveryHandler.reportEngineFailure("Foreground notification refresh", error)
            }
            // Existing watchdog handles delayed recovery; task removal must not shorten error backoff.
            if (phase == "Wake idle" && offlineWake == null && SystemClock.elapsedRealtime() >= retryAt && offlineWakeAllowed()) armWake()
        }
    }

    private fun recoverBufferedCommand(pcm: ByteArray) {
        if (phase != "Live" || ackPlaying || !allowedOnlineAction()) { pcm.fill(0); return }
        phase = "Buffered transcription"
        liveSetupDeadline = 0L
        replyDeadline = 0L
        listenDeadline = SystemClock.elapsedRealtime() + 18_000L
        _serviceLiveState.value = null
        liveKey = ""
        voiceStage("Live transcript deadline: recovering original PCM via free REST transcription")
        publish("Listening for command...")
        val token = ++responseGeneration
        responseJob = scope.launch {
            try {
                val result = withTimeoutOrNull(15_000L) {
                    repository.transcribeBufferedCommand(pcm, prefs.settings.value.languageTag) {
                        started && !closed && phase == "Buffered transcription" && token == responseGeneration && allowedOnlineAction()
                    }
                }
                if (token != responseGeneration || phase != "Buffered transcription" || !allowedOnlineAction()) return@launch
                val text = result?.getOrNull().orEmpty()
                if (text.isBlank()) {
                    voiceFailure("Buffered transcription unavailable — no command executed")
                    returnToWake("Listening for Hey JARVIS")
                } else {
                    voiceStage("Buffered transcription returned text; validating command")
                    phase = "Listening"
                    accept(text, "Confirmed Live transcript routed to command pipeline (buffered recovery)")
                }
            } finally { pcm.fill(0) }
        }
    }

    private fun recoverLiveCapture() {
        if (phase != "Live" || !allowedOnlineAction()) returnToWake("Live session paused — wake rearmed")
        else {
            forceTranscriptionAfterAck = true
            phase = "Acknowledging"
            liveSetupDeadline = 0L
            replyDeadline = 0L
            live.disconnect()
            _serviceLiveState.value = null
            liveKey = ""
            voiceStage("Live recovery: switching to verified command transcription")
            if (!ackPlaying) listen(forceTranscription = true)
        }
    }

    private fun listenOfflineCommand() {
        if (!backgroundOfflineCommandAllowed()) {
            returnToWake("Offline command unavailable — wake rearmed")
            return
        }
        releaseWake(keepCpuAwake = true)
        input.stopListening()
        offlineCommandTurn = true
        phase = "Listening"
        listenDeadline = SystemClock.elapsedRealtime() + HandsFreeWakePolicy.BACKGROUND_COMMAND_DEADLINE_MS
        publish("Listening for command...")
        input.startListening(prefs.settings.value.languageTag, preferOffline = true,
            timeoutMs = HandsFreeWakePolicy.BACKGROUND_COMMAND_CAPTURE_MS)
    }

    private fun acceptOfflineCommand(command: String) {
        if (!offlineCommandTurn || phase != "Listening" || !backgroundOfflineCommandAllowed() ||
            command !in com.example.voice.VoiceSessionDeadlinePolicy.offlineCommands) {
            returnToWake("Offline command rejected — wake rearmed")
            return
        }
        listenDeadline = 0L
        phase = "Thinking"
        replyDeadline = SystemClock.elapsedRealtime() + 10_000L
        val token = ++responseGeneration
        responseJob = scope.launch {
            val job = coroutineContext[Job]
            val reply = withTimeoutOrNull(8_000L) {
                repository.executeOfflineHardwareCommand(command) {
                    job?.isActive == true && token == responseGeneration && offlineCommandTurn &&
                        phase == "Thinking" && backgroundOfflineCommandAllowed()
                }
            }
            if (token != responseGeneration) return@launch
            if (reply.isNullOrBlank() || !backgroundOfflineCommandAllowed() || !prefs.settings.value.autoSpeak) {
                returnToWake("Offline command finished — wake rearmed")
                return@launch
            }
            phase = "Speaking"
            replyDeadline = SystemClock.elapsedRealtime() + HandsFreeWakePolicy.REPLY_DEADLINE_MS
            publish("Speaking Telugu/English reply")
            tts.configure("en-IN")
            tts.speak(reply, offlinePreview = true)
        }
    }

    private fun listen(forceTranscription: Boolean = false) {
        if (!allowedOnlineAction()) {
            returnToWake("Online command requires internet and permitted voice consent")
            return
        }
        releaseWake(keepCpuAwake = true)
        if (!forceTranscription && startNativeLiveIfAllowed()) return
        // Clear any previous error before exposing the new Listening phase to the
        // state collector; stale STT errors must not cancel a fresh wake turn.
        input.stopListening()
        phase = "Listening"
        voiceStage("Starting command transcription")
        listenDeadline = SystemClock.elapsedRealtime() + HandsFreeWakePolicy.BACKGROUND_COMMAND_DEADLINE_MS
        publish("Listening for command...")
        input.startListening(prefs.settings.value.languageTag, preferOffline = false, timeoutMs = HandsFreeWakePolicy.BACKGROUND_COMMAND_CAPTURE_MS)
    }

    private fun accept(text: String, validatedStage: String? = null) {
        if (!allowedOnlineAction()) {
            voiceStage("Command rejected: session authorization expired")
            returnToWake("Screen locked")
            return
        }
        if (phase != "Listening" && phase != "Acknowledging") {
            voiceStage("Command rejected: capture phase changed")
            return
        }
        val command = HandsFreeWakePolicy.commandAfterWake(text)
        val selection = com.example.cognitive.AssistantSelection.parseCommand(command)
        val explicit = selection != null || com.example.cognitive.FridayTaskEngines.feedbackCommand(command) != null ||
            com.example.cognitive.FridayTaskEngines.panelQuestion(command) != null ||
            com.example.ai.SelfUpgradeManager.isUpgradeTrigger(command) ||
            com.example.autonomous.VoiceUpgradeIntentParser.parse(command) != null ||
            com.example.ai.DirectDeviceCommand.parsePlan(command) != null ||
            com.example.ai.JarvisCapabilityManifest.isRequest(command) ||
            com.example.ai.VoiceExpenseLedger.isRequest(command) ||
            com.example.ai.SmartAiTaskRouter.isCasualConversation(command)
        val rejection = if (command.isBlank()) "empty_or_wake_only"
            else if (wakeMode && validatedStage != null)
                com.example.voice.AntiGhostWakePolicy.confirmedSpeechRejectionReason(command)
            else if (wakeMode) com.example.voice.AntiGhostWakePolicy.rejectionReason(command, explicit) else null
        if (rejection != null) {
            voiceStage("Command rejected: $rejection")
            // Ambiguous recovered speech gets one brief clarification, never an inferred device action.
            if (validatedStage != null && rejection in setOf("unrecognized_intent", "too_few_meaningful_words") &&
                prefs.settings.value.autoSpeak) {
                listenDeadline = 0L
                awaitingFinalReply = false
                phase = "Speaking"
                replyDeadline = SystemClock.elapsedRealtime() + 20_000L
                publish("Speaking Telugu/English reply")
                val locale = com.example.voice.VoiceSpeechPolicy.recognizedLocale(command)
                tts.configure(locale)
                tts.speak(if (locale == "te-IN") "Boss, command స్పష్టంగా వినిపించలేదు. మళ్లీ చెప్పండి." else
                    "Boss, I didn't catch that. Please say it again.")
            } else returnToWake("Listening for Hey JARVIS")
            return
        }
        if (selection != null) {
            prefs.update { it.selectAssistant(selection) }
            PreloadedAckPlayer.selectVoice(this, prefs.settings.value.geminiTtsVoice)
            returnToWake("${selection.name} mode selected")
            return
        }
        val current = prefs.settings.value
        if (current.selectTaskPersona(command) != current) prefs.update { it.selectTaskPersona(command) }
        validatedStage?.let(::voiceStage)
        com.example.ai.OmegaSupremeOrchestrator.recordVoiceInput()
        voiceStage("Command transcript captured; AI request started")
        listenDeadline = 0L
        awaitingFinalReply = true
        phase = "Thinking"
        replyDeadline = SystemClock.elapsedRealtime() + HandsFreeWakePolicy.REPLY_DEADLINE_MS
        publish("Thinking...")
        val responseToken = ++responseGeneration
        responseJob = scope.launch {
            val requestJob = coroutineContext[Job]
            var streamStarted = false
            var streamFinalized = false
            val reply = withTimeoutOrNull(45_000L) {
                // Only a confirmed transcript in an opted-in locked voice session may
                // enter the narrow hardware path. The existing local/model gates stay intact.
                if (lockedVoiceSession && !screenReady()) {
                    repository.executeLockedHardwareCommand(command.take(1_000)) {
                        requestJob?.isActive == true && responseToken == responseGeneration &&
                            phase == "Thinking" && started && !closed && lockedVoiceSession &&
                            lockedConversationAllowed() && allowedOnlineAction() &&
                            runCatching { getSystemService(KeyguardManager::class.java)?.isDeviceLocked == true }.getOrDefault(false)
                    }?.let { return@withTimeoutOrNull it }
                }
                val explicitPlan = com.example.ai.DirectDeviceCommand.parsePlan(command)
                val ordinaryCommand = explicitPlan?.all { it.tool in com.example.ai.DirectDeviceCommand.ordinaryTools } == true
                val explicitCommunication = explicitPlan?.singleOrNull()?.tool in com.example.ai.DirectDeviceCommand.explicitCommunicationTools
                val explicitRoutine = explicitPlan?.singleOrNull()?.tool == "run_routine" && AgentHudBus.isAppInForeground.value
                val unifiedControl = com.example.control.DeviceControlEngine.isSupportedCommand(command)
                repository.answerBackgroundQuestion(command.take(1_000), allowExplicitLocal = {
                    requestJob?.isActive != false && responseToken == responseGeneration &&
                        phase in listOf("Thinking", "Speaking") && allowedOnlineAction() &&
                        HandsFreeWakePolicy.localActionAllowed(screenReady(), lockedVoiceSession, !ordinaryCommand && !explicitCommunication && !explicitRoutine && prefs.settings.value.biometricSafetyLock && !unifiedControl)
                }) { partial ->
                    main.post {
                        if (responseToken == responseGeneration && !streamFinalized && allowedOnlineAction() && prefs.settings.value.autoSpeak && phase in listOf("Thinking", "Speaking")) {
                            if (!streamStarted) {
                                phase = "Speaking"
                                publish("Speaking Telugu/English reply")
                                tts.configure(TeluguVoiceReplies.effectiveLocale(prefs.settings.value.languageTag, utterance = partial))
                                tts.beginSentenceStream()
                                streamStarted = true
                            }
                            if (tts.isSentenceStreamActive) tts.offerSentenceStream(partial)
                        }
                    }
                }.getOrNull()
            }

            streamFinalized = true
            coroutineContext.ensureActive()
            if (responseToken != responseGeneration) return@launch
            awaitingFinalReply = false
            if (!allowedOnlineAction()) {
                returnToWake("Session paused")
                return@launch
            }
            if (reply == null || reply.text.isBlank()) {
                voiceFailure("AI returned no reply before deadline")
                returnToWake("No AI reply — rearming wake")
                return@launch
            }
            if (!prefs.settings.value.autoSpeak) {
                returnToWake("Completed")
                return@launch
            }
            voiceStage("AI reply received; starting voice output")
            val s = prefs.settings.value
            phase = "Speaking"
            // Give synthesis and playback their own bounded budget.
            replyDeadline = SystemClock.elapsedRealtime() + HandsFreeWakePolicy.REPLY_DEADLINE_MS
            publish("Speaking Telugu/English reply")
            tts.configure(TeluguVoiceReplies.effectiveLocale(s.languageTag, utterance = reply.text))
            if (reply.nativeWebReply) {
                if (streamStarted) tts.stop()
                phase = "Speaking"
                tts.speak(com.example.ai.formatForSpeech(reply.text), offlinePreview = reply.offlineSpeechOnly)
            } else if (streamStarted) {
                if (tts.isSentenceStreamActive) tts.offerSentenceStream(reply.text, final = true)
                else if (!tts.hasSpeechPlaybackStarted) {
                    voiceStage("Voice stream failed before playback; speaking final reply once")
                    tts.speak(com.example.ai.formatForSpeech(reply.text).take(1_500))
                } else {
                    voiceFailure("Voice stream interrupted after playback started; no duplicate playback")
                    returnToWake("Voice reply interrupted — wake rearmed")
                }
            } else tts.speak(reply.text.take(1_500))
        }
    }

    private fun notification(message: String): Notification {
        val open = PendingIntent.getActivity(
            this,
            1071,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val ask = PendingIntent.getActivity(
            this, 1073, Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_START_LISTENING, true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val appUpdates = PendingIntent.getActivity(
            this, 1074, Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_OPEN_APP_UPDATES, true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        @Suppress("DEPRECATION")
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Notification.Builder(this, CHANNEL) else Notification.Builder(this)

        // Redacted diagnostic status remains available inside the app; never forward raw
        // provider errors or private command text into the notification shade.
        val status = if (phase == "Live" && !ackPlaying && message != "Speaking..." && message != "Finishing audio") {
            when {
                message.startsWith("Thinking", ignoreCase = true) -> "Thinking..."
                message.contains("Speaking", ignoreCase = true) -> "Speaking..."
                else -> "Listening for command..."
            }
        } else com.example.ai.OmegaSupremeOrchestrator.notificationStatus(message)

        // Pre-channel Android versions still require explicit silent notification defaults.
        @Suppress("DEPRECATION")
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) builder.setDefaults(0)
        return builder
            .setSmallIcon(com.example.R.drawable.mic_ic_jarvis_helmet)
            .setContentTitle("JARVIS V1000 • OMEGA CORE")
            .setColor(android.graphics.Color.rgb(34, 211, 238))
            .setContentText(status)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Ask Now", ask).build())
            .addAction(Notification.Action.Builder(null, "App Updates", appUpdates).build())
            .build()
    }

    private fun publish(message: String) {
        if (message.startsWith("Listening •") || message.startsWith("Offline wake paused")) {
            val guard = getSharedPreferences("wake_recovery_guard", MODE_PRIVATE)
            if (guard.getBoolean("pending", false)) guard.edit().putBoolean("pending", false).apply()
        }
        if (_status.value == message) return
        _status.value = message
        // Keep notification Binder work out of the immediate local wake/ack path.
        // Skip obsolete states and never resurrect a notification after service shutdown.
        main.post {
            if (started && !closed && _status.value == message) {
                runCatching { getSystemService(NotificationManager::class.java).notify(ID, notification(message)) }
            }
        }
    }

    private fun finish(message: String, disablePreference: Boolean = true) {
        getSharedPreferences("wake_recovery_guard", MODE_PRIVATE).edit().putBoolean("sticky_wake", false).putBoolean("pending", false).apply()
        if (::prefs.isInitialized && wakeMode && disablePreference) runCatching { prefs.update { it.copy(wakeWordEnabled = false) } }
        started = false
        ackPlaying = false
        lockedVoiceSession = false
        phase = "Idle"
        _serviceLiveState.value = null
        _status.value = message
        runCatching { getSystemService(NotificationManager::class.java).cancel(WAKE_ALERT_ID) }
        releaseWake()
        ++responseGeneration
        responseJob?.cancel()
        if (::live.isInitialized) runCatching { live.disconnect() }
        liveKey = ""
        if (::input.isInitialized) runCatching { input.stopListening() }
        if (::tts.isInitialized) runCatching { tts.stop() }
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    override fun onDestroy() {
        started = false
        ackPlaying = false
        lockedVoiceSession = false
        closed = true
        _serviceLiveState.value = null
        if (screenReceiverRegistered) {
            runCatching { unregisterReceiver(screenReceiver) }
            screenReceiverRegistered = false
        }
        releaseWake()
        if (instance === this) instance = null
        scope.cancel()
        wakeDispatcher.close()
        // Bank shutdown waits for the cancelled inference worker, never closes an active native session.
        CoroutineScope(Dispatchers.IO + exceptionHandler).launch { wakeModelBank.close() }
        if (::live.isInitialized) runCatching { live.release() }
        liveKey = ""
        if (::input.isInitialized) runCatching { input.release() }
        if (::tts.isInitialized) runCatching { tts.release() }
        if (::slotManager.isInitialized) runCatching { slotManager.close() }
        if (::prefs.isInitialized) runCatching { prefs.close() }
        if (::db.isInitialized) runCatching { db.close() }
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        if (phase != "Idle") _status.value = "Stopped"
        // Clear any legacy wake alert left by an older installed version.
        runCatching { getSystemService(NotificationManager::class.java).cancel(WAKE_ALERT_ID) }
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "jarvis_online_voice"
        private const val WAKE_CPU_LEASE_MS = 6L * 60L * 60L * 1000L
        private const val WAKE_CPU_RENEW_MS = WAKE_CPU_LEASE_MS - 60_000L
        private const val ID = 10701
        private const val WAKE_ALERT_ID = 10702
        private var instance: OnlineBackgroundVoiceService? = null
        private const val START_WAKE = "com.example.action.ONLINE_WAKE_START"
        private const val START = "com.example.action.ONLINE_VOICE_START"
        private const val START_CONTINUITY = "com.example.action.ONLINE_VOICE_CONTINUITY"
        private const val STOP = "com.example.action.ONLINE_VOICE_STOP"
        private val _status = MutableStateFlow("Idle")
        val status = _status.asStateFlow()
        private val _serviceLiveState = MutableStateFlow<LiveDuplexState?>(null)
        val serviceLiveState = _serviceLiveState.asStateFlow()
        private val _wakeAckResult = MutableStateFlow(0L to false)
        val wakeAckResult = _wakeAckResult.asStateFlow()

        /**
         * Starts the existing foreground microphone service so an authorized turn keeps
         * microphone access after the activity pauses for a lock. It does not start a
         * wake recognizer or capture session.
         */
        fun startForLockContinuity(context: Context): Boolean {
            if (instance?.started == true) return true
            return runCatching {
                ContextCompat.startForegroundService(context,
                    Intent(context, OnlineBackgroundVoiceService::class.java).setAction(START_CONTINUITY))
                true
            }.getOrDefault(false)
        }

        /** Stops a service that was started only to hold microphone access across a lock. */
        fun stopIfNotWake(context: Context) {
            val running = instance ?: return
            if (running.continuityOnly) stop(context)
        }

        fun start(context: Context): Boolean {
            if (!AgentHudBus.isAppInForeground.value) return false
            return runCatching {
                ContextCompat.startForegroundService(context, Intent(context, OnlineBackgroundVoiceService::class.java).setAction(START))
                true
            }.getOrDefault(false)
        }

        fun startWake(context: Context): Boolean {
            if (instance?.let { it.started && it.wakeMode } == true) {
                // Re-enabling an already healthy service must not leave a false crash-start marker.
                if (OfflineWakeSession.metrics.value.captureActive) context.getSharedPreferences("wake_recovery_guard", Context.MODE_PRIVATE)
                    .edit().putBoolean("pending", false).apply()
                return true
            }
            if (!AgentHudBus.isAppInForeground.value) return false
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return false
            if (context.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() != true) return false
            return runCatching {
                ContextCompat.startForegroundService(context, Intent(context, OnlineBackgroundVoiceService::class.java).setAction(START_WAKE))
                true
            }.getOrDefault(false)
        }

        fun yieldToForeground(context: Context) {
            val running = instance
            if (running?.wakeMode == true) {
                if (Looper.myLooper() == Looper.getMainLooper()) running.yieldForeground()
                else running.main.post { if (instance === running) running.yieldForeground() }
            } else if (running != null) stop(context)
        }

        fun foregroundReleased() {
            instance?.resumeAfterForeground()
        }

        /** The activity paused only because the screen locked during an authorized turn. */
        fun foregroundVoiceContinues() {
            instance?.onForegroundVoiceContinuing()
        }

        fun stop(context: Context) {
            context.getSharedPreferences("wake_recovery_guard", Context.MODE_PRIVATE).edit().putBoolean("sticky_wake", false).putBoolean("pending", false).apply()
            runCatching { context.stopService(Intent(context, OnlineBackgroundVoiceService::class.java)) }
        }
    }
}
