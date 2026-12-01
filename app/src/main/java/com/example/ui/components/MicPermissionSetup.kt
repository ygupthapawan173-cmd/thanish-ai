package com.example.ui.components

import android.Manifest
import android.content.Context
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
    Column(Modifier.fillMaxWidth().omegaGlassCard(18.dp).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("SYSTEM AUTHORIZATIONS", color = OmegaColors.NeonCyan, fontWeight = FontWeight.Bold)
        Text("Optional access is only enabled at your request. Status updates when returning from Android Settings.", color = OmegaColors.MutedSlate, fontSize = 12.sp)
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
        MicPermissionRow("Calendar", "Optional · calendar access", state.calendarPermGranted) { request(Manifest.permission.READ_CALENDAR) }
        MicPermissionRow("Notification access", "Optional · notification assistance", state.notificationAccessGranted) { viewModel.openNotificationListenerSettings() }
        OutlinedButton(onClick = { viewModel.openAppDetailsSettings() }, modifier = Modifier.fillMaxWidth()) { Text("Android app settings / revoke access") }
        Text("Update installation permission is requested by the verified updater when needed. Overlay access is not added.", color = OmegaColors.MutedSlate, fontSize = 11.sp)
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
