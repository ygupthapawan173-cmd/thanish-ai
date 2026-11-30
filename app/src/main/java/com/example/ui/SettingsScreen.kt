package com.example.ui

import android.Manifest
import com.example.ui.components.MicPermissionCenter
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material3.Icon
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import com.example.security.CrashRecoveryHandler
import com.example.security.DiagnosticRedaction
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.BuildConfig
import com.example.ai.CreatorIdentity
import com.example.data.ApiSlot
import com.example.data.ApiSlotManager
import com.example.data.SlotProvider
import com.example.data.SlotStatus
import com.example.ui.theme.OmegaColors
import com.example.ui.theme.omegaGlassCard
import com.example.ui.theme.omegaTextFieldColors
import com.example.ui.theme.cosmicClickable
import com.example.ui.theme.CosmicSwitch
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Box

private data class SettingsSectionMeta(val index: Int, val title: String, val subtitle: String, val aliases: String)

private val SETTINGS_SECTIONS = listOf(
    SettingsSectionMeta(0, "API Keys & Multi-Slot Manager", "Gemini & Sarvam key slots", "api key slot gemini sarvam"),
    SettingsSectionMeta(1, "Voice & Natural Audio", "Gemini Live · Telugu / English · voice selection", "voice offline wake lock telugu live audio"),
    SettingsSectionMeta(2, "Model Discovery & Health", "Free priority, paid authorization & catalog discovery", "models discover health free paid"),
    SettingsSectionMeta(3, "Background Wake Service", "Foreground microphone service & battery optimization", "battery background service ram"),
    SettingsSectionMeta(4, "Permissions Manager", "Microphone, Notifications, Camera, Contacts, Accessibility", "permissions mic notification camera accessibility"),
    SettingsSectionMeta(5, "App Security", "Confirm actions, biometric gate, keystore & lock-screen guard", "privacy security biometric keystore"),
    SettingsSectionMeta(6, "Self-Upgrade Center", "Verify signed GitHub releases, SHA-256 & install", "update upgrade release sha256 apk"),
    SettingsSectionMeta(7, "About", "Version · Developer · Licenses", "about guptha version developer license"),
    SettingsSectionMeta(8, "Wake & Listening", "Offline Hey JARVIS · screen lock", "wake yes boss listening online background"),
    SettingsSectionMeta(9, "Command Reply Audio", "Gemini · Android offline fallback · Preview", "offline english telugu voice download"),
    SettingsSectionMeta(10, "Orb Theme & Neon Accents", "Rendering quality · Cosmic palette", "appearance rendering orb colors animation theme"),
    SettingsSectionMeta(11, "Master Intelligence Core", "Live System & Voice Diagnostics", "diagnostic xray error crash logs engine readiness http"),
    SettingsSectionMeta(12, "Quick Backup & Export Config", "Export non-secret preferences", "backup export share config")
)

