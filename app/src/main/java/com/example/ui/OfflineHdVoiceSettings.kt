package com.example.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.OmegaColors
import com.example.voice.OfflineHdVoicePacks
import kotlinx.coroutines.launch

@Composable
internal fun OfflineHdVoiceSettings(uiState: PanduUiState, viewModel: PanduViewModel) {
    val context = LocalContext.current
    var note by remember { mutableStateOf("") }
    val s = uiState.settings
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Offline Telugu Engine", color = OmegaColors.IceWhite, fontSize = 16.sp)
        Text("System-integrated + cloud hybrid", color = OmegaColors.EmeraldLive, fontSize = 13.sp)
        Text("External neural pack downloads are disabled. Offline Telugu availability depends on the installed Android speech engine and local voice data.", color = OmegaColors.MutedSlate, fontSize = 12.sp)
        Text(uiState.ttsStatusNote, color = OmegaColors.NeonCyan, fontSize = 12.sp)
        OutlinedButton(onClick = {
            runCatching { context.startActivity(android.content.Intent(android.provider.Settings.ACTION_VOICE_INPUT_SETTINGS)) }
                .onFailure { note = "Open Android Settings → Languages & input → Voice input." }
        }, modifier = Modifier.fillMaxWidth()) { Text("Android offline recognition settings") }
        OutlinedButton(onClick = {
            runCatching { context.startActivity(android.content.Intent(android.speech.tts.TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA)) }
                .onFailure { note = "Open Android Settings → Text-to-speech output → Install voice data." }
        }, modifier = Modifier.fillMaxWidth()) { Text("Install Android voice data") }
        Row {
            Text("Prefer offline voice", color = OmegaColors.IceWhite, modifier = Modifier.weight(1f))
            Switch(checked = s.offlineVoicePreferred, onCheckedChange = { checked -> viewModel.updateSettings { it.copy(offlineVoicePreferred = checked) } }, colors = com.example.ui.theme.omegaSwitchColors())
        }
        OutlinedButton(onClick = { viewModel.previewOfflineVoice(true) }, modifier = Modifier.fillMaxWidth()) { Text("Test offline Telugu") }
        OutlinedButton(onClick = { viewModel.previewOfflineVoice(false) }, modifier = Modifier.fillMaxWidth()) { Text("Test offline English") }
    }
    Text("Cloud audio consent is required. Turn off offline preference for premium cloud speech.", color = OmegaColors.MutedSlate, fontSize = 11.sp)
    com.example.voice.SarvamVoiceClient.MALE_SPEAKERS.forEach { profile ->
        FilterChip(selected = s.sarvamSpeaker == profile.id, onClick = {
            viewModel.updateSettings { it.copy(sarvamSpeaker = profile.id, sarvamModel = profile.model) }
        }, label = { Text(profile.label, fontSize = 11.sp) })
    }
    Text("Gemini cloud voice (API quota applies)", color = OmegaColors.IceWhite, fontSize = 13.sp)
    listOf("Fenrir", "Charon", "Kore", "Aoede").chunked(2).forEach { pair ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            pair.forEach { voice ->
                FilterChip(selected = s.geminiTtsVoice == voice, onClick = { viewModel.updateSettings { it.copy(geminiTtsVoice = voice) } }, label = { Text(voice) })
            }
        }
    }
    if (note.isNotBlank()) Text(note, color = OmegaColors.NeonCyan, fontSize = 12.sp)
    Text(uiState.ttsStatusNote, color = OmegaColors.MutedSlate, fontSize = 11.sp)
    Text("Voice quality and language availability depend on your installed Android speech engine.", color = OmegaColors.MutedSlate, fontSize = 10.sp)
}

@Composable
internal fun SarvamKeySettings(uiState: PanduUiState, viewModel: PanduViewModel) {
    val s = uiState.settings
    var note by remember { mutableStateOf("") }
    Text("Optional Sarvam premium Telugu / English (API charges may apply)", color = OmegaColors.IceWhite, fontSize = 13.sp)
    var sarvamDraft by remember(s.sarvamApiKey) { mutableStateOf(s.sarvamApiKey) }
    OutlinedTextField(value = sarvamDraft, onValueChange = { sarvamDraft = it },
        label = { Text("Sarvam API key") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = {
            note = runCatching { viewModel.updateSettings { it.copy(sarvamApiKey = sarvamDraft.trim()) } }
                .fold({ "Sarvam key saved securely" }, { "Key could not be saved" })
        }) { Text("Save key") }
        OutlinedButton(onClick = {
            note = runCatching { viewModel.updateSettings { it.copy(sarvamApiKey = "") } }
                .fold({ sarvamDraft = ""; "Sarvam disabled" }, { "Key could not be removed" })
        }) { Text("Remove") }
    }
    if (note.isNotBlank()) Text(note, color = OmegaColors.NeonCyan, fontSize = 12.sp)
}
