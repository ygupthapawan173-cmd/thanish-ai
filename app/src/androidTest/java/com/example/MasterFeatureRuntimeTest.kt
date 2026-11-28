package com.example

import android.content.Context
import android.media.AudioManager
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.control.PhoneControlManager
import com.example.data.*
import com.example.voice.AudioSpectrumBus
import com.example.voice.PreloadedAckPlayer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.sin
import kotlin.math.PI

@RunWith(AndroidJUnit4::class)
class MasterFeatureRuntimeTest {
    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    @Test fun settingsPersistence() {
        val p = OmegaPreferences(context)
        val original = p.settings.value
        try {
            p.update { it.copy(languageTag="te-IN", englishVoicePack="kokoro", offlineEnglishSpeaker=3,
                offlineVoicePreferred=false, geminiTtsVoice="Kore", screenLockWakeEnabled=false, autoSpeak=false) }
            val reopened = OmegaPreferences(context)
            try {
                val x = reopened.settings.value
                assertEquals("te-IN", x.languageTag)
                assertEquals("kokoro", x.englishVoicePack)
                assertEquals(3, x.offlineEnglishSpeaker)
                assertFalse(x.offlineVoicePreferred)
                assertEquals("Kore", x.geminiTtsVoice)
                assertFalse(x.screenLockWakeEnabled)
                assertFalse(x.autoSpeak)
            } finally { reopened.close() }
        } finally { p.update { original }; p.close() }
    }
    @Test fun apiSlotRecoveryPolicy() {
        val p = OmegaPreferences(context)
        val slots = ApiSlotManager(context,p)
        val first = ApiSlot(id="ci-gemini",label="CI dummy 1",provider=SlotProvider.GEMINI,apiKey="test-only-not-a-real-key",priority=0,isPaidTier=false)
        val second = ApiSlot(id="ci-openai",label="CI dummy 2",provider=SlotProvider.OPENAI,apiKey="test-only-not-a-real-key",priority=1,isPaidTier=true)
        try {
            slots.upsertSlot(first); slots.upsertSlot(second)
            val persisted = ApiSlotManager(context,p).slots.value
            assertEquals(first.apiKey,persisted.first { it.id==first.id }.apiKey)
            assertEquals(listOf(first.id),ApiSlotSelectionPolicy.selectChatSlots(persisted.filter { it.id in setOf(first.id,second.id) },AiProvider.GEMINI,true,false).map { it.id })
            slots.recordOutcome(first.id,429,100)
            assertTrue(slots.slots.value.first { it.id==first.id }.isCoolingDown())
            assertEquals(listOf(second.id),ApiSlotSelectionPolicy.selectChatSlots(slots.slots.value.filter { it.id in setOf(first.id,second.id) },AiProvider.GEMINI,true,true).map { it.id })
            assertTrue(ApiSlotSelectionPolicy.selectChatSlots(slots.slots.value.filter { it.id in setOf(first.id,second.id) },AiProvider.GEMINI,true,false).isEmpty())
        } finally { slots.deleteSlot(first.id); slots.deleteSlot(second.id); p.close() }
    }
    @Test fun ackChimeReaction() {
        val done=CountDownLatch(1)
        PreloadedAckPlayer.playImmediateAck(context,"en-IN",SystemClock.elapsedRealtime()){done.countDown()}
        assertTrue("Ack completion timeout",done.await(5,TimeUnit.SECONDS))
        assertFalse("Expected uncached local chime in clean test device",PreloadedAckPlayer.usingCachedSarvamAudio)
        val ms=PreloadedAckPlayer.lastMeasuredAckMs
        Log.i("JarvisMaster","ack local playback start ms=$ms (excludes wake detection)")
        assertTrue("Ack playback did not start or took more than 2 seconds",ms in 1L..2000L)
    }
    @Test fun explicitLocalCommandExecution() = kotlinx.coroutines.runBlocking {
        val prefs = OmegaPreferences(context)
        val db = AppDatabase(context)
        val am = context.getSystemService(AudioManager::class.java)
        val old = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        try {
            val router = com.example.ai.LocalCommandRouter(com.example.control.DeviceActionExecutor(context, db, prefs))
            val result = router.executeExplicit("Hey Jarvis, volume 50")
            assertEquals("set_media_volume", result?.executedTool)
            assertEquals(am.getStreamMaxVolume(AudioManager.STREAM_MUSIC) / 2, am.getStreamVolume(AudioManager.STREAM_MUSIC))
            val battery = router.executeExplicit("battery entha")
            assertEquals("get_battery_status", battery?.executedTool)
            assertTrue(battery?.replyText?.contains("%") == true)
            assertNull(router.executeExplicit("open settings and call someone"))
        } finally {
            am.setStreamVolume(AudioManager.STREAM_MUSIC, old, 0)
            prefs.close()
            db.close()
        }
    }

