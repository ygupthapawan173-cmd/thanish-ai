package com.example

import com.example.ai.SmartActionPolicy
import org.junit.Assert.*
import org.junit.Test

class V105SmartActionTest {
    @Test fun universalCommandLateHandoffAndTeluguVariants() {
        val p = com.example.ai.DirectDeviceCommand
        val protocol = com.example.ai.LiveSearchProtocol
        for (cmd in listOf("కిందికి స్క్రోల్ చెయ్", "స్క్రోల్ పైకి చెయ్", "ఆటో స్క్రోలింగ్ స్టార్ట్ చెయ్",
            "స్క్రోలింగ్ ఆపేయ్", "ఇన్స్టాగ్రామ్ ఓపెన్ చెయ్", "యూట్యూబ్ ఓపెన్ చెయ్", "ఫ్లాష్ లైట్ ఆన్ చెయ్")) {
            assertTrue(cmd, p.priorityLiveHandoff(cmd))
            assertTrue(cmd, protocol.canHandoffConfirmedInput(cmd, true, false, false, false, false, false,
                audioStarted = true, allowLateDeviceRoute = true))
            assertFalse(cmd, protocol.canHandoffConfirmedInput(cmd, true, false, false, false, false, true,
                audioStarted = true, allowLateDeviceRoute = true))
        }
        assertEquals(p.parse("scroll down"), p.parse("కిందికి స్క్రోల్ చెయ్"))
        assertEquals(p.parse("stop auto scroll"), p.parse("స్క్రోలింగ్ ఆపేయ్"))
        assertFalse(p.priorityLiveHandoff("don't scroll down"))
        assertFalse(p.priorityLiveHandoff("send SMS to Ravi"))
    }

    @Test fun instantLocalCommandsRemainExactAndRespectSecureLock() {
        val p = com.example.ai.DirectDeviceCommand
        for (cmd in listOf("turn on flashlight", "ఫ్లాష్ లైట్ ఆన్ చేయి", "టార్చ్ వేయి", "open YouTube", "యూట్యూబ్ ఓపెన్ చేయి", "వాట్సాప్ ఓపెన్ చేయి", "close current app", "stop auto scrolling")) {
            assertTrue(cmd, p.priorityLocalCommand(cmd))
        }
        assertEquals(p.parse("open youtube"), p.parse("యూట్యూబ్ ఓపెన్ చేయి"))
        assertEquals(p.parse("open whatsapp"), p.parse("వాట్సాప్ ఓపెన్ చేయి"))
        assertEquals(p.parse("turn on flashlight"), p.lockedHardwareAction("ఫ్లాష్ లైట్ ఆన్ చేయి"))
        assertNull(p.lockedHardwareAction("open WhatsApp"))
        assertNull(p.lockedHardwareAction("close current app"))
        assertNull(p.lockedHardwareAction("auto scroll"))
        assertFalse(p.priorityLocalCommand("do not open youtube"))
        assertFalse(p.priorityLocalCommand("how to turn on flashlight"))
        assertTrue(com.example.ai.SmartAiTaskRouter.requiresPriorityLocalRoute("stop auto scrolling"))
        assertTrue(com.example.ai.SmartAiTaskRouter.requiresPriorityLocalRoute("వాట్సాప్ ఓపెన్ చేయి"))
        assertEquals("stop", com.example.ai.LocalCommandRouter.arguments(requireNotNull(p.parse("stop auto scrolling"))).optString("action"))
        assertFalse(com.example.voice.HandsFreeWakePolicy.localActionAllowed(false, true, false))
    }
    @Test fun universalFeedCommandsAreExactAndDoNotClaimContentChanges() {
        val p = com.example.ai.DirectDeviceCommand
        assertEquals(com.example.ai.DirectDeviceCommand.Action("social_feed_control", "next"), p.parse("next reel"))
        assertEquals(com.example.ai.DirectDeviceCommand.Action("social_feed_control", "start"), p.parse("auto scroll"))
        assertEquals(com.example.ai.DirectDeviceCommand.Action("social_feed_control", "stop"), p.parse("ఆటో స్క్రోల్ ఆపు"))
        assertEquals(com.example.ai.DirectDeviceCommand.Action("social_feed_control", "like"), p.parse("like this reel"))
        assertNull(p.parse("how to auto scroll"))
        assertNull(p.parse("do not like this reel"))
        assertNull(p.lockedHardwareAction("next reel"))
        assertEquals("dispatched_unverified", com.example.ai.AgentExecutionPolicy.resultStatus("social_feed_control", "Feed swipe completed; content change not verified."))
        assertEquals("blocked", com.example.ai.AgentExecutionPolicy.resultStatus("social_feed_control", "Feed action blocked: context changed."))
    }
    @Test fun hostedGatewayRetainsFixedFreeTextSlot() {
        val key = "a".repeat(32)
        assertEquals("https://api.llmgateway.io/v1", com.example.data.OmegaSettings.LLM_GATEWAY_BASE)
        assertFalse(com.example.data.OmegaSettings.validGatewayKey(""))
        assertFalse(com.example.data.OmegaSettings.validGatewayKey("invalid key with spaces"))
        assertFalse(com.example.data.OmegaSettings.validGatewayKey("a".repeat(513)))
        assertTrue(com.example.data.OmegaSettings.validGatewayKey(key))
        assertFalse(com.example.data.OmegaSettings(llmGatewayKey = key).llmGatewayConfigured())
        assertTrue(com.example.data.OmegaSettings(llmGatewayKey = key, llmGatewayEnabled = true).llmGatewayConfigured())
    }

