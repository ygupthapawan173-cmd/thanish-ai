package com.example

import com.example.autonomous.AutoUpdateCheckPolicy as P
import org.junit.Assert.*
import org.junit.Test

class V113UpdateLifecycleTest {
    @Test fun diagnosticsRedactOAuthSecretsAndSignedUrlCredentials() {
        val clean = com.example.security.DiagnosticRedaction::clean
        val samples = listOf(
            "refresh_token=sampleRefreshValue" to "sampleRefreshValue",
            "{\"client_secret\":\"sampleClientValue\"}" to "sampleClientValue",
            "ID_TOKEN: sampleIdentityValue" to "sampleIdentityValue",
            "Authorization: Basic sampleBasicValue" to "sampleBasicValue",
            "Cookie: session=sampleCookieValue" to "sampleCookieValue",
            "https://example.com/file?X-Amz-Signature=sampleSignatureValue" to "sampleSignatureValue",
            "https://example.com/file?X-Amz-Security-Token=sampleSignedToken" to "sampleSignedToken"
        )
        for ((input, credential) in samples) {
            val output = clean(input)
            assertFalse(output.contains(credential))
            assertTrue(output.contains("[REDACTED]"))
            assertEquals(output, clean(output))
        }
        assertEquals("HTTP 503 Service Unavailable", clean("HTTP 503 Service Unavailable"))
    }

    @Test fun workflowStatusIgnoresIsolatedQaAndNonOwnerEvents() {
        val eligible = com.example.autonomous.SecureSelfUpdater.Companion::workflowRunEligible
        assertTrue(eligible("build-apk.yml", "main", "push"))
        assertTrue(eligible("build-apk.yml", "main", "workflow_dispatch"))
        assertFalse(eligible("build-apk.yml", "v115-omega-brain", "push"))
        assertFalse(eligible("build-apk.yml", "friday-ultimate-integration-398", "push"))
        assertTrue(eligible("autonomous-self-upgrade.yml", "main", "repository_dispatch"))
        assertTrue(eligible("autonomous-self-upgrade.yml", "main", "workflow_dispatch"))
        assertFalse(eligible("autonomous-self-upgrade.yml", "v115-omega-brain", "workflow_dispatch"))
        assertFalse(eligible("autonomous-self-upgrade.yml", "friday-ultimate-integration-398", "push"))
        assertFalse(eligible("autonomous-self-upgrade.yml", "v115-omega-brain", "push"))
        assertFalse(eligible("other.yml", "main", "workflow_dispatch"))
    }

    @Test fun inAppEvolutionCanOnlyRequestProposalOrReadOnlyReview() {
        val input = com.example.autonomous.SecureSelfUpdater.Companion::evolutionProposalInputs
        val proposal = input("Fix calculator rounding", "")!!
        assertEquals("Fix calculator rounding", proposal.getString("proposal_task"))
        assertEquals("", proposal.getString("review_source"))
        assertFalse(proposal.has("patches"))
        assertFalse(proposal.has("reviewed_base"))
        val path = "app/src/main/java/com/example/voice/MicLease.kt:42"
        assertEquals(path, input("Review null handling", path)!!.getString("review_source"))
        assertNull(input("Review", "../secret.kt"))
        val workflow = ".github/workflows/build-apk.yml"
        assertEquals(workflow, input("Review", workflow)!!.getString("review_source"))
        assertNull(input("Review", ".github/secrets.yml"))
        assertNull(input("Review", path + ":1"))
        assertNull(input("", ""))
        assertNull(input("AIza" + "A".repeat(35), ""))
        val longRequest = "x".repeat(15_000)
        assertEquals(longRequest, input(longRequest, "")!!.getString("proposal_task"))
        assertNull(input("x".repeat(16_001), ""))
    }

    @Test fun diagnosticDispatchOnlyAcceptsNumericRunIds() {
        val input = com.example.autonomous.SecureSelfUpdater.Companion::evolutionDiagnosisInputs
        assertEquals("47346922567", input("47346922567")!!.getString("failed_run_id"))
        assertFalse(input("47346922567")!!.has("patches"))
        assertNull(input("0"))
        assertNull(input("1/../../"))
        assertNull(input("a".repeat(20)))
        assertNull(input("1".repeat(21)))
    }

