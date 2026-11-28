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
    @Test fun nativeMicStartsAndReleases() {
        val ready=CountDownLatch(1); val failed=CountDownLatch(1)
        val session=SherpaWakeSession(context,{ready.countDown()},{},{failed.countDown()})
        try {
            session.start()
            assertTrue("Native mic did not start",ready.await(20,TimeUnit.SECONDS))
            assertFalse("Native mic failed",failed.await(2,TimeUnit.SECONDS))
        } finally { session.stop() }
        val next=CountDownLatch(1)
        val second=SherpaWakeSession(context,{next.countDown()},{},{})
        try { second.start(); assertTrue("Microphone cannot reopen",next.await(20,TimeUnit.SECONDS)) } finally { second.stop() }
    }
    @Test fun foregroundServiceSurvivesBackgroundAndScreenOff() {
        val activity=ins.startActivitySync(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            assertTrue("Foreground service rejected", OnlineBackgroundVoiceService.startWake(context))
            await("Sherpa did not arm") { OnlineBackgroundVoiceService.status.value.contains("Listening • Sherpa") }
            shell("input keyevent KEYCODE_HOME")
            SystemClock.sleep(3000)
            await("Background wake lost") { OnlineBackgroundVoiceService.status.value.contains("Listening • Sherpa") }
            shell("input keyevent 223")
            val pm=context.getSystemService(PowerManager::class.java)
            await("Screen did not turn off") { !pm.isInteractive }
            SystemClock.sleep(3000)
            assertTrue("Local wake service lost on screen-off",OnlineBackgroundVoiceService.status.value.contains("Listening • Sherpa"))
        } finally {
            shell("input keyevent 224"); shell("input keyevent 82")
            OnlineBackgroundVoiceService.stop(context)
            ins.runOnMainSync { activity.finish() }
        }
        await("Wake service did not stop") { OnlineBackgroundVoiceService.status.value in setOf("Stopped","Idle") }
    }
}
