package com.example.ai

import org.junit.Assert.*
import org.junit.Test

class V1000LocalCapabilitiesTest {
    @Test fun managedDeviceRoutesRequireExplicitCommands() {
        val cases = mapOf("managed wifi on" to "wifi_on", "managed wifi off" to "wifi_off",
            "managed bluetooth on" to "bluetooth_on", "managed bluetooth off" to "bluetooth_off",
            "managed private dns automatic" to "dns_auto", "managed suspend app org.example.demo" to "suspend:org.example.demo",
            "managed resume app org.example.demo" to "resume:org.example.demo")
        for ((phrase, operation) in cases) {
            val action = requireNotNull(DirectDeviceCommand.parsePlan(phrase)).single()
            assertEquals("managed_device_action", action.tool)
            assertEquals(operation, action.argument)
            assertEquals(operation, com.example.ai.LocalCommandRouter.arguments(action).optString("operation"))
            assertTrue(phrase, SmartAiTaskRouter.requiresPriorityLocalRoute(phrase))
            assertNull(DirectDeviceCommand.lockedHardwareAction(phrase))
        }
        assertNull(DirectDeviceCommand.parsePlan("do not managed wifi on"))
        assertNull(DirectDeviceCommand.parsePlan("do not managed suspend app org.example.demo"))
        assertNull(DirectDeviceCommand.parsePlan("managed resume app org.example.demo then delete files"))
        assertNull(DirectDeviceCommand.parsePlan("example managed suspend app org.example.demo"))
        assertEquals("unverified", AgentExecutionPolicy.resultStatus("managed_device_action", "Device Owner provisioning required; no change made."))
    }
    @Test fun authorizedBackendDiagnosticsAreExplicitAndNotLockScreenCommands() {
        for ((phrase, kind) in mapOf("bluetooth status" to "bluetooth", "vpn status" to "network",
            "private dns status" to "network", "appops diagnostics" to "appops", "jarvis data usage" to "traffic")) {
            val action = requireNotNull(DirectDeviceCommand.parsePlan(phrase)).single()
            assertEquals("get_backend_status", action.tool)
            assertEquals(kind, action.argument)
            assertTrue(phrase, SmartAiTaskRouter.requiresPriorityLocalRoute(phrase))
            assertEquals(action, DirectDeviceCommand.parsePlan("Hey JARVIS, $phrase")?.single())
            assertNull(DirectDeviceCommand.parsePlan("do not $phrase"))
            assertNull(DirectDeviceCommand.lockedHardwareAction(phrase))
        }
        assertEquals("request_bluetooth_enable", DirectDeviceCommand.parsePlan("turn on bluetooth")?.single()?.tool)
        assertNull(DirectDeviceCommand.parsePlan("do not enable bluetooth"))
        assertNull(DirectDeviceCommand.lockedHardwareAction("turn on bluetooth"))
        assertEquals("unverified", AgentExecutionPolicy.resultStatus("set_dnd_mode", "JARVIS DND rule requested; global DND state not verified."))
    }
    @Test fun patch01SystemAudioLockAndDiagnosticsRoutesAreBounded() {
        val ringer = requireNotNull(DirectDeviceCommand.parsePlan("set ringer vibrate")).single()
        assertEquals("set_ringer_mode", ringer.tool)
        assertEquals("vibrate", ringer.argument)
        assertEquals("verified", AgentExecutionPolicy.resultStatus("set_ringer_mode", "Ringer mode set to vibrate; verified."))

        val dndShort = requireNotNull(DirectDeviceCommand.parsePlan("enable dnd")).single()
        assertEquals("set_dnd_mode", dndShort.tool)
        assertEquals(true, dndShort.argument)
        val dndFullOn = requireNotNull(DirectDeviceCommand.parsePlan("enable do not disturb")).single()
        assertEquals("set_dnd_mode", dndFullOn.tool)
        assertEquals(true, dndFullOn.argument)
        val dndFullOff = requireNotNull(DirectDeviceCommand.parsePlan("disable do not disturb")).single()
        assertEquals("set_dnd_mode", dndFullOff.tool)
        assertEquals(false, dndFullOff.argument)
        assertNull(DirectDeviceCommand.parsePlan("do not enable dnd"))
        assertEquals("verified", AgentExecutionPolicy.resultStatus("set_dnd_mode", "Do Not Disturb enabled; verified."))

        val speaker = requireNotNull(DirectDeviceCommand.parsePlan("speakerphone on")).single()
        assertEquals("set_call_audio_route", speaker.tool)
        assertEquals("speaker", speaker.argument)

        val queue = requireNotNull(DirectDeviceCommand.parsePlan("play queue item 2")).single()
        assertEquals("skip_media_queue", queue.tool)
        assertEquals(1, queue.argument)

        val latency = requireNotNull(DirectDeviceCommand.parsePlan("measure network latency")).single()
        assertEquals("measure_network_latency", latency.tool)
        assertEquals("verified", AgentExecutionPolicy.resultStatus("measure_network_latency", "Network latency observed: DNS=12ms (2 records), HTTPS HEAD=48ms (HTTP 204)."))

        val lock = requireNotNull(DirectDeviceCommand.parsePlan("lock screen")).single()
        assertEquals("navigate_device", lock.tool)
        assertEquals("lock_screen", lock.argument)

        val pinch = requireNotNull(DirectDeviceCommand.parsePlan("zoom in")).single()
        assertEquals("pinch_zoom_screen", pinch.tool)
        assertEquals(true, pinch.argument)

        val longPress = requireNotNull(DirectDeviceCommand.parsePlan("long press 500 500")).single()
        assertEquals("long_press_screen", longPress.tool)
        assertEquals(500 to 500, longPress.argument)

        val intents = requireNotNull(DirectDeviceCommand.parsePlan("installed app intents of Chrome")).single()
        assertEquals("inspect_app_intents", intents.tool)

        val rollback = requireNotNull(DirectDeviceCommand.parsePlan("rollback last setting")).single()
        assertEquals("rollback_last_setting", rollback.tool)

        assertNull(DirectDeviceCommand.lockedHardwareAction("lock screen"))
        assertNull(DirectDeviceCommand.lockedHardwareAction("enable dnd"))
        assertNull(DirectDeviceCommand.lockedHardwareAction("enable do not disturb"))

        val gateway = com.example.control.SystemBackendGateway
        assertEquals(
            com.example.control.SystemBackendGateway.ExecutionBackend.NATIVE_DIRECT,
            gateway.resolveBackend("display_setting", canWriteSettings = true, accessibilityConnected = false, notificationPolicyGranted = false).primary
        )
        assertEquals(
            com.example.control.SystemBackendGateway.ExecutionBackend.SYSTEM_SETTINGS_HANDOFF,
            gateway.resolveBackend("display_setting", canWriteSettings = false, accessibilityConnected = false, notificationPolicyGranted = false).primary
        )
        gateway.recordPreviousSetting("media_volume", 7, 1000L)
        assertEquals(7, gateway.consumeLastReversibleSetting()?.previousIntValue)
        assertNull(gateway.consumeLastReversibleSetting())
    }