    @Test fun explicitPublicSearchRoutesWithoutDeviceCommand() {
        val router = com.example.ai.SmartAiTaskRouter
        assertEquals("Android release history", router.explicitPublicSearchQuery("Jarvis, search online for Android release history"))
        assertEquals("Android releases", router.explicitPublicSearchQuery("online lo search chey Android releases"))
        assertEquals("Android releases", router.explicitPublicSearchQuery("Android releases online lo search chey"))
        assertEquals("భారత చరిత్ర", router.explicitPublicSearchQuery("భారత చరిత్ర ఆన్లైన్లో సెర్చ్ చేయి"))
        assertEquals("examples of sorting", router.explicitPublicSearchQuery("search the web for examples of sorting"))
        assertEquals("how to cook rice", router.cleanPublicSearchQuery("search online for how to cook rice"))
        assertNull(router.explicitPublicSearchQuery("don't search online for Android"))
        assertNull(router.explicitPublicSearchQuery("open Google Chrome"))
        assertNull(router.explicitPublicSearchQuery("pay Ravi"))
        assertNull(router.explicitPublicSearchQuery("send WhatsApp message to Ravi: Hello"))
    }

    @Test fun handsFreeLocalActionsRemainBoundToExplicitIntent() {
        val parser = com.example.ai.DirectDeviceCommand
        val action = com.example.ai.DirectDeviceCommand.Action("send_sms",
            com.example.ai.DirectDeviceCommand.Sms("Ravi", "Hello!"))
        assertEquals(action, parser.parse("send SMS to Ravi: Hello!"))
        assertEquals(action, parser.parse("Ravi ki sms pampu: Hello!"))
        assertNull(parser.parse("send SMS to him: Hello!"))
        assertNull(parser.parse("do not send SMS to Ravi: Hello!"))
        assertNull(parser.parse("how to send SMS to Ravi: Hello!"))
        assertEquals(com.example.ai.DirectDeviceCommand.Action("set_alarm",
            com.example.ai.DirectDeviceCommand.Alarm(7, 30)), parser.parse("set alarm at 07:30"))
        assertEquals(com.example.ai.DirectDeviceCommand.Action("set_alarm",
            com.example.ai.DirectDeviceCommand.Alarm(19, 0)), parser.parse("set alarm for 7 pm"))
        assertNull(parser.parse("set alarm at 7"))
        assertNull(parser.parse("set alarm at 25:30"))
        assertTrue(SmartActionPolicy.autoApproveResolvedCommunication("dial_contact", "9876543210", "", false))
        assertTrue(SmartActionPolicy.autoApproveResolvedCommunication("send_sms", "9876543210", "Hello!", false))
        assertFalse(SmartActionPolicy.autoApproveResolvedCommunication("send_sms", "Ravi", "Hello!", false))
        assertFalse(SmartActionPolicy.autoApproveResolvedCommunication("whatsapp_draft", "9876543210", "Hello!", false))
        assertFalse(SmartActionPolicy.autoApproveResolvedCommunication("payment", "9876543210", "Hello!", true))
        assertFalse(com.example.ai.AgentExecutionPolicy.modelProposalAllowed("send SMS to Ravi: Hello!", "send_sms"))
        val policy = com.example.ai.AgentExecutionPolicy
        assertEquals("dispatched_unverified", policy.resultStatus("send_sms", "SMS send requested; delivery not verified."))
        assertEquals("dispatched_unverified", policy.resultStatus("set_timer", "Timer requested for 60 seconds; system state not verified."))
        assertEquals("pending_confirmation", policy.resultStatus("set_timer", "Timer opened for 60 seconds."))
    }

    @Test fun publicVoiceSearchSeparatesPoliteRequestsFromPrivateCredentials() {
        val router = com.example.ai.SmartAiTaskRouter
        assertEquals("బంగారం ధర", router.explicitPublicSearchQuery("నాకు బంగారం ధర సెర్చ్ చేసి చెప్పు"))
        assertEquals("వార్తలు", router.explicitPublicSearchQuery("మాకు వార్తలు సెర్చ్ చేసి చెప్పు"))
        assertFalse(router.safeAutomaticVoiceSearch("నా ఫోన్"))
        assertFalse(router.safeAutomaticVoiceSearch("ఓటీపీ 123456"))
        assertFalse(router.safeAutomaticVoiceSearch("పాస్‌వర్డ్ example"))
        assertFalse(com.example.security.DiagnosticRedaction.clean("OTP 123456").contains("123456"))
        assertFalse(com.example.security.DiagnosticRedaction.clean("పాస్‌వర్డ్ example").contains("example"))
    }

