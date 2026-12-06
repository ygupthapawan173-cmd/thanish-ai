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
    SettingsSectionMeta(6, "App Update", "Self-Upgrade · Self-Repair · Add Feature", "update release sha256 apk evolution self coding repair feature adding upgrade"),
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
        Column(Modifier.fillMaxSize().background(Color.Black).padding(horizontal = 20.dp)) {
            Text("Autonomous Evolution Hub", color = OmegaColors.IceWhite, fontSize = 22.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 10.dp, bottom = 4.dp))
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
                    BrainToggleRow("Zero-quota web search (public excerpts)", s.zeroQuotaWebSearch) { enabled ->
                        viewModel.updateSettings { it.copy(zeroQuotaWebSearch = enabled) }
                    }
                    Text("ON: Google News public excerpts only. OFF: permits Google Search grounding when excerpts fail (uses API quota; free-model guards remain active). Gemini Live still needs its API.",
                        color = OmegaColors.MutedSlate, fontSize = 12.sp)
                    BrainToggleRow("Native Live Device Control", s.nativeLiveDeviceControl) { enabled ->
                        viewModel.updateSettings { it.copy(nativeLiveDeviceControl = enabled) }
                    }
                    Text("Live: flashlight, volume, battery; app launch and timer require foreground. Sensitive actions use Command Voice.", color = OmegaColors.MutedSlate, fontSize = 11.sp)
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
                        text = { Text("After a local wake, command audio may be sent to Gemini and replies may be heard aloud. Anyone nearby can trigger the wake phrase. The phone stays locked and device actions still require unlock.") },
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
            item { CompactSettingsRow("App Update", Icons.Rounded.Settings) { viewModel.openSettingsPage(SettingsSearchPolicy.UPDATE_PAGE) } }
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
                    CodingNetworkSection()
                }
            }
            1 -> item { VoicePreferencesSection(uiState, viewModel); DailyTeluguReportSettings() }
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
                    Text("Thermal and battery safety limits remain active.", color = OmegaColors.MutedSlate, fontSize = 11.sp)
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
    var keyDraft by remember { mutableStateOf("") }
    var labelDraft by remember { mutableStateOf("") }
    var editingId by remember { mutableStateOf<String?>(null) }
    var keyError by remember { mutableStateOf("") }
    var keySavedNotice by remember { mutableStateOf("") }
    var removeId by remember { mutableStateOf<String?>(null) }
    val slotProvider = SlotProvider.GEMINI
    val geminiSlots = uiState.slots.filter { it.provider == SlotProvider.GEMINI }
    val selectedKey = s.geminiApiKey.trim()
    LaunchedEffect(keyDraft, labelDraft, editingId, removeId) {
        if (removeId != null) return@LaunchedEffect
        val old = geminiSlots.firstOrNull { it.id == editingId }
        if (editingId != null && old == null) return@LaunchedEffect
        val enteredKey = keyDraft.trim()
        if (enteredKey.isNotEmpty() && !com.example.data.ApiSlotSelectionPolicy.validAutoSaveKey(enteredKey)) {
            keyError = "Enter a complete API key."
            return@LaunchedEffect
        }
        val key = enteredKey.ifBlank { old?.apiKey.orEmpty() }
        if (key.isBlank()) return@LaunchedEffect
        val label = labelDraft.trim().ifBlank { old?.label ?: "${slotProvider.label} ${geminiSlots.size + 1}" }
        if (old != null && key == old.apiKey && label == old.label) return@LaunchedEffect
        if (old == null && geminiSlots.size >= com.example.data.ApiSlotManager.MAX_SLOTS) return@LaunchedEffect
        delay(900L)
        val slot = (old ?: com.example.data.ApiSlot(label = "", provider = slotProvider, priority = geminiSlots.size))
            .copy(label = label, apiKey = key)
        if (viewModel.upsertSlot(slot, verifyConnection = false)) {
            editingId = null; labelDraft = ""; keyDraft = ""; keyError = ""
            keySavedNotice = "Saved securely · connection not automatically tested"
        } else {
            keyError = "Could not auto-save slot. Check duplicate keys and secure storage."
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.fillMaxWidth().omegaGlassCard(20.dp, highlighted = true).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("SECURE API SLOTS", color = OmegaColors.NeonCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Text("Gemini · AI & natural voice", color = OmegaColors.IceWhite, fontWeight = FontWeight.Bold)
            Text("${geminiSlots.size}/${com.example.data.ApiSlotManager.MAX_SLOTS} configured", color = OmegaColors.IceWhite, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            geminiSlots.forEach { slot ->
                Column(Modifier.fillMaxWidth().omegaGlassCard(14.dp).padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(slot.label + " • " + slot.managementState(selectedKey), color = OmegaColors.IceWhite, fontWeight = FontWeight.Bold)
                    Text(slot.maskedKey() + " • " + slot.status.label, color = OmegaColors.MutedSlate, fontSize = 12.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        OutlinedButton(onClick = { viewModel.selectSlot(slot.id) }, enabled = !slot.isCoolingDown() && slot.status != SlotStatus.INVALID_AUTH, modifier = Modifier.weight(1f)) { Text("Use") }
                        OutlinedButton(onClick = { viewModel.testSlotConnection(slot) }, enabled = s.geminiEnabled && slot.enabled && !slot.isCoolingDown() && !uiState.isTestingConnection, modifier = Modifier.weight(1f)) { Text("Test") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        OutlinedButton(onClick = { editingId = slot.id; labelDraft = slot.label; keyDraft = ""; keyError = "" }, modifier = Modifier.weight(1f)) { Text("Edit") }
                        OutlinedButton(onClick = { removeId = slot.id }, modifier = Modifier.weight(1f)) { Text("Remove") }
                    }
                    BrainToggleRow("Enabled", slot.enabled) { viewModel.toggleSlot(slot.id, it) }
                }
            }
            repeat((com.example.data.ApiSlotManager.MAX_SLOTS - geminiSlots.size).coerceAtLeast(0)) { emptyIndex ->
                Text("Gemini slot " + (geminiSlots.size + emptyIndex + 1) + " · Not configured",
                    color = OmegaColors.MutedSlate, fontSize = 12.sp,
                    modifier = Modifier.fillMaxWidth().omegaGlassCard(14.dp).padding(12.dp))
            }
            if (editingId != null || geminiSlots.size < com.example.data.ApiSlotManager.MAX_SLOTS) {
                OutlinedTextField(value = labelDraft, onValueChange = { labelDraft = it.take(40) }, label = { Text("Slot label") }, singleLine = true, colors = omegaTextFieldColors(), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = keyDraft, onValueChange = { keyDraft = it.take(256); keyError = "" }, label = { Text(if (editingId == null) "${slotProvider.label} API key · auto-saves" else "New key · auto-saves (blank keeps current)") }, visualTransformation = PasswordVisualTransformation(), singleLine = true, colors = omegaTextFieldColors(), modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val clipboardContext = LocalContext.current
                    OutlinedButton(onClick = {
                        val clip = clipboardContext.getSystemService(android.content.ClipboardManager::class.java)?.primaryClip
                        keyDraft = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()?.trim()?.take(256).orEmpty()
                        keyError = ""
                    }, modifier = Modifier.weight(1f)) { Text("Paste") }
                    OutlinedButton(onClick = { keyDraft = ""; keyError = "" }, modifier = Modifier.weight(1f)) { Text("Clear") }
                }
                Text("Valid changes auto-save; use Test to verify connectivity.", color = OmegaColors.MutedSlate, fontSize = 11.sp)
                if (editingId != null) OutlinedButton(onClick = { editingId = null; keyDraft = ""; labelDraft = "" }) { Text("Cancel edit") }
            }
            Text("Keys are encrypted. Model and project quotas still apply; fallback never bypasses shared quota limits.", color = OmegaColors.MutedSlate, fontSize = 12.sp)
            if (keyError.isNotBlank()) Text(keyError, color = OmegaColors.CrimsonErr, fontSize = 12.sp)
            else if (keySavedNotice.isNotBlank()) Text(keySavedNotice, color = OmegaColors.MutedSlate, fontSize = 12.sp)
        }
        LlmGatewaySlotSection(uiState, viewModel)
        removeId?.let { id ->
            androidx.compose.material3.AlertDialog(onDismissRequest = { removeId = null }, title = { Text("Remove API slot?") },
                text = { Text("Only the selected credential is removed. Offline wake remains available.") },
                confirmButton = { Button(onClick = { if (!viewModel.deleteSlot(id)) keyError = "Could not remove slot"; removeId = null }) { Text("Remove") } },
                dismissButton = { OutlinedButton(onClick = { removeId = null }) { Text("Cancel") } })
        }
        uiState.diagnosticResult?.let { diag ->
            Text(DiagnosticRedaction.clean(diag.summary), color = if (diag.isSuccess) OmegaColors.EmeraldLive else OmegaColors.CrimsonErr, fontSize = 12.sp)
        }
    }
}

@Composable
private fun LlmGatewaySlotSection(uiState: PanduUiState, viewModel: PanduViewModel) {
    val s = uiState.settings
    var key by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(key, busy) {
        val credential = key.trim()
        if (busy || credential.isBlank()) return@LaunchedEffect
        if (!com.example.data.OmegaSettings.validGatewayKey(credential)) {
            status = "Enter a complete API key."
            return@LaunchedEffect
        }
        delay(900L)
        runCatching {
            viewModel.updateSettings { settings ->
                settings.copy(llmGatewayKey = credential,
                    llmGatewayEnabled = settings.llmGatewayEnabled || settings.llmGatewayKey.isBlank())
            }
        }.onSuccess { key = ""; status = "Saved securely · not yet tested" }
            .onFailure { status = "Secure storage unavailable; key not confirmed saved." }
    }
    Column(Modifier.fillMaxWidth().omegaGlassCard(16.dp).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("LLM Gateway · Free AI fallback", color = OmegaColors.IceWhite, fontWeight = FontWeight.Bold)
        Text(if (s.llmGatewayConfigured()) "Configured · free-only auto routing" else "Not enabled",
            color = OmegaColors.MutedSlate, fontSize = 12.sp)
        Text(com.example.data.OmegaSettings.LLM_GATEWAY_BASE, color = OmegaColors.MutedSlate, fontSize = 12.sp)
        OutlinedTextField(value = key, onValueChange = { key = it.take(512); status = "" },
            label = { Text(if (s.llmGatewayKey.isBlank()) "LLM Gateway API key · auto-saves" else "New key · auto-saves (blank keeps existing)") },
            enabled = !busy, singleLine = true, visualTransformation = PasswordVisualTransformation(),
            colors = omegaTextFieldColors(), modifier = Modifier.fillMaxWidth())
        Text("Free models only · auto routing · no paid fallback. Verify your email and keep Free allow / Paid deny IAM rules. Eligible text only; no device tools, audio or images. Test uses one free request.",
            color = OmegaColors.MutedSlate, fontSize = 12.sp)
        Button(onClick = {
            busy = true; status = "Testing free connection…"
            scope.launch { try { status = viewModel.testLlmGateway() } finally { busy = false } }
        }, enabled = !busy && key.isBlank() && s.llmGatewayConfigured(), modifier = Modifier.fillMaxWidth()) { Text("Test free connection") }
        BrainToggleRow("LLM Gateway enabled", s.llmGatewayEnabled) { enabled ->
            if (!enabled || com.example.data.OmegaSettings.validGatewayKey(s.llmGatewayKey)) {
                runCatching { viewModel.updateSettings { it.copy(llmGatewayEnabled = enabled) } }
                    .onFailure { status = "Could not update slot." }
            } else status = "Enter a valid key and allow auto-save first."
        }
        if (s.llmGatewayKey.isNotBlank()) OutlinedButton(enabled = !busy && key.isBlank(), onClick = {
            runCatching { viewModel.updateSettings { it.copy(llmGatewayKey = "", llmGatewayEnabled = false) } }
                .onSuccess { key = ""; status = "Removed" }.onFailure { status = "Could not remove key." }
        }) { Text("Remove LLM Gateway key") }
        if (status.isNotBlank()) Text(status, color = OmegaColors.MutedSlate, fontSize = 12.sp)
    }
}

@Composable
private fun CodingNetworkSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { CodingKeyStore(context.applicationContext) }
    val credentials by store.credentials.collectAsState()
    val keyedProviders = CodingProviderCatalog.keySlots
    val configured = credentials.count { it.apiKey.isNotBlank() && it.status != CodingCredentialStatus.INVALID_AUTH }
    Column(Modifier.fillMaxWidth().omegaGlassCard(16.dp).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("FREE CODING NETWORK", color = OmegaColors.NeonCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        Text("Shared by JARVIS and FRIDAY", color = OmegaColors.IceWhite, fontWeight = FontWeight.Bold)
        Text("$configured/${keyedProviders.size} local coding credentials stored · GitHub runner credentials are separate",
            color = OmegaColors.MutedSlate, fontSize = 12.sp)
        keyedProviders.forEach { provider ->
            androidx.compose.runtime.key(provider.slug) {
                val saved = credentials.firstOrNull { it.provider.slug == provider.slug }
                var draft by remember(provider.slug) { mutableStateOf("") }
                var revealed by remember(provider.slug) { mutableStateOf(false) }
                var message by remember(provider.slug) { mutableStateOf("") }
                var testing by remember(provider.slug) { mutableStateOf(false) }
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
                            color = if (saved?.status == CodingCredentialStatus.VERIFIED) OmegaColors.EmeraldLive else OmegaColors.MutedSlate,
                            fontSize = 11.sp
                        )
                    }
                    if (saved != null && saved.apiKey.isNotBlank()) {
                        Text(if (revealed) saved.apiKey else saved.maskedKey(), color = OmegaColors.MutedSlate, fontSize = 12.sp)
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
                    ) { Text(if (testing) "Testing connection…" else "Test Connection") }
                    if (provider.keyless) Text("Anonymous access remains supported; a key is optional. Cloud coding uses the separate KILO_API_KEY repository secret.", color = OmegaColors.MutedSlate, fontSize = 11.sp)
                    if (message.isNotBlank()) Text(message, color = OmegaColors.MutedSlate, fontSize = 11.sp)
                }
            }
        }
        Text(
            "Manual only (no verified public API): " + CodingProviderCatalog.manualOnly.joinToString { it.name },
            color = OmegaColors.MutedSlate, fontSize = 11.sp
        )
        Text("Local keys are Keystore-encrypted and never logged. Cloud coding uses repository Actions secrets; local keys are not uploaded. Only proven-free models are eligible; paid fallback is disabled.",
            color = OmegaColors.MutedSlate, fontSize = 11.sp)
    }
}

