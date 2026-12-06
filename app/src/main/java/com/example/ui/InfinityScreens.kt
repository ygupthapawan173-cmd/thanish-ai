package com.example.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.material.icons.automirrored.rounded.Send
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
        else -> uiState.lastAiReply.ifBlank { "నమస్కారం, చెప్పండి..." }
    }
    val detail = when {
        uiState.isListening -> "Listening to your voice..."
        uiState.isSpeaking -> "Speaking"
        uiState.aiActivityState == com.example.ai.AiActivityState.SEARCHING -> "Live web search"
        uiState.isThinking -> "Thinking"
        else -> "Voice assistant active"
    }
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val replyVisible = active || uiState.lastAiReply.isNotBlank() || uiState.streamingReply.isNotBlank()
    val acousticFrame by com.example.voice.AudioSpectrumBus.frame.collectAsState()
    val neuralActive = uiState.isThinking || uiState.aiActivityState == com.example.ai.AiActivityState.SEARCHING
    val telemetryColor = if (neuralActive) Color(0xFFFFC65A) else if (uiState.isSpeaking) Color(0xFF23E6B2) else OmegaColors.NeonCyan
    androidx.compose.foundation.layout.BoxWithConstraints(
        modifier = Modifier.fillMaxSize().background(Color.Black).padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        val orbSize = minOf(maxWidth * 0.94f, maxHeight * (if (replyVisible) 0.48f else 0.62f), 360.dp)
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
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
        Text(if (active) uiState.liveDuplexState.statusText.takeIf { uiState.liveDuplexState.isConnected || uiState.liveDuplexState.isConnecting } ?: detail else "HEY JARVIS", color = OmegaColors.NeonCyan, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 2.sp)
        Spacer(Modifier.height(6.dp))
        Text(if (neuralActive) "COGNITIVE CORE ACTIVE" else "NEURAL SYNC", color = telemetryColor,
            fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.8.sp)
        if (uiState.isListening && !acousticFrame.playback && acousticFrame.vocalPitchHz > 0 &&
            android.os.SystemClock.elapsedRealtime() - acousticFrame.pitchAtMs in 0L..500L) {
            Text("VOICE PITCH ~${acousticFrame.vocalPitchHz} Hz • VARIATION ${acousticFrame.pitchVariationPercent}%",
                color = OmegaColors.MutedSlate, fontSize = 10.sp)
        }
        androidx.compose.animation.AnimatedVisibility(
            visible = replyVisible,
            modifier = Modifier.fillMaxWidth(0.88f).padding(top = 10.dp),
            enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(if (reduced) 0 else 180)),
            exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(if (reduced) 0 else 240))
        ) {
            Column(
                Modifier.fillMaxWidth().omegaGlassCard(22.dp, highlighted = true).padding(horizontal = 18.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(title, color = OmegaColors.IceWhite, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center, maxLines = 4, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(4.dp))
                Text(detail, color = telemetryColor, fontSize = 12.sp, textAlign = TextAlign.Center)
            }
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
                    Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = "Send", tint = OmegaColors.IceWhite)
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
fun DashboardTabScreen(uiState: PanduUiState, viewModel: PanduViewModel) {
    val core by MasterIntelligenceCore.snapshot.collectAsState()
    val decision by com.example.ai.OmegaSupremeOrchestrator.lastDecision.collectAsState()
    val scores = com.example.ai.OmegaSupremeOrchestrator.scoreboard(core)
    var filter by rememberSaveable { mutableStateOf("") }
    var calibration by rememberSaveable { mutableStateOf("") }
    val registry = com.example.ai.JarvisCapabilityManifest
    LazyColumn(Modifier.fillMaxSize().background(Color.Black).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Column(Modifier.fillMaxWidth().omegaGlassCard(20.dp).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("OMEGA SUPREME", color = OmegaColors.NeonCyan, fontSize = 23.sp, fontWeight = FontWeight.Bold)
                Text("5 PILLARS • ${core.budget.label}", color = OmegaColors.AmberWarn, fontSize = 11.sp)
                Text(decision?.let { "Last route: ${it.pillar.label} • ${it.stage}" } ?: "No routing event yet",
                    color = OmegaColors.MutedSlate, fontSize = 12.sp)
                Text("Observed engines: ${core.engines.values.count { it.updatedAtMs > 0L }} / ${core.engines.size}",
                    color = OmegaColors.IceWhite, fontSize = 12.sp)
            }
        }
        item { AssistantModeCard(uiState, viewModel) }
        items(scores, key = { it.pillar.name }) { score ->
            val selected = decision?.pillar == score.pillar
            Column(Modifier.fillMaxWidth().omegaGlassCard(16.dp, highlighted = selected).padding(13.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(score.pillar.label, color = if (selected) OmegaColors.AmberWarn else OmegaColors.NeonCyan,
                    fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Text("Observed ${score.observed}/${score.total} • Healthy ${score.healthy} • Degraded ${score.degraded}",
                    color = OmegaColors.IceWhite, fontSize = 12.sp)
                androidx.compose.material3.LinearProgressIndicator(
                    progress = { score.healthy.toFloat() / score.total.coerceAtLeast(1) },
                    modifier = Modifier.fillMaxWidth(), color = OmegaColors.NeonCyan, trackColor = OmegaColors.SurfaceNavy)
                Text(score.latencyMs?.let { "Mean measured latency: $it ms" } ?: "Latency: not measured",
                    color = OmegaColors.MutedSlate, fontSize = 11.sp)
            }
        }
        item {
            Button(onClick = { calibration = viewModel.calibrateOmega() },
                modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = OmegaColors.NeonBlue)) {
                Text("SELF-HEAL & CALIBRATE")
            }
            if (calibration.isNotBlank()) Text(calibration, color = OmegaColors.MutedSlate, fontSize = 12.sp)
        }
        item { CoreDirectoryRow("Autonomous Evolution Hub", "Signed updates • Owner-reviewed CI") { viewModel.openSettingsPage(SettingsSearchPolicy.UPDATE_PAGE) } }
        item { CoreDirectoryRow("Engine diagnostics", "Measured health and redacted logs") { viewModel.openSettingsPage(11) } }
        item { CoreDirectoryRow("Model status", "Free-only discovery and quota usage") { viewModel.openSettingsPage(2) } }
        item {
            Text("CAPABILITY POWER MATRIX", color = OmegaColors.AmberWarn, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            val all = registry.modules.flatMap { it.capabilities }
            Text("${all.size} tracked • ${all.count { it.status == com.example.ai.JarvisCapabilityManifest.Status.IMPLEMENTED }} implemented • ${all.count { it.status == com.example.ai.JarvisCapabilityManifest.Status.CONDITIONAL }} conditional",
                color = OmegaColors.MutedSlate, fontSize = 12.sp)
            OutlinedTextField(value = filter, onValueChange = { filter = it.take(100) }, singleLine = true,
                label = { Text("Search capabilities") }, colors = omegaTextFieldColors(), modifier = Modifier.fillMaxWidth())
        }
        items(registry.modules.filter { module ->
            filter.isBlank() || module.english.contains(filter, true) || module.telugu.contains(filter, true) ||
                module.capabilities.any { it.name.contains(filter, true) }
        }, key = { it.english }) { module ->
            var expanded by rememberSaveable { mutableStateOf(false) }
            var demo by rememberSaveable { mutableStateOf("") }
            Column(Modifier.fillMaxWidth().omegaGlassCard(16.dp).padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(Modifier.fillMaxWidth().clickable { expanded = !expanded }, verticalAlignment = Alignment.CenterVertically) {
                    Text(module.english + " • " + module.telugu, color = OmegaColors.NeonCyan,
                        modifier = Modifier.weight(1f), fontSize = 14.sp)
                    Text(if (expanded) "−" else "+", color = OmegaColors.AmberWarn, fontSize = 20.sp)
                }
                if (expanded || filter.isNotBlank()) {
                    module.capabilities.filter { filter.isBlank() || module.english.contains(filter, true) ||
                        module.telugu.contains(filter, true) || it.name.contains(filter, true) }.forEach { capability ->
                        Text("${capability.name} · ${capability.status.name.lowercase()}",
                            color = OmegaColors.IceWhite, fontSize = 12.sp)
                    }
                }
                OutlinedButton(onClick = {
                    demo = when (module.english) {
                        "Finance" -> com.example.ai.OmegaSupremeOrchestrator.localAnswer("gst 1000 18", "en-IN", false, false).orEmpty()
                        "Cyber safety" -> com.example.ai.OmegaSupremeOrchestrator.localAnswer("check scam: urgent OTP request", "en-IN", false, false).orEmpty()
                        "Utilities" -> com.example.ai.OmegaSupremeOrchestrator.localAnswer("what features do you have", "en-IN", false, false)?.lineSequence()?.firstOrNull().orEmpty()
                        "Voice" -> "Microphone permission: ${uiState.micPermGranted}; inspect wake diagnostics for a live test."
                        "Evolution" -> "Verified release checks and bounded owner-reviewed CI proposals are available. Automatic source publishing is not enabled."
                        "Public web" -> "Web search: ${if (uiState.settings.webSearchGrounding) "enabled" else "disabled"}; network retrieval requires a real query."
                        "Intelligence" -> "Compute budget: ${core.budget.label}; model discovery and inference require configuration."
                        "Device control" -> "Open Control to test an explicit device action. No action dispatched."
                        "Visual interface" -> "Open Home for the live reactor. Rendering requires device verification."
                        else -> "Measured engines: ${core.engines.values.count { it.updatedAtMs > 0L }}; diagnostics available."
                    }
                }) { Text("Test Now") }
                if (demo.isNotBlank()) Text(demo, color = OmegaColors.MutedSlate, fontSize = 12.sp)
            }
        }
        item { Spacer(Modifier.height(12.dp)) }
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
                val route by com.example.ai.OmegaSupremeOrchestrator.lastDecision.collectAsState()
                Text(route?.let { "OMEGA • ${it.pillar.label}" } ?: "OMEGA • Ready for request", color = OmegaColors.NeonCyan, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Text(route?.stage ?: "No route selected", color = OmegaColors.AmberWarn, fontSize = 11.sp)
                Text(com.example.voice.VoiceSpeechPolicy.conversationLabel(s.languageTag), color = OmegaColors.NeonCyan,
                    fontSize = 11.sp, modifier = Modifier.clickable { viewModel.openSettingsPage(1) }.padding(vertical = 4.dp))
                Text(model.modelId.ifBlank { "No active model selected" }, color = OmegaColors.MutedSlate, fontSize = 11.sp)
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
        item {
            OutlinedButton(onClick = { viewModel.openGoogleSearchInBrowser(promptDraft.ifBlank { uiState.lastQuery }) },
                enabled = promptDraft.isNotBlank() || uiState.lastQuery.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                Text("Google Search (browser, no API key)")
            }
        }
        item {
            Text("NEURAL COMMAND DECK", color = OmegaColors.AmberWarn, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf("నా ఫీచర్లు" to "నీలో ఏమేమి ఫీచర్లు ఉన్నాయి?", "4-Expert War-Room" to "Give a four-perspective decision analysis: compare solar power with grid power",
                    "360° Devil's Advocate" to "Analyze the risks and counterarguments for buying an electric vehicle",
                    "Scam Check" to "check scam: ", "Market Pulse" to "latest gold price in India").forEach { (label, query) ->
                    OutlinedButton(onClick = { promptDraft = query }) { Text(label, fontSize = 11.sp) }
                }
            }
        }
        if (uiState.isSpeaking && (uiState.streamingReply.isNotBlank() || uiState.lastAiReply.isNotBlank())) {
            item {
                Column(Modifier.fillMaxWidth().omegaGlassCard(14.dp, highlighted = true).padding(12.dp)) {
                    Text("LIVE REPLY CAPTIONS", color = OmegaColors.NeonCyan, fontSize = 11.sp)
                    Text(uiState.streamingReply.ifBlank { uiState.lastAiReply }.take(500), color = OmegaColors.IceWhite, fontSize = 14.sp)
                }
            }
        }
        conversationItems(uiState, viewModel, onOpenCamera, context, promptDraft) { promptDraft = it }
        item { Spacer(Modifier.height(10.dp)) }
    }
}

// ---------------------------------------------------------------------------
// 4. HANDS-FREE VOICE & LOCAL WAKE
// ---------------------------------------------------------------------------
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VoiceTabScreen(uiState: PanduUiState, viewModel: PanduViewModel) {
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { AssistantModeCard(uiState, viewModel) }
        item { VoicePreferencesSection(uiState, viewModel) }
        item { CoreDirectoryRow("JARVIS / FRIDAY & background", "Wake word, consent and screen-lock controls") { viewModel.openSettingsPage(8) } }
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
    val context = LocalContext.current
    var appFilter by remember { mutableStateOf("") }
    var callTarget by remember { mutableStateOf("") }
    var smsBody by remember { mutableStateOf("") }
    var volSlider by remember(uiState.mediaVolumePercent) { mutableFloatStateOf(uiState.mediaVolumePercent.toFloat()) }
    var schedName by remember { mutableStateOf("Night Torch Off") }
    var schedHour by remember { mutableStateOf("22") }
    var schedMinute by remember { mutableStateOf("30") }
    var macroName by remember { mutableStateOf("") }
    var macroCommands by remember { mutableStateOf("") }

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
                if (android.os.Build.VERSION.SDK_INT >= 29) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { viewModel.openCallScreeningRole(context) }, modifier = Modifier.fillMaxWidth()) {
                        Text("Enable caller verification alerts")
                    }
                    Text("Optional Android role. JARVIS does not block or answer calls.", color = OmegaColors.MutedSlate, fontSize = 11.sp)
                }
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
                Spacer(Modifier.height(12.dp))
                Text("Manual voice macros", color = OmegaColors.IceWhite, fontWeight = FontWeight.Bold)
                Text("Save a unique name and up to three distinct torch, volume or brightness commands separated by semicolons. No automatic scheduling or private actions.", color = OmegaColors.MutedSlate, fontSize = 11.sp)
                OutlinedTextField(value = macroName, onValueChange = { macroName = it.take(60) },
                    label = { Text("Macro name") }, singleLine = true, colors = omegaTextFieldColors(),
                    modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = macroCommands, onValueChange = { macroCommands = it.take(400) },
                    label = { Text("Torch off; volume 30; brightness 40") }, singleLine = true,
                    colors = omegaTextFieldColors(), modifier = Modifier.fillMaxWidth())
                OutlinedButton(onClick = { viewModel.saveLocalMacro(macroName, macroCommands) },
                    enabled = com.example.ai.DirectDeviceCommand.validMacroName(macroName) &&
                        com.example.ai.DirectDeviceCommand.macroSteps(macroCommands) != null,
                    modifier = Modifier.fillMaxWidth()) { Text("Save manual macro") }
                Text("Say: Run macro [name]. Existing routine security and Android permissions apply.", color = OmegaColors.MutedSlate, fontSize = 11.sp)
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
                        Text("Run", color = OmegaColors.NeonCyan, fontSize = 12.sp, modifier = Modifier.clickable { viewModel.runRoutineByName(r.name, context) }.padding(end = 10.dp))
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