    @Test fun extendedTeluguNavigationCommands() {
        val p = com.example.ai.DirectDeviceCommand
        assertEquals(p.parse("open camera"), p.parse("camera open chey"))
        assertEquals(p.parse("open gallery"), p.parse("గ్యాలరీ తెరువు"))
        assertEquals(p.parse("scroll up"), p.parse("పైకి స్క్రోల్ చేయి"))
        assertEquals(p.parse("scroll down"), p.parse("కిందికి స్క్రోల్ చేయి"))
        assertEquals(p.parse("go back"), p.parse("back ki vellu"))
        assertNull(p.parse("కెమెరా ఓపెన్ చేయకు"))
    }

    @Test fun regionalCommandParity() {
        val p = com.example.ai.DirectDeviceCommand
        assertEquals(p.parse("play Telugu songs on YouTube"),
            p.parse("Telugu songs youtube lo play chey"))
        assertEquals(p.parse("open WhatsApp 2"),
            p.parse("WhatsApp 2 open chey"))
        assertEquals(p.parse("WhatsApp video call Ravi"),
            p.parse("Ravi ki whatsapp video call chey"))
        // Explicit send is equivalent across languages; a draft is deliberately different.
        assertEquals(p.parse("send WhatsApp message to Ravi: Hello"),
            p.parse("Ravi ki whatsapp message pampu: Hello"))
        assertEquals(p.parse("WhatsApp message to Ravi: Hello"),
            p.parse("type WhatsApp message to Ravi: Hello"))
        assertNotEquals(p.parse("WhatsApp message to Ravi: Hello"),
            p.parse("Ravi ki whatsapp message pampu: Hello"))
        assertNull(p.parse("do not open WhatsApp 2"))
        assertEquals("failed",
            com.example.ai.AgentExecutionPolicy.resultStatus(
                "navigate_device", "Failed back."))
    }

    @Test fun hardwareOutcomesAndExplicitChains() {
        val policy = com.example.ai.AgentExecutionPolicy
        assertEquals("verified", policy.resultStatus("toggle_flashlight", "Flashlight turned OFF."))
        assertEquals("failed", policy.resultStatus("toggle_flashlight", "No rear flashlight found."))
        assertEquals("unverified", policy.resultStatus("toggle_flashlight", "Flashlight requested; hardware confirmation unavailable."))
        assertEquals("pending_confirmation", policy.resultStatus("dial_contact", "Dialer opened for confirmation."))
        val parser = com.example.ai.DirectDeviceCommand
        assertEquals(2, parser.parsePlan("flashlight on then volume 30")?.size)
        assertNull(parser.parsePlan("flashlight on then call boss"))
        assertNull(parser.parsePlan("flashlight on then volume 101"))
    }
    @Test fun extendedEliteCamIntentParity() {
        val p = com.example.ai.DirectDeviceCommand
        assertEquals(com.example.ai.DirectDeviceCommand.Action("set_brightness",50),p.parse("brightness half"))
        assertEquals(com.example.ai.DirectDeviceCommand.Action("adjust_brightness","down"),p.parse("brightness kam karo"))
        assertEquals(com.example.ai.DirectDeviceCommand.Action("set_media_volume",75),p.parse("volume seventy five"))
        assertEquals(com.example.ai.DirectDeviceCommand.Action("media_control","pause"),p.parse("pause music"))
        assertEquals(com.example.ai.DirectDeviceCommand.Action("media_control","next"),p.parse("next song"))
        assertEquals(com.example.ai.DirectDeviceCommand.Action("youtube_fullscreen"),p.parse("make it full screen"))
        assertEquals(com.example.ai.DirectDeviceCommand.Action("youtube_play","Telugu songs"),p.parse("play Telugu songs on YouTube"))
        assertEquals(com.example.ai.DirectDeviceCommand.Action("browser_search","Android 16"),p.parse("search Chrome for Android 16"))
        assertEquals(com.example.ai.DirectDeviceCommand.Action("open_website",listOf("https://wikipedia.org","https://google.com")),p.parse("open wikipedia.org and google.com"))
        assertEquals(com.example.ai.DirectDeviceCommand.Action("go_background"),p.parse("go to background"))
        assertEquals(com.example.ai.DirectDeviceCommand.Action("dial_contact","Ravi"),p.parse("call Ravi"))
        assertEquals(com.example.ai.DirectDeviceCommand.Action("dial_contact","Ravi"),p.parse("make a phone call to Ravi"))
        assertEquals(com.example.ai.DirectDeviceCommand.Action("youtube_play","Telugu songs"),p.parse("open YouTube and play Telugu songs"))
        assertEquals(com.example.ai.DirectDeviceCommand.Action("go_background"),p.parse("background ki vellu"))
        assertEquals(com.example.ai.DirectDeviceCommand.Action("whatsapp_call",com.example.ai.DirectDeviceCommand.WhatsAppCall("Ravi",false)),p.parse("WhatsApp call Ravi"))
        assertNull(p.parse("call him"))
        assertEquals(com.example.ai.DirectDeviceCommand.Action("whatsapp_draft",com.example.ai.DirectDeviceCommand.Draft("Ravi","Hello", typingOnly = true)),p.parse("WhatsApp message to Ravi: Hello"))
        assertEquals(com.example.ai.DirectDeviceCommand.Action("whatsapp_draft",com.example.ai.DirectDeviceCommand.Draft("Ravi","Hello", explicitSend = true)),p.parse("send WhatsApp message to Ravi: Hello"))
        assertEquals(com.example.ai.DirectDeviceCommand.Action("whatsapp_call",com.example.ai.DirectDeviceCommand.WhatsAppCall("Ravi",true)),p.parse("WhatsApp video call Ravi"))
        assertEquals(true,p.confirmation("అవును"))
        assertEquals(false,p.confirmation("వద్దు"))
        assertFalse(com.example.ai.LiveSearchProtocol.safeDevicePlan("call Ravi","call Ravi"))
        assertFalse(com.example.ai.LiveSearchProtocol.safeDevicePlan("WhatsApp video call Ravi","WhatsApp video call Ravi"))
        assertTrue(com.example.ai.LiveSearchProtocol.safeDevicePlan("brightness 50","brightness half"))
        assertNull(p.parse("do not call Ravi"))
        assertNull(p.parse("brightness 101"))
        assertNull(p.parse("open javascript:alert(1)"))
    }

