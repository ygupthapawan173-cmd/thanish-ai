package com.example

import com.example.ai.SmartModelPolicy as P
import com.example.data.IntelligenceMode
import org.junit.Assert.*
import org.junit.Test

class SmartModelPolicyTest {
    private val catalog = listOf(
        P.Model("gemini-4-hydrogen", true, true, 0.0, 0.0),
        P.Model("gemini-4-carbon", true, true, 0.0, 0.0),
        P.Model("gpt-6.2-astra", false, true, 5.0, 15.0),
        P.Model("gemini-3.8-live"),
        P.Model("anthropic/claude-sonnet", true, true, 2.0, 5.0)
    )

    @Test fun classifiesTasksAndExcludesThirdPartyOrAudioModels() {
        assertEquals(P.Task.CODE, P.task("Kotlin code debug", false))
        assertEquals(P.Task.REASONING, P.task("Calculate 85 - 32", false))
        assertEquals(P.Task.VISION, P.task("describe", true))
        assertEquals(P.Task.CHAT, P.task("hello", false))

        assertFalse(P.eligible(catalog[3], P.Task.CHAT))
        assertFalse(P.eligible(catalog[4], P.Task.CHAT))
        assertFalse(P.eligible(catalog[2], P.Task.VISION))
    }

    @Test fun routesFastSmartDeepModesWithFreePriority() {
        assertEquals("gemini-4-hydrogen", P.rank(catalog, P.Task.CHAT, IntelligenceMode.FAST, "").first().id)
        assertEquals("gemini-4-hydrogen", P.rank(catalog, P.Task.REASONING, IntelligenceMode.DEEP, "").first().id)
        assertFalse(P.eligible(catalog[1], P.Task.REASONING))
        // Retired providers remain excluded even when the legacy paid preference is set.
        assertFalse(P.eligible(catalog[2], P.Task.REASONING))
        val ranked = P.rank(catalog, P.Task.REASONING, IntelligenceMode.DEEP, "gpt-6.2-astra", freePriority = false)
        assertEquals(listOf("gemini-4-hydrogen"), ranked.map { it.id })
        assertTrue(P.rank(listOf(catalog[2]), P.Task.CHAT, IntelligenceMode.SMART, "gpt-6.2-astra", freePriority = false).isEmpty())
    }

