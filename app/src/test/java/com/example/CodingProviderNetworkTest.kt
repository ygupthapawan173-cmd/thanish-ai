package com.example

import com.example.ai.CodingAccess
import com.example.ai.CodingProviderCatalog
import com.example.ai.CodingProviderPolicy
import com.example.ai.CodingRequestPolicy
import com.example.ai.CodingSupport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CodingProviderNetworkTest {

    @Test
    fun `three cloud engines are registered once`() {
        assertEquals(3, CodingProviderCatalog.all.size)
        assertEquals(setOf("kilo", "nvidia_nim", "aihubmix"), CodingProviderCatalog.all.map { it.slug }.toSet())
        assertEquals(CodingProviderCatalog.all, CodingProviderCatalog.automated)
        assertTrue(CodingProviderCatalog.all.all { it.support == CodingSupport.DOCUMENTED })
        assertTrue(CodingProviderCatalog.manualOnly.isEmpty())
    }

    @Test
    fun `gemini is never a coding candidate`() {
        assertTrue(CodingProviderPolicy.isForbiddenModel("gemini-2.5-flash"))
        val kilo = CodingProviderCatalog.bySlug("kilo")!!
        assertFalse(CodingProviderPolicy.isFreeModel(kilo, "google/gemini-3-flash:free"))
    }

    @Test
    fun `free status requires suffix or explicit allowlist`() {
        val kilo = CodingProviderCatalog.bySlug("kilo")!!
        val aihubmix = CodingProviderCatalog.bySlug("aihubmix")!!
        assertTrue(CodingProviderPolicy.isFreeModel(kilo, "z-ai/glm-5:free"))
        assertFalse(CodingProviderPolicy.isFreeModel(kilo, "z-ai/glm-5"))
        assertFalse(CodingProviderPolicy.isFreeModel(aihubmix, "gpt-5"))
        assertTrue(CodingProviderPolicy.isFreeModel(aihubmix, "deepseek-v3", mapOf("aihubmix" to setOf("deepseek-v3"))))
    }

    @Test
    fun `paid or unknown model blocks the provider`() {
        val aihubmix = CodingProviderCatalog.bySlug("aihubmix")!!
        assertNull(CodingProviderPolicy.blockedReason(aihubmix, true, listOf("deepseek-v3")))
        assertEquals("No proven-free model", CodingProviderPolicy.blockedReason(aihubmix, true, emptyList()))
    }

    @Test
    fun `eligibility reflects credentials quota and circuits`() {
        val nim = CodingProviderCatalog.bySlug("nvidia_nim")!!
        val models = listOf("meta/llama-free")
        assertEquals("No credential", CodingProviderPolicy.blockedReason(nim, false, models))
        assertEquals("Circuit open", CodingProviderPolicy.blockedReason(nim, true, models, circuitOpen = true))
        assertEquals("Quota exhausted", CodingProviderPolicy.blockedReason(nim, true, models, quotaRemaining = 0))
        assertTrue(CodingProviderPolicy.eligible(nim, true, models, quotaRemaining = 5))
    }

    @Test
    fun `nvidia prototype requires explicit free allowlist`() {
        val nim = CodingProviderCatalog.bySlug("nvidia_nim")!!
        val model = "z-ai/glm-5.3-flash"
        assertFalse(CodingProviderPolicy.isFreeModel(nim, model))
        assertTrue(CodingProviderPolicy.isFreeModel(nim, model, mapOf(nim.slug to setOf(model))))
    }

    @Test
    fun phoneProbeRequiresCatalogMembershipAndChecksInertSource() {
        val kilo = CodingProviderCatalog.bySlug("kilo")!!
        val nim = CodingProviderCatalog.bySlug("nvidia_nim")!!
        assertEquals("example:free", CodingProviderPolicy.phoneProbeModel(kilo, listOf("paid", "example:free"), ""))
        assertNull(CodingProviderPolicy.phoneProbeModel(nim, listOf("unknown"), ""))
        assertNull(CodingProviderPolicy.phoneProbeModel(nim, listOf("unknown"), "missing"))
        assertEquals("unknown", CodingProviderPolicy.phoneProbeModel(nim, listOf("unknown"), "unknown"))
        assertNull(CodingProviderPolicy.phoneProbeModel(kilo, listOf("gemini:free"), "gemini:free"))
        assertTrue(CodingProviderPolicy.phoneProbePassed("def add(a, b):\n    return a + b"))
        assertFalse(CodingProviderPolicy.phoneProbePassed("def add(a, b):\n    return a - b"))
        assertFalse(CodingProviderPolicy.phoneProbePassed("import os\ndef add(a,b):\n    return a+b"))
    }

    @Test
    fun `key masking never reveals a short secret`() {
        assertEquals("No key", CodingProviderPolicy.maskedKey(""))
        assertEquals("****", CodingProviderPolicy.maskedKey("abc"))
        assertEquals("abcd…wxyz", CodingProviderPolicy.maskedKey("abcdefghijklwxyz"))
    }

    @Test
    fun `key validation rejects blanks whitespace and oversized keys`() {
        assertNotNull(CodingProviderPolicy.validateKey(""))
        assertNotNull(CodingProviderPolicy.validateKey("short"))
        assertNotNull(CodingProviderPolicy.validateKey("has space in key"))
        assertNotNull(CodingProviderPolicy.validateKey("k".repeat(513)))
        assertNull(CodingProviderPolicy.validateKey("sk-valid-key-123456"))
    }

    @Test
    fun `coding generation is blocked from the Gemini conversation path`() {
        assertTrue(CodingRequestPolicy.GEMINI_CODING_PROHIBITED)
        assertTrue(CodingRequestPolicy.isCodingRequest("write a kotlin function to parse json"))
        assertTrue(CodingRequestPolicy.isCodingRequest("Hey JARVIS, implement this feature in Python"))
        assertTrue(CodingRequestPolicy.isCodingRequest("fix this bug: the api returns 500"))
        assertTrue(CodingRequestPolicy.isCodingRequest("refactor the gradle module"))
    }

    @Test
    fun `oversized coding requests are still blocked`() {
        assertTrue(CodingRequestPolicy.isCodingRequest("write a kotlin function " + "x".repeat(9_000)))
        assertTrue(CodingRequestPolicy.isCodingRequest("x".repeat(110_000) + " write kotlin code"))
        assertFalse(CodingRequestPolicy.isCodingRequest("x".repeat(9_000) + " how are you?"))
    }

    @Test
    fun `Telugu and mixed coding requests are blocked`() {
        assertTrue(CodingRequestPolicy.isCodingRequest("నాకు ఒక కోడ్ రాయి"))
        assertTrue(CodingRequestPolicy.isCodingRequest("ఈ function ని fix చేయి"))
        assertFalse(CodingRequestPolicy.isCodingRequest("ఈ రోజు వాతావరణం ఎలా ఉంది?"))
    }

    @Test
    fun `background and Live voice phrasing is blocked identically`() {
        // The background service feeds raw STT text into answerBackgroundQuestion.
        assertTrue(CodingRequestPolicy.isCodingRequest("hey jarvis write a python script to scrape this page"))
        assertTrue(CodingRequestPolicy.isCodingRequest("generate unit tests for the login module"))
        assertTrue(CodingRequestPolicy.isCodingRequest("JARVIS, debug this stack trace NullPointerException"))
        // Live routed input keeps ordinary spoken questions conversational.
        assertFalse(CodingRequestPolicy.isCodingRequest("what time is it in Hyderabad?"))
        assertFalse(CodingRequestPolicy.isCodingRequest("explain what a stack trace is"))
    }

    @Test
    fun `conversation review and release intents are not coding`() {
        assertFalse(CodingRequestPolicy.isCodingRequest("what is kotlin?"))
        assertFalse(CodingRequestPolicy.isCodingRequest("read your code and explain the wake pipeline"))
        // An explicit evolution command is distinct from generic code generation.
        assertFalse(CodingRequestPolicy.isCodingRequest("upgrade yourself"))
        assertEquals(CodingRequestPolicy.SelfCodingAction.SUBMIT, CodingRequestPolicy.selfCodingAction("upgrade yourself"))
        assertFalse(CodingRequestPolicy.isCodingRequest("check for updates"))
        assertFalse(CodingRequestPolicy.isCodingRequest("how does the microphone lease work?"))
    }

    @Test
    fun `explicit self coding commands authorize only specific engineering intents`() {
        val submit = CodingRequestPolicy.SelfCodingAction.SUBMIT
        assertEquals(submit, CodingRequestPolicy.selfCodingAction("self coding"))
        assertEquals(submit, CodingRequestPolicy.selfCodingAction("సెల్ఫ్ కోడింగ్ చేయి"))
        assertEquals(submit, CodingRequestPolicy.selfCodingAction("Self coding: fix utility conversion bug"))
        assertEquals(submit, CodingRequestPolicy.selfCodingAction("review your code and fix the bug"))
        assertEquals(submit, CodingRequestPolicy.selfCodingAction("నీ code ఫిక్స్ చేయి"))
        assertEquals(CodingRequestPolicy.SelfCodingAction.STATUS, CodingRequestPolicy.selfCodingAction("coding task status"))
        assertEquals(CodingRequestPolicy.SelfCodingAction.CANCEL, CodingRequestPolicy.selfCodingAction("cancel coding task"))
        assertNull(CodingRequestPolicy.selfCodingAction("do not self coding"))
        assertNull(CodingRequestPolicy.selfCodingAction("how to self coding"))
        assertNull(CodingRequestPolicy.selfCodingAction("write a kotlin function"))
        assertNull(CodingRequestPolicy.selfCodingAction("read your code and explain the wake pipeline"))
    }

    @Test
    fun `natural own source commands stay read only and explicit AI reviews dispatch`() {
        assertTrue(com.example.ai.SelfUpgradeManager.isSourceReviewRequest("నీ కోడ్ ని నువ్వే చూసుకో"))
        assertTrue(com.example.ai.SelfUpgradeManager.isSourceReviewRequest("nee code chusuko"))
        assertTrue(com.example.ai.SelfUpgradeManager.isSourceReviewRequest("read your own source code"))
        assertTrue(com.example.ai.SelfUpgradeManager.isSourceReviewRequest("Read your source code."))
        assertTrue(com.example.ai.SelfUpgradeManager.isDiagnosticReview("Detect bugs in your code."))
        // Bug detection now dispatches only an explicit read-only source review.
        val detection = "Detect bugs in your code."
        assertEquals(CodingRequestPolicy.SelfCodingAction.SUBMIT, CodingRequestPolicy.selfCodingAction(detection))
        assertEquals(com.example.autonomous.CodingDispatchPolicy.REPOSITORY_OVERVIEW,
            CodingRequestPolicy.sourceAnalysisTarget(detection))
        assertNull(CodingRequestPolicy.featureProposalRequest(detection))
        assertFalse(CodingRequestPolicy.codeDraftAllowed(detection))
        val negatedDetection = "Do not detect bugs in your code."
        assertFalse(com.example.ai.SelfUpgradeManager.isSourceReviewRequest(negatedDetection))
        assertNull(CodingRequestPolicy.sourceAnalysisTarget(negatedDetection))
        assertNull(CodingRequestPolicy.selfCodingAction(negatedDetection))
        assertNull(CodingRequestPolicy.selfCodingAction("నీ కోడ్ ని నువ్వే చూసుకో"))
        assertFalse(com.example.ai.SelfUpgradeManager.isSourceReviewRequest("నీ కోడ్ చదవద్దు"))
        assertEquals(CodingRequestPolicy.SelfCodingAction.SUBMIT, CodingRequestPolicy.selfCodingAction("AI review your code"))
        assertEquals(com.example.autonomous.CodingDispatchPolicy.REPOSITORY_OVERVIEW, CodingRequestPolicy.sourceAnalysisTarget("AI review your code"))
        assertTrue(CodingRequestPolicy.codeDraftAllowed("write a kotlin function"))
        assertFalse(CodingRequestPolicy.codeDraftAllowed("fix your own code"))
        assertFalse(CodingRequestPolicy.codeDraftAllowed("do not write code"))
        val path = "app/src/main/java/com/example/ai/SelfUpgradeManager.kt:70"
        assertEquals(path, CodingRequestPolicy.sourceAnalysisTarget("self code analysis: $path"))
        assertEquals(CodingRequestPolicy.SelfCodingAction.SUBMIT, CodingRequestPolicy.selfCodingAction("self code analysis: $path"))
        assertEquals(path, CodingRequestPolicy.sourceAnalysisTarget("Hey JARVIS, self code analysis: $path"))
        assertNull(CodingRequestPolicy.sourceAnalysisTarget("example self code analysis: $path"))
        assertNull(CodingRequestPolicy.sourceAnalysisTarget("self code analysis: $path; do not execute"))
        assertNull(CodingRequestPolicy.sourceAnalysisTarget("self code analysis: ../../secrets"))
        assertNull(CodingRequestPolicy.sourceAnalysisTarget("do not AI review your code"))
    }

    @Test
    fun `coding refusal is localized and never claims Gemini work`() {
        assertTrue(CodingRequestPolicy.refusal("te-IN").contains("Gemini"))
        assertTrue(CodingRequestPolicy.refusal("en-IN").contains("not sent to Gemini"))
    }

    @Test
    fun `natural engineering capability questions are answered locally without dispatch`() {
        for (q in listOf("Can you read your own code?", "Can you add new features?",
            "నీ కోడ్ నువ్వు రీడ్ చేసుకోగలవా?", "కొత్త ఫీచర్ యాడ్ చేసుకోగలవా?")) {
            assertNotNull(com.example.ai.JarvisCapabilityManifest.engineeringAnswer(q, "te-IN"))
            assertNull(CodingRequestPolicy.selfCodingAction(q))
        }
        assertNull(com.example.ai.JarvisCapabilityManifest.engineeringAnswer("do not add feature", "en-IN"))
    }

    @Test
    fun `natural Friday mixed language capability queries use local answers without submission`() {
        val phrases = listOf("ఫ్రైడే నువ్వు ఏమైనా ఫ్యూచర్ యాడ్ చేసుకోగలవా",
            "నువ్వు ఏమైనా ఫీచర్లు యాడ్ చేసుకోగలవా",
            "Hey FRIDAY, నీ సొంత కోడ్ నువ్వు చదవగలవా",
            "ఫ్రైడే నీ code read చేసుకోగలవా",
            "Can you add any new features to yourself",
            "నీకు సెల్ఫ్ రిపేర్ ఉందా")
        for (q in phrases) {
            assertNotNull(q, com.example.ai.JarvisCapabilityManifest.engineeringAnswer(q, "te-IN"))
            assertNull(q, CodingRequestPolicy.selfCodingAction(q))
            assertTrue(q, com.example.ai.SmartAiTaskRouter.requiresPriorityLocalRoute(q))
        }
        assertNull(com.example.ai.JarvisCapabilityManifest.engineeringAnswer("నీ కోడ్ రీడ్ చేయకు", "te-IN"))
        assertNull(com.example.ai.JarvisCapabilityManifest.engineeringAnswer("what features does Android have", "en-IN"))
        assertNull(com.example.ai.JarvisCapabilityManifest.engineeringAnswer("Add feature: offline calculator", "en-IN"))
    }

    @Test
    fun `feature requests are distinct from repair and general code drafts`() {
        val commands = listOf("Add feature: offline calculator", "Add an offline calculator to your app", "Add feature offline calculator", "Self-feature-adding: offline calculator",
            "నీ యాప్ లో ఆఫ్లైన్ కాలిక్యులేటర్ ఫీచర్ యాడ్ చేయి")
        for (q in commands) {
            assertNotNull(q, CodingRequestPolicy.featureProposalRequest(q))
            assertEquals(CodingRequestPolicy.SelfCodingAction.SUBMIT, CodingRequestPolicy.selfCodingAction(q))
            assertFalse(CodingRequestPolicy.codeDraftAllowed(q))
            assertTrue(com.example.ai.SelfUpgradeManager.isUpgradeTrigger(q))
        }
        assertEquals(CodingRequestPolicy.SelfCodingAction.SUBMIT, CodingRequestPolicy.selfCodingAction("self-repair"))
        assertEquals(CodingRequestPolicy.SelfCodingAction.STATUS, CodingRequestPolicy.selfCodingAction("self feature status"))
        assertNotNull(com.example.ai.JarvisCapabilityManifest.engineeringAnswer("do you have self repair", "en-IN"))
        assertNotNull(com.example.ai.JarvisCapabilityManifest.engineeringAnswer("do you have self upgrade", "en-IN"))
        for (q in listOf("do not add feature: offline calculator", "Can you add new features?",
            "Add feature:", "what if add feature: test", "write a kotlin function")) {
            assertNull(q, CodingRequestPolicy.featureProposalRequest(q))
        }
    }

    @Test
    fun `evolution commands route locally without treating questions as tasks`() {
        val submit = CodingRequestPolicy.SelfCodingAction.SUBMIT
        for (q in listOf("self upgrade", "self-upgrade", "Self-upgrade: fix utility conversion",
            "self-repair: fix utility conversion", "Add-feature: offline calculator", "సెల్ఫ్ అప్‌గ్రేడ్ కోడ్")) {
            assertEquals(q, submit, CodingRequestPolicy.selfCodingAction(q))
            assertTrue(com.example.ai.SmartAiTaskRouter.isEngineeringCommand(q))
            assertFalse(CodingRequestPolicy.codeDraftAllowed(q))
        }
        assertEquals("offline calculator", CodingRequestPolicy.featureProposalRequest("Add-feature: offline calculator"))
        assertEquals(CodingRequestPolicy.SelfCodingAction.STATUS, CodingRequestPolicy.selfCodingAction("self-upgrade status"))
        assertNull(CodingRequestPolicy.selfCodingAction("self upgrade?"))
        assertNull(CodingRequestPolicy.selfCodingAction("do not self upgrade"))
        assertEquals(submit, CodingRequestPolicy.selfCodingAction("upgrade yourself"))
        assertEquals(submit, CodingRequestPolicy.selfCodingAction("Hey FRIDAY, upgrade yourself!"))
        assertEquals(submit, CodingRequestPolicy.selfCodingAction("Improve yourself."))
        assertEquals(submit, CodingRequestPolicy.selfCodingAction("Repair your detected bugs."))
        assertNull(CodingRequestPolicy.selfCodingAction("Improve yourself?"))
        assertNull(CodingRequestPolicy.selfCodingAction("Do not repair your detected bugs."))
        assertTrue(CodingRequestPolicy.isUndescribedFeatureRequest("Add a new feature."))
        assertEquals(submit, CodingRequestPolicy.selfCodingAction("నిన్ను నువ్వు అప్‌గ్రేడ్ చేసుకో"))
        assertTrue(com.example.ai.SmartAiTaskRouter.requiresPriorityLocalRoute("upgrade yourself"))
        assertNull(CodingRequestPolicy.selfCodingAction("upgrade yourself?"))
        assertNull(CodingRequestPolicy.selfCodingAction("install the latest update"))
        assertNotNull(com.example.ai.JarvisCapabilityManifest.engineeringAnswer("Do you have self-upgrade?", "en-IN"))
        assertEquals(submit, CodingRequestPolicy.selfCodingAction("Add feature"))
        assertTrue(CodingRequestPolicy.isUndescribedFeatureRequest("Add feature"))
        assertNull(CodingRequestPolicy.featureProposalRequest("Add feature"))
        assertNull(com.example.ai.JarvisCapabilityManifest.engineeringAnswer("Add feature", "en-IN"))
        assertNotNull(com.example.ai.JarvisCapabilityManifest.engineeringAnswer("Can you add a feature?", "en-IN"))
        assertFalse(CodingRequestPolicy.isUndescribedFeatureRequest("Add feature: offline calculator"))
        assertTrue(CodingRequestPolicy.GEMINI_CODING_PROHIBITED)
    }

    @Test
    fun `long explicit feature requirements preserve content and do not authorize phone actions`() {
        val body = "Build a local report.\n" + "x".repeat(14_978)
        assertEquals(body, CodingRequestPolicy.featureProposalRequest("Add feature: " + body))
        assertEquals(CodingRequestPolicy.SelfCodingAction.SUBMIT, CodingRequestPolicy.selfCodingAction("Add feature: " + body))
        assertNull(CodingRequestPolicy.featureProposalRequest("Add feature: " + "x".repeat(15_001)))
        assertNull(CodingRequestPolicy.featureProposalRequest("do not add feature: report"))
        assertTrue(CodingRequestPolicy.codeDraftAllowed("write a kotlin function " + "x".repeat(14_000)))
    }

    @Test
    fun `Gemini autosave rejects partial standard keys and whitespace`() {
        val policy = com.example.data.ApiSlotSelectionPolicy
        val complete = "AIza" + "a".repeat(35)
        assertTrue(policy.validAutoSaveKey(complete))
        assertFalse(policy.validAutoSaveKey(complete.dropLast(1)))
        assertFalse(policy.validAutoSaveKey(complete + "x"))
        assertFalse(policy.validAutoSaveKey("invalid key with whitespace"))
        assertFalse(policy.validAutoSaveKey(""))
        assertFalse(policy.validAutoSaveKey("a".repeat(257)))
    }

    @Test
    fun retiredEngineeringNeverClaimsDispatchAccess() {
        val message = com.example.ai.JarvisCapabilityManifest.engineeringAnswer("Do you have self-upgrade?", "en-IN")
        assertNotNull(message)
        assertTrue(message.orEmpty().contains("have been removed"))
        assertTrue(message.orEmpty().contains("Signed APK updates remain available"))
    }

    @Test
    fun `required credentials and optional Kilo key slot are distinct`() {
        // Kilo permits anonymous access but also accepts an optional stored key.
        assertTrue(CodingProviderCatalog.keyed.all { it.requiresKey })
        assertEquals(setOf("nvidia_nim", "aihubmix"), CodingProviderCatalog.keyed.map { it.slug }.toSet())
        val kilo = CodingProviderCatalog.bySlug("kilo")!!
        assertFalse(kilo.requiresKey)
        assertTrue(kilo.supportsKeySlot)
        assertEquals(setOf("kilo", "nvidia_nim", "aihubmix"), CodingProviderCatalog.keySlots.map { it.slug }.toSet())
        assertTrue(CodingProviderCatalog.manualOnly.none { it.supportsKeySlot })
        assertTrue(CodingProviderPolicy.eligible(kilo, false, listOf("test:free")))
        assertTrue(CodingProviderCatalog.all.none { it.slug == "gemini" })
    }
}
