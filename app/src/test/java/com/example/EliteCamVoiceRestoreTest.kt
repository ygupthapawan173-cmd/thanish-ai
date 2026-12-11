package com.example
import com.example.voice.VoiceHealthPolicy
import com.example.ai.GeminiCompatibility
import org.junit.Test
import org.junit.Assert.*
class EliteCamVoiceRestoreTest {
    @org.junit.Test fun nativeWakeGreetingIsOneTextTurn() {
        val content = com.example.ai.LiveSearchProtocol.wakeGreetingFrame().getJSONObject("clientContent")
        org.junit.Assert.assertTrue(content.getBoolean("turnComplete"))
        val turn = content.getJSONArray("turns").getJSONObject(0)
        org.junit.Assert.assertEquals("user", turn.getString("role"))
        org.junit.Assert.assertEquals("Hey Jarvis", turn.getJSONArray("parts").getJSONObject(0).getString("text"))
    }

    @Test fun lockedVoiceNeedsSeparateConsentAndFreshWake() {
        val p = com.example.voice.HandsFreeWakePolicy
        assertTrue(p.lockedConversationAllowed(true, true, true, true, true, false))
        assertFalse(p.lockedConversationAllowed(true, true, false, true, true, false))
        assertFalse(p.lockedConversationAllowed(false, true, true, true, true, false))
        assertFalse(p.lockedConversationAllowed(true, false, true, true, true, false))
        assertFalse(p.lockedConversationAllowed(true, true, true, false, true, false))
        assertFalse(p.lockedConversationAllowed(true, true, true, true, false, false))
        assertFalse(p.lockedConversationAllowed(true, true, true, true, true, true))
        assertFalse(p.onlineConversationAllowed(false, false, true))
        assertTrue(p.onlineConversationAllowed(false, true, true))
        assertFalse(p.onlineConversationAllowed(false, true, false))
        assertFalse(p.onlineConversationAllowed(true, true, false))
        assertTrue(p.onlineConversationAllowed(true, false, false))
        assertFalse(p.localActionAllowed(false, true, false))
        assertFalse(p.localActionAllowed(true, true, false))
        assertFalse(p.localActionAllowed(true, false, true))
        assertTrue(p.localActionAllowed(true, false, false))
        assertTrue(p.BACKGROUND_COMMAND_CAPTURE_MS > p.COMMAND_CAPTURE_MS)
        assertTrue(p.BACKGROUND_COMMAND_DEADLINE_MS > p.BACKGROUND_COMMAND_CAPTURE_MS)
    }

