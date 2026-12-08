package com.example

import com.example.ai.ComputeBudget
import com.example.ai.EnergyThermalPolicy
import com.example.ai.EngineHealthState
import com.example.ai.EngineId
import com.example.ai.MasterAiBrain
import com.example.ai.MasterIntelligenceCore
import com.example.ai.SystemResourceSnapshot
import com.example.ai.WebResearchClient
import com.example.ai.WebSourceReference
import com.example.control.VisionEncodingPolicy
import com.example.data.IntelligenceMode
import com.example.data.RenderQuality
import com.example.omega.AutomationTaskGraph
import com.example.omega.ScheduledTaskNode
import com.example.security.SecurityExecutionPolicy
import com.example.voice.PcmVadWindow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class V112MasterIntelligenceCoreTest {
    @org.junit.Test fun searchRewritePreservesNumericEvidenceAndEntityKeywords() {
        val original = "2026 వాతావరణం విజయవాడ"
        org.junit.Assert.assertEquals("weather in Vijayawada 2026", com.example.ai.WebResearchClient.acceptEnglishRewrite(original, "weather in Vijayawada 2026"))
        org.junit.Assert.assertEquals(original, com.example.ai.WebResearchClient.acceptEnglishRewrite(original, "weather in Vijayawada 2027"))
        org.junit.Assert.assertEquals(original, com.example.ai.WebResearchClient.acceptEnglishRewrite(original, "https://example.com"))
        org.junit.Assert.assertEquals("Albert Einstein", com.example.ai.WebResearchClient.entitySearchQuery("Who was Albert Einstein?"))
    }


    @Test fun optionalOptimizationRespectsVoiceAndThermalState() {
        assertTrue(EnergyThermalPolicy.allowOptionalNetworkWarmup(ComputeBudget.FULL, false))
        assertFalse(EnergyThermalPolicy.allowOptionalNetworkWarmup(ComputeBudget.FULL, true))
        assertFalse(EnergyThermalPolicy.allowOptionalNetworkWarmup(ComputeBudget.THERMAL_GUARD, false))
        assertTrue(EnergyThermalPolicy.optionalMaintenanceIntervalMs(ComputeBudget.THERMAL_GUARD) >
            EnergyThermalPolicy.optionalMaintenanceIntervalMs(ComputeBudget.FULL))
    }

    @Test
    fun energyThermalPolicy_allocatesBudgetByDeviceState() {
        assertEquals(
            ComputeBudget.FULL,
            EnergyThermalPolicy.evaluateBudget(SystemResourceSnapshot(batteryPercent = 85, isCharging = false))
        )
        assertEquals(
            ComputeBudget.BALANCED,
            EnergyThermalPolicy.evaluateBudget(SystemResourceSnapshot(batteryPercent = 30, isCharging = false))
        )
        assertEquals(
            ComputeBudget.ECO,
            EnergyThermalPolicy.evaluateBudget(SystemResourceSnapshot(batteryPercent = 12, isCharging = false))
        )
        assertEquals(
            ComputeBudget.THERMAL_GUARD,
            EnergyThermalPolicy.evaluateBudget(SystemResourceSnapshot(batteryPercent = 90, thermalSevere = true))
        )
    }

    @Test
    fun masterIntelligenceCore_isolatesRepeatedFailuresAndRecoversOnDiagnosticReset() {
        val testEngine = EngineId.VISION
        MasterIntelligenceCore.resetCircuit(testEngine)
        assertTrue(MasterIntelligenceCore.isEngineAvailable(testEngine))

        repeat(3) {
            MasterIntelligenceCore.recordFailure(testEngine, "Simulated failure $it", 12L)
        }
        val isolatedSnap = MasterIntelligenceCore.snapshot.value
        assertEquals(EngineHealthState.ISOLATED, isolatedSnap.engines[testEngine]?.health)
        assertFalse(MasterIntelligenceCore.isEngineAvailable(testEngine))

        // Advance time past 30s cooldown and run self-diagnostics
        val futureSnap = MasterIntelligenceCore.runSelfDiagnostics(System.currentTimeMillis() + 35_000L)
        assertEquals(EngineHealthState.STANDBY, futureSnap.engines[testEngine]?.health)
        assertTrue(MasterIntelligenceCore.isEngineAvailable(testEngine))
    }

    @Test
    fun masterAiBrain_respectsThermalBudgetCap() {
        MasterIntelligenceCore.updateResources(SystemResourceSnapshot(batteryPercent = 80, thermalSevere = true))
        val plan = MasterAiBrain.classifyAndPlan(
            userMessage = "Explain Kotlin coroutines and SQL indexing",
            configuredMode = IntelligenceMode.DEEP
        )
        assertEquals(IntelligenceMode.SMART, plan.intelligenceMode)
        MasterIntelligenceCore.updateResources(SystemResourceSnapshot(batteryPercent = 95, thermalSevere = false))
    }

    @Test
    fun adaptiveAcousticProcessor_handlesNoiseAndEmitsVadFrames() {
        val window = PcmVadWindow()
        val pcm = ByteArray(1024) { idx -> if (idx % 2 == 0) 0x20 else 0x01 }
        var frames = 0
        window.feed(pcm, pcm.size) { frames++ }
        assertEquals(1, frames)
        assertTrue(window.lastFrameRms >= 0f)
    }

    @Test
    fun visionAndRenderQuality_adaptToComputeBudget() {
        val fullProfile = VisionEncodingPolicy.adaptiveProfile(ComputeBudget.FULL, highDetailText = true)
        val guardProfile = VisionEncodingPolicy.adaptiveProfile(ComputeBudget.THERMAL_GUARD, highDetailText = true)
        assertTrue(fullProfile.maxDimension > guardProfile.maxDimension)
        assertTrue(fullProfile.jpegQuality > guardProfile.jpegQuality)
        assertTrue(RenderQuality.ADAPTIVE.adaptiveParticleScale(ComputeBudget.FULL) > RenderQuality.ADAPTIVE.adaptiveParticleScale(ComputeBudget.THERMAL_GUARD))
    }

    @Test
    fun webResearch_ranksAndDeduplicatesHttpsSources() {
        val ranked = WebResearchClient.rankAndVerifySources(
            listOf(
                WebSourceReference("Blog", "https://example.com/post/", "Web"),
                WebSourceReference("Duplicate", "https://example.com/post", "Web"),
                WebSourceReference("Insecure", "http://example.com/bad", "Web"),
                WebSourceReference("Official Docs", "https://developer.android.com/guide", "Google Search")
            )
        )
        assertEquals(2, ranked.size)
        assertTrue(ranked.none { it.url.startsWith("http://") })
    }

    @Test
    fun automationTaskGraph_executesDependenciesInOrder() = runBlocking {
        val log = mutableListOf<String>()
        val results = AutomationTaskGraph.execute(
            listOf(
                ScheduledTaskNode("step1") { log.add("1"); "ok1" },
                ScheduledTaskNode("step2", dependencies = setOf("step1")) { log.add("2"); "ok2" }
            )
        )
        assertEquals(listOf("1", "2"), log)
        assertEquals("ok2", results["step2"])
    }

    @Test
    fun securityExecutionPolicy_blocksCloudAudioWhenLockedOrMuted() {
        assertFalse(SecurityExecutionPolicy.validateCloudAudioAccess(micGranted = true, micMuted = true, deviceLocked = false, cloudConsentGranted = true))
        assertFalse(SecurityExecutionPolicy.validateCloudAudioAccess(micGranted = true, micMuted = false, deviceLocked = true, cloudConsentGranted = true))
        assertTrue(SecurityExecutionPolicy.validateCloudAudioAccess(micGranted = true, micMuted = false, deviceLocked = false, cloudConsentGranted = true))
    }

    @Test
    fun diagnosticReadinessRequiresRuntimeProof() {
        val policy = com.example.ai.EngineReadinessPolicy
        assertEquals(com.example.ai.EngineReadiness.UNCONFIGURED, policy.evaluate(false, false, false))
        assertEquals(com.example.ai.EngineReadiness.CONFIGURED_UNVERIFIED, policy.evaluate(true, false, false))
        assertEquals(com.example.ai.EngineReadiness.READY, policy.evaluate(true, true, false))
        assertEquals(com.example.ai.EngineReadiness.DEGRADED, policy.evaluate(true, true, true))
    }

    @Test
    fun diagnosticRedactionMasksHeadersAndQueryCredentials() {
        val secret = "private-test-token-123"
        val raw = "Authorization: Bearer " + secret + "\n" +
            "https://example.invalid/?key=" + secret + "&token=" + secret + "\n" +
            "Api-Subscription-Key: " + secret + "\n" +
            "AIza" + "a".repeat(35) + " sk-" + "b".repeat(24)
        val safe = com.example.security.DiagnosticRedaction.clean(raw)
        assertFalse(safe.contains(secret))
        assertFalse(safe.contains("AIza"))
        assertFalse(safe.contains("sk-"))
        assertTrue(safe.contains("[REDACTED]"))
    }

    @Test
    fun providerFallbackHistoryRetainsOrderedErrors() {
        val chain = java.util.UUID.randomUUID().toString()
        val tracker = com.example.security.CrashRecoveryHandler
        tracker.recordProviderFailure(chain, "Sarvam TTS", "HTTP 429")
        tracker.recordProviderFailure(chain, "Gemini TTS", "HTTP 503")
        val errors = tracker.attempts.value.filter { it.chainId == chain }
        assertEquals(listOf("Sarvam TTS", "Gemini TTS"), errors.map { it.provider })
        assertEquals(listOf(429, 503), errors.map { it.httpStatus })
    }

    @Test
    fun engineFailureIsolatedFromSiblingAndReported() = runBlocking {
        val provider = "Supervisor regression " + java.util.UUID.randomUUID()
        val handled = kotlinx.coroutines.CompletableDeferred<Throwable>()
        val tracker = com.example.security.CrashRecoveryHandler
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() +
            kotlinx.coroutines.Dispatchers.Default + tracker.engineExceptionHandler(provider) { handled.complete(it) })
        try {
            scope.launch { throw IllegalStateException("Synthetic engine failure") }
            val failure = kotlinx.coroutines.withTimeout(5_000L) { handled.await() }
            assertEquals("Synthetic engine failure", failure.message)
            val sibling = kotlinx.coroutines.CompletableDeferred<Boolean>()
            scope.launch { sibling.complete(true) }
            assertTrue(kotlinx.coroutines.withTimeout(5_000L) { sibling.await() })
            assertTrue(tracker.attempts.value.any { it.provider == provider && it.message == "Synthetic engine failure" })
        } finally { scope.cancel() }
    }

    @Test
    fun normalCancellationIsNotAnEngineFailure() {
        val provider = "Cancellation regression " + java.util.UUID.randomUUID()
        val tracker = com.example.security.CrashRecoveryHandler
        tracker.reportEngineFailure(provider, kotlinx.coroutines.CancellationException("Normal cancellation"))
        assertFalse(tracker.attempts.value.any { it.provider == provider })
    }
    @org.junit.Test fun sourceDomainsDoNotDoubleCountSubdomains() {
        val refs = listOf(
            com.example.ai.WebSourceReference("A", "https://news.example.com/story", "one"),
            com.example.ai.WebSourceReference("B", "https://www.example.com/other", "two"),
            com.example.ai.WebSourceReference("C", "https://example.org/article", "three"),
            com.example.ai.WebSourceReference("D", "http://another.org/article", "four")
        )
        org.junit.Assert.assertEquals(2, com.example.ai.WebResearchClient.independentHostCount(refs))
    }
    @org.junit.Test fun quoteValidationRejectsInventedCitations() {
        val source = com.example.ai.WebSourceReference("A", "https://example.org/story", "test", "The documented event took place on Monday.")
        val evidence = listOf(source)
        fun answer(url: String, quote: String): String = org.json.JSONObject().put("claims", org.json.JSONArray().put(
            org.json.JSONObject().put("text", "The event was on Monday.").put("citations", org.json.JSONArray().put(
                org.json.JSONObject().put("url", url).put("quote", quote))))).toString()
        org.junit.Assert.assertNotNull(com.example.ai.WebResearchClient.validateCitedClaims(answer(source.url, "took place on Monday"), evidence))
        org.junit.Assert.assertNull(com.example.ai.WebResearchClient.validateCitedClaims(answer(source.url, "took place on Tuesday"), evidence))
        org.junit.Assert.assertNull(com.example.ai.WebResearchClient.validateCitedClaims(answer("https://other.org/story", "took place on Monday"), evidence))
    }
    @org.junit.Test fun webNumericClaimsRequireActualQuotedEvidence() {
        val source = com.example.ai.WebSourceReference("Report", "https://example.org/report", "test",
            "The reported total in 2026 was 42 units.")
        val other = com.example.ai.WebSourceReference("Other", "https://example.net/report", "test",
            "The reported total was 17 units.")
        val evidence = listOf(source, other)
        fun claim(statement: String, quote: String): String = org.json.JSONObject().put("claims", org.json.JSONArray().put(
            org.json.JSONObject().put("text", statement).put("citations", org.json.JSONArray().put(
                org.json.JSONObject().put("url", source.url).put("quote", quote))))).toString()
        val validate = com.example.ai.WebResearchClient.Companion
        org.junit.Assert.assertNotNull(validate.validateCitedClaims(claim("In 2026: 42 units", source.excerpt), evidence))
        org.junit.Assert.assertNull(validate.validateCitedClaims(claim("In 2026: 43 units", source.excerpt), evidence))
        org.junit.Assert.assertNull(validate.validateCitedClaims(claim("In 2027: 42 units", source.excerpt), evidence))
        org.junit.Assert.assertEquals(setOf("42", "2026"), validate.numericEvidenceTokens("తెలుగు ౪౨ ౨౦౨౬"))
    }
    @org.junit.Test fun retiredTeluguWakeFallsBackToEnglish() {
        val policy = com.example.voice.AudioCapturePolicy
        val phrase = "హలో మిత్రమా"
        val tokens = listOf("హలో" to 0.90, "మిత్రమా" to 0.92)
        org.junit.Assert.assertEquals("", policy.normalizeCustomWake(phrase))
        org.junit.Assert.assertTrue(policy.acceptsConfiguredWake(true, "hey jarvis", listOf("hey" to 0.9, "jarvis" to 0.9), phrase))
        org.junit.Assert.assertFalse(policy.acceptsConfiguredWake(true, phrase, tokens, phrase))
        org.junit.Assert.assertEquals("", policy.normalizeCustomWake("హలో jarvis"))
    }
    @Test fun invalidAutomationGraphCannotRunAnySideEffects() = runBlocking {
        var executed = false
        val result = runCatching {
            AutomationTaskGraph.execute(listOf(
                ScheduledTaskNode("ready") { executed = true; "ok" },
                ScheduledTaskNode("broken", setOf("missing")) { "not run" }
            ))
        }
        assertTrue(result.isFailure)
        assertFalse(executed)
    }

    @Test fun automationFailureSkipsDependentActions() = runBlocking {
        var executed = false
        val results = AutomationTaskGraph.execute(listOf(
            ScheduledTaskNode("first") { error("test failure") },
            ScheduledTaskNode("second", setOf("first")) { executed = true; "ok" }
        ))
        assertFalse(executed)
        assertTrue(results.getValue("second").startsWith("Skipped:"))
        MasterIntelligenceCore.resetCircuit(EngineId.AUTOMATION)
    }

    @Test fun searchSourcesPreferDistinctDomains() {
        val refs = listOf(WebSourceReference("A", "https://example.com/a", "Web"),
            WebSourceReference("B", "https://example.com/b", "Web"),
            WebSourceReference("C", "https://example.org/c", "Web"))
        assertEquals(listOf(refs[0], refs[2]), WebResearchClient.diverseSources(refs, 2))
    }

    @Test fun voiceCacheSeparatesKeysAndOwnsBytes() {
        val cache = com.example.voice.VoiceResponseCache
        cache.clear()
        try {
            val bytes = byteArrayOf(1, 2, 3)
            cache.put("a::b", "c", bytes)
            bytes[0] = 9
            org.junit.Assert.assertNull(cache.get("a", "b::c"))
            val retrieved = requireNotNull(cache.get("a::b", "c"))
            assertEquals(1, retrieved[0].toInt())
            retrieved[0] = 8
            assertEquals(1, requireNotNull(cache.get("a::b", "c"))[0].toInt())
        } finally { cache.clear() }
    }

    @Test fun explicitFactCheckRequiresTwoDistinctSupportingDomains() {
        val a = WebSourceReference("A", "https://example.com/a", "Web", "The report records 42 units in 2026.")
        val b = WebSourceReference("B", "https://example.org/b", "Web", "Official records show 42 units in 2026.")
        val same = WebSourceReference("Copy", "https://example.net/c", "Web", a.excerpt)
        fun claim(vararg refs: WebSourceReference): String = org.json.JSONObject().put("claims", org.json.JSONArray().put(
            org.json.JSONObject().put("text", "42 units in 2026").put("citations", org.json.JSONArray().apply {
                refs.forEach { put(org.json.JSONObject().put("url", it.url).put("quote", it.excerpt)) }
            }))).toString()
        org.junit.Assert.assertNull(WebResearchClient.validateCitedClaims(claim(a), listOf(a), true))
        org.junit.Assert.assertNull(WebResearchClient.validateCitedClaims(claim(a, same), listOf(a, same), true))
        org.junit.Assert.assertNotNull(WebResearchClient.validateCitedClaims(claim(a, b), listOf(a, b), true))
    }

    @Test fun explicitTeluguVolumeDigitsAreBounded() {
        val parser = com.example.ai.DirectDeviceCommand
        assertEquals(com.example.ai.DirectDeviceCommand.Action("set_media_volume", 50), parser.parse("వాల్యూమ్ ౫౦ శాతం"))
        org.junit.Assert.assertNull(parser.parse("వాల్యూమ్ ౧౦౧ శాతం"))
        org.junit.Assert.assertNull(parser.parse("if volume ౫౦"))
    }
    @Test fun latencyWindowReportsOnlyMeasuredBoundedSamples() {
        val window = com.example.ai.MeasuredLatencyWindow()
        assertEquals(0, window.snapshot().samples)
        assertEquals(null, window.snapshot().p95Ms)
        window.record(0L)
        window.record(-1L)
        window.record(Long.MAX_VALUE)
        for (i in 1L..100L) window.record(i)
        val sample = window.snapshot()
        assertEquals(64, sample.samples)
        assertEquals(68L, sample.p50Ms)
        assertEquals(97L, sample.p95Ms)
    }
    @Test fun researchCoverageDoesNotTreatGoogleRedirectsAsPublisherDomains() {
        val sources = listOf(
            WebSourceReference("News", "https://news.google.com/rss/articles/abc", "Google News RSS",
                "Indexed headline: News | Published: Tue, 8 Dec 2026 09:00:00 GMT"),
            WebSourceReference("Grounding", "https://vertexaisearch.cloud.google.com/grounding-api-redirect/abc", "Google Search"),
            WebSourceReference("Direct", "https://example.org/report", "Web")
        )
        val now = java.time.Instant.parse("2026-12-08T10:00:00Z")
        val result = com.example.ai.WebResearchResult("Evidence", sources, "Google", evidenceSufficient = false)
        val coverage = WebResearchClient.evidenceCoverage(result, now)
        assertEquals(3, coverage.references)
        assertEquals(1, coverage.directDomains)
        assertEquals(1, coverage.recentPublications)
        assertEquals(2, coverage.score)
        val report = WebResearchClient.withResearchReport(result, false, now).answerText
        assertTrue(report.contains("not an accuracy probability"))
        assertTrue(report.contains("scope insufficient"))
        assertEquals("Hyderabad వాతావరణం 2026", WebResearchClient.acceptEnglishRewrite("Hyderabad వాతావరణం 2026", "weather in Vijayawada 2026"))
    }

    @Test fun imageAnalysisUsesBoundedReadOnlyTaskSpecificPolicy() {
        val v = VisionEncodingPolicy
        assertEquals(VisionEncodingPolicy.Task.DOCUMENT, v.task("scan this invoice"))
        assertEquals(VisionEncodingPolicy.Task.CODE, v.task("read QR code"))
        assertEquals(VisionEncodingPolicy.Task.TRANSLATION, v.task("translate to Telugu"))
        assertEquals(VisionEncodingPolicy.Task.OBJECTS, v.task("identify objects"))
        assertEquals(VisionEncodingPolicy.Task.SCENE, v.task("describe scene"))
        assertEquals(VisionEncodingPolicy.Task.QUESTION, v.task("what color is it"))
        assertTrue(v.needsTextDetail("read QR code"))
        assertFalse(v.needsTextDetail("describe scene"))
        assertTrue(v.acceptsJpegPayload("/9j/AA=="))
        assertFalse(v.acceptsJpegPayload("iVBORw0K"))
        assertFalse(v.acceptsJpegPayload("/9j/=A=="))
        assertTrue(v.analysisInstruction("read QR code").contains("not verified machine decoding"))
        val plan = MasterAiBrain.classifyAndPlan("verify https://example.org from this photo", hasImage = true)
        assertFalse(plan.requiresWebSearch)
        org.junit.Assert.assertNull(plan.extractedUrl)
    }

    @Test fun recoveryDistinguishesCredentialQuotaAndTransportFailures() {
        val r = com.example.ai.ConnectionRecoveryManager
        assertFalse(r.isTransientError("HTTP 402 payment required"))
        assertFalse(r.isTransientError("TLS handshake connection failed"))
        assertFalse(r.isTransientError("connection canceled"))
        assertFalse(r.isTransientError("provider rate limit reached"))
        assertTrue(r.isTransientError("HTTP 503 connection unavailable"))
        assertTrue(r.isQuotaError("HTTP 429"))
        assertFalse(r.isQuotaError("operation took 429 milliseconds"))
        assertEquals("Access", com.example.ai.GuardianPolicy.classify("HTTP 402"))
        assertEquals("Quota", com.example.ai.GuardianPolicy.classify("provider rate limit reached"))
        assertFalse(SystemResourceSnapshot(freeRamMb = Long.MAX_VALUE, totalRamMb = Long.MAX_VALUE).lowMemory)
        assertFalse(SystemResourceSnapshot(freeRamMb = -1L, totalRamMb = 1024L).lowMemory)
        assertTrue(SystemResourceSnapshot(freeRamMb = 15L, totalRamMb = 100L).lowMemory)
    }

    @Test fun staleUpdateCleanupDoesNotDeleteSymlinkTargets() {
        val root = java.nio.file.Files.createTempDirectory("jarvis-cache-safety").toFile()
        try {
            val updates = java.io.File(root, "updates").apply { mkdirs() }
            val target = java.io.File(updates, "keep.apk").apply {
                writeText("keep")
                setLastModified(1000L)
            }
            val link = java.io.File(updates, "infinity-update-stale.apk")
            java.nio.file.Files.createSymbolicLink(link.toPath(), target.toPath())
            assertEquals(0, com.example.autonomous.UpdateTransferPolicy.pruneStaleUpdates(root, 900_000_000L))
            assertTrue(target.isFile)
            assertTrue(java.nio.file.Files.isSymbolicLink(link.toPath()))
        } finally { root.deleteRecursively() }
    }

    @Test fun dashboardLabelsNeverInventLatencyOrReleaseCompletion() {
        assertEquals("Not measured", com.example.ui.measuredLatencyLabel(com.example.ai.MeasuredLatencyDistribution()))
        assertEquals("Not measured", com.example.ui.measuredLatencyLabel(com.example.ai.MeasuredLatencyDistribution(1, 8L, null)))
        assertEquals("p50 12 ms · p95 25 ms · n=3",
            com.example.ui.measuredLatencyLabel(com.example.ai.MeasuredLatencyDistribution(3, 12L, 25L)))
        assertEquals("No tracked coding run", com.example.ui.codingPhaseText(null))
        val receipt = com.example.autonomous.CodingRunReceipt(123L, "a".repeat(64), 1L, "main", false,
            com.example.autonomous.CodingRunPhase.VERIFIED)
        assertTrue(com.example.ui.codingPhaseText(receipt).contains("signed APK is separate"))
        assertTrue(com.example.ui.codingPhaseText(receipt.copy(phase = com.example.autonomous.CodingRunPhase.UNKNOWN)).contains("unconfirmed"))
        assertTrue(com.example.ui.codingPhaseText(receipt.copy(phase = com.example.autonomous.CodingRunPhase.CANCELLED)).contains("check publication"))
        val initial = com.example.ui.PanduUiState()
        org.junit.Assert.assertNull(initial.phoneHealth)
        assertEquals(0L, initial.healthObservedAtMs)
    }

    @Test fun finalIntegrationRoutesLocalHealthAndDecodesRealBarcodes() {
        val router = com.example.ai.SmartAiTaskRouter
        assertTrue(router.requiresPriorityLocalRoute("check phone health"))
        assertTrue(router.requiresPriorityLocalRoute("priority notifications"))
        assertTrue(router.requiresPriorityLocalRoute("ఫోన్ హెల్త్"))
        assertFalse(router.requiresPriorityLocalRoute("do not check phone health"))
        assertTrue(router.requiresPriorityLocalRoute("self upgrade"))
        assertTrue(router.requiresPriorityLocalRoute("Add feature: battery health report"))
        val decoder = com.example.control.VisionHelper
        val qr = com.google.zxing.qrcode.QRCodeWriter().encode("JARVIS-local-test",
            com.google.zxing.BarcodeFormat.QR_CODE, 192, 192)
        val pixels = IntArray(qr.width * qr.height) { i ->
            if (qr.get(i % qr.width, i / qr.width)) 0xff000000.toInt() else -1
        }
        val result = requireNotNull(decoder.decodeCodePixels(qr.width, qr.height, pixels))
        assertEquals("QR_CODE", result.format)
        assertEquals("JARVIS-local-test", result.text)
        val bar = com.google.zxing.oned.Code128Writer().encode("JARVIS123",
            com.google.zxing.BarcodeFormat.CODE_128, 320, 100)
        val barPixels = IntArray(bar.width * bar.height) { i ->
            if (bar.get(i % bar.width, i / bar.width)) 0xff000000.toInt() else -1
        }
        assertEquals("JARVIS123", requireNotNull(decoder.decodeCodePixels(bar.width, bar.height, barPixels)).text)
        org.junit.Assert.assertNull(decoder.decodeCodePixels(2049, 1, IntArray(2049)))
        org.junit.Assert.assertNull(decoder.decodeCodePixels(10, 10, IntArray(1)))
        org.junit.Assert.assertNull(decoder.decodeCodePixels(64, 64, IntArray(4096) { -1 }))
        assertTrue(decoder.codeReply(result, false).contains("No link opened"))
        val wifi = com.example.control.VisionHelper.DecodedCode("QR_CODE", "WIFI:T:WPA;S:test;P:private123;;")
        assertFalse(decoder.codeReply(wifi, false).contains("private123"))
    }

    @Test fun masterWiringPrioritizesExplicitDeviceCommandsAndSeparatesEvidence() {
        val router = com.example.ai.SmartAiTaskRouter
        val parser = com.example.ai.DirectDeviceCommand
        assertTrue(router.requiresPriorityLocalRoute("youtube lo Naatu Naatu song pettu"))
        assertEquals("open_app", requireNotNull(parser.parsePlan("Hey Friday open WhatsApp")).single().tool)
        assertEquals("toggle_flashlight", requireNotNull(parser.parsePlan("ఫ్రైడే టార్చ్ ఆన్ చెయ్")).single().tool)
        assertFalse(router.requiresPriorityLocalRoute("Hey Friday don't open WhatsApp"))
        assertTrue(router.requiresPriorityLocalRoute("volume penchu"))
        assertTrue(router.requiresPriorityLocalRoute("brightness up"))
        val generic = requireNotNull(parser.parsePlan("యూట్యూబ్ లో పాటలు పెట్టు")).single()
        assertEquals("youtube_play", generic.tool)
        assertEquals("Telugu songs", generic.argument)
        assertFalse(router.requiresPriorityLocalRoute("don't open youtube and play music"))
        val evidence = listOf(
            WebSourceReference("RSS", "https://news.google.com/rss/articles/a", "Google News RSS"),
            WebSourceReference("Redirect", "https://vertexaisearch.cloud.google.com/grounding-api-redirect/b", "Google Search"),
            WebSourceReference("Direct", "https://example.org/report", "Direct")
        )
        assertEquals(1, WebResearchClient.independentHostCount(evidence))
        val result = com.example.ai.WebResearchResult("Evidence", evidence, "Google")
        assertFalse(WebResearchClient.searchEvidenceSufficient("current facts", listOf(result), false))
        val policy = com.example.ai.AgentExecutionPolicy
        assertEquals("verified", policy.resultStatus("youtube_play", "YouTube requested video playback verified."))
        assertEquals("dispatched_unverified", policy.resultStatus("youtube_play", "YouTube playing state observed; requested selection not verified."))
        assertEquals("dispatched_unverified", policy.resultStatus("youtube_play", "YouTube playback requested; player state not verified."))
    }

    @Test fun lockedHardwarePolicyOnlyAcceptsSingleExplicitTorchAndMediaVolume() {
        val p = com.example.ai.DirectDeviceCommand
        assertEquals("toggle_flashlight", p.lockedHardwareAction("turn on flashlight")?.tool)
        assertEquals("toggle_flashlight", p.lockedHardwareAction("టార్చ్ ఆన్ చెయ్")?.tool)
        assertEquals("adjust_media_volume", p.lockedHardwareAction("volume penchu")?.tool)
        listOf("open WhatsApp", "open YouTube", "play songs on youtube", "call Ravi",
            "do not turn on flashlight", "turn on flashlight and open WhatsApp",
            "brightness up", "self upgrade", "priority notifications").forEach {
            assertNull(it, p.lockedHardwareAction(it))
        }
        assertFalse(com.example.data.OmegaSettings().lockedHardwareControlsEnabled)
    }

}