    @Test fun discoveredFreeModelsAreNotTruncatedOrMixedWithVoice() {
        val expected = listOf("gemini-3.5-flash-lite", "gemini-3.1-flash-lite", "gemma-4-31b", "gemma-4-26b", "gemini-4-hydrogen", "gemini-3.8-flash", "gemini-3.6-flash", "gemini-3-flash", "gemini-2.5-flash", "gemini-2.5-flash-lite")
        val catalog = expected.reversed() + listOf("gemini-4-carbon", "gemini-3.8-live", "gemini-3.8-flash-tts")
        val policy = com.example.ai.GeminiModelSelectionPolicy
        assertEquals(expected, policy.orderedFreeQueue(catalog))
        assertTrue(expected.all { policy.isFreeTextModel(it) })
        assertTrue(policy.buildCandidates(expected.first(), catalog).containsAll(expected))
        assertFalse(policy.isProjectWideQuota("Quota exceeded. Check your plan and billing details."))
        assertTrue(policy.isProjectWideQuota("HTTP 429 project-wide"))
    }
    @Test fun accountBudgetsAndModalityRouting() {
        val policy = com.example.ai.GeminiModelSelectionPolicy
        val budget = com.example.ai.GeminiModelSelectionPolicy.RequestBudget()
        val now = java.time.Instant.parse("2026-11-30T08:01:00Z").toEpochMilli()
        repeat(15) { assertTrue(budget.reserve("gemini-3.5-flash-lite", 100, now)) }
        assertFalse(budget.reserve("gemini-3.5-flash-lite", 100, now))
        assertTrue(budget.reserve("gemini-3.1-flash-lite", 100, now))
        assertTrue(budget.reserve("gemini-3.5-flash-lite", 100, now + 60_000L))
        assertFalse(budget.reserve("gemma-4-31b-it", 16_001, now))
        assertTrue(budget.reserve("gemma-4-31b-it", 12_000, now))
        assertFalse(budget.reserve("gemma-4-31b", 4_001, now))
        val tts = com.example.ai.GeminiModelSelectionPolicy.RequestBudget()
        repeat(10) { assertTrue(tts.reserve("gemini-3.8-flash-tts", 100, now + it * 60_000L)) }
        assertFalse(tts.reserve("gemini-3.8-flash-tts", 100, now + 600_000L))
        assertTrue(tts.reserve("gemini-3.8-flash-tts", 100, now + 86_400_000L))
        val searchCatalog = listOf("gemini-3.5-flash-lite", "gemma-4-31b-it", "gemini-2.5-flash-lite", "gemini-2.5-flash")
        assertEquals(listOf("gemini-2.5-flash-lite"), policy.searchQueue(searchCatalog, false))
        assertEquals(listOf("gemini-3.5-flash-lite", "gemini-2.5-flash", "gemini-2.5-flash-lite"), policy.searchQueue(searchCatalog, true))
        assertTrue(policy.searchQueue(listOf("gemini-3.5-flash-lite", "gemma-4-31b-it"), false).isEmpty())
        assertEquals(listOf("gemini-3.8-live", "gemini-3.8-live-extended-thinking"), policy.liveQueue(listOf("gemini-3.5-transcribe-live", "gemini-3.8-live-extended-thinking", "gemini-3.8-live")))
        assertEquals(listOf("gemini-3.8-flash-lite-tts", "gemini-2.5-flash-preview-tts"), policy.ttsQueue(listOf("gemini-2.5-flash-preview-tts", "gemini-3.8-flash-lite-tts")))
    }
    @Test fun searchUsesTextBudgetAndExcludesNonGroundingModels() {
        val policy = com.example.ai.GeminiModelSelectionPolicy
        val budget = com.example.ai.GeminiModelSelectionPolicy.RequestBudget()
        val now = java.time.Instant.parse("2026-11-30T08:01:00Z").toEpochMilli()
        assertFalse(budget.reserveSearch("gemini-3.5-flash-lite", 100, now))
        repeat(15) { assertTrue(budget.reserveSearch("gemini-3.5-flash-lite", 100, now, allowPaid = true)) }
        assertFalse(budget.reserve("gemini-3.5-flash-lite", 100, now))
        assertFalse(budget.reserveSearch("gemma-4-31b-it", 100, now, allowPaid = true))
        repeat(10) { assertTrue(budget.reserveSearch("gemini-2.5-flash-lite", 100, now)) }
        assertFalse(budget.reserveSearch("gemini-2.5-flash-lite", 100, now))
        assertFalse(budget.reserveSearch("gemini-2.5-flash", 100, now))
        assertTrue(budget.reserveSearch("gemini-2.5-flash-lite", 100, now + 60_000L))
        assertTrue(policy.isZeroQuota("deep-research-any-preview"))
        assertTrue(policy.isZeroQuota("computer-use-any-preview"))
        assertTrue(policy.isZeroQuota("lyria-3-any-preview"))
        assertTrue(policy.buildCandidates("gemini-4-carbon", listOf("gemini-4-carbon", "gemini-unknown-pro")).isEmpty())
    }
    @Test fun freeGroundingDailyCapLeavesSeparateTextBudget() {
        val budget = com.example.ai.GeminiModelSelectionPolicy.RequestBudget()
        val now = java.time.Instant.parse("2026-11-30T08:01:00Z").toEpochMilli()
        repeat(20) { assertTrue(budget.reserveSearch("gemini-2.5-flash-lite", 100, now + it * 60_001L)) }
        val after = now + 21 * 60_001L
        assertFalse(budget.reserveSearch("gemini-2.5-flash-lite", 100, after))
        assertFalse(budget.reserveSearch("gemini-3.5-flash-lite", 100, after))
        assertTrue(budget.reserve("gemma-4-26b-a4b-it", 100, after))
        assertTrue(budget.reserve("gemini-3.5-flash-lite", 100, after))
        assertTrue(budget.reserveSearch("gemini-2.5-flash-lite", 100, now + 86_400_000L))
    }