    @Test fun sensorSamplesAndUsbUseExplicitRoutes() {
        val cases = mapOf("accelerometer reading" to "accelerometer", "gyroscope reading" to "gyroscope",
            "proximity sensor reading" to "proximity", "ambient light reading" to "light")
        for ((command, kind) in cases) {
            val action = requireNotNull(DirectDeviceCommand.parsePlan(command)).single()
            assertEquals("get_sensor_sample", action.tool)
            assertEquals(kind, action.argument)
            assertTrue(SmartAiTaskRouter.requiresPriorityLocalRoute(command))
            assertNull(DirectDeviceCommand.lockedHardwareAction(command))
            assertNull(DirectDeviceCommand.parsePlan("do not $command"))
        }
        assertEquals("get_usb_host_status", requireNotNull(DirectDeviceCommand.parsePlan("usb host status")).single().tool)
        assertEquals("unverified", AgentExecutionPolicy.resultStatus("get_sensor_sample", "Sensor sample unavailable."))
    }

    @Test fun systemDiagnosticsUseExplicitReadOnlyRoutes() {
        val cases = mapOf(
            "doze status" to "get_doze_status",
            "app standby bucket" to "get_app_standby_status",
            "thermal throttling status" to "get_thermal_status",
            "network metering status" to "get_network_metering_status",
            "jarvis notification readiness" to "get_notification_readiness"
        )
        for ((command, tool) in cases) {
            val action = requireNotNull(DirectDeviceCommand.parsePlan(command)).single()
            assertEquals(tool, action.tool)
            assertNull(action.argument)
            assertTrue(SmartAiTaskRouter.requiresPriorityLocalRoute(command))
            assertNull(DirectDeviceCommand.lockedHardwareAction(command))
            assertNull(DirectDeviceCommand.parsePlan("do not $command"))
            assertEquals("unverified", AgentExecutionPolicy.resultStatus(tool, "System diagnostic unavailable."))
            assertEquals("verified", AgentExecutionPolicy.resultStatus(tool, "System diagnostic observed: example. No settings changed."))
        }
    }

    @Test fun oemRestrictionDiagnosticsRemainReadOnlyAndUnverified() {
        for (command in listOf("oem restriction status", "background restriction status", "battery optimization status")) {
            val action = requireNotNull(DirectDeviceCommand.parsePlan(command)).single()
            assertEquals("get_oem_restriction_status", action.tool)
            assertTrue(SmartAiTaskRouter.requiresPriorityLocalRoute(command))
            assertNull(DirectDeviceCommand.lockedHardwareAction(command))
        }
        assertEquals("unverified", AgentExecutionPolicy.resultStatus("get_oem_restriction_status", "OEM restriction status unavailable."))
        assertEquals("unverified", AgentExecutionPolicy.resultStatus("get_oem_restriction_status", "Android restriction signals observed: manufacturer vivo; No settings changed."))
    }

