package com.example

import com.example.ai.GeminiModelSelectionPolicy
import com.example.omega.FastWakeDetector
import com.example.voice.AutoLanguageSession
import com.example.voice.BackgroundVoicePolicy
import com.example.voice.HandsFreeWakePolicy
import com.example.voice.MicLease
import com.example.voice.TeluguVoiceReplies
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class V109WakeSpeedRegressionTest {

    @Before
    fun resetAutoLanguage() {
        AutoLanguageSession.reset()
    }

    @Test
    fun calibratedWakeRequiresSpeechAndConsecutiveHitsUnlessHighConfidence() {
        assertFalse(HandsFreeWakePolicy.acceptsCalibratedWake(0.38f, false, true))
        assertFalse(HandsFreeWakePolicy.acceptsCalibratedWake(0.38f, true, false))
        assertTrue(HandsFreeWakePolicy.acceptsCalibratedWake(0.38f, true, true))
        assertFalse(HandsFreeWakePolicy.acceptsCalibratedWake(0.37f, true, true))
        assertTrue(HandsFreeWakePolicy.acceptsCalibratedWake(0.65f, false, false))
        assertTrue(HandsFreeWakePolicy.acceptsCalibratedWake(0.5f, false, true))
        assertFalse(HandsFreeWakePolicy.acceptsCalibratedWake(0.5f, false, false))
        assertFalse(HandsFreeWakePolicy.acceptsCalibratedWake(0.49f, false, true))
        assertFalse(HandsFreeWakePolicy.acceptsCalibratedWake(Float.NaN, true, true))
    }

    @Test
    fun offlineWakePolicyDoesNotDependOnCloudOrNetwork() {
        assertTrue(HandsFreeWakePolicy.offlineCaptureAllowed(true, true, false, false))
        assertTrue(HandsFreeWakePolicy.offlineCaptureAllowed(true, false, true, false))
        assertFalse(HandsFreeWakePolicy.offlineCaptureAllowed(false, true, true, false))
        assertFalse(HandsFreeWakePolicy.offlineCaptureAllowed(true, false, false, false))
        assertFalse(HandsFreeWakePolicy.offlineCaptureAllowed(true, true, true, true))
        assertTrue(HandsFreeWakePolicy.acceptsOfflineScore(0.5f))
        assertTrue(HandsFreeWakePolicy.acceptsOfflineScore(0.99f))
        assertFalse(HandsFreeWakePolicy.acceptsOfflineScore(0.49f))
        assertFalse(HandsFreeWakePolicy.acceptsOfflineScore(Float.NaN))
        assertFalse(HandsFreeWakePolicy.acceptsOfflineScore(1.01f))
    }

    @Test
    fun earlyWakeRequiresCompleteStandaloneGreeting() {
        assertTrue(HandsFreeWakePolicy.matchesEarlyOnlineWake("Hey JARVIS"))
        assertTrue(HandsFreeWakePolicy.matchesEarlyOnlineWake("హే జార్విస్"))
        assertFalse(HandsFreeWakePolicy.matchesEarlyOnlineWake("Hey Jar"))
        assertFalse(HandsFreeWakePolicy.matchesEarlyOnlineWake("JARVIS"))
        assertFalse(HandsFreeWakePolicy.matchesEarlyOnlineWake("Hey JARVIS open camera"))
        assertTrue(HandsFreeWakePolicy.matchesOnlineWake("Hey JARVIS open camera"))
        assertTrue(HandsFreeWakePolicy.isWakeOnly("ఏ జార్విస్"))
        assertEquals("", HandsFreeWakePolicy.commandAfterWake("hey Jarvis!"))
        assertEquals("open camera", HandsFreeWakePolicy.commandAfterWake("Hey JARVIS open camera"))
        assertEquals("weather today", HandsFreeWakePolicy.commandAfterWake("weather today"))
    }

    @Test
    fun backgroundWakeRecoveryRespectsQuotaAndDetectsSilentStalls() {
        assertEquals(500L, HandsFreeWakePolicy.retryDelay(1))
        assertEquals(2000L, HandsFreeWakePolicy.retryDelay(2))
        assertEquals(10000L, HandsFreeWakePolicy.retryDelay(100))
        assertEquals(150L, HandsFreeWakePolicy.reconnectDelay("Online wake session renewal", 0, true))
        assertEquals(500L, HandsFreeWakePolicy.reconnectDelay("Microphone busy", 1, false))
        assertEquals(60_000L, HandsFreeWakePolicy.reconnectDelay("HTTP 429", 1, false))
        assertEquals(60_000L, HandsFreeWakePolicy.reconnectDelay("Transcription closed (1008)", 1, false))
        assertFalse(HandsFreeWakePolicy.transcriptStalled(0L, 0L, 90_000L))
        assertFalse(HandsFreeWakePolicy.transcriptStalled(1_000L, 0L, 8_999L))
        assertTrue(HandsFreeWakePolicy.transcriptStalled(1_000L, 0L, 9_000L))
        assertFalse(HandsFreeWakePolicy.transcriptStalled(1_000L, 2_000L, 9_000L))
        assertFalse(HandsFreeWakePolicy.finalCommandTranscript(false, true))
        assertTrue(HandsFreeWakePolicy.finalCommandTranscript(true, false))
        assertTrue(HandsFreeWakePolicy.finalCommandTranscript(null, true))
    }

    @Test
    fun preconnectPcmKeepsBoundedChronologicalAudioAndQuietSpeechIsDetected() {
        val buffer = com.example.voice.PreconnectPcmBuffer(4)
        buffer.offer(byteArrayOf(1, 2), 2)
        buffer.offer(byteArrayOf(3, 4), 2)
        buffer.offer(byteArrayOf(5, 6), 2)
        val sent = mutableListOf<Byte>()
        assertTrue(buffer.drain { sent.addAll(it.toList()); true })
        assertEquals(listOf<Byte>(3, 4, 5, 6), sent)
        assertTrue(buffer.drain { error("Buffer should be empty") })
        assertTrue(com.example.voice.AudioCapturePolicy.speechEnergy(120.0, 60.0))
        assertFalse(com.example.voice.AudioCapturePolicy.speechEnergy(0.0, 60.0))
        assertFalse(com.example.voice.AudioCapturePolicy.speechEnergy(100.0, 120.0))
    }

    @Test
    fun preconnectPcmDropsRemainingFramesAfterTransportException() {
        val buffer = com.example.voice.PreconnectPcmBuffer(8)
        buffer.offer(byteArrayOf(1, 2), 2)
        buffer.offer(byteArrayOf(3, 4), 2)
        buffer.offer(byteArrayOf(5, 6), 2)
        val failure = IllegalStateException("transport failed")
        assertTrue(runCatching { buffer.drain { throw failure } }.exceptionOrNull() === failure)
        assertTrue(buffer.drain { error("Stale PCM after failed transport") })
        buffer.offer(byteArrayOf(7, 8), 2)
        val sent = mutableListOf<Byte>()
        assertTrue(buffer.drain { sent.addAll(it.toList()); true })
        assertEquals(listOf<Byte>(7, 8), sent)
        buffer.offer(byteArrayOf(9, 10), 2)
        buffer.offer(byteArrayOf(11, 12), 2)
        assertFalse(buffer.drain { false })
        assertTrue(buffer.drain { error("Stale PCM after rejected transport") })
    }

    @Test
    fun distinctMicAcquisitionOwnersFenceDelayedRelease() {
        val lease = MicLease()
        val previous = Any()
        val current = Any()
        assertTrue(lease.acquire(previous))
        lease.release(previous)
        assertTrue(lease.acquire(current))
        lease.release(previous)
        assertTrue(lease.owns(current))
        assertFalse(lease.acquire(Any()))
        lease.release(current)
        assertFalse(lease.isBusy())
    }

    @Test
    fun wakeCandidatePrefersFinalInlineCommandAndRejectsExtendingPartial() {
        assertEquals("Hey JARVIS", HandsFreeWakePolicy.wakeCandidate("Hey JARVIS", ""))
        assertEquals("Hey JARVIS open camera", HandsFreeWakePolicy.wakeCandidate("Hey JARVIS", "Hey JARVIS open camera"))
        assertNull(HandsFreeWakePolicy.wakeCandidate("Hey JARVIS open", ""))
        assertNull(HandsFreeWakePolicy.wakeCandidate("Hey JARVIS", "other speech"))
        assertTrue(HandsFreeWakePolicy.COMMAND_CAPTURE_MS < HandsFreeWakePolicy.COMMAND_DEADLINE_MS)
    }

    @Test
    fun duplicateCleanupIsIdempotentAndReleasesMicLeaseExactlyOnce() {
        var cancelCalls = 0
        var shutdownCalls = 0
        var closeRecognizerCalls = 0
        var releaseCalls = 0

        val lease = MicLease()
        val wakeOwner = Any()
        val detector = FastWakeDetector(lease, wakeOwner) { 0.5f }

        val session = object : FastWakeDetector.Session {
            override fun cancel() { cancelCalls++ }
            override fun shutdown() { shutdownCalls++ }
            override fun closeRecognizer() { closeRecognizerCalls++ }
        }

        assertTrue(detector.acquireAndBind(session))
        assertTrue(lease.owns(wakeOwner))

        val releaseAction = {
            releaseCalls++
            lease.release(wakeOwner)
        }

        assertTrue("First cleanup should report active session cleaned", detector.stopAndReleaseMic(releaseAction))
        assertFalse("Second cleanup must be a no-op", detector.stopAndReleaseMic(releaseAction))
        assertFalse("Third cleanup must be a no-op", detector.stopAndReleaseMic(releaseAction))

        assertEquals(1, cancelCalls)
        assertEquals(1, shutdownCalls)
        assertEquals(1, closeRecognizerCalls)
        assertEquals(1, releaseCalls)
        assertFalse(lease.owns(wakeOwner))
    }

    @Test
    fun microphoneLeasePreventsConflictingOwnershipAndAllowsHandoffAfterRelease() {
        val lease = MicLease()
        val wakeOwner = Any()
        val commandOwner = Any()
        val detector = FastWakeDetector(lease, wakeOwner) { 0.5f }

        val session = object : FastWakeDetector.Session {
            override fun cancel() {}
            override fun shutdown() {}
            override fun closeRecognizer() {}
        }

        assertTrue(detector.acquireAndBind(session))
        assertFalse("Command mic cannot acquire while wake holds lease", lease.acquire(commandOwner))

        lease.release(commandOwner)
        assertTrue(lease.owns(wakeOwner))

        assertTrue(detector.stopAndReleaseMic())
        assertTrue(lease.acquire(commandOwner))
        assertTrue(lease.owns(commandOwner))
        lease.release(commandOwner)
    }

    @Test
    fun autoLanguageDefaultsToTeluguAndFollowsLastRecognizedLanguage() {
        assertEquals("te-IN", AutoLanguageSession.resolveEffectiveLocale("auto"))
        assertEquals("te-IN", TeluguVoiceReplies.wakeAckLocale("auto"))
        assertTrue(TeluguVoiceReplies.wakeAck("auto").contains("బాస్"))
        assertFalse(TeluguVoiceReplies.wakeAck("auto").equals("Yes, Boss", ignoreCase = true))

        assertEquals("en-IN", AutoLanguageSession.recordRecognizedText("What is the weather today?"))
        assertEquals("en-IN", TeluguVoiceReplies.wakeAckLocale("auto"))
        assertEquals("Yes Boss, I am listening.", TeluguVoiceReplies.wakeAck("auto"))

        assertEquals("te-IN", AutoLanguageSession.recordRecognizedText("ఈరోజు వాతావరణం ఎలా ఉంది?"))
        assertEquals("te-IN", TeluguVoiceReplies.wakeAckLocale("auto"))
        assertTrue(TeluguVoiceReplies.wakeAck("auto").contains("బాస్"))

        assertEquals("en-IN", TeluguVoiceReplies.wakeAckLocale("en-IN"))
        assertEquals("te-IN", TeluguVoiceReplies.wakeAckLocale("te-IN"))
    }

    @Test
    fun geminiModelSelectionUsesProviderDiscoveredModels() {
        val discovered = listOf(
            "models/gemini-2.5-flash",
            "models/gemini-2.5-flash-preview-tts",
            "models/gemini-2.5-pro"
        )
        val fromDiscovered = GeminiModelSelectionPolicy.buildCandidates(
            primary = "gemini-3.8-flash",
            discoveredModels = discovered
        )
        assertFalse(fromDiscovered.contains("gemini-3.8-flash"))
        assertFalse(fromDiscovered.contains("gemini-2.5-flash-preview-tts"))
        assertEquals("gemini-2.5-flash", fromDiscovered.first())
        // Account quota profile explicitly excludes Pro despite discovery availability.
        assertFalse(fromDiscovered.contains("gemini-2.5-pro"))
        assertEquals(listOf("gemini-2.5-flash"), fromDiscovered)
        assertTrue(GeminiModelSelectionPolicy.buildCandidates("gemini-2.5-pro", listOf("models/gemini-2.5-pro", "models/gemini-4-carbon", "models/gemini-2.5-flash-preview-tts")).isEmpty())

        val emptyDiscovery = GeminiModelSelectionPolicy.buildCandidates(
            primary = "gemini-3.8-flash",
            discoveredModels = emptyList()
        )
        assertEquals(listOf("gemini-3.8-flash", "gemini-3.5-flash-lite"), emptyDiscovery)
    }

    @Test
    fun currentGeminiDefaultsExcludeStaleAndUnverifiedIds() {
        assertEquals(listOf("gemini-3.5-flash-lite", "gemini-3.8-flash"),
            GeminiModelSelectionPolicy.buildCandidates("gemini-4-hydrogen", emptyList()))
        assertEquals(listOf("gemini-3.5-flash-lite", "gemini-3.8-flash"),
            GeminiModelSelectionPolicy.buildCandidates("gemini-2.5-flash-lite", emptyList()))
        assertEquals(listOf("gemini-3.5-flash-lite"),
            GeminiModelSelectionPolicy.buildCandidates("gemini-3.8-flash",
                listOf("models/gemini-3.5-flash-lite", "models/gemini-3.8-flash-lite-tts")))
        assertEquals(listOf("gemini-3.8-flash"),
            GeminiModelSelectionPolicy.buildCandidates("gemini-3.8-flash",
                listOf("gemini-3.5-flash-lite", "gemini-3.8-flash"), maxDiscovered = 1))
    }

    @Test
    fun freeQueueIsDiscoveryBoundAndCooldownIsModelSpecific() {
        val models = listOf("gemini-2.5-flash", "gemma-4-26b-it", "gemini-3.5-flash-lite", "gemini-2.5-pro", "gemini-3.5-flash-lite", "gemini-2.5-flash-image", "gemini-3.1-flash-lite", "gemini-3.8-flash")
        val queue = GeminiModelSelectionPolicy.freeQueue(models)
        assertEquals(5, queue.size)
        assertTrue(queue.take(2).all { "flash-lite" in it })
        // High-volume Gemma follows the two Flash Lite models in the account profile.
        assertEquals(listOf("gemini-3.5-flash-lite", "gemini-3.1-flash-lite", "gemma-4-26b-it", "gemini-3.8-flash", "gemini-2.5-flash"), queue)
        assertFalse(queue.contains("gemini-2.5-flash-image"))
        assertFalse(queue.contains("gemini-2.5-pro"))
        val ledger = com.example.ai.ModelCooldownLedger()
        ledger.mark("slot1", queue.first(), 1000L, 60_000L)
        assertTrue(ledger.blocked("slot1", queue.first(), 1001L))
        assertFalse(ledger.blocked("slot1", queue[1], 1001L))
        assertFalse(ledger.blocked("slot2", queue.first(), 1001L))
        assertFalse(ledger.blocked("slot1", queue.first(), 61_000L))
        assertEquals(60_000L, GeminiModelSelectionPolicy.quotaDelayMs("HTTP 429 per minute", 0L))
        assertTrue(GeminiModelSelectionPolicy.quotaDelayMs("HTTP 429 per day", 0L) > 60_000L)
        assertEquals(120_000L, GeminiModelSelectionPolicy.quotaDelayMs("HTTP 429 retryAfter 120", 0L))
    }

    @Test
    fun keylessWakeAcceptsExplicitPhraseAndFinalBareNameOnly() {
        assertTrue(HandsFreeWakePolicy.matchesKeylessWake("Hey JARVIS", false))
        assertTrue(HandsFreeWakePolicy.matchesKeylessWake("  HEY   JARVIS! ", true))
        assertTrue(HandsFreeWakePolicy.matchesKeylessWake("jarvis", true))
        assertFalse(HandsFreeWakePolicy.matchesKeylessWake("jarvis", false))
        for (text in listOf("", "service", "hey", "hey service", "not hey jarvis", "hey jarvisian", "where is jarvis")) {
            assertFalse(HandsFreeWakePolicy.matchesKeylessWake(text, true))
        }
    }

    @Test
    fun onlineWakeRequiresExplicitConsentNetworkAndExclusiveCapture() {
        for (mask in 0 until 64) {
            val b = List(6) { (mask and (1 shl it)) != 0 }
            assertEquals(b[0] && b[1] && b[2] && (b[3] || b[4]) && !b[5],
                HandsFreeWakePolicy.onlineCaptureAllowed(b[0], b[1], b[2], b[3], b[4], b[5]))
        }
        assertTrue(HandsFreeWakePolicy.matchesOnlineWake("JARVIS"))
        assertTrue(HandsFreeWakePolicy.matchesOnlineWake("Hey JARVIS, what is the weather?"))
        assertTrue(HandsFreeWakePolicy.matchesOnlineWake("హే జార్విస్"))
        assertFalse(HandsFreeWakePolicy.matchesOnlineWake("I was talking about Jarvis"))
        assertFalse(HandsFreeWakePolicy.matchesOnlineWake("not hey jarvis"))
    }

    @Test
    fun teluguAccentedHeyJarvisMatchesWithoutFalseTriggers() {
        assertNotNull(BackgroundVoicePolicy.matchWake("hey jarvis", HandsFreeWakePolicy.phrases))
        assertNotNull(BackgroundVoicePolicy.matchWake("hey jarvish", HandsFreeWakePolicy.phrases))
        assertNotNull(BackgroundVoicePolicy.matchWake("hi jarvis battery", HandsFreeWakePolicy.phrases))
        assertNull(BackgroundVoicePolicy.matchWake("jarvis", HandsFreeWakePolicy.phrases))
        assertNull(BackgroundVoicePolicy.matchWake("service", HandsFreeWakePolicy.phrases))
        assertNull(BackgroundVoicePolicy.matchWake("hey service", HandsFreeWakePolicy.phrases))
    }
}
