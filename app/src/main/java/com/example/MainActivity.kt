package com.example

import android.content.Intent
import android.os.Bundle
import android.app.AlertDialog
import java.lang.ref.WeakReference
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.example.control.AgentHudBus
import com.example.ui.JarvisTab
import com.example.ui.OmegaDashboardApp
import com.example.ui.PanduViewModel
import com.example.ui.components.InfinityRenderQuality
import com.example.ui.theme.OmegaColors

class MainActivity : ComponentActivity() {

    private val viewModel: PanduViewModel by viewModels()
    private var approvalDialog: AlertDialog? = null
    private var runtimePermissionPending: String? = null
    private var runtimePermissionResult: kotlinx.coroutines.CompletableDeferred<Boolean>? = null
    private var voiceContinuesOnLock = false
    private var continuityStartedVoiceService = false
    private val runtimePermissionLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { approved: Boolean ->
        runtimePermissionPending = null
        val result = runtimePermissionResult
        runtimePermissionResult = null
        result?.complete(approved)
    }

    private fun permissionHostReady(): Boolean =
        approvalAvailable() && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)

    private fun launchRuntimePermission(permission: String, result: kotlinx.coroutines.CompletableDeferred<Boolean>?): Boolean {
        if (!permissionHostReady() || runtimePermissionPending != null || permission !in runtimePermissionAllowlist) return false
        runtimePermissionPending = permission
        runtimePermissionResult = result
        return try {
            runtimePermissionLauncher.launch(permission)
            true
        } catch (e: Exception) {
            runtimePermissionPending = null
            runtimePermissionResult = null
            false
        }
    }

    private fun approvalAvailable(): Boolean =
        activeHost?.get() === this && AgentHudBus.isAppInForeground.value &&
            !isFinishing && !isDestroyed &&
            runCatching { getSystemService(android.app.KeyguardManager::class.java).isDeviceLocked == false }.getOrDefault(false)

    private fun requestApproval(title: String, message: String, result: (Boolean) -> Unit): AlertDialog? {
        if (!approvalAvailable() || approvalDialog != null) {
            result(false)
            return null
        }
        var completed = false
        fun finishApproval(approved: Boolean) {
            if (completed) return
            completed = true
            result(approved && approvalAvailable())
        }
        return try {
            val dialog = AlertDialog.Builder(this)
                .setTitle(title).setMessage(message)
                .setPositiveButton("Approve") { _, _ -> finishApproval(true) }
                .setNegativeButton("Cancel") { _, _ -> finishApproval(false) }
                .create()
            dialog.setOnDismissListener {
                if (approvalDialog === dialog) approvalDialog = null
                finishApproval(false)
            }
            approvalDialog = dialog
            dialog.show()
            dialog
        } catch (e: Exception) {
            approvalDialog = null
            com.example.security.CrashRecoveryHandler.reportEngineFailure("Action approval", e)
            finishApproval(false)
            null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        setContent {
            val state by viewModel.uiState.collectAsState()
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = OmegaColors.NeonBlue,
                    onPrimary = OmegaColors.IceWhite,
                    secondary = OmegaColors.NeonCyan,
                    onSecondary = OmegaColors.DeepNavy,
                    background = OmegaColors.DeepNavy,
                    surface = OmegaColors.SurfaceNavy,
                    onBackground = OmegaColors.IceWhite,
                    onSurface = OmegaColors.IceWhite
                )
            ) {
                InfinityRenderQuality(state.settings.renderQuality) {
                    OmegaDashboardApp(viewModel = viewModel)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        voiceContinuesOnLock = false
        com.example.voice.VoiceLockContinuity.end()
        if (continuityStartedVoiceService) {
            continuityStartedVoiceService = false
            com.example.omega.OnlineBackgroundVoiceService.stopIfNotWake(applicationContext)
        }
        activeHost = WeakReference(this)
        AgentHudBus.setAppInForeground(true)
        viewModel.restoreWakeIfEnabled()
        viewModel.refreshSystemMetrics()
        viewModel.maybeCheckVerifiedUpdates()
        if (!getSystemService(android.app.KeyguardManager::class.java).isDeviceLocked) handleLaunchIntent(intent)
    }

    override fun onPause() {
        // Arm the existing authorized turn before publishing the background transition.
        // Starting a continuity-only service never opens a second microphone.
        voiceContinuesOnLock = viewModel.shouldPreserveVoiceAcrossLock()
        if (voiceContinuesOnLock) {
            com.example.voice.VoiceLockContinuity.begin(android.os.SystemClock.elapsedRealtime())
            continuityStartedVoiceService = com.example.omega.OnlineBackgroundVoiceService.startForLockContinuity(applicationContext)
            voiceContinuesOnLock = continuityStartedVoiceService
        }
        AgentHudBus.setAppInForeground(false)
        if (activeHost?.get() === this) activeHost = null
        approvalDialog?.dismiss()
        approvalDialog = null
        if (voiceContinuesOnLock) {
            com.example.omega.OnlineBackgroundVoiceService.foregroundVoiceContinues()
        } else {
            com.example.voice.VoiceLockContinuity.end()
            // Stop microphone/playback normally. Preserve only the pending command's
            // speech-generation token while its original native permission request is active.
            viewModel.releaseForegroundVoice(preservePendingPermissionReply = runtimePermissionResult?.isActive == true)
            com.example.omega.OnlineBackgroundVoiceService.foregroundReleased()
        }
        super.onPause()
    }

    override fun onStop() {
        if (!voiceContinuesOnLock) com.example.omega.OnlineBackgroundVoiceService.foregroundReleased()
        super.onStop()
    }

    override fun onDestroy() {
        runtimePermissionResult?.complete(false)
        runtimePermissionResult = null
        runtimePermissionPending = null
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (AgentHudBus.isAppInForeground.value && !getSystemService(android.app.KeyguardManager::class.java).isDeviceLocked) handleLaunchIntent(intent)
    }

    private fun handleLaunchIntent(intent: Intent?) {
        if (intent == null) return

        val evolutionNonce = intent.getStringExtra(EXTRA_EVOLUTION_AUTH_NONCE)
        if (evolutionNonce != null) {
            intent.removeExtra(EXTRA_EVOLUTION_AUTH_NONCE)
            if (approvalAvailable()) {
                val pending = takePendingEvolution(evolutionNonce)
                if (pending != null) {
                    getSystemService(android.app.NotificationManager::class.java)?.cancel(EVOLUTION_AUTH_NOTIFICATION)
                    viewModel.resumeLockedEvolutionCommand(pending.command, pending.tokenDigest)
                }
            }
            return
        }

        if (intent.action == Intent.ACTION_ASSIST || intent.action == Intent.ACTION_VOICE_COMMAND) {
            intent.action = null
            viewModel.startVoiceListening()
            return
        }

        if (intent.getBooleanExtra(EXTRA_START_LISTENING, false)) {
            val inlineCommand = intent.getStringExtra(EXTRA_WAKE_COMMAND).orEmpty().trim()
            intent.removeExtra(EXTRA_START_LISTENING)
            intent.removeExtra(EXTRA_WAKE_COMMAND)
            // An explicit package on an exported intent is not caller authentication.
            if (inlineCommand.isNotBlank()) {
                if (inlineCommand.length <= 1_000) {
                    requestApproval("Confirm incoming command", inlineCommand) { approved ->
                        if (approved) viewModel.handleInlineWakeCommand(inlineCommand)
                    }
                }
            } else viewModel.startVoiceListening()
        }

        if (intent.getBooleanExtra(EXTRA_OPEN_CAMERA, false)) {
            viewModel.navigateTo(JarvisTab.CONTROL)
            viewModel.requestCameraLaunchFromWidget()
            intent.removeExtra(EXTRA_OPEN_CAMERA)
        }

        if (intent.getBooleanExtra(EXTRA_OPEN_EVOLUTION, false)) {
            intent.removeExtra(EXTRA_OPEN_EVOLUTION)
            viewModel.openSettingsPage(com.example.ui.SettingsSearchPolicy.UPDATE_PAGE)
        }

        if (intent.getBooleanExtra(EXTRA_OPEN_DASHBOARD, false)) {
            viewModel.navigateTo(JarvisTab.DASHBOARD)
            intent.removeExtra(EXTRA_OPEN_DASHBOARD)
        }
    }

    companion object {
        private var activeHost: WeakReference<MainActivity>? = null
        private const val EXTRA_EVOLUTION_AUTH_NONCE = "extra_evolution_auth_nonce"
        private const val EVOLUTION_AUTH_NOTIFICATION = 79103
        private const val EVOLUTION_AUTH_CHANNEL = "evolution_owner_authorization"
        private const val EVOLUTION_REQUEST_TTL_MS = 120_000L
        private val evolutionAuthInFlight = java.util.concurrent.atomic.AtomicBoolean(false)

        // One expiring in-memory request; neither credentials nor task text are put
        // into the notification or exported Activity intent.
        internal data class PendingEvolutionCommand(val nonce: String, val command: String,
            val tokenDigest: String, val expiresAt: Long) {
            fun matches(supplied: String, now: Long): Boolean =
                supplied.isNotBlank() && supplied == nonce && now >= 0L && now < expiresAt
        }
        private var pendingEvolution: PendingEvolutionCommand? = null

        @Synchronized private fun takePendingEvolution(nonce: String): PendingEvolutionCommand? {
            val pending = pendingEvolution ?: return null
            val now = android.os.SystemClock.elapsedRealtime()
            if (now >= pending.expiresAt) { pendingEvolution = null; return null }
            if (!pending.matches(nonce, now)) return null
            pendingEvolution = null
            return pending
        }

        /** A locked voice transcript is only an intake, never an authorization. */
        @Synchronized internal fun queueEvolutionAuthorization(context: android.content.Context,
            command: String, token: String): Boolean {
            if (command.length !in 1..1_000 || !com.example.data.OmegaSettings.validEvolutionToken(token) ||
                com.example.security.DiagnosticRedaction.clean(command) != command) return false
            val manager = context.getSystemService(android.app.NotificationManager::class.java) ?: return false
            if (!manager.areNotificationsEnabled()) return false
            val now = android.os.SystemClock.elapsedRealtime()
            val digest = com.example.autonomous.CodingDispatchPolicy.sha256(token)
            val existing = pendingEvolution
            if (existing != null && now < existing.expiresAt)
                return existing.command == command && existing.tokenDigest == digest
            val nonce = java.util.UUID.randomUUID().toString()
            return try {
                if (android.os.Build.VERSION.SDK_INT >= 26) {
                    manager.createNotificationChannel(android.app.NotificationChannel(EVOLUTION_AUTH_CHANNEL,
                        "Evolution owner approval", android.app.NotificationManager.IMPORTANCE_DEFAULT))
                }
                val intent = Intent(context, MainActivity::class.java)
                    .putExtra(EXTRA_EVOLUTION_AUTH_NONCE, nonce)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                val click = android.app.PendingIntent.getActivity(context, EVOLUTION_AUTH_NOTIFICATION, intent,
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE)
                val notification = androidx.core.app.NotificationCompat.Builder(context, EVOLUTION_AUTH_CHANNEL)
                    .setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle("JARVIS Evolution")
                    .setContentText("Unlock and verify owner identity to approve the pending task.")
                    .setVisibility(androidx.core.app.NotificationCompat.VISIBILITY_SECRET)
                    .setContentIntent(click).setAutoCancel(true)
                    .setTimeoutAfter(EVOLUTION_REQUEST_TTL_MS).build()
                pendingEvolution = PendingEvolutionCommand(nonce, command, digest, now + EVOLUTION_REQUEST_TTL_MS)
                manager.notify(EVOLUTION_AUTH_NOTIFICATION, notification)
                true
            } catch (_: Exception) { pendingEvolution = null; false }
        }

        /** Require the exact task to be reviewed and verified by Android, not a voice match. */
        internal suspend fun confirmEvolutionAuthorization(command: String): Boolean =
            withContext(Dispatchers.Main.immediate) {
                val host = activeHost?.get() ?: return@withContext false
                if (!host.approvalAvailable() || command.length !in 1..16_000 ||
                    !evolutionAuthInFlight.compareAndSet(false, true)) return@withContext false
                try {
                    val confirmed = withTimeoutOrNull(30_000L) {
                        suspendCancellableCoroutine<Boolean> { continuation ->
                            val dialog = host.requestApproval("Approve JARVIS Evolution task", command) {
                                if (continuation.isActive) continuation.resume(it)
                            }
                            continuation.invokeOnCancellation { host.runOnUiThread { dialog?.dismiss() } }
                        }
                    } == true
                    confirmed && host.approvalAvailable() &&
                        com.example.control.BiometricSafetyGate.authenticateAwait(host,
                            "JARVIS Evolution owner verification", "Verify fingerprint or device credential",
                            deviceCredentialFallback = true) && host.approvalAvailable()
                } finally { evolutionAuthInFlight.set(false) }
            }

        /** Only a resumed, unlocked visible Activity can hand off the verified APK. */
        internal fun verifiedUpdateHost(): MainActivity? {
            if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) return null
            return activeHost?.get()?.takeIf { it.permissionHostReady() && it.hasWindowFocus() }
        }

        private val runtimePermissionAllowlist = setOf(
            android.Manifest.permission.CAMERA, android.Manifest.permission.CALL_PHONE,
            android.Manifest.permission.READ_CONTACTS, android.Manifest.permission.SEND_SMS,
            android.Manifest.permission.BLUETOOTH_CONNECT
        )

        /** Compatibility for non-suspending torch callers: request only, never replay an action. */
        internal fun requestTorchCameraPermission(): Boolean {
            if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) return false
            val host = activeHost?.get() ?: return false
            if (!host.permissionHostReady()) return false
            if (host.runtimePermissionPending == android.Manifest.permission.CAMERA) return true
            return host.launchRuntimePermission(android.Manifest.permission.CAMERA, null)
        }

        /** Resume only the original, still-active coroutine after native OS consent. */
        internal suspend fun requestRuntimePermissionAwait(permission: String): Boolean =
            withContext(Dispatchers.Main.immediate) {
                    val host = activeHost?.get() ?: return@withContext false
                if (permission !in runtimePermissionAllowlist || !host.permissionHostReady()) return@withContext false
                if (androidx.core.content.ContextCompat.checkSelfPermission(host, permission) ==
                    android.content.pm.PackageManager.PERMISSION_GRANTED) return@withContext true
                if (!host.hasWindowFocus()) return@withContext false
                val result = kotlinx.coroutines.CompletableDeferred<Boolean>()
                if (!host.launchRuntimePermission(permission, result)) return@withContext false
                try {
                    val granted = withTimeoutOrNull(30_000L) { result.await() } == true
                    if (!granted) return@withContext false
                    // Permission result can precede Activity resume/window focus on OEM Android.
                    // Wait for the original host only; never replay or execute while locked.
                    withTimeoutOrNull(5_000L) {
                        while (!host.permissionHostReady() || !host.hasWindowFocus()) {
                            if (host.isFinishing || host.isDestroyed ||
                                runCatching { host.getSystemService(android.app.KeyguardManager::class.java).isDeviceLocked }.getOrDefault(true))
                                return@withTimeoutOrNull false
                            kotlinx.coroutines.delay(25L)
                        }
                        androidx.core.content.ContextCompat.checkSelfPermission(host, permission) ==
                            android.content.pm.PackageManager.PERMISSION_GRANTED
                    } == true
                } finally {
                    if (host.runtimePermissionResult === result) host.runtimePermissionResult = null
                    result.cancel()
                }
            }

        internal suspend fun confirmModelAction(tool: String, arguments: String, request: String): Boolean =
            withContext(Dispatchers.Main.immediate) {
                val host = activeHost?.get() ?: return@withContext false
                if (!host.approvalAvailable() || arguments.length > 2_000 || request.length > 1_000) return@withContext false
                withTimeoutOrNull(30_000L) {
                    suspendCancellableCoroutine<Boolean> { continuation ->
                        val dialog = host.requestApproval(
                            "Approve JARVIS action",
                            "Your request:\n$request\n\nProposed action: $tool\n$arguments"
                        ) { approved ->
                            if (continuation.isActive) continuation.resume(approved)
                        }
                        continuation.invokeOnCancellation { host.runOnUiThread { dialog?.dismiss() } }
                    }
                } == true
            }

        internal suspend fun confirmDeviceActionBiometric(actionName: String): Boolean =
            withContext(Dispatchers.Main.immediate) {
                val host = activeHost?.get() ?: return@withContext false
                if (!host.approvalAvailable()) return@withContext false
                com.example.control.BiometricSafetyGate.authenticateAwait(
                    host, "JARVIS Action Authorization", "Verify identity for " + actionName.take(100)
                ) && host.approvalAvailable()
            }

        internal suspend fun confirmRoutineBiometric(routineName: String): Boolean =
            withContext(Dispatchers.Main.immediate) {
                val host = activeHost?.get() ?: return@withContext false
                if (!host.approvalAvailable()) return@withContext false
                com.example.control.BiometricSafetyGate.authenticateAwait(
                    host, "JARVIS Routine Authorization", "Verify identity for " + routineName
                ) && host.approvalAvailable()
            }

        const val EXTRA_START_LISTENING = "extra_start_listening"
        const val EXTRA_WAKE_COMMAND = "extra_wake_command"
        const val EXTRA_OPEN_CAMERA = "extra_open_camera"
        const val EXTRA_OPEN_DASHBOARD = "extra_open_dashboard"
        const val EXTRA_OPEN_EVOLUTION = "extra_open_evolution"
    }
}
