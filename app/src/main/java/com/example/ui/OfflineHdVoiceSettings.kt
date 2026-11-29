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
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    var revision by remember { mutableIntStateOf(0) }
    val s = uiState.settings
    Text("Offline HD Voice Packs", color = OmegaColors.IceWhite, fontSize = 15.sp)
    val spokenReady by com.example.voice.PreloadedAckPlayer.spokenReady.collectAsState()
    val englishInstalled = remember(revision, s.englishVoicePack) { OfflineHdVoicePacks.choose(context, "en-IN", s.englishVoicePack) != null }
    Text(when { spokenReady && englishInstalled -> "Spoken Yes Boss audio ready"; englishInstalled -> "Preparing spoken wake audio…"; else -> "Install an English pack for spoken Yes Boss; otherwise local chime" }, color = if (spokenReady && englishInstalled) OmegaColors.EmeraldLive else OmegaColors.AmberWarn, fontSize = 12.sp)
    Text("Download once; speech synthesis has no API cost. Older packs require a fresh integrity-checked download. Telugu is experimental.", color = OmegaColors.MutedSlate, fontSize = 11.sp)
    Row {
        Text("Prefer installed offline voices", color = OmegaColors.IceWhite, modifier = Modifier.weight(1f))
        Switch(checked = s.offlineVoicePreferred, onCheckedChange = { checked -> viewModel.updateSettings { it.copy(offlineVoicePreferred = checked) } }, colors = com.example.ui.theme.omegaSwitchColors())
    }
    OfflineHdVoicePacks.Pack.entries.forEach { pack ->
        val ready = remember(revision, pack) { OfflineHdVoicePacks.installed(context, pack) }
        Text(pack.label, color = OmegaColors.IceWhite, fontSize = 13.sp)
        Text(if (ready) "Downloaded — preview to test" else if (pack.size > 0) "Download ~" + (pack.size / 1000000 + 7) + " MB" else "Download Telugu model", color = OmegaColors.MutedSlate, fontSize = 11.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(enabled = !busy && !ready, onClick = {
                busy = true
                note = "Downloading " + pack.label
                scope.launch {
                    try {
                        val result = OfflineHdVoicePacks.install(context, pack)
                        if (result.isSuccess) viewModel.refreshLocalAck()
                        note = result.fold({ "Files verified; preview to test" }, { it.message ?: "Download failed" })
                    } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (e: Exception) { note = e.message ?: "Download failed" }
                    finally { busy = false; revision++ }
                }
            }) { Text("Download", fontSize = 11.sp) }
            if (ready) {
                if (pack != OfflineHdVoicePacks.Pack.TELUGU) {
                    OutlinedButton(colors = ButtonDefaults.outlinedButtonColors(contentColor = OmegaColors.NeonCyan), enabled = !busy, onClick = { viewModel.updateSettings { it.copy(englishVoicePack = pack.id) } }) {
                        Text(if (s.englishVoicePack == pack.id) "Selected" else "Select", fontSize = 11.sp)
                    }
                }
                OutlinedButton(colors = ButtonDefaults.outlinedButtonColors(contentColor = OmegaColors.NeonCyan), enabled = !busy, onClick = {
                    busy = true
                    scope.launch { try { note = if (OfflineHdVoicePacks.remove(context, pack)) { viewModel.refreshLocalAck(); "Pack removed" } else "Remove failed" } finally { busy = false; revision++ } }
                }) { Text("Delete", fontSize = 11.sp) }
            }
        }
    }
    Text("English speaker ID: " + s.offlineEnglishSpeaker, color = OmegaColors.IceWhite, fontSize = 12.sp)
    var speakerDraft by remember(s.offlineEnglishSpeaker) { mutableFloatStateOf(s.offlineEnglishSpeaker.toFloat()) }
    Slider(value = speakerDraft, onValueChange = { speakerDraft = it }, onValueChangeFinished = { viewModel.updateSettings { it.copy(offlineEnglishSpeaker = speakerDraft.toInt()) } }, valueRange = 0f..7f, steps = 6)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedButton(colors = ButtonDefaults.outlinedButtonColors(contentColor = OmegaColors.NeonCyan), enabled = !busy, onClick = { viewModel.previewOfflineVoice(true) }) { Text("Preview Telugu") }
        OutlinedButton(colors = ButtonDefaults.outlinedButtonColors(contentColor = OmegaColors.NeonCyan), enabled = !busy, onClick = { viewModel.previewOfflineVoice(false) }) { Text("Preview English") }
    }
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
    Text("Sources: KittenML / hexgrad via Sherpa-ONNX (Apache 2.0); SYSPIN Telugu conversion by codebucketsolutions (MIT model card).", color = OmegaColors.MutedSlate, fontSize = 10.sp)
}
