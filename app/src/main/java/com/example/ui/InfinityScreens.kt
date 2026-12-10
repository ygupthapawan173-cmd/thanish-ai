package com.example.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.key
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
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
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
    val telemetryColor = if (neuralActive) Color(0xFFB69CFF) else if (uiState.isSpeaking) Color(0xFF23E6B2) else OmegaColors.NeonCyan
    val matrixCore by MasterIntelligenceCore.snapshot.collectAsState()
    val friday = uiState.settings.activePersona.displayName.equals("FRIDAY", ignoreCase = true)
    val searchActive = uiState.aiActivityState == com.example.ai.AiActivityState.SEARCHING
    val voiceActive = uiState.isListening || uiState.isSpeaking
    val voiceStatus = when { uiState.isSpeaking -> "SPEAKING"; uiState.isListening -> "LISTENING"; else -> "STANDBY" }
    val coreStatus = if (searchActive) "SEARCHING" else if (neuralActive) "PROCESSING" else "IDLE"
    val matrixAccent = if (friday) Color(0xFFCA9BFF) else Color(0xFF68DDF6)
    val connectionStatus = when {
        uiState.liveDuplexState.isConnected -> "CONNECTED"
        uiState.liveDuplexState.isConnecting -> "CONNECTING"
        !uiState.liveDuplexState.error.isNullOrBlank() -> "LIVE ERROR"
        !uiState.internetValidated -> "NETWORK UNVALIDATED"
        else -> "LIVE STANDBY"
    }
    val wakeMetrics by com.example.omega.OfflineWakeSession.metrics.collectAsState()
    val wakeActive = wakeMetrics.captureActive && !wakeMetrics.androidSilenced
    var rendererStatus by remember { mutableStateOf("RENDERER STARTING") }
    val visible by com.example.control.AgentHudBus.isAppInForeground.collectAsState()
    val interactive = com.example.ui.components.LocalScreenInteractive.current
    val flowFrameMs = com.example.ui.components.LocalRenderFrameMs.current.coerceAtLeast(if (voiceActive || neuralActive) 33L else 100L)
    var matrixFlow by remember { mutableFloatStateOf(0f) }
    val visionStatus = when {
        uiState.visionBitmap != null -> "IMAGE ATTACHED"
        uiState.cameraPermGranted -> "CAMERA ALLOWED"
        else -> "CAMERA NOT GRANTED"
    }
    val automationStatus = if (uiState.accessibilityConnected) "ACCESS CONNECTED" else "ACCESS OFF"
    val offlineStatus = when { wakeMetrics.androidSilenced -> "ANDROID SILENCED"; wakeActive -> "RECORDER ACTIVE"; else -> "RECORDER INACTIVE" }
    val systemDetail = "Battery ${uiState.batteryPercent.coerceIn(0, 100)}% • $rendererStatus"
    // Vision and automation telemetry distinguish recent completion from current task execution.
    val recentAutomation = rememberRecentNeuralEvent(matrixCore.engines[EngineId.AUTOMATION])
    val recentVision = rememberRecentNeuralEvent(matrixCore.engines[EngineId.VISION])
    val linkStates = listOf(neuralActive, recentVision, recentAutomation, voiceActive, wakeActive, matrixCore.resources.thermalSevere, searchActive)
    val animateLinks = linkStates.any { it } && !reduced && visible && interactive
    androidx.compose.runtime.LaunchedEffect(animateLinks, flowFrameMs) {
        if (!animateLinks) {
            matrixFlow = 0f
            return@LaunchedEffect
        }
        while (true) {
            kotlinx.coroutines.delay(flowFrameMs)
            matrixFlow = (matrixFlow + flowFrameMs / 1800f) % 1f
        }
    }
    androidx.compose.foundation.layout.BoxWithConstraints(
        modifier = Modifier.fillMaxSize().background(Color.Black).padding(horizontal = 14.dp),
        contentAlignment = Alignment.TopCenter
    ) {
        val wideMatrix = maxWidth >= 600.dp
        val anchors = remember(wideMatrix) { androidx.compose.runtime.mutableStateMapOf<Int, androidx.compose.ui.geometry.Rect>() }
        var matrixOrigin by remember(wideMatrix) { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
        fun anchor(index: Int): Modifier = Modifier.onGloballyPositioned { coords ->
            val p = coords.positionInRoot()
            val rect = androidx.compose.ui.geometry.Rect(p.x, p.y, p.x + coords.size.width, p.y + coords.size.height)
            if (anchors[index] != rect) anchors[index] = rect
        }
        val orbSize = if (wideMatrix) minOf((maxWidth - 16.dp) * 0.46f, maxHeight * 0.58f, 260.dp).coerceAtLeast(96.dp) else neuralPortraitOrbSize(maxWidth.value, maxHeight.value, replyVisible).dp
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 3.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (uiState.internetValidated) "NETWORK ONLINE" else "NETWORK UNVALIDATED", color = if (uiState.internetValidated) Color(0xFF44E4B9) else OmegaColors.MutedSlate, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                Text(connectionStatus, color = matrixAccent, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Row(Modifier.clip(RoundedCornerShape(10.dp)).clickable { viewModel.captureScreenVisionAndAsk() }.padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Visibility, contentDescription = null, tint = matrixAccent, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Analyze Screen", color = matrixAccent, fontSize = 11.sp)
            }
        }
        val coreContent: @Composable () -> Unit = {
            SapphireMicOrb(
                rawAmplitude = uiState.audioAmplitude,
                listeningState = uiState.aiActivityState,
                modifier = anchor(7),
                orbSize = orbSize,
                pureOrb = false,
                neuralMatrix = true,
                fridayIdentity = friday,
                onRendererStatus = { rendererStatus = it },
                onOrbClick = {
                    haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                    viewModel.toggleVoiceListening()
                }
            )
        }
        Box(Modifier.fillMaxWidth().onGloballyPositioned { matrixOrigin = it.positionInRoot() }) {
            NeuralMatrixLinks(Modifier.matchParentSize(), matrixAccent, linkStates, !reduced && visible && interactive, matrixFlow, anchors, matrixOrigin)
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (wideMatrix) {
                    Box(Modifier.fillMaxWidth().padding(vertical = 3.dp), contentAlignment = Alignment.Center) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                NeuralMatrixZone("A / COGNITION", coreStatus, uiState.lastModelUsed.ifBlank { "AI reasoning" }, neuralActive, matrixAccent, anchor(0)) { viewModel.navigateTo(JarvisTab.AI_BRAIN) }
                                NeuralMatrixZone("B / VISION", visionStatus, if (recentVision) "Recent engine event" else "Image and screen analysis", recentVision, matrixAccent, anchor(1)) { onOpenCamera() }
                                NeuralMatrixZone("C / AUTOMATION", automationStatus, "${uiState.routines.size} saved routines", recentAutomation, matrixAccent, anchor(2)) { viewModel.navigateTo(JarvisTab.CONTROL) }
                            }
                            Box(Modifier.weight(2f), contentAlignment = Alignment.Center) { coreContent() }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                NeuralMatrixZone("D / VOICE", voiceStatus, connectionStatus, voiceActive, matrixAccent, anchor(3)) { viewModel.navigateTo(JarvisTab.VOICE) }
                                NeuralMatrixZone("E / OFFLINE CORE", offlineStatus, uiState.bgServiceStatus.ifBlank { "No service status" }, wakeActive, matrixAccent, anchor(4)) { viewModel.openSettingsPage(8) }
                                NeuralMatrixZone("G / RESEARCH", if (searchActive) "SEARCHING" else "IDLE", if (uiState.internetValidated) "${uiState.lastSources.size} last sources" else "Network unvalidated", searchActive, matrixAccent, anchor(6)) { viewModel.navigateTo(JarvisTab.AI_BRAIN) }
                            }
                        }
                    }
                    NeuralMatrixZone("F / SYSTEM", matrixCore.budget.label, systemDetail, matrixCore.resources.thermalSevere, matrixAccent, anchor(5)) { viewModel.openSettingsPage(11) }
                } else {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        NeuralMatrixZone("A / COGNITION", coreStatus, uiState.lastModelUsed.ifBlank { "AI reasoning" }, neuralActive, matrixAccent, Modifier.weight(1f).then(anchor(0))) { viewModel.navigateTo(JarvisTab.AI_BRAIN) }
                        NeuralMatrixZone("B / VISION", visionStatus, if (recentVision) "Recent engine event" else "Image and screen analysis", recentVision, matrixAccent, Modifier.weight(1f).then(anchor(1))) { onOpenCamera() }
                    }
                    Box(Modifier.fillMaxWidth().padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
                        coreContent()
                    }
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            NeuralMatrixZone("C / AUTOMATION", automationStatus, "${uiState.routines.size} saved routines", recentAutomation, matrixAccent, Modifier.weight(1f).then(anchor(2))) { viewModel.navigateTo(JarvisTab.CONTROL) }
                            NeuralMatrixZone("D / VOICE", voiceStatus, connectionStatus, voiceActive, matrixAccent, Modifier.weight(1f).then(anchor(3))) { viewModel.navigateTo(JarvisTab.VOICE) }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            NeuralMatrixZone("E / OFFLINE CORE", offlineStatus, uiState.bgServiceStatus.ifBlank { "No service status" }, wakeActive, matrixAccent, Modifier.weight(1f).then(anchor(4))) { viewModel.openSettingsPage(8) }
                            NeuralMatrixZone("G / RESEARCH", if (searchActive) "SEARCHING" else "IDLE", if (uiState.internetValidated) "${uiState.lastSources.size} last sources" else "Network unvalidated", searchActive, matrixAccent, Modifier.weight(1f).then(anchor(6))) { viewModel.navigateTo(JarvisTab.AI_BRAIN) }
                        }
                        NeuralMatrixZone("F / SYSTEM", matrixCore.budget.label, systemDetail, matrixCore.resources.thermalSevere, matrixAccent, anchor(5)) { viewModel.openSettingsPage(11) }
                    }
                }
            }
        }
        com.example.ui.components.ParticleRibbonWaveform(
            isActive = voiceActive && visible && interactive,
            audioAmplitude = uiState.audioAmplitude,
            activityState = uiState.aiActivityState,
            accent = matrixAccent,
            height = 20.dp,
            modifier = Modifier.fillMaxWidth().padding(top = 2.dp)
        )
        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("WhatsApp", "Instagram", "YouTube").forEach { app ->
                Box(Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(matrixAccent.copy(alpha = 0.09f)).clickable { viewModel.askAssistant("open $app") }.padding(vertical = 7.dp), contentAlignment = Alignment.Center) {
                    Text(app, color = matrixAccent, fontSize = 11.sp)
                }
            }
        }
        Text(if (active) uiState.liveDuplexState.statusText.takeIf { uiState.liveDuplexState.isConnected || uiState.liveDuplexState.isConnecting } ?: detail else "HEY ${uiState.settings.activePersona.displayName.uppercase()}", color = matrixAccent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 2.sp)
        if (neuralActive) Text("COGNITIVE CORE ACTIVE", color = telemetryColor, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp)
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


