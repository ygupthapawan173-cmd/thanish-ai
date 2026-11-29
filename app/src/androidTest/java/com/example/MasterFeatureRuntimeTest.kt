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

    @Test fun masterBrainRouting() {
        val brain = com.example.ai.MasterAiBrain
        val router = com.example.ai.SmartAiTaskRouter
        fun route(plan: com.example.ai.BrainTaskPlan, gemini: Boolean = true, openai: Boolean = true, paid: Boolean = false) =
            router.route(plan, AiProvider.GEMINI, gemini, openai, true, paid, "", "")
        val math = brain.classifyAndPlan("solve an equation")
        assertEquals(com.example.ai.KnowledgeDomain.MATHEMATICS, math.domain)
        assertEquals(IntelligenceMode.DEEP, math.intelligenceMode)
        assertEquals(com.example.ai.RouteTarget.DEEP_THINKING_ENGINE, route(math).target)
        val news = brain.classifyAndPlan("latest news")
        assertTrue(news.requiresWebSearch)
        assertEquals(com.example.ai.RouteTarget.LIVE_WEB_SEARCH, route(news).target)
        val research = brain.classifyAndPlan("deep research about photosynthesis")
        assertTrue(research.prefersDeepResearch)
        assertEquals(com.example.ai.RouteTarget.DEEP_RESEARCH_ENGINE, route(research).target)
        assertFalse(brain.classifyAndPlan("latest news", webSearchEnabled=false).requiresWebSearch)
        assertEquals("te-IN", brain.classifyAndPlan("ఈరోజు వార్తలు").responseLanguage)
        val basic = brain.classifyAndPlan("hello")
        assertEquals(com.example.ai.RouteTarget.BLOCKED_ZERO_CREDITS, route(basic, gemini=false).target)
        assertEquals(com.example.ai.RouteTarget.AUTHORIZED_PAID_FALLBACK, route(basic, gemini=false, paid=true).target)
    }

    @Test fun scheduledAutomationLifecycle() {
        val prefs = OmegaPreferences(context)
        val original = prefs.settings.value
        val name = "ci-schedule-" + java.util.UUID.randomUUID().toString()
        val db = AppDatabase(context)
        val scheduler = com.example.omega.TimeAutomationScheduler
        try {
            prefs.update { it.copy(biometricSafetyLock=false) }
            db.saveRoutine(VoiceRoutine(name=name, triggerPhrase=name, actionsSummary="CI volume test",
                stepsJson="""[{"tool":"set_media_volume","args":{"percent":50}}]"""))
            val next = java.time.LocalTime.now().plusHours(2)
            assertNull(scheduler.status(context, name))
            scheduler.scheduleDailyRoutine(context, name, next.hour, next.minute)
            val expected = String.format(java.util.Locale.ROOT, "%02d:%02d daily · inexact", next.hour, next.minute)
            assertEquals(expected, scheduler.status(context, name))
            scheduler.restore(context)
            assertEquals(expected, scheduler.status(context, name))
            scheduler.cancel(context, name)
            assertNull(scheduler.status(context, name))
        } finally {
            try { scheduler.cancel(context, name) } finally {
                db.getAllRoutines().filter { it.name == name }.forEach { db.deleteRoutine(it.id) }
                prefs.update { original }
                prefs.close()
                db.close()
            }
        }
    }

    @Test fun scheduledWorkerExecution() {
        val prefs = OmegaPreferences(context)
        val original = prefs.settings.value
        val name = "ci-worker-" + java.util.UUID.randomUUID().toString()
        val db = AppDatabase(context)
        val scheduler = com.example.omega.TimeAutomationScheduler
        val am = context.getSystemService(AudioManager::class.java)
        val old = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val wm = androidx.work.WorkManager.getInstance(context)
        try {
            prefs.update { it.copy(biometricSafetyLock=false) }
            db.saveRoutine(VoiceRoutine(name=name, triggerPhrase=name, actionsSummary="CI worker volume",
                stepsJson="""[{"tool":"set_media_volume","args":{"percent":50}}]"""))
            val next = java.time.LocalTime.now().plusHours(2)
            scheduler.scheduleDailyRoutine(context, name, next.hour, next.minute)
            val store = context.getSharedPreferences("infinity_daily_schedules_v1", Context.MODE_PRIVATE)
            val token = org.json.JSONObject(requireNotNull(store.getString(name,null))).getString("token")
            val day = java.time.LocalDate.now(java.time.ZoneId.systemDefault()).toString()
            val unique = "infinity-$token-$day"
            am.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)
            assertTrue(max >= 2)
            fun dispatch() {
                val done = CountDownLatch(1)
                scheduler.dispatch(context, name, token) { done.countDown() }
                assertTrue("Dispatch timeout", done.await(10,TimeUnit.SECONDS))
            }
            dispatch()
            val deadline = SystemClock.elapsedRealtime() + 45000
            var state: androidx.work.WorkInfo.State? = null
            while (SystemClock.elapsedRealtime() < deadline) {
                state = wm.getWorkInfosForUniqueWork(unique).get(5,TimeUnit.SECONDS).lastOrNull()?.state
                if (state?.isFinished == true) break
                SystemClock.sleep(300)
            }
            assertEquals(androidx.work.WorkInfo.State.SUCCEEDED, state)
            assertEquals(max / 2, am.getStreamVolume(AudioManager.STREAM_MUSIC))
            val recorded = org.json.JSONObject(requireNotNull(store.getString(name,null)))
            assertEquals(day, recorded.getString("lastRunDay"))
            assertEquals("DISPATCHED", recorded.getString("lastRunState"))
            am.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)
            dispatch()
            assertEquals("Duplicate dispatch must not repeat side effects",0,am.getStreamVolume(AudioManager.STREAM_MUSIC))
            scheduler.cancel(context,name)
            assertNull(scheduler.status(context,name))
        } finally {
            try { scheduler.cancel(context,name) } finally {
                am.setStreamVolume(AudioManager.STREAM_MUSIC,old,0)
                db.getAllRoutines().filter { it.name == name }.forEach { db.deleteRoutine(it.id) }
                prefs.update { original }
                prefs.close()
                db.close()
            }
        }
    }

    @Test fun smartNotificationCapture() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val inbox = com.example.control.NotificationInbox
        val component = context.packageName + "/com.example.control.AssistantNotificationListener"
        val marker = "jarvis-ci-" + java.util.UUID.randomUUID().toString()
        fun shell(command: String): String =
            android.os.ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command))
                .bufferedReader().use { it.readText() }
        try {
            shell("cmd notification allow_listener $component")
            val deadline = SystemClock.elapsedRealtime() + 30000
            var captured: com.example.control.CapturedNotification? = null
            while (SystemClock.elapsedRealtime() < deadline) {
                shell("cmd notification post -t $marker $marker $marker")
                SystemClock.sleep(1000)
                captured = inbox.items.value.firstOrNull { it.title == marker && it.body == marker }
                if (captured != null) break
            }
            assertNotNull("Real Android notification not captured by listener", captured)
            assertTrue(inbox.formatForAgent(25).contains(marker))
        } finally {
            shell("cmd notification disallow_listener $component")
            inbox.items.value.filter { it.title == marker }.forEach { inbox.removeByKey(it.key) }
        }
    }
}