    @Test fun isolatedQaStatusIsSeparateFromReleaseStatus() {
        val eligible = com.example.autonomous.SecureSelfUpdater.Companion::qaWorkflowRunEligible
        assertTrue(eligible("build-apk.yml", "friday-ultimate-integration-398", "push"))
        assertTrue(eligible("autonomous-self-upgrade.yml", "friday-ultimate-integration-398", "workflow_dispatch"))
        assertFalse(eligible("build-apk.yml", "v115-omega-brain", "push"))
        assertFalse(eligible("autonomous-self-upgrade.yml", "main", "repository_dispatch"))
        assertFalse(eligible("other.yml", "friday-ultimate-integration-398", "push"))
    }

    @Test fun workflowStatusDoesNotReportAnOldSuccessAsCurrentOrUnknownAsGreen() {
        val summary = com.example.autonomous.SecureSelfUpdater.Companion::workflowRunSummary
        assertEquals("#392 · running", summary(392, "in_progress", ""))
        assertEquals("#393 · failure", summary(393, "completed", "failure"))
        assertEquals("#394 · success", summary(394, "completed", "success"))
        assertEquals("#395 · completed; outcome unknown", summary(395, "completed", ""))
        assertEquals("#396 · queued", summary(396, "queued", ""))
        assertNull(summary(0, "completed", "success"))
    }
    @Test fun updateTagsRespectActualInstalledVersionCode() {
        val name = "V113 PREMIUM VOICE INTELLIGENCE"
        val policy = com.example.autonomous.ReleaseVersionPolicy
        assertTrue(policy.newerBuild("v113-build-130",name,129L))
        assertFalse(policy.newerBuild("v113-build-130",name,130L))
        assertFalse(policy.newerBuild("v113-build-130",name,131L))
        assertFalse(policy.newerBuild("v113-build-2100000001",name,121L))
        assertTrue(policy.newerBuild("v114",name,130L))
        assertTrue(policy.newerBuild("v1000-build-1322", "V1000.321", 1321L))
        assertTrue(policy.newerBuild("v1000-build-1322", name, 441L))
        assertFalse(policy.newerBuild("v1000-build-1321", "V1000.321", 1321L))
        assertFalse(policy.newerBuild("v113-build-9999", "V1000.321", 1321L))
        assertFalse(policy.newerBuild("v1000-build-2100000001", "V1000.321", 1321L))
    }
    @Test fun apkPathAllowsPlatformCacheAliasButRejectsRedirectedDescendants() {
        val root = java.nio.file.Files.createTempDirectory("jarvis-update-path").toFile()
        val policy = com.example.autonomous.UpdateTransferPolicy
        try {
            val cache = java.io.File(root, "cache").apply { mkdirs() }
            val alias = java.io.File(root, "cache-alias")
            java.nio.file.Files.createSymbolicLink(alias.toPath(), cache.toPath())
            val dir = policy.updateDirectory(alias)
            assertEquals(java.io.File(cache.canonicalFile, "updates"), dir)
            val apk = java.io.File(dir, "infinity-update-test.apk").apply { writeText("test") }
            assertEquals(apk, policy.verifiedApkPath(alias, java.io.File(alias, "updates/" + apk.name)))
            val outside = java.io.File(root, "infinity-update-outside.apk").apply { writeText("outside") }
            val redirected = java.io.File(dir, "infinity-update-link.apk")
            java.nio.file.Files.createSymbolicLink(redirected.toPath(), outside.toPath())
            for (candidate in listOf(outside, redirected, java.io.File(dir, "infinity-update-missing.apk"))) {
                try {
                    policy.verifiedApkPath(alias, candidate)
                    fail("Expected APK path rejection: " + candidate.name)
                } catch (_: IllegalArgumentException) { }
            }
            val otherCache = java.io.File(root, "other-cache").apply { mkdirs() }
            java.nio.file.Files.createSymbolicLink(java.io.File(otherCache, "updates").toPath(), dir.toPath())
            try {
                policy.updateDirectory(otherCache)
                fail("Expected redirected update directory rejection")
            } catch (_: IllegalArgumentException) { }
        } finally {
            java.nio.file.Files.walk(root.toPath()).use { stream ->
                stream.sorted(java.util.Comparator.reverseOrder()).forEach { java.nio.file.Files.deleteIfExists(it) }
            }
        }
    }

