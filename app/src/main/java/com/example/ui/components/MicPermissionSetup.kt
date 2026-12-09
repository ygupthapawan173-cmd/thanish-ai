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

/** Runtime grants are user-initiated; special access remains controlled by Android. */
@Composable
fun MicPermissionCenter(state: PanduUiState, viewModel: PanduViewModel) {
    val context = LocalContext.current
    var permissionRevision by remember { mutableIntStateOf(0) }
    val runtime = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        permissionRevision++
        viewModel.refreshSystemMetrics()
    }
    val basic = remember {
        buildList {
            add(Manifest.permission.RECORD_AUDIO)
            add(Manifest.permission.CAMERA)
            add(Manifest.permission.READ_CONTACTS)
            add(Manifest.permission.CALL_PHONE)
            add(Manifest.permission.SEND_SMS)
            if (Build.VERSION.SDK_INT >= 31) add(Manifest.permission.BLUETOOTH_CONNECT)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) permissionRevision++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val missing = remember(permissionRevision, state) { basic.filterNot { granted(context, it) } }
    val labels = mapOf(
        Manifest.permission.RECORD_AUDIO to "Microphone · voice",
        Manifest.permission.CAMERA to "Camera · flashlight / vision",
        Manifest.permission.READ_CONTACTS to "Contacts · recipient names",
        Manifest.permission.CALL_PHONE to "Phone · direct calls",
        Manifest.permission.SEND_SMS to "SMS · direct messages",
        Manifest.permission.BLUETOOTH_CONNECT to "Nearby devices · Bluetooth",
        Manifest.permission.POST_NOTIFICATIONS to "Notifications · wake service"
    )
    Column(Modifier.fillMaxWidth().omegaGlassCard(16.dp).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("SYSTEM PERMISSIONS", color = OmegaColors.NeonCyan, fontWeight = FontWeight.Bold, fontSize = 14.sp)
        Text("${basic.size - missing.size}/${basic.size} basic permissions granted", color = OmegaColors.MutedSlate, fontSize = 12.sp)
        Button(onClick = { val needed = basic.filterNot { granted(context, it) }; if (needed.isNotEmpty()) runtime.launch(needed.toTypedArray()) },
            enabled = missing.isNotEmpty(), modifier = Modifier.fillMaxWidth()) { Text("GRANT ALL BASIC PERMISSIONS", fontSize = 12.sp) }
        basic.forEach { permission ->
            val isGranted = permission !in missing
            Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text(labels[permission] ?: permission, color = OmegaColors.IceWhite,
                    fontSize = 12.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = {
                    if (!granted(context, permission)) runtime.launch(arrayOf(permission))
                    else viewModel.openAppDetailsSettings()
                }) {
                    Text(if (isGranted) "Granted" else "Grant", color = if (isGranted) OmegaColors.EmeraldLive else OmegaColors.NeonCyan)
                }
            }
        }
        Text("Grant permissions before a voice command. If Android does not show the prompt, use app settings. SMS access may be restricted by the installer.", color = OmegaColors.MutedSlate, fontSize = 11.sp)
        Text("Native Live device control: " + if (state.settings.nativeLiveDeviceControl) "ON" else "OFF", color = OmegaColors.IceWhite, fontSize = 12.sp)
        Text("Locked torch and volume: " + if (state.settings.lockedHardwareControlsEnabled) "ON" else "OFF", color = OmegaColors.MutedSlate, fontSize = 11.sp)
        Text("App opening does not require a separate runtime grant; background launch depends on Android. WhatsApp automatic Send requires enabled Accessibility.", color = OmegaColors.MutedSlate, fontSize = 11.sp)
        MicPermissionRow("Accessibility", state.accessibilityConnected) { viewModel.openAccessibilitySettings() }
        MicPermissionRow("Notification access", state.notificationAccessGranted) { viewModel.openNotificationListenerSettings() }
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text("Overlay", color = OmegaColors.IceWhite, modifier = Modifier.weight(1f), fontSize = 13.sp)
            Text("Not used", color = OmegaColors.MutedSlate, fontSize = 12.sp)
        }
        MicPermissionRow("Battery exemption", state.batteryOptIgnored) { viewModel.openBatteryOptimizationSettings() }
        OutlinedButton(onClick = { viewModel.openAppDetailsSettings() }, modifier = Modifier.fillMaxWidth()) { Text("Android app settings / revoke access") }
    }
}

@Composable
private fun MicPermissionRow(title: String, granted: Boolean, onRequest: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Text(title, color = OmegaColors.IceWhite, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, modifier = Modifier.weight(1f))
        TextButton(onClick = onRequest) { Text(if (granted) "Enabled · Manage" else "Enable", color = if (granted) OmegaColors.EmeraldLive else OmegaColors.NeonCyan) }
    }
}
