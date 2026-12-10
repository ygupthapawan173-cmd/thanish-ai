package com.example.voice

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.example.security.CrashRecoveryHandler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import com.example.autonomous.UpdateTransferPolicy
import java.util.Locale
import java.util.UUID

/** Local installed Android speech synthesis. No bundled neural packs or downloads. */
object OfflineHdVoicePacks {
    const val externalPacksEnabled = false
    /** Accept only a locally installed, non-network voice; never silently send text online. */
    suspend fun synthesizeSystem(context: Context, text: String, languageTag: String): Result<ByteArray> {
        val app = context.applicationContext
        return try {
            withContext(Dispatchers.IO) {
            val output = UpdateTransferPolicy.createVoiceScratch(app.cacheDir)
            try {
                withContext(Dispatchers.Main.immediate) {
                    val initialized = CompletableDeferred<Int>()
                    val tts = TextToSpeech(app) { status -> initialized.complete(status) }
                    try {
                        check(withTimeoutOrNull(8_000L) { initialized.await() } == TextToSpeech.SUCCESS) { "Android speech engine initialization failed" }
                        val locale = if (languageTag.startsWith("te", true)) Locale.forLanguageTag("te-IN") else Locale.forLanguageTag("en-IN")
                        val voices = tts.voices.orEmpty().filter { !it.isNetworkConnectionRequired &&
                            "notInstalled" !in it.features.orEmpty() &&
                            VoiceSpeechPolicy.offlineVoiceRank(it.locale.language, it.locale.country, it.name, locale.language) >= 0 }
                            // All candidates already match the requested locale. Prefer quality before gender hints.
                            .sortedWith(compareByDescending<android.speech.tts.Voice> { it.quality }
                                .thenByDescending { VoiceSpeechPolicy.offlineVoiceRank(it.locale.language, it.locale.country, it.name, locale.language) }
                                .thenBy { it.latency }.thenBy { it.name })
                        val voice = voices.firstOrNull { candidate ->
                            runCatching { tts.setVoice(candidate) == TextToSpeech.SUCCESS }.getOrDefault(false)
                        } ?: error("Install an offline ${locale.getDisplayLanguage(Locale.ENGLISH)} (India) voice in Android speech settings.")
                        // Prefer the requested language even when its installed voice is not male.
                        // Preserve the installed voice’s natural pitch and articulation.
                        runCatching { tts.setPitch(1.0f) }
                        check(tts.setSpeechRate(if (voice.locale.language == "te") 0.95f else 1.0f) == TextToSpeech.SUCCESS) {
                            "Android voice rate unavailable"
                        }
                        val done = CompletableDeferred<Boolean>()
                        val id = UUID.randomUUID().toString()
                        check(tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                            override fun onStart(utteranceId: String?) = Unit
                            override fun onDone(utteranceId: String?) { if (utteranceId == id) done.complete(true) }
                            @Deprecated("Legacy Android callback")
                            override fun onError(utteranceId: String?) { if (utteranceId == id) done.complete(false) }
                            override fun onStop(utteranceId: String?, interrupted: Boolean) { if (utteranceId == id) done.complete(false) }
                        }) == TextToSpeech.SUCCESS) { "Android TTS callback registration failed" }
                        val literal = text.take(TextToSpeech.getMaxSpeechInputLength())
                        val spoken = android.text.SpannableString(literal)
                        for (run in VoiceSpeechPolicy.pronunciationRuns(literal)) {
                            spoken.setSpan(android.text.style.LocaleSpan(Locale.forLanguageTag(run.locale)),
                                run.start, run.endExclusive, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        }
                        check(tts.synthesizeToFile(spoken, android.os.Bundle(), output, id) == TextToSpeech.SUCCESS) { "Android offline synthesis could not start" }
                        check(withTimeoutOrNull(20_000L) { done.await() } == true) { "Android offline synthesis failed" }
                    } finally {
                        runCatching { tts.stop() }
                        runCatching { tts.shutdown() }
                    }
                }
                withContext(Dispatchers.IO) {
                    check(output.length() in 45L..UpdateTransferPolicy.MAX_VOICE_SCRATCH_BYTES) { "Invalid Android speech audio" }
                    val bytes = output.readBytes()
                    if (bytes.size >= 4 && String(bytes, 0, 4, Charsets.US_ASCII) == "RIFF") {
                        check(VoiceSpeechPolicy.usableSynthesizedWave(bytes)) { "Invalid or silent Android WAV speech" }
                    }
                    Result.success(bytes)
                }
            } finally { UpdateTransferPolicy.releaseVoiceScratch(output) }
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            CrashRecoveryHandler.recordRecoverable(app, "Android offline TTS", e.message ?: e.javaClass.simpleName)
            Result.failure(e)
        }
    }


}
