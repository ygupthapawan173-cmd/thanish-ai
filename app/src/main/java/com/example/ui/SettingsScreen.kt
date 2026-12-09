package com.example.ui

import android.Manifest
import com.example.ui.components.MicPermissionCenter
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.IconButton
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Delete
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
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.example.ai.CodingProviderCatalog
import com.example.ai.CodingProviderPolicy
import com.example.data.CodingCredentialStatus
import com.example.data.CodingKeyStore
import kotlinx.coroutines.withContext
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.BuildConfig
import com.example.ai.CreatorIdentity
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
    SettingsSectionMeta(0, "API Connections", "Gemini + optional LLM Gateway free text", "api key gemini google search"),
    SettingsSectionMeta(1, "Voice & Language", "Tenglish (TE + EN) · natural voice", "voice offline wake lock telugu english tenglish live audio"),
    SettingsSectionMeta(2, "AI Model Management", "Free-only catalog discovery", "models discover health free paid"),
    SettingsSectionMeta(3, "Background Service", "Foreground microphone service & battery optimization", "battery background service ram"),
    SettingsSectionMeta(4, "System Permissions", "Microphone, Notifications, Camera, Contacts, Accessibility", "permissions mic notification camera accessibility"),
    SettingsSectionMeta(5, "Privacy & Data Shield", "Privacy, optional biometric lock & secure storage", "privacy security biometric keystore"),
    SettingsSectionMeta(6, "Autonomous Evolution Hub", "Signed updates · GitHub token · Self-Repair · Add Feature · Task status", "app update release sha256 apk evolution self coding repair feature adding upgrade github token task status"),
    SettingsSectionMeta(7, "About", "Version · Developer · Licenses", "about guptha version developer license"),
    SettingsSectionMeta(8, "JARVIS / FRIDAY & Background", "Offline dual wake · Gemini Live Telugu · screen lock", "wake friday jarvis yes boss listening online background telugu model"),
    SettingsSectionMeta(9, "Voice & Language", "Same voice settings · compatibility navigation", "offline english telugu voice preview"),
    SettingsSectionMeta(10, "Appearance", "Original liquid palette · rendering quality", "appearance rendering orb colors animation theme"),
    SettingsSectionMeta(11, "Engine Diagnostics", "Live System & Voice Diagnostics", "diagnostic xray error crash logs engine readiness http"),
    SettingsSectionMeta(12, "Export Configuration", "Export non-secret preferences", "backup export share config"),
    SettingsSectionMeta(13, "Market Headlines", "Opt-in daily public news alerts", "gold silver petrol diesel usd dollar market alerts")
)

@Composable
fun SettingsTabScreen(
    uiState: PanduUiState,
    viewModel: PanduViewModel
) {
    val page = uiState.settingsCategoryPage
    if (page == SettingsSearchPolicy.UPDATE_PAGE) {
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { viewModel.navigateBack() }) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back to Settings", tint = OmegaColors.NeonCyan)
                }
                Text("Autonomous Evolution Hub", color = OmegaColors.IceWhite, fontSize = 19.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f))
            }
            Box(Modifier.weight(1f).fillMaxWidth()) { VerifiedReleaseSection(uiState, viewModel) }
        }
        return
    }
    val dashboardScroll = androidx.compose.foundation.lazy.rememberLazyListState()
    val pageScroll = androidx.compose.runtime.key(page) { androidx.compose.foundation.lazy.rememberLazyListState() }

    LazyColumn(
        state = if (page < 0) dashboardScroll else pageScroll,
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (page in SETTINGS_SECTIONS.indices) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    IconButton(onClick = { viewModel.navigateBack() }) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back to previous screen", tint = OmegaColors.NeonCyan)
                    }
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
                Text("Settings", color = OmegaColors.IceWhite, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            }
            item {
                AssistantModeCard(uiState, viewModel)
            }
            item {
                val s = uiState.settings
                Column(Modifier.fillMaxWidth().omegaGlassCard(16.dp).padding(horizontal = 14.dp, vertical = 6.dp)) {
                    Text("QUICK CONTROLS", color = OmegaColors.NeonCyan, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                    BrainToggleRow("Gemini API", s.geminiEnabled) { enabled -> viewModel.setGeminiEnabled(enabled) }
                    BrainToggleRow("Smart AI Intelligence", s.webSearchGrounding && s.deepResearchEnabled) { enabled ->
                        viewModel.updateSettings { it.copy(webSearchGrounding = enabled, deepResearchEnabled = enabled) }
                    }
                    BrainToggleRow("Premium Voice", s.autoSpeak && s.useLiveSessionAudio) { enabled ->
                        viewModel.updateSettings { it.copy(autoSpeak = enabled, useLiveSessionAudio = enabled) }
                    }
                    BrainToggleRow("Keyless search: public excerpts (when no Gemini key)", s.zeroQuotaWebSearch) { enabled ->
                        viewModel.updateSettings { it.copy(zeroQuotaWebSearch = enabled) }
                    }
                    BrainToggleRow("Native Live Device Control", s.nativeLiveDeviceControl) { enabled ->
                        viewModel.updateSettings { it.copy(nativeLiveDeviceControl = enabled) }
                    }
                    var wakeConsent by rememberSaveable { mutableStateOf(false) }
                    BrainToggleRow("Hey JARVIS", s.wakeWordEnabled) { enabled ->
                        if (enabled && !s.onlineWakePriority) wakeConsent = true
                        else viewModel.toggleBackgroundWake(enabled)
                    }
                    if (wakeConsent) androidx.compose.material3.AlertDialog(
                        onDismissRequest = { wakeConsent = false },
                        title = { Text("Enable offline wake?") },
                        text = { Text("Allow JARVIS to listen for its wake phrase using your microphone while minimized. You can stop listening at any time.") },
                        confirmButton = { Button(onClick = {
                            wakeConsent = false
                            viewModel.updateSettings { it.copy(onlineWakePriority = true) }
                            viewModel.toggleBackgroundWake(true)
                        }) { Text("Allow") } },
                        dismissButton = { androidx.compose.material3.TextButton(onClick = { wakeConsent = false }) { Text("Cancel") } }
                    )
                    var lockedConsent by rememberSaveable { mutableStateOf(false) }
                    BrainToggleRow("Background & Lock-Screen Voice", s.lockedVoiceConversationEnabled && s.screenLockWakeEnabled) { enabled ->
                        if (enabled) lockedConsent = true
                        else viewModel.updateSettings { it.copy(lockedVoiceConversationEnabled = false, screenLockWakeEnabled = false) }
                    }
                    if (lockedConsent) androidx.compose.material3.AlertDialog(
                        onDismissRequest = { lockedConsent = false },
                        title = { Text("Allow voice while locked?") },
                        text = { Text("After a local wake, command audio may be sent to Gemini and replies may be heard aloud. Anyone nearby can trigger the wake phrase. The phone stays locked. Torch and media volume can be separately enabled in Background & Lock-Screen settings; other device actions still require unlock.") },
                        confirmButton = { Button(onClick = {
                            lockedConsent = false
                            viewModel.updateSettings { it.copy(lockedVoiceConversationEnabled = true, screenLockWakeEnabled = true, cloudAudioConsentGranted = true, onlineWakePriority = true) }
                            viewModel.toggleBackgroundWake(true)
                        }) { Text("Allow") } },
                        dismissButton = { androidx.compose.material3.TextButton(onClick = { lockedConsent = false }) { Text("Cancel") } }
                    )
                }
            }
            item { DailyTeluguReportSettings() }
            item { CompactSettingsRow("API Connections", Icons.Rounded.Memory) { viewModel.openSettingsPage(0) } }
            item { CompactSettingsRow("Device Control", Icons.Rounded.Tune) { viewModel.navigateTo(JarvisTab.CONTROL) } }
            item { CompactSettingsRow("Accessibility & Permissions", Icons.Rounded.Notifications) { viewModel.openSettingsPage(4) } }
            item { CompactSettingsRow("Voice & Language", Icons.Rounded.GraphicEq) { viewModel.openSettingsPage(1) } }
            item { CompactSettingsRow("Autonomous Evolution Hub", Icons.Rounded.Settings) { viewModel.openSettingsPage(SettingsSearchPolicy.UPDATE_PAGE) } }
            item { CompactSettingsRow("Privacy & Security", Icons.Rounded.Tune) { viewModel.openSettingsPage(5) } }
            item { CompactSettingsRow("Market Headlines", Icons.Rounded.Notifications) { viewModel.openSettingsPage(13) } }
            item { CompactSettingsRow("About", Icons.Rounded.Home) { viewModel.openSettingsPage(7) } }
            return@LazyColumn
        }

        // Stable page IDs preserve existing navigation deep links.
        when (page) {
            0 -> item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ApiSlotManagerSection(uiState, viewModel)
                    var advanced by rememberSaveable { mutableStateOf(false) }
                    androidx.compose.material3.TextButton(onClick = { advanced = !advanced }) { Text(if (advanced) "Hide coding providers" else "Coding providers") }
                    if (advanced) CodingNetworkSection()
                }
            }
            1 -> item { VoicePreferencesSection(uiState, viewModel) }
            2 -> item { ModelDiscoverySection(uiState, viewModel) }
            3 -> item { BackgroundBatterySection(uiState, viewModel) }
            4 -> item { MicPermissionCenter(uiState, viewModel) }
            5 -> item { PrivacySecuritySection(uiState, viewModel) }
            7 -> item { AboutSection() }
            8 -> item {
                WakeSettingsSection(uiState, viewModel)
                Spacer(Modifier.height(10.dp))
                BackgroundBatterySection(uiState, viewModel)
            }
            9 -> item { VoicePreferencesSection(uiState, viewModel) }
            11 -> item { LiveDiagnosticXRay(uiState, viewModel) }
            12 -> item { ExportConfigSection(uiState, viewModel) }
            13 -> item { MarketHeadlineSection(uiState.settings.webSearchGrounding) }
            10 -> item {
                Column(Modifier.fillMaxWidth().omegaGlassCard(16.dp).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Orb rendering", color = OmegaColors.IceWhite, fontWeight = FontWeight.Bold)
                    com.example.data.RenderQuality.entries.forEach { quality ->
                        FilterChip(selected = uiState.settings.renderQuality == quality, onClick = { viewModel.updateSettings { it.copy(renderQuality = quality) } }, label = { Text(quality.label) })
                    }
                }
            }
        }
        item { Spacer(Modifier.height(10.dp)) }
    }
}

@Composable
internal fun AssistantModeCard(uiState: PanduUiState, viewModel: PanduViewModel) {
    val settings = uiState.settings
    val persona = settings.activePersona
    val accent = Color(persona.hudPrimaryHex)
    Column(Modifier.fillMaxWidth().omegaGlassCard(20.dp, highlighted = true).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("ASSISTANT MODE", color = OmegaColors.MutedSlate, fontSize = 11.sp, letterSpacing = 1.sp)
        Text(persona.displayName, color = accent, fontSize = 23.sp, fontWeight = FontWeight.Bold)
        Text(persona.subtitle, color = OmegaColors.IceWhite, fontSize = 11.sp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            com.example.cognitive.AssistantSelection.entries.forEach { mode ->
                FilterChip(
                    selected = settings.assistantSelection == mode,
                    onClick = {
                        if (settings.assistantSelection != mode) viewModel.updateSettings { it.selectAssistant(mode) }
                    },
                    modifier = Modifier.weight(1f),
                    label = { Text(mode.name, fontSize = 11.sp, maxLines = 1) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = OmegaColors.SurfaceNavy,
                        selectedLabelColor = OmegaColors.IceWhite,
                        labelColor = OmegaColors.MutedSlate
                    )
                )
            }
        }
        Text(when (settings.assistantSelection) {
            com.example.cognitive.AssistantSelection.JARVIS -> "JARVIS • everyday assistance and device commands"
            com.example.cognitive.AssistantSelection.FRIDAY -> "FRIDAY • analytical assistance and configured Aoede voice"
            com.example.cognitive.AssistantSelection.AUTO -> "AUTO • FRIDAY for complex routed tasks, JARVIS for everyday commands"
        }, color = OmegaColors.MutedSlate, fontSize = 12.sp)
        Text("Voice selection: ${settings.geminiTtsVoice} • provider availability required. Mode saves automatically.",
            color = OmegaColors.MutedSlate, fontSize = 11.sp)
    }
}

