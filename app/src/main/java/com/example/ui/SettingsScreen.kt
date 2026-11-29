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
import com.example.voice.PorcupineWakeConfig
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.BuildConfig
import com.example.ai.CreatorIdentity
import com.example.data.ApiSlot
import com.example.data.SlotProvider
import com.example.data.SlotStatus
import com.example.ui.theme.OmegaColors
import com.example.ui.theme.omegaGlassCard
import com.example.ui.theme.omegaTextFieldColors

private data class SettingsSectionMeta(val index: Int, val title: String, val subtitle: String, val aliases: String)

private val SETTINGS_SECTIONS = listOf(
    SettingsSectionMeta(0, "API Keys & Multi-Slot Manager", "Gemini Direct & OpenAI GPT key slots", "api key slot gemini openai"),
    SettingsSectionMeta(1, "Voice Engine Preferences", "Telugu/English recognition & offline HD voices", "voice offline wake lock telugu"),
    SettingsSectionMeta(2, "Model Discovery & Health", "Free priority, paid authorization & catalog discovery", "models discover health free paid"),
    SettingsSectionMeta(3, "Background Service & Battery", "Foreground microphone service & battery optimization", "battery background service ram"),
    SettingsSectionMeta(4, "Permissions Manager", "Microphone, Notifications, Camera, Contacts, Accessibility", "permissions mic notification camera accessibility"),
    SettingsSectionMeta(5, "Privacy & Security", "Confirm actions, biometric gate, keystore & lock-screen guard", "privacy security biometric keystore"),
    SettingsSectionMeta(6, "Self-Upgrade Center", "Verify signed GitHub releases, SHA-256 & install", "update upgrade release sha256 apk"),
    SettingsSectionMeta(7, "About", "Version · Developer · Licenses", "about guptha version developer license"),
    SettingsSectionMeta(8, "Wake & Listening", "Hey JARVIS · screen lock", "wake yes boss listening porcupine background"),
    SettingsSectionMeta(9, "HD Voice Studio", "Android offline voice · Sarvam · Gemini · Preview", "offline packs english telugu voice download"),
    SettingsSectionMeta(10, "Appearance", "Orb detail · Battery saver", "appearance rendering orb colors animation theme"),
    SettingsSectionMeta(11, "Master Intelligence Core", "Live System & Voice Diagnostics", "diagnostic xray error crash logs engine readiness http")
)