    @Test fun voskFinalWakeRejectsPartialAndWeakJarvisWords() {
        assertFalse(com.example.voice.AudioCapturePolicy.acceptsFinalJarvisWord(false, 0.99))
        assertFalse(com.example.voice.AudioCapturePolicy.acceptsFinalJarvisWord(true, 0.69))
        assertFalse(com.example.voice.AudioCapturePolicy.acceptsFinalJarvisWord(true, Double.NaN))
        assertFalse(com.example.voice.AudioCapturePolicy.acceptsFinalJarvisWord(true, 1.01))
        assertTrue(com.example.voice.AudioCapturePolicy.acceptsFinalJarvisWord(true, 0.70))
        assertTrue(com.example.voice.AudioCapturePolicy.acceptsFinalJarvisWord(true, 0.95))
    }
    @Test fun eliteCamFinalGrammarAndConfidenceAreEnforced() {
        val p = com.example.voice.AudioCapturePolicy
        assertFalse(p.acceptsEliteWake(false, "hey jarvis", listOf("hey" to 0.99, "jarvis" to 0.99)))
        assertTrue(p.acceptsEliteWake(true, "hey jarvis", listOf("hey" to 0.60, "jarvis" to 0.80)))
        assertFalse(p.acceptsEliteWake(true, "hey jarvis", listOf("hey" to 0.99, "jarvis" to 0.69)))
        assertFalse(p.acceptsEliteWake(true, "hey jarvis", listOf("hey" to 0.20, "jarvis" to 0.80)))
        assertFalse(p.acceptsEliteWake(true, "jarvis", listOf("jarvis" to 0.74)))
        assertTrue(p.acceptsEliteWake(true, "jarvis", listOf("jarvis" to 0.75)))
        assertFalse(p.acceptsEliteWake(true, "hello jarvis extra", listOf("hello" to 1.0, "jarvis" to 1.0, "extra" to 1.0)))
        assertFalse(p.acceptsEliteWake(true, "hey jarvis", listOf("hey" to Double.NaN, "jarvis" to 0.99)))
    }
    @Test fun customWakeRequiresExactFinalPhraseAndStrongConfidence() {
        val p = com.example.voice.AudioCapturePolicy
        assertEquals("hello captain", p.normalizeCustomWake(" HELLO  Captain "))
        assertEquals("", p.normalizeCustomWake("captain"))
        // Retired Telugu wake phrases normalize to the built-in English wake.
        val telugu = "హలో కెప్టెన్"
        val teluguWords = listOf("హలో" to 0.90, "కెప్టెన్" to 0.92)
        assertEquals("", p.normalizeCustomWake(telugu))
        assertFalse(p.acceptsConfiguredWake(true, telugu, teluguWords, telugu))
        assertEquals("", p.normalizeCustomWake("హలో captain"))
        assertTrue(p.acceptsConfiguredWake(true, "hey jarvis", listOf("hey" to 0.60, "jarvis" to 0.80), telugu))
        val words = listOf("hello" to 0.90, "captain" to 0.90)
        assertTrue(p.acceptsConfiguredWake(true, "hello captain", words, "hello captain"))
        assertFalse(p.acceptsConfiguredWake(false, "hello captain", words, "hello captain"))
        assertFalse(p.acceptsConfiguredWake(true, "hello captain", listOf("hello" to 0.99, "captain" to 0.69), "hello captain"))
        assertFalse(p.acceptsConfiguredWake(true, "hello captain", words, ""))
        assertTrue(p.acceptsConfiguredWake(true, "hey jarvis", listOf("hey" to 0.60, "jarvis" to 0.80), "hello captain"))
    }
    @Test fun fridayWakeRequiresCompleteGreeting() {
        val p = com.example.voice.AudioCapturePolicy
        val words = listOf("hey" to 0.95, "friday" to 0.95)
        assertTrue(p.acceptsFridayWake(true, "hey friday", words))
        assertFalse(p.acceptsFridayWake(false, "hey friday", words))
        assertFalse(p.acceptsFridayWake(true, "friday", listOf("friday" to 0.99)))
        assertFalse(p.acceptsFridayWake(true, "hey friday", listOf("hey" to 0.60, "friday" to 0.99)))
        assertFalse(p.acceptsFridayWake(true, "hey jarvis", listOf("hey" to 0.95, "jarvis" to 0.95)))
    }

    @Test fun hostedGatewayUsesFixedEndpointAndRejectsInvalidCredentials() {
        assertEquals("https://api.llmgateway.io/v1", com.example.data.OmegaSettings.LLM_GATEWAY_BASE)
        assertFalse(com.example.data.OmegaSettings.validGatewayKey(""))
        assertFalse(com.example.data.OmegaSettings.validGatewayKey("invalid key with spaces"))
        assertFalse(com.example.data.OmegaSettings.validGatewayKey("a".repeat(513)))
        assertTrue(com.example.data.OmegaSettings.validGatewayKey("a".repeat(32)))
        assertFalse(com.example.data.OmegaSettings(llmGatewayKey = "a".repeat(32)).llmGatewayConfigured())
        assertTrue(com.example.data.OmegaSettings(llmGatewayKey = "a".repeat(32), llmGatewayEnabled = true).llmGatewayConfigured())
    }

