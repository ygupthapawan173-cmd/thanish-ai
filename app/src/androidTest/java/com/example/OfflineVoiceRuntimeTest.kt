package com.example

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.voice.OfflineHdVoicePacks
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/** Executes actual production downloader, native inference and WAV encoder on Android. */
@RunWith(AndroidJUnit4::class)
class OfflineVoiceRuntimeTest {
    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private fun verify(pack: OfflineHdVoicePacks.Pack, text: String) = runBlocking {
        val start = SystemClock.elapsedRealtime()
        OfflineHdVoicePacks.install(context, pack).getOrThrow()
        assertTrue("Model files must be installed", OfflineHdVoicePacks.installed(context, pack))
        val downloadMs = SystemClock.elapsedRealtime() - start
        val synthStart = SystemClock.elapsedRealtime()
        val wav = OfflineHdVoicePacks.synthesize(context, pack, text, 0).getOrThrow()
        val synthMs = SystemClock.elapsedRealtime() - synthStart
        assertTrue("WAV too short", wav.size > 2044)
        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))
        val pcm = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
        val rate = pcm.getInt(24)
        assertTrue("Invalid sample rate", rate in 8000..48000)
        assertEquals(wav.size - 44, pcm.getInt(40))
        var peak = 0
        for (i in 44 until wav.size - 1 step 2) peak = maxOf(peak, abs(pcm.getShort(i).toInt()))
        assertTrue("Silent audio", peak > 100)
        File(context.filesDir, "runtime-" + pack.id + ".wav").writeBytes(wav)
        Log.i("JarvisRuntime", "PASS pack=${pack.id} downloadMs=$downloadMs synthesisMs=$synthMs audioBytes=${wav.size} sampleRate=$rate peak=$peak")
        assertTrue("Remove must succeed", OfflineHdVoicePacks.remove(context, pack))
        assertFalse(OfflineHdVoicePacks.installed(context, pack))
    }
    @Test fun kittenEnglish() = verify(OfflineHdVoicePacks.Pack.KITTEN, "Yes boss. Jarvis is ready.")
    @Test fun kokoroEnglish() = verify(OfflineHdVoicePacks.Pack.KOKORO, "Yes boss. Jarvis is ready.")
    @Test fun teluguNeural() = verify(OfflineHdVoicePacks.Pack.TELUGU, "నమస్కారం బాస్. నేను మీ జార్విస్.")
}