    @Test fun remainingEliteCamCommandRoutes() {
        val p = com.example.ai.DirectDeviceCommand
        assertEquals(com.example.ai.DirectDeviceCommand.Action("youtube_subscribe"),p.parse("subscribe to this channel"))
        assertEquals(com.example.ai.DirectDeviceCommand.Action("youtube_first_result"),p.parse("play first video"))
        assertEquals(com.example.ai.DirectDeviceCommand.Action("scroll_screen","left"),p.parse("scroll left"))
        assertEquals(com.example.ai.DirectDeviceCommand.Action("open_app_instance",com.example.ai.DirectDeviceCommand.AppInstance("whatsapp",2)),p.parse("open WhatsApp 2"))
        assertEquals(com.example.ai.DirectDeviceCommand.Action("whatsapp_delete",com.example.ai.DirectDeviceCommand.DeleteMessage("ravi",true)),p.parse("delete last WhatsApp message for everyone to Ravi"))
        assertEquals(com.example.ai.DirectDeviceCommand.Action("whatsapp_delete",com.example.ai.DirectDeviceCommand.DeleteMessage("",false)),p.parse("delete last WhatsApp message for me"))
        assertEquals(true,p.confirmation("please send"))
        assertEquals(false,p.confirmation("mat karo"))
        assertFalse(com.example.ai.LiveSearchProtocol.safeDevicePlan("delete last WhatsApp message","delete last WhatsApp message"))
        assertNull(p.parse("do not subscribe"))
        val apps = listOf(SmartActionPolicy.App("Google Pay","com.google.android.apps.nbu.paisa.user"),SmartActionPolicy.App("Instagram","com.instagram.android"))
        assertEquals("com.google.android.apps.nbu.paisa.user",SmartActionPolicy.matchApp("pay",apps).single().packageId)
        assertEquals("com.instagram.android",SmartActionPolicy.matchApp("instgram",apps).single().packageId)
    }

    @Test fun eliteCamDirectCommandsAndTeluguAppNames() {
        val p = com.example.ai.DirectDeviceCommand
        assertEquals(p.parse("open instagram"), p.parse("జార్విస్ ఇంస్టాగ్రామ్ ఓపెన్ చేయి"))
        assertEquals(p.parse("open youtube"), p.parse("Jarvis, యూట్యూబ్ ఓపెన్ చెయ్"))
        assertEquals(p.parse("flashlight on"), p.parse("జార్విస్ ఫ్లాష్‌లైట్ ఆన్ చేయి"))
        assertEquals(p.parse("flashlight on"), p.parse("batti chalu karo"))
        assertEquals(p.parse("flashlight off"), p.parse("torch band karo"))
        assertNull(p.parse("instagram ఓపెన్ చేయకు"))
        assertNull(p.parse("open door"))
        val apps = listOf(SmartActionPolicy.App("Instagram", "com.instagram.android"),
            SmartActionPolicy.App("Other", "example.other"))
        assertEquals("com.instagram.android", SmartActionPolicy.matchApp("insta", apps).single().packageId)
        assertEquals("com.instagram.android", SmartActionPolicy.matchApp("ఇంస్టాగ్రామ్", apps).single().packageId)
    }

