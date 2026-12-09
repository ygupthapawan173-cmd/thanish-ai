package com.example

import org.junit.Assert.*
import org.junit.Test

class CodingDispatchPolicyTest {

    @Test fun engineeringSourcePathsDoNotTriggerPhoneExampleGuard() {
        val path = "app/src/main/java/com/example/ai/OfflineUnitConverter.kt"
        val reader = com.example.ai.SelfUpgradeManager
        assertTrue(reader.isSourceReviewRequest("Read " + path + ":12"))
        assertTrue(reader.isSourceReviewRequest("సోర్స్ కోడ్ రీడ్ చేయి"))
        assertFalse(reader.isSourceReviewRequest("Do not read " + path))
        assertFalse(reader.allowedSourcePath("app/src/main/java/com/example/../secret.kt"))
        assertFalse(reader.allowedSourcePath(".env"))
        assertTrue(reader.allowedSourcePath("ci/qa-recovery-policy.py"))
        assertTrue(reader.allowedSourcePath(".github/workflows/build-apk.yml"))
        assertTrue(reader.allowedSourcePath("app/src/test/java/com/example/CodingDispatchPolicyTest.kt"))
        assertEquals(com.example.ai.CodingRequestPolicy.SelfCodingAction.SUBMIT,
            com.example.ai.CodingRequestPolicy.selfCodingAction("self repair: " + path))
        assertNull(com.example.ai.CodingRequestPolicy.selfCodingAction("do not fix " + path))
    }


    @Test fun explicitNaturalEngineeringCommandsRouteWithoutCapabilityConfusion() {
        val policy = com.example.ai.CodingRequestPolicy
        val repairCommands = listOf("self repair cheyi", "నీ కోడ్ లో బగ్స్ గుర్తించి ఫిక్స్ చేసుకో",
            "నీ కోడ్‌లో బగ్స్ గుర్తించి ఫిక్స్ చేసుకో", "find and fix bugs in your code")
        repairCommands.forEach { command ->
            assertEquals(com.example.ai.CodingRequestPolicy.SelfCodingAction.SUBMIT, policy.selfCodingAction(command))
        }
        listOf("self coding chey", "self upgrade chesuko", "నీ కోడ్ ని అప్‌గ్రేడ్ చేసుకో").forEach { command ->
            assertEquals(com.example.ai.CodingRequestPolicy.SelfCodingAction.SUBMIT, policy.selfCodingAction(command))
        }
        assertNull(policy.selfCodingAction("do not find and fix bugs in your code"))
        assertNull(policy.selfCodingAction("find and fix bugs in your code?"))
        assertNull(policy.selfCodingAction("నీ కోడ్ ఫిక్స్ చేయకు"))
    }

    @Test fun spokenFeatureRequestsAndReadOnlySourceScope() {
        val policy = com.example.ai.CodingRequestPolicy
        val reader = com.example.ai.SelfUpgradeManager
        assertEquals("కొత్త థీమ్", policy.featureProposalRequest("నీ యాప్‌లో కొత్త థీమ్ ఫ్యూచర్ యాడ్ చేసుకో"))
        assertEquals("కొత్త రంగు", policy.featureProposalRequest("నీ కోడ్‌లో కొత్త రంగు ఫీచర్ యాడ్ చెయ్"))
        assertNull(policy.featureProposalRequest("నీ యాప్‌లో కొత్త థీమ్ ఫీచర్ యాడ్ చేయకు"))
        assertEquals("repository-overview", policy.sourceAnalysisTarget("detect your bugs"))
        val path = "tools/evo/repair_engine.py:12"
        assertTrue(reader.allowedReviewSpec(path))
        assertEquals(path, policy.sourceAnalysisTarget("AI source review: " + path))
        assertFalse(reader.allowedReviewSpec("../secret.kt"))
        assertFalse(reader.allowedReviewSpec(".env"))
        assertFalse(reader.allowedReviewSpec(path + ":1"))
    }

    @Test fun irScenesRequireBoundedExplicitPulsePairs() {
        val policy = com.example.control.IrPulsePolicy
        val scene = policy.parse("38000: 9000,4500,560,560\n40000: 1000,1000")!!
        assertEquals(2, scene.size)
        assertEquals(38000, scene.first().frequency)
        assertArrayEquals(intArrayOf(9000,4500,560,560), scene.first().pulses)
        listOf("", "0: 100,100", "38000: 0,100", "38000: 100", "38000: 100,abc",
            "38000: 100000,100000,100000,100000,100000,100000",
            List(5) { "38000: 100,100" }.joinToString("\n")).forEach { assertNull(it, policy.parse(it)) }
    }