@Composable
fun SettingsTabScreen(
    uiState: PanduUiState,
    viewModel: PanduViewModel
) {
    val page = uiState.settingsCategoryPage
    val core by com.example.ai.MasterIntelligenceCore.snapshot.collectAsState()
    val context = LocalContext.current
    val wakeConfigured = uiState.settings.onlineWakePriority
    val readyCount = com.example.ai.EngineId.entries.count { id ->
        com.example.ui.components.engineReadiness(id, core.engines[id], uiState, wakeConfigured) == com.example.ai.EngineReadiness.READY
    }
    val apiReady = uiState.internetValidated && uiState.slots.any { it.enabled && it.status == SlotStatus.VERIFIED && !it.isCoolingDown(System.currentTimeMillis()) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var showAdvanced by rememberSaveable { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        if (page in SETTINGS_SECTIONS.indices) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "← All Settings",
                        color = OmegaColors.NeonCyan,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.clickable { viewModel.openSettingsPage(-1) }.padding(vertical = 12.dp, horizontal = 4.dp)
                    )
                    Text(
                        text = SETTINGS_SECTIONS[page].title,
                        modifier = Modifier.weight(1f).padding(start = 10.dp),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        color = OmegaColors.IceWhite,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        } else {
            item {
                Column {
                    Text("Settings", color = OmegaColors.IceWhite, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                    Text("System, intelligence, connectivity & device security", color = OmegaColors.MutedSlate, fontSize = 13.sp)
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth().omegaGlassCard(16.dp, highlighted = true).cosmicClickable { viewModel.openSettingsPage(11) }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Memory, contentDescription = null, tint = OmegaColors.NeonCyan, modifier = Modifier.size(36.dp))
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) { Text("Master Intelligence Core", color = OmegaColors.IceWhite, fontWeight = FontWeight.Bold); Text("$readyCount/15 OK · Live diagnostics", color = OmegaColors.MutedSlate, fontSize = 11.sp) }
                        Text("›", color = OmegaColors.NeonCyan, fontSize = 22.sp)
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { viewModel.navigateTo(JarvisTab.VOICE) }, modifier = Modifier.weight(1f)) { Text("Voice Studio") }
                        OutlinedButton(onClick = { viewModel.navigateTo(JarvisTab.DASHBOARD) }, modifier = Modifier.weight(1f)) { Text("Engine Core") }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { viewModel.openSettingsPage(8) }, modifier = Modifier.weight(1f)) { Text("Wake & Mic") }
                        OutlinedButton(onClick = { viewModel.openSettingsPage(4) }, modifier = Modifier.weight(1f)) { Text("Permissions") }
                    }
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        label = { Text("Search settings") },
                        placeholder = { Text("API, system, permissions…", color = OmegaColors.MutedSlate) },
                        colors = omegaTextFieldColors(),
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                }
            }
            val visible = (if (showAdvanced || searchQuery.isNotBlank()) listOf(0, 2, 1, 8, 9, 3, 10, 4, 5, 6, 11, 12, 7) else listOf(0, 1, 8, 3, 4, 5, 6)).map { SETTINGS_SECTIONS[it] }.filter { sec ->
                SettingsSearchPolicy.matches(searchQuery, sec.title, sec.subtitle, sec.aliases)
            }
            if (visible.isEmpty()) item { Text("No matching settings. Try another search.", color = OmegaColors.IceWhite, modifier = Modifier.fillMaxWidth().omegaGlassCard().padding(16.dp)) }
            items(visible.size) { idx ->
                val sec = visible[idx]
                val group = when (sec.index) { 0, 2 -> "AI & API"; 1, 8, 9 -> "VOICE & WAKE"; 10, 3 -> "APPEARANCE & PERFORMANCE"; else -> "SYSTEM & SECURITY" }
                val previousGroup = visible.getOrNull(idx - 1)?.let { prev -> when (prev.index) { 0, 2 -> "AI & API"; 1, 8, 9 -> "VOICE & WAKE"; 10, 3 -> "APPEARANCE & PERFORMANCE"; else -> "SYSTEM & SECURITY" } }
                if (group != previousGroup) Text(group, color = OmegaColors.NeonCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp, modifier = Modifier.padding(start = 4.dp, top = 6.dp, bottom = 4.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .omegaGlassCard(16.dp)
                        .heightIn(min = 56.dp)
                        .cosmicClickable { viewModel.openSettingsPage(sec.index) }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val sectionIcon = when (sec.index) {
                        0 -> Icons.Rounded.Memory
                        1 -> Icons.Rounded.GraphicEq
                        2 -> Icons.Rounded.AutoAwesome
                        3 -> Icons.Rounded.Dashboard
                        4 -> Icons.Rounded.Notifications
                        5 -> Icons.Rounded.Tune
                        6 -> Icons.Rounded.Settings
                        8 -> Icons.Rounded.Notifications
                        9 -> Icons.Rounded.GraphicEq
                        10 -> Icons.Rounded.AutoAwesome
                        else -> Icons.Rounded.Home
                    }
                    val accent = when (sec.index) {
                        0, 2 -> OmegaColors.VioletAccent
                        3, 4 -> OmegaColors.EmeraldLive
                        5 -> OmegaColors.AmberWarn
                        else -> OmegaColors.NeonCyan
                    }
                    Icon(sectionIcon, contentDescription = null, tint = accent,
                        modifier = Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(accent.copy(alpha = 0.14f)).padding(8.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(sec.title, color = OmegaColors.IceWhite, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Text(sec.subtitle, color = OmegaColors.MutedSlate, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    val badge = when (sec.index) {
                        0 -> if (apiReady) "READY" else "UNVERIFIED"
                        2 -> "$readyCount/15 OK"
                        5 -> if (uiState.settings.confirmSensitiveActions && uiState.settings.biometricSafetyLock) "GUARDS ON" else "REVIEW"
                        else -> null
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        if (badge != null) Text(badge, color = if (badge == "READY" || badge == "15/15 OK" || badge == "GUARDS ON") OmegaColors.EmeraldLive else OmegaColors.MutedSlate, fontSize = 10.sp)
                        when (sec.index) {
                            2 -> CosmicSwitch(uiState.settings.freeModelPriority) { checked -> viewModel.updateSettings { it.copy(freeModelPriority = checked) } }
                            3 -> CosmicSwitch(uiState.settings.wakeWordEnabled) { viewModel.toggleBackgroundWake(it) }
                            6 -> CosmicSwitch(uiState.settings.autoCheckVerifiedUpdates) { checked ->
                                viewModel.updateSettings { it.copy(autoCheckVerifiedUpdates = checked) }
                                if (checked) viewModel.maybeCheckVerifiedUpdates()
                            }
                            else -> Text("›", color = OmegaColors.NeonCyan, fontSize = 23.sp, modifier = Modifier.padding(start = 6.dp))
                        }
                    }
                }
            }
            item {
                OutlinedButton(onClick = { showAdvanced = !showAdvanced }, modifier = Modifier.fillMaxWidth()) { Text(if (showAdvanced) "Hide advanced settings" else "Advanced settings") }
                if (showAdvanced) OutlinedButton(onClick = { viewModel.navigateTo(JarvisTab.CONTROL) }, modifier = Modifier.fillMaxWidth()) { Text("Manual device setup") }
                Spacer(Modifier.height(10.dp))
            }
            return@LazyColumn
        }

        // Stable page IDs preserve existing navigation deep links.
        when (page) {
            0 -> item { ApiSlotManagerSection(uiState, viewModel) }
            1 -> item { VoicePreferencesSection(uiState, viewModel) }
            2 -> item { ModelDiscoverySection(uiState, viewModel) }
            3 -> item { BackgroundBatterySection(uiState, viewModel) }
            4 -> item { MicPermissionCenter(uiState, viewModel) }
            5 -> item { PrivacySecuritySection(uiState, viewModel) }
            6 -> item { SelfUpgradeSection(uiState, viewModel) }
            7 -> item { AboutSection() }
            8 -> item { WakeSettingsSection(uiState, viewModel) }
            9 -> item { Column(Modifier.fillMaxWidth().omegaGlassCard(20.dp).padding(14.dp)) { OfflineHdVoiceSettings(uiState, viewModel) } }
            11 -> item { LiveDiagnosticXRay(uiState, viewModel) }
            12 -> item { ExportConfigSection(uiState) }
            10 -> item {
                Column(Modifier.fillMaxWidth().omegaGlassCard(16.dp).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Orb rendering", color = OmegaColors.IceWhite, fontWeight = FontWeight.Bold)
                    com.example.data.RenderQuality.entries.forEach { quality ->
                        FilterChip(selected = uiState.settings.renderQuality == quality, onClick = { viewModel.updateSettings { it.copy(renderQuality = quality) } }, label = { Text(quality.label) })
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(Color(0xFF0B1120), Color(0xFF131B3A), Color(0xFF1B1535), OmegaColors.NeonCyan, OmegaColors.VioletAccent).forEach { color ->
                            Box(Modifier.size(32.dp).clip(RoundedCornerShape(10.dp)).background(color))
                        }
                    }
                    Text("Cosmic palette · Pure Orb colors preserved", color = OmegaColors.MutedSlate, fontSize = 11.sp)
                    Text("Thermal and battery safety limits remain active.", color = OmegaColors.MutedSlate, fontSize = 11.sp)
                }
            }
        }
        item { Spacer(Modifier.height(10.dp)) }
    }
}

@Composable
private fun LiveDiagnosticXRay(uiState: PanduUiState, viewModel: PanduViewModel) {
    val context = LocalContext.current
    val attempts by CrashRecoveryHandler.attempts.collectAsState()
    val last by CrashRecoveryHandler.lastException.collectAsState()
    val httpStatuses by CrashRecoveryHandler.httpStatuses.collectAsState()
    val audioFocus by CrashRecoveryHandler.audioFocus.collectAsState()
    val micBusy by com.example.control.AgentHudBus.isMainMicBusy.collectAsState()
    val ttsBusy by com.example.control.AgentHudBus.isTtsBusy.collectAsState()
    val s = uiState.settings
    var micLeaseBusy by remember { mutableStateOf(false) }
    var copyStatus by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        while (true) {
            micLeaseBusy = com.example.voice.VoiceMic.lease.isBusy()
            kotlinx.coroutines.delay(1000)
        }
    }
    val wakeConfig = if (s.onlineWakePriority) "Offline Vosk configured; check live status" else "Local wake consent missing"
    fun yes(value: Boolean) = if (value) "Yes" else "No"
    Column(Modifier.fillMaxWidth().omegaGlassCard(18.dp).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Live System & Voice Diagnostics", color = OmegaColors.NeonCyan, fontWeight = FontWeight.Bold, fontSize = 17.sp)
        val neural by com.example.omega.OfflineWakeSession.metrics.collectAsState()
        Text("Vosk final confidence: ${(neural.score * 100).toInt()}% · peak: ${(neural.peak * 100).toInt()}%", color = OmegaColors.IceWhite, fontSize = 12.sp)
        Text("PCM RMS: ${neural.rms} · inference: ${neural.inferenceMs}ms · hits: ${neural.hits} · model loads: ${neural.loads}", color = OmegaColors.MutedSlate, fontSize = 12.sp)
        Text(DiagnosticRedaction.clean("Wake: " + wakeConfig + " · " + uiState.bgServiceStatus), color = OmegaColors.IceWhite, fontSize = 12.sp)
        Text("Vosk wake: local grammar recognition; no neural wake classifier", color = OmegaColors.MutedSlate, fontSize = 12.sp)
        Text("Mic lease: " + if (!uiState.micPermGranted || s.micPrivacyMuted) "Blocked" else if (micLeaseBusy || micBusy) "Busy" else "Free", color = OmegaColors.IceWhite, fontSize = 12.sp)
        Text("TTS activity: " + if (ttsBusy) "Busy" else "Idle", color = OmegaColors.IceWhite, fontSize = 12.sp)
        Text("TTS audio focus (last event): " + audioFocus, color = OmegaColors.IceWhite, fontSize = 12.sp)
        for (provider in listOf("Sarvam STT", "Sarvam TTS", "Gemini TTS", "Gemini Live")) {
            Text(provider + ": " + (httpStatuses[provider]?.let { "HTTP " + it } ?: "No HTTP response recorded"), color = OmegaColors.MutedSlate, fontSize = 12.sp)
        }
        val live = uiState.liveDuplexState
        Text("Gemini Live: " + DiagnosticRedaction.clean(live.statusText + " · model: " + live.activeModel.ifBlank { "none" } + (live.error?.let { " · $it" } ?: "")), color = OmegaColors.IceWhite, fontSize = 12.sp)
        Text("STT: " + DiagnosticRedaction.clean(uiState.voiceDiagNote), color = OmegaColors.IceWhite, fontSize = 12.sp)
        Text("TTS: " + DiagnosticRedaction.clean(uiState.ttsStatusNote), color = OmegaColors.IceWhite, fontSize = 12.sp)
        Text("Local wake consent: " + yes(s.onlineWakePriority) + " · Cloud command consent: " + yes(s.cloudAudioConsentGranted), color = OmegaColors.MutedSlate, fontSize = 12.sp)
        Text("Mic: " + yes(uiState.micPermGranted) + " · Notifications: " + yes(uiState.notifPermGranted) +
            " · Accessibility: " + yes(uiState.accessibilityConnected) + " · Battery unrestricted: " + yes(uiState.batteryOptIgnored) +
            " · Lock wake: " + yes(s.screenLockWakeEnabled), color = OmegaColors.IceWhite, fontSize = 12.sp)
        Text("Overlay permission: " + yes(android.provider.Settings.canDrawOverlays(context)) + " (not required for wake notification)", color = OmegaColors.MutedSlate, fontSize = 12.sp)
        val latest = last
        Text("Last exception", color = OmegaColors.NeonCyan, fontWeight = FontWeight.Bold)
        if (latest == null) Text("No captured exception", color = OmegaColors.MutedSlate, fontSize = 12.sp)
        else {
            Text(DiagnosticRedaction.clean(latest.timestamp + " · " + latest.threadName + "\n" + latest.summary), color = OmegaColors.IceWhite, fontSize = 12.sp)
            androidx.compose.foundation.text.selection.SelectionContainer {
                Text(DiagnosticRedaction.clean(latest.stackTrace), color = OmegaColors.MutedSlate, fontSize = 11.sp)
            }
        }
        Text("Provider fallback history (latest 64 events)", color = OmegaColors.NeonCyan, fontWeight = FontWeight.Bold)
        if (attempts.isEmpty()) Text("No recorded provider failures this session", color = OmegaColors.MutedSlate, fontSize = 12.sp)
        attempts.takeLast(16).forEach { e ->
            val time = java.text.DateFormat.getDateTimeInstance().format(java.util.Date(e.timestampMs))
            Text(DiagnosticRedaction.clean(time + " · " + e.provider + " · " + (e.httpStatus?.let { "HTTP " + it } ?: "No HTTP response") +
                "\nAttempt " + e.chainId.take(8) + " · " + e.message), color = OmegaColors.IceWhite, fontSize = 11.sp)
        }
        val scope = rememberCoroutineScope()
        OutlinedButton(onClick = {
            scope.launch {
                val logs = withContext(Dispatchers.IO) { CrashRecoveryHandler.readLogs(context) }
                val report = buildString {
                    append("JARVIS " + BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")\n")
                    append("Wake: " + uiState.bgServiceStatus + "\nSTT: " + uiState.voiceDiagNote + "\nTTS: " + uiState.ttsStatusNote + "\n")
                    append("Gemini Live: " + live.statusText + " · model: " + live.activeModel + " · connected: " + live.isConnected + " · connecting: " + live.isConnecting + " · error: " + live.error.orEmpty() + "\n")
                    val wakeMetrics = com.example.omega.OfflineWakeSession.metrics.value
                    append("Vosk final confidence: " + wakeMetrics.score + " · peak: " + wakeMetrics.peak + "\n")
                    append("PCM RMS: " + wakeMetrics.rms + " · inference ms: " + wakeMetrics.inferenceMs + " · hits: " + wakeMetrics.hits + " · model loads: " + wakeMetrics.loads + "\n")
                    append("Mic permission: " + uiState.micPermGranted + " · Battery unrestricted: " + uiState.batteryOptIgnored + " · Lock wake: " + s.screenLockWakeEnabled + "\n")
                    latest?.let { append("\nLAST EXCEPTION\n" + it.timestamp + "\n" + it.summary + "\n" + it.stackTrace + "\n") }
                    attempts.forEach { append("\n" + it.timestampMs + " " + it.chainId + " " + it.provider + " HTTP " + it.httpStatus + "\n" + it.message + "\n") }
                    append("\nRECENT LOG\n" + logs)
                }
                copyStatus = runCatching {
                    val clipboard = context.getSystemService(android.content.ClipboardManager::class.java) ?: error("Clipboard unavailable")
                    val clip = android.content.ClipData.newPlainText("JARVIS redacted diagnostics", DiagnosticRedaction.clean(report).let { if (it.length > 262144) it.take(262144) + "\n[Export truncated at clipboard limit]" else it })
                    if (Build.VERSION.SDK_INT >= 33) clip.description.extras = android.os.PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
                    clipboard.setPrimaryClip(clip)
                    "Redacted error log copied"
                }.getOrElse { "Unable to copy error log" }
            }
        }, modifier = Modifier.fillMaxWidth()) { Text("Copy Error Log") }
        if (copyStatus.isNotBlank()) Text(copyStatus, color = OmegaColors.MutedSlate, fontSize = 12.sp)
        com.example.ui.components.MicEngineCommandCenter(viewModel, detailed = true)
    }
}

@Composable
private fun ApiSlotManagerSection(uiState: PanduUiState, viewModel: PanduViewModel) {
    val s = uiState.settings
    var searchKeyDraft by remember { mutableStateOf("") }
    var searchKeyError by remember { mutableStateOf("") }
    var exaDraft by remember { mutableStateOf("") }
    var exaError by remember { mutableStateOf("") }
    var editingId by remember { mutableStateOf<String?>(null) }
    var editorOpen by remember { mutableStateOf(false) }
    var newProvider by remember { mutableStateOf(SlotProvider.GEMINI) }
    var newLabel by remember { mutableStateOf("") }
    var newSlotKey by remember { mutableStateOf("") }
    var newSlotPaid by remember { mutableStateOf(false) }
    var gatewayBase by remember { mutableStateOf(SlotProvider.GEMINI.defaultBaseUrl) }
    var gatewayModel by remember { mutableStateOf(SlotProvider.GEMINI.defaultModel) }
    var deleteId by remember { mutableStateOf<String?>(null) }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(1000L)
            now = System.currentTimeMillis()
        }
    }

    fun openEditor(slot: ApiSlot?) {
        editingId = slot?.id
        newProvider = slot?.provider ?: SlotProvider.GEMINI
        newLabel = slot?.label.orEmpty()
        newSlotKey = ""
        newSlotPaid = slot?.isPaidTier ?: newProvider.defaultPaid
        gatewayBase = slot?.baseUrl ?: newProvider.defaultBaseUrl
        gatewayModel = slot?.preferredModel ?: newProvider.defaultModel
        editorOpen = true
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.fillMaxWidth().omegaGlassCard(20.dp).padding(14.dp)) {
            Text("COSMIC API VAULT", color = OmegaColors.NeonCyan, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Text("Multi-Slot Manager • ${uiState.slots.size}/${ApiSlotManager.MAX_SLOTS}", color = OmegaColors.IceWhite, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Text("Five encrypted slots shared by Gemini and Sarvam. ACTIVE means selected for its provider; network availability and paid-tier policy still apply.", color = OmegaColors.MutedSlate, fontSize = 12.sp)
            Text("Gemini quota reminder: limits are applied per Google Cloud project, not per API key. Extra keys in the same project do not increase quota.", color = OmegaColors.AmberWarn, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
            if (uiState.slots.size > ApiSlotManager.MAX_SLOTS) {
                Text("Existing extra slots preserved. Delete unused entries before adding more.", color = OmegaColors.AmberWarn, fontSize = 12.sp)
            }
        }

        Column(Modifier.fillMaxWidth().omegaGlassCard(18.dp).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Live Web Search • Tavily", color = OmegaColors.NeonCyan, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Text(if (s.tavilySearchKey.isNotBlank()) "Key configured • verify with a live query" else "Free search key required if Google grounding is unavailable",
                color = OmegaColors.MutedSlate, fontSize = 12.sp)
            Text("Use a free Researcher account without paid overage. Basic search uses one credit. Only search questions are sent to Tavily; no chat history or Gemini key.",
                color = OmegaColors.MutedSlate, fontSize = 12.sp)
            OutlinedTextField(value = searchKeyDraft, onValueChange = { searchKeyDraft = it.take(256); searchKeyError = "" },
                label = { Text("Tavily free API key") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), colors = omegaTextFieldColors(), modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    runCatching { viewModel.updateSettings { it.copy(tavilySearchKey = searchKeyDraft.trim()) } }
                        .onSuccess { searchKeyDraft = ""; searchKeyError = "" }
                        .onFailure { searchKeyError = "Could not securely store search key" }
                }, enabled = searchKeyDraft.trim().startsWith("tvly-")) { Text("Add Search Key") }
                OutlinedButton(onClick = {
                    runCatching { viewModel.updateSettings { it.copy(tavilySearchKey = "") } }
                        .onSuccess { searchKeyDraft = ""; searchKeyError = "" }
                        .onFailure { searchKeyError = "Could not remove search key" }
                }, enabled = s.tavilySearchKey.isNotBlank()) { Text("Remove") }
            }
            if (searchKeyError.isNotBlank()) Text(searchKeyError, color = OmegaColors.AmberWarn, fontSize = 12.sp)
            Text("Get a free key at app.tavily.com", color = OmegaColors.NeonCyan, fontSize = 12.sp)
        }

        Column(Modifier.fillMaxWidth().omegaGlassCard(18.dp).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Web Search fallback • Exa", color = OmegaColors.NeonCyan, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Text(if (s.exaSearchKey.isNotBlank()) "Key configured • verify with a live query" else "Optional free account key", color = OmegaColors.MutedSlate, fontSize = 12.sp)
            Text("Tavily first, Exa Lite fallback (cached excerpts). Local monthly attempts: Tavily " + com.example.data.ApiQuotaTracker.searchUsage("tavily") + "/1000 • Exa " + com.example.data.ApiQuotaTracker.searchUsage("exa") + "/2500. Provider balances can differ. Keep paid billing disabled at both providers.", color = OmegaColors.MutedSlate, fontSize = 11.sp)
            OutlinedTextField(value = exaDraft, onValueChange = { exaDraft = it.take(256); exaError = "" }, label = { Text("Exa free API key") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), colors = omegaTextFieldColors(), modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    runCatching { viewModel.updateSettings { it.copy(exaSearchKey = exaDraft.trim()) } }
                        .onSuccess { exaDraft = ""; exaError = "" }
                        .onFailure { exaError = "Could not securely store search key" }
                }, enabled = exaDraft.trim().isNotBlank()) { Text("Add Exa Key") }
                OutlinedButton(onClick = {
                    runCatching { viewModel.updateSettings { it.copy(exaSearchKey = "") } }
                        .onSuccess { exaDraft = ""; exaError = "" }
                        .onFailure { exaError = "Could not remove search key" }
                }, enabled = s.exaSearchKey.isNotBlank()) { Text("Remove") }
            }
            if (exaError.isNotBlank()) Text(exaError, color = OmegaColors.AmberWarn, fontSize = 12.sp)
            Text("Free account: dashboard.exa.ai", color = OmegaColors.NeonCyan, fontSize = 12.sp)
        }

        repeat(maxOf(ApiSlotManager.MAX_SLOTS, uiState.slots.size)) { index ->
            val slot = uiState.slots.getOrNull(index)
            Column(Modifier.fillMaxWidth().omegaGlassCard(18.dp).padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (slot == null) {
                    Text("Slot ${index + 1} • Empty", color = OmegaColors.MutedSlate, fontSize = 13.sp)
                    OutlinedButton(onClick = { openEditor(null) }, modifier = Modifier.fillMaxWidth(), enabled = !editorOpen) { Text("Add API Key") }
                } else {
                    val selectedKey = when (slot.provider) {
                        SlotProvider.GEMINI -> s.effectiveGeminiKey()
                        SlotProvider.OPENAI -> s.effectiveOpenAiKey()
                        SlotProvider.SARVAM -> s.effectiveSarvamKey()
                    }
                    val state = slot.managementState(selectedKey, now)
                    val stateColor = when (state) {
                        "ACTIVE" -> OmegaColors.EmeraldLive
                        "COOLDOWN" -> OmegaColors.AmberWarn
                        else -> OmegaColors.MutedSlate
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Slot ${index + 1} • ${slot.label}", color = OmegaColors.IceWhite, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            Text(slot.provider.label, color = OmegaColors.MutedSlate, fontSize = 12.sp)
                        }
                        Text(state, color = stateColor, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(stateColor.copy(alpha = 0.12f)).padding(horizontal = 9.dp, vertical = 5.dp))
                    }
                    Text("Key: ${slot.maskedKey()} • ${slot.status.label}", color = OmegaColors.MutedSlate, fontSize = 12.sp)
                    if (slot.lastLatencyMs > 0) Text("Last test: ${slot.lastLatencyMs} ms", color = OmegaColors.MutedSlate, fontSize = 11.sp)
                    if (slot.lastError.isNotBlank()) Text(DiagnosticRedaction.clean(slot.lastError), color = OmegaColors.AmberWarn, fontSize = 11.sp)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { viewModel.selectSlot(slot.id) }, modifier = Modifier.weight(1f),
                            enabled = state == "STANDBY" && slot.status != SlotStatus.INVALID_AUTH && slot.apiKey.isNotBlank()) { Text("Select") }
                        OutlinedButton(onClick = { viewModel.testSlotConnection(slot) }, modifier = Modifier.weight(1f),
                            enabled = !uiState.isTestingConnection && state != "COOLDOWN") { Text("Test") }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { openEditor(slot) }, modifier = Modifier.weight(1f)) { Text("Edit") }
                        OutlinedButton(onClick = { deleteId = slot.id }, modifier = Modifier.weight(1f)) { Text("Delete", color = OmegaColors.CrimsonErr) }
                    }
                }
            }
        }

        if (editorOpen) {
            val existing = uiState.slots.firstOrNull { it.id == editingId }
            Column(Modifier.fillMaxWidth().omegaGlassCard(18.dp).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (editingId == null) "Add API Slot" else "Edit API Slot", color = OmegaColors.IceWhite, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SlotProvider.entries.filter { it != SlotProvider.OPENAI }.forEach { provider ->
                        FilterChip(selected = newProvider == provider, enabled = editingId == null,
                            onClick = {
                                newProvider = provider
                                newSlotPaid = provider.defaultPaid
                                gatewayBase = provider.defaultBaseUrl
                                gatewayModel = provider.defaultModel
                            }, label = { Text(provider.name, fontSize = 11.sp) })
                    }
                }
                OutlinedTextField(value = newLabel, onValueChange = { newLabel = it }, label = { Text("Custom label") }, colors = omegaTextFieldColors(), modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedTextField(value = newSlotKey, onValueChange = { newSlotKey = it }, label = { Text(if (existing == null) "API key" else "New key (blank keeps existing)") }, visualTransformation = PasswordVisualTransformation(), colors = omegaTextFieldColors(), modifier = Modifier.fillMaxWidth(), singleLine = true)
                if (newProvider == SlotProvider.OPENAI) {
                    OutlinedTextField(value = gatewayBase, onValueChange = { gatewayBase = it }, label = { Text("HTTPS gateway base URL") }, colors = omegaTextFieldColors(), modifier = Modifier.fillMaxWidth(), singleLine = true)
                }
                if (newProvider != SlotProvider.SARVAM) {
                    OutlinedTextField(value = gatewayModel, onValueChange = { gatewayModel = it }, label = { Text("Model ID") }, colors = omegaTextFieldColors(), modifier = Modifier.fillMaxWidth(), singleLine = true)
                }
                BrainToggleRow("Paid Account / Tier Key", newSlotPaid) { newSlotPaid = it }
                Button(onClick = {
                    val key = newSlotKey.trim().ifBlank { existing?.apiKey.orEmpty() }
                    val model = if (newProvider == SlotProvider.SARVAM) s.sarvamModel else gatewayModel.trim().ifBlank { newProvider.defaultModel }
                    val url = if (newProvider == SlotProvider.OPENAI) gatewayBase.trim().trimEnd('/') else newProvider.defaultBaseUrl
                    val draft = existing ?: ApiSlot(label = "", provider = newProvider)
                    if (viewModel.upsertSlot(draft.copy(label = newLabel.trim().ifBlank { newProvider.label }, apiKey = key, baseUrl = url, preferredModel = model, isPaidTier = newSlotPaid))) {
                        editorOpen = false
                        newSlotKey = ""
                        editingId = null
                    }
                }, enabled = (newSlotKey.isNotBlank() || existing?.apiKey?.isNotBlank() == true) &&
                    (newProvider != SlotProvider.OPENAI || gatewayBase.trim().startsWith("https://")) &&
                    (editingId != null || uiState.slots.size < ApiSlotManager.MAX_SLOTS),
                    colors = ButtonDefaults.buttonColors(containerColor = OmegaColors.NeonBlue), modifier = Modifier.fillMaxWidth()) { Text("Save encrypted slot") }
                OutlinedButton(onClick = { editorOpen = false; editingId = null; newSlotKey = "" }, modifier = Modifier.fillMaxWidth()) { Text("Cancel") }
            }
        }
        deleteId?.let { id ->
            androidx.compose.material3.AlertDialog(onDismissRequest = { deleteId = null },
                title = { Text("Delete API slot?") },
                text = { Text("The saved credential will be removed. If selected, its provider's primary key will be cleared.") },
                confirmButton = { Button(onClick = { viewModel.deleteSlot(id); deleteId = null }) { Text("Delete") } },
                dismissButton = { OutlinedButton(onClick = { deleteId = null }) { Text("Cancel") } })
        }
        uiState.diagnosticResult?.let { diag ->
            Text(DiagnosticRedaction.clean(diag.summary), color = if (diag.isSuccess) OmegaColors.EmeraldLive else OmegaColors.CrimsonErr, fontSize = 12.sp)
        }
    }
}