    @Test fun continuousWakeOnlyRecoversActualPcmStall() {
        val p = com.example.voice.AudioCapturePolicy
        assertFalse(p.wakeCaptureStalled(0L, 90_000L))
        assertFalse(p.wakeCaptureStalled(20_000L, 19_000L))
        assertFalse(p.wakeCaptureStalled(20_000L, 27_999L))
        assertTrue(p.wakeCaptureStalled(20_000L, 28_000L))
        // Ten minutes of continuous silent frames are still valid PCM.
        assertFalse(p.wakeCaptureStalled(619_900L, 620_000L))
    }
    @Test fun zeroFramesAndDeadRecorderAreDetected() {
        assertFalse(VoiceHealthPolicy.stalled(12000,11900,0))
        assertTrue(VoiceHealthPolicy.stalled(12001,11900,0))
        assertTrue(VoiceHealthPolicy.stalled(9000,0,0))
        assertFalse(VoiceHealthPolicy.stalled(18000,17999,17900))
    }
    @Test fun cloudPrivacy() {
        assertTrue(VoiceHealthPolicy.canUseCloud(false,false,false))
        assertFalse(VoiceHealthPolicy.canUseCloud(true,false,false))
        assertFalse(VoiceHealthPolicy.canUseCloud(false,true,false))
        assertFalse(VoiceHealthPolicy.canUseCloud(false,false,true))
    }
    @Test fun capabilityRetryIsNotAuthenticationRetry() {
        assertTrue(GeminiCompatibility.canDowngrade("HTTP 400: model does not support tools",true,false))
        assertFalse(GeminiCompatibility.canDowngrade("HTTP 400: invalid API key",true,false))
        assertFalse(GeminiCompatibility.canDowngrade("HTTP 400: model does not support tools",true,true))
        assertTrue(GeminiCompatibility.tryAnotherModel("HTTP 502: bad gateway"))
        assertFalse(GeminiCompatibility.tryAnotherModel("HTTP 403: forbidden"))
    }

    @Test fun eliteCamCatalogMatchesOriginalTwentyOneTools() {
        val expected = listOf(
            "open_app", "open_website", "search_in_chrome", "search_and_play_youtube",
            "search_youtube", "youtube_accessibility_action", "media_playback_control",
            "send_whatsapp_message", "whatsapp_call", "call_contact", "set_volume",
            "set_brightness", "builtin_chrome_search", "go_to_background", "set_flashlight",
            "click_ui_element", "type_text", "scroll_screen", "press_key", "task_completed",
            "inspect_screen"
        )
        assertEquals(expected.toSet(), com.example.ai.EliteCamTools.names)
        assertEquals(21, com.example.ai.EliteCamTools.names.size)
        val declared = com.example.ai.EliteCamTools.declarations()
        assertEquals(21, declared.length())
        val declaredNames = (0 until declared.length()).map { declared.getJSONObject(it).getString("name") }
        assertEquals(expected, declaredNames)
        assertTrue(com.example.ai.EliteCamTools.isElite("send_whatsapp_message"))
        assertFalse(com.example.ai.EliteCamTools.isElite("toggle_flashlight"))
    }

    @Test fun eliteCamNamesNormalizeToExecutableArguments() {
        fun normalize(name: String, args: org.json.JSONObject) =
            com.example.ai.EliteCamTools.normalize(name, args)
        normalize("send_whatsapp_message", org.json.JSONObject()
            .put("recipient_name", "Ravi").put("message", "Hi")).let { (tool, args) ->
            assertEquals("whatsapp_draft", tool)
            assertEquals("Ravi", args.getString("target"))
            assertEquals("Ravi", args.getString("recipient_label"))
            assertEquals("Hi", args.getString("message"))
        }
        normalize("whatsapp_call", org.json.JSONObject()
            .put("recipient_name", "Ravi").put("call_type", "video").put("app_number", 2)).let { (tool, args) ->
            assertEquals("whatsapp_call", tool)
            assertEquals("Ravi", args.getString("target"))
            assertTrue(args.getBoolean("video"))
            assertEquals(2, args.getInt("app_number"))
        }
        normalize("call_contact", org.json.JSONObject().put("contact_name", "Dad")).let { (tool, args) ->
            assertEquals("dial_contact", tool)
            assertEquals("Dad", args.getString("contact_or_number"))
        }
        assertEquals("browser_search",
            normalize("search_in_chrome", org.json.JSONObject().put("query", "Android 16")).first)
        assertEquals("live_web_search",
            normalize("builtin_chrome_search", org.json.JSONObject().put("query", "news")).first)
        assertEquals("youtube_play",
            normalize("search_and_play_youtube", org.json.JSONObject().put("query", "song")).first)
        normalize("search_and_play_youtube", org.json.JSONObject().put("query", "play Tum Hi Ho")).let { (tool, args) ->
            assertEquals("youtube_play", tool)
            assertEquals("Tum Hi Ho", args.getString("query"))
        }
        assertEquals("youtube_play",
            normalize("search_youtube", org.json.JSONObject().put("query", "song")).first)
        normalize("search_youtube", org.json.JSONObject().put("query", "play Tum Hi Ho")).let { (tool, args) ->
            assertEquals("youtube_play", tool)
            assertEquals("Tum Hi Ho", args.getString("query"))
        }
        assertEquals("youtube_search",
            normalize("search_youtube", org.json.JSONObject().put("query", "python tutorial")).first)
        normalize("media_playback_control", org.json.JSONObject().put("action", "STOP")).let { (tool, args) ->
            assertEquals("media_control", tool)
            assertEquals("stop", args.getString("action"))
        }
        assertEquals("set_volume_action",
            normalize("set_volume", org.json.JSONObject().put("action", "increase")).first)
        assertEquals("set_brightness_action",
            normalize("set_brightness", org.json.JSONObject().put("action", "set").put("percentage", 40)).first)
        assertEquals("toggle_flashlight",
            normalize("set_flashlight", org.json.JSONObject().put("enabled", true)).first)
        assertEquals("go_background",
            normalize("go_to_background", org.json.JSONObject()).first)
        normalize("open_website", org.json.JSONObject().put("query", "wikipedia.org")).let { (tool, args) ->
            assertEquals("open_website", tool)
            assertEquals("wikipedia.org", args.getJSONArray("urls").getString(0))
        }
        // Names that already match the executor are passed through unchanged.
        assertEquals("inspect_screen",
            normalize("inspect_screen", org.json.JSONObject()).first)
        assertEquals("click_ui_element",
            normalize("click_ui_element", org.json.JSONObject().put("target_name", "Send")).first)
    }

