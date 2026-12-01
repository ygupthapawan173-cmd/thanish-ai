package com.example

import com.example.voice.HandsFreeWakePolicy
import com.example.voice.VoiceRecoveryPolicy
import com.example.voice.VoiceSpeechPolicy
import com.example.data.RenderQuality
import org.junit.Assert.*
import org.junit.Test

class V113ExpandedPolicyTest {
    @Test fun eliteDockUsesDedicatedMicActionAndStableUpdatePage() {
        val policy = com.example.ui.SettingsSearchPolicy
        assertEquals(0, policy.dockIndex(com.example.ui.JarvisTab.HOME, -1))
        assertEquals(1, policy.dockIndex(com.example.ui.JarvisTab.AI_BRAIN, -1))
        assertEquals(3, policy.dockIndex(com.example.ui.JarvisTab.VOICE, -1))
        assertEquals(3, policy.dockIndex(com.example.ui.JarvisTab.DASHBOARD, -1))
        assertEquals(3, policy.dockIndex(com.example.ui.JarvisTab.CONTROL, -1))
        assertEquals(3, policy.dockIndex(com.example.ui.JarvisTab.SETTINGS, -1))
        assertEquals(4, policy.dockIndex(com.example.ui.JarvisTab.SETTINGS, policy.UPDATE_PAGE))
        assertTrue(policy.matches("core diagnostics", "Core intelligence", "Automatic models, search, diagnostics", "core AI dashboard"))
        assertFalse(policy.matches("Sarvam", "API Connections", "Two Gemini keys", "Gemini"))
    }

    @Test fun wakeTranscriptPositiveAndNegativeBoundaries() {
        for (s in listOf("Hey JARVIS", "hey jarvis open settings", "హే జార్విస్")) {
            assertTrue("Missed transcript: $s", HandsFreeWakePolicy.matchesPartialWake(s))
        }
        val falsePositives = listOf("hey jarvisian", "I said hey jarvis yesterday", "jarvis documentation", "hello everyone", "hey driver", "silence").filter {
            HandsFreeWakePolicy.matchesPartialWake(it)
        }
        assertTrue("False triggers in transcript matcher (not acoustic KWS): $falsePositives", falsePositives.isEmpty())
    }
    @Test fun wakeExtractionUsesSameStrictBoundary() {
        assertEquals("open settings", HandsFreeWakePolicy.stripWakePrefix("Hey JARVIS, open settings"))
        assertEquals("volume 50", HandsFreeWakePolicy.stripWakePrefix("hey javis: volume 50"))
        assertEquals("వాల్యూమ్ పెంచు", HandsFreeWakePolicy.stripWakePrefix("హే జార్విస్, వాల్యూమ్ పెంచు"))
        assertEquals("", HandsFreeWakePolicy.stripWakePrefix("Hey Jarvis"))
        assertEquals("", HandsFreeWakePolicy.stripWakePrefix("hey jarvisian open settings"))
        assertEquals("", HandsFreeWakePolicy.stripWakePrefix("I said hey jarvis yesterday"))
        assertFalse(HandsFreeWakePolicy.matchesPartialWake("hey jarvisian"))
        assertTrue(HandsFreeWakePolicy.matchesPartialWake("  HEY   JARVIS, open settings"))
    }
    @Test fun wakeConfidenceRejectsLowOrMissingConfidence() {
        assertTrue(HandsFreeWakePolicy.accept("hey jarvis", listOf(0.95,0.95),0.8))
        assertFalse(HandsFreeWakePolicy.accept("hey jarvis", listOf(0.95,0.1),0.8))
        assertFalse(HandsFreeWakePolicy.accept("hey jarvis", listOf(0.95),0.8))
        assertFalse(HandsFreeWakePolicy.accept("hey driver", listOf(0.95,0.95),0.8))
    }
    @Test fun voiceRetryAndPrivacyBoundary() {
        for (code in listOf(3,5,8,11)) {
            assertTrue(VoiceRecoveryPolicy.retryable(code,true,0))
            assertTrue(VoiceRecoveryPolicy.retryable(code,true,1))
            assertFalse(VoiceRecoveryPolicy.retryable(code,true,2))
        }
        assertFalse(VoiceRecoveryPolicy.retryable(9,true,0))
        assertFalse(VoiceRecoveryPolicy.retryable(7,false,0))
    }
    @Test fun languageSelectionForMixedCommands() {
        assertEquals("te-IN", VoiceSpeechPolicy.language("బాస్ volume increase", "en-IN"))
        assertEquals("en-IN", VoiceSpeechPolicy.language("Open settings", "te-IN"))
        assertEquals("te-IN", VoiceSpeechPolicy.language("Hello", "en-IN", "te-IN"))
    }
    @Test fun renderSafetyOverridesHighDetail() {
        assertTrue(RenderQuality.HIGH.reduced(false,false,true))
        assertTrue(RenderQuality.HIGH.reduced(true,false,false))
        assertTrue(RenderQuality.ADAPTIVE.reduced(false,true,false))
        assertTrue(RenderQuality.SAVER.reduced(false,false,false))
        assertFalse(RenderQuality.HIGH.reduced(false,false,false))
    }
}