    @Test fun cachedSpokenAckPlayback() = kotlinx.coroutines.runBlocking {
        val pack = com.example.voice.OfflineHdVoicePacks.Pack.KITTEN
        com.example.voice.OfflineHdVoicePacks.install(context, pack).getOrThrow()
        try {
            PreloadedAckPlayer.warmLocalAckCache(context, "kitten", 0)
            val file = java.io.File(context.filesDir, "local_ack_cache/yes_boss_" + pack.id + "_0.wav")
            val end = SystemClock.elapsedRealtime() + 120_000
            while ((!file.isFile || file.length() <= 100) && SystemClock.elapsedRealtime() < end) kotlinx.coroutines.delay(250)
            assertTrue("Spoken acknowledgment cache missing", file.isFile && file.length() > 100)
            val done = CountDownLatch(1)
            PreloadedAckPlayer.playImmediateAck(context, "en-IN", SystemClock.elapsedRealtime()) { done.countDown() }
            assertTrue("Cached acknowledgment did not complete", done.await(5, TimeUnit.SECONDS))
            assertTrue("Expected cached neural audio, not chime", PreloadedAckPlayer.usingCachedSarvamAudio)
            val ms = PreloadedAckPlayer.lastMeasuredAckMs
            Log.i("JarvisMaster", "cached spoken ack playback start ms=$ms (injected event, not end-to-end audible latency)")
            assertTrue("Cached acknowledgment failed to start within 2 seconds", ms in 1L..2000L)
        } finally {
            com.example.voice.OfflineHdVoicePacks.remove(context, pack)
        }
    }

    @Test fun waveformSignalPipeline() {
        val pcm=ByteBuffer.allocate(1024).order(ByteOrder.LITTLE_ENDIAN)
        repeat(512) { pcm.putShort((sin(2*PI*1000*it/16000)*16000).toInt().toShort()) }
        SystemClock.sleep(200)
        AudioSpectrumBus.feed(pcm.array(),pcm.capacity(),16000,true)
        val frame=AudioSpectrumBus.frame.value
        assertEquals(16,frame.bands.size)
        assertTrue(frame.playback)
        assertTrue(frame.bands.any { it>0.05f })
        assertTrue(frame.bands.all { it.isFinite() && it in 0f..1f })
        SystemClock.sleep(60)
        AudioSpectrumBus.feed(ByteArray(1024),1024,16000,true)
        assertTrue(AudioSpectrumBus.frame.value.bands.all { it==0f })
    }
    @Test fun mediaVolumeAndBattery() {
        val am=context.getSystemService(AudioManager::class.java)
        val old=am.getStreamVolume(AudioManager.STREAM_MUSIC)
        val max=am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val phone=PhoneControlManager(context)
        try {
            assertTrue(max>0)
            phone.setMediaVolume(50,false)
            assertEquals(max/2,am.getStreamVolume(AudioManager.STREAM_MUSIC))
            assertTrue(phone.getBatteryPercent() in 0..100)
            assertTrue(phone.getBatterySummary().contains("%"))
        } finally { am.setStreamVolume(AudioManager.STREAM_MUSIC,old,0) }
    }
}
