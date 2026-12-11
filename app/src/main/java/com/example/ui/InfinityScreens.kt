package com.example.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.key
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import kotlinx.coroutines.launch
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ai.EngineId
import com.example.ai.MasterIntelligenceCore
import com.example.ui.components.SapphireMicOrb
import com.example.ui.theme.OmegaColors
import com.example.ui.theme.omegaGlassCard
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
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val friday = uiState.settings.activePersona.displayName.equals("FRIDAY", ignoreCase = true)
    androidx.compose.foundation.layout.BoxWithConstraints(
        modifier = Modifier.fillMaxSize().background(Color.Black),
        contentAlignment = Alignment.Center
    ) {
        Box(Modifier.matchParentSize().pointerInput(viewModel) {
            detectTapGestures(onLongPress = { viewModel.navigateTo(JarvisTab.SETTINGS) })
        }.semantics {
            onLongClick(label = "Open settings") {
                viewModel.navigateTo(JarvisTab.SETTINGS)
                true
            }
        })
        SapphireMicOrb(
            rawAmplitude = uiState.audioAmplitude,
            listeningState = uiState.aiActivityState,
            orbSize = minOf(maxWidth * 0.82f, maxHeight, 300.dp),
            pureOrb = false,
            neuralMatrix = true,
            fridayIdentity = friday,
            onOrbClick = {
                haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                if (uiState.isListening || uiState.isSpeaking || uiState.isThinking ||
                    uiState.liveDuplexState.isConnected || uiState.liveDuplexState.isConnecting) {
                    viewModel.stopAllActivity()
                } else viewModel.toggleVoiceListening()
            }
        )
    }
}

/** Expire recent-completion indicators independently of voice or animation activity. */
internal fun neuralEventRemainingMs(eventAtMs: Long, nowMs: Long): Long {
    if (eventAtMs <= 0L || nowMs < eventAtMs) return 0L
    return (2000L - (nowMs - eventAtMs)).coerceIn(0L, 2000L)
}

/** Reserve room for status panels, navigation and waveform; scroll remains available for accessibility and replies. */
internal fun neuralPortraitOrbSize(widthDp: Float, heightDp: Float, replyVisible: Boolean): Float {
    val width = widthDp.takeIf { it.isFinite() && it > 0f } ?: 320f
    val height = heightDp.takeIf { it.isFinite() && it > 0f } ?: 480f
    val reserved = if (replyVisible) 330f else 260f
    return minOf(width * 0.70f, height - reserved, 200f).coerceAtLeast(96f)
}