    @Test fun deviceRegistryReflectsCanonicalRoutesAndDoesNotGrantAccess() {
        val routes = JarvisCapabilityManifest.deviceRoutes()
        assertEquals(DirectDeviceCommand.explicitAllowedTools, routes.map { it.tool }.toSet())
        assertEquals(routes.size, routes.map { it.tool }.distinct().size)
        assertEquals(setOf("toggle_flashlight", "set_media_volume", "adjust_media_volume"),
            routes.filter { it.lockedOptIn }.map { it.tool }.toSet())
        assertEquals(JarvisCapabilityManifest.DeviceRouteGroup.COMMUNICATION,
            routes.single { it.tool == "send_sms" }.group)
        assertEquals(JarvisCapabilityManifest.DeviceRouteGroup.ROUTINE,
            routes.single { it.tool == "run_routine" }.group)
        assertTrue(SmartAiTaskRouter.requiresPriorityLocalRoute("device capability registry"))
        assertFalse(SmartAiTaskRouter.isPublicVoiceLookup("device access layers"))
        val answer = SmartAiTaskRouter.localUtilityAnswer("device access layers", "en-IN", false, false)
        assertNotNull(answer)
        assertTrue(answer!!.contains("not integrated"))
        assertTrue(answer.contains("not a permission check"))
        assertNull(DirectDeviceCommand.parsePlan("device capability registry"))
        assertFalse(JarvisCapabilityManifest.isDeviceRegistryRequest("device access layers and call Ravi"))
        assertFalse(JarvisCapabilityManifest.isDeviceRegistryRequest("don't list device access layers"))
    }

    @Test fun inventoryReportsReadinessHonestlyAndRecognizesRequests() {
        val manifest = JarvisCapabilityManifest
        assertEquals(10, manifest.modules.size)
        assertEquals(JarvisCapabilityManifest.Status.IMPLEMENTED, manifest.modules.flatMap { it.capabilities }.single { it.name == "Offline QR/barcode decoding" }.status)
        assertFalse(manifest.modules.flatMap { it.capabilities }.any { it.name.contains("Sarvam", ignoreCase = true) })
        assertEquals(listOf(12, 12, 11, 11, 10, 11, 11, 11, 6, 11), manifest.modules.map { it.capabilities.size })
        val all = manifest.modules.flatMap { it.capabilities }
        assertEquals(106, all.size)
        assertEquals(37, all.count { it.status == JarvisCapabilityManifest.Status.IMPLEMENTED })
        assertEquals(60, all.count { it.status == JarvisCapabilityManifest.Status.CONDITIONAL })
        assertTrue(all.none { it.name in setOf("Public source index and read-only voice review",
            "Owner-authorized feature execution queue", "Bounded core-module repair", "Evolution progress sync", "Evolution timeline") })
        listOf("Signed update check", "Verified install", "Local daily Telugu reports").forEach { name ->
            assertEquals(name, JarvisCapabilityManifest.Status.CONDITIONAL, all.single { it.name == name }.status)
        }
        assertEquals(9, all.count { it.status == JarvisCapabilityManifest.Status.PLANNED })
        listOf("what features do you have", "list your capabilities", "నీలో ఏమేమి ఫీచర్లు ఉన్నాయి",
            "నువ్వు ఏమేమి చేయగలవు", "Hey Jarvis, what can you do?", "Hey Friday, what can you do?", "ఫ్రైడే నీ ఫీచర్లు చెప్పు", "nee features cheppu").forEach {
            assertTrue(it, manifest.isRequest(it))
        }
        listOf("hello", "what features does Android have", "don't list your capabilities",
            "list your capabilities and call Ravi").forEach { assertFalse(it, manifest.isRequest(it)) }
        assertTrue(manifest.answer("what can you do", "en-IN", false, false)!!.contains("Web search: OFF; Gemini: OFF"))
    }

    @Test fun notificationHeuristicRequiresLinkAndDoesNotTreatAllAlertsAsPhishing() {
        val c = CyberSentinelEngine
        assertTrue(c.notificationRisk("Verify account", "https://example.com/verify"))
        assertTrue(c.notificationRisk("Message", "https://bit.ly/example"))
        assertFalse(c.notificationRisk("OTP 123456", "Use code in your bank app"))
        assertFalse(c.notificationRisk("News", "https://example.com/news"))
    }

    @Test fun vaultSessionExpiresAndRequiresForegroundAndUnlockedDevice() {
        val v = com.example.security.PrivateNoteVault
        assertTrue(v.sessionValid(100L, 30_099L, true, true))
        assertFalse(v.sessionValid(100L, 30_100L, true, true))
        assertFalse(v.sessionValid(100L, 200L, false, true))
        assertFalse(v.sessionValid(100L, 200L, true, false))
        assertFalse(v.sessionValid(-1L, 200L, true, true))
        assertFalse(v.sessionValid(100L, 99L, true, true))
    }

