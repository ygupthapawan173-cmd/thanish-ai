package com.example

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.ai.SmartActionPolicy
import com.example.ai.AgentExecutionPolicy
import com.example.voice.OfflineHdVoicePacks
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import java.net.HttpURLConnection
import java.net.URL

@RunWith(AndroidJUnit4::class)
class UltimateQaRuntimeTest {
    @Test fun seededCommandPolicyStress() {
        val random = Random(111)
        val start=SystemClock.elapsedRealtime()
        repeat(1000) { i ->
            val volume=random.nextInt(0,101)
            val input=when(i%5) {
                0 -> "ACTION_V1|set_media_volume|$volume"
                1 -> "ACTION_V1|toggle_flashlight|on"
                2 -> "ACTION_V1|open_app|Camera"
                3 -> "ACTION_V1|set_media_volume|101"
                else -> "ACTION_V1|make_phone_call|12345"
            }
            val plan=SmartActionPolicy.parse(input)
            if(i%5<3) assertEquals(1,plan?.size) else assertNull(plan)
            assertFalse(SmartActionPolicy.permits("Do not open Camera"))
            assertFalse(AgentExecutionPolicy.batchAllowed(24,1))
        }
        Log.i("JarvisUltimate","1000 action protocol cases elapsedMs="+(SystemClock.elapsedRealtime()-start))
    }
    @Test fun privacyAndExecutionBounds() {
        assertFalse(SmartActionPolicy.permits("ACTION_V1|open_app|Camera"))
        assertFalse(SmartActionPolicy.permits("కెమెరా తెరవద్దు"))
        assertNull(SmartActionPolicy.parse("ACTION_V1|dial_contact|*123#"))
        assertNull(SmartActionPolicy.parse("ACTION_V1|open_app|Camera\nACTION_V1|make_phone_call|12345"))
        assertFalse(AgentExecutionPolicy.routineAllowed(25))
        assertFalse(AgentExecutionPolicy.validRoutineTool("run_routine"))
    }
}