@Composable
internal fun VoicePreferencesSection(uiState: PanduUiState, viewModel: PanduViewModel) {
    val s = uiState.settings
    Column(Modifier.fillMaxWidth().omegaGlassCard(16.dp).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Voice & Language", color = OmegaColors.IceWhite, fontWeight = FontWeight.Bold)
        BrainToggleRow("Robotic command voice", s.roboticCommandVoice) { checked -> viewModel.updateSettings { it.copy(roboticCommandVoice = checked) } }
        BrainToggleRow("Night whisper (10 PM–6 AM)", s.nightWhisperEnabled) { checked -> viewModel.updateSettings { it.copy(nightWhisperEnabled = checked) } }
        Text("Offline wake · Hey JARVIS / Hey FRIDAY", color = OmegaColors.MutedSlate, fontSize = 12.sp)
        Text("Conversation language", color = OmegaColors.MutedSlate, fontSize = 12.sp)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            listOf("auto" to "Tenglish (TE + EN)", "te-IN" to "Telugu", "en-IN" to "English").forEach { (tag, label) ->
                FilterChip(selected = s.languageTag == tag, onClick = { viewModel.updateSettings { it.copy(languageTag = tag) } }, label = { Text(label) })
            }
        }
        var chooseVoice by rememberSaveable { mutableStateOf(false) }
        OutlinedButton(onClick = { chooseVoice = true }, modifier = Modifier.fillMaxWidth()) { Text("Gemini voice · " + s.geminiTtsVoice) }
        if (chooseVoice) androidx.compose.material3.AlertDialog(onDismissRequest = { chooseVoice = false },
            title = { Text("Gemini voice") }, text = {
                Column(Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    com.example.voice.VoiceSpeechPolicy.geminiNaturalVoices.forEach { voice ->
                        androidx.compose.material3.TextButton(onClick = {
                            viewModel.updateSettings { it.copy(geminiTtsVoice = voice) }
                            chooseVoice = false
                        }) { Text(if (voice == s.geminiTtsVoice) "$voice · Selected" else voice) }
                    }
                }
            }, confirmButton = { androidx.compose.material3.TextButton(onClick = { chooseVoice = false }) { Text("Close") } })
        OutlinedButton(onClick = { viewModel.previewVoice(true, false) }, modifier = Modifier.fillMaxWidth()) { Text("Test Telugu voice") }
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
        Text("Optional: after a local wake, send command audio to Gemini and speak public answers while locked. Device actions still require unlock.",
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
        Text(uiState.bgServiceStatus, color = OmegaColors.MutedSlate, fontSize = 11.sp)
        OutlinedButton(colors = ButtonDefaults.outlinedButtonColors(contentColor = OmegaColors.NeonCyan), onClick = { viewModel.testYesBossAck() },
            enabled = !uiState.isPreparingAck, modifier = Modifier.fillMaxWidth()) { Text(if (uiState.isPreparingAck) "Preparing voice…" else "Test Yes Boss") }
        uiState.voiceTestStatus?.let { Text(it, color = OmegaColors.MutedSlate, fontSize = 11.sp) }
        Text("Wake requires microphone and notification permissions. Online commands need internet, a configured speech provider and cloud consent. Vosk offline wake model.", color = OmegaColors.MutedSlate, fontSize = 12.sp)
    }
}

