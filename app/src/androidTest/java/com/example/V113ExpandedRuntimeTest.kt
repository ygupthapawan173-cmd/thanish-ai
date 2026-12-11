package com.example

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.control.AgentHudBus
import com.example.data.OmegaPreferences
import com.example.data.RenderQuality
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class V113ExpandedRuntimeTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    @Test fun newSettingsPersistAndToggleBothWays() {
        val prefs = OmegaPreferences(context)
        val original = prefs.settings.value
        try {
            for ((enabled, quality) in listOf(true to RenderQuality.HIGH, false to RenderQuality.SAVER, true to RenderQuality.ADAPTIVE)) {
                prefs.update { it.copy(continuousConversation=enabled,renderQuality=quality,autoSpeak=enabled,screenLockWakeEnabled=enabled) }
                val reopened=OmegaPreferences(context)
                try {
                    val s=reopened.settings.value
                    assertFalse("Continuous conversation is disabled by production policy", s.continuousConversation)
                    assertEquals(quality,s.renderQuality)
                    assertEquals(enabled,s.autoSpeak)
                    assertEquals(enabled,s.screenLockWakeEnabled)
                } finally { reopened.close() }
            }
        } finally { prefs.update { original }; prefs.close() }
    }
    @Test fun wakeTimestampSurvivesHandoff() = runBlocking {
        val detected=SystemClock.elapsedRealtime()
        val event=async(start=CoroutineStart.UNDISPATCHED) { withTimeout(3000) { AgentHudBus.timedWakeTriggers.first() } }
        AgentHudBus.emitWakeTrigger("open settings",detected)
        val received=event.await()
        assertEquals(detected,received.detectedAtElapsedMs)
        assertEquals("open settings",received.inlineCommand)
    }
    @Test fun independentSpeakerOwnersDoNotReleaseEachOther() {
        val a=Any(); val b=Any()
        try {
            AgentHudBus.setTtsBusy(a,true)
            AgentHudBus.setTtsBusy(b,true)
            AgentHudBus.setTtsBusy(a,false)
            assertTrue(AgentHudBus.isTtsBusy.value)
            AgentHudBus.setTtsBusy(b,false)
            assertFalse(AgentHudBus.isTtsBusy.value)
        } finally {
            AgentHudBus.setTtsBusy(a,false)
            AgentHudBus.setTtsBusy(b,false)
        }
    }
}