/** Expire recent-completion indicators independently of voice or animation activity. */
internal fun neuralEventRemainingMs(eventAtMs: Long, nowMs: Long): Long {
    if (eventAtMs <= 0L || nowMs < eventAtMs) return 0L
    return (2000L - (nowMs - eventAtMs)).coerceIn(0L, 2000L)
}

@Composable
private fun rememberRecentNeuralEvent(event: com.example.ai.EngineTelemetry?): Boolean {
    val timestamp = event?.updatedAtMs ?: 0L
    val healthy = event?.health == com.example.ai.EngineHealthState.OPTIMAL
    var recent by remember(timestamp, healthy) {
        mutableStateOf(healthy && neuralEventRemainingMs(timestamp, System.currentTimeMillis()) > 0L)
    }
    androidx.compose.runtime.LaunchedEffect(timestamp, healthy) {
        val remaining = if (healthy) neuralEventRemainingMs(timestamp, System.currentTimeMillis()) else 0L
        recent = remaining > 0L
        if (remaining > 0L) {
            kotlinx.coroutines.delay(remaining)
            recent = false
        }
    }
    return recent
}

/** Reserve room for status panels, navigation and waveform; scroll remains available for accessibility and replies. */
internal fun neuralPortraitOrbSize(widthDp: Float, heightDp: Float, replyVisible: Boolean): Float {
    val width = widthDp.takeIf { it.isFinite() && it > 0f } ?: 320f
    val height = heightDp.takeIf { it.isFinite() && it > 0f } ?: 480f
    val reserved = if (replyVisible) 330f else 260f
    return minOf(width * 0.70f, height - reserved, 200f).coerceAtLeast(96f)
}

