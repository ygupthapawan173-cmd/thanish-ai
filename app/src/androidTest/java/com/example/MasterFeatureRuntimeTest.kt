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
    /** Real bundled Three.js and actual WebView GPU context, not a mock. Run on a GPU-capable Android device. */
    @Test fun neuralMatrixWebGlRuntime() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val loaded = CountDownLatch(1)
        val failure = java.util.concurrent.atomic.AtomicReference<String?>(null)
        lateinit var web: android.webkit.WebView
        lateinit var parent: android.view.ViewGroup
        var attached = false
        androidx.test.core.app.ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            try {
                scenario.onActivity { activity ->
                    parent = activity.findViewById<android.view.ViewGroup>(android.R.id.content)
                    web = android.webkit.WebView(activity)
                    web.settings.javaScriptEnabled = true
                    web.settings.allowFileAccess = false
                    web.settings.allowContentAccess = false
                    web.settings.blockNetworkLoads = true
                    web.webViewClient = object : android.webkit.WebViewClient() {
                        override fun shouldInterceptRequest(view: android.webkit.WebView, request: android.webkit.WebResourceRequest): android.webkit.WebResourceResponse? {
                            val url = request.url.toString().substringBefore('#')
                            if (url == "file:///android_asset/orb.html" || url == "file:///android_asset/three.min.js") return null
                            return android.webkit.WebResourceResponse("text/plain", "UTF-8", java.io.ByteArrayInputStream(ByteArray(0)))
                        }
                        override fun onPageFinished(view: android.webkit.WebView, url: String) { loaded.countDown() }
                    }
                    web.webChromeClient = object : android.webkit.WebChromeClient() {
                        override fun onReceivedTitle(view: android.webkit.WebView, title: String?) {
                            if (title == "JARVIS_ORB_FAILED") failure.set(title)
                        }
                    }
                    parent.addView(web, android.view.ViewGroup.LayoutParams(256, 256))
                    attached = true
                    web.loadUrl("file:///android_asset/orb.html#neural")
                }
                assertTrue("Neural page load timeout", loaded.await(10, TimeUnit.SECONDS))
                fun js(code: String): String {
                    val latch = CountDownLatch(1)
                    val output = java.util.concurrent.atomic.AtomicReference<String>("null")
                    instrumentation.runOnMainSync { web.evaluateJavascript(code) { output.set(it ?: "null"); latch.countDown() } }
                    assertTrue("JavaScript timeout", latch.await(5, TimeUnit.SECONDS))
                    return output.get()
                }
                fun diagnostics(): org.json.JSONObject = org.json.JSONObject(js("window.JarvisOrb.diagnostics()"))
                assertEquals("true", js("typeof window.JarvisOrb === 'object' && window.JarvisOrb.diagnostics().painted > 0"))
                assertNull(failure.get())
                val bands = List(16) { 0.8 }.joinToString(",", "[", "]")
                assertEquals("true", js("window.JarvisOrb.update('listening',0.8,true,33,2,false,$bands,'mic',1)"))
                SystemClock.sleep(100)
                val active = diagnostics()
                assertEquals("mic", active.getString("source"))
                assertEquals(15392, active.getInt("vertices"))
                assertEquals(15392, active.getInt("drawn"))
                assertEquals("true", js("window.JarvisOrb.update('speaking',0.8,true,33,1,true,$bands,'playback',2)"))
                SystemClock.sleep(100)
                val playback = diagnostics()
                assertEquals("playback", playback.getString("source"))
                assertEquals(6992, playback.getInt("drawn"))
                assertTrue(playback.getInt("painted") > active.getInt("painted"))
                assertTrue(playback.getDouble("personaMix") > 0.0)
                assertEquals("true", js("window.JarvisOrb.update('idle',0,false,100,1,true,[], 'none',0)"))
                val paused = diagnostics()
                SystemClock.sleep(200)
                assertEquals(paused.getInt("painted"), diagnostics().getInt("painted"))
                assertFalse(paused.getBoolean("running"))
                assertNull(failure.get())
            } finally {
                if (attached) {
                    instrumentation.runOnMainSync { parent.removeView(web); web.stopLoading(); web.destroy() }
                }
            }
        }
    }

    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    @Test fun settingsPersistence() {
        val p = OmegaPreferences(context)
        val original = p.settings.value
        try {
            p.update { it.copy(languageTag="te-IN",
                offlineVoicePreferred=false, geminiTtsVoice="Kore", screenLockWakeEnabled=false, autoSpeak=false) }
            val reopened = OmegaPreferences(context)
            try {
                val x = reopened.settings.value
                assertEquals("te-IN", x.languageTag)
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
        val second = ApiSlot(id="ci-gemini-paid",label="CI dummy 2",provider=SlotProvider.GEMINI,apiKey="test-only-not-a-real-key-2",priority=1,isPaidTier=true)
        try {
            slots.upsertSlot(first)
            assertTrue("Second slot must respect current provider limit", runCatching { slots.upsertSlot(second) }.exceptionOrNull() is IllegalArgumentException)
            val persisted = ApiSlotManager(context,p).slots.value
            assertEquals(first.apiKey,persisted.first { it.id==first.id }.apiKey)
            assertEquals(listOf(first.id),ApiSlotSelectionPolicy.selectChatSlots(persisted.filter { it.id in setOf(first.id,second.id) },AiProvider.GEMINI,true,false).map { it.id })
            slots.recordOutcome(first.id,429,100)
            assertTrue(slots.slots.value.first { it.id==first.id }.isCoolingDown())
            assertEquals(emptyList<String>(),ApiSlotSelectionPolicy.selectChatSlots(slots.slots.value.filter { it.id in setOf(first.id,second.id) },AiProvider.GEMINI,true,true).map { it.id })
            assertTrue(ApiSlotSelectionPolicy.selectChatSlots(slots.slots.value.filter { it.id in setOf(first.id,second.id) },AiProvider.GEMINI,true,false).isEmpty())
        } finally { slots.deleteSlot(first.id); slots.deleteSlot(second.id); p.close() }
    }
    @Test fun ackChimeReaction() {
        val done=CountDownLatch(1)
        PreloadedAckPlayer.playImmediateAck(context,"en-IN",SystemClock.elapsedRealtime()){done.countDown()}
        assertTrue("Ack completion timeout",done.await(5,TimeUnit.SECONDS))
        Log.i("JarvisMaster", "Ack cached=${PreloadedAckPlayer.usingCachedLocalAudio}")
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
            assertEquals(kotlin.math.round(am.getStreamMaxVolume(AudioManager.STREAM_MUSIC) / 2.0).toInt(), am.getStreamVolume(AudioManager.STREAM_MUSIC))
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
        PreloadedAckPlayer.warmLocalAckCache(context)
        val end = SystemClock.elapsedRealtime() + 30_000L
        while (!PreloadedAckPlayer.predictiveReady && SystemClock.elapsedRealtime() < end) kotlinx.coroutines.delay(250L)
        val done = CountDownLatch(1)
        PreloadedAckPlayer.playImmediateAck(context, "en-IN", SystemClock.elapsedRealtime()) { done.countDown() }
        assertTrue("Acknowledgement or chime did not complete", done.await(5, TimeUnit.SECONDS))
        val ms = PreloadedAckPlayer.lastMeasuredAckMs
        assertTrue("Acknowledgement failed to start", ms in 1L..2000L)
    }

    @Test fun waveformSignalPipeline() {
        val wasForeground = com.example.control.AgentHudBus.isAppInForeground.value
        com.example.control.AgentHudBus.setAppInForeground(true)
        try {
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
        } finally { com.example.control.AgentHudBus.setAppInForeground(wasForeground) }
    }
    @Test fun mediaVolumeAndBattery() {
        val am=context.getSystemService(AudioManager::class.java)
        val old=am.getStreamVolume(AudioManager.STREAM_MUSIC)
        val max=am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val phone=PhoneControlManager(context)
        try {
            assertTrue(max>0)
            phone.setMediaVolume(50,false)
            assertEquals(kotlin.math.round(max / 2.0).toInt(),am.getStreamVolume(AudioManager.STREAM_MUSIC))
            assertTrue(phone.getBatteryPercent() in 0..100)
            assertTrue(phone.getBatterySummary().contains("%"))
        } finally { am.setStreamVolume(AudioManager.STREAM_MUSIC,old,0) }
    }
}