@Composable
private fun MarketHeadlineSection(webEnabled: Boolean) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val scheduler = com.example.omega.MarketHeadlineScheduler
    var selected by remember { mutableStateOf(com.example.ai.FinancialPulseEngine.MarketTopic.entries.filter {
        scheduler.enabled(context, it) }.toSet()) }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    Column(Modifier.fillMaxWidth().omegaGlassCard(16.dp).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Daily market headlines", color = OmegaColors.IceWhite, fontWeight = FontWeight.Bold)
        Text("Optional Google News alerts for India, about once per day when online. Android may defer delivery. These are headlines, not verified live price or threshold alerts. Enable notifications in System Permissions. Turning web search off pauses retrieval.",
            color = OmegaColors.MutedSlate, fontSize = 12.sp)
        com.example.ai.FinancialPulseEngine.MarketTopic.entries.forEach { topic ->
            val active = topic in selected
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(topic.label, modifier = Modifier.weight(1f), color = OmegaColors.IceWhite)
                OutlinedButton(enabled = !busy && (active || webEnabled), onClick = {
                    busy = true
                    scope.launch {
                        try {
                            val ok = withContext(Dispatchers.IO) {
                                scheduler.setEnabled(context, topic, !active)
                            }
                            selected = com.example.ai.FinancialPulseEngine.MarketTopic.entries.filter {
                                scheduler.enabled(context, it) }.toSet()
                            note = if (ok) "Headline subscription updated." else "Not confirmed. Check notification permission and try again."
                        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                        catch (_: Exception) { note = "Subscription update failed." }
                        finally { busy = false }
                    }
                }) { Text(if (active) "ON" else "OFF") }
            }
        }
        if (note.isNotBlank()) Text(note, color = OmegaColors.MutedSlate, fontSize = 12.sp)
    }
}

@Composable
private fun CompactSettingsRow(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).omegaGlassCard(14.dp).cosmicClickable(onClick)
        .padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = OmegaColors.NeonCyan, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(12.dp))
        Text(label, color = OmegaColors.IceWhite, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        Text("›", color = OmegaColors.NeonBlue, fontSize = 18.sp)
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
    var showRawLogs by rememberSaveable { mutableStateOf(false) }
    var copyStatus by remember { mutableStateOf("") }
    var cacheStatus by remember { mutableStateOf("Cache not measured") }
    var cacheBusy by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            micLeaseBusy = com.example.voice.VoiceMic.lease.isBusy()
            kotlinx.coroutines.delay(1000)
        }
    }
    val wakeConfig = if (s.onlineWakePriority) "Offline Vosk configured; check live status" else "Local wake consent missing"
    fun yes(value: Boolean) = if (value) "Yes" else "No"
    Column(Modifier.fillMaxWidth().omegaGlassCard(18.dp).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("NEURAL TELEMETRY • Diagnostics", color = OmegaColors.NeonCyan, fontWeight = FontWeight.Bold, fontSize = 17.sp)
        val core by com.example.ai.MasterIntelligenceCore.snapshot.collectAsState()
        for (score in com.example.ai.OmegaSupremeOrchestrator.scoreboard(core)) {
            Text("${score.pillar.label} • ${score.healthy}/${score.total} healthy",
                color = OmegaColors.IceWhite, fontSize = 11.sp)
            androidx.compose.material3.LinearProgressIndicator(progress = { score.healthy.toFloat() / score.total.coerceAtLeast(1) },
                modifier = Modifier.fillMaxWidth(), color = OmegaColors.NeonCyan, trackColor = OmegaColors.SurfaceNavy)
        }
        val neural by com.example.omega.OfflineWakeSession.metrics.collectAsState()
        Text("Vosk final confidence: ${(neural.score * 100).toInt()}% · peak: ${(neural.peak * 100).toInt()}%", color = OmegaColors.IceWhite, fontSize = 12.sp)
        Text("PCM RMS: ${neural.rms} · inference: ${neural.inferenceMs}ms · hits: ${neural.hits} · model loads: ${neural.loads}", color = OmegaColors.MutedSlate, fontSize = 12.sp)
        Text(DiagnosticRedaction.clean("Wake: " + wakeConfig + " · " + uiState.bgServiceStatus), color = OmegaColors.IceWhite, fontSize = 12.sp)
        Text("Vosk PCM frames: ${neural.capturedFrames} · wake recorder active: ${neural.captureActive} · wake silenced: ${neural.androidSilenced}", color = OmegaColors.MutedSlate, fontSize = 12.sp)
        Text("Vosk wake: continuous local grammar recognition; no standby timeout", color = OmegaColors.MutedSlate, fontSize = 12.sp)
        Text("Mic lease: " + if (!uiState.micPermGranted || s.micPrivacyMuted) "Blocked" else if (micLeaseBusy || micBusy) "Busy" else "Free", color = OmegaColors.IceWhite, fontSize = 12.sp)
        Text("TTS activity: " + if (ttsBusy) "Busy" else "Idle", color = OmegaColors.IceWhite, fontSize = 12.sp)
        Text("TTS audio focus (last event): " + audioFocus, color = OmegaColors.IceWhite, fontSize = 12.sp)
        for (provider in listOf("Gemini TTS", "Gemini Live")) {
            Text(provider + ": " + (httpStatuses[provider]?.let { "HTTP " + it } ?: "No HTTP response recorded"), color = OmegaColors.MutedSlate, fontSize = 12.sp)
        }
        val live = uiState.liveDuplexState
        Text("Gemini Live: " + DiagnosticRedaction.clean(live.statusText + " · model: " + live.diagnosticModel + (live.error?.let { " · $it" } ?: "")), color = OmegaColors.IceWhite, fontSize = 12.sp)
        Text("Live command recorder active: " + live.captureActive + " · Android silenced: " + live.androidSilenced, color = OmegaColors.MutedSlate, fontSize = 12.sp)
        Text("STT: " + DiagnosticRedaction.clean(uiState.voiceDiagNote), color = OmegaColors.IceWhite, fontSize = 12.sp)
        Text("TTS: " + DiagnosticRedaction.clean(uiState.ttsStatusNote), color = OmegaColors.IceWhite, fontSize = 12.sp)
        Text("Local wake consent: " + yes(s.onlineWakePriority) + " · Cloud command consent: " + yes(s.cloudAudioConsentGranted), color = OmegaColors.MutedSlate, fontSize = 12.sp)
        Text("Mic: " + yes(uiState.micPermGranted) + " · Notifications: " + yes(uiState.notifPermGranted) +
            " · Accessibility: " + yes(uiState.accessibilityConnected) + " · Battery unrestricted: " + yes(uiState.batteryOptIgnored) +
            " · Lock wake: " + yes(s.screenLockWakeEnabled), color = OmegaColors.IceWhite, fontSize = 12.sp)
        Text("Overlay permission: " + yes(android.provider.Settings.canDrawOverlays(context)) + " (not required for wake notification)", color = OmegaColors.MutedSlate, fontSize = 12.sp)
        val latest = last
        BrainToggleRow("Show detailed error logs", showRawLogs) { showRawLogs = it }
        if (showRawLogs) {
        Text("Last exception", color = OmegaColors.NeonCyan, fontWeight = FontWeight.Bold)
        if (latest == null) Text("No captured exception", color = OmegaColors.MutedSlate, fontSize = 12.sp)
        else {
            Text(DiagnosticRedaction.clean(latest.timestamp + " · " + latest.threadName + "\n" + latest.summary), color = OmegaColors.IceWhite, fontSize = 12.sp)
            androidx.compose.foundation.text.selection.SelectionContainer {
                Text(DiagnosticRedaction.clean(latest.stackTrace), color = OmegaColors.MutedSlate, fontSize = 11.sp)
            }
        }
        Text("Provider & engine failure history (latest 64 events)", color = OmegaColors.NeonCyan, fontWeight = FontWeight.Bold)
        if (attempts.isEmpty()) Text("No recorded provider failures this session", color = OmegaColors.MutedSlate, fontSize = 12.sp)
        attempts.takeLast(16).forEach { e ->
            val time = java.text.DateFormat.getDateTimeInstance().format(java.util.Date(e.timestampMs))
            Text(DiagnosticRedaction.clean(time + " · " + e.provider + " · " + (e.httpStatus?.let { "HTTP " + it } ?: "No HTTP response") +
                "\nAttempt " + e.chainId.take(8) + " · " + e.message), color = OmegaColors.IceWhite, fontSize = 11.sp)
        }
        }
        val scope = rememberCoroutineScope()
        Text(cacheStatus, color = OmegaColors.MutedSlate, fontSize = 12.sp)
        OutlinedButton(enabled = !cacheBusy, onClick = {
            cacheBusy = true
            scope.launch {
                try {
                    cacheStatus = withContext(Dispatchers.IO) {
                        val installedRemoved = com.example.security.VerifiedApkUpdater.cleanupInstalledUpdates(context)
                        val result = com.example.autonomous.UpdateTransferPolicy.maintainCache(context.cacheDir)
                        val normalMiB = result.normalBytes / (1024.0 * 1024.0)
                        val updateMiB = result.protectedUpdateBytes / (1024.0 * 1024.0)
                        java.lang.String.format(java.util.Locale.ROOT,
                            "Normal: %.2f MiB · protected updates: %.2f MiB · removed: %d · %s",
                            normalMiB, updateMiB, result.removedFiles + installedRemoved,
                            if (!result.scanComplete) "scan incomplete" else if (result.withinIdleTarget) "within idle target" else "protected files retained")
                    }
                } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (e: Exception) {
                    CrashRecoveryHandler.reportEngineFailure("Cache maintenance", e)
                    cacheStatus = "Cache maintenance failed; see diagnostics"
                } finally { cacheBusy = false }
            }
        }, modifier = Modifier.fillMaxWidth()) { Text("Measure & safely clean cache") }
        OutlinedButton(onClick = {
            scope.launch {
                val logs = withContext(Dispatchers.IO) { CrashRecoveryHandler.readLogs(context) }
                val report = buildString {
                    append("JARVIS " + BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")\n")
                    append("Wake: " + uiState.bgServiceStatus + "\nSTT: " + uiState.voiceDiagNote + "\nTTS: " + uiState.ttsStatusNote + "\n")
                    append("Gemini Live: " + live.statusText + " · model: " + live.diagnosticModel + " · connected: " + live.isConnected + " · connecting: " + live.isConnecting + " · error: " + live.error.orEmpty() + "\n")
                    val wakeMetrics = com.example.omega.OfflineWakeSession.metrics.value
                    append("Vosk final confidence: " + wakeMetrics.score + " · peak: " + wakeMetrics.peak + "\n")
                    append("PCM RMS: " + wakeMetrics.rms + " · inference ms: " + wakeMetrics.inferenceMs + " · hits: " + wakeMetrics.hits + " · model loads: " + wakeMetrics.loads + "\n")
                    append("Vosk PCM frames: " + wakeMetrics.capturedFrames + " · last wake frame elapsed ms: " + wakeMetrics.lastFrameAtMs + " · wake recorder active: " + wakeMetrics.captureActive + " · wake silenced: " + wakeMetrics.androidSilenced + "\n")
                append("Live command recorder active: " + live.captureActive + " · Android silenced: " + live.androidSilenced + "\n")
                    append("Lock conversation consent: " + s.lockedVoiceConversationEnabled + " · cloud consent: " + s.cloudAudioConsentGranted + "\n")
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
    }
}

@Composable
private fun ApiSlotManagerSection(uiState: PanduUiState, viewModel: PanduViewModel) {
    val s = uiState.settings
    val slot = uiState.slots.firstOrNull { it.provider == SlotProvider.GEMINI }
    var keyDraft by remember(slot?.id, slot?.apiKey) { mutableStateOf(slot?.apiKey.orEmpty()) }
    var visible by remember { mutableStateOf(false) }
    var remove by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    LaunchedEffect(keyDraft, slot?.id, slot?.apiKey, remove) {
        val key = keyDraft.trim()
        if (remove || key.isBlank() || key == slot?.apiKey) return@LaunchedEffect
        if (!com.example.data.ApiSlotSelectionPolicy.validAutoSaveKey(key)) { status = "Enter a complete API key"; return@LaunchedEffect }
        delay(900L)
        val updated = (slot ?: com.example.data.ApiSlot(label = "Gemini", provider = SlotProvider.GEMINI, priority = 0)).copy(apiKey = key)
        status = if (viewModel.upsertSlot(updated, verifyConnection = false)) "Saved securely · not tested" else "Could not save API slot"
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.fillMaxWidth().omegaGlassCard(14.dp).padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Gemini", modifier = Modifier.weight(1f), color = OmegaColors.IceWhite, fontWeight = FontWeight.Bold)
                Text(slot?.status?.label ?: "Not configured", color = OmegaColors.NeonCyan, fontSize = 11.sp)
            }
            OutlinedTextField(value = keyDraft, onValueChange = { keyDraft = it.take(256); status = "" },
                label = { Text("API key · auto-save") }, singleLine = true, modifier = Modifier.fillMaxWidth(), colors = omegaTextFieldColors(),
                visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = { Row {
                    IconButton(onClick = { visible = !visible }) { Icon(if (visible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, contentDescription = if (visible) "Hide key" else "Show key") }
                    IconButton(onClick = { remove = true }, enabled = slot != null) { Icon(Icons.Rounded.Delete, contentDescription = "Remove key") }
                } })
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = { slot?.let { viewModel.testSlotConnection(it) } }, enabled = slot != null && slot.enabled && s.geminiEnabled && !slot.isCoolingDown() && !uiState.isTestingConnection && keyDraft.trim() == slot.apiKey) { Text("Test") }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (s.geminiEnabled && slot?.enabled == true) "ON" else "OFF", color = OmegaColors.MutedSlate, fontSize = 11.sp)
                    androidx.compose.material3.Switch(checked = s.geminiEnabled && slot?.enabled == true, enabled = slot != null,
                        onCheckedChange = { enabled -> slot?.let { viewModel.toggleSlot(it.id, enabled); viewModel.setGeminiEnabled(enabled) } },
                        colors = com.example.ui.theme.omegaSwitchColors())
                }
            }
            if (status.isNotBlank()) Text(status, color = OmegaColors.MutedSlate, fontSize = 11.sp)
        }
        LlmGatewaySlotSection(uiState, viewModel)
        uiState.diagnosticResult?.let { diag -> Text(DiagnosticRedaction.clean(diag.summary), color = if (diag.isSuccess) OmegaColors.EmeraldLive else OmegaColors.CrimsonErr, fontSize = 12.sp) }
    }
    if (remove) androidx.compose.material3.AlertDialog(onDismissRequest = { remove = false }, title = { Text("Remove API key?") },
        confirmButton = { Button(onClick = { slot?.let { if (!viewModel.deleteSlot(it.id)) status = "Could not remove key" }; keyDraft = ""; visible = false; remove = false }) { Text("Remove") } },
        dismissButton = { OutlinedButton(onClick = { remove = false }) { Text("Cancel") } })
}