    @Test fun persistedModelBudgetSurvivesRestartAndResetsAtPacificMidnight() {
        val policy = com.example.ai.GeminiModelSelectionPolicy
        val now = java.time.Instant.parse("2026-11-30T08:01:00Z").toEpochMilli()
        var stored = ""
        val budget = com.example.ai.GeminiModelSelectionPolicy.RequestBudget()
        budget.attach({ stored }, { stored = it; true })
        repeat(10) { assertTrue(budget.reserve("gemini-3.8-flash-tts", 100, now + it * 60_000L)) }
        val restored = com.example.ai.GeminiModelSelectionPolicy.RequestBudget()
        restored.attach({ stored }, { stored = it; true })
        assertFalse(restored.reserve("gemini-3.8-flash-tts", 100, now + 600_000L))
        assertTrue(restored.reserve("gemini-3.8-flash-tts", 100, now + 86_400_000L))
        assertEquals(8, policy.requestedSearchOrder.size)
        assertEquals(1, policy.freeSearchOrder.size)
        assertEquals(500, policy.SEARCH_DAILY_LIMIT)
        assertEquals(10, policy.requestedFreeOrder.size)
    }
    @Test fun modelSpecificErrorsCanFailOverWithoutTreatingInvalidKeysAsModels() {
        val compatibility = com.example.ai.GeminiCompatibility
        assertTrue(compatibility.tryAnotherTextModel("HTTP 403: Permission denied for this model"))
        assertTrue(compatibility.tryAnotherTextModel("HTTP 400: Model does not support generateContent"))
        assertTrue(compatibility.tryAnotherTextModel("HTTP 404: Model unavailable"))
        assertTrue(compatibility.tryAnotherTextModel("HTTP 429: Quota exceeded"))
        assertTrue(compatibility.tryAnotherTextModel("Empty Gemini model response"))
        assertFalse(compatibility.tryAnotherTextModel("HTTP 401: Invalid API key"))
        assertFalse(compatibility.tryAnotherTextModel("HTTP 403: API key not valid for model access"))
        assertFalse(compatibility.tryAnotherTextModel("HTTP 403: Billing disabled for model access"))
        assertFalse(compatibility.tryAnotherTextModel("HTTP 400: Invalid request"))
        assertFalse(compatibility.tryAnotherTextModel("Gemini response blocked by provider policy"))
    }

    @Test fun freeModelQueueSkipsExhaustedAndUndiscoveredModels() {
        val policy = com.example.ai.GeminiModelSelectionPolicy
        val budget = com.example.ai.GeminiModelSelectionPolicy.RequestBudget()
        val now = 1_800_000_000_000L
        val queue = policy.orderedFreeQueue(listOf("gemini-3.5-flash-lite", "gemini-3.1-flash-lite", "gemma-4-31b", "gemini-4-carbon"))
        repeat(15) { assertTrue(budget.reserve(queue[0], 100, now)) }
        assertEquals("gemini-3.1-flash-lite", queue.firstOrNull { budget.reserve(it, 100, now) })
        repeat(14) { assertTrue(budget.reserve(queue[1], 100, now)) }
        assertEquals("gemma-4-31b", queue.firstOrNull { budget.reserve(it, 100, now) })
        assertEquals("gemini-3.5-flash-lite", queue.firstOrNull { budget.reserve(it, 100, now + 60_001L) })
        assertFalse(queue.contains("gemini-4-carbon"))
    }

