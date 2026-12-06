package com.example.ui.components

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.accessibilityservice.AccessibilityServiceInfo
import android.view.accessibility.AccessibilityManager
import android.app.NotificationManager
import android.os.PowerManager
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.ui.PanduUiState
import com.example.ui.PanduViewModel
import com.example.ui.theme.OmegaColors
import com.example.ui.theme.omegaGlassCard

private fun granted(context: Context, permission: String) = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

/** First-launch guidance; optional special access is never requested automatically. */
@Composable
fun MicFirstLaunchPermissions(viewModel: PanduViewModel) {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("mic_ui_onboarding", Context.MODE_PRIVATE) }
    var show by rememberSaveable { mutableStateOf(!prefs.getBoolean("seen", false) && (!granted(context, Manifest.permission.RECORD_AUDIO) || (Build.VERSION.SDK_INT >= 33 && !granted(context, Manifest.permission.POST_NOTIFICATIONS)))) }
    var running by rememberSaveable { mutableStateOf(false) }
    var pendingNotifications by rememberSaveable { mutableStateOf(false) }
    fun finish() { running = false; pendingNotifications = false; show = false; prefs.edit().putBoolean("seen", true).apply(); viewModel.refreshSystemMetrics() }
    val notification = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { finish() }
    val microphone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        viewModel.refreshSystemMetrics()
        if (Build.VERSION.SDK_INT >= 33 && !granted(context, Manifest.permission.POST_NOTIFICATIONS)) pendingNotifications = true else finish()
    }
    LaunchedEffect(pendingNotifications) {
        if (pendingNotifications) {
            pendingNotifications = false
            if (Build.VERSION.SDK_INT >= 33 && !granted(context, Manifest.permission.POST_NOTIFICATIONS)) notification.launch(Manifest.permission.POST_NOTIFICATIONS) else finish()
        }
    }
    if (show) AlertDialog(
        onDismissRequest = { if (!running) finish() },
        containerColor = OmegaColors.SurfaceNavy,
        shape = RoundedCornerShape(28.dp),
        title = { Text("Activate JARVIS", color = OmegaColors.NeonCyan, fontWeight = FontWeight.Bold) },
        text = { Text("Allow microphone access for voice commands and notifications for background wake status. Android will ask for each permission. You can decline either and use text features. Mobile control and other optional access can be configured later.", color = OmegaColors.IceWhite) },
        confirmButton = { TextButton(enabled = !running, onClick = {
            running = true
            when {
                !granted(context, Manifest.permission.RECORD_AUDIO) -> microphone.launch(Manifest.permission.RECORD_AUDIO)
                Build.VERSION.SDK_INT >= 33 && !granted(context, Manifest.permission.POST_NOTIFICATIONS) -> pendingNotifications = true
                else -> finish()
            }
        }) { Text("Activate JARVIS") } },
        dismissButton = { TextButton(enabled = !running, onClick = { finish() }) { Text("Skip for now") } }
    )
}

