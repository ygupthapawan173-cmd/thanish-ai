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
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.UUID

/** Local installed Android speech synthesis. No bundled neural packs or downloads. */
object OfflineHdVoicePacks {
    const val externalPacksEnabled = false
    /** Accept only a locally installed, non-network voice; never silently send text online. */
    suspend fun synthesizeSystem(context: Context, text: String, languageTag: String): Result<ByteArray> {
        val app = context.applicationContext
        return try {
            val output = withContext(Dispatchers.IO) { File.createTempFile("system-voice-", ".wav", app.cacheDir) }
            try {
                withContext(Dispatchers.Main.immediate) {
                    val initialized = CompletableDeferred<Int>()
                    val tts = TextToSpeech(app) { status -> initialized.complete(status) }
                    try {
                        check(withTimeoutOrNull(8_000L) { initialized.await() } == TextToSpeech.SUCCESS) { "Android speech engine initialization failed" }
                        val locale = if (languageTag.startsWith("te", true)) Locale("te", "IN") else Locale("en", "IN")
                        val voices = tts.voices.orEmpty().filter { !it.isNetworkConnectionRequired &&
                            it.locale.language == locale.language && "notInstalled" !in it.features.orEmpty() &&
                            VoiceSpeechPolicy.isMaleVoiceName(it.name) }
                        val voice = voices.sortedWith(compareByDescending<android.speech.tts.Voice> { it.locale.country == locale.country }.thenByDescending { it.quality }).firstOrNull()
                            ?: throw IOException("No identified offline male ${locale.displayLanguage} voice. Install a supported male voice in Android voice settings.")
                        check(tts.setVoice(voice) == TextToSpeech.SUCCESS) { "Android offline voice unavailable" }
                        check(tts.setPitch(1.0f) == TextToSpeech.SUCCESS) { "Android voice pitch unavailable" }
                        val done = CompletableDeferred<Boolean>()
                        val id = UUID.randomUUID().toString()
                        check(tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                            override fun onStart(utteranceId: String?) = Unit
                            override fun onDone(utteranceId: String?) { if (utteranceId == id) done.complete(true) }
                            @Deprecated("Legacy Android callback")
                            override fun onError(utteranceId: String?) { if (utteranceId == id) done.complete(false) }
                            override fun onStop(utteranceId: String?, interrupted: Boolean) { if (utteranceId == id) done.complete(false) }
                        }) == TextToSpeech.SUCCESS) { "Android TTS callback registration failed" }
                        check(tts.synthesizeToFile(text.take(TextToSpeech.getMaxSpeechInputLength()), android.os.Bundle(), output, id) == TextToSpeech.SUCCESS) { "Android offline synthesis could not start" }
                        check(withTimeoutOrNull(20_000L) { done.await() } == true) { "Android offline synthesis failed" }
                    } finally {
                        runCatching { tts.stop() }
                        runCatching { tts.shutdown() }
                    }
                }
                withContext(Dispatchers.IO) {
                    check(output.length() in 45L..8_000_000L) { "Invalid Android speech audio" }
                    Result.success(output.readBytes())
                }
            } finally { output.delete() }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            CrashRecoveryHandler.recordRecoverable(app, "Android offline TTS", e.message ?: e.javaClass.simpleName)
            Result.failure(e)
        }
    }


}