@Composable
internal fun VoicePreferencesSection(uiState: PanduUiState, viewModel: PanduViewModel) {
    val s = uiState.settings
    Column(Modifier.fillMaxWidth().omegaGlassCard(16.dp).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Language & voice", color = OmegaColors.IceWhite, fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf("auto" to "Auto", "te-IN" to "Telugu", "en-IN" to "English").forEach { (tag, label) ->
                FilterChip(selected = s.languageTag == tag, onClick = { viewModel.updateSettings { it.copy(languageTag = tag) } }, label = { Text(label) })
            }
        }
        BrainToggleRow("Speak replies", s.autoSpeak) { checked -> viewModel.updateSettings { it.copy(autoSpeak = checked) } }
        BrainToggleRow("Gemini Live native voice (Orb & wake)", s.useLiveSessionAudio) { checked -> viewModel.updateSettings { it.copy(useLiveSessionAudio = checked) } }
        Text("Orb and Hey JARVIS use direct audio for general conversation. Use Command Voice below for phone controls and verified web research. Requires cloud consent and an unlocked device.", color = OmegaColors.MutedSlate, fontSize = 12.sp)
        Text("Gemini natural voice", color = OmegaColors.IceWhite, fontWeight = FontWeight.Bold)
        com.example.voice.VoiceSpeechPolicy.geminiNaturalVoices.chunked(2).forEach { voices ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                voices.forEach { voice ->
                    FilterChip(selected = s.geminiTtsVoice == voice, onClick = { viewModel.updateSettings { it.copy(geminiTtsVoice = voice) } }, label = { Text(voice) }, modifier = Modifier.weight(1f))
                }
            }
        }
        Text("Applies to the next Live session. Status: ${uiState.liveDuplexState.statusText}", color = OmegaColors.MutedSlate, fontSize = 11.sp)
        BrainToggleRow("Microphone privacy mute", s.micPrivacyMuted) { checked -> viewModel.updateSettings { it.copy(micPrivacyMuted = checked) } }
        var speed by remember(s.voicePlaybackSpeed) { mutableStateOf(s.voicePlaybackSpeed) }
        Text("Playback speed: " + String.format(java.util.Locale.US, "%.1f×", speed), color = OmegaColors.MutedSlate)
        Slider(value = speed, onValueChange = { speed = it }, valueRange = 0.8f..1.2f, steps = 3, onValueChangeFinished = { viewModel.updateSettings { it.copy(voicePlaybackSpeed = speed) } })
        var volume by remember(uiState.mediaVolumePercent) { mutableStateOf(uiState.mediaVolumePercent.toFloat()) }
        Text("Volume: " + volume.toInt() + "%", color = OmegaColors.MutedSlate)
        Slider(value = volume, onValueChange = { volume = it }, valueRange = 0f..100f, onValueChangeFinished = { viewModel.setMediaVolume(volume.toInt()) })
        OutlinedButton(onClick = { viewModel.toggleLiveSession(useOpenAi = false) }, modifier = Modifier.fillMaxWidth()) { Text(if (uiState.liveDuplexState.isConnected || uiState.liveDuplexState.isConnecting) "Stop Gemini Live" else "Start Gemini Live") }
        OutlinedButton(onClick = { viewModel.startCommandVoiceListening() }, modifier = Modifier.fillMaxWidth()) { Text("Command Voice (phone / web search)") }
        OutlinedButton(onClick = { viewModel.openSettingsPage(9) }, modifier = Modifier.fillMaxWidth()) { Text("Voice previews & advanced") }
        Text("Voice engine selection and recovery use existing automatic policies.", color = OmegaColors.MutedSlate, fontSize = 11.sp)
    }
}