    @Test fun liveProtocolPreservesOriginalToolArguments() {
        val message = org.json.JSONObject().put("toolCall", org.json.JSONObject().put("functionCalls",
            org.json.JSONArray().put(org.json.JSONObject()
                .put("id", "call-1").put("name", "set_volume")
                .put("args", org.json.JSONObject().put("action", "increase")))))
        val call = com.example.ai.LiveSearchProtocol.calls(message).single()
        assertEquals("call-1", call.id)
        assertEquals("set_volume", call.name)
        assertEquals("increase", call.args.getString("action"))
    }

    @Test fun confirmedVoiceHandoffDoesNotDependOnModelAudioOrToolAvailability() {
        fun can(command: String = "ఫ్లాష్‌లైట్ ఆన్ చేయి", confirmed: Boolean = true,
                interrupted: Boolean = false, greeting: Boolean = false,
                completed: Boolean = false, pending: Boolean = false, attempted: Boolean = false) =
            com.example.ai.LiveSearchProtocol.canHandoffConfirmedInput(
                command, confirmed, interrupted, greeting, completed, pending, attempted)
        assertTrue(can())
        assertTrue(can(command = "ఈరోజు విజయవాడలో బంగారం ధర ఎంత"))
        assertFalse(can(command = ""))
        assertFalse(can(confirmed = false))
        assertFalse(can(interrupted = true))
        assertFalse(can(greeting = true))
        assertFalse(can(completed = true))
        assertFalse(can(pending = true))
        assertFalse(can(attempted = true))
    }

    @Test fun spokenFlashlightCommandsResolveToVerifiedHardwareRoute() {
        val p = com.example.ai.DirectDeviceCommand
        for (command in listOf("flashlight on", "turn on the flashlight", "ఫ్లాష్‌లైట్ ఆన్ చేయి", "flash light on chey")) {
            assertEquals(com.example.ai.DirectDeviceCommand.Action("toggle_flashlight", true), p.parse(command))
            assertTrue(com.example.ai.LiveSearchProtocol.safeDevicePlan(command, command))
        }
        assertEquals(com.example.ai.DirectDeviceCommand.Action("toggle_flashlight", false), p.parse("ఫ్లాష్‌లైట్ ఆఫ్ చేయి"))
        assertNull(p.parse("ఫ్లాష్‌లైట్ ఆన్ చేయకు"))
    }

    @Test fun unexecutedDeviceCallDoesNotBlockFinalSpokenCommand() {
        val p = com.example.ai.LiveSearchProtocol
        assertFalse(p.pendingToolBlocksLocalCommand("flashlight on", true, true, false, false))
        assertTrue(p.pendingToolBlocksLocalCommand("flashlight on", true, true, true, false))
        assertTrue(p.pendingToolBlocksLocalCommand("flashlight on", true, true, false, true))
        assertTrue(p.pendingToolBlocksLocalCommand("hello", true, true, false, false))
        assertTrue(p.inputComplete(org.json.JSONObject().put("turn_complete", true), null))
        assertFalse(p.inputComplete(org.json.JSONObject(), org.json.JSONObject().put("finished", false)))
    }

