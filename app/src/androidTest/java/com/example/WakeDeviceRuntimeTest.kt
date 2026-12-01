package com.example

import android.content.Intent
import android.os.SystemClock
import android.os.PowerManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.omega.OnlineBackgroundVoiceService
import com.example.omega.OfflineWakeSession
import com.example.data.OmegaPreferences
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class WakeDeviceRuntimeTest {
    private val ins get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = ins.targetContext
    private fun shell(cmd: String) { ins.uiAutomation.executeShellCommand(cmd).use { fd -> java.io.FileInputStream(fd.fileDescriptor).use { it.readBytes() } } }
    private fun await(message: String, timeout: Long=20000, predicate: ()->Boolean) {
        val end = SystemClock.elapsedRealtime()+timeout
        while(SystemClock.elapsedRealtime()<end) { if(predicate()) return; SystemClock.sleep(200) }
        assertTrue(message, predicate())
    }
    @Test fun retiredNativeWakeEngineIsAbsent() {
        assertTrue(runCatching { Class.forName("com.example.voice.SherpaWakeSession") }.isFailure)
    }
    @Test fun foregroundServiceSurvivesBackgroundAndScreenOff() {
        org.junit.Assume.assumeTrue("Vosk wake model must be packaged", runCatching { context.assets.open("vosk-wake/am/final.mdl").use { true } }.getOrDefault(false))
        val prefs = OmegaPreferences(context)
        val original = prefs.settings.value
        prefs.update { it.copy(onlineWakePriority = true, screenLockWakeEnabled = true, micPrivacyMuted = false) }
        val activity=ins.startActivitySync(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            assertTrue("Foreground service rejected", OnlineBackgroundVoiceService.startWake(context))
            await("Offline wake did not arm") { OnlineBackgroundVoiceService.status.value.contains("Listening • Offline local wake") }
            shell("input keyevent KEYCODE_HOME")
            SystemClock.sleep(3000)
            await("Background wake lost") { OnlineBackgroundVoiceService.status.value.contains("Listening • Offline local wake") }
            shell("input keyevent 223")
            val pm=context.getSystemService(PowerManager::class.java)
            await("Screen did not turn off") { !pm.isInteractive }
            val offFrames = OfflineWakeSession.metrics.value.capturedFrames
            await("No actual PCM frames while screen off") {
                OfflineWakeSession.metrics.value.let { it.captureActive && !it.androidSilenced && it.capturedFrames > offFrames }
            }
            assertTrue("Local wake service lost on screen-off",OnlineBackgroundVoiceService.status.value.contains("Listening • Offline local wake"))
            // Remove the task without force-stopping the app. Verify actual ongoing capture.
            shell("input keyevent 224")
            ins.runOnMainSync { activity.finishAndRemoveTask() }
            val removedFrames = OfflineWakeSession.metrics.value.capturedFrames
            await("No actual PCM frames after task removal") {
                OfflineWakeSession.metrics.value.let { it.captureActive && !it.androidSilenced && it.capturedFrames > removedFrames }
            }
        } finally {
            shell("input keyevent 224"); shell("input keyevent 82")
            OnlineBackgroundVoiceService.stop(context)
            ins.runOnMainSync { if (!activity.isFinishing) activity.finish() }
            prefs.update { original }
            prefs.close()
        }
        await("Wake service did not stop") { OnlineBackgroundVoiceService.status.value in setOf("Stopped","Idle") }
    }
}
