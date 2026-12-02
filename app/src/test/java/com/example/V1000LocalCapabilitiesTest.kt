package com.example.ai

import org.junit.Assert.*
import org.junit.Test

class V1000LocalCapabilitiesTest {
    @Test fun inventoryReportsReadinessHonestlyAndRecognizesRequests() {
        val manifest = JarvisCapabilityManifest
        assertEquals(10, manifest.modules.size)
        manifest.modules.forEach { assertEquals(10, it.capabilities.size) }
        val all = manifest.modules.flatMap { it.capabilities }
        assertEquals(100, all.size)
        assertEquals(31, all.count { it.status == JarvisCapabilityManifest.Status.IMPLEMENTED })
        assertEquals(36, all.count { it.status == JarvisCapabilityManifest.Status.CONDITIONAL })
        assertEquals(33, all.count { it.status == JarvisCapabilityManifest.Status.PLANNED })
        listOf("what features do you have", "list your capabilities", "నీలో ఏమేమి ఫీచర్లు ఉన్నాయి",
            "నువ్వు ఏమేమి చేయగలవు", "Hey Jarvis, what can you do?", "nee features cheppu").forEach {
            assertTrue(it, manifest.isRequest(it))
        }
        listOf("hello", "what features does Android have", "don't list your capabilities",
            "list your capabilities and call Ravi").forEach { assertFalse(it, manifest.isRequest(it)) }
        assertTrue(manifest.answer("what can you do", "en-IN", false, false)!!.contains("Web search: OFF; Gemini: OFF"))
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

    @Test fun scamHeuristicDoesNotFetchUrlsEchoSecretsOrClaimSafety() {
        val c = CyberSentinelEngine
        val result = c.answer("check scam: urgent OTP 123456", "en-IN")!!
        assertTrue(result.contains("warning signs detected"))
        assertFalse(result.contains("123456"))
        assertTrue(c.answer("check scam: https://example.com@evil.example", "en-IN")!!.contains("warning signs detected"))
        assertTrue(c.answer("check scam: https://bit.ly/example", "en-IN")!!.contains("warning signs detected"))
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
        assertTrue(WebResearchClient.authorizedSearchEngineOrder("latest news").containsAll(
            listOf("GDELT", "Google News RSS", "DuckDuckGo")))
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
}
