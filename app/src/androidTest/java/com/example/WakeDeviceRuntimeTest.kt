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
    private fun await(message: String, timeout: Long=90000, predicate: ()->Boolean) {
        val end = SystemClock.elapsedRealtime()+timeout
        while(SystemClock.elapsedRealtime()<end) { if(predicate()) return; SystemClock.sleep(200) }
        assertTrue("$message; service=${OnlineBackgroundVoiceService.status.value}; capture=${OfflineWakeSession.metrics.value}; foreground=${com.example.control.AgentHudBus.isAppInForeground.value}", predicate())
    }
    @Test fun retiredNativeWakeEngineIsAbsent() {
        assertTrue(runCatching { Class.forName("com.example.voice.SherpaWakeSession") }.isFailure)
    }
    @Test fun packagedEnglishModelLoadsWithoutRetiredTeluguAssets() = kotlinx.coroutines.runBlocking {
        assertFalse("Retired Telugu wake assets still packaged", context.assets.list("").orEmpty().contains("vosk-wake-te"))
        val bank = OfflineWakeSession.ModelBank(context)
        try {
            bank.capture { english ->
                assertNotNull("English model missing", english)
                // Native model load check, not an acoustic accuracy test.
            }
            assertFalse(java.io.File(context.noBackupFilesDir, "vosk-wake-te-0.42").exists())
            assertFalse(java.io.File(context.noBackupFilesDir, "vosk-wake-te-0.42-staging").exists())
        } finally { bank.close() }
    }

    @Test fun screenOffPcmContinuityForTenMinutes() {
        OnlineBackgroundVoiceService.stop(context)
        ins.waitForIdleSync()
        await("Previous wake service did not stop") { OnlineBackgroundVoiceService.status.value in setOf("Idle", "Stopped") && !OfflineWakeSession.metrics.value.captureActive }
        val prefs = OmegaPreferences(context)
        val original = prefs.settings.value
        context.getSharedPreferences("wake_recovery_guard", android.content.Context.MODE_PRIVATE).edit().putBoolean("pending", false).commit()
        prefs.update { it.copy(wakeWordEnabled = false, onlineWakePriority = true, screenLockWakeEnabled = true,
            lockedVoiceConversationEnabled = false, cloudAudioConsentGranted = false,
            customWakePhrase = "", micPrivacyMuted = false) }
        val activity = ins.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        ins.waitForIdleSync()
        try {
            var accepted = false
            ins.runOnMainSync { accepted = OnlineBackgroundVoiceService.startWake(activity) }
            assertTrue("Wake service start rejected", accepted)
            await("Wake capture not armed") { OfflineWakeSession.metrics.value.captureActive }
            shell("input keyevent KEYCODE_HOME")
            shell("input keyevent 223")
            val pm = context.getSystemService(PowerManager::class.java)
            await("Screen did not turn off") { !pm.isInteractive }
            var lastFrames = OfflineWakeSession.metrics.value.capturedFrames
            val deadline = SystemClock.elapsedRealtime() + 600_000L
            while (SystemClock.elapsedRealtime() < deadline) {
                val remaining = deadline - SystemClock.elapsedRealtime()
                if (remaining <= 0L) break
                SystemClock.sleep(minOf(5_000L, remaining))
                val current = OfflineWakeSession.metrics.value
                assertFalse("Screen unexpectedly turned on", pm.isInteractive)
                assertTrue("Recorder stopped during locked standby", current.captureActive)
                assertFalse("Android silenced capture", current.androidSilenced)
                // Last sample may occur less than one frame after the preceding sample.
                assertTrue("No recent PCM while screen off",
                    current.lastFrameAtMs > 0L && SystemClock.elapsedRealtime() - current.lastFrameAtMs <= 5_000L)
                if (remaining >= 5_000L) assertTrue("PCM frame counter stalled", current.capturedFrames > lastFrames)
                lastFrames = current.capturedFrames
            }
        } finally {
            shell("input keyevent 224")
            shell("input keyevent 82")
            OnlineBackgroundVoiceService.stop(context)
            ins.runOnMainSync { if (!activity.isFinishing) activity.finish() }
            prefs.update { original }
            prefs.close()
        }
    }

    @Test fun foregroundServiceSurvivesBackgroundAndScreenOff() {
        org.junit.Assume.assumeTrue("Vosk wake model must be packaged", runCatching { context.assets.open("vosk-wake/am/final.mdl").use { true } }.getOrDefault(false))
        OnlineBackgroundVoiceService.stop(context)
        ins.waitForIdleSync()
        await("Previous wake service did not stop") { OnlineBackgroundVoiceService.status.value in setOf("Idle", "Stopped") && !OfflineWakeSession.metrics.value.captureActive }
        val prefs = OmegaPreferences(context)
        val original = prefs.settings.value
        context.getSharedPreferences("wake_recovery_guard", android.content.Context.MODE_PRIVATE).edit().putBoolean("pending", false).commit()
        prefs.update { it.copy(wakeWordEnabled = false, onlineWakePriority = true, screenLockWakeEnabled = true, micPrivacyMuted = false) }
        val activity=ins.startActivitySync(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        ins.waitForIdleSync()
        try {
            var accepted = false
            ins.runOnMainSync { accepted = OnlineBackgroundVoiceService.startWake(activity) }
            assertTrue("Foreground service rejected", accepted)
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