@Composable
private fun ModelDiscoverySection(uiState: PanduUiState, viewModel: PanduViewModel) {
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
        Text("Discovered Gemini (${uiState.discoveredGeminiModels.size}): ${uiState.discoveredGeminiModels.take(6).joinToString()}", color = OmegaColors.MutedSlate, fontSize = 11.sp)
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
    val monitor = com.example.control.PhishingNotificationMonitor
    var phishing by remember { mutableStateOf(monitor.enabled(context)) }
    var showVault by remember { mutableStateOf(false) }
    var securityNote by remember { mutableStateOf("") }
    if (showVault) PrivateVaultDialog { showVault = false }
    Column(modifier = Modifier.fillMaxWidth().omegaGlassCard(16.dp).padding(14.dp)) {
        BrainToggleRow("Microphone privacy mute", s.micPrivacyMuted) { checked -> viewModel.updateSettings { it.copy(micPrivacyMuted = checked) } }
        BrainToggleRow("Private priority voice alerts (foreground only)", s.privatePriorityAlerts) { checked ->
            viewModel.updateSettings { it.copy(privatePriorityAlerts = checked) }
        }
        BrainToggleRow("Silent Execution Mode (no spoken replies)", s.silentExecution) { checked ->
            viewModel.updateSettings { it.copy(silentExecution = checked) }
        }
        BrainToggleRow("Biometric Safety Lock (Replies/Routines)", s.biometricSafetyLock) { checked -> viewModel.updateSettings { it.copy(biometricSafetyLock = checked) } }
        Text("Clear voice commands run directly. Type messages without sending; explicit send commands use the selected recipient. Android permissions and ambiguous actions still need the required checks.", color = OmegaColors.MutedSlate, fontSize = 11.sp)
        Spacer(Modifier.height(8.dp))
        Text("All API keys and tokens are encrypted with Android Keystore AES-256-GCM. Screen-lock wake requires local microphone consent and lock-screen wake permission.", color = OmegaColors.MutedSlate, fontSize = 11.sp)
        Spacer(Modifier.height(8.dp))
        BrainToggleRow("Local phishing notification warnings", phishing) { checked ->
            scope.launch {
                val ok = withContext(Dispatchers.IO) { monitor.setEnabled(context.applicationContext, checked) }
                phishing = monitor.enabled(context)
                securityNote = if (ok) "Preference updated. Notification access and Android notification permission are required."
                    else "Preference change not confirmed."
            }
        }
        Text("Optional local heuristic; requires existing notification listener access. Warnings contain no message or sender. No online scan.", color = OmegaColors.MutedSlate, fontSize = 11.sp)
        OutlinedButton(onClick = { showVault = true }, modifier = Modifier.fillMaxWidth()) { Text("Private Note Vault") }
        OutlinedButton(onClick = {
            securityNote = runCatching {
                context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW,
                    android.net.Uri.parse("https://haveibeenpwned.com/")))
                "Opened external breach service; enter your own email there. JARVIS has not checked any account."
            }.getOrElse { "Browser unavailable." }
        }, modifier = Modifier.fillMaxWidth()) { Text("Open breach lookup website") }
        OutlinedButton(onClick = {
            securityNote = runCatching {
                context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW,
                    android.net.Uri.parse("https://support.google.com/googleplay/answer/2812853")))
                "Opened official Play Protect instructions. No malware scan performed by JARVIS."
            }.getOrElse { "Browser unavailable." }
        }, modifier = Modifier.fillMaxWidth()) { Text("Play Protect scan instructions") }
        if (securityNote.isNotBlank()) Text(securityNote, color = OmegaColors.MutedSlate, fontSize = 11.sp)
        Spacer(Modifier.height(8.dp))
        OutlinedButton(colors = ButtonDefaults.outlinedButtonColors(contentColor = OmegaColors.NeonCyan), onClick = { viewModel.clearSessionContext() }, modifier = Modifier.fillMaxWidth()) {
            Text("Clear Temporary Live Session Context", color = OmegaColors.NeonCyan)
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
    val context = LocalContext.current
    var workflowNotice by remember { mutableStateOf("") }
    val evolutionScope = rememberCoroutineScope()
    var evolutionToken by remember { mutableStateOf("") }
    var rememberEvolutionToken by remember { mutableStateOf(uiState.settings.evolutionActionsToken.isNotBlank()) }
    var evolutionTask by remember { mutableStateOf("") }
    var evolutionSource by remember { mutableStateOf("") }
    var failedRunId by remember { mutableStateOf("") }
    var evolutionBusy by remember { mutableStateOf(false) }
    LaunchedEffect(evolutionToken, rememberEvolutionToken, evolutionBusy) {
        val token = evolutionToken.trim()
        if (rememberEvolutionToken && !evolutionBusy &&
            com.example.data.OmegaSettings.validEvolutionToken(token) &&
            token != uiState.settings.evolutionActionsToken) {
            delay(600L)
            runCatching { viewModel.updateSettings { it.copy(evolutionActionsToken = token) } }
                .onSuccess { evolutionToken = ""; workflowNotice = "Actions token saved securely." }
                .onFailure { workflowNotice = "Could not store Actions token securely." }
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.fillMaxWidth().omegaGlassCard(22.dp).padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Installed version", color = OmegaColors.MutedSlate, fontSize = 12.sp)
            Text("JARVIS " + BuildConfig.VERSION_NAME.substringBefore(' '), color = OmegaColors.IceWhite, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text("Version code " + BuildConfig.VERSION_CODE, color = OmegaColors.MutedSlate, fontSize = 12.sp)
            uiState.updateBuildSummary?.let { Text(it, color = OmegaColors.NeonCyan, fontSize = 12.sp) }
            uiState.availableRelease?.let { release ->
                Text("Available: " + release.tagName + " • signed release", color = OmegaColors.AmberWarn, fontSize = 12.sp)
            }
            Text(uiState.updateStatusMessage?.let(DiagnosticRedaction::clean) ?: "Check for latest verified APK",
                color = OmegaColors.MutedSlate, fontSize = 12.sp)
        }
        Column(Modifier.fillMaxWidth().omegaGlassCard(22.dp).padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            val capabilities = com.example.ai.JarvisCapabilityManifest.modules.flatMap { it.capabilities }
            val implemented = capabilities.count { it.status == com.example.ai.JarvisCapabilityManifest.Status.IMPLEMENTED }
            val conditional = capabilities.count { it.status == com.example.ai.JarvisCapabilityManifest.Status.CONDITIONAL }
            val planned = capabilities.count { it.status == com.example.ai.JarvisCapabilityManifest.Status.PLANNED }
            Text("CAPABILITY INVENTORY", color = OmegaColors.NeonCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Text("${capabilities.size} tracked • $implemented implemented • $conditional conditional • $planned planned",
                color = OmegaColors.IceWhite, fontSize = 13.sp)
            Text("CORE INTEGRITY • Signed release verification", color = OmegaColors.NeonCyan, fontSize = 12.sp)
            OutlinedTextField(value = uiState.settings.releaseAuthToken,
                onValueChange = { value ->
                    runCatching { viewModel.updateSettings { it.copy(releaseAuthToken = value.take(256)) } }
                        .onFailure { workflowNotice = "Could not save release token securely." }
                },
                label = { Text("Optional read-only GitHub token") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
                colors = omegaTextFieldColors())
            Text("Stored encrypted • used only for GitHub update metadata; public releases need no token.",
                color = OmegaColors.MutedSlate, fontSize = 11.sp)
            Text("Owner-reviewed Evolution CI: baseline QA or approved candidate patches. Core voice, signing and build files stay locked.",
                color = OmegaColors.MutedSlate, fontSize = 12.sp)
            Text("Self-Repair and Add Feature submit owner-authorized requests to main. Repairs need a verified proposal and candidate checks; features enter the candidate runner queue. Configure authorized free coding providers in GitHub Actions. Queue acceptance is not implementation. Signed release installation remains a separate verified action.",
                color = OmegaColors.MutedSlate, fontSize = 11.sp)
            Text("SELF-REPAIR / SELF-FEATURE-ADDING • main", color = OmegaColors.NeonCyan, fontSize = 12.sp)
            Text("Use a repository-scoped owner GitHub token with Actions write access. Optional encrypted storage is separate from release credentials. GitHub uses authorized free coding providers. Enable Remember Actions token to authorize explicit voice coding requests. Requests do not directly change the installed app. Do not enter private logs or secrets.", color = OmegaColors.MutedSlate, fontSize = 11.sp)
            OutlinedTextField(value = evolutionToken,
                onValueChange = { evolutionToken = it.take(512) },
                label = { Text(if (uiState.settings.evolutionActionsToken.isBlank()) "GitHub Actions token" else "New token (blank uses saved)") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), enabled = !evolutionBusy,
                modifier = Modifier.fillMaxWidth(), colors = omegaTextFieldColors())
            BrainToggleRow("Remember Actions token (encrypted)", rememberEvolutionToken) { enabled ->
                rememberEvolutionToken = enabled
                if (!enabled) runCatching { viewModel.updateSettings { it.copy(evolutionActionsToken = "") } }
                    .onFailure { workflowNotice = "Could not remove saved token." }
            }
            if (uiState.settings.evolutionActionsToken.isNotBlank()) OutlinedButton(enabled = !evolutionBusy, onClick = {
                runCatching { viewModel.updateSettings { it.copy(evolutionActionsToken = "") } }
                    .onSuccess { evolutionToken = ""; rememberEvolutionToken = false; workflowNotice = "Saved token removed." }
                    .onFailure { workflowNotice = "Could not remove saved token." }
            }) { Text("Remove saved Actions token") }
            OutlinedTextField(value = evolutionTask,
                onValueChange = { evolutionTask = it.take(com.example.ai.CodingRequestPolicy.MAX_REQUEST_CHARS) },
                label = { Text("Engineering request · ${evolutionTask.length}/15,000") }, enabled = !evolutionBusy,
                modifier = Modifier.fillMaxWidth(), colors = omegaTextFieldColors())
            OutlinedTextField(value = evolutionSource,
                onValueChange = { evolutionSource = it.take(250) },
                label = { Text("Kotlin path:line / repository-overview / code-draft") }, singleLine = true,
                enabled = !evolutionBusy, modifier = Modifier.fillMaxWidth(), colors = omegaTextFieldColors())
            fun submitEvolution(feature: Boolean) {
                val token = evolutionToken.trim().ifBlank { uiState.settings.evolutionActionsToken }
                val persistToken = rememberEvolutionToken
                val task = if (feature) {
                    val request = com.example.ai.CodingRequestPolicy.featureProposalRequest("Add feature: " + evolutionTask)
                    if (request == null) {
                        workflowNotice = "Describe a specific non-private feature (3–15,000 characters)."
                        return
                    }
                    com.example.autonomous.CodingDispatchPolicy.FEATURE_EXECUTE_PREFIX + request
                } else evolutionTask
                val source = if (feature) "" else evolutionSource
                evolutionToken = ""
                evolutionBusy = true
                workflowNotice = "Submitting owner request…"
                evolutionScope.launch {
                    try {
                        val outcome = viewModel.requestEvolutionProposalResult(token, task, source)
                        workflowNotice = outcome.getOrElse { it.message ?: "Coding task was not submitted." }
                        if (persistToken && outcome.isSuccess && rememberEvolutionToken) {
                            runCatching { viewModel.updateSettings { it.copy(evolutionActionsToken = token) } }
                                .onFailure { workflowNotice += " Secure token storage failed." }
                        }
                    } finally {
                        evolutionBusy = false
                    }
                }
            }
            val canSubmit = !evolutionBusy && com.example.data.OmegaSettings.validEvolutionToken(evolutionToken.trim().ifBlank { uiState.settings.evolutionActionsToken }) && evolutionTask.isNotBlank()
            OutlinedButton(onClick = { submitEvolution(false) }, enabled = canSubmit,
                modifier = Modifier.fillMaxWidth()) {
                Text(if (evolutionBusy) "SUBMITTING…" else if (evolutionSource.isBlank()) "SELF-REPAIR • REQUEST PATCH" else "REQUEST READ-ONLY SOURCE REVIEW")
            }
            OutlinedButton(onClick = { submitEvolution(true) }, enabled = canSubmit && evolutionSource.isBlank(),
                modifier = Modifier.fillMaxWidth()) { Text("SELF-FEATURE-ADDING • ADD FEATURE") }
            Text("TRACKED CLOUD CODING TASK", color = OmegaColors.NeonCyan, fontSize = 12.sp)
            Text("Voice: Upgrade yourself; Self repair: [bug]; Add feature: [requirement]; AI review your code; coding task status; cancel coding task. Unlock before issuing commands.", color = OmegaColors.MutedSlate, fontSize = 11.sp)
            Text(viewModel.trackedCodingTaskSummary(), color = OmegaColors.IceWhite, fontSize = 12.sp)
            Text("Status is read back from GitHub. Feature intake means queued, not implemented. Repair preflight means compile and tests passed; it does not mean installed. Signed updates are separate.", color = OmegaColors.MutedSlate, fontSize = 11.sp)
            androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    val token = evolutionToken.trim().ifBlank { uiState.settings.evolutionActionsToken }
                    evolutionToken = ""; evolutionBusy = true
                    evolutionScope.launch {
                        try { workflowNotice = viewModel.refreshCodingTask(token) } finally { evolutionBusy = false }
                    }
                }, enabled = !evolutionBusy, modifier = Modifier.weight(1f)) { Text("REFRESH TASK") }
                OutlinedButton(onClick = {
                    val token = evolutionToken.trim().ifBlank { uiState.settings.evolutionActionsToken }
                    evolutionToken = ""; evolutionBusy = true
                    evolutionScope.launch {
                        try { workflowNotice = viewModel.cancelCodingTask(token) } finally { evolutionBusy = false }
                    }
                }, enabled = !evolutionBusy &&
                    com.example.data.OmegaSettings.validEvolutionToken(evolutionToken.trim().ifBlank { uiState.settings.evolutionActionsToken }),
                    modifier = Modifier.weight(1f)) { Text("CANCEL TASK") }
            }
            Text("BUILD DIAGNOSIS & BASELINE QA", color = OmegaColors.NeonCyan, fontSize = 12.sp)
            Text("Use a failed GitHub APK run ID from the current source. Diagnosis can retry eligible infrastructure failures once. Baseline QA does not publish patches or install an APK.", color = OmegaColors.MutedSlate, fontSize = 11.sp)
            OutlinedTextField(value = failedRunId, onValueChange = { failedRunId = it.filter { c -> c in '0'..'9' }.take(20) },
                label = { Text("Failed GitHub run ID") }, singleLine = true, enabled = !evolutionBusy,
                modifier = Modifier.fillMaxWidth(), colors = omegaTextFieldColors())
            OutlinedButton(onClick = {
                val token = evolutionToken.trim().ifBlank { uiState.settings.evolutionActionsToken }
                val id = failedRunId
                evolutionToken = ""; evolutionBusy = true
                val persist = rememberEvolutionToken
                evolutionScope.launch {
                    try {
                        workflowNotice = viewModel.requestBuildDiagnosis(token, id)
                        if (persist && rememberEvolutionToken && workflowNotice.startsWith("Evolution request accepted")) {
                            runCatching { viewModel.updateSettings { it.copy(evolutionActionsToken = token) } }
                                .onFailure { workflowNotice += " Secure token storage failed." }
                        }
                    } finally { evolutionBusy = false }
                }
            }, enabled = !evolutionBusy && failedRunId.matches(Regex("[1-9][0-9]{0,19}")) &&
                com.example.data.OmegaSettings.validEvolutionToken(evolutionToken.trim().ifBlank { uiState.settings.evolutionActionsToken }),
                modifier = Modifier.fillMaxWidth()) { Text("DIAGNOSE FAILED BUILD") }
            OutlinedButton(onClick = {
                val token = evolutionToken.trim().ifBlank { uiState.settings.evolutionActionsToken }
                evolutionToken = ""; evolutionBusy = true
                val persist = rememberEvolutionToken
                evolutionScope.launch {
                    try {
                        workflowNotice = viewModel.requestBaselineQa(token)
                        if (persist && rememberEvolutionToken && workflowNotice.startsWith("Evolution request accepted")) {
                            runCatching { viewModel.updateSettings { it.copy(evolutionActionsToken = token) } }
                                .onFailure { workflowNotice += " Secure token storage failed." }
                        }
                    } finally { evolutionBusy = false }
                }
            }, enabled = !evolutionBusy &&
                com.example.data.OmegaSettings.validEvolutionToken(evolutionToken.trim().ifBlank { uiState.settings.evolutionActionsToken }),
                modifier = Modifier.fillMaxWidth()) { Text("RUN BASELINE QA") }
            OutlinedButton(onClick = {
                evolutionTask = com.example.ai.SelfUpgradeManager.diagnosticBrief(CrashRecoveryHandler.lastException.value).take(1200)
                workflowNotice = "Local redacted diagnostic prepared. Review before submitting."
            }, enabled = !evolutionBusy, modifier = Modifier.fillMaxWidth()) { Text("PREPARE LOCAL DIAGNOSTIC") }
            OutlinedButton(onClick = {
                workflowNotice = runCatching {
                    context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW,
                        android.net.Uri.parse("https://github.com/ygupthapawan173-cmd/thanish-ai/actions/workflows/autonomous-self-upgrade.yml")))
                    ""
                }.getOrElse { "Open GitHub Actions in your browser to run Evolution QA." }
            }, modifier = Modifier.fillMaxWidth()) { Text("OPEN EVOLUTION CI") }
            OutlinedButton(onClick = {
                workflowNotice = runCatching {
                    val brief = com.example.ai.SelfUpgradeManager.diagnosticBrief(CrashRecoveryHandler.lastException.value)
                    val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
                        ?: error("Clipboard unavailable")
                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("JARVIS repair brief", brief))
                    "Local diagnostic brief copied; no logs uploaded."
                }.getOrElse { "Could not copy diagnostic brief." }
            }, modifier = Modifier.fillMaxWidth()) { Text("COPY REPAIR BRIEF") }
            OutlinedButton(onClick = { viewModel.checkSignedUpdates() },
                enabled = !uiState.isCheckingUpdate, modifier = Modifier.fillMaxWidth()) { Text("REFRESH CI & RELEASE STATUS") }
            if (workflowNotice.isNotBlank()) Text(workflowNotice, color = OmegaColors.MutedSlate, fontSize = 11.sp)
            if (uiState.isCheckingUpdate) {
                androidx.compose.material3.LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = OmegaColors.NeonCyan)
                Text("Checking or verifying the release", color = OmegaColors.MutedSlate, fontSize = 11.sp)
            }
        }
        Button(onClick = { if (uiState.availableRelease != null) viewModel.downloadVerifyAndInstall() else viewModel.checkSignedUpdates() },
            enabled = !uiState.isCheckingUpdate,
            shape = RoundedCornerShape(24.dp),
            colors = ButtonDefaults.buttonColors(containerColor = OmegaColors.NeonBlue),
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(if (uiState.isCheckingUpdate) "Verifying…" else if (uiState.availableRelease != null) "SELF-UPGRADE • INSTALL SIGNED UPDATE" else "SELF-UPGRADE • CHECK SIGNED UPDATE") }
    }
}