    @Test fun marketHeadlineSelectionRejectsStaleFutureAndUnrelatedSources() {
        val now = java.time.Instant.parse("2026-12-04T12:00:00Z")
        val topic = FinancialPulseEngine.MarketTopic.GOLD
        fun row(title: String, date: String, url: String = "https://news.google.com/rss/articles/1") =
            WebSourceReference(title, url, "Google News RSS", "Indexed headline: " + title + " | Published: " + date)
        val valid = row("Gold prices in India", "Fri, 04 Dec 2026 10:00:00 GMT")
        val stale = row("Gold prices", "Tue, 01 Dec 2026 10:00:00 GMT")
        val future = row("Gold prices", "Sat, 05 Dec 2026 10:00:00 GMT")
        val unrelated = row("Cricket news", "Fri, 04 Dec 2026 11:00:00 GMT")
        val wrongHost = row("Gold prices", "Fri, 04 Dec 2026 11:00:00 GMT", "https://example.com/rss/articles/1")
        assertEquals(valid, FinancialPulseEngine.recentMarketHeadline(topic, listOf(stale, future, unrelated, wrongHost, valid), now))
        assertNull(FinancialPulseEngine.recentMarketHeadline(topic, listOf(stale, future, unrelated, wrongHost), now))
    }

    @Test fun financialCalculationsPreserveDecimalPrecisionAndSmallRates() {
        val f = FinancialPulseEngine
        assertEquals("GST: ₹0.01; total: ₹0.06.", f.answer("gst 0.05 10"))
        assertEquals("GST: ₹0.00; total: ₹9999999999.01.", f.answer("gst 9999999999.005 0"))
        assertTrue(f.answer("emi 1000000000 0.0001 1")!!.contains("₹1000000083.33"))
        assertTrue(f.answer("sip 1000000000 0.0001 2")!!.contains("₹2000000083.33"))
        assertTrue(f.answer("emi 12000 0 12.0000")!!.contains("₹1000.00"))
        assertTrue(f.answer("emi 12000 0 12.0001")!!.contains("Use emi"))
        assertTrue(f.answer("gold cost 0.1 0.15 0 0")!!.contains("Metal: ₹0.02"))
    }

    @Test fun calculationsAreBoundedAndDoNotInventCurrentPrices() {
        val f = FinancialPulseEngine
        assertTrue(f.answer("gst 1000 18")!!.contains("1180.00"))
        assertTrue(f.answer("gold cost 10 6000 10 3")!!.contains("67980.00"))
        assertTrue(f.answer("emi 12000 0 12")!!.contains("1000.00"))
        assertTrue(f.answer("sip 1000 0 12")!!.contains("12000.00"))
        assertTrue(f.answer("emi 1000 5 0")!!.contains("Use emi"))
        assertTrue(f.answer("sip 1000 5 1.5")!!.contains("Use sip"))
        assertTrue(f.answer("gst 0 18")!!.contains("positive"))
        assertTrue(f.answer("gst 1000 101")!!.contains("Use gst"))
        assertNull(f.answer("gold price today"))
        assertNull(f.answer("send SMS to Ravi: gst 1000 18"))
    }

    @Test fun expertCouncilUsesSeparatePromptsAndAtMostFourStages() = kotlinx.coroutines.runBlocking {
        val engine = com.example.cognitive.FridayTaskEngines
        val task = requireNotNull(engine.panelQuestion("FRIDAY experts plan a Kotlin architecture"))
        assertEquals("plan a Kotlin architecture", engine.panelTaskText(task))
        val prompts = mutableListOf<Pair<String, String>>()
        val result = requireNotNull(engine.panel(task) { instruction, input ->
            prompts.add(instruction to input)
            "Draft " + prompts.size
        })
        assertEquals(4, result.completedStages)
        assertEquals(4, result.expectedStages)
        assertEquals(4, prompts.size)
        assertTrue(prompts.take(3).all { it.second == "plan a Kotlin architecture" })
        assertEquals(3, prompts.take(3).map { it.first }.distinct().size)
        assertTrue(prompts.last().second.contains("Draft 1"))
        val partial = requireNotNull(engine.panel(task) { _, _ -> if (prompts.size == 4) { prompts.add("x" to "x"); "Only one draft" } else null })
        assertEquals(1, partial.completedStages)
        assertEquals(4, partial.expectedStages)
        assertNull(engine.panelQuestion("don't FRIDAY experts plan a Kotlin architecture"))
        engine.clearExperience()
    }

    @Test fun researchComparisonRequiresExactlyTwoSafeExplicitQueries() {
        val r = SmartAiTaskRouter
        assertEquals(listOf("gold price India", "silver price India"),
            r.fridayCompareQueries("FRIDAY compare research gold price India | silver price India"))
        assertEquals(listOf("బంగారం ధర", "వెండి ధర"),
            r.fridayCompareQueries("ఫ్రైడే పరిశోధన పోలిక బంగారం ధర | వెండి ధర"))
        assertTrue(r.fridayResearchRequest("FRIDAY compare research gold price India | silver price India"))
        assertNull(r.fridayResearchQuery("FRIDAY compare research gold price India | silver price India"))
        assertNull(r.fridayCompareQueries("FRIDAY compare research gold price | my bank account"))
        assertNull(r.fridayCompareQueries("FRIDAY compare research gold price | turn on flashlight"))
        assertNull(r.fridayCompareQueries("FRIDAY compare research gold price | GOLD PRICE"))
        assertNull(r.fridayCompareQueries("FRIDAY compare research gold price | silver price | fuel price"))
    }

