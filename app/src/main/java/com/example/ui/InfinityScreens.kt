package com.example.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.FlashlightOn
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Phone
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ai.CoreDepartmentDirectory
import com.example.ai.EngineId
import com.example.ai.EngineReadiness
import com.example.ai.MasterIntelligenceCore
import com.example.ai.GeminiModelSelectionPolicy
import com.example.ai.CatalogVerificationState
import com.example.ai.KnowledgeDomain
import com.example.ai.ModelCatalogPolicy
import com.example.control.NotificationInbox
import com.example.data.AiProvider
import com.example.data.IntelligenceMode
import com.example.omega.TimeAutomationScheduler
import com.example.ui.components.SapphireMicOrb
import com.example.ui.components.MicTelemetryPanels
import com.example.ui.components.MicEngineCommandCenter
import com.example.ui.components.ParticleRibbonWaveform
import com.example.ui.theme.OmegaColors
import com.example.ui.theme.omegaGlassCard
import com.example.ui.theme.omegaSwitchColors
import com.example.ui.theme.CosmicSwitch
import com.example.ui.theme.cosmicClickable
import com.example.ui.theme.omegaTextFieldColors

// ---------------------------------------------------------------------------
// 1. HOME SCREEN (Particle Globe + real FFT + answers and sources)
// ---------------------------------------------------------------------------
@Composable
fun HomeTabScreen(
    uiState: PanduUiState,
    viewModel: PanduViewModel,
    onOpenCamera: () -> Unit
) {
    val reduced = com.example.ui.components.LocalReducedRendering.current
    val active = uiState.isListening || uiState.isThinking || uiState.isSpeaking ||
        uiState.aiActivityState != com.example.ai.AiActivityState.STANDBY ||
        uiState.liveDuplexState.isConnected
    val title = when {
        uiState.isListening -> uiState.liveTranscript.ifBlank { "నమస్కారం, చెప్పండి..." }
        uiState.isSpeaking -> uiState.streamingReply.ifBlank { uiState.lastAiReply }.ifBlank { "మాట్లాడుతున్నాను..." }
        uiState.aiActivityState == com.example.ai.AiActivityState.SEARCHING -> "తాజా సమాచారం వెతుకుతున్నాను..."
        uiState.isThinking -> uiState.streamingReply.ifBlank { "ఆలోచిస్తున్నాను..." }
        else -> "నమస్కారం, చెప్పండి..."
    }
    val detail = when {
        uiState.isListening -> "Listening to your voice..."
        uiState.isSpeaking -> "Speaking"
        uiState.aiActivityState == com.example.ai.AiActivityState.SEARCHING -> "Live web search"
        uiState.isThinking -> "Thinking"
        else -> "Voice assistant active"
    }
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    androidx.compose.foundation.layout.BoxWithConstraints(
        modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        val orbSize = minOf(maxWidth * 0.94f, maxHeight * 0.58f, 360.dp)
        Column(Modifier.fillMaxWidth().padding(bottom = 42.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        SapphireMicOrb(
            rawAmplitude = uiState.audioAmplitude,
            listeningState = uiState.aiActivityState,
            orbSize = orbSize,
            pureOrb = false,
            onOrbClick = {
                haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                viewModel.toggleVoiceListening()
            }
        )
        ParticleRibbonWaveform(isActive = uiState.isListening || uiState.isSpeaking || uiState.liveDuplexState.isConnected, audioAmplitude = uiState.audioAmplitude, height = 44.dp, modifier = Modifier.fillMaxWidth(0.84f))
        Text(if (active) uiState.liveDuplexState.statusText.takeIf { uiState.liveDuplexState.isConnected || uiState.liveDuplexState.isConnecting } ?: detail else "HEY JARVIS", color = OmegaColors.NeonCyan, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 2.sp)
        }
        androidx.compose.animation.AnimatedVisibility(
            visible = active,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp),
            enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(if (reduced) 0 else 180)),
            exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(if (reduced) 0 else 240))
        ) {
            Column(
                Modifier.fillMaxWidth(0.88f).omegaGlassCard(22.dp, highlighted = true).padding(horizontal = 18.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(title, color = OmegaColors.IceWhite, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(4.dp))
                Text(detail, color = OmegaColors.MutedSlate, fontSize = 12.sp, textAlign = TextAlign.Center)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
private fun androidx.compose.foundation.lazy.LazyListScope.conversationItems(
    uiState: PanduUiState,
    viewModel: PanduViewModel,
    onOpenCamera: () -> Unit,
    context: android.content.Context,
    promptDraft: String,
    onPromptChange: (String) -> Unit
) {
        // Attached Camera/Vision Preview
        uiState.visionBitmap?.let { bmp ->
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .omegaGlassCard(16.dp, highlighted = true)
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "Vision photo",
                        modifier = Modifier
                            .size(56.dp)
                            .clip(RoundedCornerShape(10.dp))
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "Vision image attached. Ask your question below.",
                        color = OmegaColors.IceWhite,
                        fontSize = 12.sp,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = { viewModel.clearVisionBitmap() }) {
                        Icon(Icons.Rounded.Clear, contentDescription = "Remove", tint = OmegaColors.MutedSlate)
                    }
                }
            }
        }

        // Direct Query / Voice Command Input Box
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = promptDraft,
                    onValueChange = onPromptChange,
                    label = { Text("Ask JARVIS") },
                    placeholder = { Text("Telugu or English", color = OmegaColors.MutedSlate) },
                    colors = omegaTextFieldColors(),
                    modifier = Modifier.weight(1f),
                    singleLine = true
                )
                IconButton(
                    onClick = onOpenCamera,
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(OmegaColors.SurfaceNavy)
                ) {
                    Icon(Icons.Rounded.CameraAlt, contentDescription = "Camera Vision", tint = OmegaColors.NeonCyan)
                }
                IconButton(
                    enabled = promptDraft.isNotBlank() && !uiState.isThinking,
                    onClick = {
                        if (promptDraft.isNotBlank()) {
                            val send = promptDraft
                            onPromptChange("")
                            viewModel.askAssistant(send)
                        }
                    },
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(OmegaColors.NeonBlue)
                ) {
                    Icon(Icons.Rounded.Send, contentDescription = "Send", tint = OmegaColors.IceWhite)
                }
            }
        }

        // Current Live Answer + Domain/Model Telemetry + Verified Web Sources
        if (uiState.lastAiReply.isNotBlank() || uiState.streamingReply.isNotBlank()) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .omegaGlassCard(18.dp)
                        .padding(14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${uiState.lastDomainLabel} • ${uiState.settings.intelligenceMode.label}",
                            color = OmegaColors.NeonCyan,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Clear",
                            color = OmegaColors.MutedSlate,
                            fontSize = 11.sp,
                            modifier = Modifier.clickable { viewModel.clearSessionContext() }
                        )
                    }
                    if (uiState.lastQuery.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text("You: ${uiState.lastQuery}", color = OmegaColors.MutedSlate, fontSize = 12.sp)
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = uiState.streamingReply.ifBlank { uiState.lastAiReply },
                        color = OmegaColors.IceWhite,
                        fontSize = 14.sp,
                        lineHeight = 20.sp
                    )
                    if (uiState.lastModelUsed.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "${uiState.lastModelUsed} • ${uiState.lastLatencyMs}ms",
                            color = OmegaColors.MutedSlate,
                            fontSize = 11.sp
                        )
                    }
                    if (uiState.lastSources.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            uiState.lastSources.take(5).forEach { src ->
                                Text(
                                    text = "🔗 ${src.title.take(28)}",
                                    color = OmegaColors.NeonCyan,
                                    fontSize = 11.sp,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(OmegaColors.ElevatedNavy)
                                        .clickable {
                                            runCatching {
                                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(src.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                            }
                                        }
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

}

// ---------------------------------------------------------------------------
// 2. DASHBOARD SCREEN (20 Real Measured Indicators -> Interactive Routing)
// ---------------------------------------------------------------------------
@Composable
fun DashboardTabScreen(uiState: PanduUiState, viewModel: PanduViewModel) {
    val core by MasterIntelligenceCore.snapshot.collectAsState()
    val ranking by GeminiModelSelectionPolicy.rankingDiagnostics.collectAsState()
    val budget by com.example.data.ApiQuotaTracker.modelBudgetDiagnostics.collectAsState()
    val page = uiState.settingsCategoryPage
    val selected = CoreDepartmentDirectory.engineForPage(page)
    val moduleIndex = if (page in 100 until 175) (page - 100) % 5 else null
    if (page == CoreDepartmentDirectory.SYSTEM_DETAILS) {
        SystemTelemetryScreen(uiState, viewModel)
        return
    }
    androidx.compose.runtime.LaunchedEffect(page) {
        if (page == CoreDepartmentDirectory.MODEL_DETAILS) com.example.data.ApiQuotaTracker.refreshModelBudgetDiagnostics()
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (page >= 0) item {
            OutlinedButton(onClick = { viewModel.navigateBack() }, modifier = Modifier.fillMaxWidth()) { Text("‹ Back") }
        }
        when {
            selected != null -> {
                val data = core.engines[selected]
                val readiness = com.example.ui.components.engineReadiness(selected, data, uiState, uiState.settings.onlineWakePriority)
                val areas = CoreDepartmentDirectory.featureAreas.getValue(selected)
                item {
                    Column(Modifier.fillMaxWidth().omegaGlassCard(20.dp).padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(selected.displayName, color = OmegaColors.NeonCyan, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                        Text(if (moduleIndex == null) "5 feature areas" else areas[moduleIndex], color = OmegaColors.IceWhite, fontSize = 15.sp)
                        Text("Engine readiness: " + readiness.name.replace('_', ' '), color = OmegaColors.MutedSlate, fontSize = 12.sp)
                        Text("Engine-level telemetry; individual feature readiness requires separate tests.", color = OmegaColors.MutedSlate, fontSize = 11.sp)
                        Text("Successful events: " + (data?.successCount ?: 0L) + "   Failed: " + (data?.failureCount ?: 0L), color = OmegaColors.IceWhite, fontSize = 12.sp)
                        Text("Average latency: " + (data?.emaLatencyMs?.takeIf { it > 0 }?.let { "$it ms" } ?: "Not measured"), color = OmegaColors.IceWhite, fontSize = 12.sp)
                        Text("Last event: " + com.example.security.DiagnosticRedaction.clean(data?.lastDetail ?: "No events"), color = OmegaColors.MutedSlate, fontSize = 11.sp)
                    }
                }
                if (moduleIndex == null) {
                    items(areas.size) { i ->
                        CoreDirectoryRow(areas[i], "Feature details", onClick = { viewModel.openCorePage(CoreDepartmentDirectory.modulePage(selected, i)) })
                    }
                } else {
                    item {
                        Column(Modifier.fillMaxWidth().omegaGlassCard(18.dp).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("CONFIGURATION & DIAGNOSTICS", color = OmegaColors.NeonCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            val evidence = coreFeatureEvidence(selected, moduleIndex, uiState, core)
                            evidence.forEach { (label, value) ->
                                Column(Modifier.fillMaxWidth().omegaGlassCard(12.dp).padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(label, color = OmegaColors.MutedSlate, fontSize = 11.sp)
                                    Text(value, color = OmegaColors.IceWhite, fontSize = 13.sp)
                                }
                            }
                            Text("Observed values and configuration are not individual functional test results.", color = OmegaColors.MutedSlate, fontSize = 11.sp)
                            if (selected == EngineId.AI_BRAIN && moduleIndex == 1 || selected == EngineId.API && moduleIndex in 2..4) {
                                OutlinedButton(onClick = { viewModel.openCorePage(CoreDepartmentDirectory.MODEL_DETAILS) }, modifier = Modifier.fillMaxWidth()) { Text("Model ranking & quota") }
                            }
                            OutlinedButton(onClick = {
                                when (selected) {
                                    EngineId.VOICE -> viewModel.openSettingsPage(if (moduleIndex == 1) 9 else 1)
                                    EngineId.SPEECH_RECOGNITION -> viewModel.openSettingsPage(1)
                                    EngineId.AI_BRAIN -> viewModel.openSettingsPage(2)
                                    EngineId.API, EngineId.INTERNET_SEARCH -> viewModel.openSettingsPage(0)
                                    EngineId.MOBILE_CONTROL, EngineId.VISION, EngineId.AUTOMATION -> viewModel.navigateTo(JarvisTab.CONTROL)
                                    EngineId.UI_RENDERING -> viewModel.openSettingsPage(10)
                                    EngineId.BATTERY -> viewModel.openSettingsPage(3)
                                    EngineId.BACKGROUND -> viewModel.openSettingsPage(if (moduleIndex == 1 || moduleIndex == 2) 8 else 3)
                                    EngineId.SECURITY -> viewModel.openSettingsPage(if (moduleIndex == 1) 4 else if (moduleIndex == 4) 6 else 5)
                                    else -> viewModel.openSettingsPage(11)
                                }
                            }, modifier = Modifier.fillMaxWidth()) { Text("Open existing controls") }
                            OutlinedButton(onClick = { viewModel.refreshSystemMetrics() }, modifier = Modifier.fillMaxWidth()) { Text("Refresh telemetry") }
                            OutlinedButton(onClick = { viewModel.openSettingsPage(11) }, modifier = Modifier.fillMaxWidth()) { Text("Diagnostics & error logs") }
                        }
                    }
                }
            }
            page == CoreDepartmentDirectory.MODEL_DETAILS -> {
                item { Text("ADAPTIVE MODEL RANKING", color = OmegaColors.NeonCyan, fontSize = 18.sp, fontWeight = FontWeight.Bold) }
                item {
                    Column(Modifier.fillMaxWidth().omegaGlassCard(18.dp).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Last used: " + uiState.lastModelUsed.ifBlank { "Not measured" }, color = OmegaColors.IceWhite, fontSize = 14.sp)
                        Text(ranking, color = OmegaColors.IceWhite, fontSize = 12.sp)
                        Text("Transport success and latency are not factual accuracy.", color = OmegaColors.MutedSlate, fontSize = 11.sp)
                        OutlinedButton(onClick = { com.example.data.ApiQuotaTracker.refreshModelBudgetDiagnostics() }, modifier = Modifier.fillMaxWidth()) { Text("Refresh local quotas") }
                    }
                }
                items(budget.lines().size) { i ->
                    Text(budget.lines()[i], modifier = Modifier.fillMaxWidth().omegaGlassCard(12.dp).padding(12.dp), color = OmegaColors.MutedSlate, fontSize = 12.sp)
                }
            }
            page == CoreDepartmentDirectory.SUPERVISION_DETAILS -> {
                item { Text("SUPERVISION", color = OmegaColors.NeonCyan, fontSize = 18.sp, fontWeight = FontWeight.Bold) }
                item {
                    Column(Modifier.fillMaxWidth().omegaGlassCard(18.dp).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Guardian • Health monitoring", color = OmegaColors.IceWhite, fontWeight = FontWeight.Bold)
                        Text("Observed engines: " + core.engines.values.count { it.updatedAtMs > 0L } + "/15", color = OmegaColors.MutedSlate)
                        core.engines.values.filter { it.consecutiveFailures > 0 }.sortedByDescending { it.consecutiveFailures }.forEach {
                            Text(it.engine.displayName + ": " + com.example.ai.GuardianPolicy.risk(it), color = OmegaColors.AmberWarn, fontSize = 12.sp)
                        }
                        Text("Self-Healing • Circuit isolation", color = OmegaColors.IceWhite, fontWeight = FontWeight.Bold)
                        Text("Isolated: " + core.isolatedEngineCount + " • Expired circuit reset does not prove recovery", color = OmegaColors.MutedSlate)
                        Text("Evolution • Adaptive model selection", color = OmegaColors.IceWhite, fontWeight = FontWeight.Bold)
                        Text(ranking, color = OmegaColors.MutedSlate, fontSize = 12.sp)
                        Text("Resource budget: " + core.budget.label, color = OmegaColors.NeonCyan)
                        Text(core.lastSelfTestSummary, color = OmegaColors.MutedSlate, fontSize = 11.sp)
                        OutlinedButton(onClick = { viewModel.inspectCoreHealth() }, modifier = Modifier.fillMaxWidth()) { Text("Inspect core health") }
                        OutlinedButton(onClick = { viewModel.openSettingsPage(11) }, modifier = Modifier.fillMaxWidth()) { Text("Open diagnostic logs") }
                    }
                }
                item { Text("RECENT SUPERVISION EVENTS", color = OmegaColors.NeonCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                items(core.supervisionEvents.asReversed()) { event ->
                    Column(Modifier.fillMaxWidth().omegaGlassCard(12.dp).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(event.stage + " • " + event.engine.displayName, color = OmegaColors.IceWhite, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        Text(event.detail, color = OmegaColors.MutedSlate, fontSize = 12.sp)
                        Text(java.text.DateFormat.getDateTimeInstance().format(java.util.Date(event.timeMs)), color = OmegaColors.MutedSlate, fontSize = 10.sp)
                    }
                }
            }
            else -> {
                item {
                    Column(Modifier.fillMaxWidth().omegaGlassCard(22.dp, highlighted = true).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("ABSOLUTE INTELLIGENCE", color = OmegaColors.NeonCyan, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                        Text("15 engines • 75 feature areas", color = OmegaColors.IceWhite, fontSize = 14.sp)
                        Text("Budget: " + core.budget.label + " • Isolated: " + core.isolatedEngineCount, color = OmegaColors.MutedSlate, fontSize = 12.sp)
                    }
                }
                item { CoreDirectoryRow("Supervision", "Guardian • Self-Healing • Evolution", onClick = { viewModel.openCorePage(CoreDepartmentDirectory.SUPERVISION_DETAILS) }) }
                item { CoreDirectoryRow("Model ranking & quota", "Adaptive selection • Local estimates", onClick = { viewModel.openCorePage(CoreDepartmentDirectory.MODEL_DETAILS) }) }
                CoreDepartmentDirectory.departments.forEach { (heading, ids) ->
                    item { Text(heading, modifier = Modifier.padding(top = 8.dp), color = OmegaColors.NeonCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                    items(ids.chunked(2)) { pair ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            pair.forEach { id ->
                                val ready = com.example.ui.components.engineReadiness(id, core.engines[id], uiState, uiState.settings.onlineWakePriority)
                                Column(Modifier.weight(1f).height(116.dp).omegaGlassCard(16.dp).clickable { viewModel.openCorePage(CoreDepartmentDirectory.enginePage(id)) }.padding(12.dp), verticalArrangement = Arrangement.SpaceBetween) {
                                    Text(id.displayName.removeSuffix(" Engine"), color = OmegaColors.IceWhite, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Text("5 feature areas", color = OmegaColors.MutedSlate, fontSize = 11.sp)
                                    Text(ready.name.replace('_', ' '), color = if (ready == EngineReadiness.READY) OmegaColors.EmeraldLive else OmegaColors.MutedSlate, fontSize = 10.sp, maxLines = 2)
                                }
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
                item { CoreDirectoryRow("System telemetry", "Battery • Memory • Network • Existing indicators", onClick = { viewModel.openCorePage(CoreDepartmentDirectory.SYSTEM_DETAILS) }) }
                item { CoreDirectoryRow("Device controls", "Manual fallback • Existing voice commands unchanged", onClick = { viewModel.navigateTo(JarvisTab.CONTROL) }) }
            }
        }
        item { Spacer(Modifier.height(12.dp)) }
    }
}

private fun coreFeatureEvidence(id: EngineId, index: Int, state: PanduUiState, core: com.example.ai.MasterCoreSnapshot): List<Pair<String, String>> {
    fun ms(value: Long) = if (value > 0L) "$value ms" else "Not measured"
    fun on(value: Boolean) = if (value) "Enabled" else "Disabled"
    val data = core.engines[id]
    val values = when (id) {
        EngineId.VOICE -> listOf("Voice output" to state.ttsStatusNote, "Language" to state.settings.languageTag, "Playback" to if (state.isSpeaking) "Speaking" else "Idle", "Last acknowledgement" to ms(state.measuredAckLatencyMs), "Recovery events" to (data?.failureCount ?: 0L).toString())
        EngineId.AI_BRAIN -> listOf("Last domain" to state.lastDomainLabel, "Last model" to state.lastModelUsed.ifBlank { "Not used" }, "Reasoning mode" to state.settings.intelligenceMode.label, "Context usage" to "Per-request token budget enforced", "Runtime verification" to if ((data?.verifiedAtMs ?: 0L) > 0L) "Hook observed" else "Unverified")
        EngineId.API -> listOf("Network" to state.networkLabel, "Enabled slots" to state.slots.count { it.enabled }.toString(), "Active model" to state.lastModelUsed.ifBlank { "Not used" }, "Quota" to "Open model quota ledger", "Average HTTP latency" to ms(state.telemetry.averageLatencyMs))
        EngineId.SPEECH_RECOGNITION -> listOf("Microphone permission" to on(state.micPermGranted), "Configured language" to state.settings.languageTag, "PCM noise measurement" to "Not measured", "Speech diagnostics" to state.voiceDiagNote, "Failed events" to (data?.failureCount ?: 0L).toString())
        EngineId.MOBILE_CONTROL -> listOf("Installed launcher apps" to state.installedApps.size.toString(), "Accessibility" to on(state.accessibilityConnected), "Flashlight" to on(state.flashlightOn), "Media volume" to (state.mediaVolumePercent.toString() + "%"), "Failures" to (data?.failureCount ?: 0L).toString())
        EngineId.VISION -> listOf("Camera permission" to on(state.cameraPermGranted), "Captured image" to if (state.visionBitmap != null) "Present" else "None", "Vision analysis" to "Requires image test", "Vision interpretation" to "Requires functional verification", "Free RAM" to if (state.ramTotalMb > 0) "${state.ramFreeMb} MB" else "Not measured")
        EngineId.INTERNET_SEARCH -> listOf("Grounding" to on(state.settings.webSearchGrounding), "Network" to state.networkLabel, "Last source count" to state.lastSources.size.toString(), "Source ranking" to "Requires source verification", "Failed events" to (data?.failureCount ?: 0L).toString())
        EngineId.UI_RENDERING -> listOf("Home Orb" to "Existing renderer preserved", "Current page" to state.currentTab.label, "Motion settings" to "Open Appearance", "Frame timing" to "Not measured", "Rendering recovery" to "Requires runtime verification")
        EngineId.BATTERY -> listOf("Battery" to if ((data?.updatedAtMs ?: 0L) > 0L) "${core.resources.batteryPercent}%" else "Not measured", "Wake lock" to "Requires service diagnostics", "Battery unrestricted" to on(state.batteryOptIgnored), "Thermal" to if ((data?.updatedAtMs ?: 0L) == 0L) "Not measured" else if (core.resources.thermalSevere) "Severe" else "Below severe", "Compute budget" to core.budget.label)
        EngineId.BACKGROUND -> listOf("Service" to state.bgServiceStatus, "Offline wake preference" to on(state.settings.wakeWordEnabled), "Screen-lock preference" to on(state.settings.screenLockWakeEnabled), "Mic permission" to on(state.micPermGranted), "Failure events" to (data?.failureCount ?: 0L).toString())
        EngineId.SECURITY -> listOf("Credential storage" to "Encrypted slots", "Microphone permission" to on(state.micPermGranted), "Microphone privacy mute" to on(state.settings.micPrivacyMuted), "Confirm sensitive actions" to on(state.settings.confirmSensitiveActions), "Release integrity" to "Open signed release information")
        EngineId.RECOVERY -> listOf("Isolated engines" to core.isolatedEngineCount.toString(), "Recent faults" to core.supervisionEvents.count { it.stage == "Guardian" }.toString(), "Isolation" to data?.health?.label.orEmpty(), "Cooldown" to "Automatic expiry; not proof of recovery", "Verification" to core.lastSelfTestSummary)
        EngineId.AUTOMATION -> listOf("Saved schedules" to state.routines.size.toString(), "Trigger permission" to "Open device controls", "Queue" to "Open device controls", "Execution" to "Requires action test", "Failed events" to (data?.failureCount ?: 0L).toString())
        EngineId.PERFORMANCE -> listOf("CPU cores" to core.resources.cpuCores.toString(), "Free RAM" to if (state.ramTotalMb > 0) "${state.ramFreeMb} MB" else "Not measured", "Network" to state.networkLabel, "Adaptive thread budget" to MasterIntelligenceCore.adaptiveThreadCount().toString(), "Cache" to "Bounded memory cache")
        EngineId.TESTING -> listOf("Functional tests" to "Device verification required", "Regression tests" to "See GitHub CI", "Stability" to "10-minute device test required", "Ack scheduling latency" to ms(state.measuredAckLatencyMs), "Last inspection" to core.lastSelfTestSummary)
    }
    return listOf(values[index], "Engine risk signal" to (data?.let { com.example.ai.GuardianPolicy.risk(it) } ?: "No observations"))
}

@Composable
private fun CoreDirectoryRow(title: String, subtitle: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 72.dp).omegaGlassCard(16.dp).clickable(onClick = onClick).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, color = OmegaColors.IceWhite, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = OmegaColors.MutedSlate, fontSize = 11.sp)
        }
        Text("›", color = OmegaColors.NeonCyan, fontSize = 22.sp)
    }
}

@Composable
private fun SystemTelemetryScreen(
    uiState: PanduUiState,
    viewModel: PanduViewModel
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("SYSTEM TELEMETRY", color = OmegaColors.IceWhite, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text("${uiState.indicators.size} indicators • Tap a tile to configure", color = OmegaColors.MutedSlate, fontSize = 12.sp)
                }
                OutlinedButton(colors = ButtonDefaults.outlinedButtonColors(contentColor = OmegaColors.NeonCyan), onClick = { viewModel.refreshSystemMetrics() }) {
                    Text("Refresh", color = OmegaColors.NeonCyan, fontSize = 12.sp)
                }
            }
        }

        item { OutlinedButton(onClick = { viewModel.navigateBack() }, modifier = Modifier.fillMaxWidth()) { Text("‹ Back to Core") } }
        item { MicTelemetryPanels(uiState) }
        item { MicEngineCommandCenter(viewModel, detailed = true) }
        item { Text("SYSTEM DETAILS", color = OmegaColors.NeonCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
        items(uiState.indicators.filterNot { it.id in setOf("14", "15") }.chunked(2)) { pair ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                pair.forEach { ind ->
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .omegaGlassCard(cornerRadius = 16.dp, highlighted = ind.healthy)
                            .clickable {
                                if (ind.targetTab == JarvisTab.SETTINGS && ind.settingsPage >= 0) {
                                    viewModel.openSettingsPage(ind.settingsPage)
                                } else {
                                    viewModel.navigateTo(ind.targetTab)
                                }
                            }
                            .padding(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(ind.title, color = OmegaColors.MutedSlate, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(if (ind.healthy) OmegaColors.EmeraldLive else OmegaColors.AmberWarn)
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(ind.value, color = OmegaColors.IceWhite, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(ind.detail, color = OmegaColors.NeonCyan, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        item { Spacer(Modifier.height(10.dp)) }
    }
}

// ---------------------------------------------------------------------------
// 3. GEMINI CHAT & INTELLIGENCE
// ---------------------------------------------------------------------------
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiBrainTabScreen(
    uiState: PanduUiState,
    viewModel: PanduViewModel,
    onOpenCamera: () -> Unit
) {
    val s = uiState.settings
    val context = LocalContext.current
    var promptDraft by rememberSaveable { mutableStateOf("") }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Column(Modifier.fillMaxWidth().omegaGlassCard(18.dp).padding(12.dp)) {
                val model = uiState.activeBrainModel
                Text("Active: ${model.modelId.ifBlank { "Not connected yet" }}", color = OmegaColors.NeonCyan, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                if (model.shiftReason.isNotBlank()) {
                    Text("Shifted to ${model.modelId} · ${model.shiftReason}", color = OmegaColors.EmeraldLive, fontSize = 11.sp,
                        modifier = Modifier.padding(top = 5.dp).clip(RoundedCornerShape(12.dp)).background(OmegaColors.EmeraldLive.copy(alpha = 0.12f)).padding(horizontal = 10.dp, vertical = 6.dp))
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { viewModel.stopAllActivity(); viewModel.clearSessionContext(); promptDraft = "" }, modifier = Modifier.weight(1f)) { Text("New chat") }
                OutlinedButton(onClick = {
                    context.getSystemService(android.content.ClipboardManager::class.java)?.setPrimaryClip(android.content.ClipData.newPlainText("JARVIS reply", uiState.lastAiReply))
                }, enabled = uiState.lastAiReply.isNotBlank(), modifier = Modifier.weight(1f)) { Text("Copy reply") }
            }
        }
        conversationItems(uiState, viewModel, onOpenCamera, context, promptDraft) { promptDraft = it }
        item {
            Column(Modifier.fillMaxWidth().omegaGlassCard(18.dp).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("MASTER INTELLIGENCE", color = OmegaColors.IceWhite, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text("Task routing • Model fallback • Quota protection", color = OmegaColors.MutedSlate, fontSize = 12.sp)
                Text(if (s.allowPaidModels) "Paid models explicitly authorized" else "Free-model protection active", color = OmegaColors.NeonCyan, fontSize = 12.sp)
                BrainToggleRow("Live Internet Search", s.webSearchGrounding) { checked ->
                    viewModel.updateSettings { it.copy(webSearchGrounding = checked) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { viewModel.openSettingsPage(0) }, modifier = Modifier.weight(1f)) { Text("Gemini API") }
                    OutlinedButton(onClick = { viewModel.openSettingsPage(2) }, modifier = Modifier.weight(1f)) { Text("AI Health") }
                }
            }
        }
        item { Spacer(Modifier.height(10.dp)) }
    }
}

// ---------------------------------------------------------------------------
// 4. HANDS-FREE VOICE & LOCAL WAKE
// ---------------------------------------------------------------------------
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VoiceTabScreen(
    uiState: PanduUiState,
    viewModel: PanduViewModel
) {
    val s = uiState.settings
    val page = uiState.settingsCategoryPage
    if (page in setOf(1, 8, 9)) {
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Text("← All Voice Controls", color = OmegaColors.NeonCyan, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clickable { viewModel.navigateTo(JarvisTab.VOICE) }.padding(12.dp))
            }
            item {
                when (page) {
                    1 -> VoicePreferencesSection(uiState, viewModel)
                    8 -> WakeSettingsSection(uiState, viewModel)
                    9 -> Column(Modifier.fillMaxWidth().omegaGlassCard(20.dp).padding(14.dp)) { OfflineHdVoiceSettings(uiState, viewModel) }
                    else -> Unit
                }
            }
            item { Spacer(Modifier.height(12.dp)) }
        }
        return
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Column(Modifier.fillMaxWidth().omegaGlassCard(22.dp).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("HANDS-FREE COMMAND CENTER", color = OmegaColors.IceWhite, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    SapphireMicOrb(rawAmplitude = uiState.audioAmplitude, listeningState = uiState.aiActivityState,
                        orbSize = 112.dp, pureOrb = true, onOrbClick = { viewModel.toggleVoiceListening() })
                }
                ParticleRibbonWaveform(
                    isActive = uiState.isListening || uiState.isSpeaking || uiState.liveDuplexState.isConnected,
                    audioAmplitude = uiState.audioAmplitude, height = 56.dp
                )
                val live = uiState.liveDuplexState
                val listening = uiState.isListening || live.isConnected || live.isConnecting
                Text(if (live.isConnected || live.isConnecting || live.error != null) live.error ?: live.statusText else uiState.voiceDiagNote,
                    color = OmegaColors.MutedSlate, fontSize = 12.sp)
                BrainToggleRow("Listen now", listening) { checked ->
                    if (checked != listening) viewModel.toggleVoiceListening()
                }
            }
        }
        item {
            Column(Modifier.fillMaxWidth().omegaGlassCard(22.dp).padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Voice & Neural Intelligence", color = OmegaColors.IceWhite, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text(uiState.ttsStatusNote, color = OmegaColors.MutedSlate, fontSize = 12.sp)
                Text("Wake: ${uiState.bgServiceStatus}", color = OmegaColors.NeonCyan, fontSize = 12.sp)
                OutlinedButton(onClick = { viewModel.openSettingsPage(1) }, modifier = Modifier.fillMaxWidth()) { Text("Voice & Language") }
                OutlinedButton(onClick = { viewModel.openSettingsPage(8) }, modifier = Modifier.fillMaxWidth()) { Text("Wake & Listening") }
                OutlinedButton(onClick = { viewModel.openSettingsPage(9) }, modifier = Modifier.fillMaxWidth()) { Text("Voice Preview") }
                OutlinedButton(onClick = { viewModel.openSettingsPage(5) }, modifier = Modifier.fillMaxWidth()) { Text("Privacy & Data Shield") }
                OutlinedButton(onClick = { viewModel.openSettingsPage(3) }, modifier = Modifier.fillMaxWidth()) { Text("Background Service") }
                OutlinedButton(onClick = { viewModel.navigateTo(JarvisTab.CONTROL) }, modifier = Modifier.fillMaxWidth()) { Text("Supported Device Commands") }
                Text("Examples: Turn on flashlight • Set volume to 50% • Open camera • Search the web", color = OmegaColors.MutedSlate, fontSize = 12.sp)
            }
        }

        // Gemini Live duplex models
        item {
            Column(modifier = Modifier.fillMaxWidth().omegaGlassCard(18.dp).padding(14.dp)) {
                Text("Live Voice Conversation Engines", color = OmegaColors.IceWhite, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                ModelCatalogPolicy.REQUESTED_VOICE_MODELS.filter { it.provider == "GEMINI" && it.officialId != "gemini-3.5-transcribe-live" }.forEach { vm ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (s.geminiLiveVoiceModel == vm.officialId) OmegaColors.NeonBlue.copy(alpha = 0.2f) else OmegaColors.ElevatedNavy)
                            .clickable {
                                viewModel.updateSettings { it.copy(geminiLiveVoiceModel = vm.officialId) }
                            }
                            .padding(10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${vm.displayName} (${vm.officialId})", color = OmegaColors.IceWhite, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Text(vm.verifiedRole, color = OmegaColors.MutedSlate, fontSize = 11.sp)
                        }
                        Text(vm.provider, color = OmegaColors.NeonCyan, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.height(6.dp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = { viewModel.toggleLiveSession() },
                        colors = ButtonDefaults.buttonColors(containerColor = if (uiState.liveDuplexState.isConnected) OmegaColors.CrimsonErr else OmegaColors.NeonBlue),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(if (uiState.liveDuplexState.isConnected || uiState.liveDuplexState.isConnecting) "Stop Gemini Live" else "Start Gemini Live", fontSize = 12.sp)
                    }
                }
            }
        }
        item { Spacer(Modifier.height(10.dp)) }
    }
}

// ---------------------------------------------------------------------------
// 5. CONTROL SCREEN (Apps, Hardware, Calls/SMS, Accessibility, Notifications, Schedule, Vision)
// ---------------------------------------------------------------------------
@Composable
fun ControlTabScreen(
    uiState: PanduUiState,
    viewModel: PanduViewModel,
    onOpenCamera: () -> Unit
) {
    var appFilter by remember { mutableStateOf("") }
    var callTarget by remember { mutableStateOf("") }
    var smsBody by remember { mutableStateOf("") }
    var volSlider by remember(uiState.mediaVolumePercent) { mutableFloatStateOf(uiState.mediaVolumePercent.toFloat()) }
    var schedName by remember { mutableStateOf("Night Torch Off") }
    var schedHour by remember { mutableStateOf("22") }
    var schedMinute by remember { mutableStateOf("30") }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Flashlight & Volume Control
        item {
            Column(modifier = Modifier.fillMaxWidth().omegaGlassCard(18.dp).padding(14.dp)) {
                Text("DEVICE CONTROL", color = OmegaColors.IceWhite, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = { viewModel.toggleFlashlight(!uiState.flashlightOn) },
                        colors = ButtonDefaults.buttonColors(containerColor = if (uiState.flashlightOn) OmegaColors.NeonCyan else OmegaColors.NeonBlue),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.FlashlightOn, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (uiState.flashlightOn) "Flashlight ON" else "Flashlight OFF")
                    }
                    OutlinedButton(colors = ButtonDefaults.outlinedButtonColors(contentColor = OmegaColors.NeonCyan), onClick = onOpenCamera, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Rounded.CameraAlt, contentDescription = null, tint = OmegaColors.NeonCyan, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Camera", color = OmegaColors.NeonCyan)
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text("Media Volume: ${volSlider.toInt()}%", color = OmegaColors.IceWhite, fontSize = 12.sp)
                Slider(
                    value = volSlider,
                    onValueChange = { volSlider = it },
                    onValueChangeFinished = { viewModel.setMediaVolume(volSlider.toInt()) },
                    valueRange = 0f..100f,
                    colors = SliderDefaults.colors(thumbColor = OmegaColors.NeonCyan, activeTrackColor = OmegaColors.NeonBlue)
                )
            }
        }

        // Open Applications
        item {
            Column(modifier = Modifier.fillMaxWidth().omegaGlassCard(18.dp).padding(14.dp)) {
                Text("Open Applications (${uiState.installedApps.size})", color = OmegaColors.IceWhite, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = appFilter,
                    onValueChange = { appFilter = it },
                    placeholder = { Text("Search installed app...", color = OmegaColors.MutedSlate) },
                    colors = omegaTextFieldColors(),
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                Spacer(Modifier.height(8.dp))
                val matching = uiState.installedApps.filter {
                    appFilter.isBlank() || it.label.contains(appFilter, ignoreCase = true)
                }.take(6)
                matching.forEach { app ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(OmegaColors.ElevatedNavy)
                            .clickable { viewModel.launchAppByName(app.label) }
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(app.label, color = OmegaColors.IceWhite, fontSize = 13.sp)
                        Text("OPEN", color = OmegaColors.NeonCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.height(6.dp))
                }
            }
        }

        // Calls & Messages (with confirmation)
        item {
            Column(modifier = Modifier.fillMaxWidth().omegaGlassCard(18.dp).padding(14.dp)) {
                Text("Confirmed Calls & SMS", color = OmegaColors.IceWhite, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = callTarget,
                    onValueChange = { callTarget = it },
                    label = { Text("Contact Name or Number") },
                    colors = omegaTextFieldColors(),
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = smsBody,
                    onValueChange = { smsBody = it },
                    label = { Text("SMS Draft Message (Optional)") },
                    colors = omegaTextFieldColors(),
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = { if (callTarget.isNotBlank()) viewModel.dialContact(callTarget) },
                        colors = ButtonDefaults.buttonColors(containerColor = OmegaColors.NeonBlue),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.Phone, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Open Dialer")
                    }
                    OutlinedButton(colors = ButtonDefaults.outlinedButtonColors(contentColor = OmegaColors.NeonCyan), 
                        onClick = { if (callTarget.isNotBlank()) viewModel.openSmsDraft(callTarget, smsBody) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("SMS Draft", color = OmegaColors.NeonCyan)
                    }
                }
            }
        }

        // Accessibility Automation & Vision
        item {
            Column(modifier = Modifier.fillMaxWidth().omegaGlassCard(18.dp, highlighted = uiState.accessibilityConnected).padding(14.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("VISION & AUTOMATION", color = OmegaColors.IceWhite, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Text(
                        if (uiState.accessibilityConnected) "ACTIVE" else "OFF",
                        color = if (uiState.accessibilityConnected) OmegaColors.EmeraldLive else OmegaColors.AmberWarn,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(colors = ButtonDefaults.outlinedButtonColors(contentColor = OmegaColors.NeonCyan), onClick = { viewModel.openAccessibilitySettings() }, modifier = Modifier.weight(1f)) {
                        Text("Accessibility Settings", color = OmegaColors.NeonCyan, fontSize = 12.sp)
                    }
                    Button(
                        onClick = { viewModel.captureScreenVisionAndAsk() },
                        colors = ButtonDefaults.buttonColors(containerColor = OmegaColors.NeonBlue),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.Visibility, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Analyze Screen", fontSize = 12.sp)
                    }
                }
            }
        }

        // Smart Notifications
        item {
            Column(modifier = Modifier.fillMaxWidth().omegaGlassCard(18.dp).padding(14.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Smart Notifications (${uiState.unreadNotifCount})", color = OmegaColors.IceWhite, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Text(
                        if (uiState.notificationAccessGranted) "Connected" else "Grant Access",
                        color = OmegaColors.NeonCyan,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.clickable { viewModel.openNotificationListenerSettings() }
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(NotificationInbox.formatForAgent(4), color = OmegaColors.MutedSlate, fontSize = 12.sp)
            }
        }

        // Scheduled Automations
        item {
            Column(modifier = Modifier.fillMaxWidth().omegaGlassCard(18.dp).padding(14.dp)) {
                Text("Scheduled Automation", color = OmegaColors.IceWhite, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(value = schedName, onValueChange = { schedName = it }, label = { Text("Name") }, colors = omegaTextFieldColors(), modifier = Modifier.weight(2f), singleLine = true)
                    OutlinedTextField(value = schedHour, onValueChange = { schedHour = it.filter(Char::isDigit).take(2) }, label = { Text("HH") }, colors = omegaTextFieldColors(), modifier = Modifier.weight(1f), singleLine = true)
                    OutlinedTextField(value = schedMinute, onValueChange = { schedMinute = it.filter(Char::isDigit).take(2) }, label = { Text("MM") }, colors = omegaTextFieldColors(), modifier = Modifier.weight(1f), singleLine = true)
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = { viewModel.saveFlashlightSchedule(schedName, schedHour.toIntOrNull() ?: 22, schedMinute.toIntOrNull() ?: 30, turnOn = false) },
                        colors = ButtonDefaults.buttonColors(containerColor = OmegaColors.NeonBlue),
                        modifier = Modifier.weight(1f)
                    ) { Text("Schedule Torch OFF") }
                    OutlinedButton(colors = ButtonDefaults.outlinedButtonColors(contentColor = OmegaColors.NeonCyan), 
                        onClick = { viewModel.saveFlashlightSchedule(schedName, schedHour.toIntOrNull() ?: 6, schedMinute.toIntOrNull() ?: 0, turnOn = true) },
                        modifier = Modifier.weight(1f)
                    ) { Text("Torch ON", color = OmegaColors.NeonCyan) }
                }
                uiState.routines.forEach { r ->
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(OmegaColors.ElevatedNavy).padding(10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(r.name, color = OmegaColors.IceWhite, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            Text(r.actionsSummary, color = OmegaColors.MutedSlate, fontSize = 11.sp)
                        }
                        Text("Run", color = OmegaColors.NeonCyan, fontSize = 12.sp, modifier = Modifier.clickable { viewModel.runRoutineByName(r.name) }.padding(end = 10.dp))
                        Text("Del", color = OmegaColors.CrimsonErr, fontSize = 12.sp, modifier = Modifier.clickable { viewModel.deleteRoutine(r.id, r.name) })
                    }
                }
            }
        }
        item { Spacer(Modifier.height(10.dp)) }
    }
}

@Composable
fun BrainToggleRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = OmegaColors.IceWhite, fontSize = 13.sp, modifier = Modifier.weight(1f))
        CosmicSwitch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