@Composable
internal fun WakeSettingsSection(uiState: PanduUiState, viewModel: PanduViewModel) {
    val s = uiState.settings
    Column(Modifier.fillMaxWidth().omegaGlassCard(16.dp).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Offline Hey JARVIS uses local audio inference while enabled, including while minimized and (if allowed below) locked. Audio is not sent to a provider until online command recognition starts. Stop or mute any time.", color = OmegaColors.MutedSlate, fontSize = 12.sp)
        BrainToggleRow("Allow cloud audio", s.cloudAudioConsentGranted) { checked -> viewModel.updateSettings { it.copy(cloudAudioConsentGranted = checked) } }
        BrainToggleRow("Consent to local wake microphone", s.onlineWakePriority) { checked -> viewModel.updateSettings { it.copy(onlineWakePriority = checked) } }
        BrainToggleRow("Hey JARVIS offline listening", s.wakeWordEnabled) { viewModel.toggleBackgroundWake(it) }
        BrainToggleRow("Screen-lock wake", s.screenLockWakeEnabled) { checked -> viewModel.updateSettings { it.copy(screenLockWakeEnabled = checked) } }
        Text(uiState.bgServiceStatus, color = OmegaColors.MutedSlate, fontSize = 11.sp)
        OutlinedButton(colors = ButtonDefaults.outlinedButtonColors(contentColor = OmegaColors.NeonCyan), onClick = { viewModel.testYesBossAck() }, modifier = Modifier.fillMaxWidth()) { Text("Test Yes Boss") }
        Text("Wake requires microphone and notification permissions. Online commands need internet, a configured speech provider and cloud consent. Vosk offline wake model.", color = OmegaColors.MutedSlate, fontSize = 12.sp)
    }
}