    @Test fun explicitFridayResearchDoesNotInventPrivateQueriesOrExecuteActions() {
        val r = SmartAiTaskRouter
        assertTrue(r.fridayResearchRequest("FRIDAY research gold price today"))
        assertEquals("gold price today", r.fridayResearchQuery("FRIDAY research gold price today"))
        assertEquals("విజయవాడ వాతావరణం", r.fridayResearchQuery("ఫ్రైడే పరిశోధన విజయవాడ వాతావరణం"))
        assertNull(r.fridayResearchQuery("FRIDAY research my bank account"))
        assertNull(r.fridayResearchQuery("FRIDAY research turn on flashlight"))
        assertNull(r.fridayResearchQuery("do not friday research gold price"))
        assertNull(r.fridayResearchQuery("FRIDAY research " + "x".repeat(401)))
    }

    @Test fun manualMacroValidatesAllStepsAndRejectsSensitiveTools() {
        val d = DirectDeviceCommand
        val steps = requireNotNull(d.macroSteps("torch off; volume 30; brightness 40"))
        assertEquals(listOf("toggle_flashlight", "set_media_volume", "set_brightness"), steps.map { it.tool })
        assertNull(d.macroSteps("torch off; call Ravi"))
        assertNull(d.macroSteps("volume 30; volume 50"))
        assertNull(d.macroSteps("torch off; run routine Night"))
        assertNull(d.macroSteps("torch off;"))
        assertTrue(d.validMacroName("Night settings"))
        assertFalse(d.validMacroName("../"))
        val action = requireNotNull(d.parse("run macro Night settings"))
        assertEquals("run_routine", action.tool)
        assertEquals("Night settings", action.argument)
    }

    @Test fun offlineMathAndReferenceUseDeterministicAnswers() {
        val r = SmartAiTaskRouter
        assertTrue(r.localUtilityAnswer("offline gcd 48 18", "en-IN", false, false)!!.endsWith("6"))
        assertTrue(r.localUtilityAnswer("offline percent 15 200", "en-IN", false, false)!!.endsWith("30"))
        assertEquals("32 °F", r.localUtilityAnswer("offline temperature 0 c to f", "en-IN", false, false))
        assertTrue(r.localUtilityAnswer("offline temperature -300 c to f", "en-IN", false, false)!!.contains("absolute zero"))
        assertTrue(r.localUtilityAnswer("offline what is density", "en-IN", false, false)!!.contains("mass per unit volume"))
    }

    @Test fun boundedOfflineReferenceDoesNotClaimGeneralKnowledge() {
        val r = SmartAiTaskRouter
        assertTrue(r.localUtilityAnswer("offline what is a prime number", "en-IN", false, false)!!.contains("two positive divisors"))
        assertNotNull(r.localUtilityAnswer("ఆఫ్‌లైన్ బైట్", "te-IN", false, false))
        assertNull(r.localUtilityAnswer("offline gold price today", "en-IN", false, false))
        assertNull(r.localUtilityAnswer("call Ravi", "en-IN", false, false))
    }

    @Test fun timelineUsesOnlyDatedRssSourcesAndNeverClaimsEventDates() {
        val r = SmartAiTaskRouter
        assertTrue(r.fridayTimelineRequest("FRIDAY news timeline elections"))
        assertEquals("elections", r.fridayResearchQuery("FRIDAY news timeline elections"))
        assertNull(r.fridayResearchQuery("FRIDAY news timeline my bank account"))
        val later = WebSourceReference("Later", "https://news.google.com/rss/articles/2", "Google News RSS",
            "Indexed headline: Later | Published: Thu, 03 Dec 2026 12:00:00 GMT")
        val earlier = WebSourceReference("Earlier", "https://news.google.com/rss/articles/1", "Google News RSS",
            "Indexed headline: Earlier | Published: Wed, 02 Dec 2026 12:00:00 GMT")
        val undated = WebSourceReference("Undated", "https://news.google.com/rss/articles/3", "Google News RSS", "Publication date unavailable")
        val result = WebResearchClient.publicationTimeline(WebResearchResult("ignored", listOf(later, undated, earlier), "RSS"), false)
        assertEquals(listOf(earlier, later), result.sources)
        assertTrue(result.answerText.contains("not verified event dates"))
        assertTrue(result.answerText.indexOf("2026-12-02") < result.answerText.indexOf("2026-12-03"))
        assertFalse(result.answerText.contains("Undated"))
        assertFalse(WebResearchClient.publicationTimeline(WebResearchResult("ignored", listOf(undated), "RSS"), false).evidenceSufficient)
    }

    @Test fun suppliedQuoteComparisonUsesExactDecimalsAndNeverClaimsLiveRates() {
        val f = FinancialPulseEngine
        val answer = f.compareQuotes("compare quotes: 120.50, 99.99, 99.990", false)!!
        assertTrue(answer.contains("99.99 (option 2, 3)"))
        assertTrue(answer.contains("20.51"))
        assertTrue(answer.contains("No live prices checked"))
        assertTrue(f.compareQuotes("compare quotes: 1, -2", false)!!.contains("Supply"))
        assertNull(f.compareQuotes("compare gold price today", false))
    }

