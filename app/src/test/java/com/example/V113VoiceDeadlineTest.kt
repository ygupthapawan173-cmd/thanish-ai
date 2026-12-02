package com.example

import com.example.voice.VoiceSessionDeadlinePolicy as P
import org.junit.Assert.*
import org.junit.Test

class V113VoiceDeadlineTest {
    @Test fun setupFallbackCannotReplayCapturedSpeechOrQuotaFailure() {
        assertTrue(P.setupFallbackAllowed("Transcription setup timed out", 0L, "", "model-a", 13000L, false))
        assertTrue(P.setupFallbackAllowed("Transcription connection failed HTTP 503", 0L, "", "model-a", 13000L, false))
        assertFalse(P.setupFallbackAllowed("Transcription setup timed out", 100L, "", "model-a", 13000L, false))
        assertFalse(P.setupFallbackAllowed("Transcription setup timed out", 0L, "partial", "model-a", 13000L, false))
        assertFalse(P.setupFallbackAllowed("Transcription connection failed HTTP 429", 0L, "", "model-a", 13000L, false))
        assertFalse(P.setupFallbackAllowed("Transcription setup timed out", 0L, "", "model-a", 12000L, false))
        assertFalse(P.setupFallbackAllowed("Transcription setup timed out", 0L, "", "model-a", 13000L, true))
    }
    @Test fun setupClockDoesNotDoubleChargeDiscovery() {
        assertFalse(P.cloudPhaseExpired(8000L, 1000L, 15000L, false))
        assertTrue(P.cloudPhaseExpired(14000L, 8000L, 15000L, false))
        assertTrue(P.cloudPhaseExpired(15000L, 1000L, 15000L, true))
    }
    @Test fun confirmedTranscriptionPartsAndCumulativeTextMerge() {
        val parts = org.json.JSONObject().put("parts", org.json.JSONArray()
            .put(org.json.JSONObject().put("text", "Hello"))
            .put(org.json.JSONObject().put("text", "JARVIS")))
        assertEquals("Hello JARVIS", P.transcriptionText(parts))
        assertEquals("Direct", P.transcriptionText(parts.put("text", "Direct")))
        val transcript = StringBuilder()
        P.mergeTranscript(transcript, "Hello")
        P.mergeTranscript(transcript, "Hello JARVIS")
        P.mergeTranscript(transcript, "Hello JARVIS")
        assertEquals("Hello JARVIS", transcript.toString())
        assertEquals("", P.transcriptionText(null))
    }

    @Test fun retryConsumesOriginalMonotonicBudget() {
        assertEquals(15000L, P.remaining(20000L, 5000L))
        assertEquals(600L, P.remaining(20000L, 19400L))
        assertFalse(P.canRetry(600L, 600L))
        assertTrue(P.canRetry(601L, 600L))
        assertEquals(0L, P.remaining(20000L, 21000L))
        assertFalse(P.canRetry(0L, 1200L))
        assertEquals(0L, P.remaining(Long.MAX_VALUE, -1L))
        assertEquals(0L, P.remaining(Long.MIN_VALUE, Long.MAX_VALUE))
    }
    @Test fun transcriptionPartsAreBounded() {
        val parts = org.json.JSONArray()
        repeat(200) { parts.put(org.json.JSONObject().put("text", "x".repeat(100))) }
        val text = P.transcriptionText(org.json.JSONObject().put("parts", parts))
        assertEquals(2000, text.length)
    }
    @Test fun stalledCloudSetupAndCaptureExpireWithinBudget() {
        assertFalse(P.cloudExpired(7999L, 15000L, false))
        assertTrue(P.cloudExpired(8000L, 15000L, false))
        assertFalse(P.cloudExpired(8000L, 15000L, true))
        assertTrue(P.cloudExpired(15000L, 15000L, true))
        assertTrue(P.cloudExpired(3000L, 3000L, false))
    }
}