/** Connect the measured panel bounds to the measured core; activity is a visual indicator, not network traffic. */
@Composable
private fun NeuralMatrixLinks(
    modifier: Modifier,
    accent: Color,
    states: List<Boolean>,
    animate: Boolean,
    phase: Float,
    anchors: Map<Int, androidx.compose.ui.geometry.Rect>,
    origin: androidx.compose.ui.geometry.Offset
) {
    androidx.compose.foundation.Canvas(modifier) {
        val core = anchors[7] ?: return@Canvas
        val center = core.center - origin
        val radius = minOf(core.width, core.height) * 0.36f
        if (radius <= 0f) return@Canvas
        for (i in 0..6) {
            val panel = anchors[i] ?: continue
            val start = androidx.compose.ui.geometry.Offset(
                center.x.coerceIn(panel.left - origin.x, panel.right - origin.x),
                center.y.coerceIn(panel.top - origin.y, panel.bottom - origin.y)
            )
            val delta = start - center
            val distance = kotlin.math.sqrt(delta.x * delta.x + delta.y * delta.y)
            if (distance <= radius + 1f) continue
            val end = center + delta * (radius / distance)
            val control = androidx.compose.ui.geometry.Offset(start.x, end.y)
            val path = androidx.compose.ui.graphics.Path().apply {
                moveTo(start.x, start.y)
                quadraticBezierTo(control.x, control.y, end.x, end.y)
            }
            val active = states.getOrElse(i) { false }
            drawPath(path, accent.copy(alpha = if (active) 0.24f else 0.08f), style = androidx.compose.ui.graphics.drawscope.Stroke(width = 4.dp.toPx()))
            drawPath(path, accent.copy(alpha = if (active) 0.9f else 0.42f), style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.dp.toPx()))
            drawCircle(accent.copy(alpha = if (active) 0.9f else 0.45f), 2.dp.toPx(), start)
            if (active && animate) {
                val t = (phase + i * 0.13f) % 1f
                val q = 1f - t
                val point = start * (q*q) + control * (2f*q*t) + end * (t*t)
                drawCircle(accent.copy(alpha = 0.24f), 5.dp.toPx(), point)
                drawCircle(accent, 1.7.dp.toPx(), point)
            }
        }
    }
}