@Composable
private fun LlmGatewaySlotSection(uiState: PanduUiState, viewModel: PanduViewModel) {
    val s = uiState.settings
    var key by remember(s.llmGatewayKey) { mutableStateOf(s.llmGatewayKey) }
    var visible by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var remove by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(key, busy, s.llmGatewayKey, remove) {
        val credential = key.trim()
        if (busy || remove || credential.isBlank() || credential == s.llmGatewayKey) return@LaunchedEffect
        if (!com.example.data.OmegaSettings.validGatewayKey(credential)) { status = "Enter a complete API key"; return@LaunchedEffect }
        delay(900L)
        runCatching { viewModel.updateSettings { it.copy(llmGatewayKey = credential, llmGatewayEnabled = it.llmGatewayEnabled || it.llmGatewayKey.isBlank()) } }
            .onSuccess { status = "Saved securely · not tested" }.onFailure { status = "Secure storage failed" }
    }
    Column(Modifier.fillMaxWidth().omegaGlassCard(14.dp).padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("LLM Gateway", modifier = Modifier.weight(1f), color = OmegaColors.IceWhite, fontWeight = FontWeight.Bold)
            Text(if (s.llmGatewayConfigured()) "Free-only · configured" else "Not enabled", color = OmegaColors.NeonCyan, fontSize = 11.sp)
        }
        OutlinedTextField(value = key, onValueChange = { key = it.take(512); status = "" }, label = { Text("API key · auto-save") },
            enabled = !busy, singleLine = true, visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
            colors = omegaTextFieldColors(), modifier = Modifier.fillMaxWidth(), trailingIcon = { Row {
                IconButton(onClick = { visible = !visible }) { Icon(if (visible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, contentDescription = if (visible) "Hide key" else "Show key") }
                IconButton(onClick = { remove = true }, enabled = !busy && s.llmGatewayKey.isNotBlank()) { Icon(Icons.Rounded.Delete, contentDescription = "Remove key") }
            } })
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = {
                busy = true
                scope.launch { try { status = viewModel.testLlmGateway() } finally { busy = false } }
            }, enabled = !busy && key.trim() == s.llmGatewayKey && s.llmGatewayConfigured()) { Text("Test") }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (s.llmGatewayEnabled) "ON" else "OFF", color = OmegaColors.MutedSlate, fontSize = 11.sp)
                CosmicSwitch(s.llmGatewayEnabled) { enabled ->
                    if (!enabled || com.example.data.OmegaSettings.validGatewayKey(s.llmGatewayKey)) runCatching { viewModel.updateSettings { it.copy(llmGatewayEnabled = enabled) } }
                        .onFailure { status = "Could not update slot" }
                    else status = "Save a valid key first"
                }
            }
        }
        if (status.isNotBlank()) Text(status, color = OmegaColors.MutedSlate, fontSize = 11.sp)
    }
    if (remove) androidx.compose.material3.AlertDialog(onDismissRequest = { remove = false }, title = { Text("Remove API key?") },
        confirmButton = { Button(onClick = {
            runCatching { viewModel.updateSettings { it.copy(llmGatewayKey = "", llmGatewayEnabled = false) } }
                .onSuccess { key = ""; visible = false; status = "Removed" }.onFailure { status = "Could not remove key" }
            remove = false
        }) { Text("Remove") } }, dismissButton = { OutlinedButton(onClick = { remove = false }) { Text("Cancel") } })
}

@Composable
private fun CodingNetworkSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { CodingKeyStore(context.applicationContext) }
    val credentials by store.credentials.collectAsState()
    val keyedProviders = CodingProviderCatalog.keySlots
    val configured = credentials.count { it.apiKey.isNotBlank() }
    val verified = credentials.count { it.enabled && it.apiKey.isNotBlank() && it.status == CodingCredentialStatus.VERIFIED }
    Column(Modifier.fillMaxWidth().omegaGlassCard(16.dp).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("FREE CODING NETWORK", color = OmegaColors.NeonCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        Text("Shared by JARVIS and FRIDAY", color = OmegaColors.IceWhite, fontWeight = FontWeight.Bold)
        Text("$configured/" + keyedProviders.size + " local credentials stored · $verified enabled catalog connections verified",
            color = OmegaColors.MutedSlate, fontSize = 12.sp)
        Text("Catalog verification is not an inference test or GitHub runner verification.", color = OmegaColors.MutedSlate, fontSize = 11.sp)
        keyedProviders.forEach { provider ->
            androidx.compose.runtime.key(provider.slug) {
                val saved = credentials.firstOrNull { it.provider.slug == provider.slug }
                var draft by remember(provider.slug) { mutableStateOf("") }
                var revealed by remember(provider.slug) { mutableStateOf(false) }
                var message by remember(provider.slug) { mutableStateOf("") }
                var testing by remember(provider.slug) { mutableStateOf(false) }
                var freeModel by remember(provider.slug) { mutableStateOf("") }
                LaunchedEffect(draft, provider.slug) {
                    if (draft.isNotBlank() && CodingProviderPolicy.validateKey(draft) == null) {
                        delay(700)
                        store.saveKey(provider.slug, draft)
                            .onSuccess { draft = ""; message = "Saved securely" }
                            .onFailure { message = it.message ?: "Could not save key" }
                    }
                }
                Column(Modifier.fillMaxWidth().omegaGlassCard(14.dp).padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(provider.name, color = OmegaColors.IceWhite, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        Text(
                            when {
                                saved != null && !saved.enabled -> "Disabled"
                                saved == null || saved.apiKey.isBlank() -> if (provider.keyless) "Key optional" else "Not configured"
                                else -> saved.status.label
                            },
                            color = if (saved?.enabled == true && saved.apiKey.isNotBlank() && saved.status == CodingCredentialStatus.VERIFIED)
                                OmegaColors.EmeraldLive else OmegaColors.MutedSlate,
                            fontSize = 11.sp
                        )
                    }
                    if (saved != null && saved.apiKey.isNotBlank()) {
                        Text(if (revealed) saved.apiKey else saved.maskedKey(), color = OmegaColors.MutedSlate, fontSize = 12.sp)
                        if (saved.lastHttpCode in 100..599 || saved.lastLatencyMs > 0L) {
                            Text("Last catalog result: " + (saved.lastHttpCode.takeIf { it in 100..599 }?.let { "HTTP $it" } ?: "Unknown") +
                                " · " + (saved.lastLatencyMs.takeIf { it > 0L }?.let { "$it ms" } ?: "Latency unknown"),
                                color = OmegaColors.MutedSlate, fontSize = 11.sp)
                            if (saved.lastDetail.isNotBlank()) Text(DiagnosticRedaction.clean(saved.lastDetail), color = OmegaColors.MutedSlate, fontSize = 11.sp)
                        }
                    }
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it.take(512); message = "" },
                        label = { Text(when {
                            saved != null && saved.apiKey.isNotBlank() -> "New key (blank keeps current)"
                            provider.keyless -> "Optional API key · auto-saves"
                            else -> "API key · auto-saves"
                        }) },
                        singleLine = true,
                        visualTransformation = if (revealed) VisualTransformation.None else PasswordVisualTransformation(),
                        colors = omegaTextFieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (CodingProviderPolicy.validateKey(draft) != null && draft.isNotBlank()) {
                        Text(CodingProviderPolicy.validateKey(draft).orEmpty(), color = OmegaColors.CrimsonErr, fontSize = 11.sp)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(onClick = { revealed = !revealed }, modifier = Modifier.weight(1f)) {
                            Text(if (revealed) "Hide" else "Show")
                        }
                        if (saved != null) {
                            OutlinedButton(onClick = {
                                draft = ""
                                runCatching { store.removeKey(provider.slug) }
                                    .onSuccess { revealed = false; message = "Removed" }
                                    .onFailure { message = "Could not remove key securely" }
                            }, modifier = Modifier.weight(1f)) {
                                Text("Remove")
                            }
                        }
                    }
                    if (saved != null && saved.apiKey.isNotBlank()) {
                        BrainToggleRow("Enabled", saved.enabled) { enabled ->
                            runCatching { store.setEnabled(provider.slug, enabled) }
                                .onFailure { message = "Could not save provider setting" }
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            testing = true
                            scope.launch {
                                try { message = store.testConnection(provider.slug) }
                                catch (e: kotlinx.coroutines.CancellationException) { throw e }
                                catch (_: Exception) { message = "Connection test unavailable" }
                                finally { testing = false }
                            }
                        },
                        enabled = !testing && draft.isBlank() && saved?.enabled != false &&
                            (provider.keyless || !saved?.apiKey.isNullOrBlank()),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(if (testing) "Testing…" else "Test Connection (catalog)") }
                    OutlinedTextField(value = freeModel, onValueChange = { freeModel = it.take(160) },
                        label = { Text("Exact confirmed-free model ID (optional)") }, singleLine = true,
                        enabled = !testing, colors = omegaTextFieldColors(), modifier = Modifier.fillMaxWidth())
                    Text("Only enter a model you have confirmed is free on this provider account. Blank uses documented free suffixes only.",
                        color = OmegaColors.MutedSlate, fontSize = 10.sp)
                    OutlinedButton(onClick = {
                        testing = true
                        scope.launch {
                            try { message = store.testCodingResponse(provider.slug, freeModel) }
                            catch (e: kotlinx.coroutines.CancellationException) { throw e }
                            catch (_: Exception) { message = "Phone coding test unavailable" }
                            finally { testing = false }
                        }
                    }, enabled = !testing && draft.isBlank() && saved?.enabled != false &&
                        (provider.keyless || !saved?.apiKey.isNullOrBlank()), modifier = Modifier.fillMaxWidth()) {
                        Text("Test Coding Response (phone)")
                    }
                    if (provider.keyless) Text("Anonymous access remains supported; a key is optional. Cloud coding uses the separate KILO_API_KEY repository secret.", color = OmegaColors.MutedSlate, fontSize = 11.sp)
                    if (message.isNotBlank()) Text(message, color = OmegaColors.MutedSlate, fontSize = 11.sp)
                }
            }
        }
        Text(
            "Phone coding diagnostics and GitHub runner credentials are separate; CI uses offline regression tests.",
            color = OmegaColors.MutedSlate, fontSize = 11.sp
        )
        Text("Local keys are Keystore-encrypted and never logged. Cloud coding uses repository Actions secrets; local keys are not uploaded. Only proven-free models are eligible; paid fallback is disabled.",
            color = OmegaColors.MutedSlate, fontSize = 11.sp)
    }
}

