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

/** Compatibility facade: no model downloads or app-bundled speech JNI. */
object OfflineHdVoicePacks {
    const val externalPacksEnabled = false
    enum class Pack(val id: String) { TELUGU("telugu"), KITTEN("kitten"), KOKORO("kokoro") }

    fun installed(context: Context, pack: Pack): Boolean = false
    fun choose(context: Context, lang: String, english: String): Pack? = null
    suspend fun install(context: Context, pack: Pack): Result<Unit> =
        Result.failure(IOException("External voice downloads are permanently disabled; use Android voice settings."))

    suspend fun remove(context: Context, pack: Pack): Boolean = withContext(Dispatchers.IO) {
        val root = File(context.filesDir, "hd-voices")
        val a = File(root, pack.id).deleteRecursively()
        val b = File(root, pack.id + ".partial").deleteRecursively()
        a && b
    }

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

    suspend fun synthesize(context: Context, pack: Pack, text: String, sid: Int): Result<ByteArray> =
        synthesizeSystem(context, text, if (pack == Pack.TELUGU) "te-IN" else "en-IN")
}