/** Compact runtime telemetry, not synthetic model-readiness scores. */
@Composable
private fun NeuralMatrixZone(
    label: String,
    value: String,
    detail: String,
    active: Boolean,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(9.dp)).background(accent.copy(alpha = if (active) 0.16f else 0.065f)).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(1.dp)
    ) {
        Text(label, color = accent, fontSize = 9.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(1.dp)) {
            drawLine(accent.copy(alpha = if (active) 0.95f else 0.25f), androidx.compose.ui.geometry.Offset(0f, size.height / 2f),
                androidx.compose.ui.geometry.Offset(size.width, size.height / 2f), strokeWidth = size.height)
        }
        Text(value, color = OmegaColors.IceWhite, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(detail, color = OmegaColors.MutedSlate, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
fun DashboardTabScreen(uiState: PanduUiState, viewModel: PanduViewModel, onOpenCamera: () -> Unit) {
    val core by MasterIntelligenceCore.snapshot.collectAsState()
    val scores = com.example.ai.OmegaSupremeOrchestrator.scoreboard(core)
    var compact by rememberSaveable { mutableStateOf(false) }
    var showRegistry by rememberSaveable { mutableStateOf(false) }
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
        item {
            Column(Modifier.fillMaxWidth().omegaGlassCard(16.dp).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("DASHBOARD LAYOUT", color = OmegaColors.NeonCyan, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = compact, onClick = { compact = true }, label = { Text("Compact") })
                    FilterChip(selected = !compact, onClick = { compact = false }, label = { Text("Detailed") })
                }
                OutlinedButton(onClick = { showRegistry = !showRegistry }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (showRegistry) "Hide capability registry" else "Show capability registry")
                }
                if (showRegistry) CapabilityRegistryPanel()
            }
        }
        item { DeviceQuickControls(uiState, viewModel, onOpenCamera) }
        item { DeviceHealthCard(uiState, viewModel::refreshSystemMetrics, viewModel::openUsageAccessSettings) }
        if (!compact) {
            item { CommandCenterBentoCard(core, uiState, viewModel) }
            item { PerformanceAnalyticsCard(core, uiState.telemetry) }
            item { RenderPolicyPanel() }
        }
        item { CoreDirectoryRow("App Updates", "Signed release check") { viewModel.openSettingsPage(6) } }
        item { CoreDirectoryRow("Coding provider status", "Local credential checks • runner status separate") { viewModel.openSettingsPage(0) } }
        item { CoreDirectoryRow("Engine diagnostics", "Measured health & logs") { viewModel.openSettingsPage(11) } }
        item { CoreDirectoryRow("Model status", "Free models & quota") { viewModel.openSettingsPage(2) } }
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
    var showCommandWheel by rememberSaveable { mutableStateOf(false) }
    var tileOrder by rememberSaveable { mutableStateOf(listOf("ACCESS", "TELEMETRY", "EXECUTION")) }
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
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(
                    onClick = { tileOrder = tileOrder.drop(1) + tileOrder.first() },
                    modifier = Modifier.weight(1f)
                ) { Text("Reorder Bento Tiles", fontSize = 11.sp) }
                OutlinedButton(onClick = { showCommandWheel = !showCommandWheel },
                    modifier = Modifier.weight(1f)) { Text(if (showCommandWheel) "Hide wheel" else "Command wheel", fontSize = 11.sp) }
            }
            androidx.compose.animation.AnimatedVisibility(visible = showCommandWheel) {
                WorkspaceCommandWheel(selected = tileOrder.firstOrNull().orEmpty()) { tile ->
                    if (tile in tileOrder) tileOrder = listOf(tile) + tileOrder.filterNot { it == tile }
                }
            }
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
                            var widthFraction by rememberSaveable { mutableFloatStateOf(1f) }
                            Column(Modifier.fillMaxWidth(paneFraction * widthFraction)
                                .omegaGlassCard(12.dp).padding(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text(tile, color = OmegaColors.NeonCyan, fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                    Text("↕ Move", color = OmegaColors.MutedSlate, fontSize = 11.sp,
                                        modifier = Modifier.padding(8.dp).pointerInput(tile, tileOrder) {
                                            var distance = 0f
                                            detectDragGesturesAfterLongPress(
                                                onDragStart = { distance = 0f },
                                                onDragEnd = {
                                                    val from = tileOrder.indexOf(tile)
                                                    val to = (from + if (distance > 24.dp.toPx()) 1 else if (distance < -24.dp.toPx()) -1 else 0)
                                                        .coerceIn(0, tileOrder.lastIndex)
                                                    if (from >= 0 && from != to) tileOrder = tileOrder.toMutableList().apply {
                                                        add(to, removeAt(from))
                                                    }
                                                    distance = 0f
                                                },
                                                onDragCancel = { distance = 0f }
                                            ) { change, delta -> change.consume(); distance += delta.y }
                                        })
                                    Text("↔ Resize", color = OmegaColors.MutedSlate, fontSize = 11.sp,
                                        modifier = Modifier.padding(8.dp).pointerInput(tile) {
                                            detectDragGestures { change, delta ->
                                                change.consume()
                                                widthFraction = (widthFraction + delta.x / 300.dp.toPx()).coerceIn(0.65f, 1f)
                                            }
                                        })
                                }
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
private fun WorkspaceCommandWheel(selected: String, onSelect: (String) -> Unit) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Box(Modifier.size(216.dp), contentAlignment = Alignment.Center) {
            androidx.compose.foundation.Canvas(Modifier.fillMaxSize().padding(20.dp)) {
                val ringRadius = size.minDimension * 0.38f
                drawCircle(OmegaColors.NeonCyan.copy(alpha = 0.20f), radius = ringRadius,
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = 12.dp.toPx()))
                drawCircle(OmegaColors.NeonCyan.copy(alpha = 0.35f), radius = ringRadius * 0.62f,
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.dp.toPx()))
            }
            Text("WORKSPACE", color = OmegaColors.MutedSlate, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            OutlinedButton(onClick = { onSelect("ACCESS") }, modifier = Modifier.align(Alignment.TopCenter)) {
                Text("Access", color = if (selected == "ACCESS") OmegaColors.NeonCyan else OmegaColors.IceWhite, fontSize = 11.sp)
            }
            OutlinedButton(onClick = { onSelect("TELEMETRY") }, modifier = Modifier.align(Alignment.BottomStart)) {
                Text("Telemetry", color = if (selected == "TELEMETRY") OmegaColors.NeonCyan else OmegaColors.IceWhite, fontSize = 10.sp)
            }
            OutlinedButton(onClick = { onSelect("EXECUTION") }, modifier = Modifier.align(Alignment.BottomEnd)) {
                Text("Execution", color = if (selected == "EXECUTION") OmegaColors.NeonCyan else OmegaColors.IceWhite, fontSize = 10.sp)
            }
        }
    }
}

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
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(uiState.settings.activePersona.displayName + if (uiState.internetValidated) " • ONLINE" else " • OFFLINE",
                    color = if (uiState.internetValidated) OmegaColors.NeonCyan else OmegaColors.AmberWarn,
                    fontSize = 12.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.omegaGlassCard(18.dp, highlighted = true).padding(horizontal = 12.dp, vertical = 8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { viewModel.captureScreenVisionAndAsk() }) {
                        Icon(Icons.Rounded.Visibility, contentDescription = "Analyze Screen", tint = OmegaColors.NeonCyan)
                    }
                    OutlinedButton(onClick = { viewModel.stopAllActivity(); viewModel.clearSessionContext(); promptDraft = "" }) { Text("New Chat") }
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
        item { VoicePreferencesSection(uiState, viewModel) }
        item { CoreDirectoryRow("JARVIS / FRIDAY & background", "Wake word, consent and screen-lock controls") { viewModel.openSettingsPage(8) } }
        item { Spacer(Modifier.height(10.dp)) }
    }
}

