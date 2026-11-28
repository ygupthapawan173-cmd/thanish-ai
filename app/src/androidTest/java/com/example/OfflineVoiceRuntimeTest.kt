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
        verifyPlayback(File(context.filesDir, "runtime-" + pack.id + ".wav"))
        Log.i("JarvisRuntime", "PASS pack=${pack.id} downloadMs=$downloadMs synthesisMs=$synthMs audioBytes=${wav.size} sampleRate=$rate peak=$peak")
        assertTrue("Remove must succeed", OfflineHdVoicePacks.remove(context, pack))
        assertFalse(OfflineHdVoicePacks.installed(context, pack))
    }
    private fun verifyPlayback(file: File) {
        val player = android.media.MediaPlayer()
        val done = java.util.concurrent.CountDownLatch(1)
        val failed = java.util.concurrent.atomic.AtomicBoolean(false)
        try {
            player.setAudioAttributes(android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_MEDIA).setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build())
            player.setDataSource(file.absolutePath)
            player.setOnCompletionListener { done.countDown() }
            player.setOnErrorListener { _, _, _ -> failed.set(true); done.countDown(); true }
            player.prepare()
            assertTrue("Invalid playback duration", player.duration > 0)
            player.start()
            assertTrue("Playback did not complete", done.await(30, java.util.concurrent.TimeUnit.SECONDS))
            assertFalse("MediaPlayer error", failed.get())
        } finally { player.release() }
    }

    @Test fun syntheticWake() = runBlocking {
        OfflineHdVoicePacks.install(context, OfflineHdVoicePacks.Pack.KITTEN).getOrThrow()
        try { verifySyntheticWake() } finally { OfflineHdVoicePacks.remove(context, OfflineHdVoicePacks.Pack.KITTEN) }
    }

    private suspend fun verifySyntheticWake() {
        val audio = OfflineHdVoicePacks.synthesize(context, OfflineHdVoicePacks.Pack.KITTEN, "Hey Jarvis.", 0).getOrThrow()
        val pcm = ByteBuffer.wrap(audio).order(ByteOrder.LITTLE_ENDIAN)
        val rate = pcm.getInt(24)
        val n = (audio.size - 44) / 2
        val src = FloatArray(n) { pcm.getShort(44 + it * 2) / 32768f }
        val samples = FloatArray((n.toLong() * 16000 / rate).toInt()) { i ->
            val pos = i.toDouble() * rate / 16000
            val x = pos.toInt().coerceAtMost(src.lastIndex)
            val y = (x+1).coerceAtMost(src.lastIndex)
            (src[x] + (src[y]-src[x]) * (pos-x)).toFloat()
        }
        val detector = com.example.voice.SherpaWakeSession.createDetector(context)
        fun detect(data: FloatArray): Boolean {
            val stream = detector.createStream()
            try {
                var found = false
                val padded = FloatArray(8000) + data + FloatArray(24000)
                var offset = 0
                while (offset < padded.size) {
                    val end = minOf(offset + 512, padded.size)
                    stream.acceptWaveform(padded.copyOfRange(offset,end),16000)
                    while(detector.isReady(stream)) {
                        detector.decode(stream)
                        if(detector.getResult(stream).keyword.isNotBlank()) { found = true; break }
                    }
                    if(found) break
                    offset=end
                }
                return found
            } finally { stream.release() }
        }
        try {
            assertFalse("Silence falsely triggered wake", detect(FloatArray(32000)))
            assertTrue("Synthetic Hey Jarvis was not detected", detect(samples))
            Log.i("JarvisRuntime", "PASS synthetic wake and silence rejection")
        } finally { detector.release() }
    }
    @Test fun kittenEnglish() = verify(OfflineHdVoicePacks.Pack.KITTEN, "Yes boss. Jarvis is ready.")
    @Test fun kokoroEnglish() = verify(OfflineHdVoicePacks.Pack.KOKORO, "Yes boss. Jarvis is ready.")
    @Test fun teluguNeural() = verify(OfflineHdVoicePacks.Pack.TELUGU, "నమస్కారం బాస్. నేను మీ జార్విస్.")
}
