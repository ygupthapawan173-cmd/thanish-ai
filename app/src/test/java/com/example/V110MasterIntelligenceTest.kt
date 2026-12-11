package com.example

import com.example.ai.AiActivityState
import com.example.ai.CatalogVerificationState
import com.example.ai.CreatorIdentity
import com.example.ai.KnowledgeDomain
import com.example.ai.MasterAiBrain
import com.example.ai.ModelCatalogPolicy
import com.example.ai.RouteTarget
import com.example.ai.SmartAiTaskRouter
import com.example.ai.WebResearchClient
import com.example.ai.LiveSearchProtocol
import com.example.autonomous.ReleaseVersionPolicy
import com.example.autonomous.ReleaseVoiceAction
import com.example.autonomous.UpdateTransferPolicy
import com.example.autonomous.VoiceUpgradeIntentParser
import com.example.data.AiProvider
import com.example.data.ApiSlot
import com.example.data.ApiSlotSelectionPolicy
import com.example.data.IntelligenceMode
import com.example.data.SlotProvider
import com.example.data.SlotStatus
import com.example.voice.HandsFreeWakePolicy
import com.example.voice.VoiceSpeechPolicy
import com.example.voice.StreamingVoiceEngineKind
import com.example.voice.VoiceEngineSelector
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class V110MasterIntelligenceTest {
    @Test fun rssRedirectAllowsOnlyOneOriginAndUnchangedSearchParameters() {
        val original = okhttp3.Request.Builder()
            .url("https://news.google.com/rss/search?q=Telugu+news&hl=en-IN&gl=IN&ceid=IN%3Aen")
            .build().url
        val safe = "/rss/search/?hl=en-IN&gl=IN&ceid=IN%3Aen&q=Telugu%20news"
        assertNotNull(WebResearchClient.safeNewsRedirect(original, safe))
        assertNull(WebResearchClient.safeNewsRedirect(original, original.toString()))
        assertNull(WebResearchClient.safeNewsRedirect(original, "https://consent.google.com/"))
        assertNull(WebResearchClient.safeNewsRedirect(original, "https://evil.example" + safe))
        assertNull(WebResearchClient.safeNewsRedirect(original, "http://news.google.com" + safe))
        assertNull(WebResearchClient.safeNewsRedirect(original, "https://news.google.com:444" + safe))
        assertNull(WebResearchClient.safeNewsRedirect(original, safe.replace("Telugu%20news", "other")))
        assertNull(WebResearchClient.safeNewsRedirect(original, safe + "&q=other"))
        assertNull(WebResearchClient.safeNewsRedirect(original, safe + "&extra=value"))
        assertNull(WebResearchClient.safeNewsRedirect(original, safe + "#fragment"))
        assertNull(WebResearchClient.safeNewsRedirect(original, null))
    }


    @Test
    fun geminiMasterSwitchPreservesStoredCredential() {
        val on = com.example.data.OmegaSettings(geminiApiKey = "sample-key")
        val off = on.copy(geminiEnabled = false)
        assertEquals("sample-key", on.effectiveGeminiKey())
        assertEquals("", off.effectiveGeminiKey())
        assertEquals("sample-key", off.geminiApiKey)
        assertEquals("sample-key", off.copy(geminiEnabled = true).effectiveGeminiKey())
    }

    @Test
    fun restoredGeminiSlotsExcludeInvalidDisabledAndCoolingCredentials() {
        val now = 10_000L
        val slots = listOf(
            ApiSlot(id = "a", label = "Primary", provider = SlotProvider.GEMINI, apiKey = "primary", status = SlotStatus.INVALID_AUTH),
            ApiSlot(id = "b", label = "Standby", provider = SlotProvider.GEMINI, apiKey = "standby", priority = 1),
            ApiSlot(id = "c", label = "Cooling", provider = SlotProvider.GEMINI, apiKey = "cooling", cooldownUntilMs = now + 60_000L),
            ApiSlot(id = "d", label = "Disabled", provider = SlotProvider.GEMINI, apiKey = "disabled", enabled = false),
            ApiSlot(id = "e", label = "Next", provider = SlotProvider.GEMINI, apiKey = "next", priority = 2)
        )
        assertEquals(1, com.example.data.ApiSlotManager.MAX_SLOTS)
        assertEquals(listOf("e"), ApiSlotSelectionPolicy.retainPrimaryGeminiSlot(slots,
            "next", "gemini-3.5-flash-lite", true).map { it.id })
        assertEquals("selected-only", ApiSlotSelectionPolicy.retainPrimaryGeminiSlot(slots,
            "selected-only", "gemini-3.5-flash-lite", true).single().apiKey)
        assertEquals(listOf("b"), ApiSlotSelectionPolicy.retainPrimaryGeminiSlot(slots,
            "", "gemini-3.5-flash-lite", false).map { it.id })
        assertEquals(listOf("b", "e"), ApiSlotSelectionPolicy.selectChatSlots(slots, AiProvider.GEMINI, true, false, now).map { it.id })
        assertEquals("INVALID", slots[0].managementState("primary", now))
        assertEquals("COOLDOWN", slots[2].managementState("primary", now))
        assertEquals("DISABLED", slots[3].managementState("primary", now))
        assertEquals(60_000L, ApiSlotSelectionPolicy.backoffMsForHttp(429, 1))
    }


    @Test
    fun requestedFreeBrainAndVoiceModelsMapCleanlyAndExcludeBlockedModels() {
        val freeGemini = listOf(
            "gemini-3.5-flash-lite", "gemini-3.1-flash-lite", "gemma-4-31b-it", "gemma-4-26b-a4b-it",
            "gemini-4-hydrogen", "gemini-3.8-flash", "gemini-3.6-flash", "gemini-3-flash",
            "gemini-2.5-flash", "gemini-2.5-flash-lite"
        )
        val paidOpenAi = listOf("gpt-6.2-astra", "gpt-6.2-sol", "gpt-6.1-terra", "gpt-6-luna")
        val brain = ModelCatalogPolicy.REQUESTED_BRAIN_MODELS
        assertEquals(freeGemini, brain.map { it.officialId })
        assertEquals(freeGemini, brain.filter { it.provider == "GEMINI" && it.freeTierEligible }.map { it.officialId })
        assertTrue(brain.none { it.provider == "OPENAI" })
        assertEquals(listOf(
            "gemini-3.8-live", "gemini-3-flash-live", "gemini-2.5-flash-native-audio-dialog",
            "gemini-3.8-live-extended-thinking", "gemini-3.5-transcribe-live"
        ), ModelCatalogPolicy.REQUESTED_VOICE_MODELS.map { it.officialId })
        assertEquals(20, KnowledgeDomain.entries.size)
        assertEquals(6, AiActivityState.entries.size)

        assertTrue(paidOpenAi.none { ModelCatalogPolicy.isSupportedProviderModel(it) })
        for (id in freeGemini) {
            assertTrue("Expected supported catalog model $id", ModelCatalogPolicy.isSupportedProviderModel(id))
        }
        for (removed in listOf(
            "gemini-4-carbon", "gemini-4-neon", "gemini-4-argon", "gemini-3.1-pro", "gemini-2.5-pro",
            "gemini-2.5-pro-tts", "gemini-2-flash", "gemini-2-flash-lite", "genie-4",
            "gemini-omni-1.1-flash", "gemini-omni-1.2-flash", "nano-banana-pro", "lyria-3-pro",
            "deep-research-pro-preview", "computer-use-preview",
            "claude-3-opus", "deepseek-r1", "qwen-2.5", "grok-3", "kimi-k2", "mistral-large", "llama-3.3", "gpt-oss-120b"
        )) {
            assertFalse("Must exclude blocked model $removed", ModelCatalogPolicy.isSupportedProviderModel(removed))
        }

        val resolved = ModelCatalogPolicy.evaluateCatalog(
            discoveredGemini = listOf("models/gemini-4-hydrogen", "models/gemini-2.5-flash", "models/gemini-4-carbon"),
            hasGeminiKey = true,
        )
        val hydrogen = resolved.first { it.spec.officialId == "gemini-4-hydrogen" }
        val lite = resolved.first { it.spec.officialId == "gemini-3.5-flash-lite" }
        assertEquals(CatalogVerificationState.VERIFIED_IN_CATALOG, hydrogen.state)
        assertEquals(CatalogVerificationState.SUBSTITUTED, lite.state)
        assertEquals("gemini-4-hydrogen", lite.effectiveModelId)
        assertTrue(resolved.none { it.spec.provider == "OPENAI" })
        assertTrue(resolved.filter { it.spec.provider == "GEMINI" }.all {
            it.effectiveModelId in setOf("gemini-4-hydrogen", "gemini-2.5-flash")
        })

        val blockedOnly = ModelCatalogPolicy.evaluateCatalog(
            discoveredGemini = listOf("models/gemini-4-carbon", "models/gemini-2.5-pro"),
            hasGeminiKey = true,
        )
        assertTrue(blockedOnly.all { it.state == CatalogVerificationState.UNVERIFIED_KEY_REQUIRED })
    }

    @Test
    fun masterBrainClassifiesDomainsWebSearchDeepResearchAndTelugu() {
        val news = MasterAiBrain.classifyAndPlan("Today latest news in Hyderabad", IntelligenceMode.FAST)
        assertTrue(news.requiresWebSearch)
        assertEquals(KnowledgeDomain.LIVE_NEWS_ANALYSIS, news.domain)

        val deep = MasterAiBrain.classifyAndPlan("Deep research comparing solid state battery chemistry", IntelligenceMode.SMART)
        assertTrue(deep.prefersDeepResearch)
        assertEquals(IntelligenceMode.DEEP, deep.intelligenceMode)

        val url = MasterAiBrain.classifyAndPlan("Summarize https://developer.android.com/about/versions/16", IntelligenceMode.SMART)
        assertEquals("https://developer.android.com/about/versions/16", url.extractedUrl)
        assertEquals(KnowledgeDomain.WEBSITE_UNDERSTANDING, url.domain)

        val mythology = MasterAiBrain.classifyAndPlan("Explain Kakatiya dynasty history", IntelligenceMode.SMART)
        assertEquals(KnowledgeDomain.INDIAN_HISTORY_MYTHOLOGY, mythology.domain)

        val te = MasterAiBrain.classifyAndPlan("ఈరోజు తాజా వార్తలు చెప్పు", IntelligenceMode.SMART)
        assertEquals("te-IN", te.responseLanguage)
        assertTrue(te.requiresWebSearch)
    }

    @Test
    fun presentMarketRatesUseLiveSearchEvenInFastMode() {
        for (query in listOf(
            "Present gold rate ఎంత చెప్పు?",
            "gold rate entha",
            "Silver rate in India",
            "price of gold",
            "Petrol rate in Nellore",
            "Present temperature",
            "బంగారం రేటు ఎంత?"
        )) {
            for (mode in IntelligenceMode.entries) {
                val plan = MasterAiBrain.classifyAndPlan(query, mode)
                assertTrue("Must search for $query in $mode", plan.requiresWebSearch)
                assertEquals(KnowledgeDomain.CURRENT_AFFAIRS, plan.domain)
                assertEquals(RouteTarget.LIVE_WEB_SEARCH, SmartAiTaskRouter.route(
                    plan = plan,
                    activeProvider = AiProvider.GEMINI,
                    hasGeminiKey = true,
                    freePriority = true,
                    allowPaidModels = false,
                    preferredGeminiModel = "gemini-3.5-flash-lite",
                ).target)
                assertFalse(MasterAiBrain.classifyAndPlan(query, mode, webSearchEnabled = false).requiresWebSearch)
            }
        }
        assertFalse(MasterAiBrain.classifyAndPlan("What is gold?", IntelligenceMode.FAST).requiresWebSearch)
        assertFalse(MasterAiBrain.classifyAndPlan("Explain heart rate", IntelligenceMode.FAST).requiresWebSearch)
        assertFalse(MasterAiBrain.classifyAndPlan("Explain the present tense", IntelligenceMode.FAST).requiresWebSearch)
    }

    @Test
    fun spokenPublicQuestionsAlwaysRouteToSearchWithoutChangingTextOrDevicePolicy() {
        for (q in listOf("గోల్డ్ ప్రైస్ చెక్ చేసి చెప్పు", "gold price check chesi cheppu",
            "సిల్వర్ రేట్ ఎంత", "Who invented the telephone?", "కాకతీయుల గురించి చెప్పు",
            "What is gold?", "weather in Vijayawada", "Vijayawada temperature", "live cricket", "విజయవాడ ఉష్ణోగ్రత")) {
            assertTrue(q, SmartAiTaskRouter.isPublicVoiceLookup(q))
            assertTrue(q, MasterAiBrain.classifyAndPlan(q, voicePublicSearch = true).requiresWebSearch)
            assertFalse(q, MasterAiBrain.classifyAndPlan(q, webSearchEnabled = false, voicePublicSearch = true).requiresWebSearch)
        }
        assertFalse(MasterAiBrain.classifyAndPlan("What is gold?").requiresWebSearch)
        for (q in listOf("turn on flashlight", "what is my password", "my latest messages", "don't search gold price")) {
            assertFalse(q, SmartAiTaskRouter.isPublicVoiceLookup(q))
            assertFalse(q, MasterAiBrain.classifyAndPlan(q, voicePublicSearch = true).requiresWebSearch)
        }
        assertEquals("gold price", SmartAiTaskRouter.normalizeVoiceSearchQuery("గోల్డ్ ప్రైస్ చెక్ చేసి చెప్పు"))
        assertEquals("gold price in Vijayawada 22k", SmartAiTaskRouter.normalizeVoiceSearchQuery("gold price in Vijayawada 22k"))
        assertTrue(WebResearchClient.isPreciousMetalQuery("గోల్డ్ ప్రైస్"))
        assertEquals("Google News RSS", WebResearchClient.searchEngineOrder("గోల్డ్ ప్రైస్").first())
    }

    @Test
    fun smartRouterRespectsFreePriorityAndPaidAuthorization() {
        val searchPlan = MasterAiBrain.classifyAndPlan("Latest cricket score today", IntelligenceMode.SMART)
        val routeSearch = SmartAiTaskRouter.route(
            plan = searchPlan,
            activeProvider = AiProvider.GEMINI,
            hasGeminiKey = true,
            freePriority = true,
            allowPaidModels = false,
            preferredGeminiModel = "gemini-4-hydrogen",
        )
        assertEquals(RouteTarget.LIVE_WEB_SEARCH, routeSearch.target)

        val deepPlan = MasterAiBrain.classifyAndPlan("Deep research on superconductors", IntelligenceMode.DEEP)
        val routeDeep = SmartAiTaskRouter.route(
            plan = deepPlan,
            activeProvider = AiProvider.GEMINI,
            hasGeminiKey = true,
            freePriority = true,
            allowPaidModels = false,
            preferredGeminiModel = "gemini-4-carbon",
        )
        assertEquals(RouteTarget.DEEP_RESEARCH_ENGINE, routeDeep.target)
    }

    @Test
    fun searchSourceHostCountDoesNotCountDuplicateHosts() {
        val sources = listOf(
            com.example.ai.WebSourceReference("A", "https://www.example.com/a", "test"),
            com.example.ai.WebSourceReference("B", "https://example.com/b", "test"),
            com.example.ai.WebSourceReference("C", "https://example.org/c", "test")
        )
        assertEquals(2, WebResearchClient.independentHostCount(sources))
    }

    @Test
    fun keylessRoutingUsesAuthorizedGoogleNewsOnly() {
        assertEquals(listOf("Google News RSS"), WebResearchClient.searchEngineOrder("weather in Vijayawada"))
        assertEquals("Vijayawada", WebResearchClient.weatherCity("weather in Vijayawada today"))
        assertEquals(null, WebResearchClient.weatherCity("weather near me"))
        assertEquals("Google News RSS", WebResearchClient.searchEngineOrder("latest news in India").first())
        assertTrue(WebResearchClient.searchEngineOrder("తాజా వార్తలు").contains("Google News RSS"))
        assertEquals("బంగారం ధర 22k", com.example.ai.SmartAiTaskRouter.cleanPublicSearchQuery("హే జార్విస్, బంగారం ధర 22k"))
        assertEquals("Google News RSS", WebResearchClient.searchEngineOrder("clinical trial").first())
        assertFalse(WebResearchClient.searchEngineOrder("Kakatiya dynasty").contains("Wikidata"))
        assertEquals("Google News RSS", WebResearchClient.searchEngineOrder("Kakatiya dynasty").first())
        assertTrue(WebResearchClient.isGoogleSearchPage("https://www.google.com/search?q=weather"))
        assertFalse(WebResearchClient.isGoogleSearchPage("https://www.google.com/sorry/index"))
        assertFalse(WebResearchClient.isGoogleSearchPage("https://consent.google.com/search"))
        assertFalse(WebResearchClient.isGoogleSearchPage("https://www.google.com.example.org/search"))
        assertFalse(WebResearchClient.isGoogleSearchPage("http://www.google.com/search"))
        assertFalse(WebResearchClient.isGoogleSearchPage("https://www.google.com:8443/search"))
        assertFalse(WebResearchClient.isGoogleSearchPage("https://user@www.google.com/search"))
    }

    @Test
    fun directTeluguTorchCommandsRemainExplicit() {
        val parser = com.example.ai.DirectDeviceCommand
        assertEquals(true, parser.parse("హే జార్విస్, ఫ్లాష్‌లైట్ ఆన్ చెయ్యి")?.argument)
        assertEquals(false, parser.parse("ఫ్లాష్లైట్ ఆఫ్ చేయండి")?.argument)
        assertNull(parser.parse("ఫ్లాష్లైట్ ఆన్ చేయకు"))
    }

    @Test
    fun searchFailureDiagnosticsAreSpecificAndNeverExposeRawCredentials() {
        val detail = WebResearchClient.searchFailureDetail(java.io.IOException("HTTP 403 key=private-value"))
        assertTrue(detail.contains("HTTP 403"))
        assertFalse(detail.contains("private-value"))
        assertTrue(WebResearchClient.searchFailureDetail(java.io.IOException("HTTP 429 quota")).contains("HTTP 429"))
        assertTrue(WebResearchClient.searchFailureDetail(java.io.IOException("HTTP 429 local model budget exhausted")).contains("Local request budget"))
        assertTrue(WebResearchClient.searchFailureDetail(java.io.IOException("Search returned no grounding sources")).contains("no search citations"))
    }

    @Test
    fun builtInSearchUsesOnlyPairedHttpsSourcesAndFailsWithoutEvidence() {
        val html = """<a class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.com%2Freport">Report</a>
            <a class="result__snippet">A current report with &amp; more than twenty characters.</a>
            <a class="result__a" href="http://example.com/unsafe">Reject</a>
            <a class="result__snippet">A long insecure result that must not be accepted.</a>"""
        val result = WebResearchClient.parseBuiltInSearch(html, false)
        assertEquals(listOf("https://example.com/report"), result.sources.map { it.url })
        assertTrue(result.answerText.contains("& more"))
        assertTrue(runCatching { WebResearchClient.parseBuiltInSearch("<html>No results</html>", false) }.isFailure)
        assertFalse(com.example.security.DiagnosticRedaction.clean("tvly-secret-test-123").contains("secret-test"))
    }

    @Test
    fun googleDomResultsKeepPairedEvidenceAndRejectUnsafeOrMissingLinks() {
        val rows = JSONArray()
            .put(JSONObject().put("title", "Gold report").put("url", "https://example.com/gold")
                .put("excerpt", "A linked public result with enough text to cite."))
            .put(JSONObject().put("title", "Unsafe").put("url", "http://example.com/unsafe")
                .put("excerpt", "An insecure result must not be accepted."))
            .put(JSONObject().put("title", "Missing").put("excerpt", "A result without a source must not be accepted."))
        val result = WebResearchClient.parseGoogleDomResults(rows)
        assertEquals(listOf("https://example.com/gold"), result?.sources?.map { it.url })
        assertNull(WebResearchClient.parseGoogleDomResults(JSONArray()))
        assertNull(WebResearchClient.parseGoogleDomResults(null))
    }

    @Test
    fun confirmedLiveRecoveryNeverReplaysToolsOrPartialAudio() {
        val p = com.example.ai.LiveSearchProtocol
        assertTrue(p.canRecoverUnansweredInput("విజయవాడ వాతావరణం", false, false, false, false, false))
        assertFalse(p.canRecoverUnansweredInput("Hey JARVIS", false, false, false, false, false))
        assertFalse(p.canRecoverUnansweredInput("", false, false, false, false, false))
        assertFalse(p.canRecoverUnansweredInput("call Ravi", false, false, true, false, false))
        assertFalse(p.canRecoverUnansweredInput("call Ravi", false, false, false, true, false))
        assertFalse(p.canRecoverUnansweredInput("weather", false, false, false, false, true))
        assertFalse(p.canRecoverUnansweredInput("weather", true, false, false, false, false))
        assertFalse(p.canRecoverUnansweredInput("weather", false, true, false, false, false))
        assertTrue(p.inputComplete(JSONObject().put("turn_complete", true), null))
        assertTrue(p.inputComplete(null, JSONObject().put("finished", true)))
        assertFalse(p.inputComplete(JSONObject(), JSONObject().put("finished", false)))
    }

    @Test
    fun backgroundLiveSilentTurnsDoNotStartBlindRecapture() {
        val p = LiveSearchProtocol
        assertTrue(p.ignorableBackgroundSilentTurn("", "", false))
        assertTrue(p.ignorableBackgroundSilentTurn("Hey JARVIS", "", false))
        assertTrue(p.ignorableBackgroundSilentTurn("hmm", "", false))
        assertTrue(p.ignorableBackgroundSilentTurn("సరే", "", false))
        assertFalse(p.ignorableBackgroundSilentTurn("weather", "", false))
        assertFalse(p.ignorableBackgroundSilentTurn("వాతావరణం", "", false))
        assertFalse(p.ignorableBackgroundSilentTurn("", "Spoken response missing", false))
        assertFalse(p.ignorableBackgroundSilentTurn("", "", true))
        assertFalse(p.canRecaptureAfterFailure(true, "Live turn completed without audio"))
        assertFalse(p.canRecaptureAfterFailure(true, "Live first audio deadline exceeded"))
        assertFalse(p.canRecaptureAfterFailure(true, "Live command listening timed out"))
        assertTrue(p.canRecaptureAfterFailure(true, "Live setup timeout"))
        assertTrue(p.canRecaptureAfterFailure(false, "Live turn completed without audio"))
    }

    @Test
    fun googleSnapshotRetriesEmptyEvidenceAndSupportsAlternateSnippetMarkup() {
        val empty = JSONObject().put("rows", JSONArray()).put("html", "<main></main>").toString()
        assertNull(WebResearchClient.parseGoogleSnapshot(empty))
        assertNull(WebResearchClient.parseGoogleSnapshot("__JARVIS_BLOCKED__"))
        val html = """<main><a href="https://example.com/report"><h3>Report</h3></a>
            <div class="other IsZvec">A public report with sufficient characters for linked evidence.</div></main>"""
        val populated = JSONObject().put("rows", JSONArray()).put("html", html).toString()
        val result = WebResearchClient.parseGoogleSnapshot(populated)
        assertEquals("Google WebView Search", result?.engineUsed)
        assertEquals(listOf("https://example.com/report"), result?.sources?.map { it.url })
        val rows = JSONArray().put(JSONObject().put("title", "Evidence")
            .put("url", "https://example.org/source").put("excerpt", "A valid public source excerpt with sufficient evidence text."))
        val structured = JSONObject().put("rows", rows).put("html", "").toString()
        assertEquals(listOf("https://example.org/source"), WebResearchClient.parseGoogleSnapshot(structured)?.sources?.map { it.url })
        assertTrue(WebResearchClient.searchFailureDetail(java.io.IOException("Google WebView returned no paired grounding sources after DOM checks")).contains("DOM checks"))
    }

    @Test
    fun googleStructuredSnapshotsDeduplicateAndRejectUnpairedEvidence() {
        fun row(url: String, excerpt: String = "A linked public result with enough text to cite."): JSONObject =
            JSONObject().put("title", "Evidence").put("url", url).put("excerpt", excerpt)
        val rows = JSONArray()
            .put(row("https://example.com/report"))
            .put(row("https://example.com/report"))
            .put(row("https://127.0.0.1/report"))
            .put(row("http://example.org/insecure"))
            .put(row("https://example.org/empty", ""))
        val snapshot = JSONObject().put("rows", rows).toString()
        assertEquals(listOf("https://example.com/report"), WebResearchClient.parseGoogleSnapshot(snapshot)?.sources?.map { it.url })
        assertNull(WebResearchClient.parseGoogleSnapshot(JSONObject().put("rows", JSONArray()).toString()))
    }

    @Test
    fun webReplyFormattingDoesNotForceOfflineVoiceForSearchResults() {
        val reply = com.example.ai.AgentReplyResult("Search result", nativeWebReply = true, offlineSpeechOnly = false)
        assertTrue(reply.nativeWebReply)
        assertFalse(reply.offlineSpeechOnly)
        assertFalse(com.example.ai.BackgroundSearchReply("Search result", nativeWebReply = true, offlineSpeechOnly = false).offlineSpeechOnly)
        assertTrue(com.example.ai.AgentReplyResult("Local conversion", nativeWebReply = true).offlineSpeechOnly)
        assertTrue(com.example.ai.BackgroundSearchReply("Local conversion", nativeWebReply = true).offlineSpeechOnly)
    }

    @Test
    fun eliteLiveSearchProtocolPreservesCallIdAndNeverTreatsErrorsAsSuccess() {
        val call = JSONObject().put("id", "search-42").put("name", LiveSearchProtocol.NAME)
            .put("args", JSONObject().put("query", "Vijayawada weather today"))
        val tool = JSONObject().put("functionCalls", JSONArray().put(call))
        val root = JSONObject().put("toolCall", tool)
            .put("serverContent", JSONObject().put("toolCall", tool))
        val calls = LiveSearchProtocol.calls(root)
        assertEquals(1, calls.size)
        assertEquals("Vijayawada weather today", calls.single().query)
        assertEquals("query", LiveSearchProtocol.declaration().getJSONObject("parameters").getJSONArray("required").getString(0))
        val response = LiveSearchProtocol.response(calls.single(), null)
            .getJSONObject("toolResponse").getJSONArray("functionResponses").getJSONObject(0)
        assertEquals("search-42", response.getString("id"))
        assertEquals(LiveSearchProtocol.NAME, response.getString("name"))
        assertFalse(response.getJSONObject("response").getBoolean("success"))
        val cancelled = JSONObject().put("toolCallCancellation", JSONObject().put("ids", JSONArray().put("search-42")))
        assertEquals(setOf("search-42"), LiveSearchProtocol.cancelledIds(cancelled))
    }

    @Test
    fun eliteSnippetFallbackIsBoundedAndDoesNotInventCitations() {
        val html = (1..6).joinToString("") { n ->
            """<a class="result__snippet">Current result $n with &amp; enough valid characters.</a>"""
        }
        val found = WebResearchClient.parseLiveSearch(html, false, "current facts")
        assertTrue(found.sources.isEmpty())
        assertTrue(found.answerText.contains("1. Current result 1 with & enough"))
        assertTrue(found.answerText.contains("4. Current result 4"))
        assertFalse(found.answerText.contains("5. Current result"))
        val google = WebResearchClient.parseLiveSearch("""<div class="other VwiC3b x">A valid Google search excerpt &nbsp; with enough content.</div>""", true, "test")
        assertTrue(google.answerText.contains("Google search excerpt"))
        val call = LiveSearchProtocol.Call("id", LiveSearchProtocol.NAME, "test")
        assertTrue(LiveSearchProtocol.response(call, google).getJSONObject("toolResponse")
            .getJSONArray("functionResponses").getJSONObject(0).getJSONObject("response").getBoolean("success"))
        assertTrue(runCatching { WebResearchClient.parseLiveSearch("<html>nothing</html>", false, "test") }.isFailure)
    }

    @Test
    fun webResearchClientEnforcesSsrfStripsHtmlAndExtractsCitations() {
        val client = WebResearchClient()
        assertFalse(client.isPublicHttpsUrl("http://example.com"))
        assertFalse(client.isPublicHttpsUrl("https://localhost/admin"))
        assertFalse(client.isPublicHttpsUrl("https://127.0.0.1/status"))
        assertFalse(client.isPublicHttpsUrl("https://169.254.169.254/latest/meta-data"))
        assertFalse(client.isPublicHttpsUrl("https://192.168.1.1"))

        val clean = client.stripHtmlToPlainText("<html><script>alert(1)</script><body><h1>News</h1><p>Hello &amp; world</p></body></html>")
        assertTrue(clean.contains("News Hello & world"))
        assertFalse(clean.contains("alert"))

        val geminiMeta = JSONObject().put(
            "groundingChunks",
            JSONArray().put(JSONObject().put("web", JSONObject().put("title", "Android 16").put("uri", "https://developer.android.com/16")))
        )
        val gemRefs = WebResearchClient.parseGeminiGroundingSources(geminiMeta)
        assertEquals(1, gemRefs.size)
        assertEquals("Android 16", gemRefs.first().title)

        assertNull("Retired providers must not be interpreted as Gemini", SlotProvider.fromStored("OPENAI"))
        assertNull(SlotProvider.fromStored("unknown"))
    }

    @Test
    fun apiSlotSelectionRespectsPaidGateInvalidAuthAndRateLimits() {
        val now = 1_000_000L
        val slots = listOf(
            ApiSlot(id = "paid_gem", label = "Paid Gemini", provider = SlotProvider.GEMINI, apiKey = "paid-test", isPaidTier = true, priority = 1),
            ApiSlot(id = "free_gem", label = "Gemini", provider = SlotProvider.GEMINI, apiKey = "AIzaTest", isPaidTier = false, priority = 2),
            ApiSlot(id = "bad_gem", label = "Bad", provider = SlotProvider.GEMINI, apiKey = "bad", status = SlotStatus.INVALID_AUTH, isPaidTier = false, priority = 0),
            ApiSlot(id = "cool_gem", label = "Cool", provider = SlotProvider.GEMINI, apiKey = "cool", cooldownUntilMs = now + 20_000L, isPaidTier = false, priority = 0)
        )

        val freeOnly = ApiSlotSelectionPolicy.selectChatSlots(slots, AiProvider.GEMINI, freePriority = true, allowPaidModels = false, nowMs = now)
        assertEquals(listOf("free_gem"), freeOnly.map { it.id })

        val withPaid = ApiSlotSelectionPolicy.selectChatSlots(slots, AiProvider.GEMINI, freePriority = false, allowPaidModels = true, nowMs = now)
        assertEquals(listOf("paid_gem", "free_gem"), withPaid.map { it.id })
        assertTrue(ApiSlotSelectionPolicy.backoffMsForHttp(429, 1) >= 45_000L)
    }

    @Test
    fun geminiVoiceEngineSelectorWakeAndSelfUpgradePoliciesWork() {
        assertEquals("te-IN", VoiceSpeechPolicy.responseLocale("ఈరోజు వార్తలు", "auto"))
        assertEquals("en-IN", VoiceSpeechPolicy.responseLocale("Hello Boss", "auto"))
        val normTe = VoiceSpeechPolicy.normalizeForSpeech("32°C & 50%```val x=1```", true)
        assertTrue(normTe.contains("డిగ్రీల") && normTe.contains("శాతం"))

        VoiceEngineSelector.recordLatency(StreamingVoiceEngineKind.GEMINI_TRANSCRIBE_LIVE, 510L)
        assertEquals(
            StreamingVoiceEngineKind.LOCAL_KEYWORD_WAKE,
            VoiceEngineSelector.selectBest(hasInternet = true, isLocked = true, cloudConsentGranted = true, hasGeminiKey = true).selectedEngine
        )
        assertEquals(
            StreamingVoiceEngineKind.LOCAL_KEYWORD_WAKE,
            VoiceEngineSelector.selectBest(hasInternet = true, isLocked = false, cloudConsentGranted = false, hasGeminiKey = true).selectedEngine
        )
        assertEquals(
            StreamingVoiceEngineKind.GEMINI_TRANSCRIBE_LIVE,
            VoiceEngineSelector.selectBest(hasInternet = true, isLocked = false, cloudConsentGranted = true, hasGeminiKey = true).selectedEngine
        )

        assertTrue(HandsFreeWakePolicy.matchesPartialWake("Hey JARVIS what time is it"))
        assertEquals("what time is it", HandsFreeWakePolicy.stripWakePrefix("Hey JARVIS what time is it"))

        assertTrue(CreatorIdentity.reply("Who created JARVIS INFINITY?")!!.contains("Guptha"))
        assertTrue(CreatorIdentity.reply("నిన్ను ఎవరు తయారు చేశారు?")!!.contains("గుప్తా"))
        assertEquals(ReleaseVoiceAction.CHECK_FOR_UPDATES, VoiceUpgradeIntentParser.parse("కొత్త version ఉందా"))
        assertNull(VoiceUpgradeIntentParser.parse("upgrade yourself"))
        assertEquals(ReleaseVoiceAction.UPGRADE_SELF, VoiceUpgradeIntentParser.parse("install the latest update"))
        assertEquals(com.example.ai.CodingRequestPolicy.SelfCodingAction.SUBMIT,
            com.example.ai.CodingRequestPolicy.selfCodingAction("upgrade yourself"))
        assertTrue(ReleaseVersionPolicy.newer("v111", "V110 MASTER INTELLIGENCE"))
        assertTrue(UpdateTransferPolicy.validRepo("ygupthapawan173-cmd/thanish-ai"))
    }
    @Test fun googleFallbackRequiresPairedSourcesAndLabelsUnverifiedExcerpts() {
        val html = """<a href="/url?q=https%3A%2F%2Fvalid.example%2Finfo"><h3>Evidence</h3></a>
            <div class="VwiC3b">Example excerpt with enough characters to parse.</div>"""
        val result = WebResearchClient.parseBuiltInSearch(html, true)
        assertTrue(result.answerText.contains("not independently verified"))
        assertTrue(result.answerText.contains("Example excerpt"))
        assertEquals(listOf("https://valid.example/info"), result.sources.map { it.url })
        assertTrue(runCatching { WebResearchClient.parseBuiltInSearch("<html>Blocked</html>", true) }.isFailure)
        assertEquals("Yes Boss.", CreatorIdentity.reply("ఏ జార్విస్"))
        assertTrue(CreatorIdentity.reply("Who created JARVIS INFINITY?")!!.contains("V1000"))
    }


    @Test
    fun absoluteDirectoryIsCompleteAndPageIdsAreUnique() {
        val directory = com.example.ai.CoreDepartmentDirectory
        val ids = directory.departments.flatMap { it.second }
        assertEquals(com.example.ai.EngineId.entries.toSet(), ids.toSet())
        assertEquals(15, ids.size)
        assertEquals(75, directory.featureAreas.values.sumOf { it.size })
        val pages = ids.flatMap { id -> (0 until 5).map { directory.modulePage(id, it) } }
        assertEquals(75, pages.toSet().size)
        ids.forEach { id ->
            assertEquals(id, directory.engineForPage(directory.enginePage(id)))
            assertEquals(5, directory.featureAreas.getValue(id).size)
            (0 until 5).forEach { i -> assertEquals(id, directory.engineForPage(directory.modulePage(id, i))) }
        }
        assertNull(directory.engineForPage(directory.MODEL_DETAILS))
    }

    @Test
    fun adaptiveRankingNeverInjectsUndiscoveredModels() {
        val policy = com.example.ai.GeminiModelSelectionPolicy
        val plan = MasterAiBrain.classifyAndPlan("Fix Kotlin compilation", IntelligenceMode.SMART)
        val available = listOf("gemini-3.5-flash-lite", "gemini-4-hydrogen", "gemini-4-neon")
        val ranked = policy.rankForTask(plan, available, publish = false)
        assertEquals(setOf("gemini-3.5-flash-lite", "gemini-4-hydrogen"), ranked.toSet())
        assertEquals("gemini-4-hydrogen", ranked.first())
    }

    @Test
    fun absoluteGuardianAndLearningBoundaries() {
        val guard = com.example.ai.GuardianPolicy
        assertEquals("Quota", guard.classify("HTTP 429"))
        assertEquals("Timeout", guard.classify("Speech session timed out"))
        assertEquals("Access", guard.classify("HTTP 403"))
        val policy = com.example.ai.GeminiModelSelectionPolicy
        assertEquals(0.0, policy.learningAdjustment(2, 0, 100.0), 0.0)
        assertEquals(-24.0, policy.learningAdjustment(4, 2, 100.0), 0.0)
        assertTrue(policy.learningAdjustment(8, 0, 100.0) > policy.learningAdjustment(8, 2, 4000.0))
        assertEquals(listOf("gemini-3.5-transcribe-live"), policy.transcriptionQueue(listOf("gemini-3.8-live", "gemini-3.5-transcribe-live")))
        assertFalse(policy.liveQueue(listOf("gemini-3.5-transcribe-live")).isNotEmpty())
    }

    @Test
    fun teluguPriorityRecognizesScriptAndCommonRomanCommands() {
        assertEquals("te-IN", MasterAiBrain.detectResponseLanguage("ఈ రోజు ఎలా ఉంది", "auto"))
        assertEquals("te-IN", MasterAiBrain.detectResponseLanguage("naku weather cheppu", "auto"))
        assertEquals("en-IN", MasterAiBrain.detectResponseLanguage("What is the weather?", "auto"))
        assertEquals("en-IN", MasterAiBrain.detectResponseLanguage("తెలుగు", "en-IN"))
    }
    @Test fun rssPreservesHeadlinePublisherAndRejectsDtd() {
        val xml = """<rss><channel><item><title>Test headline &amp; context</title>
            <link>https://news.google.com/rss/articles/test</link>
            <pubDate>Tue, 01 Dec 2026 10:00:00 GMT</pubDate><source>Test publisher</source>
            </item></channel></rss>"""
        val items = WebResearchClient.parseNewsRss(xml)
        assertEquals(1, items.size)
        assertTrue(items.single().excerpt.contains("Test publisher"))
        assertTrue(items.single().excerpt.contains("01 Dec 2026"))
        assertTrue(runCatching { WebResearchClient.parseNewsRss("<!DOCTYPE rss><rss/>") }.isFailure)
    }

    @Test fun rssRejectsNonFeedNestedItemsAndUnsafeCitationUrls() {
        val link = "https://news.google.com/rss/articles/test"
        val item = "<item><title>Headline</title><link>$link</link></item>"
        assertTrue(runCatching { WebResearchClient.parseNewsRss("<html>$item</html>") }.isFailure)
        assertTrue(runCatching { WebResearchClient.parseNewsRss("<rss/>") }.isFailure)
        assertTrue(WebResearchClient.parseNewsRss("<rss><channel><wrapper>$item</wrapper></channel></rss>").isEmpty())
        for (unsafe in listOf(
            "https://news.google.com:444/rss/articles/test",
            "https://news.google.com/rss/articles/test#fragment",
            "https://news.google.com/rss/articles/",
            "https://news.google.com/rss/articles/test/extra",
            "https://other.example/rss/articles/test"
        )) {
            val xml = "<rss><channel>" + item.replace(link, unsafe) + "</channel></rss>"
            assertTrue(unsafe, WebResearchClient.parseNewsRss(xml).isEmpty())
        }
        assertEquals(1, WebResearchClient.parseNewsRss("<rss><channel>$item$item</channel></rss>").size)
        assertEquals("Google News RSS returned an invalid or non-feed response",
            WebResearchClient.searchFailureDetail(java.io.IOException("Invalid Google News RSS channel")))
    }

    @Test fun normalizedSearchCannotHideOriginalPrivateOrOversizedRequest() {
        assertTrue(WebResearchClient.safeSearchPair("gold price today", "gold price today"))
        assertFalse(WebResearchClient.safeSearchPair("gold price today", "my bank account"))
        assertFalse(WebResearchClient.safeSearchPair("weather today", "do not search weather today"))
        assertFalse(WebResearchClient.safeSearchPair("weather today", "weather ".repeat(100)))
        assertFalse(WebResearchClient.safeSearchPair("my contacts", "weather today"))
    }

    @Test fun independentReviewIsBoundedAndRejectsUncertainOrMalformedOutput() {
        val p = com.example.ai.GeminiModelSelectionPolicy
        assertEquals("original", p.parseDeepReview("""{"verdict":"agree"}""", "original"))
        assertEquals("corrected answer", p.parseDeepReview("""{"verdict":"revise","answer":"corrected answer"}""", "original"))
        assertNull(p.parseDeepReview("""{"verdict":"uncertain"}""", "original"))
        assertNull(p.parseDeepReview("""{"verdict":"revise","answer":"ACTION_V1|open_app|Bank"}""", "original"))
        assertNull(p.parseDeepReview("not json", "original"))
    }

    @Test fun marketScopeAndTeluguWeatherRequireExplicitEvidence() {
        val q = "22k gold price today in Vijayawada"
        val date = "2026-12-02"
        val quote = "Vijayawada gold 22K 2026-12-02 ₹7,500 per gram"
        assertTrue(WebResearchClient.marketExcerptHasScope(q, quote, date))
        assertFalse(WebResearchClient.marketExcerptHasScope(q, quote.replace("2026-12-02", "2026-12-01"), date))
        assertFalse(WebResearchClient.marketExcerptHasScope(q, quote.replace("Vijayawada", "Delhi"), date))
        assertFalse(WebResearchClient.marketExcerptHasScope(q, quote.replace("22K", "24K"), date))
        assertEquals("విజయవాడ", WebResearchClient.weatherCity("విజయవాడలో వాతావరణం ఎలా ఉంది?"))
        assertFalse(com.example.ai.ConnectionRecoveryManager.isTransientError("Permission unavailable"))
        assertFalse(com.example.ai.ConnectionRecoveryManager.isTransientError("HTTP 429 quota timeout"))
        assertTrue(com.example.ai.ConnectionRecoveryManager.isTransientError("HTTP 503 unavailable"))
    }

    @Test fun researchWaitsForMultipleProvidersAndDistinctDomains() {
        val a = com.example.ai.WebResearchResult("a", listOf(
            com.example.ai.WebSourceReference("A", "https://example.com/a", "Google"),
            com.example.ai.WebSourceReference("B", "https://example.org/b", "Google")), "Google WebView Search")
        val b = com.example.ai.WebResearchResult("b", listOf(
            com.example.ai.WebSourceReference("C", "https://example.net/c", "Wikipedia")), "Wikipedia")
        assertTrue(WebResearchClient.searchEvidenceSufficient("current facts", listOf(a), false))
        assertFalse(WebResearchClient.searchEvidenceSufficient("current facts", listOf(a), true))
        assertTrue(WebResearchClient.searchEvidenceSufficient("current facts", listOf(a,b), true))
        assertFalse(WebResearchClient.searchEvidenceSufficient("weather in Vijayawada", listOf(a), false))
        assertFalse(WebResearchClient.hasLinkedEvidence(listOf(a.copy(sources = emptyList()))))
    }

    @Test fun omegaConversationAndGoogleRoutingAreBounded() {
        for (q in listOf("who are you", "what is your name", "నీ పేరు ఏంటి", "నువ్వు ఎవరు", "thanks")) {
            assertTrue(q, SmartAiTaskRouter.isCasualConversation(q))
            assertFalse(q, SmartAiTaskRouter.isPublicVoiceLookup(q))
            val plan = MasterAiBrain.classifyAndPlan(q, IntelligenceMode.DEEP, voicePublicSearch = true)
            assertFalse(plan.requiresWebSearch)
            assertEquals(com.example.ai.CognitiveLevel.LIGHTNING, plan.cognitiveLevel)
        }
        assertEquals("gold price today", SmartAiTaskRouter.explicitPublicSearchQuery("google search for gold price today"))
        assertEquals("బంగారం ధర", SmartAiTaskRouter.explicitPublicSearchQuery("బంగారం ధర గూగుల్ లో సెర్చ్ చేసి చెప్పు"))
        assertNull(SmartAiTaskRouter.explicitPublicSearchQuery("google search for my password"))
        assertFalse(MasterAiBrain.classifyAndPlan("deep research my bank account", voicePublicSearch = true).prefersDeepResearch)
        assertTrue(MasterAiBrain.classifyAndPlan("latest diabetes treatment").workflowInstruction.contains("Medical safeguard"))
        assertTrue(MasterAiBrain.classifyAndPlan("latest stock price").workflowInstruction.contains("Financial safeguard"))
        assertFalse(WebResearchClient.authorizedSearchEngineOrder("gold price today").contains("Google WebView"))
        assertTrue(WebResearchClient.authorizedSearchEngineOrder("latest news").contains("Google News RSS"))
    }

    @Test fun omegaGroundingRequiresSupportedSegmentsNotJustLinks() {
        val parts = JSONArray().put(JSONObject().put("text", "Supported public fact. Unsupported claim."))
        val meta = JSONObject().put("groundingChunks", JSONArray().put(JSONObject().put("web",
            JSONObject().put("uri", "https://example.org/fact").put("title", "Source"))))
        assertNull(WebResearchClient.groundedSupportText(parts, meta))
        val support = JSONObject().put("segment", JSONObject().put("partIndex", 0).put("text", "Supported public fact."))
            .put("groundingChunkIndices", JSONArray().put(0))
        meta.put("groundingSupports", JSONArray().put(support))
        val result = WebResearchClient.groundedSupportText(parts, meta)
        assertNotNull(result)
        assertTrue(result!!.first.contains("Supported public fact."))
        assertFalse(result.first.contains("Unsupported claim"))
        assertEquals("https://example.org/fact", result.second.single().url)
        assertEquals(listOf("Supported public fact."), result.second.single().groundedClaims)
        assertEquals("", result.second.single().excerpt)
        support.put("groundingChunkIndices", JSONArray().put(9))
        assertNull(WebResearchClient.groundedSupportText(parts, meta))
    }

    @Test fun omegaMarketScopeCannotBeSatisfiedByUnrelatedLinks() {
        val query = "22k gold price today in Vijayawada"
        val date = "2026-12-02"
        val source = com.example.ai.WebSourceReference("Gold", "https://example.com/gold", "Public",
            "Vijayawada gold 22K 2026-12-02 ₹7,500 per gram")
        val row = com.example.ai.WebResearchResult("a", listOf(source), "Public")
        assertTrue(WebResearchClient.searchEvidenceSufficient(query, listOf(row), false, date))
        val stale = row.copy(sources = listOf(source.copy(excerpt = source.excerpt.replace(date, "2026-12-01"))))
        assertFalse(WebResearchClient.searchEvidenceSufficient(query, listOf(stale), false, date))
        assertFalse(WebResearchClient.searchEvidenceSufficient(query, listOf(row), true, date))
        assertFalse(WebResearchClient.searchEvidenceSufficient("weather in Vijayawada", listOf(row), false, date))
    }

    @Test fun researchFreshnessAndBoundedQueryVariants() {
        for (query in listOf("gold price today", "live cricket score", "ఆంధ్రప్రదేశ్‌లో ప్రస్తుతం బంగారం ధర")) {
            assertTrue(query, SmartAiTaskRouter.requiresFreshEvidence(query))
        }
        assertFalse(SmartAiTaskRouter.requiresFreshEvidence("history of India"))
        val variants = WebResearchClient.publicResearchQueries("gold price today in Guntur", "gold price today in Guntur")
        assertEquals(listOf("gold price today in Guntur", "gold price today in Guntur when:1d"), variants)
        assertEquals(1, WebResearchClient.publicResearchQueries("history of India", "history of India").size)
    }

    @Test fun comparableMarketPricesExposeConflictsWithoutAveraging() {
        val query = "24k gold price today in Guntur"
        val date = "2026-12-10"
        val a = com.example.ai.WebSourceReference("A", "https://example.com/a", "Public",
            "Guntur gold 24K 2026-12-10 ₹13,101 per gram")
        val b = a.copy(url = "https://example.org/b", excerpt = a.excerpt.replace("13,101", "13,116"))
        assertTrue(WebResearchClient.marketConflictNotice(query, listOf(a, b), date, false).contains("Conflicting"))
        assertEquals("", WebResearchClient.marketConflictNotice(query, listOf(a, b.copy(excerpt = b.excerpt.replace(date, "2026-12-09"))), date, false))
        assertEquals("", WebResearchClient.marketConflictNotice(query, listOf(a, b.copy(excerpt = b.excerpt.replace("per gram", "per 10 grams"))), date, false))
        assertEquals("", WebResearchClient.marketConflictNotice(query, listOf(a, a.copy(url = b.url)), date, false))
    }

    @Test fun deepResearchDirectPagePolicyAndEvidenceWindows() {
        assertTrue(WebResearchClient.researchDirectArticleAllowed("https://example.org/research/article"))
        for (url in listOf("http://example.org/article", "https://localhost/article",
            "https://127.0.0.1/article", "https://example.org:8443/article",
            "https://user@example.org/article", "https://example.org/article?token=test",
            "https://example.org/", "https://news.google.com/rss/articles/abc",
            "https://vertexaisearch.cloud.google.com/grounding-api-redirect/abc")) {
            assertFalse(url, WebResearchClient.researchDirectArticleAllowed(url))
        }
        val body = "A public research article describes a gold price observation with explicit date and location."
        val excerpt = WebResearchClient.articleEvidenceExcerpt("gold price research", body)
        assertNotNull(excerpt)
        assertTrue(body.contains(excerpt.orEmpty()))
        assertNull(WebResearchClient.articleEvidenceExcerpt("weather", body))
    }

    @Test fun deepResearchMergesSourcesWithoutClaimingAgreement() {
        val a = com.example.ai.WebSourceReference("A", "https://example.org/a", "Google Search")
        val b = com.example.ai.WebSourceReference("B", "https://example.net/b", "Google Search")
        val first = com.example.ai.WebResearchResult("First", listOf(a), "Google")
        val second = com.example.ai.WebResearchResult("Contrary evidence", listOf(a, b), "Google")
        assertEquals(first, WebResearchClient.combineGroundedResearch(first, first, false))
        val merged = WebResearchClient.combineGroundedResearch(first, second, false)
        assertEquals(listOf(a, b), merged.sources)
        assertTrue(merged.answerText.contains("Contrary evidence"))
        assertFalse(merged.evidenceSufficient)
        assertFalse(merged.usedDeepResearch)
    }

    @Test fun liveMarketGroundingRejectsStaleWrongScopeAndConflictingRates() {
        val query = "ఆంధ్రప్రదేశ్‌లో ప్రస్తుతం 24 క్యారెట్ల బంగారం ధర ఎంత?"
        val scope = WebResearchClient.currentMarketScope(query)
        assertNotNull(scope)
        assertEquals("Andhra Pradesh", scope!!.location)
        assertEquals("24K", scope.purity)
        val date = "2026-12-10"
        fun source(id: String, row: String) = com.example.ai.WebSourceReference(
            id, "https://example.org/$id", "Google Search", groundedClaims = listOf(row))
        val valid = source("A", "Andhra Pradesh gold 24K $date INR 13101 per gram")
        val conflict = source("B", "Andhra Pradesh gold 24K $date INR 13116 per gram")
        val stale = source("C", "Andhra Pradesh gold 24K 2026-12-09 INR 99999 per gram")
        val otherPurity = source("D", "Andhra Pradesh gold 22K $date INR 88888 per gram")
        val otherCity = source("E", "Guntur gold 24K $date INR 77777 per gram")
        val result = com.example.ai.WebResearchResult("Unfiltered answer 66666",
            listOf(valid, conflict, stale, otherPurity, otherCity), "Google")
        val checked = WebResearchClient.scopedMarketAnswer(query, result, date, false)!!
        assertTrue(checked.answerText.contains("13101"))
        assertTrue(checked.answerText.contains("13116"))
        assertTrue(checked.answerText.contains("Conflicting"))
        for (bad in listOf("99999", "88888", "77777", "66666")) assertFalse(checked.answerText.contains(bad))
        assertEquals(listOf(valid, conflict), checked.sources)
        assertFalse(checked.evidenceSufficient)
        val absent = WebResearchClient.scopedMarketAnswer(query, result.copy(sources = listOf(stale)), date, false)!!
        assertTrue(absent.answerText.contains("No cited quote"))
        assertFalse(absent.answerText.contains("99999"))
        assertNull(WebResearchClient.currentMarketScope("24k gold price today in London"))
        assertNull(WebResearchClient.currentMarketScope("gold price yesterday in Guntur"))
        assertEquals("India", WebResearchClient.currentMarketScope("ఈరోజు 24 క్యారెట్స్ గోల్డ్ ప్రైస్ ఎంత")?.location)
        assertEquals("Andhra Pradesh", WebResearchClient.currentMarketScope("ఆంధ్రప్రదేశ్ లో ప్రెసెంట్ లైవ్ గోల్డ్ రేట్ ఎంత")?.location)
        assertEquals("gram", WebResearchClient.currentMarketScope("24k gold price per gram today in Guntur")?.unit)
    }

    @Test fun marketGroundingAcceptsNaturalCitedStatementsWithoutGuessing() {
        val query = "24k gold price today in Andhra Pradesh"
        val date = "2026-12-10"
        val valid = listOf(
            "Andhra Pradesh gold 24K 2026-12-10 INR 13101 per gram",
            "The 24K gold price in Andhra Pradesh on 2026-12-10 is ₹13,101 per gram.",
            "**Andhra Pradesh gold 24K 2026-12-10 INR 13101 per gram**",
            "Andhra Pradesh 24 karat gold on 10 December 2026: ₹13,101/gram",
            "ఆంధ్రప్రదేశ్ 24 క్యారెట్ల బంగారం 2026-12-10 ₹13,101 గ్రాముకు")
        val invalid = listOf(
            "Andhra Pradesh gold 22K 2026-12-10 INR 99999 per gram",
            "Andhra Pradesh gold 24K 2026-12-09 INR 99999 per gram",
            "Guntur gold 24K 2026-12-10 INR 99999 per gram",
            "Andhra Pradesh gold 24K 2026-12-10 INR 99999 per gram or INR 88888 per gram",
            "Andhra Pradesh gold 24K yesterday INR 99999 per gram published 2026-12-10")
        fun checked(statement: String): String {
            val src = com.example.ai.WebSourceReference("Fixture", "https://example.org/rate", "Google Search", groundedClaims = listOf(statement))
            val res = com.example.ai.WebResearchResult("Not used", listOf(src), "Google")
            return WebResearchClient.scopedMarketAnswer(query, res, date, false)!!.answerText
        }
        valid.forEach { assertTrue(it, checked(it).contains("13101")) }
        invalid.forEach { assertFalse(it, checked(it).contains("99999")) }
    }

    @Test fun externalResearchProvidersAreOptInAndBounded() {
        val settings = com.example.data.OmegaSettings()
        assertFalse(settings.externalResearchEnabled)
        assertTrue(WebResearchClient.externalResearchKeys(settings).isEmpty())
        val key = "test-key-1234567890"
        val configured = settings.copy(researchExaKey = key, researchTavilyKey = key,
            researchFirecrawlKey = key, researchSerpApiKey = key)
        assertEquals(listOf("Exa", "Tavily", "Firecrawl", "SerpApi"),
            WebResearchClient.externalResearchKeys(configured).map { it.first })
        val exa = WebResearchClient.externalResearchRequest("Exa", key, "gold price in India")!!
        assertEquals("api.exa.ai", exa.url.host)
        assertEquals(key, exa.header("x-api-key"))
        val tavily = WebResearchClient.externalResearchRequest("Tavily", key, "weather in Guntur")!!
        assertEquals("Bearer " + key, tavily.header("Authorization"))
        assertEquals("api.firecrawl.dev", WebResearchClient.externalResearchRequest("Firecrawl", key, "public news")!!.url.host)
        assertEquals("serpapi.com", WebResearchClient.externalResearchRequest("SerpApi", key, "public news")!!.url.host)
        assertNull(WebResearchClient.externalResearchRequest("Other", key, "public news"))
        assertNull(WebResearchClient.externalResearchRequest("Exa", key, "my password"))
        assertNull(WebResearchClient.externalResearchRequest("Exa", "bad\nkey", "public news"))
        assertEquals(0, WebResearchClient.externalMonthlyLimit("Unknown"))
        assertTrue(WebResearchClient.externalMonthlyLimit("Firecrawl") < 500)
    }

    @Test fun externalResearchResponseKeepsOnlyPairedPublicSources() {
        val safe = JSONObject().put("title", "Source").put("url", "https://example.org/news")
            .put("text", "Relevant public news information from the publisher.")
        val unsafe = JSONObject().put("title", "Private").put("url", "http://127.0.0.1/a")
            .put("text", "This private source should never be returned.")
        val json = JSONObject().put("results", JSONArray().put(safe).put(unsafe))
        val result = WebResearchClient.parseExternalResearchResponse("Exa", "public news", json)
        assertEquals(1, result.size)
        assertEquals("https://example.org/news", result.single().url)
        assertEquals("Exa", result.single().provider)
        assertTrue(result.single().excerpt.contains("public news"))
        val serp = JSONObject().put("organic_results", JSONArray().put(JSONObject()
            .put("title", "Report").put("link", "https://example.com/report")
            .put("snippet", "Public report about the current news.")))
        assertEquals("SerpApi", WebResearchClient.parseExternalResearchResponse("SerpApi", "public news", serp).single().provider)
        val fire = JSONObject().put("data", JSONObject().put("web", JSONArray().put(JSONObject()
            .put("title", "Report").put("url", "https://example.com/report")
            .put("markdown", "Public report about the current news."))))
        assertEquals("Firecrawl", WebResearchClient.parseExternalResearchResponse("Firecrawl", "public news", fire).single().provider)
        assertTrue(WebResearchClient.parseExternalResearchResponse("Exa", "my password", json).isEmpty())
    }

    @Test fun saturatedQuotaHasStrongerRankingPenalty() {
        val policy = com.example.ai.GeminiModelSelectionPolicy
        assertEquals(0.0, policy.quotaRankingPenalty(0.0), 0.0)
        assertTrue(policy.quotaRankingPenalty(1.0) > policy.quotaRankingPenalty(0.8))
        assertEquals(policy.quotaRankingPenalty(1.0), policy.quotaRankingPenalty(Double.NaN), 0.0)
    }

    @Test fun privateCodeAndPaymentNotificationsStayPrivate() {
        assertEquals(com.example.control.PrivatePriorityAlert.VERIFICATION,
            com.example.control.PrivatePriorityAlert.classify("Security code", "Use 123456 to sign in"))
        assertEquals(com.example.control.PrivatePriorityAlert.FINANCIAL,
            com.example.control.PrivatePriorityAlert.classify("Payment successful", "Your receipt is ready"))
    }

    @Test fun structuredDirectAnswerRequiresKnownWeatherSource() {
        val source = com.example.ai.WebSourceReference(
            "Vijayawada weather (Open-Meteo)",
            "https://api.open-meteo.com/v1/forecast?latitude=16.5&longitude=80.6",
            "Open-Meteo",
            "Model-based current conditions at 2026-12-02T02:00 Asia/Kolkata: temperature_2m: 25.0 °C. Data: Open-Meteo."
        )
        val answer = WebResearchClient.structuredWeatherAnswer("weather in Vijayawada", "weather in Vijayawada", listOf(source))
        assertTrue(answer.orEmpty().contains("25.0 °C"))
        assertTrue(answer.orEmpty().contains(source.url))
        assertTrue(answer.orEmpty().contains("2026-12-02T02:00"))
        assertEquals(null, WebResearchClient.structuredWeatherAnswer("gold price today", "gold price today", listOf(source)))
        assertEquals(null, WebResearchClient.structuredWeatherAnswer("weather in Vijayawada", "weather in Vijayawada", listOf(source.copy(provider = "Google"))))
        assertEquals(null, WebResearchClient.structuredWeatherAnswer("weather in Vijayawada", "weather in Vijayawada", listOf(source.copy(url = "https://example.org/v1/forecast"))))
        assertTrue(WebResearchClient.searchEngineOrder("latest cricket score today").contains("Google News RSS"))
    }

    @Test fun nativeUtilitiesAndMarketSearchRemainBounded() {
        assertEquals("2 km ≈ 2000 m", com.example.ai.OfflineUnitConverter.answer("2 km to m"))
        assertEquals("12 * 3 = 36", com.example.ai.OfflineUnitConverter.answer("calculate 12 * 3"))
        assertEquals("Division by zero is undefined.", com.example.ai.OfflineUnitConverter.answer("calculate 12 / 0"))
        assertNull(com.example.ai.OfflineUnitConverter.answer("delete files"))
        assertTrue(WebResearchClient.searchEngineOrder("బంగారం ధర").contains("Google News RSS"))
        val source = com.example.ai.WebSourceReference("Definition", "https://en.wikipedia.org/wiki/Example", "Wikipedia")
        assertEquals(900_000L, WebResearchClient.searchCacheTtlMs("define example", listOf(source)))
        assertEquals(60_000L, WebResearchClient.searchCacheTtlMs("gold price today", listOf(source)))
        assertTrue(WebResearchClient.marketExcerptScore("gold price today", "22K gold ₹7,500 per gram") >
            WebResearchClient.marketExcerptScore("gold price today", "Gold market news"))
    }

    @Test fun networkAdministrationReportUsesOnlyLocalBoundedEvidence() {
        val q = com.example.ai.PhoneHealthQuery.Companion
        assertEquals(com.example.ai.PhoneHealthQuery.NETWORK_ADMIN, q.parse("network diagnostics"))
        assertEquals(com.example.ai.PhoneHealthQuery.NETWORK_ADMIN, q.parse("Hey Friday, private dns status"))
        assertEquals(com.example.ai.PhoneHealthQuery.NETWORK_ADMIN, q.parse("jarvis network usage"))
        assertNull(q.parse("network diagnostics and disable vpn"))
        assertTrue(SmartAiTaskRouter.requiresPriorityLocalRoute("network diagnostics"))
        val report = com.example.ai.PhoneHealthAdvice.networkAdminReport(com.example.ai.NetworkAdminReading(
            transport = "Wi-Fi", validated = true, vpn = false, privateDns = true,
            downlinkKbps = 10000, receivedBytes = 1048576L,
            internetCapability = true, captivePortal = false, dnsServerCount = 2,
            ipv4DefaultRoute = true), false)
        assertTrue(report.contains("Internet validated by Android: Yes"))
        assertTrue(report.contains("Private DNS active: Yes"))
        assertTrue(report.contains("Active network VPN transport: No"))
        assertTrue(report.contains("10000 kbps down, Unknown up"))
        assertTrue(report.contains("1.00 MiB received, Unknown sent"))
        assertTrue(report.contains("not measured speed"))
        assertTrue(report.contains("Internet capability: Yes"))
        assertTrue(report.contains("Captive portal reported: No"))
        assertTrue(report.contains("Visible DNS server count: 2"))
        assertTrue(report.contains("IPv4 default route: Yes"))
        assertTrue(report.contains("IPv6 default route: Unknown"))
        assertEquals(com.example.ai.PhoneHealthQuery.NETWORK_ADMIN, q.parse("captive portal status"))
        assertEquals(com.example.ai.PhoneHealthQuery.NETWORK_ADMIN, q.parse("network route status"))
        assertTrue(report.contains("other apps' traffic not inspected"))
    }

    @Test fun workspaceReportDoesNotClaimIndependentDisplayControl() {
        val q = com.example.ai.PhoneHealthQuery.Companion
        assertEquals(com.example.ai.PhoneHealthQuery.WORKSPACE, q.parse("workspace status"))
        assertEquals(com.example.ai.PhoneHealthQuery.WORKSPACE, q.parse("Hey Friday, hardware shortcut status"))
        assertNull(q.parse("workspace status and launch apps"))
        assertTrue(SmartAiTaskRouter.requiresPriorityLocalRoute("workspace status"))
        val report = com.example.ai.PhoneHealthAdvice.workspaceReport(com.example.ai.WorkspaceReading(
            visibleDisplays = 2, secondaryDisplays = 1, keyboards = 1, keyFilterConfigured = true,
            deliveredAbortPresses = 3L, enabledInputMethods = 2, assistantAssociations = 0), false)
        assertTrue(report.contains("Secondary displays: 1"))
        assertTrue(report.contains("Non-virtual game controllers: Unknown"))
        assertTrue(report.contains("delivery not verified"))
        assertTrue(report.contains("Delivered volume-down abort presses in this process: 3"))
        assertTrue(report.contains("Enabled system input methods: 2"))
        assertTrue(report.contains("JARVIS companion associations: 0"))
        assertTrue(report.contains("does not verify connectivity"))
        assertTrue(report.contains("No JARVIS input method is registered"))
        assertEquals(com.example.ai.PhoneHealthQuery.WORKSPACE, q.parse("keyboard readiness"))
        assertEquals(com.example.ai.PhoneHealthQuery.WORKSPACE, q.parse("companion association status"))
        assertTrue(report.contains("No independent virtual workspace was created"))
    }

    @Test fun maintenanceSummaryUsesBoundedEvidenceWithoutExposingLogs() {
        val q = com.example.ai.PhoneHealthQuery.Companion
        assertEquals(com.example.ai.PhoneHealthQuery.MAINTENANCE, q.parse("maintenance report"))
        assertEquals(com.example.ai.PhoneHealthQuery.MAINTENANCE, q.parse("Hey Friday, jarvis error summary"))
        assertEquals(com.example.ai.PhoneHealthQuery.MAINTENANCE, q.parse("మెయింటెనెన్స్ రిపోర్ట్"))
        assertNull(q.parse("maintenance report and delete files"))
        assertTrue(SmartAiTaskRouter.requiresPriorityLocalRoute("maintenance report"))
        val report = com.example.ai.PhoneHealthAdvice.maintenanceReport(com.example.ai.MaintenanceReading(
            recordedFailures = 4, recentHttpFailures = 2, writeSettingsGranted = false,
            accessibilityConnected = true), false)
        assertTrue(report.contains("Retained in-memory failure records: 4"))
        assertTrue(report.contains("HTTP 4xx/5xx records in that window: 2"))
        assertTrue(report.contains("Modify system settings access: No"))
        assertTrue(report.contains("Usage Access: Unknown"))
        assertTrue(report.contains("not a lifetime crash count"))
        assertTrue(report.contains("No settings changed"))
    }

    @Test fun flatZipPolicyRejectsTraversalAndOversize() {
        val policy = com.example.ui.SelectedDocumentPolicy
        fun zip(name: String, bytes: ByteArray): ByteArray {
            val output = java.io.ByteArrayOutputStream()
            java.util.zip.ZipOutputStream(output).use { z ->
                z.putNextEntry(java.util.zip.ZipEntry(name))
                z.write(bytes)
                z.closeEntry()
            }
            return output.toByteArray()
        }
        val data = "hello".toByteArray()
        val result = policy.readFlatZip(zip("report.txt", data)).single()
        assertEquals("report.txt", result.first)
        assertArrayEquals(data, result.second)
        assertTrue(runCatching { policy.readFlatZip(zip("../bad.txt", data)) }.isFailure)
        assertTrue(runCatching { policy.readFlatZip(zip("nested/bad.txt", data)) }.isFailure)
        assertTrue(runCatching { policy.readFlatZip(zip("large.txt", ByteArray(policy.FILE_LIMIT + 1))) }.isFailure)
        assertTrue(runCatching { policy.readFlatZip(byteArrayOf(1, 2, 3)) }.isFailure)
    }

    @Test fun selectedDocumentWorkspacePolicyIsBounded() {
        val p = com.example.ui.SelectedDocumentPolicy
        assertEquals("report.pdf", p.safeName("report.pdf"))
        assertNull(p.safeName("../secret"))
        assertNull(p.safeName("bad\\name"))
        assertNull(p.safeName("x".repeat(101)))
        val rows = listOf(
            com.example.ui.SelectedDocumentPolicy.Entry("report.pdf", 2048L, false),
            com.example.ui.SelectedDocumentPolicy.Entry("REPORT.PDF", 2048L, false),
            com.example.ui.SelectedDocumentPolicy.Entry("large.zip", 2097152L, false),
            com.example.ui.SelectedDocumentPolicy.Entry("folder", null, true))
        assertEquals(2, p.matches(rows, "", false, true).size)
        assertEquals("large.zip", p.matches(rows, "", true, false).single().name)
        assertEquals(2, p.matches(rows, "report", false, false).size)
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", p.hash("abc".toByteArray()))
        assertNotNull(p.parseRestore("""{"schema":1,"renderQuality":"ADAPTIVE","intelligenceMode":"SMART"}"""))
        assertNull(p.parseRestore("""{"schema":1,"renderQuality":"ADAPTIVE","intelligenceMode":"SMART","token":"secret"}"""))
        assertNull(p.parseRestore("""{"schema":1,"renderQuality":"UNKNOWN","intelligenceMode":"SMART"}"""))
    }

    @Test fun selectedFileMetadataIsBoundedAndDoesNotClaimContentInspection() {
        val summary = com.example.ui.selectedFileSummary("report.pdf", 2048L, "application/pdf")
        assertTrue(summary.contains("2048 bytes"))
        assertTrue(summary.contains("file contents not read"))
        val unknown = com.example.ui.selectedFileSummary(null, -1L, null)
        assertTrue(unknown.contains("Size: Unknown"))
        val bounded = com.example.ui.selectedFileSummary("x".repeat(500) + "\nsecret", null, "text/plain")
        assertFalse(bounded.contains("secret"))
        assertTrue(bounded.length < 300)
    }

    @Test fun sectionFiveStorageAndDiagnosticReportsAreLocalAndTruthful() {
        val q = com.example.ai.PhoneHealthQuery.Companion
        val advice = com.example.ai.PhoneHealthAdvice
        assertEquals(com.example.ai.PhoneHealthQuery.STORAGE, q.parse("storage report"))
        assertEquals(com.example.ai.PhoneHealthQuery.DIAGNOSTICS, q.parse("Hey Friday, system diagnostics"))
        assertEquals(com.example.ai.PhoneHealthQuery.STORAGE, q.parse("స్టోరేజ్ స్టేటస్"))
        assertNull(q.parse("storage report and delete files"))
        assertTrue(SmartAiTaskRouter.requiresPriorityLocalRoute("system diagnostics"))
        val reading = com.example.ai.PhoneHealthReading(storageAvailableMb = 1024L, storageTotalMb = 4096L,
            diagnostics = com.example.ai.DiagnosticReading(elapsedCpuMs = 12000L, processPssKb = 2048, micPermission = true))
        val storage = advice.render(com.example.ai.PhoneHealthQuery.STORAGE, reading, false)
        assertTrue(storage.contains("Available 1.00 GiB"))
        assertTrue(storage.contains("Used or reserved 3.00 GiB"))
        assertTrue(storage.contains("No files scanned or deleted"))
        val diag = advice.render(com.example.ai.PhoneHealthQuery.DIAGNOSTICS, reading, false)
        assertTrue(diag.contains("12 s"))
        assertTrue(diag.contains("2.0 MiB"))
        assertTrue(diag.contains("Microphone permission: Yes"))
        assertTrue(diag.contains("Camera permission: Unknown"))
        assertTrue(advice.render(com.example.ai.PhoneHealthQuery.STORAGE, com.example.ai.PhoneHealthReading(), false).contains("Unknown"))
    }

    @Test fun localPhoneHealthCommandsAreExactAndNeverInventReadings() {
        val q = com.example.ai.PhoneHealthQuery.Companion
        val advice = com.example.ai.PhoneHealthAdvice
        assertEquals(com.example.ai.PhoneHealthQuery.HARDWARE, q.parse("hardware status"))
        assertEquals(com.example.ai.PhoneHealthQuery.HARDWARE, q.parse("Hey Friday, sensor status"))
        assertEquals(com.example.ai.PhoneHealthQuery.HARDWARE, q.parse("డిస్ప్లే స్టేటస్"))
        assertNull(q.parse("do not report hardware status"))
        assertNull(q.parse("hardware status and delete files"))
        assertTrue(SmartAiTaskRouter.requiresPriorityLocalRoute("hardware status"))
        val hardware = com.example.ai.PhoneHealthReading(hardware = com.example.ai.HardwareStatusReading(
            accelerometer = true, gyroscope = false, displayWidth = 1080, displayHeight = 2400,
            refreshRate = 60f, rotationEnabled = false, screenTimeoutMs = 30000, powerSource = "USB power"))
        val report = advice.render(com.example.ai.PhoneHealthQuery.HARDWARE, hardware, false)
        assertTrue(report.contains("1080 x 2400, 60.0 Hz"))
        assertTrue(report.contains("Accelerometer: Available"))
        assertTrue(report.contains("Gyroscope: Not available"))
        assertTrue(report.contains("Ambient light: Unknown"))
        assertTrue(report.contains("USB power"))
        assertTrue(report.contains("live sensor values not sampled"))
        assertTrue(advice.render(com.example.ai.PhoneHealthQuery.HARDWARE, com.example.ai.PhoneHealthReading(), false).contains("Unknown"))
        assertEquals(com.example.ai.PhoneHealthQuery.HEALTH, q.parse("check phone health"))
        assertEquals(com.example.ai.PhoneHealthQuery.HEAT, q.parse("phone temperature"))
        assertEquals(com.example.ai.PhoneHealthQuery.NETWORK, q.parse("network health"))
        assertEquals(com.example.ai.PhoneHealthQuery.BATTERY_SAVING, q.parse("battery optimization"))
        assertEquals(com.example.ai.PhoneHealthQuery.USAGE, q.parse("app usage"))
        assertEquals(com.example.ai.PhoneHealthQuery.PROCESS_USAGE, q.parse("jarvis process usage"))
        assertEquals(com.example.ai.PhoneHealthQuery.PROCESS_USAGE, q.parse("jarvis usage"))
        assertEquals(com.example.ai.PhoneHealthQuery.PROCESS_USAGE, q.parse("జార్విస్ యూసేజ్"))
        assertEquals(com.example.ai.PhoneHealthQuery.PROCESS_USAGE, q.parse("Hey JARVIS, process usage"))
        assertEquals(com.example.ai.PhoneHealthQuery.USAGE, q.parse("Hey Friday, app usage report"))
        assertEquals(com.example.ai.PhoneHealthQuery.HEALTH, q.parse("JARVIS, please check phone health"))
        assertNull(q.parse("jarvis do not report app usage"))
        assertNull(q.parse("jarvis process usage and delete files"))
        assertNull(q.parse("do not report app usage"))
        val usage = advice.usageReport(listOf("YouTube" to 120_000L, "Browser" to 30_000L, "Invalid" to -1L), false)
        assertTrue(usage.contains("not exact screen time"))
        assertTrue(usage.contains("YouTube: 2 min"))
        assertTrue(usage.contains("Browser: under 1 minute"))
        assertFalse(usage.contains("Invalid"))
        assertEquals(com.example.ai.PhoneHealthQuery.PRIORITY_NOTIFICATIONS, q.parse("priority notifications"))
        assertEquals(com.example.ai.PhoneHealthQuery.CHARGING, q.parse("charging advice"))
        assertEquals(com.example.ai.PhoneHealthQuery.EMERGENCY_INFO, q.parse("offline emergency info"))
        assertEquals(com.example.ai.PhoneHealthQuery.HEALTH, q.parse("ఫోన్ హెల్త్"))
        assertNull(q.parse("do not check phone health"))
        assertNull(q.parse("call emergency services"))
        assertNull(q.parse("phone health and delete files"))
        val unknown = advice.render(com.example.ai.PhoneHealthQuery.HEALTH, com.example.ai.PhoneHealthReading(), false)
        assertTrue(unknown.contains("Unknown"))
        assertFalse(unknown.contains("100%"))
        val hot = com.example.ai.PhoneHealthReading(batteryPercent = 25, batteryTemperatureC = 46.0, network = "Wi-Fi (Unvalidated)")
        assertTrue(advice.render(com.example.ai.PhoneHealthQuery.HEAT, hot, false).contains("High heat"))
        assertTrue(advice.render(com.example.ai.PhoneHealthQuery.NETWORK, hot, false).contains("not validated"))
        assertTrue(advice.render(com.example.ai.PhoneHealthQuery.USAGE, hot, false).contains("not screen time"))
        assertTrue(advice.emergencyInfo(false).contains("112"))
        assertTrue(advice.emergencyInfo(false).contains("no call was placed"))
    }

}