    @Test fun mixedLanguageAppLaunchAndDraftTypingAreExplicit() {
        val p = com.example.ai.DirectDeviceCommand
        assertEquals(com.example.ai.DirectDeviceCommand.Action("open_app", "instagram"), p.parse("ఇన్స్టాగ్రామ్ ఓపెన్ చేసేయ్"))
        assertEquals(com.example.ai.DirectDeviceCommand.Action("open_app", "whatsapp"), p.parse("WhatsApp ఓపెన్ చేయి"))
        assertEquals(com.example.ai.DirectDeviceCommand.Action("toggle_flashlight", true), p.parse("సరే ఫ్లాష్‌లైట్ ఆన్ చేయి"))
        val draft = requireNotNull(p.parse("రమేష్ కి వాట్సాప్ మెసేజ్ టైప్ చేయి: Hello"))
        assertEquals("whatsapp_draft", draft.tool)
        assertTrue((draft.argument as com.example.ai.DirectDeviceCommand.Draft).typingOnly)
        assertEquals("dispatched_unverified", com.example.ai.AgentExecutionPolicy.resultStatus("whatsapp_draft",
            "WhatsApp draft requested; message not sent. Check the chat."))
        assertNull(p.parse("ఇన్స్టాగ్రామ్ ఓపెన్ చేయకు"))
    }

    @Test fun explicitMessageSendAndDraftRemainDistinct() {
        val parser = com.example.ai.DirectDeviceCommand
        fun draft(command: String) = requireNotNull(parser.parse(command)).argument as com.example.ai.DirectDeviceCommand.Draft
        val send = draft("రమేష్ కి వాట్సాప్ మెసేజ్ పంపు Hello")
        assertTrue(send.explicitSend)
        assertFalse(send.typingOnly)
        assertEquals("Hello", send.message)
        assertEquals("రమేష్", send.target)
        assertTrue(draft("send whatsapp message to Ravi: Hello").explicitSend)
        assertTrue(draft("రమేష్ కి వాట్సాప్ మెసేజ్ టైప్ చేయి: Hello").typingOnly)
        assertFalse(draft("whatsapp message to Ravi: Hello").explicitSend)
        assertNull(parser.parse("రమేష్ కి వాట్సాప్ మెసేజ్ పంపు వద్దు"))
    }

    @Test fun exactNotificationRepliesAndSavedRoutinesUseLocalCommands() {
        val p = com.example.ai.DirectDeviceCommand
        val reply = com.example.ai.DirectDeviceCommand.Action("reply_notification",
            com.example.ai.DirectDeviceCommand.NotificationReply("Ravi", "Hello"))
        assertEquals(reply, p.parse("reply to notification from Ravi: Hello"))
        assertEquals(reply, p.parse("Ravi ki notification reply chey: Hello"))
        assertNull(p.parse("do not reply to notification from Ravi: Hello"))
        assertEquals(com.example.ai.DirectDeviceCommand.Action("run_routine", "Focus mode"),
            p.parse("run routine Focus mode"))
        val policy = com.example.ai.AgentExecutionPolicy
        assertTrue(policy.exactSavedRoutineRequest("run routine Focus mode", "Focus mode", "study mode"))
        assertTrue(policy.exactSavedRoutineRequest("study mode", "Focus mode", "study mode"))
        assertFalse(policy.exactSavedRoutineRequest("run routine Other", "Focus mode", "study mode"))
        assertFalse(policy.exactSavedRoutineRequest("do not run routine Focus mode", "Focus mode", "study mode"))
        assertEquals(com.example.ai.DirectDeviceCommand.Action("dial_contact", "రవి"), p.parse("రవికి కాల్ చేయి"))
        assertEquals("dispatched_unverified", policy.resultStatus("reply_notification", "Sent reply to Ravi on WhatsApp: Hello"))
        assertEquals("dispatched_unverified", policy.resultStatus("dial_contact", "Calling Ravi."))
    }