@Composable
private fun ModelDiscoverySection(uiState: PanduUiState, viewModel: PanduViewModel) {
    val s = uiState.settings
    val budgetDiagnostics by com.example.data.ApiQuotaTracker.modelBudgetDiagnostics.collectAsState()
    LaunchedEffect(Unit) {
        while (true) {
            com.example.data.ApiQuotaTracker.refreshModelBudgetDiagnostics()
            kotlinx.coroutines.delay(5_000L)
        }
    }
    Column(modifier = Modifier.fillMaxWidth().omegaGlassCard(16.dp).padding(14.dp)) {
        BrainToggleRow("Free Model Priority", s.freeModelPriority) { checked -> viewModel.updateSettings { it.copy(freeModelPriority = checked) } }
        BrainToggleRow("Authorize Paid Models (Explicit)", s.allowPaidModels) { checked -> viewModel.updateSettings { it.copy(allowPaidModels = checked) } }
        Spacer(Modifier.height(8.dp))
        Button(
            onClick = { viewModel.discoverAllModels() },
            colors = ButtonDefaults.buttonColors(containerColor = OmegaColors.NeonBlue),
            modifier = Modifier.fillMaxWidth()
        ) { Text("Discover Gemini Models Now") }
        Spacer(Modifier.height(8.dp))
        Text("Discovered Gemini (${uiState.discoveredGeminiModels.size}): ${uiState.discoveredGeminiModels.take(6).joinToString()}", color = OmegaColors.MutedSlate, fontSize = 11.sp)
        Spacer(Modifier.height(4.dp))
        Spacer(Modifier.height(8.dp))
        Text(uiState.telemetry.diagnosticSummary(), color = OmegaColors.NeonCyan, fontSize = 11.sp)
        Text(budgetDiagnostics, color = OmegaColors.MutedSlate, fontSize = 11.sp)
    }
}

