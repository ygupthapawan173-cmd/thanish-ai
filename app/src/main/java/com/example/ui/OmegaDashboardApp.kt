package com.example.ui

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import com.example.R
import android.content.pm.PackageManager
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.example.ui.components.LocalReducedRendering
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import com.example.ui.theme.CosmicSecondaryStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.BuildConfig
import com.example.ui.theme.OmegaColors
import com.example.ui.theme.OmegaNavyBackdrop
import com.example.ui.theme.omegaGlassCard

@OptIn(ExperimentalFoundationApi::class, ExperimentalSharedTransitionApi::class)
@Composable
fun OmegaDashboardApp(viewModel: PanduViewModel) {
    val uiState by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val reduced = LocalReducedRendering.current
    val navigationShiftPx = with(androidx.compose.ui.platform.LocalDensity.current) { 18.dp.roundToPx() }
    val persona = uiState.settings.activePersona
    val personaAccent = if (persona == com.example.cognitive.AssistantPersonaMode.FRIDAY)
        Color(0xFFCA9BFF) else Color(0xFF68DDF6)
    val tabState = rememberSaveableStateHolder()
    val haptic = LocalHapticFeedback.current
    val foregroundLive by viewModel.foregroundLiveState.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current
    var liveCameraOpen by remember { mutableStateOf(false) }
    var paletteOpen by remember { mutableStateOf(false) }
    if (paletteOpen) {
        DashboardCommandPalette(onDismiss = { paletteOpen = false }, onSelect = { destination ->
            paletteOpen = false
            if (destination.page >= 0) viewModel.openSettingsPage(destination.page)
            else viewModel.navigateTo(destination.tab)
        })
    }
    val liveCameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted && viewModel.foregroundLiveState.value.isConnected && lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) liveCameraOpen = true
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_PAUSE) liveCameraOpen = false }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(foregroundLive.isConnected, uiState.currentTab) {
        if (!foregroundLive.isConnected || uiState.currentTab != JarvisTab.VOICE) liveCameraOpen = false
    }
    if (liveCameraOpen && foregroundLive.isConnected && uiState.currentTab == JarvisTab.VOICE) {
        AlertDialog(onDismissRequest = { liveCameraOpen = false },
            title = { Text("Live camera · 1 FPS") },
            text = { Column {
                Text("Visible camera frames are sent to the connected Gemini Live session. Stop to end sharing.")
                com.example.ui.components.OmegaLiveCameraPreview(onFrame = { jpeg ->
                    liveCameraOpen && viewModel.sendLiveVisionFrame(jpeg)
                }, onFailure = { liveCameraOpen = false })
            } },
            confirmButton = { TextButton(onClick = { liveCameraOpen = false }) { Text("Stop camera") } })
    }
    BackHandler(enabled = uiState.currentTab != JarvisTab.HOME) {
        viewModel.navigateBack()
    }

    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicturePreview()
    ) { bitmap ->
        if (bitmap != null) viewModel.attachVisionBitmap(bitmap)
    }

    val camPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) cameraLauncher.launch(null)
    }

    val openCameraSafely: () -> Unit = {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        if (granted) cameraLauncher.launch(null) else camPermissionLauncher.launch(Manifest.permission.CAMERA)
    }

    LaunchedEffect(uiState.cameraLaunchRequestCount) {
        if (uiState.cameraLaunchRequestCount > 0) {
            openCameraSafely()
        }
    }

    OmegaNavyBackdrop(cosmic = uiState.currentTab != JarvisTab.HOME) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
        ) {
            val identityLayout = when (uiState.currentTab) {
                JarvisTab.HOME -> 0
                JarvisTab.SETTINGS, JarvisTab.AI_BRAIN -> 2
                else -> 1
            }
            SharedTransitionLayout(modifier = Modifier.fillMaxWidth()) {
                AnimatedContent(targetState = identityLayout, transitionSpec = {
                    fadeIn(tween(if (reduced) 0 else 190)).togetherWith(fadeOut(tween(if (reduced) 0 else 190)))
                }, label = "Assistant identity") { layout ->
                    val identity = if (reduced) Modifier else Modifier.sharedBounds(
                        rememberSharedContentState(key = "assistant-identity"),
                        animatedVisibilityScope = this@AnimatedContent,
                        boundsTransform = { _, _ -> tween(190) }
                    )
                    if (layout == 0) {
                        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = "${persona.displayName} V1000 • NEURAL MATRIX",
                    modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 5.dp, bottom = 2.dp),
                    color = OmegaColors.MutedSlate, fontSize = 10.sp, letterSpacing = 1.2.sp
                )
                Text(
                    text = "${persona.displayName} • ${uiState.settings.assistantSelection.name} MODE",
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                        .then(identity)
                        .clip(RoundedCornerShape(16.dp))
                        .background(personaAccent.copy(alpha = 0.10f))
                        .border(1.dp, personaAccent.copy(alpha = 0.40f), RoundedCornerShape(16.dp))
                        .padding(horizontal = 12.dp, vertical = 3.dp),
                    color = personaAccent, fontSize = 10.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                        }
                    } else if (layout == 1) {
            // Compact Top Identity Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Icon(painterResource(R.drawable.mic_ic_jarvis_helmet), contentDescription = null, tint = personaAccent, modifier = Modifier.size(36.dp))
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = uiState.settings.activePersona.displayName,
                        modifier = identity,
                        color = OmegaColors.IceWhite,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp
                    )
                    Text(
                        text = "${uiState.settings.assistantSelection.name} MODE • V1000",
                        color = personaAccent,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                val activeNow = uiState.isListening || uiState.isThinking || uiState.isSpeaking ||
                    uiState.liveDuplexState.isConnected
                if (!activeNow) {
                    Text(if (uiState.internetValidated) "ONLINE" else "OFFLINE", color = if (uiState.internetValidated) OmegaColors.EmeraldLive else OmegaColors.AmberWarn, fontSize = 10.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.omegaGlassCard(12.dp).padding(horizontal = 10.dp, vertical = 7.dp))
                }
            }

            }
                }
            }
            if (uiState.currentTab == JarvisTab.DASHBOARD || uiState.currentTab == JarvisTab.CONTROL) {
                TextButton(onClick = { paletteOpen = true }, modifier = Modifier.align(Alignment.End).padding(end = 12.dp)) {
                    Text("Find screen or setting", color = personaAccent, fontSize = 12.sp)
                }
            }
            if (uiState.currentTab == JarvisTab.VOICE && foregroundLive.isConnected) {
                TextButton(onClick = {
                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) liveCameraOpen = true
                    else liveCameraPermission.launch(Manifest.permission.CAMERA)
                }, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("Start Live Camera (shares frames with Gemini)") }
            }
            // Keep direct device-action feedback; avoid routine global status popups.
            uiState.statusBanner?.takeIf { uiState.currentTab == JarvisTab.CONTROL }?.let { banner ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .omegaGlassCard(cornerRadius = 12.dp, highlighted = true)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = banner,
                        color = OmegaColors.IceWhite,
                        fontSize = 12.sp,
                        modifier = Modifier.weight(1f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Dismiss",
                        color = OmegaColors.NeonCyan,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clickable { viewModel.clearBanner() }
                            .padding(start = 10.dp)
                    )
                }
            }

            // Main Content Area
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                AnimatedContent(targetState = uiState.currentTab, transitionSpec = {
                    val duration = if (reduced) 0 else 190
                    val direction = if (targetState.ordinal >= initialState.ordinal) 1 else -1
                    (fadeIn(tween(duration)) + slideInHorizontally(tween(duration)) { if (reduced) 0 else direction * navigationShiftPx })
                        .togetherWith(fadeOut(tween(duration)) + slideOutHorizontally(tween(duration)) { if (reduced) 0 else -direction * navigationShiftPx })
                }, label = "ELITE navigation") { tab ->
                    tabState.SaveableStateProvider(tab.name) {
                    if (tab == JarvisTab.HOME) HomeTabScreen(uiState = uiState, viewModel = viewModel, onOpenCamera = openCameraSafely)
                    else CosmicSecondaryStyle {
                        when (tab) {
                            JarvisTab.DASHBOARD -> DashboardTabScreen(uiState = uiState, viewModel = viewModel, onOpenCamera = openCameraSafely)
                            JarvisTab.AI_BRAIN -> AiBrainTabScreen(uiState = uiState, viewModel = viewModel, onOpenCamera = openCameraSafely)
                            JarvisTab.VOICE -> VoiceTabScreen(uiState = uiState, viewModel = viewModel)
                            JarvisTab.CONTROL -> ControlTabScreen(uiState = uiState, viewModel = viewModel, onOpenCamera = openCameraSafely)
                            JarvisTab.SETTINGS -> SettingsTabScreen(uiState = uiState, viewModel = viewModel)
                            JarvisTab.HOME -> Unit
                        }
                    }
                    }
                }
            }
            // IDs 215, 261-266: Contextual Action Toolbar & Palette Shortcut on Dashboard / Control
            if (uiState.currentTab == JarvisTab.DASHBOARD || uiState.currentTab == JarvisTab.CONTROL) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TextButton(onClick = { viewModel.navigateTo(JarvisTab.CONTROL) }, modifier = Modifier.weight(1f)) {
                        Text("Controls", color = personaAccent, fontSize = 11.sp)
                    }
                    TextButton(onClick = { viewModel.captureScreenVisionAndAsk() }, modifier = Modifier.weight(1f)) {
                        Text("Vision", color = personaAccent, fontSize = 11.sp)
                    }
                    TextButton(onClick = { paletteOpen = true }, modifier = Modifier.weight(1f)) {
                        Text("Palette", color = personaAccent, fontSize = 11.sp)
                    }
                    TextButton(onClick = { viewModel.openSettingsPage(6) }, modifier = Modifier.weight(1f)) {
                        Text("Evolution", color = personaAccent, fontSize = 11.sp)
                    }
                }
            }

            // Original five-position ELITE dock. Centre is an action, not a dummy screen.
            val selectedIndex = SettingsSearchPolicy.dockIndex(uiState.currentTab, uiState.settingsCategoryPage)
            val micActive = uiState.isListening || uiState.isSpeaking || uiState.isThinking ||
                uiState.liveDuplexState.isConnected || uiState.liveDuplexState.isConnecting
            BoxWithConstraints(
                modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 16.dp).height(64.dp)
            ) {
                val cellWidth = maxWidth / 5
                val pillOffset by animateDpAsState(cellWidth * selectedIndex,
                    animationSpec = tween(if (reduced) 0 else 240, easing = FastOutSlowInEasing), label = "Dock selection")
                Box(Modifier.fillMaxSize().clip(RoundedCornerShape(36.dp))
                    .background(Brush.linearGradient(listOf(Color(0xFF2B303A), Color(0xFF14171D))))
                    .border(1.2.dp, personaAccent.copy(alpha = 0.30f), RoundedCornerShape(36.dp)))
                Canvas(Modifier.fillMaxWidth().height(24.dp).offset(y = (-12).dp)) {
                    val mid = size.width / 2f
                    val shoulder = 36.dp.toPx()
                    val baseline = size.height * 0.70f
                    val crest = size.height * 0.12f
                    val path = Path().apply {
                        moveTo(12.dp.toPx(), baseline)
                        lineTo(mid - shoulder * 1.45f, baseline)
                        cubicTo(mid - shoulder, baseline, mid - shoulder, crest, mid, crest)
                        cubicTo(mid + shoulder, crest, mid + shoulder, baseline, mid + shoulder * 1.45f, baseline)
                        lineTo(size.width - 12.dp.toPx(), baseline)
                    }
                    if (!reduced) drawPath(path, personaAccent.copy(alpha = 0.18f), style = Stroke(4.5.dp.toPx()))
                    drawPath(path, personaAccent.copy(alpha = 0.85f), style = Stroke(1.6.dp.toPx()))
                }
                Box(Modifier.offset(x = pillOffset).width(cellWidth).height(58.dp)
                    .padding(horizontal = 4.dp, vertical = 3.dp).clip(RoundedCornerShape(24.dp))
                    .background(Brush.linearGradient(listOf(personaAccent.copy(alpha = 0.18f), Color(0x66000000))))
                    .border(1.2.dp, personaAccent.copy(alpha = 0.36f), RoundedCornerShape(24.dp)))
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp).selectableGroup(),
                    horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                    listOf("Home", "Chat", "Mic", "Auto", "Settings").forEachIndexed { index, label ->
                        if (index == 2) {
                            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                Box(Modifier.offset(y = (-8).dp).size(56.dp).clip(RoundedCornerShape(28.dp))
                                    .background(Brush.linearGradient(if (micActive)
                                        listOf(personaAccent, personaAccent.copy(alpha = 0.72f))
                                        else listOf(personaAccent.copy(alpha = 0.85f), OmegaColors.SurfaceNavy)))
                                    .border(1.2.dp, OmegaColors.IceWhite.copy(alpha = 0.55f), RoundedCornerShape(28.dp))
                                    .combinedClickable(onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        if (micActive) viewModel.stopAllActivity() else viewModel.toggleVoiceListening()
                                    }, onLongClick = {
                                        viewModel.stopAllActivity()
                                        viewModel.toggleBackgroundWake(false)
                                    }, onLongClickLabel = "Stop assistant and background wake")
                                    .semantics { contentDescription = if (micActive) "Stop voice" else "Start voice" },
                                    contentAlignment = Alignment.Center) {
                                    Icon(painterResource(R.drawable.mic_ic_nav_voice), contentDescription = null,
                                        tint = OmegaColors.IceWhite, modifier = Modifier.size(28.dp))
                                }
                            }
                        } else {
                            val selected = selectedIndex == index
                            val scale by animateFloatAsState(if (selected) 1f else 0.92f,
                                animationSpec = if (reduced) androidx.compose.animation.core.snap() else spring(dampingRatio = 0.65f, stiffness = 420f),
                                label = "Dock icon")
                            Column(Modifier.weight(1f).heightIn(min = 52.dp).clip(RoundedCornerShape(22.dp))
                                .selectable(selected = selected, role = Role.Tab, onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    when (index) {
                                        0 -> viewModel.navigateTo(JarvisTab.HOME)
                                        1 -> viewModel.navigateTo(JarvisTab.AI_BRAIN)
                                        3 -> viewModel.navigateTo(JarvisTab.DASHBOARD)
                                        4 -> viewModel.navigateTo(JarvisTab.SETTINGS)
                                        else -> Unit
                                    }
                                }).semantics { contentDescription = label }.padding(vertical = 6.dp),
                                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                if (index == 3) {
                                    Icon(Icons.Rounded.Dashboard, contentDescription = null,
                                        tint = if (selected) personaAccent else OmegaColors.MutedSlate,
                                        modifier = Modifier.size(22.dp).graphicsLayer { scaleX = scale; scaleY = scale })
                                } else {
                                    val icon = when (index) {
                                        0 -> R.drawable.mic_ic_nav_home
                                        1 -> R.drawable.mic_ic_nav_brain
                                        else -> R.drawable.mic_ic_nav_settings
                                    }
                                    Icon(painterResource(icon), contentDescription = null,
                                        tint = if (selected) personaAccent else OmegaColors.MutedSlate,
                                        modifier = Modifier.size(22.dp).graphicsLayer { scaleX = scale; scaleY = scale })
                                }
                                Spacer(Modifier.height(3.dp))
                                Text(label, color = if (selected) OmegaColors.IceWhite else OmegaColors.MutedSlate,
                                    fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
                            }
                        }
                    }
                }
            }
        }
    }

    // Explicit Notification Reply Confirmation Dialog (Calls & Messages protection)
    uiState.pendingNotifReply?.let { pending ->
        AlertDialog(
            onDismissRequest = { viewModel.cancelPendingNotifReply() },
            containerColor = OmegaColors.SurfaceNavy,
            shape = RoundedCornerShape(28.dp),
            icon = { Icon(Icons.Rounded.GraphicEq, contentDescription = null, tint = OmegaColors.NeonCyan) },
            title = { Text("Confirm Notification Reply", color = OmegaColors.IceWhite, fontWeight = FontWeight.Bold) },
            text = {
                Column {
                    Text("To: ${pending.senderOrApp}", color = OmegaColors.NeonCyan, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    Text(pending.replyText, color = OmegaColors.IceWhite, fontSize = 14.sp)
                }
            },
            confirmButton = {
                Button(
                    onClick = { viewModel.confirmPendingNotifReply(context) },
                    colors = ButtonDefaults.buttonColors(containerColor = OmegaColors.NeonBlue)
                ) { Text("Confirm Send") }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.cancelPendingNotifReply() }) {
                    Text("Cancel", color = OmegaColors.MutedSlate)
                }
            }
        )
    }
}

/** Navigation-only palette: selecting a destination never executes a phone command. */
@Composable
private fun DashboardCommandPalette(onDismiss: () -> Unit, onSelect: (SettingsSearchPolicy.Destination) -> Unit) {
    var query by remember { mutableStateOf("") }
    val matches = remember(query) { SettingsSearchPolicy.findDestinations(query) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Command palette") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                androidx.compose.material3.OutlinedTextField(value = query,
                    onValueChange = { query = it.take(SettingsSearchPolicy.MAX_QUERY) },
                    singleLine = true, label = { Text("Search screens and settings") },
                    modifier = Modifier.fillMaxWidth())
                Text("${matches.size} destinations · navigation only", fontSize = 11.sp, color = OmegaColors.MutedSlate)
                if (matches.isEmpty()) Text("No matching destination.")
                androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    items(matches.size) { index ->
                        val item = matches[index]
                        TextButton(onClick = { onSelect(item) }, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.fillMaxWidth()) {
                                Text(item.title, fontWeight = FontWeight.SemiBold)
                                Text(item.subtitle, fontSize = 11.sp, color = OmegaColors.MutedSlate)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}