@OptIn(ExperimentalLayoutApi::class)
private fun androidx.compose.foundation.lazy.LazyListScope.conversationItems(
    uiState: PanduUiState,
    viewModel: PanduViewModel,
    context: android.content.Context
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
                            text = uiState.lastModelUsed,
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
fun DashboardTabScreen(uiState: PanduUiState, viewModel: PanduViewModel, onOpenCamera: () -> Unit) {
    val core by MasterIntelligenceCore.snapshot.collectAsState()
    val scores = com.example.ai.OmegaSupremeOrchestrator.scoreboard(core)
    androidx.compose.runtime.LaunchedEffect(Unit) { viewModel.refreshSystemMetrics() }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Column(Modifier.fillMaxWidth().omegaGlassCard(20.dp).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)) {
                val ready = scores.count { it.total > 0 && it.healthy == it.total }
                Text("OMEGA SUPREME • " + ready + "/" + scores.size + " HEALTHY GROUPS", color = OmegaColors.NeonCyan, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                val verified = core.engines.values.count { it.verifiedAtMs > 0L }
                Text("Runtime verification hooks: " + verified + "/" + EngineId.entries.size +
                    " • Isolated: " + core.isolatedEngineCount, color = OmegaColors.MutedSlate, fontSize = 11.sp)
                Text("Telemetry is not proof of every feature working.", color = OmegaColors.MutedSlate, fontSize = 10.sp)
                Text(core.budget.label, color = OmegaColors.AmberWarn, fontSize = 11.sp)
                scores.chunked(2).forEach { group ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        group.forEach { score ->
                            Text("${score.pillar.label} · ${score.healthy}/${score.total}",
                                modifier = Modifier.weight(1f), color = OmegaColors.IceWhite, fontSize = 11.sp)
                        }
                        if (group.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
        item { DeviceHealthCard(uiState, viewModel::refreshSystemMetrics, viewModel::openUsageAccessSettings) }
        item { CoreDirectoryRow("Advanced settings", "Engine details, tools and diagnostics") { viewModel.openSettingsPage(14) } }
        item { Spacer(Modifier.height(12.dp)) }
    }
}

/** IDs 191-200, 219-232, 240, 242, 245-257, 267-274, 278: Real-Time Command Center, Seven-Layer Access Visualizer, Reorderable Bento Tiles & Telemetry Graph. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CommandCenterBentoCard(
    core: com.example.ai.MasterCoreSnapshot,
    uiState: PanduUiState,
    viewModel: PanduViewModel
) {
    val context = LocalContext.current
    val commandState by com.example.ai.AutomationWorkflowCompiler.stateFlow.collectAsState()
    val previousProgress = remember(context) {
        com.example.ai.AutomationWorkflowCompiler.readPersistedProgress(context)
    }
    var managedOwner by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(context) {
        while (true) {
            managedOwner = runCatching {
                val dpm = context.getSystemService(android.app.admin.DevicePolicyManager::class.java)
                val admin = android.content.ComponentName(context, com.example.control.JarvisManagedDeviceAdminReceiver::class.java)
                dpm != null && dpm.isDeviceOwnerApp(context.packageName) && dpm.isAdminActive(admin)
            }.getOrDefault(false)
            kotlinx.coroutines.delay(2000L)
        }
    }
    var expandedCard by rememberSaveable { mutableStateOf(true) }
    val tileOrder = listOf("ACCESS", "TELEMETRY", "EXECUTION")
    val routes = remember { com.example.ai.JarvisCapabilityManifest.deviceRoutes() }
    val accessibilityConnected by com.example.control.PanduAccessibilityService.isConnected.collectAsState()
    val layers = listOf(
        "L1 Native Android (API path)" to true,
        "L2 System intents (API path)" to true,
        "L3 Accessibility" to accessibilityConnected,
        "L4 Shizuku (not integrated)" to false,
        "L5 ADB (not integrated)" to false,
        "L6 Device Owner" to managedOwner,
        "L7 Root (not integrated)" to false
    )
    val matrix = com.example.ai.AutomationWorkflowCompiler.MasterFeatureMatrix
    Column(
        Modifier.fillMaxWidth().animateContentSize().omegaGlassCard(18.dp).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("EXECUTION COMMAND CENTER", color = OmegaColors.NeonCyan, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            androidx.compose.material3.TextButton(onClick = { expandedCard = !expandedCard }) {
                Text(if (expandedCard) "Compact" else "Expand", fontSize = 11.sp)
            }
        }
        Text(
            "280-ID allocation (not acceptance): ${matrix.existingBaselineIds.size} baseline candidates · ${matrix.patch01Ids.size} batch 1 · ${matrix.patch02Ids.size} batch 2 · ${matrix.restrictedIds.size} restricted (${routes.size} routes)",
            color = OmegaColors.IceWhite,
            fontSize = 11.sp
        )
        if (commandState.totalSteps == 0 && previousProgress != null) {
            Text("Previous workflow: ${previousProgress.phase} (${previousProgress.completed}/${previousProgress.total}) · no automatic replay",
                color = OmegaColors.MutedSlate, fontSize = 10.sp)
        }
        // Dynamic Task Status Island & Dual Brain Activity Monitor (IDs 226, 227, 273)
        Text(
            "Brain: ${uiState.settings.activePersona.displayName} · Mode: ${uiState.settings.intelligenceMode.label} · Session: ${commandState.phase.name} (${commandState.completedSteps}/${commandState.totalSteps})",
            color = OmegaColors.MutedSlate,
            fontSize = 11.sp
        )
        if (expandedCard) {
            if (commandState.totalSteps > 0) {
                val total = commandState.totalSteps.coerceAtLeast(1)
                val completed = commandState.completedSteps.coerceIn(0, total)
                Text("Verified workflow steps: $completed / $total", color = OmegaColors.MutedSlate, fontSize = 11.sp)
                androidx.compose.material3.LinearProgressIndicator(progress = { completed.toFloat() / total },
                    modifier = Modifier.fillMaxWidth(), color = OmegaColors.NeonCyan)
                SerialWorkflowGraph(total = total, outcomes = commandState.stepOutcomes)
                commandState.auditTrail.takeLast(3).forEach { entry ->
                    Text(entry, color = OmegaColors.MutedSlate, fontSize = 10.sp)
                }
            }
            androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
                val paneFraction = if (maxWidth >= 600.dp) 0.48f else 1f
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    tileOrder.forEach { tile ->
                        key(tile) {
                            Column(Modifier.fillMaxWidth(paneFraction)
                                .omegaGlassCard(12.dp).padding(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(tile, color = OmegaColors.NeonCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                when (tile) {
                    "ACCESS" -> {
                        // Seven-Layer Access Visualizer & Live Permission Indicators (IDs 228, 240, 270)
                        layers.chunked(2).forEach { pair ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                pair.forEach { (label, active) ->
                                    Text(
                                        text = (if (active) "● " else "○ ") + label,
                                        color = if (active) OmegaColors.EmeraldLive else OmegaColors.MutedSlate,
                                        fontSize = 10.sp,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                    "TELEMETRY" -> {
                        // Live Telemetry Sparkline & Shader Scale Policy (IDs 268, 278)
                        val particleScale = com.example.ui.components.LocalParticleScale.current
                        Text("GPU Particle Scale: ${(particleScale * 100).toInt()}% · Thermal-aware budget active", color = OmegaColors.MutedSlate, fontSize = 10.sp)
                        androidx.compose.foundation.Canvas(
                            modifier = Modifier.fillMaxWidth().height(34.dp).clip(RoundedCornerShape(8.dp)).background(OmegaColors.DeepNavy)
                        ) {
                            val points = listOfNotNull(
                                core.ackScheduleLatency.p50Ms?.coerceIn(1L, 200L)?.div(200f),
                                core.ackScheduleLatency.p95Ms?.coerceIn(1L, 200L)?.div(200f),
                                core.firstTextLatency.p50Ms?.coerceIn(1L, 1500L)?.div(1500f),
                                core.firstTextLatency.p95Ms?.coerceIn(1L, 1500L)?.div(1500f)
                            )
                            val stepX = size.width / (points.size - 1).coerceAtLeast(1)
                            for (i in 0 until points.lastIndex) {
                                val x1 = i * stepX
                                val y1 = size.height * (1f - points[i] * 0.8f) - 2f
                                val x2 = (i + 1) * stepX
                                val y2 = size.height * (1f - points[i + 1] * 0.8f) - 2f
                                drawLine(OmegaColors.NeonCyan, androidx.compose.ui.geometry.Offset(x1, y1), androidx.compose.ui.geometry.Offset(x2, y2), 3f)
                            }
                        }
                    }
                    "EXECUTION" -> {
                        // Active Execution Monitor Controls: Pause / Resume / Human Takeover (IDs 129, 192-195)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(
                                onClick = {
                                    com.example.ai.AutomationWorkflowCompiler.pauseExecution()
                                },
                                modifier = Modifier.weight(1f)
                            ) { Text("Pause", fontSize = 11.sp) }
                            OutlinedButton(
                                onClick = {
                                    com.example.ai.AutomationWorkflowCompiler.resumeExecution()
                                },
                                modifier = Modifier.weight(1f)
                            ) { Text("Resume", fontSize = 11.sp) }
                            OutlinedButton(
                                onClick = {
                                    com.example.ai.AutomationWorkflowCompiler.triggerHumanTakeover("UI Takeover button")
                                    viewModel.stopAllActivity()
                                },
                                modifier = Modifier.weight(1f)
                            ) { Text("Takeover", fontSize = 11.sp) }
                        }
                        // Network & App Management Quick Launchers (IDs 230, 231)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(
                                onClick = {
                                    runCatching {
                                        context.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            ) { Text("App Manager", fontSize = 11.sp) }
                            OutlinedButton(
                                onClick = {
                                    runCatching {
                                        context.startActivity(Intent(android.provider.Settings.ACTION_WIRELESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            ) { Text("Net Admin", fontSize = 11.sp) }
                        }
                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Current compiler and saved-routine executors run a linear DAG, one step after another. */
@Composable
private fun SerialWorkflowGraph(total: Int, outcomes: Map<Int, Boolean>) {
    val count = total.coerceIn(1, 20)
    val latest = outcomes.keys.maxOrNull()?.coerceIn(1, total) ?: 1
    val first = (latest - count / 2).coerceIn(1, (total - count + 1).coerceAtLeast(1))
    Text("Sequential dependency graph · green verified · amber unverified · dark no receipt",
        color = OmegaColors.MutedSlate, fontSize = 10.sp)
    androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(48.dp)) {
        val spacing = size.width / (count + 1)
        val y = size.height / 2f
        val radius = minOf(5.dp.toPx(), spacing * 0.28f)
        for (index in 0 until count) {
            val x = spacing * (index + 1)
            val step = first + index
            val outcome = outcomes[step]
            val color = when (outcome) {
                true -> OmegaColors.EmeraldLive
                false -> androidx.compose.ui.graphics.Color(0xFFFFAB00)
                null -> OmegaColors.DeepNavy
            }
            if (index > 0) drawLine(
                if (outcome == true && outcomes[step - 1] == true) OmegaColors.EmeraldLive else OmegaColors.MutedSlate.copy(alpha = 0.35f),
                androidx.compose.ui.geometry.Offset(x - spacing, y), androidx.compose.ui.geometry.Offset(x, y),
                strokeWidth = 2.dp.toPx()
            )
            drawCircle(color, radius,
                androidx.compose.ui.geometry.Offset(x, y))
            drawCircle(OmegaColors.NeonCyan, radius, androidx.compose.ui.geometry.Offset(x, y),
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.dp.toPx()))
        }
    }
    if (total > count) Text("Showing steps $first–${first + count - 1} of $total", color = OmegaColors.MutedSlate, fontSize = 10.sp)
}

/** Radial workspace selector: navigation only, never dispatches a device command. */
@Composable
private fun CapabilityRegistryPanel() {
    val routes = remember { com.example.ai.JarvisCapabilityManifest.deviceRoutes() }
    var group by rememberSaveable { mutableStateOf("ALL") }
    var query by rememberSaveable { mutableStateOf("") }
    val groups = remember(routes) { routes.map { it.group.name }.distinct().sorted() }
    val filtered = remember(routes, group, query) {
        routes.filter { (group == "ALL" || it.group.name == group) &&
            SettingsSearchPolicy.matches(query, it.tool.replace('_', ' '), it.group.name, it.tool) }
    }
    Text("${routes.size} registered routes · permissions and hardware still apply",
        color = OmegaColors.MutedSlate, fontSize = 11.sp)
    OutlinedTextField(value = query, onValueChange = { query = it.take(128) }, singleLine = true,
        label = { Text("Find a capability") }, modifier = Modifier.fillMaxWidth(), colors = omegaTextFieldColors())
    (listOf("ALL") + groups).chunked(2).forEach { row ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            row.forEach { name ->
                FilterChip(selected = name == group, onClick = { group = name },
                    label = { Text(name.lowercase(), fontSize = 11.sp) }, modifier = Modifier.weight(1f))
            }
            if (row.size == 1) Spacer(Modifier.weight(1f))
        }
    }
    Text("${filtered.size} matching routes", color = OmegaColors.IceWhite, fontSize = 12.sp)
    var expanded by rememberSaveable(group, query) { mutableStateOf(false) }
    (if (expanded) filtered else filtered.take(8)).forEach { route ->
        Text(route.tool.replace('_', ' ') + if (route.lockedOptIn) " · optional lock route" else " · unlocked route",
            color = OmegaColors.MutedSlate, fontSize = 11.sp)
    }
    if (filtered.size > 8) androidx.compose.material3.TextButton(onClick = { expanded = !expanded }) {
        Text(if (expanded) "Show fewer" else "Show all ${filtered.size}")
    }
}

