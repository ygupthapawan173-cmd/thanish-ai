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
        assertFalse(P.setupFallbackAllowed("Transcription setup timed out", 0L, "", "model-a", 6499L, false))
        assertFalse(P.setupFallbackAllowed("Transcription setup timed out", 0L, "", "model-a", 13000L, true))
    }
    @Test fun setupClockDoesNotDoubleChargeDiscovery() {
        assertFalse(P.cloudPhaseExpired(8000L, 1000L, 15000L, false))
        assertTrue(P.cloudPhaseExpired(5000L, 2500L, 15000L, false))
        assertTrue(P.cloudPhaseExpired(15000L, 1000L, 15000L, true))
    }
    @Test fun boundedFinalRecoveryNeverRetriesQuotaOrReplaysPartialSpeech() {
        assertEquals(2200L, P.END_SILENCE_MS)
        assertFalse(P.finalResultExpired(4499L, 1000L))
        assertTrue(P.finalResultExpired(4500L, 1000L))
        assertFalse(P.finalResultExpired(10000L, 0L))
        assertFalse(P.finalResultExpired(5999L, 1000L, backgroundCommand = true))
        assertTrue(P.finalResultExpired(6000L, 1000L, backgroundCommand = true))
        assertTrue(P.finalRecaptureAllowed("Transcription final result timed out", "verified-model", 6500L, false))
        assertTrue(P.finalRecaptureAllowed("Transcription completed without text", "verified-model", 6500L, false))
        assertFalse(P.finalRecaptureAllowed("Transcription final result timed out", "verified-model", 6499L, false))
        assertFalse(P.finalRecaptureAllowed("Transcription final result timed out", "verified-model", 6500L, true))
        assertFalse(P.finalRecaptureAllowed("Transcription connection failed HTTP 429", "verified-model", 6500L, false))
        assertFalse(P.finalRecaptureAllowed("Transcription final result timed out", "", 6500L, false))
    }

    @Test fun providerRestrictionsNeverRecaptureSpeech() {
        val live = com.example.ai.LiveSearchProtocol
        for (code in listOf(401, 403, 429)) {
            assertTrue(live.blocksSpeechRecovery("Live connection error", code))
            assertFalse(live.canRecaptureAfterFailure(true, "Live connection error HTTP $code"))
            assertTrue(P.providerRejectedSpeech("Transcription connection failed HTTP $code"))
            assertTrue(P.providerRejectedSpeech("Transcription provider rejected session (code $code)"))
        }
        assertTrue(P.providerRejectedSpeech("Transcription closed (1008)"))
        assertFalse(P.providerRejectedSpeech("Transcription final result timed out"))
        assertFalse(live.blocksSpeechRecovery("Live connection error: SocketException", null))
    }

    @Test fun publicSearchBackoffPreservesProviderRestriction() {
        val client = com.example.ai.WebResearchClient.Companion
        assertEquals(300_000L, client.publicSearchCooldownMs(null, 0L))
        assertEquals(60_000L, client.publicSearchCooldownMs("1", 0L))
        assertEquals(120_000L, client.publicSearchCooldownMs("120", 0L))
        assertEquals(86_400_000L, client.publicSearchCooldownMs("999999999", 0L))
        assertEquals(120_000L, client.publicSearchCooldownMs("Thu, 01 Jan 1970 00:02:00 GMT", 0L))
        assertEquals("HTTP 429: Search quota or billing limit", client.searchFailureDetail(java.io.IOException("HTTP 429: search unavailable")))
        assertEquals("Search models cooling down", client.searchFailureDetail(java.io.IOException("Search source cooling down")))
        assertEquals("HTTP 429: Search quota or billing limit", client.searchFailureDetail(java.io.IOException("HTTP 429: search source cooling down")))
        assertEquals("HTTP 403: Search permission or billing restriction", client.searchFailureDetail(java.io.IOException("HTTP 403: search source cooling down")))
    }

    @Test fun publicEvidenceExpiresAndSessionMemoryIsBounded() {
        val cache = com.example.ai.PublicSearchEvidenceCache<String>(2)
        cache.put("gold", "evidence", 1000L)
        assertEquals("evidence", cache.get("gold", 900999L)?.value)
        assertNull(cache.get("gold", 901000L))
        cache.put("a", "a", 2000L)
        cache.put("b", "b", 2001L)
        assertNotNull(cache.get("a", 2002L))
        cache.put("c", "c", 2003L)
        assertNull(cache.get("b", 2003L))
        cache.clear()
        assertNull(cache.get("a", 2003L))
        val header = com.example.ai.CompactVoiceMemory.header(
            List(20) { (if (it % 2 == 0) "user" else "assistant") to "తెలుగు 😀 example answer" }
        ) { it }
        assertTrue(header.toByteArray(Charsets.UTF_8).size <= 116)
        assertFalse(header.contains('\uFFFD'))
        assertEquals("", com.example.ai.CompactVoiceMemory.header(listOf("user" to "private")) { "[REDACTED]" })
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

    @Test fun finalCallbackCannotReviveExpiredOrReplacedSession() {
        assertTrue(P.acceptFinal(7L, 7L, 20_000L, 19_999L))
        assertFalse(P.acceptFinal(7L, 7L, 20_000L, 20_000L))
        assertFalse(P.acceptFinal(7L, 8L, 20_000L, 19_000L))
        assertFalse(P.acceptFinal(7L, 7L, 0L, 1L))
    }

    @Test fun offlineBackgroundCommandsRequireUnlockedLocalConsentAndNoInternet() {
        assertTrue(P.backgroundOfflineAllowed(true, true, false, false, true, false, "en-IN"))
        assertFalse(P.backgroundOfflineAllowed(false, true, false, false, true, false, "en-IN"))
        assertFalse(P.backgroundOfflineAllowed(true, false, false, false, true, false, "en-IN"))
        assertFalse(P.backgroundOfflineAllowed(true, true, true, false, true, false, "en-IN"))
        assertFalse(P.backgroundOfflineAllowed(true, true, false, true, true, false, "en-IN"))
        assertFalse(P.backgroundOfflineAllowed(true, true, false, false, false, false, "en-IN"))
        assertFalse(P.backgroundOfflineAllowed(true, true, false, false, true, true, "en-IN"))
        assertFalse(P.backgroundOfflineAllowed(true, true, false, false, true, false, "te-IN"))
    }

    @Test fun nativeOrbRasterRespectsBoundedPixelBudget() {
        fun size(pixels: Float, limit: Float) = com.example.ui.components.nativeOrbRasterSize(pixels, limit)
        assertEquals(400, size(400f, 2f))
        assertEquals(300, size(400f, 1.5f))
        assertEquals(200, size(400f, 1f))
        assertEquals(2048, size(10000f, 2f))
        assertEquals(1, size(Float.NaN, 2f))
    }

    @Test fun offlineCommandRequiresExactHighConfidenceFinalWords() {
        fun result(text: String, confidence: Double): org.json.JSONObject {
            val words = org.json.JSONArray()
            text.split(' ').forEach { words.put(org.json.JSONObject().put("word", it).put("conf", confidence)) }
            return org.json.JSONObject().put("text", text).put("result", words)
        }
        assertEquals("torch on", P.confirmOfflineCommand(result("torch on", 0.95)))
        assertNull(P.confirmOfflineCommand(result("torch on", 0.84)))
        assertNull(P.confirmOfflineCommand(result("call Ravi", 0.99)))
        assertNull(P.confirmOfflineCommand(result("torch on [unk]", 0.99)))
        assertNull(P.confirmOfflineCommand(org.json.JSONObject().put("text", "torch off")))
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
    @Test fun authorizedActiveTurnSurvivesScreenLock() {
        val p = com.example.voice.HandsFreeWakePolicy
        assertTrue(p.activeTurnSurvivesLock(active = true, cloudConsent = true,
            lockedConversationConsent = true, micMuted = false))
        assertFalse(p.activeTurnSurvivesLock(true, cloudConsent = false,
            lockedConversationConsent = true, micMuted = false))
        assertFalse(p.activeTurnSurvivesLock(true, cloudConsent = true,
            lockedConversationConsent = false, micMuted = false))
        assertFalse(p.activeTurnSurvivesLock(true, cloudConsent = true,
            lockedConversationConsent = true, micMuted = true))
        assertFalse(p.activeTurnSurvivesLock(false, cloudConsent = true,
            lockedConversationConsent = true, micMuted = false))
    }

    @Test fun transcriptionPartsAreBounded() {
        val parts = org.json.JSONArray()
        repeat(200) { parts.put(org.json.JSONObject().put("text", "x".repeat(100))) }
        val text = P.transcriptionText(org.json.JSONObject().put("parts", parts))
        assertEquals(2000, text.length)
    }
    @Test fun stalledCloudSetupAndCaptureExpireWithinBudget() {
        assertFalse(P.cloudExpired(2499L, 15000L, false))
        assertTrue(P.cloudExpired(2500L, 15000L, false))
        assertFalse(P.cloudExpired(8000L, 15000L, true))
        assertTrue(P.cloudExpired(15000L, 15000L, true))
        assertTrue(P.cloudExpired(3000L, 3000L, false))
    }
}
