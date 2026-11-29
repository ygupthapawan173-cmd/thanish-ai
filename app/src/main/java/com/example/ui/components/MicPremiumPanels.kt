package com.example.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ai.EngineId
import com.example.ai.EngineHealthState
import com.example.ai.EngineReadiness
import com.example.ai.EngineReadinessPolicy
import com.example.ai.EngineTelemetry
import androidx.compose.ui.platform.LocalContext
import com.example.ai.MasterIntelligenceCore
import com.example.ui.PanduUiState
import com.example.ui.PanduViewModel
import com.example.ui.JarvisTab
import com.example.ui.theme.OmegaColors
import com.example.ui.theme.omegaGlassCard

@Composable
fun MicTelemetryPanels(state: PanduUiState) {
    val core by MasterIntelligenceCore.snapshot.collectAsState()
    val ram = if (state.ramTotalMb > 0) "${(state.ramTotalMb - state.ramFreeMb).coerceAtLeast(0)} / ${state.ramTotalMb} MB" else "Unavailable"
    val ack = if (state.measuredAckLatencyMs > 0) "${state.measuredAckLatencyMs} ms" else "Not measured"
    val measured = core.engines[EngineId.BATTERY]?.updatedAtMs ?: 0L
    val battery = if (measured > 0L) "${core.resources.batteryPercent}%" else "Unavailable"
    val thermal = if (measured <= 0L) "Unavailable" else if (core.resources.thermalSevere) "Severe" else "Below severe"
    val items = listOf("CPU cores" to "${Runtime.getRuntime().availableProcessors()}", "RAM used" to ram, "Battery" to battery, "Thermal" to thermal,
        "Ack playback start" to ack, "Microphone" to (if (state.settings.micPrivacyMuted) "Muted" else if (state.isListening) "Listening" else if (state.micPermGranted) "Allowed" else "Not granted"),
        "Network" to (if (state.internetValidated) "Validated" else "Offline"), "AI last model" to state.lastModelUsed.ifBlank { "Not used" })
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                pair.forEach { (label, value) ->
                    Column(Modifier.weight(1f).omegaGlassCard(12.dp).padding(8.dp)) {
                        Text(label, color = OmegaColors.MutedSlate, fontSize = 10.sp)
                        Text(value, color = OmegaColors.IceWhite, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        Text("Core budget: ${core.budget.label} · Ack is playback start, not total wake latency", color = OmegaColors.MutedSlate, fontSize = 10.sp)
    }
}

internal fun engineReadiness(id: EngineId, data: EngineTelemetry?, state: PanduUiState, wakeConfigured: Boolean): EngineReadiness {
    val settings = state.settings
    val aiConfigured = settings.effectiveGeminiKey().isNotBlank() || settings.effectiveOpenAiKey().isNotBlank() ||
        state.slots.any { it.enabled && it.apiKey.isNotBlank() && it.provider != com.example.data.SlotProvider.SARVAM }
    val configured = when (id) {
        EngineId.AI_BRAIN, EngineId.API -> aiConfigured
        EngineId.INTERNET_SEARCH -> aiConfigured && settings.webSearchGrounding
        EngineId.BACKGROUND -> settings.wakeWordEnabled && wakeConfigured
        EngineId.MOBILE_CONTROL -> state.accessibilityConnected
        EngineId.VISION -> state.cameraPermGranted
        else -> true
    }
    val degraded = data?.health == EngineHealthState.DEGRADED || data?.health == EngineHealthState.ISOLATED ||
        when (id) {
            EngineId.AI_BRAIN, EngineId.API, EngineId.INTERNET_SEARCH -> configured && !state.internetValidated
            EngineId.SPEECH_RECOGNITION -> !state.micPermGranted || settings.micPrivacyMuted
            EngineId.BACKGROUND -> configured && (!state.micPermGranted || !state.notifPermGranted || settings.micPrivacyMuted)
            else -> false
        }
    val verified = when (id) {
        EngineId.BACKGROUND -> state.bgServiceStatus.contains("Listening • Offline local wake")
        EngineId.BATTERY, EngineId.PERFORMANCE -> (data?.successCount ?: 0L) > 0L
        else -> (data?.verifiedAtMs ?: 0L) > 0L
    }
    return EngineReadinessPolicy.evaluate(configured, verified, degraded)
}

@Composable
fun MicEngineCommandCenter(viewModel: PanduViewModel, detailed: Boolean = false) {
    val core by MasterIntelligenceCore.snapshot.collectAsState()
    val state by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val wakeConfigured by androidx.compose.runtime.produceState(false, context, state.bgServiceStatus) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { android.os.Build.VERSION.SDK_INT >= 31 && android.speech.SpeechRecognizer.isOnDeviceRecognitionAvailable(context) }.getOrDefault(false)
        }
    }
    val readiness = EngineId.entries.associateWith { engineReadiness(it, core.engines[it], state, wakeConfigured) }
    val observed = core.engines.values.count { it.updatedAtMs > 0L && it.successCount + it.failureCount > 0L }
    Column(Modifier.fillMaxWidth().omegaGlassCard(18.dp, highlighted = true).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("15 ENGINE COMMAND CENTER", color = OmegaColors.NeonCyan, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Text("$observed / ${EngineId.entries.size} engines with recorded events · not a QA pass count", color = OmegaColors.MutedSlate, fontSize = 11.sp)
        Text("${readiness.values.count { it == EngineReadiness.READY }} / 15 verified ready · ${core.isolatedEngineCount} isolated", color = OmegaColors.NeonCyan, fontSize = 11.sp)
        val sections = listOf(
            "VOICE & AI" to listOf(EngineId.VOICE, EngineId.SPEECH_RECOGNITION, EngineId.AI_BRAIN, EngineId.API, EngineId.INTERNET_SEARCH),
            "ACTIONS" to listOf(EngineId.MOBILE_CONTROL, EngineId.VISION, EngineId.AUTOMATION),
            "SYSTEM & RELIABILITY" to listOf(EngineId.UI_RENDERING, EngineId.BATTERY, EngineId.BACKGROUND, EngineId.SECURITY, EngineId.RECOVERY, EngineId.PERFORMANCE, EngineId.TESTING)
        )
        sections.forEach { (heading, engines) ->
            Text(heading, color = if (heading == "VOICE & AI") OmegaColors.VioletAccent else OmegaColors.NeonCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            engines.chunked(if (detailed) 2 else 3).forEach { group ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                group.forEach { id ->
                    val data = core.engines[id]
                    val health = readiness.getValue(id)
                    val label = health.name
                    val color = when (health) {
                        EngineReadiness.READY -> OmegaColors.EmeraldLive
                        EngineReadiness.DEGRADED -> OmegaColors.AmberWarn
                        else -> OmegaColors.MutedSlate
                    }
                    Column(Modifier.weight(1f).omegaGlassCard(10.dp).clickable {
                        when (id) {
                            EngineId.VOICE, EngineId.SPEECH_RECOGNITION -> viewModel.navigateTo(JarvisTab.VOICE)
                            EngineId.AI_BRAIN, EngineId.INTERNET_SEARCH -> viewModel.navigateTo(JarvisTab.AI_BRAIN)
                            EngineId.API -> viewModel.openSettingsPage(0)
                            EngineId.MOBILE_CONTROL, EngineId.VISION, EngineId.AUTOMATION -> viewModel.navigateTo(JarvisTab.CONTROL)
                            EngineId.BATTERY, EngineId.BACKGROUND -> viewModel.openSettingsPage(3)
                            EngineId.SECURITY -> viewModel.openSettingsPage(5)
                            else -> if (!detailed) viewModel.navigateTo(JarvisTab.DASHBOARD) else viewModel.refreshSystemMetrics()
                        }
                    }.padding(8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(id.displayName.removeSuffix(" Engine"), color = OmegaColors.IceWhite, fontSize = 11.sp, maxLines = 2)
                        Text(label, color = color, fontSize = 10.sp)
                        if (detailed && data != null && data.updatedAtMs > 0) {
                            Text("Events: ${data.successCount} OK / ${data.failureCount} failed", color = OmegaColors.MutedSlate, fontSize = 10.sp)
                            if (data.lastLatencyMs > 0) Text("Last: ${data.lastLatencyMs} ms", color = OmegaColors.MutedSlate, fontSize = 10.sp)
                        }
                    }
                }
                repeat((if (detailed) 2 else 3) - group.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        }
        Text("Runtime observations do not establish feature verification.", color = OmegaColors.MutedSlate, fontSize = 10.sp)
    }
}
