package com.example

import com.example.ai.SmartActionPolicy
import org.junit.Assert.*
import org.junit.Test

class V105SmartActionTest {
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

}