@Composable
private fun ExportConfigSection(uiState: PanduUiState, viewModel: PanduViewModel) {
    val context = LocalContext.current
    val s = uiState.settings
    val scope = rememberCoroutineScope()
    var note by remember { mutableStateOf("") }
    var exportingExpenses by remember { mutableStateOf(false) }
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
                val config = withContext(Dispatchers.IO) {
                    org.json.JSONObject().put("schema", 1).put("language", s.languageTag)
                        .put("renderQuality", s.renderQuality.name).put("intelligenceMode", s.intelligenceMode.name)
                        .put("freeModelPriority", s.freeModelPriority).put("autoSpeak", s.autoSpeak)
                        .put("voicePlaybackSpeed", s.voicePlaybackSpeed).put("offlineVoicePreferred", s.offlineVoicePreferred)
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
        Text("Export up to 90 days of private expense totals as CSV. The selected destination is outside encrypted app storage; share it only with trusted apps.", color = OmegaColors.MutedSlate, fontSize = 12.sp)
        OutlinedButton(onClick = {
            runCatching { expenseExport.launch("jarvis-expenses.csv") }
                .onFailure { note = "File picker unavailable" }
        }, enabled = !exportingExpenses, modifier = Modifier.fillMaxWidth()) { Text(if (exportingExpenses) "EXPORTING…" else "EXPORT EXPENSES CSV") }
        if (note.isNotBlank()) Text(note, color = OmegaColors.MutedSlate, fontSize = 12.sp)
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