@Composable
private fun BackgroundBatterySection(uiState: PanduUiState, viewModel: PanduViewModel) {
    Column(modifier = Modifier.fillMaxWidth().omegaGlassCard(16.dp).padding(14.dp)) {
        BrainToggleRow("Background wake service", uiState.settings.wakeWordEnabled) { viewModel.toggleBackgroundWake(it) }
        Text("Service Status: ${uiState.bgServiceStatus}", color = OmegaColors.NeonCyan, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Text("Battery Optimization Ignored: ${if (uiState.batteryOptIgnored) "Yes" else "No (Recommended ON)"}", color = OmegaColors.IceWhite, fontSize = 12.sp)
        Text("Free Memory: ${uiState.ramFreeMb} MB / ${uiState.ramTotalMb} MB", color = OmegaColors.MutedSlate, fontSize = 12.sp)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(onClick = { viewModel.openBatteryOptimizationSettings() }, colors = ButtonDefaults.buttonColors(containerColor = OmegaColors.NeonBlue), modifier = Modifier.weight(1f)) {
                Text("Unrestricted Battery", fontSize = 12.sp)
            }
            OutlinedButton(colors = ButtonDefaults.outlinedButtonColors(contentColor = OmegaColors.NeonCyan), onClick = { viewModel.stopBackgroundVoiceService() }, modifier = Modifier.weight(1f)) {
                Text("Stop Service", color = OmegaColors.CrimsonErr, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun PrivacySecuritySection(uiState: PanduUiState, viewModel: PanduViewModel) {
    val s = uiState.settings
    Column(modifier = Modifier.fillMaxWidth().omegaGlassCard(16.dp).padding(14.dp)) {
        BrainToggleRow("Confirm Sensitive Phone Actions", s.confirmSensitiveActions) { checked -> viewModel.updateSettings { it.copy(confirmSensitiveActions = checked) } }
        BrainToggleRow("Biometric Safety Lock (Replies/Routines)", s.biometricSafetyLock) { checked -> viewModel.updateSettings { it.copy(biometricSafetyLock = checked) } }
        Spacer(Modifier.height(8.dp))
        Text("All API keys and tokens are encrypted with Android Keystore AES-256-GCM. Screen-lock wake requires local microphone consent and lock-screen wake permission.", color = OmegaColors.MutedSlate, fontSize = 11.sp)
        Spacer(Modifier.height(8.dp))
        OutlinedButton(colors = ButtonDefaults.outlinedButtonColors(contentColor = OmegaColors.NeonCyan), onClick = { viewModel.clearSessionContext() }, modifier = Modifier.fillMaxWidth()) {
            Text("Clear Temporary Live Session Context", color = OmegaColors.NeonCyan)
        }
    }
}

@Composable
private fun SelfUpgradeSection(uiState: PanduUiState, viewModel: PanduViewModel) {
    val s = uiState.settings
    var slug by remember(s.releaseRepoSlug) { mutableStateOf(s.releaseRepoSlug) }
    var tok by remember(s.releaseAuthToken) { mutableStateOf(s.releaseAuthToken) }

    Column(modifier = Modifier.fillMaxWidth().omegaGlassCard(16.dp).padding(14.dp)) {
        Text("Secure Automatic Self-Upgrade", color = OmegaColors.IceWhite, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        Text("Verifies SHA-256 & matches APK signing certificate before launching OS installer.", color = OmegaColors.MutedSlate, fontSize = 11.sp)
        BrainToggleRow("Automatically check verified updates", s.autoCheckVerifiedUpdates) { checked ->
            viewModel.updateSettings { it.copy(autoCheckVerifiedUpdates = checked) }
            if (checked) viewModel.maybeCheckVerifiedUpdates()
        }
        Text("Checks on app resume, at most every six hours per process. No automatic installation.", color = OmegaColors.MutedSlate, fontSize = 11.sp)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(value = slug, onValueChange = { slug = it; viewModel.updateSettings { cur -> cur.copy(releaseRepoSlug = it) } }, label = { Text("GitHub Repo (owner/repo)") }, colors = omegaTextFieldColors(), modifier = Modifier.fillMaxWidth(), singleLine = true)
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(value = tok, onValueChange = { tok = it; viewModel.updateSettings { cur -> cur.copy(releaseAuthToken = it) } }, label = { Text("Release Read Token (Optional)") }, visualTransformation = PasswordVisualTransformation(), colors = omegaTextFieldColors(), modifier = Modifier.fillMaxWidth(), singleLine = true)
        Spacer(Modifier.height(8.dp))
        Button(
            onClick = { viewModel.checkSignedUpdates() },
            enabled = !uiState.isCheckingUpdate,
            colors = ButtonDefaults.buttonColors(containerColor = OmegaColors.NeonBlue),
            modifier = Modifier.fillMaxWidth()
        ) { Text(if (uiState.isCheckingUpdate) "Checking Signed Release..." else "Check for Verified Update") }

        uiState.availableRelease?.takeIf { it.isNewerThanInstalled }?.let {
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = { viewModel.downloadVerifyAndInstall() },
                colors = ButtonDefaults.buttonColors(containerColor = OmegaColors.EmeraldLive),
                modifier = Modifier.fillMaxWidth()
            ) { Text("Download, Verify & Install ${it.tagName}") }
        }
        uiState.updateStatusMessage?.let {
            Spacer(Modifier.height(6.dp))
            Text(it, color = OmegaColors.NeonCyan, fontSize = 12.sp)
        }
    }
}

@Composable
private fun ExportConfigSection(uiState: PanduUiState) {
    val context = LocalContext.current
    val s = uiState.settings
    val scope = rememberCoroutineScope()
    var note by remember { mutableStateOf("") }
    Column(Modifier.fillMaxWidth().omegaGlassCard(20.dp).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Quick Backup & Export Config", color = OmegaColors.IceWhite, fontWeight = FontWeight.Bold)
        Text("Export a non-secret preferences snapshot. API keys, access tokens, logs and conversation content are excluded.", color = OmegaColors.MutedSlate, fontSize = 12.sp)
        OutlinedButton(onClick = {
            scope.launch {
                val config = withContext(Dispatchers.IO) {
                    org.json.JSONObject().put("schema", 1).put("language", s.languageTag)
                        .put("renderQuality", s.renderQuality.name).put("intelligenceMode", s.intelligenceMode.name)
                        .put("freeModelPriority", s.freeModelPriority).put("autoSpeak", s.autoSpeak)
                        .put("voicePlaybackSpeed", s.voicePlaybackSpeed).put("offlineVoicePreferred", s.offlineVoicePreferred)
                        .put("continuousConversation", s.continuousConversation)
                        .put("webSearchGrounding", s.webSearchGrounding).toString(2)
                }
                note = runCatching {
                    val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                        type = "application/json"
                        putExtra(android.content.Intent.EXTRA_TEXT, DiagnosticRedaction.clean(config))
                    }
                    context.startActivity(android.content.Intent.createChooser(intent, "Export JARVIS preferences"))
                    "Preferences snapshot prepared"
                }.getOrElse { "Export unavailable" }
            }
        }, modifier = Modifier.fillMaxWidth()) { Text("Export configuration") }
        if (note.isNotBlank()) Text(note, color = OmegaColors.MutedSlate, fontSize = 12.sp)
    }
}

@Composable
private fun AboutSection() {
    Column(modifier = Modifier.fillMaxWidth().omegaGlassCard(16.dp).padding(14.dp)) {
        Text(CreatorIdentity.APP_NAME, color = OmegaColors.IceWhite, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        Text("Version: ${BuildConfig.VERSION_NAME} (Code ${BuildConfig.VERSION_CODE})", color = OmegaColors.NeonCyan, fontSize = 12.sp)
        Text("Developer: ${CreatorIdentity.CREATOR}", color = OmegaColors.IceWhite, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Text("Package: ${BuildConfig.APPLICATION_ID}", color = OmegaColors.MutedSlate, fontSize = 11.sp)
        Spacer(Modifier.height(8.dp))
        Text(
            "Creator Attribution: Developed by ${CreatorIdentity.CREATOR}. Underlying AI & voice models are provided by Google (Gemini), Sarvam voice, and offline neural voice packs.",
            color = OmegaColors.IceWhite.copy(alpha = 0.9f),
            fontSize = 12.sp
        )
        Spacer(Modifier.height(6.dp))
        Text(
            "Offline wake is local; commands require internet and explicit cloud-audio consent. Vosk mobile English model: Apache 2.0.",
            color = OmegaColors.MutedSlate,
            fontSize = 11.sp
        )
    }
}