    @Test fun nativeDeviceToolRequiresMatchingExplicitTranscript() {
        val protocol = com.example.ai.LiveSearchProtocol
        assertTrue(protocol.safeDevicePlan("flashlight on", "turn on flashlight"))
        assertTrue(protocol.safeDevicePlan("set volume to half", "volume 50"))
        assertTrue(protocol.safeDevicePlan("సౌండ్ సగం చేయి", "volume 50"))
        assertTrue(protocol.safeDevicePlan("flashlight on ఆ తర్వాత volume 30", "flashlight on then volume 30"))
        assertFalse(protocol.safeDevicePlan("flashlight on ఆ తర్వాత call boss", "flashlight on"))
        assertTrue(protocol.safeDevicePlan("turn flashlight on", "flashlight on"))
        assertTrue(protocol.safeDevicePlan("can you turn on the flash lite?", "flashlight on"))
        assertTrue(protocol.safeDevicePlan("torch jalao", "flashlight on"))
        assertTrue(protocol.safeDevicePlan("టార్చ్ వేయి", "flashlight on"))
        assertTrue(protocol.safeDevicePlan("టార్చ్ ఆపేయ్", "flashlight off"))
        assertTrue(protocol.safeDevicePlan("ఫ్లాష్‌లైట్ ఆన్ చేసేయ్", "flashlight on"))
        assertTrue(protocol.safeDevicePlan("సౌండ్ కొంచెం పెంచు", "volume up"))
        assertTrue(protocol.safeDevicePlan("సౌండ్ సగం పెట్టు", "volume 50"))
        assertTrue(protocol.safeDevicePlan("youtube ఓపెన్ చెయ్యి", "open youtube"))
        assertFalse(protocol.safeDevicePlan("how to turn on flashlight", "flashlight on"))
        assertFalse(protocol.safeDevicePlan("don't turn on flashlight", "flashlight on"))
        assertFalse(protocol.safeDevicePlan("if dark turn on torch", "flashlight on"))
        assertFalse(protocol.safeDevicePlan("torch on or off", "flashlight on"))
        assertFalse(protocol.safeDevicePlan("టార్చ్ వేయి", "flashlight off"))
        assertFalse(protocol.safeDevicePlan("flashlight off", "flashlight on"))
        assertFalse(protocol.safeDevicePlan("what is the flashlight", "flashlight on"))
        assertTrue(protocol.safeDevicePlan("open Camera", "open Camera"))
        assertFalse(protocol.safeDevicePlan("open Camera", "open WhatsApp"))
        assertTrue(protocol.safeDevicePlan("set timer 5 minutes", "timer 300 seconds"))
        assertFalse(protocol.safeDevicePlan("flashlight on then open Camera", "flashlight on then open Camera"))
        assertFalse(protocol.safeDevicePlan("call boss", "call boss"))
        assertTrue(protocol.safeDevicePlan("వాల్యూమ్ పెంచు", "volume up"))
        assertTrue(protocol.safeDevicePlan("వాల్యూమ్ 30 శాతం చేయి", "volume 30"))
        assertTrue(protocol.safeDevicePlan("బ్యాటరీ ఎంత ఉంది", "battery level"))
        assertFalse(protocol.safeDevicePlan("వాల్యూమ్ 101 శాతం చేయి", "volume 100"))
        assertFalse(protocol.safeDevicePlan("flashlight on then volume 30", "volume 30"))
        val result = com.example.ai.LocalRouteResult("confirmed", "toggle_flashlight", verified = true)
        val call = com.example.ai.LiveSearchProtocol.Call("device1", protocol.DEVICE_NAME, "flashlight on")
        val response = protocol.deviceResponse(call, result, "error")
            .getJSONObject("toolResponse").getJSONArray("functionResponses").getJSONObject(0)
        assertEquals("device1", response.getString("id"))
        val dispatched = protocol.deviceResponse(call, com.example.ai.LocalRouteResult("Timer opened", "set_timer", status = "pending_confirmation"), "")
            .getJSONObject("toolResponse").getJSONArray("functionResponses").getJSONObject(0).getJSONObject("response")
        assertEquals("pending_confirmation", dispatched.getString("status"))
        assertFalse(dispatched.getBoolean("verified"))
        assertTrue(response.getJSONObject("response").getBoolean("verified"))
        assertFalse(protocol.deviceResponse(call, null, "blocked")
            .getJSONObject("toolResponse").getJSONArray("functionResponses").getJSONObject(0)
            .getJSONObject("response").getBoolean("verified"))
    }
    @Test fun validPlanAndUnsafePlan() {
        assertEquals(2, SmartActionPolicy.parse("ACTION_V1|open_app|YouTube\nACTION_V1|adjust_media_volume|up")?.size)
        assertNull(SmartActionPolicy.parse("ACTION_V1|open_app|YouTube\nACTION_V1|make_phone_call|12345"))
        assertNull(SmartActionPolicy.parse("ACTION_V1|set_media_volume|101"))
        assertNull(SmartActionPolicy.parse("ACTION_V1|dial_contact|*123#"))
    }
    @Test fun ambiguousAppsAreNotSelectedSilently() {
        val apps = listOf(SmartActionPolicy.App("WhatsApp", "com.whatsapp"), SmartActionPolicy.App("WhatsApp Business", "com.whatsapp.w4b"))
        assertEquals("com.whatsapp", SmartActionPolicy.matchApp("Whats App", apps).single().packageId)
        assertEquals(2, SmartActionPolicy.matchApp("whats", apps).size)
        assertTrue(SmartActionPolicy.matchApp("unknown", apps).isEmpty())
    }
    @Test fun clearNegationAndProtocolRequestsAreBlocked() {
        assertFalse(SmartActionPolicy.permits("Do not open Camera"))
        assertFalse(SmartActionPolicy.permits("ACTION_V1|open_app|Camera"))
        assertTrue(SmartActionPolicy.permits("YouTube pettu"))
    }
    @Test fun guardedChainsRequireVerifiedOutcomes() {
        val policy = com.example.ai.AgentExecutionPolicy
        assertTrue(policy.routineMayContinue("verified"))
        assertFalse(policy.routineMayContinue("dispatched_unverified"))
        assertFalse(policy.routineMayContinue("pending_confirmation"))
        assertTrue(policy.isScreenMutation("open_app"))
        assertEquals("verified", policy.resultStatus("open_app", "App foreground verified: Camera."))
        assertEquals("dispatched_unverified", policy.resultStatus("open_app", "App launch requested: Camera; foreground not verified."))
    }

