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
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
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
import com.example.control.AgentHudBus
import com.example.control.AgentHudState
import com.example.control.DeviceActionExecutor
import com.example.data.ApiSlotManager
import com.example.data.AppDatabase
import com.example.data.OmegaPreferences
import com.example.data.SlotProvider
import com.example.voice.CloudTranscribeClient
import com.example.voice.HandsFreeWakePolicy
import com.example.voice.PreloadedAckPlayer
import com.example.voice.StreamingVoiceEngineKind
import com.example.voice.TeluguTtsController
import com.example.voice.TeluguVoiceReplies
import com.example.voice.VoiceInputController
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * V110 Unified Native Microphone Foreground Service (Sections 6, 7, 8, 9, 11):
 * - Continuous online Gemini Transcribe Live wake; no on-device recognizer
 * - Preloaded instant "Yes Boss" response measuring actual device latency (`PreloadedAckPlayer`)
 * - Explicit ambient-cloud consent and screen-lock opt-in; commands still require unlock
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

    private lateinit var prefs: OmegaPreferences
    private lateinit var slotManager: ApiSlotManager
    private lateinit var db: AppDatabase
    private lateinit var repository: PanduAiRepository
    private lateinit var input: VoiceInputController
    private lateinit var tts: TeluguTtsController

    private var onlineWake: CloudTranscribeClient? = null
    private var wakeCollector: Job? = null
    private var listeningWakeLock: PowerManager.WakeLock? = null
    private var wakeSessionDeadline = 0L

    @Volatile private var started = false
    @Volatile private var wakeMode = false
    @Volatile private var closed = false
    @Volatile private var wakeGeneration = 0L
    private var retryAt = 0L
    private var wakeFailures = 0
    private var wakeDiagnosticChain = ""
    private var ackDeadline = 0L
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
            (!wakeMode || (s.cloudAudioConsentGranted && s.onlineWakePriority))
    }

    private fun allowedOnlineAction(): Boolean = wakeAllowed() && screenReady() && prefs.settings.value.cloudAudioConsentGranted && hasValidatedInternet()

    private fun onlineWakeAllowed(): Boolean {
        val s = prefs.settings.value
        return wakeAllowed() && wakeMode && HandsFreeWakePolicy.onlineCaptureAllowed(
            s.cloudAudioConsentGranted, s.onlineWakePriority, hasValidatedInternet(),
            screenReady(), s.screenLockWakeEnabled, wakeAudioBusy()
        )
    }

    private fun resumeAfterForeground() {
        if (!started || !wakeMode || phase != "Wake idle") return
        if (onlineWake == null && wakeFailures == 0) {
            retryAt = minOf(retryAt, SystemClock.elapsedRealtime())
            if (onlineWakeAllowed()) armWake()
        }
    }

    private fun holdWakeCpu(timeoutMs: Long) {
        if (!started || closed || !wakeMode || !wakeAllowed()) return
        runCatching {
            val lock = listeningWakeLock ?: getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:online-wake").apply {
                    setReferenceCounted(false)
                    listeningWakeLock = this
                }
            lock.acquire(timeoutMs)
        }.onFailure { Log.w("OmegaWake", "Unable to hold bounded wake CPU lock", it) }
    }

    private fun releaseWake(keepCpuAwake: Boolean = false) {
        ++wakeGeneration
        wakeCollector?.cancel()
        wakeCollector = null
        val client = onlineWake
        onlineWake = null
        wakeSessionDeadline = 0L
        runCatching { client?.release() }

        // Keep the CPU available across a short, bounded handoff / reconnect gap.
        if (keepCpuAwake && started && !closed && wakeMode && wakeAllowed() &&
            prefs.settings.value.screenLockWakeEnabled && hasValidatedInternet()) {
            holdWakeCpu(75_000L)
        } else {
            val lock = listeningWakeLock
            listeningWakeLock = null
            runCatching { if (lock?.isHeld == true) lock.release() }
        }
    }

    private fun returnToWake(message: String) {
        if (!wakeMode) { finish(message); return }
        phase = "Wake idle"
        ackDeadline = 0L
        listenDeadline = 0L
        replyDeadline = 0L
        ++responseGeneration
        responseJob?.cancel()
        responseJob = null
        input.stopListening()
        tts.stop()
        releaseWake(keepCpuAwake = true)
        retryAt = SystemClock.elapsedRealtime() + 150L
        publish(message)
    }

    private fun yieldForeground() {
        if (!started || !wakeMode || phase == "Wake loading") return
        returnToWake("Wake standby — foreground active")
        retryAt = SystemClock.elapsedRealtime() + 1_000L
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
        if (!onlineWakeAllowed()) {
            retryAt = now + 1_000L
            val message = if (!screenReady() && !prefs.settings.value.screenLockWakeEnabled) "Online wake paused — screen lock disabled"
                else if (!hasValidatedInternet()) "Online wake waiting for internet" else "Online wake standby — microphone busy"
            if (_status.value != message) publish(message)
            return
        }
        val configuredKey = prefs.settings.value.effectiveGeminiKey()
        val eligible = slotManager.getOrderedChatSlots().filter { it.provider == SlotProvider.GEMINI }
        val key = (eligible.firstOrNull { it.apiKey == configuredKey } ?: eligible.firstOrNull())?.apiKey.orEmpty()
        if (key.isBlank()) {
            retryAt = now + 10_000L
            publish("Online wake needs an eligible Gemini API key")
            return
        }
        val token = ++wakeGeneration
        wakeDiagnosticChain = java.util.UUID.randomUUID().toString()
        fun current() = started && !closed && wakeMode && token == wakeGeneration && phase == "Wake idle"
        val client = CloudTranscribeClient(
            StreamingVoiceEngineKind.GEMINI_TRANSCRIBE_LIVE, key,
            allowed = { current() && onlineWakeAllowed() && prefs.settings.value.effectiveGeminiKey() == configuredKey },
            continuousWake = true
        ) { transcript ->
            main.post {
                if (!current() || !onlineWakeAllowed()) return@post
                if (!HandsFreeWakePolicy.matchesOnlineWake(transcript)) return@post
                val detected = SystemClock.elapsedRealtime()
                val command = HandsFreeWakePolicy.commandAfterWake(transcript)
                releaseWake(keepCpuAwake = true)
                wakeFailures = 0
                handleWakeTriggered(detected, command)
            }
        }
        onlineWake = client
        wakeSessionDeadline = now + 310_000L
        holdWakeCpu(320_000L)
        publish("Connecting • Gemini Live online wake")
        wakeCollector = scope.launch {
            client.state.collect { st ->
                if (!current()) return@collect
                if (st.error != null) {
                    val renewal = st.error == "Online wake session renewal"
                    if (!renewal) com.example.security.CrashRecoveryHandler.recordProviderFailure(wakeDiagnosticChain, "Gemini background wake", com.example.security.DiagnosticRedaction.clean(st.error).replace(key, "[REDACTED]"))
                    wakeFailures = if (renewal) 0 else (wakeFailures + 1).coerceAtMost(10)
                    val wait = HandsFreeWakePolicy.reconnectDelay(st.error, wakeFailures, renewal)
                    retryOnlineWake(wait, if (renewal) "Renewing online wake session" else "Online wake retry — ${com.example.security.DiagnosticRedaction.clean(st.error).replace(key, "[REDACTED]")}")
                } else if (st.diagnosticsNote == "Listening" && !_status.value.startsWith("Listening • Online")) {
                    publish("Listening • Online Gemini wake (cloud microphone)")
                }
            }
        }
        try {
            client.start("auto", 300_000L)
        } catch (error: Exception) {
            retryOnlineWake(10_000L, "Online wake initialization failed — retry scheduled")
            com.example.security.CrashRecoveryHandler.recordRecoverable(this, "Online wake", error.message ?: "Initialization failed")
        } catch (error: LinkageError) {
            retryOnlineWake(60_000L, "Online wake audio runtime unavailable")
            com.example.security.CrashRecoveryHandler.recordRecoverable(this, "Online wake", error.message ?: "Audio runtime failed")
        }
    }

    private fun retryOnlineWake(delayMs: Long, message: String) {
        releaseWake(keepCpuAwake = true)
        retryAt = SystemClock.elapsedRealtime() + delayMs
        publish(message)
    }

    private fun handleWakeTriggered(wakeDetectedAtMs: Long, inlineCommand: String) {
        val s = prefs.settings.value
        if (!screenReady()) {
            // Online wake is consented; protected commands still require the device to be unlocked.
            phase = "Locked acknowledgement"
            ackDeadline = SystemClock.elapsedRealtime() + 4_500L
            // Audio-only wake feedback: never launch an activity or turn on the lock screen.
            // Protected commands remain gated behind Android authentication.
            publish("Hey JARVIS detected • unlock for commands")
            val token = wakeGeneration
            PreloadedAckPlayer.playImmediateAck(this, "en-IN", wakeDetectedAtMs) {
                main.post {
                    if (!closed && started && token == wakeGeneration && phase == "Locked acknowledgement") returnToWake("Listening for Hey JARVIS")
                }
            }
            return
        }

        if (AgentHudBus.isAppInForeground.value) {
            retryAt = SystemClock.elapsedRealtime() + 750L
            publish("Hey JARVIS — handed to active app")
            AgentHudBus.emitWakeTrigger(inlineCommand, wakeDetectedAtMs)
            return
        }

        phase = "Acknowledging"
        ackDeadline = SystemClock.elapsedRealtime() + 4_500L
        val token = wakeGeneration
        publish("Hey JARVIS detected — acknowledging")
        PreloadedAckPlayer.playImmediateAck(this, s.languageTag, wakeDetectedAtMs) {
            main.post {
                if (closed || !started || token != wakeGeneration || phase != "Acknowledging") return@post
                ackDeadline = 0L
                if (inlineCommand.isNotBlank()) accept(inlineCommand) else listen()
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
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
            sarvamKeyProvider = { prefs.settings.value.effectiveSarvamKey() },
            geminiKeyProvider = { prefs.settings.value.effectiveGeminiKey() },
            openAiKeyProvider = { prefs.settings.value.takeIf { it.openAiBaseUrl.trim().trimEnd('/') == "https://api.openai.com/v1" }?.effectiveOpenAiKey().orEmpty() },
            cloudConsentProvider = { prefs.settings.value.cloudAudioConsentGranted && !prefs.settings.value.micPrivacyMuted }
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

        val ackSettings = prefs.settings.value
        PreloadedAckPlayer.warmLocalAckCache(this, ackSettings.englishVoicePack, ackSettings.offlineEnglishSpeaker)

        scope.launch {
            input.state.collect { st ->
                if (started && phase == "Listening" && st.errorMessage != null) {
                    returnToWake("Ready — ${st.errorMessage}")
                }
            }
        }
        scope.launch {
            AgentHudBus.isAppInForeground.collect { foreground ->
                if (foreground && started && wakeMode && phase in listOf("Listening", "Acknowledging")) {
                    returnToWake("Foreground active — wake rearmed")
                }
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
            val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
            ServiceCompat.startForeground(this, ID, notification("Starting JARVIS Voice Engine"), fgsType)
            initializeVoice()
            if (!wakeAllowed() || (stickyRestart && !prefs.settings.value.wakeWordEnabled)) {
                finish("Grant Microphone, Notification & online wake consent first")
                return START_NOT_STICKY
            }
        } catch (error: Exception) {
            Log.e("OmegaWake", "Foreground voice initialization failed", error)
            finish("Wake start failed — check permissions or Android log")
            return START_NOT_STICKY
        } catch (error: LinkageError) {
            Log.e("OmegaWake", "Voice library initialization failed", error)
            finish("Wake library unavailable")
            return START_NOT_STICKY
        }

        scope.launch {
            while (started) {
                delay(150L)
                if (!wakeAllowed()) {
                    finish("Stopped by privacy / permission setting")
                    break
                }
                if (!screenReady() && (!wakeMode || phase !in listOf("Wake idle", "Wake loading", "Locked acknowledgement"))) {
                    if (!wakeMode) {
                        finish("Stopped on screen lock")
                        break
                    }
                    returnToWake("Screen locked — online wake standby")
                }
                val now = SystemClock.elapsedRealtime()
                if (phase in listOf("Acknowledging", "Locked acknowledgement") && ackDeadline != 0L && now >= ackDeadline) {
                    returnToWake("Acknowledgement timed out — rearming wake")
                }
                if (phase == "Listening" && listenDeadline != 0L && now >= listenDeadline) returnToWake("Command timed out — rearming wake")
                if (phase in listOf("Thinking", "Speaking") && replyDeadline != 0L && now >= replyDeadline) returnToWake("Reply timed out — rearming wake")
                if (wakeMode) {
                    if (phase == "Wake idle") {
                        val hasActiveWake = onlineWake != null
                        val busy = wakeAudioBusy()
                        if ((!onlineWakeAllowed() || busy) && hasActiveWake) {
                            // Retain the bounded lock across our own transient mic/TTS handoff.
                            val appAudioHandoff = AgentHudBus.isMainMicBusy.value || AgentHudBus.isTtsBusy.value
                            releaseWake(keepCpuAwake = appAudioHandoff)
                            retryAt = now + 250L
                            val reason = when {
                                !hasValidatedInternet() -> "network unavailable"
                                !screenReady() && !prefs.settings.value.screenLockWakeEnabled -> "lock wake disabled"
                                AgentHudBus.isMainMicBusy.value -> "command microphone busy"
                                AgentHudBus.isTtsBusy.value -> "voice playback busy"
                                else -> "audio mode or privacy restriction"
                            }
                            publish("Online wake paused — " + reason)
                        } else if (hasActiveWake && wakeSessionDeadline != 0L && now >= wakeSessionDeadline) {
                            wakeFailures = (wakeFailures + 1).coerceAtMost(10)
                            retryOnlineWake(HandsFreeWakePolicy.retryDelay(wakeFailures), "Online wake session restarting")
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
        } else {
            listen()
        }
        return if (wakeMode) START_STICKY else START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Keep the already running, user-enabled foreground service. Do not start a
        // new microphone FGS from an alarm while the app is backgrounded.
        super.onTaskRemoved(rootIntent)
    }

    private fun listen() {
        if (!allowedOnlineAction()) {
            returnToWake("Unlock screen for voice query")
            return
        }
        releaseWake(keepCpuAwake = true)
        phase = "Listening"
        listenDeadline = SystemClock.elapsedRealtime() + HandsFreeWakePolicy.COMMAND_DEADLINE_MS
        publish("Listening for command...")
        input.startListening(prefs.settings.value.languageTag, preferOffline = false, timeoutMs = HandsFreeWakePolicy.COMMAND_CAPTURE_MS)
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
                repository.answerBackgroundQuestion(command.take(1_000)) { partial ->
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
            if (reply.isNullOrBlank()) {
                returnToWake("No AI reply — rearming wake")
                return@launch
            }
            if (!prefs.settings.value.autoSpeak) {
                returnToWake("Completed • ${reply.take(64)}")
                return@launch
            }
            val s = prefs.settings.value
            phase = "Speaking"
            publish("Speaking Telugu/English reply")
            tts.configure(TeluguVoiceReplies.effectiveLocale(s.languageTag, utterance = reply))
            if (streamStarted) {
                if (tts.isSentenceStreamActive) tts.offerSentenceStream(reply, final = true)
                else returnToWake("Voice stream unavailable — rearming wake")
            } else tts.speak(reply.take(1_500))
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
        return builder
            .setSmallIcon(com.example.R.drawable.mic_ic_jarvis_helmet)
            .setContentTitle("JARVIS INFINITY ${com.example.BuildConfig.VERSION_NAME.substringBefore(' ')}")
            .setContentText(message)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
    }

    private fun publish(message: String) {
        if (message.startsWith("Listening •") || message.startsWith("Online wake waiting") || message.startsWith("Online wake needs") || message.startsWith("Online wake paused")) {
            getSharedPreferences("wake_recovery_guard", MODE_PRIVATE).edit().putBoolean("pending", false).apply()
        }
        _status.value = message
        runCatching { getSystemService(NotificationManager::class.java).notify(ID, notification(message)) }
    }

    private fun finish(message: String) {
        getSharedPreferences("wake_recovery_guard", MODE_PRIVATE).edit().putBoolean("sticky_wake", false).putBoolean("pending", false).apply()
        if (::prefs.isInitialized && wakeMode) runCatching { prefs.update { it.copy(wakeWordEnabled = false) } }
        started = false
        phase = "Idle"
        _status.value = message
        releaseWake()
        ++responseGeneration
        responseJob?.cancel()
        if (::input.isInitialized) runCatching { input.stopListening() }
        if (::tts.isInitialized) runCatching { tts.stop() }
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    override fun onDestroy() {
        started = false
        closed = true
        releaseWake()
        if (instance === this) instance = null
        scope.cancel()
        if (::input.isInitialized) runCatching { input.release() }
        if (::tts.isInitialized) runCatching { tts.release() }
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
        private const val ID = 10701
        private const val WAKE_ALERT_ID = 10702
        private var instance: OnlineBackgroundVoiceService? = null
        private const val START_WAKE = "com.example.action.ONLINE_WAKE_START"
        private const val START = "com.example.action.ONLINE_VOICE_START"
        private const val STOP = "com.example.action.ONLINE_VOICE_STOP"
        private val _status = MutableStateFlow("Idle")
        val status = _status.asStateFlow()

        fun start(context: Context): Boolean {
            if (!AgentHudBus.isAppInForeground.value) return false
            return runCatching {
                ContextCompat.startForegroundService(context, Intent(context, OnlineBackgroundVoiceService::class.java).setAction(START))
                true
            }.getOrDefault(false)
        }

        fun startWake(context: Context): Boolean {
            if (instance?.let { it.started && it.wakeMode } == true) return true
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