    @Test fun rawIrImportAndPublicWatchValidation() {
        val raw = "Filetype: IR signals file\nVersion: 1\n#\nname: TV\n type: raw\nfrequency: 38000\nduty_cycle: 0.33\ndata: 9000 4500 560 560"
        val policy = com.example.control.IrPulsePolicy
        assertEquals("38000: 9000 4500 560 560", policy.importRaw(raw))
        assertNull(policy.importRaw(raw.replace("type: raw", "type: parsed")))
        assertNull(policy.importRaw(raw.replace("duty_cycle: 0.33", "duty_cycle: 0.9")))
        val watch = com.example.evo.WebsiteWatchPolicy
        assertEquals("https://example.org/news", watch.normalizedUrl("https://example.org/news"))
        listOf("http://example.org", "https://127.0.0.1", "https://test.local",
            "https://user@example.org", "https://example.org/?token=abc",
            "https://example.org:8080", "https://example.org/#fragment").forEach { assertNull(it, watch.normalizedUrl(it)) }
        assertEquals("repository-overview",
            com.example.ai.CodingRequestPolicy.sourceAnalysisTarget("full source audit"))
    }

    @Test fun protectedCoreReviewAndOwnerLabeledIrMatching() {
        val policy = com.example.ai.CodingRequestPolicy
        val path = "app/src/main/java/com/example/voice/MicLease.kt:42"
        assertEquals(path, policy.protectedCoreReviewTarget("protected core review: " + path))
        assertEquals(path, policy.sourceAnalysisTarget("protected core review: " + path))
        assertTrue(policy.protectedCoreSource(path))
        assertEquals(path, policy.sourceAnalysisTarget("AI source review: " + path))
        assertFalse(policy.protectedCoreSource("app/src/main/java/com/example/ai/CreatorIdentity.kt"))
        assertNull(policy.protectedCoreReviewTarget("do not protected core review: " + path))
        assertNull(policy.protectedCoreReviewTarget("protected core review: ../MicLease.kt"))
        assertNull(policy.protectedCoreReviewTarget("protected core review: app/src/main/java/com/example/security/KeystoreCryptoManager.kt"))
        val raw = "38000: 9000,4500,560,560,560,1690,560,560"
        val observed = "39000: 9100,4550,580,570,550,1600,570,570"
        val profiles = mapOf("Owner A" to raw, "Owner B" to raw, "Different" to "56000: 9000,4500,560,560,560,1690,560,560")
        assertEquals(listOf("Owner A", "Owner B"), com.example.control.IrPulsePolicy.matchingProfiles(observed, profiles))
        assertTrue(com.example.control.IrPulsePolicy.matchingProfiles("38000: 100,100", profiles).isEmpty())
        assertEquals("SEND 38000:9000,4500,560,560,560,1690,560,560\n", com.example.control.OwnedUsbIrBridge.payload(raw))
        assertNull(com.example.control.OwnedUsbIrBridge.payload(raw + "\n" + raw))
        assertNull(com.example.control.OwnedUsbIrBridge.payload("RUN arbitrary command"))
    }

    @Test fun scheduledIrWindowRejectsEarlyLateAndInvalidExecution() {
        val policy = com.example.control.OwnedIrSleepTimer
        assertFalse(policy.withinWindow(1000L, 999L))
        assertTrue(policy.withinWindow(1000L, 1000L))
        assertTrue(policy.withinWindow(1000L, 301000L))
        assertFalse(policy.withinWindow(1000L, 301001L))
        assertFalse(policy.withinWindow(-1L, 1000L))
    }

    @Test fun sensorSceneRequiresCrossingAndFiresOnlyOnce() {
        val crossing = com.example.control.IrPulsePolicy.DarknessCrossing(20f)
        assertFalse(crossing.sample(5f))
        assertFalse(crossing.sample(Float.NaN))
        assertFalse(crossing.sample(21f))
        assertFalse(crossing.sample(25f))
        assertFalse(crossing.sample(20f))
        assertTrue(crossing.sample(19f))
        assertFalse(crossing.sample(2f))
        assertFalse(crossing.sample(40f))
        assertFalse(crossing.sample(1f))
    }

}