    @Test fun privatePriorityClassificationNeverIncludesSecretText() {
        val kind = com.example.control.PrivatePriorityAlert.classify("Verification", "OTP 123456")
        assertEquals(com.example.control.PrivatePriorityAlert.VERIFICATION, kind)
        assertFalse(kind!!.message(false).contains("123456"))
        assertEquals(com.example.control.PrivatePriorityAlert.FINANCIAL,
            com.example.control.PrivatePriorityAlert.classify("Bank", "Account debited"))
    }

    @Test fun modelActionsRequireEligibleCurrentRequestAndKnownTool() {
        val p = com.example.ai.AgentExecutionPolicy
        assertTrue(p.modelProposalAllowed("Open camera", "open_app"))
        assertFalse(p.modelProposalAllowed("", "open_app"))
        assertFalse(p.modelProposalAllowed("Do not open camera", "open_app"))
        assertFalse(p.modelProposalAllowed("Open camera", "arbitrary_tool"))
        assertFalse(p.modelProposalAllowed("Call someone", "make_phone_call"))
    }

    @Test fun nativeSpeechFormatterDoesNotSpeakUrlsAndStaysBounded() {
        val text = com.example.ai.formatForSpeech("Headline. [1] https://example.com/news Next sentence.", 20)
        assertFalse(text.contains("https://"))
        assertFalse(text.contains("[1]"))
        assertTrue(text.length <= 20)
        assertEquals("Headline.", text)
        assertEquals("…", com.example.ai.formatForSpeech("abcdef", 1))
    }

    @Test fun boundedApprovedChainsRejectUnboundFieldsAndDangerousActions() {
        val p = com.example.ai.AgentExecutionPolicy
        val safe = """[{"tool":"open_app","args":{"app_name":"com.example.notes"}},{"tool":"type_screen_text","args":{"target_package":"com.example.notes","target_label":"Note","text":"hello"}}]"""
        assertEquals(2, p.parseApprovedChain(safe)?.size)
        assertNull(p.parseApprovedChain(safe.replace("\"target_package\":\"com.example.notes\"", "\"target_package\":\"com.example.other\"")))
        assertNull(p.parseApprovedChain(safe.replace("type_screen_text", "tap_screen_coordinates")))
        assertNull(p.parseApprovedChain("[]"))
        assertTrue(p.isScreenMutation("execute_approved_chain"))
        assertEquals("verified", p.resultStatus("type_screen_text", "Typed text; field value verified."))
    }

    @Test fun remainingEliteCamParityCommandsParse() {
        val p = com.example.ai.DirectDeviceCommand
        assertEquals(com.example.ai.DirectDeviceCommand.Action("media_control", "stop"), p.parse("stop music"))
        assertEquals(com.example.ai.DirectDeviceCommand.Action("media_control", "stop"), p.parse("stop video"))
        assertEquals(com.example.ai.DirectDeviceCommand.Action("scroll_screen", "down:large"), p.parse("scroll down full page"))
        assertEquals(com.example.ai.DirectDeviceCommand.Action("scroll_screen", "up:small"), p.parse("scroll up a little"))
        assertEquals(com.example.ai.DirectDeviceCommand.Action("scroll_screen", "down:medium"), p.parse("scroll down medium"))
        assertEquals(com.example.ai.DirectDeviceCommand.Action("youtube_like"), p.parse("like this video"))
        assertEquals(com.example.ai.DirectDeviceCommand.Action("youtube_skip_ad"), p.parse("skip the ad"))
        assertEquals(com.example.ai.DirectDeviceCommand.Action("youtube_open_channel"), p.parse("open channel"))
        assertEquals(com.example.ai.DirectDeviceCommand.Action("inspect_screen"), p.parse("what's on my screen"))
        assertEquals(com.example.ai.DirectDeviceCommand.Action("inspect_screen"), p.parse("నా స్క్రీన్లో ఏమి ఉంది"))
        assertEquals(com.example.ai.DirectDeviceCommand.Action("whatsapp_call",
            com.example.ai.DirectDeviceCommand.WhatsAppCall("Ravi", false, 2)),
            p.parse("whatsapp 2 voice call Ravi"))
        assertEquals(com.example.ai.DirectDeviceCommand.Action("whatsapp_call",
            com.example.ai.DirectDeviceCommand.WhatsAppCall("Ravi", true, 2)),
            p.parse("video call Ravi on whatsapp 2"))
        assertNull(p.parse("do not skip ad"))
        assertNull(p.parse("skip ads later"))
    }

