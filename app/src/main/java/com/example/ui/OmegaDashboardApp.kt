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
        else if (uiState.currentTab in setOf(JarvisTab.VOICE, JarvisTab.CONTROL, JarvisTab.DASHBOARD)) viewModel.openSettingsPage(-1)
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

    LaunchedEffect(uiState.currentTab, uiState.statusBanner) {
        if (uiState.currentTab == JarvisTab.HOME) {
            uiState.statusBanner?.let { android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_SHORT).show() }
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

            // Dismissible Status Toast Banner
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
                        text = "OK",
                        color = OmegaColors.NeonCyan,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clickable { viewModel.clearBanner() }
                            .padding(start = 10.dp)
                    )
                }
            }

            }

            // Main Content Area (Strictly 6 Primary Tabs — Section 14)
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

            // Three primary tabs; legacy tools remain accessible on demand from Settings.
            val primaryTabs = listOf(JarvisTab.HOME, JarvisTab.AI_BRAIN, JarvisTab.SETTINGS)
            val selectedTab = when (uiState.currentTab) {
                JarvisTab.HOME -> JarvisTab.HOME
                JarvisTab.AI_BRAIN -> JarvisTab.AI_BRAIN
                else -> JarvisTab.SETTINGS
            }
            BoxWithConstraints(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)
                    .clip(RoundedCornerShape(30.dp))
                    .background(Brush.horizontalGradient(listOf(Color(0xE50A234D), Color(0xE5122459), Color(0xE52E1459))))
                    .border(1.dp, Brush.horizontalGradient(listOf(Color(0x5565E9FF), Color(0x228C8AFF), Color(0x555D78FF))), RoundedCornerShape(30.dp))
                    .padding(horizontal = 4.dp, vertical = 6.dp)
            ) {
                val cellWidth = maxWidth / primaryTabs.size
                val pillOffset by animateDpAsState(cellWidth * primaryTabs.indexOf(selectedTab),
                    animationSpec = tween(if (reduced) 0 else 260, easing = FastOutSlowInEasing), label = "Dock active pill")
                Box(Modifier.offset(x = pillOffset).width(cellWidth).height(52.dp)
                    .clip(RoundedCornerShape(22.dp)).background(OmegaColors.NeonCyan.copy(alpha = 0.15f))
                    .border(1.dp, OmegaColors.NeonCyan.copy(alpha = 0.24f), RoundedCornerShape(22.dp)))
                Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.SpaceEvenly,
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
                            modifier = Modifier.size(25.dp)
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = when(tab) {
                                JarvisTab.AI_BRAIN -> "Brain"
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
