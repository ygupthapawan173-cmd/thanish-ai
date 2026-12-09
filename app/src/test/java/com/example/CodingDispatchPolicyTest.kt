package com.example

import com.example.autonomous.CodingDispatchPolicy
import com.example.autonomous.CodingRunPhase
import com.example.autonomous.CodingRunReceipt
import com.example.autonomous.CodingRunSnapshot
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
            assertTrue(com.example.autonomous.AutonomousEvolutionEngine.isBareRepairRequest(command))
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
        assertEquals(CodingDispatchPolicy.REPOSITORY_OVERVIEW, policy.sourceAnalysisTarget("detect your bugs"))
        val path = "tools/evo/repair_engine.py:12"
        assertTrue(reader.allowedReviewSpec(path))
        assertEquals(path, policy.sourceAnalysisTarget("AI source review: " + path))
        assertNotNull(com.example.autonomous.SecureSelfUpdater.evolutionProposalInputs("Review source", path))
        assertFalse(reader.allowedReviewSpec("../secret.kt"))
        assertFalse(reader.allowedReviewSpec(".env"))
        assertFalse(reader.allowedReviewSpec(path + ":1"))
        assertNull(com.example.autonomous.SecureSelfUpdater.evolutionProposalInputs("Review source", ".env"))
    }

    @Test fun lockedEvolutionIntakeRequiresExactUnexpiredNonce() {
        val pending = MainActivity.Companion.PendingEvolutionCommand("nonce", "Add feature: calculator", "digest", 120_000L)
        assertTrue(pending.matches("nonce", 119_999L))
        assertFalse(pending.matches("nonce", 120_000L))
        assertFalse(pending.matches("other", 1L))
        assertFalse(pending.matches("", 1L))
        assertFalse(pending.matches("nonce", -1L))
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
        assertEquals(CodingDispatchPolicy.REPOSITORY_OVERVIEW,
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

    @Test fun automaticCrashTargetsKeepProtectedFilesReadOnly() {
        val handler = com.example.security.CrashSelfRepairHandler
        assertEquals("app/src/main/java/com/example/ai/OfflineUnitConverter.kt:42",
            handler.automaticTarget("com.example.ai.OfflineUnitConverter", "OfflineUnitConverter.kt", 42, true))
        assertNull(handler.automaticTarget("com.example.omega.OnlineBackgroundVoiceService", "OnlineBackgroundVoiceService.kt", 42, true))
        assertEquals("app/src/main/java/com/example/omega/OnlineBackgroundVoiceService.kt:42",
            handler.diagnosticTarget("com.example.omega.OnlineBackgroundVoiceService", "OnlineBackgroundVoiceService.kt", 42))
        assertNull(handler.diagnosticTarget("com.example.omega.Other", "../secret.kt", 42))
        assertNull(handler.diagnosticTarget("other.App", "App.kt", 42))
        assertNull(handler.automaticTarget("com.example.ai.OfflineUnitConverter", "OfflineUnitConverter.kt", 42, false))
        assertNull(handler.automaticTarget("com.example.ai.OfflineUnitConverter", "SourceFile", 42, true))
    }

    @Test fun runtimeRepairUsesFirstApplicationFrameNotLaterUtilityFrame() {
        val handler = com.example.security.CrashSelfRepairHandler
        val utility = "at com.example.ai.OfflineUnitConverter.convert(OfflineUnitConverter.kt:42)"
        val protected = "at com.example.omega.OnlineBackgroundVoiceService.run(OnlineBackgroundVoiceService.kt:30)"
        assertEquals("app/src/main/java/com/example/ai/OfflineUnitConverter.kt:42",
            handler.repairTargetFromStack(utility))
        assertNull(handler.repairTargetFromStack(protected + "\n" + utility))
        assertNull(handler.repairTargetFromStack("at com.example.omega.OnlineBackgroundVoiceService.run(Native Method)\n" + utility))
        assertNull(handler.repairTargetFromStack("at other.App.run(App.kt:12)"))
        assertTrue(com.example.ai.CodingRequestPolicy.codeDraftAllowed("Create a Kotlin class for an offline calculator"))
    }

    @Test fun onlyTerminalPhasesPermitNextQueuedCodingTaskWithoutRefresh() {
        CodingRunPhase.entries.forEach { phase ->
            assertEquals(phase !in setOf(CodingRunPhase.VERIFIED, CodingRunPhase.FAILED, CodingRunPhase.CANCELLED),
                CodingDispatchPolicy.requiresCompletionCheck(phase))
        }
        assertTrue(com.example.autonomous.CodingDispatchBridge.isLocallyQueued("Queued locally: 1 pending"))
        assertFalse(com.example.autonomous.CodingDispatchBridge.isLocallyQueued("Coding task #123 submitted"))
    }

    @Test fun pendingQueueRoundTripPreservesFifoAndAmbiguousDispatchMarker() {
        val tokenDigest = CodingDispatchPolicy.sha256("test-owner-token")
        val first = com.example.autonomous.CodingPendingTask("Add feature", "", tokenDigest)
        val second = com.example.autonomous.CodingPendingTask("Review source", "repository-overview", tokenDigest)
        val queue = com.example.autonomous.CodingPendingQueue(listOf(first, second), paused = true)
        val encoded = queue.encode().toString()
        assertFalse(encoded.contains("test-owner-token"))
        assertEquals(queue, com.example.autonomous.CodingPendingQueue.decode(encoded))
        assertEquals(listOf(first, second), com.example.autonomous.CodingPendingQueue.decode(encoded).tasks)
        assertTrue(com.example.autonomous.CodingPendingQueue.decode(encoded).paused)
        for (invalid in listOf(
            queue.copy(tasks = List(9) { first }),
            queue.copy(tasks = listOf(first, first)),
            queue.copy(tasks = listOf(first, second.copy(tokenDigest = "b".repeat(64)))),
            queue.copy(tasks = listOf(first.copy(task = ""))))) {
            assertTrue(runCatching { com.example.autonomous.CodingPendingQueue.decode(invalid.encode().toString()) }.isFailure)
        }
    }

    private fun snapshot(
        status: String = "completed",
        conclusion: String = "success",
        jobs: List<Pair<String, String>> = listOf("propose" to "success", "proposal_preflight" to "success", "owner_queue_intake" to "success"),
        artifacts: List<Pair<String, Boolean>> = listOf(
            "FRIDAY-owner-review-candidate" to false,
            "FRIDAY-proposal-preflight-report" to false
        ),
        sha: String = "a".repeat(40)
    ) = CodingRunSnapshot(
        runId = 12345L,
        status = status,
        conclusion = conclusion,
        headSha = sha,
        branch = "main",
        event = "workflow_dispatch",
        runAttempt = 1,
        htmlUrl = "https://github.com/x/y/actions/runs/12345",
        jobs = jobs.map { (name, result) ->
            com.example.autonomous.CodingJob(name, "completed", result, if (result == "failure") "Verify" else null)
        },
        artifacts = artifacts.map { (name, expired) ->
            com.example.autonomous.CodingArtifact(name, expired, 1024L, "https://example.invalid/$name")
        }
    )

    @Test fun runningAndQueuedPhasesAreNotCancellableAfterCompletion() {
        assertEquals(CodingRunPhase.QUEUED, CodingDispatchPolicy.phaseOf(snapshot(status = "queued", conclusion = ""), false))
        assertEquals(CodingRunPhase.RUNNING, CodingDispatchPolicy.phaseOf(snapshot(status = "in_progress", conclusion = ""), false))
        assertTrue(CodingDispatchPolicy.cancelAllowed(CodingRunPhase.QUEUED))
        assertTrue(CodingDispatchPolicy.cancelAllowed(CodingRunPhase.RUNNING))
        assertFalse(CodingDispatchPolicy.cancelAllowed(CodingRunPhase.VERIFIED))
        assertFalse(CodingDispatchPolicy.cancelAllowed(CodingRunPhase.FAILED))
    }

    @Test fun featureIntakeReportsQueueAcceptanceNotImplementation() {
        val queued = snapshot(jobs = listOf("owner_feature_intake" to "success"), artifacts = emptyList())
        assertEquals(CodingRunPhase.UNKNOWN, CodingDispatchPolicy.phaseOf(queued, false))
        assertTrue(CodingDispatchPolicy.summary(queued, false).contains("unverified"))
        assertEquals(CodingRunPhase.FAILED, CodingDispatchPolicy.phaseOf(
            queued.copy(jobs = listOf(com.example.autonomous.CodingJob("owner_feature_intake", "completed", "failure", null))), false))
    }

    @Test fun automaticFeatureNeedsBothTestsAndPublicationNotJustIntake() {
        val jobs = listOf("owner_feature_intake" to "success", "propose" to "success",
            "proposal_preflight" to "success", "verify" to "success", "publish" to "success")
        val artifacts = listOf("FRIDAY-owner-review-candidate" to false,
            "FRIDAY-proposal-preflight-report" to false, "FRIDAY-reviewed-rollback" to false)
        val verified = snapshot(jobs = jobs, artifacts = artifacts)
        assertEquals(CodingRunPhase.VERIFIED, CodingDispatchPolicy.phaseOf(verified, false))
        assertTrue(CodingDispatchPolicy.summary(verified, false).contains("main publication completed"))
        assertEquals(CodingRunPhase.FAILED, CodingDispatchPolicy.phaseOf(snapshot(jobs = jobs.dropLast(1), artifacts = artifacts), false))
        assertEquals(CodingRunPhase.UNKNOWN, CodingDispatchPolicy.phaseOf(snapshot(jobs = jobs, artifacts = artifacts.dropLast(1)), false))
    }

    @Test fun skippedFeatureIntakeDoesNotInvalidateOrdinaryProposal() {
        val ordinary = snapshot(jobs = listOf("owner_feature_intake" to "skipped",
            "propose" to "success", "proposal_preflight" to "success", "owner_queue_intake" to "success"))
        assertEquals(CodingRunPhase.VERIFIED, CodingDispatchPolicy.phaseOf(ordinary, false))
        assertFalse(CodingDispatchPolicy.summary(ordinary, false).contains("implementation pending"))
    }

    @Test fun successIsOnlyVerifiedWithJobsAndArtifacts() {
        assertEquals(CodingRunPhase.VERIFIED, CodingDispatchPolicy.phaseOf(snapshot(), false))
        // Missing compile/test job must not be reported as verified.
        assertEquals(CodingRunPhase.FAILED, CodingDispatchPolicy.phaseOf(
            snapshot(jobs = listOf("propose" to "success")), false))
        assertEquals(CodingRunPhase.FAILED, CodingDispatchPolicy.phaseOf(
            snapshot(jobs = listOf("propose" to "success", "proposal_preflight" to "success")), false))
        // Expired artifact is not a verified result.
        assertEquals(CodingRunPhase.UNKNOWN, CodingDispatchPolicy.phaseOf(
            snapshot(artifacts = listOf("FRIDAY-owner-review-candidate" to true,
                "FRIDAY-proposal-preflight-report" to true)), false))
        // Failed preflight keeps the code unverified and unapplied.
        assertEquals(CodingRunPhase.FAILED, CodingDispatchPolicy.phaseOf(
            snapshot(jobs = listOf("propose" to "success", "proposal_preflight" to "failure")), false))
    }

    @Test fun readOnlyReviewNeedsOnlyItsOwnArtifact() {
        val review = snapshot(
            jobs = listOf("propose" to "success"),
            artifacts = listOf("FRIDAY-read-only-source-review" to false)
        )
        assertEquals(CodingRunPhase.VERIFIED, CodingDispatchPolicy.phaseOf(review, true))
        // The same run read as a patch proposal lacks the preflight job: never verified.
        assertEquals(CodingRunPhase.FAILED, CodingDispatchPolicy.phaseOf(review.copy(jobs = listOf(
            com.example.autonomous.CodingJob("propose", "completed", "success", null))), false))
        assertTrue(CodingDispatchPolicy.summary(review, true).contains("no code changed"))
    }

    @Test fun trackedRunMustMatchWorkflowBranchAndId() {
        val good = snapshot().copy(workflowPath = ".github/workflows/autonomous-self-upgrade.yml")
        assertTrue(CodingDispatchPolicy.matchesTrackedWorkflow(good, good.runId))
        assertFalse(CodingDispatchPolicy.matchesTrackedWorkflow(good, good.runId + 1))
        assertFalse(CodingDispatchPolicy.matchesTrackedWorkflow(good.copy(workflowPath = ".github/workflows/build-apk.yml"), good.runId))
        assertFalse(CodingDispatchPolicy.matchesTrackedWorkflow(good.copy(branch = "v115-omega-brain"), good.runId))
    }

    @Test fun wrongBranchOrEventIsNeverVerified() {
        val foreign = snapshot().copy(branch = "v115-omega-brain")
        assertEquals(CodingRunPhase.UNKNOWN, CodingDispatchPolicy.phaseOf(foreign, false))
        assertEquals(CodingRunPhase.UNKNOWN, CodingDispatchPolicy.phaseOf(snapshot().copy(event = "push"), false))
        assertEquals(CodingRunPhase.UNKNOWN, CodingDispatchPolicy.phaseOf(snapshot(sha = "not-a-sha"), false))
        assertTrue(CodingDispatchPolicy.summary(foreign, false).contains("unverified"))
    }

    @Test fun cancellationAndFailureSummariesCarryEvidence() {
        assertEquals(CodingRunPhase.CANCELLED, CodingDispatchPolicy.phaseOf(
            snapshot(conclusion = "cancelled"), false))
        val failed = snapshot(conclusion = "failure",
            jobs = listOf("propose" to "success", "proposal_preflight" to "failure"))
        val summary = CodingDispatchPolicy.summary(failed, false)
        assertTrue(summary.contains("proposal_preflight"))
        assertTrue(summary.contains("nothing applied"))
    }

    @Test fun receiptRoundTripsWithoutCredential() {
        val receipt = CodingRunReceipt(99L, "b".repeat(64), 1_700_000_000_000L,
            "main", readOnly = false, phase = CodingRunPhase.RUNNING)
        val encoded = receipt.encode().toString()
        assertFalse(encoded.contains("token"))
        assertEquals(receipt, CodingRunReceipt.decode(encoded))
        assertNull(CodingRunReceipt.decode(null))
        assertNull(CodingRunReceipt.decode("{}"))
        assertNull(CodingRunReceipt.decode(receipt.encode().put("branch", "v115-omega-brain").toString()))
        assertNull(CodingRunReceipt.decode(receipt.encode().put("task_sha256", "bad").toString()))
    }

    @Test fun taskValidationIsBounded() {
        assertNull(CodingDispatchPolicy.validateTask("fix the wake timeout", ""))
        assertNotNull(CodingDispatchPolicy.validateTask("   ", ""))
        // User requests support 15,000 characters plus dispatch instruction overhead.
        assertNull(CodingDispatchPolicy.validateTask("x".repeat(1201), ""))
        assertNull(CodingDispatchPolicy.validateTask("x".repeat(15_000), ""))
        assertNull(CodingDispatchPolicy.validateTask("x".repeat(CodingDispatchPolicy.MAX_TASK_CHARS), ""))
        assertNotNull(CodingDispatchPolicy.validateTask("x".repeat(CodingDispatchPolicy.MAX_TASK_CHARS + 1), ""))
        assertNull(CodingDispatchPolicy.validateTask("repair", "x".repeat(CodingDispatchPolicy.MAX_SOURCE_CHARS)))
        assertNotNull(CodingDispatchPolicy.validateTask("repair", "x".repeat(CodingDispatchPolicy.MAX_SOURCE_CHARS + 1)))
        assertEquals(20_000L, CodingDispatchPolicy.pollDelayMs(99))
        assertEquals(2_000L, CodingDispatchPolicy.pollDelayMs(1))
        assertEquals("ca978112ca1bbdcafac231b39a23dc4da786eff8147c4e72b9807785afee48bb",
            CodingDispatchPolicy.sha256("a"))
    }

    @Test fun currentGitHubRunIdsAreAcceptedWithoutIntTruncation() {
        val id = 47_644_999_383L
        assertTrue(CodingDispatchPolicy.validRunId(id))
        assertTrue(CodingDispatchPolicy.validRunId(Long.MAX_VALUE))
        assertFalse(CodingDispatchPolicy.validRunId(0L))
        assertFalse(CodingDispatchPolicy.validRunId(-1L))
        val receipt = CodingRunReceipt(id, "b".repeat(64), 1_700_000_000_000L,
            "main", readOnly = false)
        assertEquals(receipt, CodingRunReceipt.decode(receipt.encode().toString()))
        assertEquals(id, CodingDispatchPolicy.parseRun("""{"id":$id,"status":"in_progress"}""")?.runId)
    }

    @Test fun verifiedReviewArtifactIsBoundedAndPinned() {
        val sha = "a".repeat(40)
        val buffer = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(buffer).use { zip ->
            zip.putNextEntry(java.util.zip.ZipEntry("friday-source-review.json"))
            zip.write(org.json.JSONObject().put("base_sha", sha).put("mode", "read_only").put("review", "Inspect null handling.").toString().toByteArray())
            zip.closeEntry()
        }
        assertEquals("Inspect null handling.", CodingDispatchPolicy.decodeReviewArchive(buffer.toByteArray(), sha))
        assertNull(CodingDispatchPolicy.decodeReviewArchive(buffer.toByteArray(), "b".repeat(40)))
        assertFalse(CodingDispatchPolicy.allowedArtifactApi("https://example.invalid/actions/artifacts/1/zip"))
        assertTrue(CodingDispatchPolicy.allowedArtifactApi("https://api.github.com/repos/${CodingDispatchPolicy.REPO}/actions/artifacts/1/zip"))
        assertTrue(CodingDispatchPolicy.allowedArtifactRedirect("https://productionresultssa1.blob.core.windows.net/actions-results/report?sig=x"))
        assertFalse(CodingDispatchPolicy.allowedArtifactRedirect("https://productionresultssa1.blob.core.windows.net.evil.invalid/report"))
    }

    @Test fun githubPayloadsAreParsedDefensively() {
        val run = CodingDispatchPolicy.parseRun(
            """{"id":987,"status":"in_progress","conclusion":"","head_sha":"${"c".repeat(40)}",
               "head_branch":"main","event":"workflow_dispatch","run_attempt":1}""")
        assertNotNull(run)
        assertEquals(987L, run!!.runId)
        assertEquals(CodingRunPhase.RUNNING, CodingDispatchPolicy.phaseOf(run, false))
        assertNull(CodingDispatchPolicy.parseRun("{\"id\":0}"))
        assertNull(CodingDispatchPolicy.parseRun("not json"))

        val jobs = CodingDispatchPolicy.parseJobs(
            """{"jobs":[{"name":"proposal_preflight","status":"completed","conclusion":"failure",
               "steps":[{"name":"Checkout","conclusion":"success"},{"name":"Verify","conclusion":"failure"}]}]}""")
        assertEquals(1, jobs.size)
        assertEquals("Verify", jobs.single().failedStep)

        val artifacts = CodingDispatchPolicy.parseArtifacts(
            """{"artifacts":[{"name":"FRIDAY-proposal-preflight-report","expired":false,"size_in_bytes":42}]}""")
        assertEquals(1, artifacts.size)
        assertFalse(artifacts.single().expired)
    }
    @Test fun cancelledPublicationNeverClaimsNoCodeWasApplied() {
        val cancelled = snapshot(conclusion = "cancelled", jobs = listOf("publish" to "cancelled"))
        assertTrue(CodingDispatchPolicy.summary(cancelled, false).contains("verify publication"))
        val failed = snapshot(conclusion = "failure", jobs = listOf("proposal_preflight" to "failure"))
        assertTrue(CodingDispatchPolicy.summary(failed, false).contains(failed.headSha))
    }
}