    @Test fun realGemma26bIdAndLegacyQuotaAreCompatible() {
        val policy = com.example.ai.GeminiModelSelectionPolicy
        assertEquals("gemma-4-26b-a4b-it", policy.canonical("gemma-4-26b-it"))
        assertEquals(listOf("gemma-4-26b-a4b-it"), policy.orderedFreeQueue(listOf("models/gemma-4-26b-a4b-it", "gemma-4-26b-it")))
        assertTrue(policy.isFreeTextModel("gemma-4-26b-a4b-it"))
        val budget = com.example.ai.GeminiModelSelectionPolicy.RequestBudget()
        val now = System.currentTimeMillis()
        var stored = org.json.JSONObject().put("models", org.json.JSONObject().put("gemma-4-26b-it",
            org.json.JSONObject().put("day", java.time.Instant.ofEpochMilli(now).atZone(java.time.ZoneId.of("America/Los_Angeles")).toLocalDate().toEpochDay()).put("requests", 14400))).toString()
        budget.attach({ stored }, { stored = it; true })
        assertFalse(budget.reserve("gemma-4-26b-a4b-it", 100, now))
        budget.markProviderCooldown("gemini-3.5-flash-lite", now, 60_000L)
        val restored = com.example.ai.GeminiModelSelectionPolicy.RequestBudget()
        restored.attach({ stored }, { stored = it; true })
        assertFalse(restored.reserve("gemini-3.5-flash-lite", 100, now))
        assertTrue(restored.reserve("gemini-3.1-flash-lite", 100, now))
        assertTrue(restored.reserve("gemini-3.5-flash-lite", 100, now + 60_001L))
        assertTrue(com.example.ai.GeminiCompatibility.tryAnotherTextModel("Incomplete Gemini stream"))
        assertTrue(com.example.ai.GeminiCompatibility.tryAnotherTextModel("Invalid Gemini stream frame"))
        assertFalse(com.example.ai.GeminiCompatibility.tryAnotherTextModel("Gemini response blocked by provider policy"))
    }

    @Test fun documentedPreviewIdsUseOneQuotaAndRespectLiveSelection() {
        val policy = com.example.ai.GeminiModelSelectionPolicy
        assertEquals(listOf("gemini-3-flash-preview"), policy.orderedFreeQueue(listOf("gemini-3-flash", "models/gemini-3-flash-preview")))
        assertEquals(listOf("gemini-3.1-flash-tts-preview"), policy.ttsQueue(listOf("gemini-3.1-flash-tts-preview")))
        assertEquals(listOf("gemini-3.1-flash-live-preview", "gemini-3.8-live"),
            policy.liveQueue(listOf("gemini-3.8-live", "gemini-3.1-flash-live-preview"), "gemini-3-flash-live"))
        val budget = com.example.ai.GeminiModelSelectionPolicy.RequestBudget()
        val now = System.currentTimeMillis()
        repeat(5) { assertTrue(budget.reserve("gemini-3-flash-preview", 100, now)) }
        assertFalse(budget.reserve("gemini-3-flash", 100, now))
        var stored = ""
        budget.attach({ stored }, { stored = it; true })
        budget.markProviderCooldown("gemini-3.1-flash-tts-preview", now, 60_000L)
        val restored = com.example.ai.GeminiModelSelectionPolicy.RequestBudget()
        restored.attach({ stored }, { stored = it; true })
        assertTrue(restored.providerBlocked("gemini-3.1-flash-tts", now))
        assertFalse(restored.providerBlocked("gemini-3.8-flash-tts", now))
        assertFalse(policy.runtimeEligible("gemini-2.5-flash", 1796083200000L))
        assertTrue(policy.runtimeEligible("gemini-2.5-flash-lite", 1796083200000L))
    }

    @Test fun retryOnlyKnownRecoverableStatuses() {
        assertTrue(P.mayTryAnother(429))
        assertTrue(P.mayTryAnother(404))
        assertTrue(P.mayTryAnother(503))
        for (status in listOf(400, 401, 402, 403)) assertFalse(P.mayTryAnother(status))
    }
}