/** Individual permission actions; existing VM refreshes permissions on Activity resume. */
@Composable
fun MicPermissionCenter(state: PanduUiState, viewModel: PanduViewModel) {
    val context = LocalContext.current
    val runtime = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { viewModel.refreshSystemMetrics() }
    fun request(permission: String) {
        if (!granted(context, permission)) runtime.launch(permission)
    }
    fun osSnapshot(): List<Pair<String, Boolean>> = listOf(
        "Microphone" to granted(context, Manifest.permission.RECORD_AUDIO),
        "Camera / flashlight" to granted(context, Manifest.permission.CAMERA),
        "Contacts" to granted(context, Manifest.permission.READ_CONTACTS),
        "Call" to granted(context, Manifest.permission.CALL_PHONE),
        "SMS" to granted(context, Manifest.permission.SEND_SMS),
        "Notifications" to (context.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == true),
        "Notification listener" to androidx.core.app.NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName),
        "Accessibility service" to (context.getSystemService(AccessibilityManager::class.java)?.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)?.any { it.resolveInfo.serviceInfo.packageName == context.packageName } == true),
        "System settings write" to Settings.System.canWrite(context),
        "Overlay (not requested by this app)" to Settings.canDrawOverlays(context),
        "Battery exemption" to (context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == true),
        "Install unknown apps" to (Build.VERSION.SDK_INT < 26 || context.packageManager.canRequestPackageInstalls())
    )
    var snapshot by remember { mutableStateOf<List<Pair<String, Boolean>>>(emptyList()) }
    fun openSpecial(action: String) {
        runCatching { context.startActivity(Intent(action, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { viewModel.openAppDetailsSettings() }
    }
    Column(Modifier.fillMaxWidth().omegaGlassCard(18.dp).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("SYSTEM AUTHORIZATIONS", color = OmegaColors.NeonCyan, fontWeight = FontWeight.Bold)
        Text("Optional access is only enabled at your request. Status updates when returning from Android Settings.", color = OmegaColors.MutedSlate, fontSize = 12.sp)
        OutlinedButton(onClick = { viewModel.refreshSystemMetrics(); snapshot = osSnapshot() }, modifier = Modifier.fillMaxWidth()) { Text("Check Android Permissions") }
        if (snapshot.isNotEmpty()) {
            snapshot.forEach { (name, allowed) ->
                Text("$name: ${if (allowed) "Granted / available" else "Not granted"}", color = if (allowed) OmegaColors.EmeraldLive else OmegaColors.MutedSlate, fontSize = 12.sp)
            }
            Text("OS status only. This check does not grant permissions or test feature execution.", color = OmegaColors.MutedSlate, fontSize = 11.sp)
        }
        val voiceReady = state.micPermGranted && state.notifPermGranted && !state.settings.micPrivacyMuted && state.settings.onlineWakePriority
        val cloudReady = voiceReady && state.settings.geminiEnabled && state.settings.cloudAudioConsentGranted
        Text(if (voiceReady) "Local wake permissions & consent: ready" else "Local wake: check mic, notifications, privacy mute and local wake consent.",
            color = if (voiceReady) OmegaColors.EmeraldLive else OmegaColors.MutedSlate, fontSize = 12.sp)
        Text(if (cloudReady) "Cloud voice consent: ready · internet and provider still require testing" else "Cloud voice: check Gemini and cloud audio consent.",
            color = if (cloudReady) OmegaColors.EmeraldLive else OmegaColors.MutedSlate, fontSize = 12.sp)
        if (!state.batteryOptIgnored) Text("Battery restrictions can interrupt background wake; check the optional battery setting below.", color = OmegaColors.MutedSlate, fontSize = 11.sp)
        MicPermissionRow("Microphone", "Voice commands", state.micPermGranted) { request(Manifest.permission.RECORD_AUDIO) }
        if (Build.VERSION.SDK_INT >= 33) MicPermissionRow("Notifications", "Background service alerts", state.notifPermGranted) { request(Manifest.permission.POST_NOTIFICATIONS) }
        MicPermissionRow("Accessibility", "Optional · mobile automation", state.accessibilityConnected) { viewModel.openAccessibilitySettings() }
        MicPermissionRow("Battery exemption", "Optional · background operation", state.batteryOptIgnored) { viewModel.openBatteryOptimizationSettings() }
        MicPermissionRow("Camera", "Optional · vision", state.cameraPermGranted) { request(Manifest.permission.CAMERA) }
        MicPermissionRow("Contacts", "Optional · contact lookup", state.contactsPermGranted) { request(Manifest.permission.READ_CONTACTS) }
        MicPermissionRow("Phone", "Optional · phone actions", state.phonePermGranted) { request(Manifest.permission.CALL_PHONE) }
        MicPermissionRow("SMS", "Optional · explicit message commands", granted(context, Manifest.permission.SEND_SMS)) { request(Manifest.permission.SEND_SMS) }
        MicPermissionRow("System settings", "Optional · brightness and settings changes", Settings.System.canWrite(context)) { openSpecial(Settings.ACTION_MANAGE_WRITE_SETTINGS) }
        if (Build.VERSION.SDK_INT >= 26) MicPermissionRow("Install unknown apps", "Optional · verified signed updates", context.packageManager.canRequestPackageInstalls()) { openSpecial(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES) }
        MicPermissionRow("Calendar", "Optional · calendar access", state.calendarPermGranted) { request(Manifest.permission.READ_CALENDAR) }
        MicPermissionRow("Notification access", "Optional · notification assistance", state.notificationAccessGranted) { viewModel.openNotificationListenerSettings() }
        OutlinedButton(onClick = { viewModel.openAppDetailsSettings() }, modifier = Modifier.fillMaxWidth()) { Text("Android app settings / revoke access") }
        Text("Android controls special access. Overlay is not requested because the current wake notification does not need it.", color = OmegaColors.MutedSlate, fontSize = 11.sp)
    }
}

@Composable
private fun MicPermissionRow(title: String, detail: String, granted: Boolean, onRequest: () -> Unit) {
    Row(Modifier.fillMaxWidth().omegaGlassCard(16.dp).padding(14.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = OmegaColors.IceWhite, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Text(detail, color = OmegaColors.MutedSlate, fontSize = 11.sp)
        }
        if (granted) Text("Granted", color = OmegaColors.EmeraldLive, fontSize = 12.sp)
        else TextButton(onClick = onRequest) { Text("Enable", color = OmegaColors.NeonCyan) }
    }
}