@Composable
private fun RenderPolicyPanel() {
    val reduced = com.example.ui.components.LocalReducedRendering.current
    val scale = com.example.ui.components.LocalParticleScale.current
    val interval = com.example.ui.components.LocalRenderFrameMs.current
    Column(Modifier.fillMaxWidth().omegaGlassCard(16.dp).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("RENDERING BUDGET", color = OmegaColors.NeonCyan, fontWeight = FontWeight.Bold, fontSize = 12.sp)
        Text(if (reduced) "Reduced effects active" else "Standard effects active", color = OmegaColors.IceWhite, fontSize = 12.sp)
        Text("Target frame interval: $interval ms · particle policy: ${(scale * 100).toInt()}%",
            color = OmegaColors.MutedSlate, fontSize = 11.sp)
        Text("Policy targets only; actual FPS is not measured.", color = OmegaColors.MutedSlate, fontSize = 10.sp)
    }
}

internal fun measuredLatencyLabel(sample: com.example.ai.MeasuredLatencyDistribution): String {
    if (sample.samples <= 0 || sample.p50Ms == null || sample.p95Ms == null) return "Not measured"
    return "p50 " + sample.p50Ms + " ms · p95 " + sample.p95Ms + " ms · n=" + sample.samples
}

@Composable
private fun DeviceHealthCard(uiState: PanduUiState, onRefresh: () -> Unit, onUsageAccess: () -> Unit) {
    val h = uiState.phoneHealth
    val unknown = "Unknown"
    val battery = h?.batteryPercent?.let { "$it%" } ?: unknown
    val ram = h?.ramAvailableMb?.let { "$it MiB free" } ?: unknown
    val storage = h?.storageAvailableMb?.let { "$it MiB free" } ?: unknown
    val temp = h?.batteryTemperatureC?.let { java.lang.String.format(java.util.Locale.ROOT, "%.1f°C", it) } ?: unknown
    val charge = when (h?.charging) { true -> "Charging / full"; false -> "Not charging"; null -> unknown }
    val thermal = h?.thermalStatus?.let { if (it >= 3) "High heat" else "Android status $it" } ?: unknown
    val time = if (uiState.healthObservedAtMs > 0L)
        java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(uiState.healthObservedAtMs))
        else "Not sampled"
    Column(Modifier.fillMaxWidth().omegaGlassCard(18.dp).padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("DEVICE HEALTH", modifier = Modifier.weight(1f), color = OmegaColors.NeonCyan, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            androidx.compose.material3.TextButton(onClick = onRefresh) { Text("Refresh") }
        }
        Text("Battery $battery · $charge", color = OmegaColors.IceWhite, fontSize = 13.sp)
        h?.batteryPercent?.takeIf { it in 0..100 }?.let { percent ->
            androidx.compose.material3.LinearProgressIndicator(progress = { percent / 100f },
                modifier = Modifier.fillMaxWidth(), color = OmegaColors.EmeraldLive,
                trackColor = OmegaColors.ElevatedNavy)
        }
        Text("RAM: $ram / " + (h?.ramTotalMb?.let { "$it MiB" } ?: unknown), color = OmegaColors.IceWhite, fontSize = 12.sp)
        Text("Internal storage: $storage / " + (h?.storageTotalMb?.let { "$it MiB" } ?: unknown), color = OmegaColors.IceWhite, fontSize = 12.sp)
        Text("Temperature: $temp · $thermal", color = if ((h?.thermalStatus ?: 0) >= 3 ||
            (h?.batteryTemperatureC ?: 0.0) >= 45.0) OmegaColors.AmberWarn else OmegaColors.IceWhite, fontSize = 12.sp)
        Text("Network: " + (h?.network ?: unknown), color = OmegaColors.IceWhite, fontSize = 12.sp)
        Text("Last local sample: $time · battery capacity health not measured", color = OmegaColors.MutedSlate, fontSize = 10.sp)
        Text("App usage access: " + if (uiState.usageAccessGranted) "Granted — say app usage report" else "Optional · not granted", color = OmegaColors.MutedSlate, fontSize = 11.sp)
        androidx.compose.material3.TextButton(onClick = onUsageAccess) { Text("Manage Usage Access") }
    }
}