// ---------------------------------------------------------------------------
// 5. CONTROL SCREEN (Apps, Hardware, Calls/SMS, Accessibility, Notifications, Schedule, Vision)
// ---------------------------------------------------------------------------
@Composable
fun ControlTabScreen(uiState: PanduUiState, viewModel: PanduViewModel, onOpenCamera: () -> Unit) {
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { DeviceQuickControls(uiState, viewModel, onOpenCamera) }
        item { OwnedIrControlCard() }
        item { WebsiteWatchCard() }
        item { OwnedUsbBridgeCard() }
        item { IrProfileMatchingCard() }
    }
}

@Composable
private fun OwnedIrControlCard() {
    val context = LocalContext.current
    val manager = remember(context) { com.example.control.PhoneControlManager(context.applicationContext) }
    val scope = rememberCoroutineScope()
    val supported = remember(manager) { manager.hasIrEmitter() }
    val sleepStatus by com.example.control.OwnedIrSleepTimer.status.collectAsState()
    var codes by remember { mutableStateOf("") }
    var result by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var profile by remember { mutableStateOf("") }
    var minutes by remember { mutableStateOf("30") }
    var lux by remember { mutableStateOf("20") }
    var timer by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val local = remember(context) { context.getSharedPreferences("owned_ir_scene", android.content.Context.MODE_PRIVATE) }
    var shutter by remember(local) { mutableStateOf(local.getString("dslr_shutter", "").orEmpty()) }
    Column(Modifier.fillMaxWidth().omegaGlassCard(18.dp).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("IR REMOTE & ROOM SCENE", color = OmegaColors.IceWhite, fontWeight = FontWeight.Bold)
        Text(if (supported) "Use known raw codes for your own appliances. One line per command, up to four commands."
            else "No Android-supported IR emitter detected. An external bridge is not configured.",
            color = OmegaColors.MutedSlate, fontSize = 12.sp)
        if (supported) {
            OutlinedTextField(value = codes, onValueChange = { if (it.length <= 12000) codes = it },
                label = { Text("Frequency (Hz): on,off pulses (µs)") },
                modifier = Modifier.fillMaxWidth(), minLines = 2, maxLines = 6, enabled = !sending)
            Button(enabled = !sending && timer == null && com.example.control.IrPulsePolicy.parse(codes) != null,
                onClick = {
                    val request = codes
                    val generation = com.example.control.AgentHudBus.currentAbortGeneration()
                    sending = true
                    scope.launch {
                        try { result = manager.transmitOwnedIr(request, generation) }
                        finally { sending = false }
                    }
                }) { Text(if (sending) "TRANSMITTING…" else "SEND OWNED DEVICE CODES") }
            OutlinedTextField(value = profile, onValueChange = { if (it.length <= 24000) profile = it },
                label = { Text("Paste raw .ir profile") }, modifier = Modifier.fillMaxWidth(), maxLines = 4)
            OutlinedButton(enabled = !sending && timer == null && profile.isNotBlank(), onClick = {
                val imported = com.example.control.IrPulsePolicy.importRaw(profile)
                if (imported == null) result = "Invalid or unsupported raw IR profile."
                else { codes = imported; result = "Raw profile imported. Review your device codes before sending." }
            }) { Text("IMPORT RAW PROFILE") }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(enabled = !sending && timer == null && com.example.control.IrPulsePolicy.parse(codes) != null,
                    onClick = {
                        local.edit().putString("scene", codes).apply()
                        result = "Scene saved locally."
                    }) { Text("SAVE SCENE") }
                OutlinedButton(enabled = !sending && timer == null, onClick = {
                    val saved = local.getString("scene", "").orEmpty()
                    if (com.example.control.IrPulsePolicy.parse(saved) != null) { codes = saved; result = "Scene loaded." }
                    else result = "No saved scene."
                }) { Text("LOAD SCENE") }
            }
            Text("Optional delayed send for your own AC/remote codes. Cancels when leaving this screen or locking the device.", color = OmegaColors.MutedSlate, fontSize = 12.sp)
            OutlinedTextField(value = minutes, onValueChange = { if (it.length <= 3 && it.all(Char::isDigit)) minutes = it },
                label = { Text("Delay minutes (1–120)") }, enabled = timer == null, modifier = Modifier.fillMaxWidth())
            val delayMinutes = minutes.toIntOrNull()
            if (timer == null) {
                OutlinedButton(enabled = !sending && delayMinutes != null && delayMinutes in 1..120 &&
                    com.example.control.IrPulsePolicy.parse(codes) != null,
                    onClick = {
                        val request = codes
                        val seconds = (delayMinutes ?: 1) * 60
                        val generation = com.example.control.AgentHudBus.currentAbortGeneration()
                        timer = scope.launch {
                            try {
                                for (remaining in seconds downTo 1) {
                                    if (!manager.irSessionAllowed() || com.example.control.AgentHudBus.currentAbortGeneration() != generation) {
                                        result = "Timer stopped: session ended or emergency stop."; return@launch
                                    }
                                    result = "Delayed send in ${remaining}s"
                                    kotlinx.coroutines.delay(1000L)
                                }
                                result = manager.transmitOwnedIr(request, generation)
                            } finally { timer = null }
                        }
                    }) { Text("ARM DELAYED SEND") }
            } else OutlinedButton(onClick = { timer?.cancel(); result = "Automation cancelled." }) { Text("CANCEL AUTOMATION") }
            Text("Background AC sleep: use only a known single appliance OFF frame. Android timing is approximate; a process restart cancels consent.",
                color = OmegaColors.MutedSlate, fontSize = 12.sp)
            OutlinedButton(enabled = !sending && timer == null && delayMinutes != null &&
                delayMinutes in 1..120 && com.example.control.IrPulsePolicy.parse(codes)?.size == 1,
                onClick = {
                    val accepted = com.example.control.OwnedIrSleepTimer.arm(context.applicationContext, codes, delayMinutes ?: 30)
                    result = if (accepted) "Background OFF timer armed." else "Timer not armed; check existing timer, code and hardware."
                }) { Text("ARM BACKGROUND OFF TIMER") }
            OutlinedButton(onClick = { com.example.control.OwnedIrSleepTimer.cancel(context.applicationContext) }) {
                Text("CANCEL BACKGROUND TIMER")
            }
            Text(sleepStatus, color = OmegaColors.MutedSlate, fontSize = 12.sp)
            Text("Sensor IR: arm one scene for a measured bright-to-dark crossing within 60 seconds. Remain on this screen.",
                color = OmegaColors.MutedSlate, fontSize = 12.sp)
            OutlinedTextField(value = lux, onValueChange = { if (it.length <= 4 && it.all(Char::isDigit)) lux = it },
                label = { Text("Darkness threshold (lux, 1–1000)") }, modifier = Modifier.fillMaxWidth(),
                enabled = timer == null && !sending)
            val threshold = lux.toFloatOrNull()
            OutlinedButton(enabled = !sending && timer == null && threshold != null && threshold in 1f..1000f &&
                com.example.control.IrPulsePolicy.parse(codes) != null, onClick = {
                val request = codes
                val generation = com.example.control.AgentHudBus.currentAbortGeneration()
                val target = threshold ?: 20f
                result = "Waiting for light to cross below the threshold…"
                timer = scope.launch {
                    try { result = manager.awaitDarknessAndTransmit(request, target, generation) }
                    finally { timer = null }
                }
            }) { Text("ARM SENSOR SCENE") }
            Text("DSLR shutter: save one known compatible IR shutter frame. No camera brand is inferred.",
                color = OmegaColors.MutedSlate, fontSize = 12.sp)
            OutlinedButton(enabled = !sending && timer == null && com.example.control.IrPulsePolicy.parse(codes)?.size == 1,
                onClick = { local.edit().putString("dslr_shutter", codes).apply(); shutter = codes; result = "Shutter frame saved." }) {
                Text("SAVE DSLR SHUTTER")
            }
             OutlinedButton(enabled = !sending && timer == null && com.example.control.IrPulsePolicy.parse(shutter)?.size == 1,
                onClick = {
                    val generation = com.example.control.AgentHudBus.currentAbortGeneration()
                    sending = true
                    scope.launch {
                        try { result = manager.transmitOwnedIr(shutter, generation) }
                        finally { sending = false }
                    }
                }) { Text("SEND DSLR SHUTTER") }
            if (result.isNotBlank()) Text(result, color = OmegaColors.MutedSlate, fontSize = 12.sp)
        }
    }
}