@Composable
internal fun VoicePreferencesSection(uiState: PanduUiState, viewModel: PanduViewModel) {
    val s = uiState.settings
    val context = LocalContext.current
    var inputNotice by remember { mutableStateOf("") }
    Column(Modifier.fillMaxWidth().omegaGlassCard(16.dp).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("VOICE STUDIO", color = OmegaColors.NeonCyan, fontWeight = FontWeight.Bold)
        OutlinedButton(onClick = {
            if (!backupOwnerVisible(context)) inputNotice = "Open and unlock JARVIS first."
            else inputNotice = runCatching {
                val manager = context.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                if (manager == null) "Keyboard picker unavailable." else {
                    manager.showInputMethodPicker()
                    "System keyboard picker requested; selection not verified."
                }
            }.getOrDefault("Keyboard picker unavailable.")
        }, modifier = Modifier.fillMaxWidth()) { Text("CHOOSE SYSTEM KEYBOARD") }
        if (inputNotice.isNotBlank()) Text(inputNotice, color = OmegaColors.MutedSlate, fontSize = 11.sp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            com.example.cognitive.AssistantSelection.entries.forEach { mode ->
                FilterChip(selected = s.assistantSelection == mode, onClick = { viewModel.updateSettings { it.selectAssistant(mode) } },
                    modifier = Modifier.weight(1f), label = { Text(mode.name, fontSize = 11.sp, maxLines = 1) })
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf("auto" to "TE+EN", "te-IN" to "Telugu", "en-IN" to "English").forEach { (tag, label) ->
                FilterChip(selected = s.languageTag == tag, onClick = { viewModel.updateSettings { it.copy(languageTag = tag) } },
                    modifier = Modifier.weight(1f), label = { Text(label, fontSize = 11.sp, maxLines = 1) })
            }
        }
        Text("Voice speed • " + String.format(java.util.Locale.ROOT, "%.1fx", s.voicePlaybackSpeed), color = OmegaColors.IceWhite, fontSize = 12.sp)
        var speed by remember(s.voicePlaybackSpeed) { mutableStateOf(s.voicePlaybackSpeed) }
        Slider(value = speed, onValueChange = { speed = it }, valueRange = 0.8f..1.2f,
            onValueChangeFinished = { viewModel.updateSettings { it.copy(voicePlaybackSpeed = speed) } })
        OfflineHdVoiceSettings(uiState, viewModel)
    }
}

@Composable
internal fun WakeSettingsSection(uiState: PanduUiState, viewModel: PanduViewModel) {
    val s = uiState.settings
    Column(Modifier.fillMaxWidth().omegaGlassCard(16.dp).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Offline Hey JARVIS uses local audio inference while enabled, including while minimized and (if allowed below) locked. Audio is not sent to a provider until online command recognition starts. Stop or mute any time.", color = OmegaColors.MutedSlate, fontSize = 12.sp)
        BrainToggleRow("Allow cloud audio", s.cloudAudioConsentGranted) { checked -> viewModel.updateSettings { it.copy(cloudAudioConsentGranted = checked) } }
        BrainToggleRow("Consent to local wake microphone", s.onlineWakePriority) { checked -> viewModel.updateSettings { it.copy(onlineWakePriority = checked) } }
        BrainToggleRow("Hey JARVIS / Hey FRIDAY offline listening", s.wakeWordEnabled) { viewModel.toggleBackgroundWake(it) }
        BrainToggleRow("Screen-lock wake", s.screenLockWakeEnabled) { checked ->
            viewModel.updateSettings { it.copy(screenLockWakeEnabled = checked, lockedVoiceConversationEnabled = checked && it.lockedVoiceConversationEnabled) }
        }
        var lockConsentDialog by rememberSaveable { mutableStateOf(false) }
        BrainToggleRow("Voice conversation while locked", s.lockedVoiceConversationEnabled) { checked ->
            if (checked) lockConsentDialog = true
            else viewModel.updateSettings { it.copy(lockedVoiceConversationEnabled = false) }
        }
        Text("Optional: after a local wake, send command audio to Gemini and speak public answers while locked. Private data and app actions still require unlock.",
            color = OmegaColors.MutedSlate, fontSize = 11.sp)
        if (lockConsentDialog) androidx.compose.material3.AlertDialog(
            onDismissRequest = { lockConsentDialog = false },
            title = { Text("Allow voice while locked?") },
            text = { Text("Anyone near this phone can trigger Hey JARVIS. After wake, your question is sent to Gemini and the answer may be heard aloud. This does not unlock the phone. Requires local wake and cloud audio consent. You can turn it off at any time.") },
            confirmButton = { Button(onClick = {
                viewModel.updateSettings { it.copy(lockedVoiceConversationEnabled = true, screenLockWakeEnabled = true) }
                lockConsentDialog = false
            }) { Text("Allow") } },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { lockConsentDialog = false }) { Text("Cancel") } }
        )
        var hardwareConsent by rememberSaveable { mutableStateOf(false) }
        BrainToggleRow("Locked torch & media volume", s.lockedHardwareControlsEnabled) { checked ->
            if (!checked) viewModel.updateSettings { it.copy(lockedHardwareControlsEnabled = false) }
            else hardwareConsent = true
        }
        Text("Optional: enable only after granting locked voice consent. Anyone nearby can use these two hardware controls. No app launch, messages or private reads while locked.", color = OmegaColors.MutedSlate, fontSize = 11.sp)
        if (hardwareConsent) androidx.compose.material3.AlertDialog(
            onDismissRequest = { hardwareConsent = false },
            title = { Text("Allow locked hardware controls?") },
            text = { Text("Anyone who triggers the wake phrase may switch the flashlight or change media volume. Android permissions and biometric safety settings still apply. Enable locked voice conversation first.") },
            confirmButton = { Button(enabled = s.lockedVoiceConversationEnabled && s.screenLockWakeEnabled, onClick = {
                viewModel.updateSettings { it.copy(lockedHardwareControlsEnabled = it.lockedVoiceConversationEnabled && it.screenLockWakeEnabled) }
                hardwareConsent = false
            }) { Text("Allow") } },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { hardwareConsent = false }) { Text("Cancel") } }
        )
        Text(uiState.bgServiceStatus, color = OmegaColors.MutedSlate, fontSize = 11.sp)
        OutlinedButton(colors = ButtonDefaults.outlinedButtonColors(contentColor = OmegaColors.NeonCyan), onClick = { viewModel.testYesBossAck() },
            enabled = !uiState.isPreparingAck, modifier = Modifier.fillMaxWidth()) { Text(if (uiState.isPreparingAck) "Preparing voice…" else "Test Yes Boss") }
        uiState.voiceTestStatus?.let { Text(it, color = OmegaColors.MutedSlate, fontSize = 11.sp) }
        Text("Wake requires microphone and notification permissions. Online commands need internet, a configured speech provider and cloud consent. Vosk offline wake model.", color = OmegaColors.MutedSlate, fontSize = 12.sp)
    }
}