    @Test fun eliteCamResultStatusesMapToOriginalNames() {
        val p = com.example.ai.AgentExecutionPolicy
        assertEquals("dispatched_unverified", p.resultStatus("task_completed", "SILENT EXECUTION: Do NOT speak or play audio. Task completed silently."))
        assertEquals("dispatched_unverified", p.resultStatus("task_completed", "Task marked complete: Opened WhatsApp."))
        assertEquals("failed", p.resultStatus("task_completed", "Invalid completion summary."))
        assertEquals("verified", p.resultStatus("inspect_screen", "Screen inspected successfully. App: com.whatsapp."))
        assertEquals("unverified", p.resultStatus("inspect_screen", "Screen context unavailable: Screen is blank or inaccessible."))
        assertEquals("verified", p.resultStatus("set_volume", "Media volume set to 50%."))
        assertEquals("verified", p.resultStatus("set_brightness", "Screen brightness set to 40%."))
        assertEquals("dispatched_unverified", p.resultStatus("search_and_play_youtube", "YouTube playback requested for song; player state not verified."))
        assertTrue(p.isScreenMutation("send_whatsapp_message"))
        assertTrue(p.isScreenMutation("search_youtube"))
        assertFalse(p.isScreenMutation("task_completed"))
    }


    @Test fun universalCommandNormalizationAndFeedControls() {
        val p = com.example.ai.DirectDeviceCommand
        val examples = mapOf(
            "open my WhatsApp" to p.parse("open WhatsApp"),
            "WhatsApp ni open chey" to p.parse("open WhatsApp"),
            "వాట్సాప్ ని ఓపెన్ చెయ్" to p.parse("open WhatsApp"),
            "హోమ్‌కి వెళ్ళు" to p.parse("go home"),
            "హోమ్ స్క్రీన్ కి వెళ్ళు" to p.parse("go home"),
            "resume auto scroll" to com.example.ai.DirectDeviceCommand.Action("social_feed_control", "resume"),
            "auto scroll faster" to com.example.ai.DirectDeviceCommand.Action("social_feed_control", "faster"),
            "auto scroll slower" to com.example.ai.DirectDeviceCommand.Action("social_feed_control", "slower"),
            "ఆటో స్క్రోల్ స్పీడ్ పెంచు" to com.example.ai.DirectDeviceCommand.Action("social_feed_control", "faster"),
            "ఆటో స్క్రోలింగ్ ఆపు" to com.example.ai.DirectDeviceCommand.Action("social_feed_control", "stop")
        )
        examples.forEach { (command, expected) ->
            assertNotNull(command, expected)
            assertEquals(command, expected, p.parse(command))
            assertTrue(command, p.priorityLocalCommand(command))
        }
        assertTrue(p.priorityLocalCommand("బ్రైట్‌నెస్ తగ్గించు"))
        assertNull(p.parse("don't open my WhatsApp"))
        assertNull(p.parse("వాట్సాప్ ని ఓపెన్ చేయకు"))
        assertNull(p.parse("open door"))
        assertNull(p.parse("do not resume auto scroll"))
        val status = com.example.ai.AgentExecutionPolicy
        assertEquals("verified", status.resultStatus("social_feed_control", "Auto scroll interval set to 8 seconds."))
        assertEquals("verified", status.resultStatus("social_feed_control", "Auto scroll already running."))
        assertEquals("unverified", status.resultStatus("social_feed_control", "Auto scroll interval set to 0 seconds."))
        assertEquals("blocked", status.resultStatus("social_feed_control", "Feed action blocked: start auto scroll in this app first."))
        assertEquals("dispatched_unverified", status.resultStatus("social_feed_control", "Auto scroll started; continues until stopped or the active app changes."))
    }


    @Test fun universalDirectScreenAndChainRouting() {
        val p = com.example.ai.DirectDeviceCommand
        assertEquals(com.example.ai.DirectDeviceCommand.Action("click_ui_element", "Search"),
            p.parse("click \"Search\""))
        assertEquals(com.example.ai.DirectDeviceCommand.Action("type_text", "Hello Boss"),
            p.parse("type \"Hello Boss\""))
        assertNull(p.parse("click \"Pay\""))
        assertNull(p.parse("do not click \"Search\""))
        assertNull(p.parse("type \"Hello\" and submit"))
        val chain = requireNotNull(p.parsePlan("open WhatsApp then volume 30"))
        assertEquals(listOf("open_app", "set_media_volume"), chain.map { it.tool })
        assertTrue(p.priorityLocalCommand("open WhatsApp then volume 30"))
        assertNull(p.parsePlan("open WhatsApp then call Ravi"))
        assertTrue(com.example.ai.SmartAiTaskRouter.requiresPriorityLocalRoute("click \"Search\""))
        assertEquals("blocked", com.example.ai.AgentExecutionPolicy.resultStatus("open_app", "App launch authorization expired."))
    }