@Composable
fun SettingsTabScreen(
    uiState: PanduUiState,
    viewModel: PanduViewModel
) {
    val page = uiState.settingsCategoryPage
    var searchQuery by rememberSaveable { mutableStateOf("") }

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
                    Text("Voice, intelligence, connectivity & device security", color = OmegaColors.MutedSlate, fontSize = 13.sp)
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth().omegaGlassCard(16.dp, highlighted = true).clickable { viewModel.openSettingsPage(11) }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Memory, contentDescription = null, tint = OmegaColors.NeonCyan, modifier = Modifier.size(36.dp))
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) { Text("Master Intelligence Core", color = OmegaColors.IceWhite, fontWeight = FontWeight.Bold); Text("15 engines · Live diagnostics", color = OmegaColors.MutedSlate, fontSize = 11.sp) }
                        Text("›", color = OmegaColors.NeonCyan, fontSize = 22.sp)
                    }
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        label = { Text("Search settings") },
                        placeholder = { Text("Voice, API, permissions…", color = OmegaColors.MutedSlate) },
                        colors = omegaTextFieldColors(),
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                }
            }
            val visible = listOf(0, 2, 1, 8, 9, 10, 3, 4, 5, 6, 7, 11).map { SETTINGS_SECTIONS[it] }.filter { sec ->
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
                        .clickable { viewModel.openSettingsPage(sec.index) }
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
                    Text("›", color = OmegaColors.NeonCyan, fontSize = 23.sp, modifier = Modifier.padding(start = 10.dp))
                }
            }
            item { Spacer(Modifier.height(10.dp)) }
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
            9 -> item { Column(Modifier.fillMaxWidth().omegaGlassCard(16.dp).padding(12.dp)) { OfflineHdVoiceSettings(uiState, viewModel) } }
            11 -> item { LiveDiagnosticXRay(uiState, viewModel) }
            10 -> item {
                Column(Modifier.fillMaxWidth().omegaGlassCard(16.dp).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Orb rendering", color = OmegaColors.IceWhite, fontWeight = FontWeight.Bold)
                    com.example.data.RenderQuality.entries.forEach { quality ->
                        FilterChip(selected = uiState.settings.renderQuality == quality, onClick = { viewModel.updateSettings { it.copy(renderQuality = quality) } }, label = { Text(quality.label) })
                    }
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
    val wakeConfig = runCatching {
        when {
            PorcupineWakeConfig.accessKey(context).isBlank() -> "AccessKey missing"
            !PorcupineWakeConfig.configured(context) -> "Keyword model missing or invalid"
            else -> "Configured"
        }
    }.getOrDefault("Porcupine configuration unreadable")
    val localStt = runCatching {
        Build.VERSION.SDK_INT >= 31 && android.speech.SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
    }.getOrDefault(false)
    fun yes(value: Boolean) = if (value) "Yes" else "No"
    Column(Modifier.fillMaxWidth().omegaGlassCard(18.dp).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Live System & Voice Diagnostics", color = OmegaColors.NeonCyan, fontWeight = FontWeight.Bold, fontSize = 17.sp)
        Text(DiagnosticRedaction.clean("Wake: " + wakeConfig + " · " + uiState.bgServiceStatus), color = OmegaColors.IceWhite, fontSize = 12.sp)
        Text("Kotlin VAD: capture-session dependent; Sherpa disabled", color = OmegaColors.MutedSlate, fontSize = 12.sp)
        Text("Mic lease: " + if (!uiState.micPermGranted || s.micPrivacyMuted) "Blocked" else if (micLeaseBusy || micBusy) "Busy" else "Free", color = OmegaColors.IceWhite, fontSize = 12.sp)
        Text("TTS activity: " + if (ttsBusy) "Busy" else "Idle", color = OmegaColors.IceWhite, fontSize = 12.sp)
        Text("TTS audio focus (last event): " + audioFocus, color = OmegaColors.IceWhite, fontSize = 12.sp)
        for (provider in listOf("Sarvam STT", "Sarvam TTS", "Gemini TTS", "Gemini Live")) {
            Text(provider + ": " + (httpStatuses[provider]?.let { "HTTP " + it } ?: "No HTTP response recorded"), color = OmegaColors.MutedSlate, fontSize = 12.sp)
        }
        Text("STT: " + DiagnosticRedaction.clean(uiState.voiceDiagNote), color = OmegaColors.IceWhite, fontSize = 12.sp)
        Text("TTS: " + DiagnosticRedaction.clean(uiState.ttsStatusNote), color = OmegaColors.IceWhite, fontSize = 12.sp)
        Text("Android on-device recognizer available: " + yes(localStt) + " · Telugu data not verified until capture", color = OmegaColors.MutedSlate, fontSize = 12.sp)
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
                    append("JARVIS " + BuildConfig.VERSION_NAME + "\n")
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
    var gemKey by remember(s.geminiApiKey) { mutableStateOf(s.geminiApiKey) }
    var oaiKey by remember(s.openAiApiKey) { mutableStateOf(s.openAiApiKey) }
    var showKeys by remember { mutableStateOf(false) }

    var newProvider by remember { mutableStateOf(SlotProvider.GEMINI) }
    var newLabel by remember { mutableStateOf("") }
    var newSlotKey by remember { mutableStateOf("") }
    var newSlotPaid by remember { mutableStateOf(false) }
    var gatewayBase by remember { mutableStateOf("https://api.aicredits.in/v1") }
    var gatewayModel by remember { mutableStateOf("google/gemini-3.5-flash-lite") }

    val visual = if (showKeys) VisualTransformation.None else PasswordVisualTransformation()

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(modifier = Modifier.fillMaxWidth().omegaGlassCard(16.dp).padding(14.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Gemini primary • optional backups", color = OmegaColors.IceWhite, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Text(if (showKeys) "Hide" else "Show", color = OmegaColors.NeonCyan, fontSize = 12.sp, modifier = Modifier.clickable { showKeys = !showKeys })
            }
            Spacer(Modifier.height(8.dp))

            OutlinedTextField(
                value = gemKey,
                onValueChange = { gemKey = it; viewModel.updateSettings { cur -> cur.copy(geminiApiKey = it) } },
                label = { Text("Google Gemini Direct API Key") },
                visualTransformation = visual,
                colors = omegaTextFieldColors(),
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = oaiKey,
                onValueChange = { oaiKey = it; viewModel.updateSettings { cur -> cur.copy(openAiApiKey = it) } },
                label = { Text("Optional OpenAI / gateway API key") },
                visualTransformation = visual,
                colors = omegaTextFieldColors(),
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
        }

        Column(modifier = Modifier.fillMaxWidth().omegaGlassCard(16.dp).padding(14.dp)) {
            Text("Configured API Slots (${uiState.slots.size})", color = OmegaColors.IceWhite, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            uiState.slots.forEach { slot ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(OmegaColors.ElevatedNavy)
                        .padding(10.dp)
                ) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${slot.label} (${slot.provider.label})", color = OmegaColors.IceWhite, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            Text("Key: ${slot.maskedKey()} • ${slot.status.label} • ${slot.lastLatencyMs}ms", color = OmegaColors.MutedSlate, fontSize = 11.sp)
                            if (slot.lastError.isNotBlank()) {
                                Text(slot.lastError, color = OmegaColors.AmberWarn, fontSize = 11.sp)
                            }
                        }
                        Text(
                            text = if (slot.enabled) "ON" else "OFF",
                            color = if (slot.enabled) OmegaColors.EmeraldLive else OmegaColors.MutedSlate,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp,
                            modifier = Modifier.clickable { viewModel.toggleSlot(slot.id, !slot.enabled) }.padding(horizontal = 8.dp)
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(colors = ButtonDefaults.outlinedButtonColors(contentColor = OmegaColors.NeonCyan), onClick = { viewModel.testSlotConnection(slot) }) {
                            Text("Test Slot", color = OmegaColors.NeonCyan, fontSize = 11.sp)
                        }
                        if (!slot.id.startsWith("primary_")) {
                            OutlinedButton(colors = ButtonDefaults.outlinedButtonColors(contentColor = OmegaColors.NeonCyan), onClick = { viewModel.deleteSlot(slot.id) }) {
                                Text("Remove", color = OmegaColors.CrimsonErr, fontSize = 11.sp)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
            }

            uiState.diagnosticResult?.let { diag ->
                Text(
                    text = diag.summary,
                    color = if (diag.isSuccess) OmegaColors.EmeraldLive else OmegaColors.CrimsonErr,
                    fontSize = 12.sp
                )
            }
        }

        Column(modifier = Modifier.fillMaxWidth().omegaGlassCard(16.dp).padding(14.dp)) {
            Text("Add Extra Backup API Slot", color = OmegaColors.IceWhite, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 6.dp)) {
                SlotProvider.entries.filterNot { it == SlotProvider.SARVAM }.forEach { p ->
                    FilterChip(
                        selected = newProvider == p,
                        onClick = { newProvider = p; newSlotPaid = p.defaultPaid },
                        label = { Text(p.name, fontSize = 11.sp) },
                        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = OmegaColors.NeonBlue, selectedLabelColor = OmegaColors.IceWhite)
                    )
                }
            }
            OutlinedTextField(value = newLabel, onValueChange = { newLabel = it }, label = { Text("Slot Label") }, colors = omegaTextFieldColors(), modifier = Modifier.fillMaxWidth(), singleLine = true)
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(value = newSlotKey, onValueChange = { newSlotKey = it }, label = { Text("API Key") }, visualTransformation = PasswordVisualTransformation(), colors = omegaTextFieldColors(), modifier = Modifier.fillMaxWidth(), singleLine = true)
            if (newProvider == SlotProvider.OPENAI) {
                OutlinedTextField(value = gatewayBase, onValueChange = { gatewayBase = it }, label = { Text("HTTPS gateway base URL") }, colors = omegaTextFieldColors(), modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedTextField(value = gatewayModel, onValueChange = { gatewayModel = it }, label = { Text("Gateway model ID") }, colors = omegaTextFieldColors(), modifier = Modifier.fillMaxWidth(), singleLine = true)
            }
            BrainToggleRow("Paid Account / Tier Key", newSlotPaid) { newSlotPaid = it }
            Spacer(Modifier.height(6.dp))
            Button(
                onClick = {
                    if (newSlotKey.isNotBlank() && (newProvider != SlotProvider.OPENAI || gatewayBase.trim().startsWith("https://"))) {
                        viewModel.upsertSlot(
                            ApiSlot(
                                label = newLabel.ifBlank { "${newProvider.name} Extra" },
                                provider = newProvider,
                                baseUrl = if (newProvider == SlotProvider.OPENAI) gatewayBase.trim().trimEnd('/') else newProvider.defaultBaseUrl,
                                preferredModel = if (newProvider == SlotProvider.OPENAI) gatewayModel.trim() else newProvider.defaultModel,
                                apiKey = newSlotKey.trim(),
                                isPaidTier = newSlotPaid
                            )
                        )
                        newLabel = ""
                        newSlotKey = ""
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = OmegaColors.NeonBlue),
                modifier = Modifier.fillMaxWidth()
            ) { Text("Add API Slot") }
        }
    }
}

@Composable
private fun VoicePreferencesSection(uiState: PanduUiState, viewModel: PanduViewModel) {
    Column(modifier = Modifier.fillMaxWidth().omegaGlassCard(16.dp).padding(14.dp)) {
        val s = uiState.settings
        BrainToggleRow("Cloud Audio Streaming Consent", s.cloudAudioConsentGranted) { checked -> viewModel.updateSettings { it.copy(cloudAudioConsentGranted = checked) } }
        BrainToggleRow("Auto-Speak Replies", s.autoSpeak) { checked -> viewModel.updateSettings { it.copy(autoSpeak = checked) } }
        BrainToggleRow("Continuous Conversation", s.continuousConversation) { checked -> viewModel.updateSettings { it.copy(continuousConversation = checked) } }
        Text("Up to 5 follow-ups after spoken replies; stops on silence, mute or leaving app.", color = OmegaColors.MutedSlate, fontSize = 11.sp)
        BrainToggleRow("Live Audio Session Mode", s.useLiveSessionAudio) { checked -> viewModel.updateSettings { it.copy(useLiveSessionAudio = checked) } }
        OutlinedButton(colors = ButtonDefaults.outlinedButtonColors(contentColor = OmegaColors.NeonCyan), onClick = { viewModel.openSettingsPage(9) }, modifier = Modifier.fillMaxWidth()) { Text("Offline Voice Packs") }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(colors = ButtonDefaults.outlinedButtonColors(contentColor = OmegaColors.NeonCyan), onClick = { viewModel.navigateTo(JarvisTab.VOICE) }, modifier = Modifier.fillMaxWidth()) {
            Text("Open Full Voice Tab", color = OmegaColors.NeonCyan)
        }
    }
}

@Composable
private fun WakeSettingsSection(uiState: PanduUiState, viewModel: PanduViewModel) {
    val s = uiState.settings
    Column(Modifier.fillMaxWidth().omegaGlassCard(16.dp).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        BrainToggleRow("Hey JARVIS", s.wakeWordEnabled) { viewModel.toggleBackgroundWake(it) }
        BrainToggleRow("Screen-lock local wake", s.screenLockWakeEnabled) { checked -> viewModel.updateSettings { it.copy(screenLockWakeEnabled = checked) } }
        Text(uiState.bgServiceStatus, color = OmegaColors.MutedSlate, fontSize = 11.sp)
        OutlinedButton(colors = ButtonDefaults.outlinedButtonColors(contentColor = OmegaColors.NeonCyan), onClick = { viewModel.testYesBossAck() }, modifier = Modifier.fillMaxWidth()) { Text("Test Yes Boss") }
        OutlinedButton(colors = ButtonDefaults.outlinedButtonColors(contentColor = OmegaColors.NeonCyan), onClick = { viewModel.openSettingsPage(9) }, modifier = Modifier.fillMaxWidth()) { Text("Android voice settings") }
        PorcupineSetupPanel()
    }
}

@Composable
private fun ModelDiscoverySection(uiState: PanduUiState, viewModel: PanduViewModel) {
    val s = uiState.settings
    Column(modifier = Modifier.fillMaxWidth().omegaGlassCard(16.dp).padding(14.dp)) {
        BrainToggleRow("Free Model Priority", s.freeModelPriority) { checked -> viewModel.updateSettings { it.copy(freeModelPriority = checked) } }
        BrainToggleRow("Authorize Paid Models (Explicit)", s.allowPaidModels) { checked -> viewModel.updateSettings { it.copy(allowPaidModels = checked) } }
        Spacer(Modifier.height(8.dp))
        Button(
            onClick = { viewModel.discoverAllModels() },
            colors = ButtonDefaults.buttonColors(containerColor = OmegaColors.NeonBlue),
            modifier = Modifier.fillMaxWidth()
        ) { Text("Discover Gemini & OpenAI Models Now") }
        Spacer(Modifier.height(8.dp))
        Text("Discovered Gemini (${uiState.discoveredGeminiModels.size}): ${uiState.discoveredGeminiModels.take(6).joinToString()}", color = OmegaColors.MutedSlate, fontSize = 11.sp)
        Spacer(Modifier.height(4.dp))
        Text("Discovered OpenAI (${uiState.discoveredOpenAiModels.size}): ${uiState.discoveredOpenAiModels.take(6).joinToString()}", color = OmegaColors.MutedSlate, fontSize = 11.sp)
        Spacer(Modifier.height(8.dp))
        Text(uiState.telemetry.diagnosticSummary(), color = OmegaColors.NeonCyan, fontSize = 11.sp)
    }
}

@Composable
private fun BackgroundBatterySection(uiState: PanduUiState, viewModel: PanduViewModel) {
    Column(modifier = Modifier.fillMaxWidth().omegaGlassCard(16.dp).padding(14.dp)) {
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
        BrainToggleRow("Microphone Privacy Mute (Instant Kill)", s.micPrivacyMuted) { checked -> viewModel.updateSettings { it.copy(micPrivacyMuted = checked) } }
        Spacer(Modifier.height(8.dp))
        Text("All API keys and tokens are encrypted with Android Keystore AES-256-GCM. Screen-lock wake runs locally offline only.", color = OmegaColors.MutedSlate, fontSize = 11.sp)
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
private fun AboutSection() {
    Column(modifier = Modifier.fillMaxWidth().omegaGlassCard(16.dp).padding(14.dp)) {
        Text(CreatorIdentity.APP_NAME, color = OmegaColors.IceWhite, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        Text("Version: ${BuildConfig.VERSION_NAME} (Code ${BuildConfig.VERSION_CODE})", color = OmegaColors.NeonCyan, fontSize = 12.sp)
        Text("Developer: ${CreatorIdentity.CREATOR}", color = OmegaColors.IceWhite, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Text("Package: ${BuildConfig.APPLICATION_ID}", color = OmegaColors.MutedSlate, fontSize = 11.sp)
        Spacer(Modifier.height(8.dp))
        Text(
            "Creator Attribution: Developed by ${CreatorIdentity.CREATOR}. Underlying AI & voice models are provided by Google (Gemini), OpenAI (GPT), and offline neural voice packs.",
            color = OmegaColors.IceWhite.copy(alpha = 0.9f),
            fontSize = 12.sp
        )
        Spacer(Modifier.height(6.dp))
        Text(
            "Porcupine offline keyword spotting requires a valid AccessKey and Android keyword model. Android offline speech and Kotlin capture VAD replace the retired neural runtime.",
            color = OmegaColors.MutedSlate,
            fontSize = 11.sp
        )
    }
}

@Composable
private fun PorcupineSetupPanel() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var key by remember { mutableStateOf(runCatching { PorcupineWakeConfig.accessKey(context) }.getOrDefault("")) }
    var note by remember { mutableStateOf(if (PorcupineWakeConfig.configured(context)) "Configured — device test required" else "Access key and Android Hey JARVIS model required") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            note = withContext(Dispatchers.IO) {
                runCatching { PorcupineWakeConfig.importModel(context, uri) }
                    .fold({ "Model imported — restart wake service to test" }, { "Model import failed" })
            }
        }
    }
    Spacer(Modifier.height(12.dp))
    Text("Porcupine 4.0.2 • Local Wake", color = OmegaColors.IceWhite, fontWeight = FontWeight.Bold)
    OutlinedTextField(value = key, onValueChange = { key = it }, label = { Text("Picovoice Access Key") },
        singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(), colors = omegaTextFieldColors())
    OutlinedButton(colors = ButtonDefaults.outlinedButtonColors(contentColor = OmegaColors.NeonCyan), onClick = {
        note = runCatching { PorcupineWakeConfig.saveKey(context, key) }
            .fold({ "Key saved — restart wake service to test" }, { "Could not save key" })
    }) { Text("Save access key") }
    OutlinedButton(colors = ButtonDefaults.outlinedButtonColors(contentColor = OmegaColors.NeonCyan), onClick = { picker.launch(arrayOf("*/*")) }) { Text("Import Android Hey JARVIS .ppn") }
    Text(note, color = OmegaColors.MutedSlate, fontSize = 12.sp)
}