    @Test fun localBrightnessKeepsItsPercentContract() {
        val command = requireNotNull(com.example.ai.DirectDeviceCommand.parse("brightness half"))
        assertEquals(com.example.ai.DirectDeviceCommand.Action("set_brightness", 50), command)
        val args = com.example.ai.LocalCommandRouter.arguments(command)
        val (tool, normalized) = com.example.ai.EliteCamTools.normalize(command.tool, args)
        assertEquals("set_brightness", tool)
        assertEquals(50, normalized.optInt("percent", -1))
        val (eliteTool, eliteArgs) = com.example.ai.EliteCamTools.normalize("set_brightness",
            org.json.JSONObject().put("action", "set").put("percentage", 40))
        assertEquals("set_brightness_action", eliteTool)
        assertEquals(40, eliteArgs.optInt("percentage"))
    }

    @Test fun teluguYouTubePlayAndMediaResultVerification() {
        assertEquals(com.example.ai.DirectDeviceCommand.Action("youtube_play", "Naatu Naatu"),
            com.example.ai.DirectDeviceCommand.parse("youtube lo Naatu Naatu song pettu"))
        assertEquals("verified", com.example.ai.AgentExecutionPolicy.resultStatus("media_control", "Media pause verified."))
        assertEquals("dispatched_unverified", com.example.ai.AgentExecutionPolicy.resultStatus("media_control",
            "Media pause requested; playback not verified."))
    }

    @Test fun deferredToolSpeechRequiresFreshQuietBoundaryAndNeverReplaysStaleAudio() {
        val buffer = com.example.voice.DeferredToolPcmBuffer(640 * 3)
        val frame = ByteArray(640)
        val sent = mutableListOf<ByteArray>()
        fun offer(rms: Float, at: Long, epoch: Long = 1L) = buffer.offer(frame, frame.size, rms, at, epoch)
        fun drain(at: Long, epoch: Long = 1L) = buffer.drain(at, epoch) { sent.add(it); true }
        offer(400f, 100L)
        assertTrue(drain(120L))
        assertTrue(sent.isEmpty())
        repeat(10) { offer(10f, 200L + it * 20L) }
        repeat(5) { offer(400f, 400L + it * 20L) }
        assertTrue(drain(500L))
        assertEquals(3, sent.size)
        sent.clear()
        repeat(10) { offer(10f, 600L + it * 20L) }
        offer(400f, 800L)
        assertTrue(drain(4000L))
        assertTrue(sent.isEmpty())
        repeat(10) { offer(10f, 4100L + it * 20L) }
        offer(400f, 4300L)
        assertTrue(drain(4400L, 2L))
        assertTrue(sent.isEmpty())
    }

    @Test fun directLiveRouteMemoSkipsRepeatedClassificationButRechecksNewInput() {
        val memo = com.example.ai.LiveSearchProtocol.DirectRouteMemo()
        var checks = 0
        val decide: (String) -> Boolean = { command ->
            checks++
            command == "gold price today"
        }
        assertFalse(memo.shouldRoute("hello", false, decide))
        assertFalse(memo.shouldRoute("hello", false, decide))
        assertEquals(1, checks)
        assertFalse(memo.shouldRoute("hello", true, decide))
        assertEquals(2, checks)
        assertTrue(memo.shouldRoute("gold price today", true, decide))
        assertEquals(3, checks)
        assertFalse(memo.shouldRoute("hello", true, decide))
        assertEquals(4, checks)
        memo.clear()
        assertFalse(memo.shouldRoute("hello", true, decide))
        assertEquals(5, checks)
    }

    @Test fun regionalOrdinaryCommandsUseLocalRouteWithoutModelApproval() {
        val p = com.example.ai.DirectDeviceCommand
        assertEquals(p.parse("brightness up"), p.parse("brightness penchu"))
        assertEquals(p.parse("brightness 50"), p.parse("brightness 50 ki pettu"))
        assertEquals(p.parse("volume 30"), p.parse("volume 30 ki set chey"))
        assertEquals(p.parse("scroll down"), p.parse("scroll down chey"))
        assertEquals(p.parse("go back"), p.parse("back chey"))
        assertNull(p.parse("brightness 150 ki pettu"))
        assertNull(p.parse("brightness penchu vaddu"))
    }

