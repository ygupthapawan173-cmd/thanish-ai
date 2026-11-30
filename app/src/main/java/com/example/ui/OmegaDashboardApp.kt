package com.example.ui

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import com.example.R
import com.example.ui.components.MicFirstLaunchPermissions
import android.content.pm.PackageManager
import androidx.compose.animation.Crossfade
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
import androidx.compose.material.icons.rounded.Stop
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

@Composable
fun OmegaDashboardApp(viewModel: PanduViewModel) {
    val uiState by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val reduced = LocalReducedRendering.current
    val tabState = rememberSaveableStateHolder()
    val haptic = LocalHapticFeedback.current
    BackHandler(enabled = uiState.currentTab != JarvisTab.HOME) {
        if (uiState.currentTab == JarvisTab.SETTINGS && uiState.settingsCategoryPage >= 0) viewModel.openSettingsPage(-1)
        else if (uiState.currentTab == JarvisTab.VOICE && uiState.settingsCategoryPage >= 0) viewModel.navigateTo(JarvisTab.VOICE)
        else viewModel.navigateTo(JarvisTab.HOME)
    }
    MicFirstLaunchPermissions(viewModel)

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
            if (uiState.currentTab == JarvisTab.HOME) {
                Text(
                    text = "JARVIS INFINITY ${BuildConfig.VERSION_NAME.substringBefore(' ')}",
                    modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 12.dp, bottom = 4.dp),
                    color = OmegaColors.MutedSlate, fontSize = 11.sp, letterSpacing = 1.2.sp
                )
            } else {
            // Compact Top Identity Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Icon(painterResource(R.drawable.mic_ic_jarvis_helmet), contentDescription = null, tint = OmegaColors.NeonCyan, modifier = Modifier.size(36.dp))
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "J.A.R.V.I.S",
                        color = OmegaColors.IceWhite,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp
                    )
                    Text(
                        text = "${BuildConfig.VERSION_NAME.substringBefore(' ')} · MASTER INTELLIGENCE CORE",
                        color = OmegaColors.NeonCyan,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                val activeNow = uiState.isListening || uiState.isThinking || uiState.isSpeaking ||
                    uiState.liveDuplexState.isConnected || uiState.openAiLiveState.isConnected
                if (!activeNow) {
                    Text(if (uiState.internetValidated) "ONLINE" else "OFFLINE", color = if (uiState.internetValidated) OmegaColors.EmeraldLive else OmegaColors.AmberWarn, fontSize = 10.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.omegaGlassCard(12.dp).padding(horizontal = 10.dp, vertical = 7.dp))
                }
                if (activeNow) {
                    IconButton(
                        onClick = { viewModel.stopAllActivity() },
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(OmegaColors.CrimsonErr.copy(alpha = 0.2f))
                    ) {
                        Icon(Icons.Rounded.Stop, contentDescription = "Stop All", tint = OmegaColors.CrimsonErr)
                    }
                }
            }

            }
            // One dismissible in-app status banner on every destination
            uiState.statusBanner?.let { banner ->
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
                Crossfade(targetState = uiState.currentTab, animationSpec = tween(if (reduced) 0 else 220), label = "Sapphire navigation") { tab ->
                    tabState.SaveableStateProvider(tab.name) {
                    if (tab == JarvisTab.HOME) HomeTabScreen(uiState = uiState, viewModel = viewModel, onOpenCamera = openCameraSafely)
                    else CosmicSecondaryStyle {
                        when (tab) {
                            JarvisTab.DASHBOARD -> DashboardTabScreen(uiState = uiState, viewModel = viewModel)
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

            // Elite CAM inspired floating dock with direct access to existing destinations.
            val primaryTabs = listOf(JarvisTab.HOME, JarvisTab.AI_BRAIN, JarvisTab.VOICE, JarvisTab.CONTROL, JarvisTab.SETTINGS)
            val selectedTab = if (uiState.currentTab in primaryTabs) uiState.currentTab else JarvisTab.SETTINGS
            BoxWithConstraints(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp).height(78.dp)
            ) {
                val cellWidth = maxWidth / primaryTabs.size
                val pillOffset by animateDpAsState(cellWidth * primaryTabs.indexOf(selectedTab),
                    animationSpec = tween(if (reduced) 0 else 230, easing = FastOutSlowInEasing), label = "Dock selection")
                Canvas(Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    val y = h * 0.22f
                    val path = Path().apply {
                        moveTo(0f, y + 14.dp.toPx())
                        quadraticBezierTo(0f, y, 16.dp.toPx(), y)
                        lineTo(w * 0.34f, y)
                        cubicTo(w * 0.41f, y, w * 0.40f, 2.dp.toPx(), w * 0.50f, 2.dp.toPx())
                        cubicTo(w * 0.60f, 2.dp.toPx(), w * 0.59f, y, w * 0.66f, y)
                        lineTo(w - 16.dp.toPx(), y)
                        quadraticBezierTo(w, y, w, y + 14.dp.toPx())
                        lineTo(w, h - 14.dp.toPx())
                        quadraticBezierTo(w, h, w - 14.dp.toPx(), h)
                        lineTo(14.dp.toPx(), h)
                        quadraticBezierTo(0f, h, 0f, h - 14.dp.toPx())
                        close()
                    }
                    drawPath(path, brush = Brush.verticalGradient(listOf(Color(0xFF2B0A12), Color(0xFF080205))))
                    drawPath(path, brush = Brush.horizontalGradient(listOf(Color(0x88FF1744), Color(0xFFFFB300), Color(0x88FF1744))), style = Stroke(width = 1.dp.toPx()))
                }
                Box(Modifier.offset(x = pillOffset, y = 20.dp).width(cellWidth).height(54.dp)
                    .padding(horizontal = 3.dp).clip(RoundedCornerShape(19.dp))
                    .background(OmegaColors.NeonCyan.copy(alpha = 0.12f)))
                Row(Modifier.fillMaxWidth().padding(top = 18.dp).selectableGroup(), horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically) {
                primaryTabs.forEach { tab ->
                    val selected = selectedTab == tab
                    val icon = when (tab) {
                        JarvisTab.HOME -> R.drawable.mic_ic_nav_home
                        JarvisTab.DASHBOARD -> R.drawable.mic_ic_nav_core
                        JarvisTab.AI_BRAIN -> R.drawable.mic_ic_nav_brain
                        JarvisTab.VOICE -> R.drawable.mic_ic_nav_voice
                        JarvisTab.CONTROL -> R.drawable.mic_ic_nav_control
                        JarvisTab.SETTINGS -> R.drawable.mic_ic_nav_settings
                    }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .offset(y = if (tab == JarvisTab.VOICE) (-12).dp else 0.dp)
                            .heightIn(min = 52.dp)
                            .clip(RoundedCornerShape(22.dp))
                            .selectable(selected = selected, role = Role.Tab, onClick = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); viewModel.navigateTo(tab) })
                            .semantics { contentDescription = tab.label }
                            .padding(vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            painter = painterResource(icon),
                            contentDescription = null,
                            tint = if (selected) OmegaColors.NeonCyan else OmegaColors.MutedSlate,
                            modifier = Modifier.size(if (tab == JarvisTab.VOICE) 32.dp else 23.dp)
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = when(tab) {
                                JarvisTab.AI_BRAIN -> "Chat"
                                JarvisTab.DASHBOARD -> "Core"
                                else -> tab.label
                            },
                            color = if (selected) OmegaColors.IceWhite else OmegaColors.MutedSlate,
                            fontSize = 10.sp,
                            overflow = TextOverflow.Ellipsis,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            maxLines = 1
                        )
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