    @Test fun scamHeuristicDoesNotFetchUrlsEchoSecretsOrClaimSafety() {
        val c = CyberSentinelEngine
        val result = c.answer("check scam: urgent OTP 123456", "en-IN")!!
        assertTrue(result.contains("warning signs detected"))
        assertFalse(result.contains("123456"))
        assertTrue(c.answer("check scam: https://example.com@evil.example", "en-IN")!!.contains("warning signs detected"))
        assertTrue(c.answer("check scam: https://bit.ly/example", "en-IN")!!.contains("warning signs detected"))
        assertTrue(c.answer("check link: https://example.com:8443/path", "en-IN")!!.contains("warning signs detected"))
        assertTrue(c.answer("check link: https://[::1]/", "en-IN")!!.contains("warning signs detected"))
        assertTrue(c.answer("check scam: hello", "en-IN")!!.contains("does not establish safety"))
        assertTrue(c.answer("check scam: ఓటీపీ 123456", "te-IN")!!.contains("హెచ్చరిక"))
        assertTrue(c.answer("breach checklist", "en-IN")!!.contains("No breach lookup"))
        assertNull(c.answer("what is phishing", "en-IN"))
    }

    @Test fun englishIndexBridgePreservesScopeAndDoesNotLeakPrivateOrUnknownScript() {
        val r = SmartAiTaskRouter
        assertEquals("gold price", r.englishIndexSearchQuery("నాకు బంగారం ధర సెర్చ్ చేసి చెప్పు"))
        assertEquals("today 22k gold price in Vijayawada",
            r.englishIndexSearchQuery("విజయవాడలో ఈరోజు 22 క్యారెట్ బంగారం ధర ఎంత"))
        assertEquals("Hyderabad weather tomorrow", r.englishIndexSearchQuery("హైదరాబాద్ వాతావరణం రేపు"))
        assertEquals("Telangana latest news", r.englishIndexSearchQuery("తెలంగాణ తాజా వార్తలు"))
        assertEquals("rain not", r.englishIndexSearchQuery("వర్షం లేదు"))
        assertEquals("gold prices in Vijayawada", r.englishIndexSearchQuery("విజయవాడలో బంగారం ధరలు"))
        assertEquals("weather in Vijayawada", r.englishIndexSearchQuery("విజయవాడలో వాతావరణం"))
        assertTrue(WebResearchClient.marketExcerptHasScope("today 22k gold price in Vijayawada",
            "Vijayawada 2026-12-02 gold 22k INR 12000 per gram", "2026-12-02"))
        assertNull(r.englishIndexSearchQuery("తెలియని ఊరు బంగారం ధర"))
        assertNull(r.englishIndexSearchQuery("నా ఫోన్"))
        assertNull(r.englishIndexSearchQuery("ఓటీపీ 123456"))
        assertNull(r.englishIndexSearchQuery("సెర్చ్ చేయకు"))
        assertEquals("Search provider did not return an HTTP status",
            WebResearchClient.searchFailureDetail(java.io.IOException("GDELT HTTP null")))
        assertFalse(WebResearchClient.authorizedSearchEngineOrder("latest news").contains("Google WebView"))
        // E45: the authorized provider set is Google-only; retain the
        // WebView access restriction and reject retired non-Google providers.
        assertEquals(listOf("Google News RSS"),
            WebResearchClient.authorizedSearchEngineOrder("latest news"))
        assertEquals(listOf("Google News RSS"),
            WebResearchClient.authorizedSearchEngineOrder("today gold price"))
    }

    @Test fun omegaPillarsReflectRealRoutingAndNeverExposeRawNotificationErrors() {
        val o = com.example.ai.OmegaSupremeOrchestrator
        val pillars = com.example.ai.OmegaSupremeOrchestrator.Pillar.entries
        assertEquals(5, pillars.size)
        assertEquals(com.example.ai.EngineId.entries.toSet(), pillars.flatMap { it.engines }.toSet())
        assertEquals(com.example.ai.EngineId.entries.size, pillars.flatMap { it.engines }.size)
        val scores = o.scoreboard(com.example.ai.MasterCoreSnapshot())
        assertTrue(scores.all { it.observed == 0 && it.latencyMs == null })
        assertTrue(o.localAnswer("gst 1000 18", "en-IN", false, false)!!.contains("₹180.00"))
        assertEquals(com.example.ai.OmegaSupremeOrchestrator.Pillar.COGNITIVE, o.lastDecision.value?.pillar)
        assertNotNull(o.localAnswer("what features do you have", "en-IN", false, false))
        assertEquals(com.example.ai.OmegaSupremeOrchestrator.Pillar.OMNI_WEB, o.lastDecision.value?.pillar)
        assertEquals("Neural Core Online • Say 'Hey JARVIS'", o.notificationStatus("Listening for Hey JARVIS"))
        assertEquals("Wake paused • Check settings", o.notificationStatus("Stopped by privacy / permission setting"))
        assertEquals("Standby • Check voice status in app", o.notificationStatus("Transcription final result timed out"))
        assertEquals("Standby • Check voice status in app", o.notificationStatus("private command payload"))
    }