@Composable
private fun PerformanceAnalyticsCard(core: com.example.ai.MasterCoreSnapshot, telemetry: com.example.data.ApiTelemetrySnapshot) {
    Column(Modifier.fillMaxWidth().omegaGlassCard(18.dp).padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("PERFORMANCE ANALYTICS", color = OmegaColors.NeonCyan, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Text("Wake acknowledgement scheduling", color = OmegaColors.IceWhite, fontSize = 12.sp)
        Text(measuredLatencyLabel(core.ackScheduleLatency), color = OmegaColors.MutedSlate, fontSize = 12.sp)
        Text("First response text", color = OmegaColors.IceWhite, fontSize = 12.sp)
        Text(measuredLatencyLabel(core.firstTextLatency), color = OmegaColors.MutedSlate, fontSize = 12.sp)
        val successes = (telemetry.totalRequests - telemetry.failedRequests).coerceAtLeast(0)
        val avg = if (successes > 0 && telemetry.averageLatencyMs > 0L) telemetry.averageLatencyMs.toString() + " ms" else "Not measured"
        Text("Recorded HTTP requests: " + telemetry.totalRequests + " · failed: " + telemetry.failedRequests,
            color = OmegaColors.IceWhite, fontSize = 12.sp)
        Text("Average successful request latency: $avg", color = OmegaColors.MutedSlate, fontSize = 12.sp)
        Text("Latency windows: up to 64 actual recent samples. Scheduling is not audible playback; Live audio is not included in HTTP counters.",
            color = OmegaColors.MutedSlate, fontSize = 10.sp)
    }
}

@Composable
private fun CoreDirectoryRow(title: String, subtitle: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).omegaGlassCard(16.dp).cosmicClickable(onClick).padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, color = OmegaColors.IceWhite, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = OmegaColors.MutedSlate, fontSize = 11.sp)
        }
        Text("›", color = OmegaColors.NeonCyan, fontSize = 22.sp)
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
    val context = LocalContext.current
    val persona = uiState.settings.activePersona.displayName
    var promptDraft by rememberSaveable { mutableStateOf("") }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(persona, color = OmegaColors.IceWhite, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                Text(if (uiState.internetValidated) "Online" else "Offline",
                    color = if (uiState.internetValidated) OmegaColors.NeonCyan else OmegaColors.AmberWarn,
                    fontSize = 11.sp)
            }
            IconButton(onClick = { viewModel.captureScreenVisionAndAsk() }) {
                Icon(Icons.Rounded.Visibility, contentDescription = "Analyze Screen", tint = OmegaColors.NeonCyan)
            }
            OutlinedButton(onClick = {
                viewModel.stopAllActivity(); viewModel.clearSessionContext(); promptDraft = ""
            }, shape = RoundedCornerShape(20.dp)) { Text("New Chat") }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            conversationItems(uiState, viewModel, context)
            item { Spacer(Modifier.height(8.dp)) }
        }
        ChatComposer(uiState, viewModel, onOpenCamera, promptDraft) { promptDraft = it }
    }
}