@Composable
private fun ModelDiscoverySection(uiState: PanduUiState, viewModel: PanduViewModel) {
    var showQuotaDetails by rememberSaveable { mutableStateOf(false) }
    val budgetDiagnostics by com.example.data.ApiQuotaTracker.modelBudgetDiagnostics.collectAsState()
    LaunchedEffect(Unit) {
        while (true) {
            com.example.data.ApiQuotaTracker.refreshModelBudgetDiagnostics()
            kotlinx.coroutines.delay(5_000L)
        }
    }
    Column(modifier = Modifier.fillMaxWidth().omegaGlassCard(16.dp).padding(14.dp)) {
        Text("Free models only", color = OmegaColors.IceWhite, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        Button(
            onClick = { viewModel.discoverAllModels() },
            colors = ButtonDefaults.buttonColors(containerColor = OmegaColors.NeonBlue),
            modifier = Modifier.fillMaxWidth()
        ) { Text("Discover Gemini Models Now") }
        Spacer(Modifier.height(8.dp))
        Text("Discovered Gemini models: ${uiState.discoveredGeminiModels.size}", color = OmegaColors.MutedSlate, fontSize = 11.sp)
        BrainToggleRow("Show model & quota details", showQuotaDetails) { showQuotaDetails = it }
        if (showQuotaDetails) {
        Text(uiState.discoveredGeminiModels.take(6).joinToString(), color = OmegaColors.MutedSlate, fontSize = 11.sp)
        Spacer(Modifier.height(4.dp))
        Spacer(Modifier.height(8.dp))
        Text(budgetDiagnostics, color = OmegaColors.MutedSlate, fontSize = 11.sp)
        val eligible = uiState.discoveredGeminiModels.filter { com.example.ai.GeminiModelSelectionPolicy.isFreeTextModel(it) &&
            com.example.ai.GeminiModelSelectionPolicy.runtimeEligible(it) }.distinct().take(6)
        for (model in eligible) {
            val pressure = com.example.ai.GeminiModelSelectionPolicy.requestBudget.quotaPressure(model).coerceIn(0.0, 1.0)
            Text("${model} · ${(pressure * 100).toInt()}% local quota pressure", color = OmegaColors.IceWhite, fontSize = 11.sp)
            androidx.compose.material3.LinearProgressIndicator(progress = { pressure.toFloat() },
                modifier = Modifier.fillMaxWidth(), color = if (pressure >= 0.9) OmegaColors.AmberWarn else OmegaColors.NeonCyan,
                trackColor = OmegaColors.SurfaceNavy)
            Spacer(Modifier.height(5.dp))
        }
        Text("Local estimates; provider billing and availability may differ.", color = OmegaColors.MutedSlate, fontSize = 10.sp)
        }
    }
}

@Composable
private fun BackgroundBatterySection(uiState: PanduUiState, viewModel: PanduViewModel) {
    Column(modifier = Modifier.fillMaxWidth().omegaGlassCard(16.dp).padding(14.dp)) {
        Text("Service Status: ${uiState.bgServiceStatus}", color = OmegaColors.NeonCyan, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Text("Battery Optimization Ignored: ${if (uiState.batteryOptIgnored) "Yes" else "No (Recommended ON)"}", color = OmegaColors.IceWhite, fontSize = 12.sp)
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
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var advanced by rememberSaveable { mutableStateOf(false) }
    var showVault by remember { mutableStateOf(false) }
    if (showVault) PrivateVaultDialog { showVault = false }
    Column(Modifier.fillMaxWidth().omegaGlassCard(16.dp).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("PRIVACY CENTER", color = OmegaColors.NeonCyan, fontWeight = FontWeight.Bold)
        Text("API keys & tokens • On-device encrypted", color = OmegaColors.EmeraldLive, fontSize = 12.sp)
        Text("Diagnostic redaction • Always on", color = OmegaColors.IceWhite, fontSize = 12.sp)
        Text("Persistent assistant memory • Not enabled", color = OmegaColors.MutedSlate, fontSize = 12.sp)
        val hardwareAborts by com.example.control.AgentHudBus.hardwareAbortCount.collectAsState()
        Text("Hardware abort presses delivered this process: $hardwareAborts", color = OmegaColors.MutedSlate, fontSize = 12.sp)
        OutlinedButton(onClick = {
            if (com.example.control.AgentHudBus.isAppInForeground.value &&
                runCatching { context.getSystemService(android.app.KeyguardManager::class.java)?.isDeviceLocked == false }.getOrDefault(false)) {
                com.example.control.AgentHudBus.triggerAbort()
                status = "Stop requested for active assistant actions; completed actions are not undone."
            }
        }, modifier = Modifier.fillMaxWidth()) { Text("STOP ACTIVE ASSISTANT ACTIONS") }
        OutlinedButton(onClick = {
            status = if (backupOwnerVisible(context))
                com.example.ai.LocalCommandRouter.workflowReport(com.example.ai.LocalCommandRouter.recentWorkflowReceipts(), false)
            else "Open and unlock JARVIS to view workflow outcomes."
        }, modifier = Modifier.fillMaxWidth()) { Text("RECENT WORKFLOW OUTCOMES") }
        Button(enabled = !busy, onClick = {
            busy = true
            viewModel.clearSessionContext()
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        com.example.autonomous.UpdateTransferPolicy.maintainCache(context.cacheDir)
                        CrashRecoveryHandler.clearLogs(context)
                    }
                    status = "Safe cache maintenance and log cleanup complete"
                } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (_: Exception) { status = "Cleanup incomplete" }
                finally { busy = false }
            }
        }, modifier = Modifier.fillMaxWidth()) { Text(if (busy) "CLEARING…" else "CLEAR CACHES & LOGS") }
        if (status.isNotBlank()) Text(status, color = OmegaColors.MutedSlate, fontSize = 11.sp)
        androidx.compose.material3.TextButton(onClick = { advanced = !advanced }) { Text(if (advanced) "Hide security controls" else "Security controls") }
        if (advanced) {
            BrainToggleRow("Microphone privacy mute", s.micPrivacyMuted) { checked -> viewModel.updateSettings { it.copy(micPrivacyMuted = checked) } }
            BrainToggleRow("Private priority alerts", s.privatePriorityAlerts) { checked -> viewModel.updateSettings { it.copy(privatePriorityAlerts = checked) } }
            BrainToggleRow("Silent execution", s.silentExecution) { checked -> viewModel.updateSettings { it.copy(silentExecution = checked) } }
            BrainToggleRow("Biometric safety lock", s.biometricSafetyLock) { checked -> viewModel.updateSettings { it.copy(biometricSafetyLock = checked) } }
            val monitor = com.example.control.PhishingNotificationMonitor
            var phishing by remember { mutableStateOf(monitor.enabled(context)) }
            BrainToggleRow("Local phishing warnings", phishing) { checked ->
                scope.launch { withContext(Dispatchers.IO) { monitor.setEnabled(context.applicationContext, checked) }; phishing = monitor.enabled(context) }
            }
            OutlinedButton(onClick = { showVault = true }, modifier = Modifier.fillMaxWidth()) { Text("Private Note Vault") }
        }
    }
}

@Composable
private fun PrivateVaultDialog(onClose: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    val vault = com.example.security.PrivateNoteVault
    var started by remember { mutableStateOf(-1L) }
    var note by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var generation by remember { mutableStateOf(0) }
    var revealed by remember { mutableStateOf(false) }
    var referenceQuery by remember { mutableStateOf("") }
    fun lock() { started = -1L; note = ""; revealed = false; referenceQuery = ""; generation++ }
    fun authorized(): Boolean = vault.sessionValid(started, android.os.SystemClock.elapsedRealtime(),
        lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED), vault.deviceUnlocked(context))
    androidx.compose.runtime.DisposableEffect(lifecycle) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_PAUSE || event == androidx.lifecycle.Lifecycle.Event.ON_STOP) lock()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); lock() }
    }
    LaunchedEffect(started) {
        if (started >= 0L) {
            while (authorized()) kotlinx.coroutines.delay(250)
            lock()
        }
    }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { lock(); onClose() },
        properties = androidx.compose.ui.window.DialogProperties(
            securePolicy = androidx.compose.ui.window.SecureFlagPolicy.SecureOn),
        title = { Text("Private Note Vault") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Encrypted local note. Biometric access, 30-second session, auto-lock on pause. Not a cryptocurrency wallet or recovery-phrase manager.", fontSize = 12.sp)
                if (started < 0L) {
                    OutlinedButton(enabled = !busy, onClick = {
                        busy = true
                        scope.launch {
                            try {
                                val now = android.os.SystemClock.elapsedRealtime()
                                if (vault.remainingLockMs(now) > 0L) {
                                    status = "Temporarily locked after unsuccessful authentication requests. Try again later."
                                    return@launch
                                }
                                val ok = com.example.control.BiometricSafetyGate.authenticateAwait(context,
                                    "Unlock Private Note", "Verify your identity")
                                val verified = vault.recordAuthentication(ok, android.os.SystemClock.elapsedRealtime())
                                if (!verified || !vault.deviceUnlocked(context) ||
                                    !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
                                    status = "Authentication not confirmed. No private note displayed."
                                    return@launch
                                }
                                started = android.os.SystemClock.elapsedRealtime()
                                val epoch = generation
                                val value = withContext(Dispatchers.IO) { vault.read(context.applicationContext) { authorized() } }
                                if (epoch == generation && authorized()) { note = value; status = "" }
                                else lock()
                            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                            catch (_: Exception) { lock(); status = "Vault unavailable. No note displayed." }
                            finally { busy = false }
                        }
                    }) { Text("Unlock with biometrics") }
                } else {
                    OutlinedTextField(value = note, onValueChange = { note = it.take(4000) },
                        enabled = !busy, label = { Text("Private note") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                            keyboardType = androidx.compose.ui.text.input.KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth())
                    OutlinedButton(enabled = !busy, onClick = { revealed = !revealed }) {
                        Text(if (revealed) "Hide note" else "Reveal note")
                    }
                    if (revealed && authorized()) {
                        Text(note, fontSize = 12.sp)
                        OutlinedTextField(value = referenceQuery, onValueChange = { referenceQuery = it.take(160) },
                            label = { Text("Find words in this local note or code") }, singleLine = true,
                            enabled = !busy, modifier = Modifier.fillMaxWidth())
                        if (referenceQuery.isNotBlank()) {
                            val matches = vault.findReferenceLines(note, referenceQuery)
                            Text(if (matches.isEmpty()) "No matching lines." else matches.joinToString("\n"),
                                fontSize = 12.sp)
                        }
                    }
                    OutlinedButton(enabled = !busy, onClick = {
                        val value = note
                        busy = true
                        scope.launch {
                            try {
                                val ok = withContext(Dispatchers.IO) { vault.save(context.applicationContext, value) { authorized() } }
                                status = if (ok) "Encrypted note saved." else "Save not confirmed."
                            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                            catch (_: Exception) { status = "Save not confirmed." }
                            finally { lock(); busy = false }
                        }
                    }) { Text("Save & lock (empty clears)") }
                }
                if (status.isNotBlank()) Text(status, fontSize = 12.sp)
            }
        },
        confirmButton = { androidx.compose.material3.TextButton(onClick = { lock(); onClose() }) { Text("Close") } }
    )
}