    @Test fun liveReplyDeadlineNeverReplaysAnActionAndRequiresNearFieldCapture() {
        val p = com.example.voice.AntiGhostWakePolicy
        assertEquals(2500L, p.FIRST_AUDIO_DEADLINE_MS)
        assertFalse(p.acceptsCapturedCommand("tell me news", true, false))
        assertTrue(p.acceptsCapturedCommand("tell me news", true, true))
        assertFalse(p.acceptsCapturedCommand("um uh", true, true))
        assertTrue(p.awaitingFirstAudio("tell me news", false, false, false, false))
        assertFalse(p.awaitingFirstAudio("tell me news", true, false, false, false))
        assertFalse(p.awaitingFirstAudio("tell me news", false, true, false, false))
        assertFalse(p.awaitingFirstAudio("tell me news", false, false, true, false))
        assertFalse(p.awaitingFirstAudio("tell me news", false, false, false, true))
        assertTrue(com.example.ai.LiveDuplexState().diagnosticModel.isNotBlank())
        assertEquals("verified-live", com.example.ai.LiveDuplexState(isConnected = true, activeModel = "verified-live").diagnosticModel)
        assertEquals("today gold price", SmartAiTaskRouter.englishIndexSearchQuery("ఈ రోజు gold rate ఎంత ఉంది"))
        assertEquals("Telangana latest news", SmartAiTaskRouter.englishIndexSearchQuery("తెలంగాణ లేటెస్ట్ న్యూస్"))
    }

    @Test fun antiGhostWakeRequiresFreshEnergyAndMeaningfulIntent() {
        val p = com.example.voice.AntiGhostWakePolicy
        assertNull(p.recentEnergyAt(270, null, 1000L))
        assertNull(p.recentEnergyAt(419, null, 1000L))
        assertEquals(1000L, p.recentEnergyAt(420, null, 1000L))
        assertTrue(p.acceptsWake(true, "hey jarvis", 1000L, 2600L))
        assertFalse(p.acceptsWake(true, "hey jarvis", 1000L, 2601L))
        assertFalse(p.acceptsWake(false, "hey jarvis", 1000L, 1001L))
        assertFalse(p.acceptsWake(true, "superjarvis", 1000L, 1001L))
        assertTrue(p.coolingDown(1000L, 2199L))
        assertFalse(p.coolingDown(1000L, 2200L))
        listOf("um uh", "yes boss", "random ambient chatter", "ఆ ఊ", "weather").forEach {
            assertFalse(it, p.acceptsCommand(it))
        }
        listOf("turn on flashlight", "నాకు బంగారం ధర చెప్పు", "నువ్వు ఏమేమి చేయగలవు", "what features do you have").forEach {
            assertTrue(it, p.acceptsCommand(it))
        }
    }

    @Test fun dailyExpenseLedgerUsesExactAmountsAndNeverDisclosesWhenUnauthorized() {
        class MemoryStore : VoiceExpenseLedger.Store {
            var encoded: String? = null
            var fail = false
            override fun load(): String? = encoded
            override fun save(value: String): Boolean {
                if (fail) return false
                encoded = value
                return true
            }
        }
        val store = MemoryStore()
        val ledger = VoiceExpenseLedger(store)
        val date = java.time.LocalDate.of(2026, 12, 2)
        assertTrue(ledger.answer("expense 250 food", date, false) { false }!!.contains("unlocked"))
        assertNull(store.encoded)
        assertTrue(ledger.answer("expense 250 food", date, false) { true }!!.contains("₹250.00"))
        assertTrue(ledger.answer("expense 12.50 travel", date, false) { true }!!.contains("₹262.50"))
        assertTrue(ledger.answer("ఖర్చు 10 ఆహారం", date, true) { true }!!.contains("₹272.50"))
        assertTrue(ledger.answer("today expenses", date, false) { true }!!.contains("3 entries"))
        assertTrue(ledger.answer("today expenses", date.plusDays(1), false) { true }!!.contains("₹0.00"))
        val beforeExport = store.encoded
        assertNull(ledger.exportCsv(date) { false })
        val csv = ledger.exportCsv(date) { true }!!
        assertEquals("date,category,amount_inr,entry_count\n2026-12-02,food,260.00,2\n2026-12-02,travel,12.50,1\n", csv)
        assertEquals("date,category,amount_inr,entry_count\n", ledger.exportCsv(date.plusDays(90)) { true })
        var authChecks = 0
        assertNull(ledger.exportCsv(date) { ++authChecks == 1 })
        assertEquals(beforeExport, store.encoded)
        val old = store.encoded
        store.fail = true
        assertTrue(ledger.answer("expense 1 food", date, false) { true }!!.contains("no change confirmed"))
        assertEquals(old, store.encoded)
        assertFalse(SmartAiTaskRouter.safeAutomaticVoiceSearch("today expenses"))
        assertEquals("expense 250 food", SmartAiTaskRouter.explicitExpenseQuery("Hey Jarvis, expense 250 food"))
        assertNull(SmartAiTaskRouter.explicitExpenseQuery("gold price today"))
    }