    @Test fun newestCompleteReleaseSkipsUnfinishedAssetsButNotDraftsOrInvalidUrls() {
        val repo = "owner/repo"
        val apk = "JARVIS-V1000-OMEGA-CORE.apk"
        fun release(version: Int, state: String, draft: Boolean = false): org.json.JSONObject {
            val tag = "v1000-build-$version"
            fun asset(name: String, uploadState: String, bytes: Long) = org.json.JSONObject()
                .put("name", name).put("state", uploadState).put("size", bytes)
                .put("browser_download_url", "https://github.com/$repo/releases/download/$tag/$name")
            return org.json.JSONObject().put("tag_name", tag).put("draft", draft)
                .put("assets", org.json.JSONArray().put(asset(apk, state, 100L))
                    .put(asset("$apk.sha256", "uploaded", 90L)))
        }
        val releases = org.json.JSONArray().put(release(1702, "starter"))
            .put(release(1703, "uploaded", true)).put(release(1701, "uploaded"))
        assertEquals("v1000-build-1701", com.example.autonomous.UpdateTransferPolicy
            .newestCompleteRelease(releases, repo)?.optString("tag_name"))
        assertNull(com.example.autonomous.UpdateTransferPolicy.newestCompleteRelease(releases, "other/repo"))
    }

    @Test fun persistentUpdateSurvivesCacheRemovalAndDistinguishesMissingFromUnsafe() {
        val root = java.nio.file.Files.createTempDirectory("jarvis-private-update").toFile()
        val policy = com.example.autonomous.UpdateTransferPolicy
        try {
            val cache = java.io.File(root, "cache").apply { mkdirs() }
            val files = java.io.File(root, "files").apply { mkdirs() }
            val dir = policy.updateDirectory(files)
            val apk = java.io.File(dir, "infinity-update-ready.apk").apply { writeText("verified bytes") }
            policy.updateDirectory(cache)
            cache.deleteRecursively()
            assertEquals(apk, policy.verifiedApkPath(files, apk))
            check(apk.delete())
            try {
                policy.verifiedApkPath(files, apk)
                fail("Expected recoverable missing file")
            } catch (e: com.example.autonomous.UpdateTransferPolicy.MissingUpdateApk) {
                assertTrue(policy.recoverMissingApk(e, apk))
            }
            val outside = java.io.File(root, "infinity-update-outside.apk").apply { writeText("outside") }
            try {
                policy.verifiedApkPath(files, outside)
                fail("Expected path rejection")
            } catch (e: IllegalArgumentException) {
                assertFalse(policy.recoverMissingApk(e, outside))
            }
            assertFalse(policy.recoverMissingApk(SecurityException("signer mismatch"), apk))
        } finally { root.deleteRecursively() }
    }

    @Test fun removedPrivateUpdateDirectoryCanBeRecreatedWithoutTrustingOutsidePaths() {
        val root = java.nio.file.Files.createTempDirectory("jarvis-update-recovery").toFile()
        val policy = com.example.autonomous.UpdateTransferPolicy
        try {
            val dir = policy.updateDirectory(root)
            val apk = java.io.File(dir, "infinity-update-recovery.apk")
            check(dir.delete())
            val error = runCatching { policy.verifiedApkPath(root, apk) }.exceptionOrNull()
            assertTrue(error is com.example.autonomous.UpdateTransferPolicy.MissingUpdateApk)
            assertTrue(policy.recoverMissingApk(requireNotNull(error), apk))
            val outside = java.io.File(root, apk.name)
            val outsideError = runCatching { policy.verifiedApkPath(root, outside) }.exceptionOrNull()
            assertFalse(policy.recoverMissingApk(requireNotNull(outsideError), outside))
            assertEquals(dir, policy.updateDirectory(root))
            apk.writeText("new verified transfer")
            assertEquals(apk, policy.verifiedApkPath(root, apk))
        } finally { root.deleteRecursively() }
    }

