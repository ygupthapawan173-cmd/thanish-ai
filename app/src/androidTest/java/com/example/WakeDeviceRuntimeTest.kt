package com.example

import android.content.Intent
import android.os.SystemClock
import android.os.PowerManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.omega.OnlineBackgroundVoiceService
import com.example.voice.SherpaWakeSession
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
    @Test fun retiredWakeEngineFailsWithoutLoadingNativeRuntime() {
        var ready = false
        var failed = false
        val session = SherpaWakeSession(context, { ready = true }, {}, { failed = true })
        session.start()
        session.stop()
        assertFalse(ready)
        assertTrue(failed)
    }
    @Test fun foregroundServiceSurvivesBackgroundAndScreenOff() {
        org.junit.Assume.assumeTrue("Device needs an installed on-device speech recognizer", android.os.Build.VERSION.SDK_INT >= 31 && android.speech.SpeechRecognizer.isOnDeviceRecognitionAvailable(context))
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
            SystemClock.sleep(3000)
            assertTrue("Local wake service lost on screen-off",OnlineBackgroundVoiceService.status.value.contains("Listening • Offline local wake"))
        } finally {
            shell("input keyevent 224"); shell("input keyevent 82")
            OnlineBackgroundVoiceService.stop(context)
            ins.runOnMainSync { activity.finish() }
        }
        await("Wake service did not stop") { OnlineBackgroundVoiceService.status.value in setOf("Stopped","Idle") }
    }
}