@Composable
private fun VerifiedReleaseSection(uiState: PanduUiState, viewModel: PanduViewModel) {
    val receipt by viewModel.codingTaskReceipts.collectAsState(initial = null)
    var autoOpenVerifiedInstaller by remember { mutableStateOf(false) }
    LaunchedEffect(autoOpenVerifiedInstaller, uiState.availableRelease, uiState.isCheckingUpdate) {
        if (autoOpenVerifiedInstaller && uiState.availableRelease != null && !uiState.isCheckingUpdate) {
            autoOpenVerifiedInstaller = false
            viewModel.downloadVerifyAndInstall()
        }
    }
    var notice by remember { mutableStateOf("") }
    var token by remember(uiState.settings.evolutionActionsToken) { mutableStateOf(uiState.settings.evolutionActionsToken) }
    var visible by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(token, uiState.settings.evolutionActionsToken) {
        val entered = token.trim()
        if (entered == uiState.settings.evolutionActionsToken || !com.example.data.OmegaSettings.validEvolutionToken(entered)) return@LaunchedEffect
        delay(600L)
        runCatching { viewModel.updateSettings { it.copy(evolutionActionsToken = entered) } }
            .onSuccess { notice = "Token saved securely" }.onFailure { notice = "Token save failed" }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.fillMaxWidth().omegaGlassCard(16.dp).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("JARVIS " + BuildConfig.VERSION_NAME + " • " + BuildConfig.VERSION_CODE, color = OmegaColors.NeonCyan, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Button(onClick = { if (uiState.availableRelease != null) viewModel.downloadVerifyAndInstall() else viewModel.checkSignedUpdates() },
                enabled = !uiState.isCheckingUpdate, modifier = Modifier.fillMaxWidth()) {
                Text(if (uiState.isCheckingUpdate) "VERIFYING…" else if (uiState.availableRelease != null) "INSTALL SIGNED UPDATE" else "CHECK FOR UPDATE")
            }
            BrainToggleRow("Auto-download & open verified update (once)", autoOpenVerifiedInstaller) { autoOpenVerifiedInstaller = it }
            Text("Android installer confirmation required.", color = OmegaColors.MutedSlate, fontSize = 11.sp)
            uiState.updateStatusMessage?.let { Text(DiagnosticRedaction.clean(it), color = OmegaColors.MutedSlate, fontSize = 11.sp) }
        }
        Column(Modifier.fillMaxWidth().omegaGlassCard(16.dp).padding(12.dp)) {
            OutlinedTextField(value = token, onValueChange = { token = it.take(512) }, label = { Text("GitHub Actions token · auto-save") }, singleLine = true,
                visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                colors = omegaTextFieldColors(), modifier = Modifier.fillMaxWidth(), trailingIcon = { Row {
                    IconButton(onClick = { visible = !visible }) { Icon(if (visible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, contentDescription = if (visible) "Hide token" else "Show token") }
                    IconButton(onClick = {
                        runCatching { viewModel.updateSettings { it.copy(evolutionActionsToken = "") } }.onSuccess { token = ""; visible = false; notice = "Token removed" }.onFailure { notice = "Token removal failed" }
                    }) { Icon(Icons.Rounded.Delete, contentDescription = "Remove token") }
                } })
            Text("Repository-scoped Actions access · encrypted", color = OmegaColors.MutedSlate, fontSize = 10.sp)
            Text("Voice or chat: Self-Upgrade · Self-Repair · Add feature: followed by the requirement.", color = OmegaColors.MutedSlate, fontSize = 11.sp)
        }
        Column(Modifier.fillMaxWidth().omegaGlassCard(12.dp).padding(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("TASK STATUS", color = OmegaColors.NeonCyan, fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.weight(1f))
                androidx.compose.material3.TextButton(enabled = !busy, onClick = {
                    busy = true
                    scope.launch { try { notice = viewModel.refreshCodingTask(uiState.settings.evolutionActionsToken) } finally { busy = false } }
                }) { Text("Refresh") }
            }
            Text(codingPhaseText(receipt), color = OmegaColors.IceWhite, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text("Last recorded phase · refresh for current GitHub evidence", color = OmegaColors.MutedSlate, fontSize = 10.sp)
            Text(viewModel.trackedCodingTaskSummary(), color = OmegaColors.MutedSlate, fontSize = 11.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
            if (notice.isNotBlank()) Text(DiagnosticRedaction.clean(notice), color = OmegaColors.MutedSlate, fontSize = 11.sp)
        }
    }
}

/** Display only bounded, sanitized document metadata; never read the document body. */
internal fun selectedFileSummary(name: String?, bytes: Long?, mime: String?): String {
    fun safe(value: String?, limit: Int): String =
        value?.filterNot { it.isISOControl() || it in '\u202A'..'\u202E' || it in '\u2066'..'\u2069' }
            ?.take(limit)?.takeIf { it.isNotBlank() } ?: "Unknown"
    val size = bytes?.takeIf { it >= 0L }?.let { "$it bytes" } ?: "Unknown"
    return "Selected file: ${safe(name, 120)} · Size: $size · Type: ${safe(mime, 80)}. Provider metadata only; file contents not read."
}

private fun backupOwnerVisible(context: android.content.Context): Boolean =
    com.example.control.AgentHudBus.isAppInForeground.value && runCatching {
        context.getSystemService(android.app.KeyguardManager::class.java)?.isDeviceLocked == false &&
            context.getSystemService(android.os.PowerManager::class.java)?.isInteractive == true
    }.getOrDefault(false)

@Composable
private fun ExportConfigSection(uiState: PanduUiState, viewModel: PanduViewModel) {
    val context = LocalContext.current
    val s = uiState.settings
    val scope = rememberCoroutineScope()
    var note by remember { mutableStateOf("") }
    var exportingExpenses by remember { mutableStateOf(false) }
    var fileBusy by remember { mutableStateOf(false) }
    fun snapshot(): String = DiagnosticRedaction.clean(
        org.json.JSONObject().put("schema", 1).put("language", s.languageTag)
            .put("renderQuality", s.renderQuality.name).put("intelligenceMode", s.intelligenceMode.name)
            .put("freeModelPriority", s.freeModelPriority).put("autoSpeak", s.autoSpeak)
            .put("voicePlaybackSpeed", s.voicePlaybackSpeed).put("offlineVoicePreferred", s.offlineVoicePreferred)
            .put("webSearchGrounding", s.webSearchGrounding).toString(2)
    )
    val configSave = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) note = "Configuration save cancelled"
        else {
            fileBusy = true
            scope.launch {
                try {
                    val saved = withContext(Dispatchers.IO) {
                        if (uri.scheme != "content" || !backupOwnerVisible(context)) false
                        else runCatching {
                            val bytes = snapshot().toByteArray(Charsets.UTF_8)
                            if (bytes.size > 8192 || !backupOwnerVisible(context)) false
                            else {
                                val output = context.contentResolver.openOutputStream(uri, "w")
                                if (output == null) false else {
                                    output.use { it.write(bytes); it.flush() }
                                    true
                                }
                            }
                        }.getOrDefault(false)
                    }
                    note = if (saved) "Non-secret preferences written to the selected document; readback not verified."
                        else "Configuration save not confirmed. Unlock and check the selected destination."
                } finally { fileBusy = false }
            }
        }
    }
    val inspectFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) note = "File selection cancelled"
        else {
            fileBusy = true
            scope.launch {
                try {
                    val summary = withContext(Dispatchers.IO) {
                        if (uri.scheme != "content" || !backupOwnerVisible(context)) null
                        else runCatching {
                            val resolver = context.contentResolver
                            val columns = arrayOf(android.provider.OpenableColumns.DISPLAY_NAME, android.provider.OpenableColumns.SIZE)
                            var name: String? = null
                            var bytes: Long? = null
                            resolver.query(uri, columns, null, null, null)?.use { cursor ->
                                if (cursor.moveToFirst()) {
                                    val n = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                                    val b = cursor.getColumnIndex(android.provider.OpenableColumns.SIZE)
                                    if (n >= 0 && !cursor.isNull(n)) name = cursor.getString(n)
                                    if (b >= 0 && !cursor.isNull(b)) bytes = cursor.getLong(b)
                                }
                            }
                            val mime = resolver.getType(uri)
                            if (backupOwnerVisible(context)) selectedFileSummary(name, bytes, mime) else null
                        }.getOrNull()
                    }
                    note = if (backupOwnerVisible(context)) summary ?: "Selected file metadata unavailable."
                        else "Open and unlock JARVIS to inspect a file."
                } finally { fileBusy = false }
            }
        }
    }
    val expenseExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri == null) {
            note = "Expense export cancelled"
        } else {
            exportingExpenses = true
            scope.launch {
                try {
                    note = if (viewModel.exportExpensesTo(uri)) "Expense CSV saved to your selected location."
                    else "Expense export not confirmed. Unlock the device and check the destination."
                } finally { exportingExpenses = false }
            }
        }
    }
    Column(Modifier.fillMaxWidth().omegaGlassCard(20.dp).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Quick Backup & Export Config", color = OmegaColors.IceWhite, fontWeight = FontWeight.Bold)
        Text("Export a non-secret preferences snapshot. API keys, access tokens, logs and conversation content are excluded.", color = OmegaColors.MutedSlate, fontSize = 12.sp)
        OutlinedButton(onClick = {
            scope.launch {
                val config = withContext(Dispatchers.IO) { snapshot() }
                note = runCatching {
                    val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                        type = "application/json"
                        putExtra(android.content.Intent.EXTRA_TEXT, DiagnosticRedaction.clean(config))
                    }
                    context.startActivity(android.content.Intent.createChooser(intent, "Export JARVIS preferences"))
                    "Preferences snapshot prepared"
                }.getOrElse { "Export unavailable" }
            }
        }, enabled = !fileBusy, modifier = Modifier.fillMaxWidth()) { Text("Export configuration") }
        OutlinedButton(onClick = {
            runCatching { configSave.launch("jarvis-preferences.json") }.onFailure { note = "File picker unavailable" }
        }, enabled = !fileBusy && !exportingExpenses, modifier = Modifier.fillMaxWidth()) { Text("SAVE CONFIGURATION FILE") }
        Text("Inspect a file you select in Android's document picker. Only name, size and type are displayed; no broad storage access.", color = OmegaColors.MutedSlate, fontSize = 12.sp)
        OutlinedButton(onClick = {
            runCatching { inspectFile.launch(arrayOf("*/*")) }.onFailure { note = "File picker unavailable" }
        }, enabled = !fileBusy && !exportingExpenses, modifier = Modifier.fillMaxWidth()) { Text("INSPECT SELECTED FILE") }
        Text("Export up to 90 days of private expense totals as CSV. The selected destination is outside encrypted app storage; share it only with trusted apps.", color = OmegaColors.MutedSlate, fontSize = 12.sp)
        OutlinedButton(onClick = {
            runCatching { expenseExport.launch("jarvis-expenses.csv") }
                .onFailure { note = "File picker unavailable" }
        }, enabled = !exportingExpenses && !fileBusy, modifier = Modifier.fillMaxWidth()) { Text(if (exportingExpenses) "EXPORTING…" else "EXPORT EXPENSES CSV") }
        if (note.isNotBlank()) Text(note, color = OmegaColors.MutedSlate, fontSize = 12.sp)
    }
    SelectedDocumentWorkspace(viewModel)
}

/** No broad storage permission, persistent URI grants, recursive scans or silent deletion. */
internal object SelectedDocumentPolicy {
    const val FILE_LIMIT = 4 * 1024 * 1024
    const val ARCHIVE_LIMIT = 16 * 1024 * 1024
    const val FOLDER_LIMIT = 200
    internal data class Entry(val name: String, val size: Long?, val directory: Boolean)
    internal fun safeName(raw: String): String? = raw.trim().takeIf {
        it.length in 1..100 && it != "." && it != ".." &&
            it.none { c -> c.isISOControl() || c in "/\\:" || c in '\u202A'..'\u202E' || c in '\u2066'..'\u2069' }
    }
    internal fun matches(entries: List<Entry>, query: String, largeOnly: Boolean, duplicateOnly: Boolean): List<Entry> {
        val duplicates = entries.filter { !it.directory && it.size != null }
            .groupingBy { it.name.lowercase(java.util.Locale.ROOT) to it.size }.eachCount()
        return entries.filter {
            it.name.contains(query.trim().take(100), ignoreCase = true) &&
                (!largeOnly || (!it.directory && (it.size ?: -1L) >= 1024L * 1024)) &&
                (!duplicateOnly || (!it.directory && it.size != null &&
                    (duplicates[it.name.lowercase(java.util.Locale.ROOT) to it.size] ?: 0) > 1))
        }
    }
    internal fun hash(bytes: ByteArray): String = java.security.MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(java.util.Locale.ROOT, it.toInt() and 255) }

    /** Bounded flat ZIP input. Never interpret archive names as file paths. */
    internal fun readFlatZip(raw: ByteArray): List<Pair<String, ByteArray>> {
        require(raw.size <= ARCHIVE_LIMIT + 65536)
        val result = mutableListOf<Pair<String, ByteArray>>()
        var total = 0
        java.util.zip.ZipInputStream(raw.inputStream()).use { zip ->
            val buffer = ByteArray(8192)
            while (true) {
                val entry = zip.nextEntry ?: break
                require(result.size < 8 && !entry.isDirectory && safeName(entry.name) == entry.name)
                require(result.none { it.first == entry.name })
                val bytes = java.io.ByteArrayOutputStream()
                while (true) {
                    val count = zip.read(buffer)
                    if (count < 0) break
                    require(count > 0 && count <= FILE_LIMIT - bytes.size() && count <= ARCHIVE_LIMIT - total)
                    bytes.write(buffer, 0, count)
                    total += count
                }
                zip.closeEntry()
                result.add(entry.name to bytes.toByteArray())
            }
        }
        require(result.isNotEmpty())
        return result
    }

    // Restore only non-secret, non-voice policy fields. Never import credentials or relax paid-model policy.
    internal data class Restore(val quality: com.example.data.RenderQuality, val mode: com.example.data.IntelligenceMode)
    internal fun parseRestore(raw: String): Restore? = runCatching {
        if (raw.toByteArray(Charsets.UTF_8).size > 8192) return null
        val json = org.json.JSONObject(raw)
        val allowed = setOf("schema", "language", "renderQuality", "intelligenceMode",
            "freeModelPriority", "autoSpeak", "voicePlaybackSpeed", "offlineVoicePreferred", "webSearchGrounding")
        if (json.optInt("schema", -1) != 1 || json.keys().asSequence().any { it !in allowed }) return null
        val quality = com.example.data.RenderQuality.entries.firstOrNull { it.name == json.optString("renderQuality") }
            ?: return null
        val mode = com.example.data.IntelligenceMode.entries.firstOrNull { it.name == json.optString("intelligenceMode") }
            ?: return null
        Restore(quality, mode)
    }.getOrNull()
}