    @Test fun acousticAnalysisIsBoundedAndNightGainNeverRaisesVolume() {
        val p = com.example.voice.VocalStressRadar
        val pcm = ByteArray(3200)
        for (i in 0 until 1600) {
            val sample = (3000.0 * kotlin.math.sin(2.0 * kotlin.math.PI * 200 * i / 16000)).toInt()
            pcm[2 * i] = sample.toByte()
            pcm[2 * i + 1] = (sample shr 8).toByte()
        }
        assertTrue(kotlin.math.abs(p.pitch(pcm, pcm.size, 16000) - 200) <= 4)
        assertEquals(0, p.pitch(ByteArray(3200), 3200, 16000))
        assertEquals(0, p.pitch(pcm, pcm.size + 2, 16000))
        assertEquals(0, p.reading(0, 200).pitchHz)
        assertEquals(100, p.reading(200, 100).variationPercent)
        assertEquals(0.45f, p.nightGain(true, 22), 0.001f)
        assertEquals(0.45f, p.nightGain(true, 5), 0.001f)
        assertEquals(1f, p.nightGain(true, 6), 0.001f)
        assertEquals(1f, p.nightGain(false, 23), 0.001f)
    }

    @Test fun localRouteWorksWithoutWebOrGeminiAndDoesNotClaimOtherCommands() {
        val r = SmartAiTaskRouter
        assertNotNull(r.localUtilityAnswer("Hey Jarvis, list your capabilities", "en-IN", false, false))
        assertNotNull(r.localUtilityAnswer("నువ్వు ఏమేమి చేయగలవు", "te-IN", false, false))
        assertTrue(r.localUtilityAnswer("gst 1000 18", "en-IN", false, false)!!.contains("1180.00"))
        assertNotNull(r.localUtilityAnswer("check scam: urgent OTP", "en-IN", false, false))
        assertNull(r.localUtilityAnswer("today gold price", "en-IN", true, true))
        assertNull(r.localUtilityAnswer("call Ravi", "en-IN", true, true))
    }
    @Test fun privateReferenceLookupUsesMatchingNumberedLines() {
        val vault = com.example.security.PrivateNoteVault
        val results = vault.findReferenceLines("alpha beta\nalpha\nother", "alpha beta")
        org.junit.Assert.assertEquals(listOf("Line 1: alpha beta", "Line 2: alpha"), results)
        org.junit.Assert.assertTrue(vault.findReferenceLines("alpha", "missing").isEmpty())
        org.junit.Assert.assertTrue(vault.findReferenceLines("alpha", "").isEmpty())
    }

    @Test fun responseToneUsesExplicitTextWithoutChangingNeutralJarvis() {
        val policy = com.example.cognitive.FridayInteractionPolicy
        val mode = com.example.cognitive.AssistantPersonaMode.JARVIS
        val cases = listOf(
            "Set an alarm for 6 AM" to "DEFAULT",
            "I am very happy today" to "HAPPY",
            "I feel sad about this" to "SAD",
            "I am not happy" to "DEFAULT",
            "I am not sad" to "DEFAULT",
            "He said \"I am sad\"" to "DEFAULT",
            "I'm not happy" to "DEFAULT",
            "ఈ రోజు నేను చాలా happy" to "HAPPY",
            "I am happy, no problems today" to "HAPPY",
            "I am not happy, this is an emergency" to "URGENT",
            "He said \"I am sad\" but I am happy" to "HAPPY",
            "She is happy" to "DEFAULT",
            "నాకు సంతోషం లేదు" to "DEFAULT",
            "నాకు బాధ లేదు" to "DEFAULT",
            "I know she is happy" to "DEFAULT",
            "I am not sad but I am happy" to "HAPPY",
            "I am not happy but this is an emergency" to "URGENT",
            "Congratulations!" to "HAPPY",
            "I don’t feel sad" to "DEFAULT",
            "I said 'I'm sad'" to "DEFAULT",
            "I am happy and sad" to "DEFAULT",
            "I have no idea and this is an emergency" to "URGENT",
            "This is not an emergency" to "DEFAULT",
            "నేను చాలా విచారంగా ఉన్నాను" to "SAD",
            "నేను సంతోషంగా లేను" to "DEFAULT",
            "I am happy that she is sad" to "HAPPY",
            "I am happy and I am sad" to "DEFAULT",
            "I am reading a sad novel" to "DEFAULT",
            "I am happy but I am not sad" to "HAPPY",
            "I feel tired" to "TIRED",
            "I am happy " + "x".repeat(1000) to "DEFAULT",
            "\"I am sad" to "DEFAULT"
        )
        for ((input, expected) in cases) {
            assertEquals(input, expected, policy.tone(input).name)
        }
        assertEquals("", policy.toneGuidance(mode, "Set an alarm"))
        assertEquals(policy.tone("I feel sad").guidance, policy.toneGuidance(mode, "I feel sad"))
        assertEquals(policy.tone("Set an alarm").guidance,
            policy.toneGuidance(com.example.cognitive.AssistantPersonaMode.FRIDAY, "Set an alarm"))
    }

}
