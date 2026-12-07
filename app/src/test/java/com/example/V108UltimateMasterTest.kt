package com.example

import com.example.ai.KnowledgeDomain
import com.example.ai.MasterAiBrain
import com.example.ai.RouteTarget
import com.example.ai.SmartAiTaskRouter
import com.example.autonomous.ReleaseVoiceAction
import com.example.autonomous.VoiceUpgradeIntentParser
import com.example.data.AiProvider
import com.example.data.IntelligenceMode
import com.example.voice.VoiceResponseCache
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class V108UltimateMasterTest {

    @Test
    fun masterAiBrainClassifiesBilingualDomainsAndModes() {
        val telugu = MasterAiBrain.classifyAndPlan("తెలుగులో ఈ రోజు వాతావరణం చెప్పు", IntelligenceMode.SMART)
        assertEquals("te-IN", telugu.responseLanguage)
        assertTrue(telugu.requiresWebSearch)

        val coding = MasterAiBrain.classifyAndPlan("Debug Kotlin coroutine deadlock", IntelligenceMode.SMART)
        assertEquals(KnowledgeDomain.PROGRAMMING, coding.domain)
        assertEquals(IntelligenceMode.DEEP, coding.intelligenceMode)
    }

    @Test
    fun smartAiTaskRouterEnforcesPriorityAndPaidGuard() {
        val dailyPlan = MasterAiBrain.classifyAndPlan("What is the capital of Telangana?", IntelligenceMode.SMART)
        val geminiFreeRoute = SmartAiTaskRouter.route(
            plan = dailyPlan,
            activeProvider = AiProvider.GEMINI,
            hasGeminiKey = true,
            freePriority = true,
            allowPaidModels = false,
            preferredGeminiModel = "gemini-4-hydrogen",
            isDirectCommand = false
        )
        assertEquals(RouteTarget.OFFICIAL_GEMINI_FREE_TIER, geminiFreeRoute.target)

        val deepSciencePlan = MasterAiBrain.classifyAndPlan("Explain quantum entanglement", IntelligenceMode.SMART)
        val deepRoute = SmartAiTaskRouter.route(
            plan = deepSciencePlan,
            activeProvider = AiProvider.GEMINI,
            hasGeminiKey = true,
            freePriority = true,
            allowPaidModels = false,
            preferredGeminiModel = "gemini-4-carbon",
            isDirectCommand = false
        )
        assertEquals(RouteTarget.DEEP_THINKING_ENGINE, deepRoute.target)

        val blockedPaid = SmartAiTaskRouter.route(
            plan = dailyPlan,
            activeProvider = AiProvider.GEMINI,
            hasGeminiKey = false,
            freePriority = true,
            allowPaidModels = false,
            preferredGeminiModel = "",
            isDirectCommand = false
        )
        assertEquals(RouteTarget.BLOCKED_ZERO_CREDITS, blockedPaid.target)

        val retiredPaid = SmartAiTaskRouter.route(
            plan = dailyPlan,
            activeProvider = AiProvider.GEMINI,
            hasGeminiKey = false,
            freePriority = false,
            allowPaidModels = true,
            preferredGeminiModel = "",
            isDirectCommand = false
        )
        // Paid authorization alone cannot create a configured provider.
        assertEquals(RouteTarget.BLOCKED_ZERO_CREDITS, retiredPaid.target)
        assertTrue(retiredPaid.preferredModel.isEmpty())
        assertTrue(retiredPaid.fallbackModels.isEmpty())
        val geminiWithPaidAuthorization = SmartAiTaskRouter.route(
            plan = dailyPlan,
            activeProvider = AiProvider.GEMINI,
            hasGeminiKey = true,
            freePriority = false,
            allowPaidModels = true,
            preferredGeminiModel = "gemini-3.5-flash-lite",
        )
        assertEquals(RouteTarget.OFFICIAL_GEMINI_FREE_TIER, geminiWithPaidAuthorization.target)
        assertEquals("gemini-3.5-flash-lite", geminiWithPaidAuthorization.preferredModel)
        assertTrue(geminiWithPaidAuthorization.fallbackModels.all { it.startsWith("gemini-") || it.startsWith("gemma-") })
    }

    @Test
    fun voiceUpgradeIntentParserHandlesReleaseUpdateQueriesOnly() {
        assertEquals(ReleaseVoiceAction.CHECK_FOR_UPDATES, VoiceUpgradeIntentParser.parse("Hey JARVIS check for updates"))
        assertNull(VoiceUpgradeIntentParser.parse("Hey JARVIS, upgrade yourself"))
        assertEquals(ReleaseVoiceAction.UPGRADE_SELF, VoiceUpgradeIntentParser.parse("Hey JARVIS, install the latest update"))
        assertNull(VoiceUpgradeIntentParser.parse("What is the weather today?"))
        assertNull(VoiceUpgradeIntentParser.parse("Hey FRIDAY, upgrade yourself!"))
        assertEquals(ReleaseVoiceAction.UPGRADE_SELF, VoiceUpgradeIntentParser.parse("Hey FRIDAY, update yourself!"))
        assertEquals(ReleaseVoiceAction.CHECK_FOR_UPDATES, VoiceUpgradeIntentParser.parse("FRIDAY, check for updates"))
        assertEquals(ReleaseVoiceAction.UPGRADE_SELF, VoiceUpgradeIntentParser.parse("జార్విస్, అప్గ్రేడ్ చేసుకో"))
        assertNull(VoiceUpgradeIntentParser.parse("upgrade yourself code"))
        assertNull(VoiceUpgradeIntentParser.parse("Hey FRIDAY, do not upgrade yourself"))
        assertNull(VoiceUpgradeIntentParser.parse("self upgrade code"))
    }

    @Test
    fun sourceRepairVoiceCommandsStaySeparateFromReleaseInstallation() {
        val manager = com.example.ai.SelfUpgradeManager
        assertEquals(true, manager.isUpgradeTrigger("Hey FRIDAY, review your code"))
        assertEquals(true, manager.isUpgradeTrigger("JARVIS, self coding"))
        assertEquals(true, manager.isUpgradeTrigger("నీ కోడ్ చెక్ చేసుకో"))
        assertEquals(true, manager.isUpgradeTrigger("జార్విస్ కోడ్ ఫిక్స్ చేయి"))
        assertEquals(false, manager.isUpgradeTrigger("do not repair yourself"))
        assertEquals(true, manager.isUpgradeTrigger("upgrade yourself"))
        assertEquals(false, manager.isUpgradeTrigger("install the latest update"))
        assertEquals(com.example.ai.CodingRequestPolicy.SelfCodingAction.SUBMIT,
            com.example.ai.CodingRequestPolicy.selfCodingAction("upgrade yourself"))
        assertNull(VoiceUpgradeIntentParser.parse("Hey FRIDAY, self upgrade code"))
        assertEquals(true, manager.diagnosticReply(false, false).contains("No Evolution task has been submitted"))
    }

    @Test
    fun ownSourceReadingIsExplicitReadOnlyAndBounded() {
        val manager = com.example.ai.SelfUpgradeManager
        assertTrue(manager.isSourceReviewRequest("Hey JARVIS, read your own code"))
        assertTrue(manager.isSourceReviewRequest("నీ కోడ్ ని రీడ్ చేసి ప్రాబ్లమ్స్ ఏమన్నా చూడండి"))
        assertTrue(manager.isSourceReviewRequest("Hey FRIDAY, explain your voice architecture"))
        assertFalse(manager.isSourceReviewRequest("Do not read your code"))
        assertFalse(manager.isSourceReviewRequest("fix your own code"))
        assertFalse(manager.isSourceReviewRequest("upgrade yourself"))
        assertFalse(manager.isSourceReviewRequest("read my private file"))
        assertFalse(manager.allowedSourcePath("../secret.kt"))
        // Repository workflow source is readable; that does not grant mutation access.
        assertTrue(manager.allowedSourcePath(".github/workflows/build-apk.yml"))
        assertTrue(manager.isSourceReviewRequest("Read .github/workflows/build-apk.yml"))
        assertFalse(manager.isSourceReviewRequest("Do not read .github/workflows/build-apk.yml"))
        assertFalse(manager.allowedSourcePath(".env"))
        assertFalse(manager.allowedSourcePath(".github/workflows/../secret.yml"))
        assertFalse(manager.allowedSourcePath("app/src/main/java/com/example/../Secret.kt"))
        val path = "app/src/main/java/com/example/voice/MicLease.kt"
        assertTrue(manager.allowedSourcePath(path))
        val files = listOf(com.example.ai.SelfUpgradeManager.SourceFile(path, "a".repeat(40)),
            com.example.ai.SelfUpgradeManager.SourceFile("app/src/main/java/com/example/ai/PanduAiRepository.kt", "b".repeat(40)),
            com.example.ai.SelfUpgradeManager.SourceFile("private.txt", "c".repeat(40)))
        assertEquals(path, manager.chooseSourceFiles("review your code MicLease.kt", files).first().path)
        val code = (1..200).joinToString("\n") { "fun item" + it + "() = Unit" }
        val excerpt = manager.excerpt(path, code, "read your code MicLease.kt:150")
        assertTrue(excerpt.first <= 150 && excerpt.last >= 150)
        assertTrue(excerpt.code.length <= 6000)
        assertTrue(excerpt.last - excerpt.first < 90)
        assertEquals(200, excerpt.total)
    }

    @Test
    fun sourceArchitectureFactsAreBoundedAndTraceable() {
        val manager = com.example.ai.SelfUpgradeManager
        val root = "app/src/main/java/com/example/"
        val mic = root + "voice/MicLease.kt"
        val core = root + "ai/PanduAiRepository.kt"
        val index = listOf(
            com.example.ai.SelfUpgradeManager.SourceFile(mic, "a".repeat(40)),
            com.example.ai.SelfUpgradeManager.SourceFile(core, "b".repeat(40)),
            com.example.ai.SelfUpgradeManager.SourceFile(root + "MainActivity.kt", "c".repeat(40)),
            com.example.ai.SelfUpgradeManager.SourceFile("private.kt", "d".repeat(40)))
        assertEquals(mapOf("com.example" to 1, "com.example.ai" to 1, "com.example.voice" to 1),
            manager.packageInventory(index))
        val code = "package com.example.ai\nimport com.example.voice.MicLease\nimport com.example.voice.Unknown\nimport java.io.File\n"
        assertEquals(listOf(mic), manager.relatedSourceFiles(code, index).map { it.path })
        val links = manager.sourceFacts(core, code, index)
        assertEquals(1, links.size)
        assertEquals(2, links.single().line)
        assertTrue(links.single().value.endsWith(mic))
        val gradle = "compileSdk = 36\nimplementation(\"com.squareup.okhttp3:okhttp:4.12.0\")\nimplementation(\"com.alphacephei:vosk-android:0.3.75@aar\")\n"
        val deps = manager.sourceFacts("app/build.gradle.kts", gradle, index)
        assertEquals(3, deps.size)
        assertEquals("compileSdk=36", deps.first().value)
        assertTrue(deps[1].value.endsWith("com.squareup.okhttp3:okhttp:4.12.0"))
        assertTrue(deps[2].value.endsWith("0.3.75@aar"))
        assertEquals("kotlin=2.0.21", manager.sourceFacts("gradle/libs.versions.toml", "kotlin = \"2.0.21\"", index).single().value)
        assertTrue(manager.sourceFacts("app/build.gradle.kts", gradle.repeat(40), index).size <= 32)
    }

    @Test
    fun sourceDiagnosisCorrelatesHistoricalSignalsWithoutExposingLogs() {
        val manager = com.example.ai.SelfUpgradeManager
        val root = "app/src/main/java/com/example/"
        val search = root + "ai/WebResearchClient.kt"
        val brain = root + "ai/PanduAiRepository.kt"
        val index = listOf(
            com.example.ai.SelfUpgradeManager.SourceFile(search, "a".repeat(40)),
            com.example.ai.SelfUpgradeManager.SourceFile(brain, "b".repeat(40)))
        assertTrue(manager.isDiagnosticReview("Hey JARVIS, detect your bugs"))
        assertTrue(manager.isDiagnosticReview("నీ సమస్యలు గుర్తించు"))
        assertFalse(manager.isDiagnosticReview("read your own code"))
        assertFalse(manager.isSourceReviewRequest("do not detect your bugs"))
        val log = com.example.security.CrashLogEntry("old", "Google News RSS",
            "HTTP 302 search provider failed: private value", "at com.example.ai.WebResearchClient.search(WebResearchClient.kt:302)")
        val signal = manager.runtimeSignal(log)!!
        assertEquals("SEARCH_REDIRECT", signal.category)
        assertEquals(listOf("WebResearchClient.kt" to 302), signal.frames)
        assertFalse(signal.toString().contains("private value"))
        assertEquals(search, manager.chooseSourceFiles("detect your bugs", index, signal).first().path)
        assertEquals("LIVE_POLICY_CLOSE", manager.runtimeSignal(log.copy(threadName = "Gemini Live",
            summary = "Live server closing (1008)", stackTrace = ""))!!.category)
        assertEquals("TRANSCRIPTION_TIMEOUT", manager.runtimeSignal(log.copy(threadName = "Online STT",
            summary = "Transcription final result timed out", stackTrace = ""))!!.category)
        assertNull(manager.runtimeSignal(null))
        val code = "// GlobalScope.launch\nval value = item!!.name\nrunBlocking { work() }\ncatch (e: Exception) { }\n"
        val hints = manager.sourceRiskHints(brain, code)
        assertEquals(listOf(2, 3, 4), hints.map { it.line })
        assertTrue(hints.all { it.priority == "REVIEW" })
        assertTrue(manager.sourceRiskHints(brain, code.repeat(50)).size <= 16)
        assertTrue(manager.sourceRiskHints("../private.kt", code).isEmpty())
    }

    @Test
    fun assistantModeCommandsRequireExplicitSelection() {
        val jarvis = com.example.cognitive.AssistantSelection.JARVIS
        val friday = com.example.cognitive.AssistantSelection.FRIDAY
        val auto = com.example.cognitive.AssistantSelection.AUTO
        assertEquals(friday, com.example.cognitive.AssistantSelection.parseCommand("Hey JARVIS, switch to FRIDAY!"))
        assertEquals(jarvis, com.example.cognitive.AssistantSelection.parseCommand("Hey FRIDAY, switch to JARVIS"))
        assertEquals(auto, com.example.cognitive.AssistantSelection.parseCommand("JARVIS, please enable auto mode"))
        assertEquals(friday, com.example.cognitive.AssistantSelection.parseCommand("ఫ్రైడే మోడ్ ఆన్ చేయి"))
        assertEquals(auto, com.example.cognitive.AssistantSelection.parseCommand("ఆటో మోడ్"))
        assertNull(com.example.cognitive.AssistantSelection.parseCommand("Do not switch to FRIDAY"))
        assertNull(com.example.cognitive.AssistantSelection.parseCommand("What is FRIDAY mode?"))
        assertNull(com.example.cognitive.AssistantSelection.parseCommand("Hey JARVIS"))
    }

    @Test
    fun voiceResponseCacheStoresAndEvictsCleanly() {
        VoiceResponseCache.clear()
        val mp3 = byteArrayOf(1, 2, 3, 4)
        VoiceResponseCache.put("bulbul:v3:shubh:en-IN", "Yes Boss", mp3)
        assertNotNull(VoiceResponseCache.get("bulbul:v3:shubh:en-IN", "Yes Boss"))
        assertEquals(1, VoiceResponseCache.size())
        VoiceResponseCache.clear()
        assertFalse(VoiceResponseCache.size() > 0)
    }
}