private suspend fun awaitDocumentOwner(context: android.content.Context): Boolean {
    repeat(20) {
        if (backupOwnerVisible(context)) return true
        if (context.getSystemService(android.app.KeyguardManager::class.java)?.isDeviceLocked != false) return false
        delay(50)
    }
    return backupOwnerVisible(context)
}

private suspend fun readSelectedDocument(context: android.content.Context, uri: android.net.Uri, limit: Int): ByteArray {
    require(uri.scheme == "content" && backupOwnerVisible(context))
    return requireNotNull(context.contentResolver.openInputStream(uri)).use { input ->
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            kotlin.coroutines.coroutineContext.ensureActive()
            check(backupOwnerVisible(context))
            val n = input.read(buffer)
            if (n < 0) break
            if (n == 0) continue
            require(n <= limit - output.size()) { "Document exceeds local size limit" }
            output.write(buffer, 0, n)
        }
        output.toByteArray()
    }
}

private suspend fun writeSelectedDocument(context: android.content.Context, uri: android.net.Uri, bytes: ByteArray) {
    require(uri.scheme == "content" && backupOwnerVisible(context))
    requireNotNull(context.contentResolver.openOutputStream(uri, "w")).use { output ->
        var offset = 0
        while (offset < bytes.size) {
            kotlin.coroutines.coroutineContext.ensureActive()
            check(backupOwnerVisible(context))
            val count = minOf(8192, bytes.size - offset)
            output.write(bytes, offset, count)
            offset += count
        }
        output.flush()
    }
}