    @Test fun policyCloseNeverRecapturesOrRetriesSpeech() {
        val p = com.example.ai.LiveSearchProtocol
        for (message in listOf("Live server closing (1008)", "Live session closed (1008)")) {
            assertTrue(p.policyClosed(message))
            assertFalse(p.canRecaptureAfterFailure(true, message))
            assertFalse(p.canRecaptureAfterFailure(false, message))
            assertFalse(com.example.ai.LiveRetryPolicy.mayRetry(message, 0, "a", "b"))
        }
        assertTrue(p.canRecaptureAfterFailure(true, "Live connection error"))
    }

    @Test fun exactShortPublicQueriesDoNotRelaxAmbiguousDeviceCommands() {
        val p = com.example.voice.AntiGhostWakePolicy
        for (query in listOf("weather", "news", "time", "date", "వాతావరణం", "వార్తలు", "సమయం")) {
            assertEquals("too_few_meaningful_words", p.rejectionReason(query))
            assertFalse(p.acceptsCommand(query))
            assertFalse(p.acceptsCapturedCommand(query, explicitIntent = false, nearFieldSeen = true))
            assertNull(p.confirmedSpeechRejectionReason(query))
        }
        assertNotNull(p.confirmedSpeechRejectionReason("yes boss"))
        assertNotNull(p.confirmedSpeechRejectionReason("no speech"))
        for (query in listOf("send", "call", "delete", "open", "boss", "noise"))
            assertNotNull(p.rejectionReason(query))
    }

    @Test fun emptyGoogleFeedHasOnlyOneSameProviderLanguageFallback() {
        val p = com.example.ai.WebResearchClient.Companion
        assertEquals(listOf("te-IN" to "IN:te", "en-IN" to "IN:en"), p.publicNewsEditions("తెలుగు వార్తలు"))
        assertEquals(listOf("en-IN" to "IN:en", "te-IN" to "IN:te"), p.publicNewsEditions("gold news"))
    }


    @Test fun confirmedLocalDispatchDoesNotRequireNetworkAfterRecognition() {
        val commands = com.example.ai.DirectDeviceCommand
        for (command in listOf("turn on flashlight", "open WhatsApp", "volume 30",
            "open WhatsApp then volume 30", "stop auto scroll", "go back")) {
            assertTrue(command, commands.connectionIndependentLocalCommand(command))
            assertTrue(command, commands.priorityLocalCommand(command))
        }
        for (command in listOf("send SMS to Ravi", "click \"Search\"", "play songs on youtube",
            "do not open WhatsApp", "what is the gold price", "like this reel")) {
            assertFalse(command, commands.connectionIndependentLocalCommand(command))
        }
        val policy = com.example.voice.HandsFreeWakePolicy
        assertTrue(policy.confirmedLocalDispatchAllowed(true, true, true, true, true, false))
        assertFalse(policy.confirmedLocalDispatchAllowed(false, true, true, true, true, false))
        assertFalse(policy.confirmedLocalDispatchAllowed(true, false, true, true, true, false))
        assertFalse(policy.confirmedLocalDispatchAllowed(true, true, false, true, true, false))
        assertFalse(policy.confirmedLocalDispatchAllowed(true, true, true, false, true, false))
        assertFalse(policy.confirmedLocalDispatchAllowed(true, true, true, true, false, false))
        assertFalse(policy.confirmedLocalDispatchAllowed(true, true, true, true, true, true))
    }

    @Test fun exactLocalLiveHandoffRequiresFinalCurrentUnattemptedCommand() {
        val p = com.example.ai.LiveSearchProtocol
        val command = "open WhatsApp then volume 30"
        assertTrue(p.canHandoffConfirmedInput(command, true, false, false, false, false, false,
            audioStarted = true, allowLateDeviceRoute = true))
        assertFalse(p.canHandoffConfirmedInput(command, false, false, false, false, false, false))
        assertFalse(p.canHandoffConfirmedInput(command, true, true, false, false, false, false))
        assertFalse(p.canHandoffConfirmedInput(command, true, false, false, true, false, false))
        assertFalse(p.canHandoffConfirmedInput(command, true, false, false, false, false, true))
        assertFalse(p.canHandoffConfirmedInput(command, true, false, false, false, true, false))
        assertFalse(p.pendingToolBlocksLocalCommand(command, true, true, false, false))
        assertTrue(p.pendingToolBlocksLocalCommand(command, true, true, true, false))
    }

}
