package com.example.ui.components

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.example.data.RenderQuality

val LocalReducedRendering = staticCompositionLocalOf { false }
val LocalParticleScale = staticCompositionLocalOf { 1.0f }
val LocalScreenInteractive = staticCompositionLocalOf { true }
val LocalRenderFrameMs = staticCompositionLocalOf { 16L }

@Composable
fun InfinityRenderQuality(quality: RenderQuality, content: @Composable () -> Unit) {
    val context = LocalContext.current.applicationContext
    val power = remember(context) { context.getSystemService(PowerManager::class.java) }
    var interactive by remember { mutableStateOf(power?.isInteractive != false) }
    var saver by remember { mutableStateOf(power?.isPowerSaveMode == true) }
    var low by remember { mutableStateOf(false) }
    var thermalStatus by remember { mutableIntStateOf(0) }
    DisposableEffect(power) {
        if (android.os.Build.VERSION.SDK_INT >= 29 && power != null) {
            val listener = PowerManager.OnThermalStatusChangedListener { status -> thermalStatus = status }
            thermalStatus = runCatching { power.currentThermalStatus }.getOrDefault(0)
            val added = runCatching { power.addThermalStatusListener(context.mainExecutor,listener) }.isSuccess
            onDispose { if (added) runCatching { power.removeThermalStatusListener(listener) } }
        } else onDispose { }
    }
    DisposableEffect(context, power) {
        fun readBattery(intent: Intent?) {
            val level = intent?.getIntExtra("level", -1) ?: -1
            val scale = intent?.getIntExtra("scale", -1) ?: -1
            low = level >= 0 && scale > 0 && level * 100L <= scale * 20L
            saver = power?.isPowerSaveMode == true
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                if (intent?.action == Intent.ACTION_BATTERY_CHANGED) readBattery(intent)
                else {
                    saver = power?.isPowerSaveMode == true
                    interactive = power?.isInteractive != false
                }
            }
        }
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED).apply {
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        val registration = runCatching { ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED) }
        readBattery(registration.getOrNull())
        onDispose { if (registration.isSuccess) runCatching { context.unregisterReceiver(receiver) } }
    }
    val budget by com.example.ai.MasterIntelligenceCore.snapshot.collectAsState()
    val thermal = thermalStatus >= PowerManager.THERMAL_STATUS_SEVERE
    val moderate = thermalStatus >= PowerManager.THERMAL_STATUS_MODERATE
    val reduced = quality.reduced(saver, low, thermal)
    val particleScale = remember(quality, reduced, moderate, budget.budget) {
        val requested = quality.adaptiveParticleScale(budget.budget)
        if (reduced) requested.coerceAtMost(0.25f) else if (moderate) requested.coerceAtMost(0.5f) else requested
    }
    val requestedFrameMs = quality.targetFrameIntervalMs(budget.budget)
    CompositionLocalProvider(
        LocalReducedRendering provides reduced,
        LocalParticleScale provides particleScale,
        LocalScreenInteractive provides interactive,
        LocalRenderFrameMs provides if (reduced) requestedFrameMs.coerceAtLeast(33L) else if (moderate) requestedFrameMs.coerceAtLeast(25L) else requestedFrameMs,
        content = content
    )
}