/** All file changes are explicit UI actions on Android document-picker selections. */
@Composable
private fun SelectedDocumentWorkspace(viewModel: PanduViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<android.net.Uri?>(null) }
    var selectedName by remember { mutableStateOf("selected-file") }
    var rename by remember { mutableStateOf("") }
    var noteText by remember { mutableStateOf("") }
    var entries by remember { mutableStateOf<List<SelectedDocumentPolicy.Entry>>(emptyList()) }
    var scanned by remember { mutableStateOf(false) }
    var truncated by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var large by remember { mutableStateOf(false) }
    var duplicates by remember { mutableStateOf(false) }
    var archiveSources by remember { mutableStateOf<List<android.net.Uri>>(emptyList()) }
    var zipSource by remember { mutableStateOf<android.net.Uri?>(null) }
    var zipDigest by remember { mutableStateOf("") }
    var zipNames by remember { mutableStateOf<List<String>>(emptyList()) }
    var zipEntry by remember { mutableStateOf<String?>(null) }
    var moveAfterVerifiedCopy by remember { mutableStateOf<android.net.Uri?>(null) }
    var deleteArmed by remember { mutableStateOf<android.net.Uri?>(null) }
    var sortBySizeDesc by remember { mutableStateOf(false) }
    var restore by remember { mutableStateOf<SelectedDocumentPolicy.Restore?>(null) }
    fun task(block: suspend () -> String) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                status = if (awaitDocumentOwner(context)) block() else "Unlock and open JARVIS to continue."
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { status = "Document operation not confirmed. Check provider access and size limits." }
            finally { busy = false }
        }
    }
    fun nameOf(uri: android.net.Uri): String =
        context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst() && !c.isNull(0)) SelectedDocumentPolicy.safeName(c.getString(0)) else null }
            ?: "selected-file"
    val choose = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        selected = null
        if (uri != null && uri.scheme == "content") task {
            val name = withContext(Dispatchers.IO) { nameOf(uri) }
            check(backupOwnerVisible(context))
            selected = uri
            selectedName = name
            rename = name
            "Selected: $name"
        }
    }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) task {
            val result = withContext(Dispatchers.IO) {
                require(uri.scheme == "content")
                val child = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(uri,
                    android.provider.DocumentsContract.getTreeDocumentId(uri))
                val cols = arrayOf(android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    android.provider.DocumentsContract.Document.COLUMN_SIZE,
                    android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE)
                val list = mutableListOf<SelectedDocumentPolicy.Entry>()
                var more = false
                requireNotNull(context.contentResolver.query(child, cols, null, null, null)).use { cursor ->
                    while (cursor.moveToNext()) {
                        kotlin.coroutines.coroutineContext.ensureActive()
                        check(backupOwnerVisible(context))
                        if (list.size >= SelectedDocumentPolicy.FOLDER_LIMIT) { more = true; break }
                        val name = if (cursor.isNull(0)) "Unknown" else
                            SelectedDocumentPolicy.safeName(cursor.getString(0)) ?: "Unknown"
                        val size = if (cursor.isNull(1)) null else cursor.getLong(1).takeIf { it >= 0 }
                        val dir = cursor.getString(2) == android.provider.DocumentsContract.Document.MIME_TYPE_DIR
                        list.add(SelectedDocumentPolicy.Entry(name, size, dir))
                    }
                }
                list.toList() to more
            }
            check(backupOwnerVisible(context))
            entries = result.first
            truncated = result.second
            scanned = true
            "Selected folder indexed; immediate children only."
        }
    }
    val copy = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { target ->
        val source = selected
        if (source != null && target != null) task {
            require(source != target)
            val verified = withContext(Dispatchers.IO) {
                val data = readSelectedDocument(context, source, SelectedDocumentPolicy.FILE_LIMIT)
                writeSelectedDocument(context, target, data)
                data.contentEquals(readSelectedDocument(context, target, SelectedDocumentPolicy.FILE_LIMIT))
            }
            if (verified) "Copy verified byte for byte; original unchanged."
            else "Copy written but readback differs; original unchanged."
        }
    }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { target ->
        if (target != null) task {
            val bytes = noteText.toByteArray(Charsets.UTF_8)
            require(bytes.size <= 8192)
            withContext(Dispatchers.IO) { writeSelectedDocument(context, target, bytes) }
            noteText = ""
            "Text document written; readback not verified."
        }
    }
    val chooseArchive = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        archiveSources = if (uris.size in 1..8 && uris.all { it.scheme == "content" }) uris.distinct() else emptyList()
        status = if (archiveSources.isEmpty()) "Choose one to eight documents." else "${archiveSources.size} documents selected for ZIP."
    }
    val saveArchive = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { target ->
        val sources = archiveSources
        archiveSources = emptyList()
        if (target != null && sources.isNotEmpty()) task {
            require(target !in sources)
            withContext(Dispatchers.IO) {
                val buffer = java.io.ByteArrayOutputStream()
                var total = 0
                java.util.zip.ZipOutputStream(buffer).use { zip ->
                    sources.forEachIndexed { index, source ->
                        val data = readSelectedDocument(context, source,
                            minOf(SelectedDocumentPolicy.FILE_LIMIT, SelectedDocumentPolicy.ARCHIVE_LIMIT - total))
                        total += data.size
                        zip.putNextEntry(java.util.zip.ZipEntry("${index + 1}-${nameOf(source)}"))
                        zip.write(data)
                        zip.closeEntry()
                    }
                }
                require(buffer.size() <= SelectedDocumentPolicy.ARCHIVE_LIMIT + 65536)
                writeSelectedDocument(context, target, buffer.toByteArray())
            }
            "ZIP backup written for ${sources.size} selected documents; readback not verified."
        }
    }
    val compareDocuments = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.size == 2 && uris.distinct().size == 2) task {
            val identical = withContext(Dispatchers.IO) {
                val first = readSelectedDocument(context, uris[0], SelectedDocumentPolicy.FILE_LIMIT)
                val second = readSelectedDocument(context, uris[1], SelectedDocumentPolicy.FILE_LIMIT)
                first.contentEquals(second)
            }
            if (identical) "Selected files have identical contents (byte-for-byte)."
            else "Selected files have different contents."
        } else if (uris.isNotEmpty()) status = "Select exactly two different documents."
    }
    val openZip = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        zipSource = null
        zipDigest = ""
        zipNames = emptyList()
        zipEntry = null
        if (uri != null) task {
            val preview = withContext(Dispatchers.IO) {
                val raw = readSelectedDocument(context, uri, SelectedDocumentPolicy.ARCHIVE_LIMIT + 65536)
                SelectedDocumentPolicy.hash(raw) to SelectedDocumentPolicy.readFlatZip(raw).map { it.first }
            }
            check(backupOwnerVisible(context))
            zipSource = uri
            zipDigest = preview.first
            zipNames = preview.second
            "ZIP preview: ${zipNames.size} files. Choose a file to extract."
        }
    }
    val extractZip = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { target ->
        val source = zipSource
        val expected = zipDigest
        val name = zipEntry
        zipEntry = null
        if (target != null && source != null && name != null) task {
            require(source != target)
            val verified = withContext(Dispatchers.IO) {
                val raw = readSelectedDocument(context, source, SelectedDocumentPolicy.ARCHIVE_LIMIT + 65536)
                require(SelectedDocumentPolicy.hash(raw) == expected) { "Archive changed since preview" }
                val bytes = SelectedDocumentPolicy.readFlatZip(raw).single { it.first == name }.second
                writeSelectedDocument(context, target, bytes)
                bytes.contentEquals(readSelectedDocument(context, target, SelectedDocumentPolicy.FILE_LIMIT))
            }
            if (verified) "Extracted selected file; byte-for-byte readback verified."
            else "Extraction written but readback differs."
        }
    }
    val importConfig = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        restore = null
        if (uri != null) task {
            val parsed = withContext(Dispatchers.IO) {
                SelectedDocumentPolicy.parseRestore(readSelectedDocument(context, uri, 8192).toString(Charsets.UTF_8))
            }
            check(backupOwnerVisible(context))
            restore = parsed
            if (parsed == null) "Invalid or unsupported configuration." else
                "Preview: rendering ${parsed.quality.label}, intelligence ${parsed.mode.name}. Voice and security settings unchanged."
        }
    }
    val moveDocument = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { target ->
        val source = moveAfterVerifiedCopy
        moveAfterVerifiedCopy = null
        if (source != null && target != null && source == selected && backupOwnerVisible(context)) {
            task {
                require(source != target)
                val outcome = withContext(Dispatchers.IO) {
                    val data = readSelectedDocument(context, source, SelectedDocumentPolicy.FILE_LIMIT)
                    writeSelectedDocument(context, target, data)
                    val ok = data.contentEquals(readSelectedDocument(context, target, SelectedDocumentPolicy.FILE_LIMIT))
                    val removed = if (ok && backupOwnerVisible(context)) runCatching {
                        android.provider.DocumentsContract.deleteDocument(context.contentResolver, source)
                    }.getOrDefault(false) else false
                    ok to removed
                }
                if (outcome.first && outcome.second) {
                    selected = null
                    "Moved document; byte-for-byte copy verified and source removed."
                } else if (outcome.first) {
                    "Destination copy verified, but provider did not delete original."
                } else {
                    "Destination readback differed; original preserved."
                }
            }
        }
    }
    val inspectApk = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) task {
            withContext(Dispatchers.IO) {
                val bytes = readSelectedDocument(context, uri, SelectedDocumentPolicy.ARCHIVE_LIMIT)
                val temp = java.io.File.createTempFile("jarvis-apk-inspect-", ".apk", context.cacheDir)
                try {
                    temp.writeBytes(bytes)
                    @Suppress("DEPRECATION")
                    val pkgInfo = context.packageManager.getPackageArchiveInfo(temp.absolutePath, 0)
                    if (pkgInfo == null) "Selected file is not a valid Android APK."
                    else "APK archive inspected: package=${pkgInfo.packageName}; version=${pkgInfo.versionName ?: "?"}; sha256=${SelectedDocumentPolicy.hash(bytes).take(16)}…."
                } finally {
                    temp.delete()
                }
            }
        }
    }
    val exportPolicySnapshot = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { target ->
        if (target != null) task {
            val payload = com.example.control.SystemBackendGateway.buildPolicySnapshotJson(context).toByteArray(Charsets.UTF_8)
            val verified = withContext(Dispatchers.IO) {
                writeSelectedDocument(context, target, payload)
                payload.contentEquals(readSelectedDocument(context, target, 16384))
            }
            if (verified) "Policy & permission snapshot exported (non-secret); readback verified."
            else "Policy snapshot written; readback not verified."
        }
    }
    Column(Modifier.fillMaxWidth().omegaGlassCard(18.dp).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("LOCAL DOCUMENT WORKSPACE", color = OmegaColors.NeonCyan, fontWeight = FontWeight.Bold)
        Text("Android-selected documents only. Copies and hashes up to 4 MiB each; ZIP input up to 16 MiB. No silent deletion.", fontSize = 11.sp, color = OmegaColors.MutedSlate)
        OutlinedButton(enabled = !busy, onClick = { choose.launch(arrayOf("*/*")) }, modifier = Modifier.fillMaxWidth()) { Text("SELECT DOCUMENT") }
        if (selected != null) {
            Text(selectedName, fontSize = 12.sp, color = OmegaColors.IceWhite)
            OutlinedButton(enabled = !busy, onClick = {
                val source = selected
                if (source != null) task {
                    val digest = withContext(Dispatchers.IO) {
                        SelectedDocumentPolicy.hash(readSelectedDocument(context, source, SelectedDocumentPolicy.FILE_LIMIT))
                    }
                    "SHA-256: $digest"
                }
            }, modifier = Modifier.fillMaxWidth()) { Text("COMPUTE SHA-256") }
            OutlinedButton(enabled = !busy, onClick = { copy.launch("copy-" + selectedName.take(90)) }, modifier = Modifier.fillMaxWidth()) { Text("COPY TO CHOSEN FILE") }
            OutlinedTextField(value = rename, onValueChange = { rename = it.take(100) }, singleLine = true,
                label = { Text("New document name") }, modifier = Modifier.fillMaxWidth())
            OutlinedButton(enabled = !busy && SelectedDocumentPolicy.safeName(rename) != null, onClick = {
                val source = selected
                val name = SelectedDocumentPolicy.safeName(rename)
                if (source != null && name != null) task {
                    val renamed = withContext(Dispatchers.IO) {
                        check(backupOwnerVisible(context))
                        android.provider.DocumentsContract.renameDocument(context.contentResolver, source, name)
                    }
                    if (renamed == null) "Provider did not confirm rename." else {
                        selected = renamed
                        selectedName = withContext(Dispatchers.IO) { nameOf(renamed) }
                        if (selectedName == name) "Renamed; provider name verified." else "Rename requested; name not verified."
                    }
                }
            }, modifier = Modifier.fillMaxWidth()) { Text("RENAME SELECTED DOCUMENT") }
        }
        OutlinedTextField(value = noteText, onValueChange = { noteText = it.take(2048) },
            label = { Text("New text document") }, modifier = Modifier.fillMaxWidth(), maxLines = 4)
        OutlinedButton(enabled = !busy && noteText.isNotBlank(), onClick = { create.launch("jarvis-note.txt") }, modifier = Modifier.fillMaxWidth()) { Text("CREATE TEXT DOCUMENT") }
        OutlinedButton(enabled = !busy, onClick = { folder.launch(null) }, modifier = Modifier.fillMaxWidth()) { Text("INDEX SELECTED FOLDER") }
        if (scanned) {
            Text("${entries.size} entries${if (truncated) " (limited)" else ""}; known file sizes total ${entries.filterNot { it.directory }.sumOf { (it.size ?: 0L).coerceAtMost(Long.MAX_VALUE / 200) }} bytes.", fontSize = 11.sp, color = OmegaColors.IceWhite)
            OutlinedTextField(value = query, onValueChange = { query = it.take(100) }, singleLine = true,
                label = { Text("Search names") }, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(selected = large, onClick = { large = !large }, label = { Text("≥1 MiB") })
                FilterChip(selected = duplicates, onClick = { duplicates = !duplicates }, label = { Text("Duplicates") })
                FilterChip(selected = sortBySizeDesc, onClick = { sortBySizeDesc = !sortBySizeDesc }, label = { Text("Largest") })
            }
            val rawMatches = SelectedDocumentPolicy.matches(entries, query, large, duplicates)
            val matches = if (sortBySizeDesc) rawMatches.sortedByDescending { it.size ?: -1L } else rawMatches
            Text("${matches.size} matching entries; duplicates use name and size, not content.", fontSize = 11.sp, color = OmegaColors.MutedSlate)
            matches.take(20).forEach { entry ->
                Text(entry.name + if (entry.directory) " · folder" else " · " + (entry.size?.toString() ?: "?") + " bytes",
                    fontSize = 11.sp, color = OmegaColors.IceWhite, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (matches.size > 20) Text("First 20 shown; refine search.", fontSize = 11.sp, color = OmegaColors.MutedSlate)
        }
        OutlinedButton(enabled = !busy, onClick = { chooseArchive.launch(arrayOf("*/*")) }, modifier = Modifier.fillMaxWidth()) { Text("SELECT ZIP BACKUP FILES") }
        OutlinedButton(enabled = !busy && archiveSources.isNotEmpty(), onClick = { saveArchive.launch("jarvis-selected-backup.zip") }, modifier = Modifier.fillMaxWidth()) { Text("SAVE SELECTED FILES AS ZIP (${archiveSources.size})") }
        OutlinedButton(enabled = !busy, onClick = { compareDocuments.launch(arrayOf("*/*")) }, modifier = Modifier.fillMaxWidth()) { Text("COMPARE TWO FILE CONTENTS") }
        OutlinedButton(enabled = !busy, onClick = { openZip.launch(arrayOf("application/zip", "application/octet-stream")) }, modifier = Modifier.fillMaxWidth()) { Text("PREVIEW ZIP FOR EXTRACTION") }
        zipNames.forEach { name ->
            OutlinedButton(enabled = !busy && zipSource != null, onClick = {
                zipEntry = name
                extractZip.launch(name)
            }, modifier = Modifier.fillMaxWidth()) { Text("EXTRACT: $name", maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        OutlinedButton(enabled = !busy, onClick = { importConfig.launch(arrayOf("application/json", "text/plain")) }, modifier = Modifier.fillMaxWidth()) { Text("PREVIEW CONFIGURATION RESTORE") }
        if (restore != null) OutlinedButton(enabled = !busy, onClick = {
            val config = restore
            if (config != null && backupOwnerVisible(context)) {
                viewModel.updateSettings { it.copy(renderQuality = config.quality, intelligenceMode = config.mode) }
                restore = null
                status = "Rendering and intelligence preferences applied. Voice, credentials and security unchanged."
            }
        }, modifier = Modifier.fillMaxWidth()) { Text("APPLY PREVIEWED PREFERENCES") }
        if (selected != null) {
            OutlinedButton(enabled = !busy, onClick = {
                moveAfterVerifiedCopy = selected
                moveDocument.launch(selectedName)
            }, modifier = Modifier.fillMaxWidth()) { Text("MOVE SELECTED DOCUMENT (VERIFIED)") }
            if (deleteArmed != selected) {
                OutlinedButton(enabled = !busy, onClick = { deleteArmed = selected }, modifier = Modifier.fillMaxWidth()) {
                    Text("ARM DELETE FOR SELECTED DOCUMENT")
                }
            } else {
                OutlinedButton(enabled = !busy, onClick = {
                    val source = deleteArmed?.takeIf { it == selected }
                    deleteArmed = null
                    if (source != null) task {
                        val deleted = withContext(Dispatchers.IO) {
                            check(backupOwnerVisible(context))
                            runCatching { android.provider.DocumentsContract.deleteDocument(context.contentResolver, source) }.getOrDefault(false)
                        }
                        if (deleted) { selected = null; "Selected document deleted via provider." }
                        else "Provider declined deletion or document lacks delete flag."
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text("CONFIRM DELETE SELECTED DOCUMENT") }
            }
        }
        OutlinedButton(enabled = !busy, onClick = { inspectApk.launch(arrayOf("application/vnd.android.package-archive", "application/octet-stream")) }, modifier = Modifier.fillMaxWidth()) {
            Text("INSPECT SELECTED APK ARCHIVE")
        }
        OutlinedButton(enabled = !busy, onClick = { exportPolicySnapshot.launch("jarvis-policy-snapshot.json") }, modifier = Modifier.fillMaxWidth()) {
            Text("EXPORT POLICY & PERMISSION SNAPSHOT")
        }
        if (busy) Text("Working locally…", fontSize = 11.sp, color = OmegaColors.NeonCyan)
        if (status.isNotBlank()) Text(status, fontSize = 11.sp, color = OmegaColors.MutedSlate)
    }
}

@Composable
private fun AboutSection() {
    var details by rememberSaveable { mutableStateOf(false) }
    var licenses by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth().omegaGlassCard(16.dp).cosmicClickable { details = !details }.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("App information", color = OmegaColors.IceWhite, fontWeight = FontWeight.Bold)
                Text(CreatorIdentity.APP_NAME + " · " + BuildConfig.VERSION_NAME.substringBefore(' '), color = OmegaColors.MutedSlate, fontSize = 12.sp)
            }
            Text(if (details) "⌄" else "›", color = OmegaColors.NeonCyan, fontSize = 22.sp)
        }
        if (details) Text("Developer: " + CreatorIdentity.CREATOR + "\nBuild: " + BuildConfig.VERSION_CODE +
            "\nCloud AI and voices provided by Google Gemini.", color = OmegaColors.IceWhite,
            modifier = Modifier.fillMaxWidth().omegaGlassCard(16.dp).padding(14.dp), fontSize = 13.sp)
        Row(Modifier.fillMaxWidth().omegaGlassCard(16.dp).cosmicClickable { licenses = !licenses }.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text("Licenses & privacy", color = OmegaColors.IceWhite, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text(if (licenses) "⌄" else "›", color = OmegaColors.NeonCyan, fontSize = 22.sp)
        }
        if (licenses) Text("Vosk mobile English model: Apache 2.0. Offline wake uses local audio. Online commands need explicit cloud-audio consent.",
            color = OmegaColors.MutedSlate, modifier = Modifier.fillMaxWidth().omegaGlassCard(16.dp).padding(14.dp), fontSize = 12.sp)
    }
}

@Composable
private fun DailyTeluguReportSettings() {
    val context = LocalContext.current.applicationContext
    var config by remember { mutableStateOf(com.example.evo.TeluguReportScheduling.config(context)) }
    fun save(value: com.example.evo.TeluguReportScheduling.Config) {
        com.example.evo.TeluguReportScheduling.save(context, value)
        config = value
    }
    Column(Modifier.fillMaxWidth().omegaGlassCard(16.dp).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("DAILY TELUGU VOICE REPORT", color = OmegaColors.NeonCyan, fontWeight = FontWeight.Bold, fontSize = 12.sp)
        BrainToggleRow("Daily Telugu report", config.enabled) { save(config.copy(enabled = it)) }
        if (config.enabled) {
            Text("Delivery hour (IST): %02d:00".format(config.hour), color = OmegaColors.IceWhite, fontSize = 13.sp)
            Slider(value = config.hour.toFloat(), onValueChange = { config = config.copy(hour = it.toInt().coerceIn(0, 23)) },
                onValueChangeFinished = { save(config) }, valueRange = 0f..23f, steps = 22)
            BrainToggleRow("Prefer verified remote report", config.preferRemote) { save(config.copy(preferRemote = it)) }
            Text("Offline local status is available without an endpoint. Speech waits for unlock and an idle mic and respects privacy and silent mode.",
                color = OmegaColors.MutedSlate, fontSize = 11.sp)
        }
    }
}