@Composable
private fun IrProfileMatchingCard() {
    val context = LocalContext.current
    val store = remember(context) { context.getSharedPreferences("owned_ir_reference_profiles", android.content.Context.MODE_PRIVATE) }
    var label by remember { mutableStateOf("") }
    var reference by remember { mutableStateOf("") }
    var observed by remember { mutableStateOf("") }
    var result by remember { mutableStateOf("") }
    fun references(): Map<String, String> = store.all.mapNotNull { (key, value) ->
        (value as? String)?.let { key to it }
    }.toMap()
    Column(Modifier.fillMaxWidth().omegaGlassCard(18.dp).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("IR PROFILE IDENTIFICATION", color = OmegaColors.IceWhite, fontWeight = FontWeight.Bold)
        Text("Compare a captured raw signal with your labeled references. A match is a candidate, not verified manufacturer identification.",
            color = OmegaColors.MutedSlate, fontSize = 12.sp)
        OutlinedTextField(value = label, onValueChange = { if (it.length <= 64) label = it },
            label = { Text("Reference brand / model label") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(value = reference, onValueChange = { if (it.length <= 12000) reference = it },
            label = { Text("Known raw frame") }, modifier = Modifier.fillMaxWidth(), maxLines = 3)
        OutlinedButton(enabled = label.isNotBlank() && com.example.control.IrPulsePolicy.parse(reference)?.singleOrNull()?.pulses?.size?.let { it >= 8 } == true,
            onClick = {
                val existing = references()
                val key = label.trim()
                if (existing.size < 16 || key in existing) {
                    store.edit().putString(key, reference).apply()
                    result = "Reference saved."
                } else result = "16-reference limit reached. Clear references first."
            }) { Text("SAVE REFERENCE") }
        OutlinedTextField(value = observed, onValueChange = { if (it.length <= 12000) observed = it },
            label = { Text("Observed raw frame") }, modifier = Modifier.fillMaxWidth(), maxLines = 3)
        Button(enabled = com.example.control.IrPulsePolicy.parse(observed)?.size == 1, onClick = {
            val candidates = com.example.control.IrPulsePolicy.matchingProfiles(observed, references())
            result = when (candidates.size) {
                0 -> "No matching reference; brand unknown."
                1 -> "Candidate: " + candidates.first() + " (not verified)."
                else -> "Ambiguous candidates: " + candidates.joinToString(", ")
            }
        }) { Text("MATCH SIGNAL") }
        OutlinedButton(onClick = { store.edit().clear().apply(); result = "References cleared." }) { Text("CLEAR REFERENCES") }
        Text(result, color = OmegaColors.MutedSlate, fontSize = 12.sp)
    }
}

@Composable
private fun OwnedUsbBridgeCard() {
    val context = LocalContext.current
    val app = context.applicationContext
    val scope = rememberCoroutineScope()
    val bridge = com.example.control.OwnedUsbIrBridge
    var devices by remember { mutableStateOf(bridge.devices(app)) }
    var selected by remember { mutableStateOf<com.example.control.OwnedUsbIrBridge.Device?>(null) }
    var permitted by remember { mutableStateOf(false) }
    var codes by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf("") }
    // Permission callback never dispatches a command. Re-read actual OS permission.
    androidx.compose.runtime.DisposableEffect(app) {
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: android.content.Context?, intent: android.content.Intent?) {
                if (intent?.action == bridge.PERMISSION_ACTION) {
                    devices = bridge.devices(app)
                    permitted = selected?.let { bridge.permitted(app, it) } == true
                    result = if (permitted) "USB access granted; press Send to transmit." else "USB access not granted."
                }
            }
        }
        val registered = runCatching {
            androidx.core.content.ContextCompat.registerReceiver(app, receiver,
                android.content.IntentFilter(bridge.PERMISSION_ACTION),
                androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
        }.isSuccess
        onDispose { if (registered) runCatching { app.unregisterReceiver(receiver) } }
    }
    Column(Modifier.fillMaxWidth().omegaGlassCard(18.dp).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("DIY USB IR BRIDGE", color = OmegaColors.IceWhite, fontWeight = FontWeight.Bold)
        Text("Requires owner-built JARVIS_IR_V1 firmware (vendor interface 255/74/1, bulk IN/OUT). Not a generic USB or ESP32 driver.",
            color = OmegaColors.MutedSlate, fontSize = 12.sp)
        OutlinedButton(enabled = !busy, onClick = {
            devices = bridge.devices(app)
            if (selected !in devices) selected = null
            permitted = selected?.let { bridge.permitted(app, it) } == true
        }) { Text("REFRESH USB DEVICES") }
        if (devices.isEmpty()) Text("No compatible bridge detected.", color = OmegaColors.MutedSlate, fontSize = 12.sp)
        devices.forEach { device ->
            OutlinedButton(enabled = !busy, onClick = {
                selected = device; permitted = bridge.permitted(app, device)
            }) {
                Text((if (selected == device) "Selected: " else "") + "USB " + device.vendor + ":" + device.product + " #" + device.id)
            }
        }
        val device = selected
        OutlinedButton(enabled = !busy && device != null, onClick = {
            if (device != null) {
                result = if (bridge.requestPermission(app, device)) "Check Android USB permission, then refresh."
                    else "USB permission request unavailable."
            }
        }) { Text("REQUEST USB ACCESS") }
        OutlinedTextField(value = codes, onValueChange = { if (it.length <= 12000) codes = it },
            label = { Text("Single owned-device raw IR frame") }, modifier = Modifier.fillMaxWidth(), enabled = !busy)
        Button(enabled = !busy && permitted && device != null && bridge.payload(codes) != null, onClick = {
            if (device != null) {
                val raw = codes
                val generation = com.example.control.AgentHudBus.currentAbortGeneration()
                busy = true
                scope.launch {
                    try { result = bridge.transmit(app, device, raw, generation) }
                    finally { busy = false }
                }
            }
        }) { Text(if (busy) "BRIDGE BUSY" else "SEND ONE FRAME") }
        Text(result, color = OmegaColors.MutedSlate, fontSize = 12.sp)
    }
}

