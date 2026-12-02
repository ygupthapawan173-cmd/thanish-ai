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
    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (!started || closed || !wakeMode) return
            if (intent?.action == Intent.ACTION_SCREEN_OFF && !lockedVoiceSession && phase !in setOf("Wake idle", "Locked acknowledgement")) {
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
    private var ackDeadline = 0L
    private var lastIdlePrewarmAtMs = 0L
    private var listenDeadline = 0L
    private var replyDeadline = 0L
    @Volatile private var phase = "Idle"
    private var responseJob: Job? = null
    private var responseGeneration = 0L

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

    private fun allowedOnlineAction(): Boolean = wakeAllowed() &&
        HandsFreeWakePolicy.onlineConversationAllowed(screenReady(), lockedVoiceSession, lockedConversationAllowed()) &&
        prefs.settings.value.geminiEnabled && prefs.settings.value.cloudAudioConsentGranted && hasValidatedInternet()

    private fun offlineWakeAllowed(): Boolean {
        val s = prefs.settings.value
        return wakeAllowed() && wakeMode && HandsFreeWakePolicy.offlineCaptureAllowed(
            s.onlineWakePriority, screenReady(), s.screenLockWakeEnabled, wakeAudioBusy()
        )
    }

    private fun resumeAfterForeground() {
        if (!started || !wakeMode || phase != "Wake idle") return
        if (offlineWake == null) {
            if (SystemClock.elapsedRealtime() >= retryAt && offlineWakeAllowed()) armWake()
        }
    }

    @Suppress("DEPRECATION")
    private fun holdWakeCpu() {
        if (!started || closed || !wakeMode || !wakeAllowed() ||
            (!screenReady() && !prefs.settings.value.screenLockWakeEnabled)) return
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
                // ELITE CAM retains its best-effort Wi-Fi lock across screen-off.
                // Android may ignore low-latency Wi-Fi locks in the background; offline wake is independent.
                val lock = listeningWifiLock ?: wifi.createWifiLock(if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF, "$packageName:voice-wifi").apply {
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
        wakeCollector?.cancel()
        wakeCollector = null
        val client = offlineWake
        offlineWake = null
        wakeSessionDeadline = 0L
        client?.stop()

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

    private fun returnToWake(message: String) {
        if (!wakeMode) { finish(message); return }
        phase = "Wake idle"
        lockedVoiceSession = false
        forceTranscriptionAfterAck = false
        ackPlaying = false
        ackDeadline = 0L
        listenDeadline = 0L
        replyDeadline = 0L
        ++responseGeneration
        responseJob?.cancel()
        responseJob = null
        if (::live.isInitialized) live.disconnect()
        _serviceLiveState.value = null
        liveKey = ""
        input.stopListening()
        tts.stop()
        releaseWake(keepCpuAwake = true)
        retryAt = SystemClock.elapsedRealtime() + 100L
        publish(message)
    }

    private fun yieldForeground() {
        if (!started || !wakeMode) return
        returnToWake("Wake standby — foreground active")
        retryAt = SystemClock.elapsedRealtime() + 250L
    }

    // Passive capture does not request playback focus or change the global audio mode.
    // Yield during calls and our own TTS/foreground mic; the existing ack player owns playback focus.
    private fun wakeAudioBusy(): Boolean {
        val mode = runCatching { getSystemService(AudioManager::class.java)?.mode }.getOrNull()
        return foregroundBusy() || AgentHudBus.isTtsBusy.value || AgentHudBus.isMainMicBusy.value ||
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
                _wakeAckResult.value = PreloadedAckPlayer.lastMeasuredAckMs to
                    (PreloadedAckPlayer.usingCachedLocalAudio && PreloadedAckPlayer.lastMeasuredAckMs > 0L)
                when (phase) {
                    "Live" -> Unit // The socket is already opening; capture gate is now open.
                    "Locked acknowledgement" -> returnToWake("Listening for Hey JARVIS")
                    "Acknowledging" -> {
                        if (!allowedOnlineAction()) {
                            returnToWake("Local wake acknowledged — online voice requires internet and consent")
                        } else if (inlineCommand.isNotBlank()) accept(inlineCommand) else listen(forceTranscriptionAfterAck)
                    }
                }
            }
        }
        // Speak once from the preloaded local cache. Network setup runs in parallel,
        // but the existing capture gate keeps the mic closed until acknowledgement ends.
        publish(if (locked) "Local voice acknowledgement" else "Acknowledging")
        PreloadedAckPlayer.playImmediateAck(this, settings.languageTag, wakeDetectedAtMs, finishAck)
        if ((!locked || lockedVoiceSession) && inlineCommand.isBlank()) startNativeLiveIfAllowed()
    }

    // One wake-triggered conversation owner across foreground, background and offline transitions.
    // Manual in-app microphone actions retain their existing explicit handoff.
    private fun startNativeLiveIfAllowed(): Boolean {
        val settings = prefs.settings.value
        if (!wakeMode || !allowedOnlineAction() || !settings.useLiveSessionAudio || !settings.autoSpeak) return false
        liveKey = slotManager.getOrderedChatSlots().firstOrNull()?.apiKey.orEmpty()
        if (liveKey.isBlank()) return false
        phase = "Live"
        liveLanguageAtStart = settings.languageTag
        liveVoiceAtStart = settings.geminiTtsVoice
        listenDeadline = 0L
        val continuous = settings.continuousConversation && !lockedVoiceSession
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
            lockedSessionAllowed = { lockedVoiceSession && allowedOnlineAction() }
        ) { text -> accept(text) }

        tts = TeluguTtsController(
            context = this,
            backgroundOwned = true,
            cloudSettings = { prefs.settings.value },
            slotManager = slotManager,
            backgroundCloudAllowed = { (phase == "Speaking" || phase == "Acknowledging") && allowedOnlineAction() }
        )
        tts.setOnSpeechFinished {
            if (phase == "Speaking" || phase == "Acknowledging") {
                returnToWake("Listening for Hey JARVIS")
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
            voiceNameProvider = { prefs.settings.value.geminiTtsVoice },
            languageProvider = { prefs.settings.value.languageTag },
            singleTurn = true,
            onTurnFinished = { if (phase == "Live") returnToWake("Listening for Hey JARVIS") },
            shouldRouteConfirmedInput = { repository.requiresCommandRouting(it) },
            shouldRouteWithNativeSearch = { repository.requiresCommandRouting(it, preferNativeSearch = true) },
            searchEnabledProvider = { prefs.settings.value.webSearchGrounding && !prefs.settings.value.zeroQuotaWebSearch },
            searchTool = { query -> repository.searchLiveWeb(query) },
            deviceEnabledProvider = { prefs.settings.value.nativeLiveDeviceControl && allowedOnlineAction() &&
                HandsFreeWakePolicy.localActionAllowed(screenReady(), lockedVoiceSession, prefs.settings.value.biometricSafetyLock) },
            deviceTool = { command, allowed -> repository.executeLiveDeviceCommand(command, allowed) },
            silentExecutionProvider = { prefs.settings.value.silentExecution },
            liveToolEnabledProvider = { prefs.settings.value.nativeLiveDeviceControl && allowedOnlineAction() &&
                HandsFreeWakePolicy.localActionAllowed(screenReady(), lockedVoiceSession, prefs.settings.value.biometricSafetyLock) },
            liveTool = { name, args, allowed -> repository.executeLiveTool(name, args, allowed) },
            onRoutedInput = { command ->
                if (phase == "Live" && allowedOnlineAction()) {
                    phase = "Listening"
                    _serviceLiveState.value = null
                    liveKey = ""
                    accept(command)
                }
            },
            onAuthRejected = { key, code ->
                slotManager.slots.value.filter { it.provider == com.example.data.SlotProvider.GEMINI && it.apiKey == key }
                    .forEach { slotManager.recordOutcome(it.id, code, 0L) }
            }
        )
        scope.launch {
            live.state.collect { state ->
                if (started && phase == "Live") {
                    if (state.error != null) {
                        if (!allowedOnlineAction()) returnToWake("Live session paused — wake rearmed")
                        else {
                            forceTranscriptionAfterAck = true
                            phase = "Acknowledging"
                            live.disconnect()
                            _serviceLiveState.value = null
                            liveKey = ""
                            if (!ackPlaying) listen(forceTranscription = true)
                        }
                    }
                    else {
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
                    returnToWake("Ready — ${st.errorMessage}")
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
        if (!stickyRestart && intent?.action != START && intent?.action != START_WAKE) {
            finish("Stopped")
            return START_NOT_STICKY
        }
        if (started) {
            if (intent?.action == START_WAKE && !wakeMode) {
                wakeMode = true
                recovery.edit().putBoolean("sticky_wake", true).apply()
                returnToWake("Wake enabled")
            }
            return if (wakeMode) START_STICKY else START_NOT_STICKY
        }

        wakeMode = stickyRestart || intent?.action == START_WAKE
        if (wakeMode) recovery.edit().putBoolean("pending", true).commit()
        started = true
        try {
            ServiceCompat.startForeground(this, ID, notification("Starting JARVIS Voice Engine"), voiceForegroundTypes())
            initializeVoice()
            if (!wakeAllowed() || (stickyRestart && !prefs.settings.value.wakeWordEnabled)) {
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
                if (!wakeAllowed()) {
                    finish("Stopped by privacy / permission setting")
                    break
                }
                if (!screenReady() && !(lockedVoiceSession && lockedConversationAllowed()) && (!wakeMode || phase !in listOf("Wake idle", "Wake loading", "Locked acknowledgement"))) {
                    if (!wakeMode) {
                        finish("Stopped on screen lock")
                        break
                    }
                    returnToWake("Screen locked — offline wake standby")
                }
                if (lockedVoiceSession && !lockedConversationAllowed()) returnToWake("Locked voice consent revoked — wake rearmed")
                val now = SystemClock.elapsedRealtime()
                if (!screenReady() && !prefs.settings.value.screenLockWakeEnabled) releasePowerLocks()
                if (wakeMode && (screenReady() || prefs.settings.value.screenLockWakeEnabled) &&
                    (listeningWakeLock?.isHeld != true || now >= powerRenewAt || now >= wifiCheckAt)) holdWakeCpu()
                if (ackPlaying && ackDeadline != 0L && now >= ackDeadline) {
                    returnToWake("Acknowledgement timed out — rearming wake")
                }
                if (phase == "Listening" && listenDeadline != 0L && now >= listenDeadline) returnToWake("Command timed out — rearming wake")
                if (phase == "Live" && (!allowedOnlineAction() || !prefs.settings.value.useLiveSessionAudio || !prefs.settings.value.autoSpeak ||
                    prefs.settings.value.languageTag != liveLanguageAtStart || prefs.settings.value.geminiTtsVoice != liveVoiceAtStart ||
                    (replyDeadline == 0L && !prefs.settings.value.continuousConversation))) returnToWake("Live audio paused")
                if (!prefs.settings.value.geminiEnabled && phase in listOf("Listening", "Thinking", "Speaking", "Live")) returnToWake("Gemini disabled — offline wake standby")
                if (phase in listOf("Thinking", "Speaking", "Live") && replyDeadline != 0L && now >= replyDeadline) returnToWake("Reply timed out — rearming wake")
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

    private fun listen(forceTranscription: Boolean = false) {
        if (!allowedOnlineAction()) {
            returnToWake("Online command requires internet and permitted voice consent")
            return
        }
        releaseWake(keepCpuAwake = true)
        if (!forceTranscription && startNativeLiveIfAllowed()) return
        phase = "Listening"
        listenDeadline = SystemClock.elapsedRealtime() + HandsFreeWakePolicy.BACKGROUND_COMMAND_DEADLINE_MS
        publish("Listening for command...")
        input.startListening(prefs.settings.value.languageTag, preferOffline = false, timeoutMs = HandsFreeWakePolicy.BACKGROUND_COMMAND_CAPTURE_MS)
    }

    private fun accept(text: String) {
        if (!allowedOnlineAction()) {
            returnToWake("Screen locked")
            return
        }
        if (phase != "Listening" && phase != "Acknowledging") return
        val command = HandsFreeWakePolicy.commandAfterWake(text)
        if (command.isBlank()) { returnToWake("Wake-only transcript — ready for Hey JARVIS"); return }
        listenDeadline = 0L
        phase = "Thinking"
        replyDeadline = SystemClock.elapsedRealtime() + HandsFreeWakePolicy.REPLY_DEADLINE_MS
        publish("Thinking...")
        val responseToken = ++responseGeneration
        responseJob = scope.launch {
            var streamStarted = false
            var streamFinalized = false
            val reply = withTimeoutOrNull(45_000L) {
                repository.answerBackgroundQuestion(command.take(1_000), allowExplicitLocal = { allowedOnlineAction() && HandsFreeWakePolicy.localActionAllowed(screenReady(), lockedVoiceSession, prefs.settings.value.biometricSafetyLock) }) { partial ->
                    main.post {
                        if (responseToken == responseGeneration && !streamFinalized && allowedOnlineAction() &&
                            prefs.settings.value.autoSpeak && phase in listOf("Thinking", "Speaking")) {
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
            if (!allowedOnlineAction()) {
                returnToWake("Session paused")
                return@launch
            }
            if (reply == null || reply.text.isBlank()) {
                returnToWake("No AI reply — rearming wake")
                return@launch
            }
            if (!prefs.settings.value.autoSpeak) {
                returnToWake("Completed")
                return@launch
            }
            val s = prefs.settings.value
            phase = "Speaking"
            publish("Speaking Telugu/English reply")
            tts.configure(TeluguVoiceReplies.effectiveLocale(s.languageTag, utterance = reply.text))
            if (reply.nativeWebReply) {
                if (streamStarted) tts.stop()
                phase = "Speaking"
                tts.speak(com.example.ai.formatForSpeech(reply.text), offlinePreview = true)
            } else if (streamStarted) {
                if (tts.isSentenceStreamActive) tts.offerSentenceStream(reply.text, final = true)
                else returnToWake("Voice stream unavailable — rearming wake")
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
        val stop = PendingIntent.getService(
            this,
            1072,
            Intent(this, OnlineBackgroundVoiceService::class.java).setAction(STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        @Suppress("DEPRECATION")
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Notification.Builder(this, CHANNEL) else Notification.Builder(this)

        val status = when (_status.value) {
            "Listening • Offline local wake (Vosk)" -> "Jarvis is listening\nSpeak your request now"
            "Acknowledging" -> "Jarvis is ready\nConnected. Say your request or \"Hey Jarvis\"."
            "Locked acknowledgement" -> "Jarvis is in the background\nSay \"Hey Jarvis\" to wake me up"
            "Offline wake paused — screen lock disabled" -> "Jarvis is in the background\nSay \"Hey Jarvis\" to wake me up"
            "Offline wake standby — microphone busy" -> "Jarvis is in the background\nSay \"Hey Jarvis\" to wake me up"
            "Offline wake paused — Wake phrase changed — rearming" -> "Jarvis is in the background\nSay \"Hey Jarvis\" to wake me up"
            "Offline wake retry —" -> "Jarvis is in the background\nSay \"Hey Jarvis\" to wake me up"
            "Wake enabled" -> "Jarvis is ready\nConnected. Say your request or \"Hey Jarvis\"."
            "Wake standby — foreground active" -> "Jarvis is in the background\nSay \"Hey Jarvis\" to wake me up"
            "Screen locked — offline wake standby" -> "Jarvis is in the background\nSay \"Hey Jarvis\" to wake me up"
            "Locked voice consent revoked — wake rearmed" -> "Jarvis is ready\nConnected. Say your request or \"Hey Jarvis\"."
            "Gemini disabled — offline wake standby" -> "Jarvis is ready\nConnected. Say your request or \"Hey Jarvis\"."
            "Local voice acknowledgement" -> "Starting up…"
            "Acknowledging" -> "Starting up…"
            "Connecting Gemini Live native audio" -> "Jarvis is reconnecting\nConnection: pending. Requests may not be heard yet."
            "Live" -> "Jarvis is listening\nSpeak your request now"
            "Speaking Telugu/English reply" -> "Jarvis is replying\nAudio response is playing"
            "Thinking…" -> "Jarvis is thinking\nProcessing your request"
            "Reply timed out — rearming wake" -> "Jarvis did not reply\nConnection is active. Repeat your request."
            "Command timed out — rearming wake" -> "Jarvis did not reply\nConnection is active. Repeat your request."
            "Session paused" -> "Jarvis did not reply\nConnection is active. Repeat your request."
            "No AI reply — rearming wake" -> "Jarvis did not reply\nConnection is active. Repeat your request."
            "Voice stream unavailable — rearming wake" -> "Jarvis did not reply\nConnection is active. Repeat your request."
            "Completed" -> "Jarvis is ready\nConnected. Say your request or \"Hey Jarvis\"."
            "Starting JARVIS Voice Engine" -> "Jarvis is ready\nConnected. Say your request or \"Hey Jarvis\"."
            "Grant Microphone, Notification & local wake consent first" -> "Permission required"
            "Wake service failed — see Android log" -> "Error"
            "Wake start failed — check permissions or Android log" -> "Permission required"
            "Wake library unavailable" -> "Error"
            "Stopped by privacy / permission setting" -> "Jarvis is ready\nConnected. Say your request or \"Hey Jarvis\"."
            "Stopped on screen lock" -> "Jarvis is ready\nConnected. Say your request or \"Hey Jarvis\"."
            "Stopped" -> "Jarvis is ready\nConnected. Say your request or \"Hey Jarvis\"."
            "Command cancelled — wake rearmed" -> "Jarvis is ready\nConnected. Say your request or \"Hey Jarvis\"."
            "Offline wake paused — lock wake disabled" -> "Jarvis is in the background\nSay \"Hey Jarvis\" to wake me up"
            "Offline wake paused — command microphone busy" -> "Jarvis is in the background\nSay \"Hey Jarvis\" to wake me up"
            "Offline wake paused — voice playback busy" -> "Jarvis is in the background\nSay \"Hey Jarvis\" to wake me up"
            "Offline wake paused — audio mode" -> "Jarvis is in the background\nSay \"Hey Jarvis\" to wake me up"
            "Wake PCM stalled — recovering microphone" -> "Jarvis is listening\nSpeak your request now"
            "Wake phrase updated — rearming" -> "Jarvis is ready\nConnected. Say your request or \"Hey Jarvis\"."
            "Wake paused — offline standby" -> "Jarvis is ready\nConnected. Say your request or \"Hey Jarvis\"."
            "Live session paused — wake rearmed" -> "Jarvis is ready\nConnected. Say your request or \"Hey Jarvis\"."
            "Tool unavailable or not authorized for this turn" -> "Jarvis is ready\nConnected. Say your request or \"Hey Jarvis\"."
            "Tool did not execute" -> "Jarvis is ready\nConnected. Say your request or \"Hey Jarvis\"."
            "Tool execution failed; outcome not verified" -> "Jarvis is ready\nConnected. Say your request or \"Hey Jarvis\"."
            "Unsupported direct command" -> "Jarvis is ready\nConnected. Say your request or \"Hey Jarvis\"."
            "Unlock and open JARVIS for this action" -> "Jarvis is ready\nConnected. Say your request or \"Hey Jarvis\"."
            "Device action no longer authorized" -> "Jarvis is ready\nConnected. Say your request or \"Hey Jarvis\"."
            "Action blocked: no eligible unlocked foreground request" -> "Jarvis is ready\nConnected. Say your request or \"Hey Jarvis\"."
            "Action authorization expired or settings changed" -> "Jarvis is ready\nConnected. Say your request or \"Hey Jarvis\"."
            "Web search is turned off in Settings." -> "Jarvis is ready\nConnected. Say your request or \"Hey Jarvis\"."
            "Invalid brightness percentage." -> "Jarvis is ready\nConnected. Say your request or \"Hey Jarvis\"."
            "Invalid volume percentage." -> "Jarvis is ready\nConnected. Say your request or \"Hey Jarvis\"."
            "Brightness unchanged." -> "Jarvis is ready\nConnected. Say your request or \"Hey Jarvis\"."
            "Volume unchanged." -> "Jarvis is ready\nConnected. Say your request or \"Hey Jarvis\"."
            "Invalid media command." -> "Jarvis is ready\nConnected. Say your request or \"Hey Jarvis\"."
            "Could not open WhatsApp." -> "Jarvis is ready\nConnected. Say your request or \"Hey Jarvis\"."
            "Multiple WhatsApp apps found. Please specify WhatsApp 1 or 2." -> "Jarvis is ready\nConnected. Say your request or \"Hey Jarvis\"."
            "Contact missing or ambiguous." -> "Jarvis is ready\nConnected. Say your request or \"Hey Jarvis\"."
            "Invalid WhatsApp message." -> "Jarvis is ready\nConnected. Say your request or \"Hey Jarvis\"."
            "WhatsApp draft requires spoken confirmation." -> "Jarvis is ready\nConnected. Say your request or \"Hey Jarvis\"."
            "WhatsApp send requested; delivery not verified." -> "Jarvis is ready\nConnected. Say your request or \"Hey Jarvis\"."
            "WhatsApp call requested; connection not verified." -> "Jarvis is ready\nConnected. Say your request or \"Hey Jarvis\"."
            "Could not open WhatsApp." -> "Jarvis is ready\nConnected. Say your request or \"Hey Jarvis\"."
            "Invalid phone number." -> "Jarvis is ready\nConnected. Say your request or \"Hey Jarvis\"."
            "Contact missing or ambiguous." -> "Jarvis is ready\nConnected. Say your request or \"Hey Jarvis\"."
            "Could not open WhatsApp." -> "Jarvis is ready\nConnected. Say your request or \"Hey Jarvis\"."
            "WhatsApp draft opened. Confirm Send in WhatsApp." -> "Jarvis is ready\nConnected. Say your request or \"Hey Jarvis\"."
            "Pending confirmation" -> "Jarvis is ready\nConnected. Say your request or \"Hey Jarvis\"."
            "dispatches_unverified" -> "Jarvis is ready\nConnected. Say your request or \"Hey Jarvis\"."
            "verified" -> "Jarvis is ready\nConnected. Say your request or \"Hey Jarvis\"."
            "failed" -> "Jarvis did not reply\nConnection is active. Repeat your request."
            "dispatched_unverified" -> "Jarvis is ready\nConnected. Say your request or \"Hey Jarvis\"."
            "pending_confirmation" -> "Jarvis is ready\nConnected. Say your request or \"Hey Jarvis\"."
            "verified" -> "Jarvis is ready\nConnected. Say your request or \"Hey Jarvis\"."
            "unverified" -> "Jarvis did not reply\nConnection is active. Repeat your request."
            "screen inspected" -> "Jarvis is listening\nSpeak your request now"
            "screen inspected successfully" -> "Jarvis is listening\nSpeak your request now"
            "Screen inspected successfully. App:" -> "Jarvis is listening\nSpeak your request now"
            "Screen context unavailable: Screen is blank or inaccessible." -> "Jarvis is ready\nConnected. Say your request or \"Hey Jarvis\"."
            "Screen inspected successfully. App: " -> "Jarvis is listening\nSpeak your request now"
            "Invalid completion summary." -> "Task marked complete: summary required"
            "SILENT EXECUTION: Do NOT speak or play audio. Task completed silently." -> "Task marked complete"
            "Task marked complete: " -> "Task marked complete"
            "Invalid brightness percentage." -> "Jarvis is ready\nConnected. Say your request or \"Hey Jarvis\"."
            "Brightness unchanged." -> "Jarvis is ready\nConnected. Say your request or \"Hey Jarvis\"."
            "Invalid volume percentage." -> "Jarvis is ready\nConnected. Say your request or \"Hey Jarvis\"."
            "Volume unchanged." -> "Jarvis is ready\nConnected. Say your request or \"Hey Jarvis\"."
            "pause music" -> "Jarvis is listening\nSpeak your request now"
            "stop music" -> "Jarvis is listening\nSpeak your request now"
            "pause video" -> "Jarvis is listening\nSpeak your request now"
            "stop video" -> "Jarvis is listening\nSpeak your request now"
            "stop playback" -> "Jarvis is listening\nSpeak your request now"
            "pause" -> "Jarvis is listening\nSpeak your request now"
            "resume" -> "Jarvis is listening\nSpeak your request now"
            "next" -> "Jarvis is listening\nSpeak your request now"
            "previous" -> "Jarvis is listening\nSpeak your request now"
            "skip song" -> "Jarvis is listening\nSpeak your request now"
            "skip to next" -> "Jarvis is listening\nSpeak your request now"
            "go to previous" -> "Jarvis is listening\nSpeak your request now"
            "stop music" -> "Jarvis is listening\nSpeak your request now"
            "pause song" -> "Jarvis is listening\nSpeak your request now"
            "pause" -> "Jarvis is listening\nSpeak your request now"
            "play music" -> "Jarvis is listening\nSpeak your request now"
            "play song" -> "Jarvis is listening\nSpeak your request now"
            "play" -> "Jarvis is listening\nSpeak your request now"
            "volume up" -> "Jarvis is listening\nSpeak your request now"
            "volume down" -> "Jarvis is listening\nSpeak your request now"
            "increase volume" -> "Jarvis is listening\nSpeak your request now"
            "decrease volume" -> "Jarvis is listening\nSpeak your request now"
            "set volume" -> "Jarvis is listening\nSpeak your request now"
            "set brightness" -> "Jarvis is listening\nSpeak your request now"
            "toggle flashlight" -> "Jarvis is listening\nSpeak your request now"
            "open app" -> "Jarvis is listening\nSpeak your request now"
            "open website" -> "Jarvis is listening\nSpeak your request now"
            "search in chrome" -> "Jarvis is listening\nSpeak your request now"
            "search and play youtube" -> "Jarvis is listening\nSpeak your request now"
            "search youtube" -> "Jarvis is listening\nSpeak your request now"
            "youtube accessibility action" -> "Jarvis is listening\nSpeak your request now"
            "media playback control" -> "Jarvis is listening\nSpeak your request now"
            "send whatsapp message" -> "Jarvis is listening\nSpeak your request now"
            "whatsapp call" -> "Jarvis is listening\nSpeak your request now"
            "call contact" -> "Jarvis is listening\nSpeak your request now"
            "set volume action" -> "Jarvis is listening\nSpeak your request now"
            "set brightness action" -> "Jarvis is listening\nSpeak your request now"
            "toggle flashlight" -> "Jarvis is listening\nSpeak your request now"
            "click ui element" -> "Jarvis is listening\nSpeak your request now"
            "type text" -> "Jarvis is listening\nSpeak your request now"
            "scroll screen" -> "Jarvis is listening\nSpeak your request now"
            "press key" -> "Jarvis is listening\nSpeak your request now"
            "task completed" -> "Task marked complete"
            "inspect screen" -> "Jarvis is listening\nSpeak your request now"
            else -> _status.value ?: "Jarvis is ready\nConnected. Say your request or \"Hey Jarvis\"."
        }

        return builder
            .setSmallIcon(com.example.R.drawable.mic_ic_jarvis_helmet)
            .setContentTitle("JARVIS INFINITY ${com.example.BuildConfig.VERSION_NAME.substringBefore(' ')}")
            .setContentText(status)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setDefaults(0)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
    }

    private fun publish(message: String) {
        if (message.startsWith("Listening •") || message.startsWith("Offline wake paused")) {
            val guard = getSharedPreferences("wake_recovery_guard", MODE_PRIVATE)
            if (guard.getBoolean("pending", false)) guard.edit().putBoolean("pending", false).apply()
        }
        if (_status.value == message) return
        _status.value = message
        runCatching { getSystemService(NotificationManager::class.java).notify(ID, notification(message)) }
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
        private const val STOP = "com.example.action.ONLINE_VOICE_STOP"
        private val _status = MutableStateFlow("Idle")
        val status = _status.asStateFlow()
        private val _serviceLiveState = MutableStateFlow<LiveDuplexState?>(null)
        val serviceLiveState = _serviceLiveState.asStateFlow()
        private val _wakeAckResult = MutableStateFlow(0L to false)
        val wakeAckResult = _wakeAckResult.asStateFlow()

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
            if (running?.wakeMode == true) running.yieldForeground() else if (running != null) stop(context)
        }

        fun foregroundReleased() {
            instance?.resumeAfterForeground()
        }

        fun stop(context: Context) {
            context.getSharedPreferences("wake_recovery_guard", Context.MODE_PRIVATE).edit().putBoolean("sticky_wake", false).putBoolean("pending", false).apply()
            runCatching { context.stopService(Intent(context, OnlineBackgroundVoiceService::class.java)) }
        }
    }
}
