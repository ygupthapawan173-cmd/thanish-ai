package com.example.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.OmegaColors

@Composable
internal fun OfflineHdVoiceSettings(uiState: PanduUiState, viewModel: PanduViewModel) {
    val s = uiState.settings
    val context = LocalContext.current
    var chooseVoice by remember { mutableStateOf(false) }
    var advanced by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text("Instant wake acknowledgement", color = OmegaColors.IceWhite, fontSize = 12.sp)
            Text("Enabled", color = OmegaColors.EmeraldLive, fontSize = 11.sp)
        }
        Text("Vosk wake • ${if (uiState.bgServiceStatus.contains("Offline local wake")) "Listening" else "Standby"} · HD voice: ${uiState.ttsStatusNote}",
            color = OmegaColors.NeonCyan, fontSize = 11.sp, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(onClick = { viewModel.previewVoice(s.languageTag != "en-IN", s.offlineVoicePreferred) }, modifier = Modifier.weight(1f)) { Text("Test Voice") }
            OutlinedButton(onClick = { chooseVoice = true }, modifier = Modifier.weight(1f)) { Text(s.geminiTtsVoice) }
        }
        TextButton(onClick = { advanced = !advanced }) { Text(if (advanced) "Hide voice options" else "Voice options") }
        if (advanced) {
            BrainToggleRow("Prefer offline voice", s.offlineVoicePreferred) { checked -> viewModel.updateSettings { it.copy(offlineVoicePreferred = checked) } }
            BrainToggleRow("Robotic command voice", s.roboticCommandVoice) { checked -> viewModel.updateSettings { it.copy(roboticCommandVoice = checked) } }
            BrainToggleRow("Night whisper", s.nightWhisperEnabled) { checked -> viewModel.updateSettings { it.copy(nightWhisperEnabled = checked) } }
            OutlinedButton(onClick = { runCatching { context.startActivity(android.content.Intent(android.speech.tts.TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA)) } }) { Text("Install offline voice data") }
        }
    }
    if (chooseVoice) AlertDialog(onDismissRequest = { chooseVoice = false }, title = { Text("Gemini voice") }, text = {
        Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            com.example.voice.VoiceSpeechPolicy.geminiNaturalVoices.forEach { voice ->
                TextButton(onClick = { viewModel.updateSettings { it.copy(geminiTtsVoice = voice) }; chooseVoice = false }) { Text(voice) }
            }
        }
    }, confirmButton = { TextButton(onClick = { chooseVoice = false }) { Text("Close") } })
}
