package com.example

import com.example.ai.CodingRequestPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CodingProviderNetworkTest {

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
        assertEquals("repository-overview",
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
        assertEquals("repository-overview", CodingRequestPolicy.sourceAnalysisTarget("AI review your code"))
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

}