@Composable
private fun ChatComposer(
    uiState: PanduUiState,
    viewModel: PanduViewModel,
    onOpenCamera: () -> Unit,
    promptDraft: String,
    onPromptChange: (String) -> Unit
) {
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp).omegaGlassCard(22.dp).padding(8.dp)) {
        OutlinedTextField(
            value = promptDraft,
            onValueChange = onPromptChange,
            label = { Text("Ask " + uiState.settings.activePersona.displayName) },
            placeholder = { Text("Telugu or English", color = OmegaColors.MutedSlate) },
            colors = omegaTextFieldColors(),
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth(),
            minLines = 1,
            maxLines = 4
        )
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onOpenCamera) {
                Icon(Icons.Rounded.CameraAlt, contentDescription = "Camera Vision", tint = OmegaColors.NeonCyan)
            }
            Spacer(Modifier.weight(1f))
            IconButton(
                enabled = promptDraft.isNotBlank() && !uiState.isThinking,
                onClick = {
                    val send = promptDraft.trim()
                    if (send.isNotEmpty()) { onPromptChange(""); viewModel.askAssistant(send) }
                },
                modifier = Modifier.size(48.dp).clip(RoundedCornerShape(24.dp)).background(OmegaColors.NeonBlue)
            ) {
                Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = "Send", tint = OmegaColors.IceWhite)
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 4. HANDS-FREE VOICE & LOCAL WAKE
// ---------------------------------------------------------------------------
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VoiceTabScreen(uiState: PanduUiState, viewModel: PanduViewModel) {
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { CoreDirectoryRow("Voice & Language", "Speech preferences") { viewModel.openSettingsPage(1) } }
        item { CoreDirectoryRow("JARVIS / FRIDAY & background", "Wake word, consent and screen-lock controls") { viewModel.openSettingsPage(8) } }
        item { Spacer(Modifier.height(10.dp)) }
    }
}

// ---------------------------------------------------------------------------
// 5. CONTROL SCREEN (Apps, Hardware, Calls/SMS, Accessibility, Notifications, Schedule, Vision)
// ---------------------------------------------------------------------------
@Composable
internal fun AdvancedEngineTools(uiState: PanduUiState, viewModel: PanduViewModel) {
    val core by MasterIntelligenceCore.snapshot.collectAsState()
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        CommandCenterBentoCard(core, uiState, viewModel)
        PerformanceAnalyticsCard(core, uiState.telemetry)
        RenderPolicyPanel()
        CapabilityRegistryPanel()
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