    @Test fun onlyOldOwnedUpdateFilesAreEligibleForCleanup() {
        val now = 10L * 24L * 60L * 60L * 1000L
        val policy = com.example.autonomous.UpdateTransferPolicy
        assertTrue(policy.staleUpdateFile("infinity-update-old.apk", 1L, now))
        assertFalse(policy.staleUpdateFile("infinity-update-active.apk", now - 1000L, now))
        assertFalse(policy.staleUpdateFile("other.apk", 1L, now))
        assertFalse(policy.staleUpdateFile("infinity-update-old.apk", now + 1L, now))
        assertFalse(policy.staleUpdateFile("infinity-update-old.apk", 0L, now))
    }
    @Test fun startupCleanupPreservesRecentAndUnrelatedFiles() {
        val cache = java.nio.file.Files.createTempDirectory("jarvis-cache-test").toFile()
        try {
            val dir = java.io.File(cache, "updates").apply { mkdirs() }
            val now = System.currentTimeMillis()
            val stale = java.io.File(dir, "infinity-update-stale.apk").apply {
                writeText("stale")
                check(setLastModified(now - 8L * 24L * 60L * 60L * 1000L))
            }
            val active = java.io.File(dir, "infinity-update-recent.apk").apply { writeText("recent") }
            val unrelated = java.io.File(dir, "other.apk").apply { writeText("keep") }
            assertEquals(1, com.example.autonomous.UpdateTransferPolicy.pruneStaleUpdates(cache, now))
            assertFalse(stale.exists())
            assertTrue(active.exists())
            assertTrue(unrelated.exists())
        } finally { cache.deleteRecursively() }
    }
    @Test fun normalCacheBudgetPreservesRecentInstallerAndForeignFiles() {
        val cache = java.nio.file.Files.createTempDirectory("jarvis-budget-test").toFile()
        try {
            val now = System.currentTimeMillis()
            val audio = java.io.File(cache, "system-voice-old.wav").apply {
                writeText("old")
                check(setLastModified(now - 700_000L))
            }
            val recent = java.io.File(cache, "system-voice-active.wav").apply { writeText("active") }
            val unknown = java.io.File(cache, "unrelated.bin").apply { writeText("keep") }
            val dir = java.io.File(cache, "updates").apply { mkdirs() }
            val apk = java.io.File(dir, "infinity-update-recent.apk").apply {
                java.io.RandomAccessFile(this, "rw").use { it.setLength(60L * 1024 * 1024) }
            }
            val result = com.example.autonomous.UpdateTransferPolicy.maintainCache(cache, now)
            assertFalse(audio.exists())
            assertTrue(recent.exists())
            assertTrue(unknown.exists())
            assertTrue(apk.exists())
            assertEquals(1, result.removedFiles)
            assertEquals(60L * 1024 * 1024, result.protectedUpdateBytes)
            assertTrue(result.withinTarget)
            assertTrue(result.withinIdleTarget)
            java.io.RandomAccessFile(unknown, "rw").use { it.setLength(15L * 1024 * 1024) }
            val idleOverTarget = com.example.autonomous.UpdateTransferPolicy.maintainCache(cache, now)
            assertTrue(idleOverTarget.withinTarget)
            assertFalse(idleOverTarget.withinIdleTarget)
            assertTrue(unknown.exists())
            java.io.RandomAccessFile(unknown, "rw").use { it.setLength(55L * 1024 * 1024) }
            val overTarget = com.example.autonomous.UpdateTransferPolicy.maintainCache(cache, now)
            assertFalse(overTarget.withinTarget)
            assertTrue(unknown.exists())
        } finally { cache.deleteRecursively() }
    }
    @Test fun voiceScratchReservationProtectsActiveAudioAndBudget() {
        val cache = java.nio.file.Files.createTempDirectory("jarvis-reservation-test").toFile()
        val policy = com.example.autonomous.UpdateTransferPolicy
        try {
            val active = policy.createVoiceScratch(cache)
            try {
                active.writeText("active")
                val now = System.currentTimeMillis()
                check(active.setLastModified(now - 700_000L))
                policy.maintainCache(cache, now)
                assertTrue(active.exists())
                val unknown = java.io.File(cache, "unrelated.bin")
                java.io.RandomAccessFile(unknown, "rw").use { it.setLength(49L * 1024 * 1024) }
                try {
                    policy.createVoiceScratch(cache)
                    fail("Expected reserved cache budget rejection")
                } catch (_: IllegalStateException) { }
                assertTrue(unknown.exists())
            } finally { policy.releaseVoiceScratch(active) }
            assertFalse(active.exists())
        } finally { cache.deleteRecursively() }
    }
    @Test fun cachePressureReclaimsOnlyAbandonedOwnedAudio() {
        val cache = java.nio.file.Files.createTempDirectory("jarvis-pressure-test").toFile()
        val policy = com.example.autonomous.UpdateTransferPolicy
        try {
            val now = System.currentTimeMillis()
            val abandoned = java.io.File(cache, "system-voice-abandoned.wav").apply {
                java.io.RandomAccessFile(this, "rw").use { it.setLength(12L * 1024 * 1024) }
                check(setLastModified(now - 60_000L))
            }
            val unknown = java.io.File(cache, "other.bin").apply {
                java.io.RandomAccessFile(this, "rw").use { it.setLength(37L * 1024 * 1024) }
            }
            val active = policy.createVoiceScratch(cache)
            try {
                assertFalse(abandoned.exists())
                assertTrue(unknown.exists())
                active.writeText("active")
                val result = policy.maintainCache(cache, now)
                assertTrue(result.withinTarget)
                assertFalse(result.withinIdleTarget)
                assertTrue(active.exists())
            } finally { policy.releaseVoiceScratch(active) }
        } finally { cache.deleteRecursively() }
    }
    @Test fun deltaRoundTripAndBounds() {
        val dir = java.nio.file.Files.createTempDirectory("jarvis-delta-test").toFile()
        val policy = com.example.autonomous.UpdateTransferPolicy
        try {
            val base = java.io.File(dir, "old.apk").apply { writeBytes(ByteArray(65536) { (it % 251).toByte() }) }
            val patch = java.io.File(dir, "patch.jdp.gz")
            val result = java.io.File(dir, "new.apk")
            fun generate(offset: Long, count: Long) {
                java.io.DataOutputStream(java.util.zip.GZIPOutputStream(patch.outputStream())).use { out ->
                    out.write("JARDLT01".toByteArray(Charsets.US_ASCII))
                    out.writeLong(65539L)
                    out.writeByte(1)
                    out.writeLong(offset)
                    out.writeLong(count)
                    out.writeByte(2)
                    out.writeLong(3L)
                    out.write(byteArrayOf(7, 8, 9))
                    out.writeByte(0)
                }
            }
            generate(0L, 65536L)
            policy.applyDelta(base, patch, result)
            assertArrayEquals(base.readBytes() + byteArrayOf(7, 8, 9), result.readBytes())
            generate(1L, 65536L)
            try {
                policy.applyDelta(base, patch, result)
                fail("Out-of-bounds delta must be rejected")
            } catch (_: IllegalArgumentException) { }
            generate(0L, Long.MAX_VALUE)
            try {
                policy.applyDelta(base, patch, result)
                fail("Oversized delta must be rejected")
            } catch (_: IllegalArgumentException) { }
            assertEquals("delta-373-" + "a".repeat(64) + ".jdp.gz", policy.deltaName(373L, "A".repeat(64)))
        } finally { dir.deleteRecursively() }
    }
    @Test fun optedInOnlineIdleChecksAreBounded() {
        assertTrue(P.shouldCheck(true,true,false,null,100L))
        assertFalse(P.shouldCheck(false,true,false,null,100L))
        assertFalse(P.shouldCheck(true,false,false,null,100L))
        assertFalse(P.shouldCheck(true,true,true,null,100L))
        assertFalse(P.shouldCheck(true,true,false,100L,101L))
        assertFalse(P.shouldCheck(true,true,false,100L,99L))
        assertTrue(P.shouldCheck(true,true,false,100L,100L+P.INTERVAL_MS))
    }
}