    @Test fun eliteCamRegionalCommandParityWithoutSubstringExecution() {
        val p = com.example.ai.DirectDeviceCommand
        val equivalents = mapOf(
            "YouTube start" to "open YouTube",
            "వాట్సాప్ చేయ్" to "open WhatsApp",
            "Instagram theruvu" to "open Instagram",
            "టార్చ్ చెయ్" to "turn on flashlight",
            "టార్చ్ బంద్" to "turn off flashlight",
            "వాల్యూం పెంచు" to "volume up",
            "వెలుతురు తగ్గించు" to "brightness down",
            "బ్యాటరీ స్టేటస్" to "battery",
            "back vellu" to "go back",
            "home ki po" to "go home",
            "recents open" to "recent apps",
            "notifications open" to "open notifications",
            "wifi open chey" to "open wifi settings"
        )
        equivalents.forEach { (regional, canonical) ->
            val expected = p.parse(canonical)
            assertNotNull(canonical, expected)
            assertEquals(regional, expected, p.parse(regional))
            assertTrue(regional, p.priorityLocalCommand(regional))
        }
        val mixed = "open WhatsApp then volume 30"
        assertTrue(p.priorityLiveHandoff(mixed))
        assertFalse(com.example.ai.LiveSearchProtocol.safeDevicePlan(mixed, mixed))
        assertTrue(com.example.ai.LiveSearchProtocol.canHandoffConfirmedInput(mixed,
            true, false, false, false, false, false, audioStarted = true, allowLateDeviceRoute = true))
        assertFalse(com.example.ai.LiveSearchProtocol.canHandoffConfirmedInput(mixed,
            true, false, false, false, false, true, audioStarted = true, allowLateDeviceRoute = true))
        assertNull(p.parse("do not start YouTube"))
        assertNull(p.parse("YouTube గురించి చెప్పు"))
        assertNull(p.parse("start something"))
        assertNull(p.lockedHardwareAction("YouTube start"))
    }


    @Test fun eliteCamDirectDispatchCoverageAndAuthorization() {
        val p = com.example.ai.DirectDeviceCommand
        assertTrue(p.priorityLocalCommand("set timer for 5 minutes"))
        assertTrue(p.priorityLocalCommand("play songs on youtube"))
        assertTrue(p.foregroundDirectScreenCommand("click \"Search\""))
        assertTrue(p.foregroundDirectScreenCommand("type \"Hello Boss\""))
        assertTrue(p.priorityLiveHandoff("click \"Search\""))
        assertFalse(p.priorityLocalCommand("click \"Search\""))
        assertFalse(p.foregroundDirectScreenCommand("click \"Pay\""))
        assertFalse(p.priorityLiveHandoff("send SMS to Ravi"))
        assertNull(p.lockedHardwareAction("open WhatsApp"))
        assertFalse(com.example.ai.LocalCommandRouter.sequenceAuthorized(1L, 2L, true))
        assertTrue(com.example.ai.LocalCommandRouter.sequenceAuthorized(1L, 1L, true))
        assertFalse(com.example.ai.LocalCommandRouter.sequenceAuthorized(1L, 1L, false))
        val status = com.example.ai.AgentExecutionPolicy
        assertEquals("blocked", status.resultStatus("open_app", "Accessibility Automation Service is OFF or reconnecting."))
        assertEquals("blocked", status.resultStatus("open_app", "Device action authorization expired."))
        assertEquals("dispatched_unverified", status.resultStatus("open_app", "App launch requested: WhatsApp; foreground not verified."))
    }


    @Test fun ordinaryDeviceCommandsUseOnePriorityPolicy() {
        val p = com.example.ai.DirectDeviceCommand
        val commands = listOf("turn on flashlight", "టార్చ్ ఆన్ చేయ్", "వాట్సాప్ ఓపెన్ చేయ్",
            "wifi status", "screen refresh rate", "do not disturb status",
            "open WiFi settings", "volume 30", "stop auto scroll")
        for (command in commands) {
            val plan = requireNotNull(p.parsePlan(command)) { command }
            assertTrue(command, plan.all { it.tool in p.ordinaryTools })
            assertTrue(command, p.priorityLocalCommand(command))
            assertTrue(command, p.priorityLiveHandoff(command))
        }
        assertFalse(p.priorityLocalCommand("send SMS to Ravi"))
        assertFalse(p.priorityLocalCommand("click \"Search\""))
        assertFalse(p.priorityLocalCommand("do not open WhatsApp"))
        assertNull(p.lockedHardwareAction("open WiFi settings"))
        assertEquals("dispatched_unverified", com.example.ai.AgentExecutionPolicy.resultStatus(
            "open_system_settings", "Requested wifi settings; no setting changed."))
    }

}