@Composable
private fun WebsiteWatchCard() {
    val context = LocalContext.current
    val app = context.applicationContext
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf(com.example.evo.WebsiteWatchPolicy.currentUrl(app)) }
    var status by remember { mutableStateOf(com.example.evo.WebsiteWatchPolicy.status(app)) }
    var busy by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(app) {
        while (true) {
            status = com.example.evo.WebsiteWatchPolicy.status(app)
            kotlinx.coroutines.delay(5000L)
        }
    }
    Column(Modifier.fillMaxWidth().omegaGlassCard(18.dp).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("WEBSITE CHANGE WATCH", color = OmegaColors.IceWhite, fontWeight = FontWeight.Bold)
        Text("Monitor public HTTPS page text every 15 minutes or later (Android scheduling). No login, cookies or AI execution.",
            color = OmegaColors.MutedSlate, fontSize = 12.sp)
        OutlinedTextField(value = url, onValueChange = { if (it.length <= 500) url = it },
            label = { Text("Public HTTPS URL") }, modifier = Modifier.fillMaxWidth(), enabled = !busy)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = !busy && com.example.evo.WebsiteWatchPolicy.normalizedUrl(url) != null, onClick = {
                busy = true
                val selected = url
                scope.launch {
                    try {
                        val accepted = com.example.evo.WebsiteWatchPolicy.start(app, selected)
                        status = if (accepted) "Scheduled; initial fingerprint pending." else "Invalid, unavailable or non-public HTTPS address."
                    } finally { busy = false }
                }
            }) { Text("START WATCH") }
            OutlinedButton(enabled = !busy, onClick = {
                com.example.evo.WebsiteWatchPolicy.stop(app)
                status = com.example.evo.WebsiteWatchPolicy.status(app)
            }) { Text("STOP") }
        }
        Text(status, color = OmegaColors.MutedSlate, fontSize = 12.sp)
    }
}

@Composable
private fun DeviceQuickControls(uiState: PanduUiState, viewModel: PanduViewModel, onOpenCamera: () -> Unit) {
    var volSlider by remember(uiState.mediaVolumePercent) { mutableFloatStateOf(uiState.mediaVolumePercent.toFloat()) }
    Column(modifier = Modifier.fillMaxWidth().omegaGlassCard(18.dp).padding(14.dp)) {
        Text("DEVICE QUICK CONTROLS", color = OmegaColors.IceWhite, fontSize = 15.sp, fontWeight = FontWeight.Bold)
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
