package com.example.autonomous

import com.example.ai.boundedJsonText
import com.example.ai.awaitParsed
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.example.BuildConfig
import com.example.data.OmegaPreferences
import com.example.security.VerifiedApkUpdater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CancellationException
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

data class ReleaseUpdateInfo(
    val tagName: String,
    val changelog: String,
    val apkDownloadUrl: String,
    val expectedSha256: String?,
    val isNewerThanInstalled: Boolean,
    val deltaDownloadUrl: String? = null,
    val deltaSha256: String? = null,
    val deltaBytes: Long = 0L,
    val deltaBaseSha256: String? = null,
    val apkBytes: Long = 0L
)

class SecureSelfUpdater(
    private val context: Context,
    private val preferences: OmegaPreferences
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .callTimeout(5, TimeUnit.MINUTES)
        .followSslRedirects(false)
        .build()

    /** Owner-initiated proposal only; no patch, push, APK install or release token reuse. */
    suspend fun requestEvolutionProposal(actionToken: String, task: String, source: String): String =
        dispatchEvolution(actionToken, evolutionProposalInputs(task, source))

    suspend fun requestBuildDiagnosis(actionToken: String, runId: String): String =
        dispatchEvolution(actionToken, evolutionDiagnosisInputs(runId))

    suspend fun requestBaselineQa(actionToken: String): String =
        dispatchEvolution(actionToken, JSONObject().put("patches", "[]"))

    private suspend fun dispatchEvolution(actionToken: String, inputs: JSONObject?): String =
        withContext(Dispatchers.IO) {
            val token = actionToken.trim()
            if (!com.example.data.OmegaSettings.validEvolutionToken(token) || inputs == null) {
                return@withContext "Invalid Actions token or Evolution inputs."
            }
            try {
                val request = Request.Builder()
                    .url("https://api.github.com/repos/ygupthapawan173-cmd/thanish-ai/actions/workflows/autonomous-self-upgrade.yml/dispatches")
                    .addHeader("Accept", "application/vnd.github+json")
                    .addHeader("Authorization", "Bearer $token")
                    .post(JSONObject().put("ref", CodingDispatchPolicy.BRANCH).put("inputs", inputs)
                        .toString().toRequestBody("application/json".toMediaType()))
                    .build()
                val proposalClient = client.newBuilder().followRedirects(false)
                    .followSslRedirects(false).retryOnConnectionFailure(false)
                    .callTimeout(15, TimeUnit.SECONDS).build()
                proposalClient.newCall(request).awaitParsed { response ->
                    when (response.code) {
                        200, 201, 204 -> "Evolution request accepted by GitHub. Check the actual run result. No candidate patch has been applied."
                        401, 403, 404 -> "GitHub rejected the request. Check owner authentication, Actions write access and workflow availability."
                        422 -> "GitHub rejected the workflow inputs or branch."
                        else -> "GitHub returned HTTP ${response.code}. Check Evolution CI before submitting again."
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { "Request outcome unknown. Check Evolution CI before submitting again." }
        }

    /** Latest observed workflow status, not a prediction and not proof of device behavior. */
    suspend fun latestWorkflowStatus(repoSlug: String, workflow: String, token: String, isolatedQa: Boolean = false): String? =
        withContext(Dispatchers.IO) {
            if (!UpdateTransferPolicy.validRepo(repoSlug) ||
                workflow !in setOf("build-apk.yml", "autonomous-self-upgrade.yml")) return@withContext null
            kotlinx.coroutines.withTimeoutOrNull(5_000L) {
                try {
                    val query = when {
                        isolatedQa -> "?branch=friday-ultimate-integration-398&per_page=20"
                        workflow == "build-apk.yml" -> "?branch=${CodingDispatchPolicy.BRANCH}&per_page=10"
                        else -> "?branch=${CodingDispatchPolicy.BRANCH}&per_page=20"
                    }
                    val req = Request.Builder()
                        .url("https://api.github.com/repos/$repoSlug/actions/workflows/$workflow/runs$query")
                        .addHeader("Accept", "application/vnd.github+json")
                        .apply { if (token.isNotBlank()) addHeader("Authorization", "Bearer ${token.trim()}") }.build()
                    client.newCall(req).awaitParsed { response ->
                        if (!response.isSuccessful) return@awaitParsed null
                        val rows = JSONObject(response.boundedJsonText(2L * 1024L * 1024L))
                            .optJSONArray("workflow_runs") ?: return@awaitParsed null
                        // Skip isolated QA and unrelated runs rather than letting them mask the owner workflow.
                        val row = (0 until minOf(rows.length(), 20)).asSequence()
                            .mapNotNull { rows.optJSONObject(it) }
                            .filter {
                                val branch = it.optString("head_branch")
                                val event = it.optString("event")
                                if (isolatedQa) qaWorkflowRunEligible(workflow, branch, event)
                                else workflowRunEligible(workflow, branch, event)
                            }
                            .take(if (isolatedQa && workflow == "autonomous-self-upgrade.yml") 5 else 1)
                            .toList()
                        if (row.isEmpty()) return@awaitParsed null
                        // Do not skip a malformed newest result and present an older green as current.
                        val entries = row.map { run ->
                            val summary = workflowRunSummary(run.optInt("run_number"), run.optString("status"), run.optString("conclusion"))
                                ?: "run metadata unavailable"
                            val sha = run.optString("head_sha").takeIf { it.matches(Regex("[a-f0-9]{40}")) }
                            if (sha == null) summary else "$summary · ${sha.take(7)}"
                        }
                        entries.joinToString(" | ")
                    }
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { null }
            }
        }

    companion object {
        internal fun evolutionDiagnosisInputs(raw: String): JSONObject? {
            val id = raw.trim()
            if (!id.matches(Regex("[1-9][0-9]{0,19}"))) return null
            return JSONObject().put("failed_run_id", id)
        }

        internal fun evolutionProposalInputs(task: String, source: String): JSONObject? {
            val cleanTask = task.trim()
            val cleanSource = source.trim()
            val secretLike = Regex("""AIza[0-9A-Za-z_-]{30,}|gh[pousr]_[0-9A-Za-z]{20,}|github_pat_[0-9A-Za-z_]{20,}|-----BEGIN (?:[A-Z]+ )*PRIVATE KEY-----""")
            if (cleanTask.length !in 1..CodingDispatchPolicy.MAX_TASK_CHARS || cleanTask.any { it.isISOControl() && it != '\n' && it != '\t' } ||
                secretLike.containsMatchIn(cleanTask) ||
                cleanSource.length > 250 || (cleanSource.isNotEmpty() && !com.example.ai.SelfUpgradeManager.allowedReviewSpec(cleanSource) &&
                    cleanSource !in setOf(CodingDispatchPolicy.REPOSITORY_OVERVIEW, CodingDispatchPolicy.CODE_DRAFT))) return null
            return JSONObject().put("proposal_task", cleanTask).put("review_source", cleanSource)
        }

        internal fun workflowRunEligible(workflow: String, branch: String, event: String): Boolean =
            when (workflow) {
                "build-apk.yml" -> branch == CodingDispatchPolicy.BRANCH && event in setOf("push", "workflow_dispatch")
                "autonomous-self-upgrade.yml" -> branch == CodingDispatchPolicy.BRANCH &&
                    event in setOf("workflow_dispatch", "repository_dispatch")
                else -> false
            }

        internal fun qaWorkflowRunEligible(workflow: String, branch: String, event: String): Boolean =
            branch == "friday-ultimate-integration-398" &&
                workflow in setOf("build-apk.yml", "autonomous-self-upgrade.yml") &&
                event in setOf("push", "workflow_dispatch")

        internal fun workflowRunSummary(number: Int, status: String, conclusion: String): String? {
            if (number <= 0) return null
            val label = when (status) {
                "queued", "requested", "waiting", "pending" -> "queued"
                "in_progress" -> "running"
                "completed" -> when (conclusion) {
                    "success" -> "success"
                    "failure", "cancelled", "timed_out", "skipped", "action_required", "neutral", "stale" -> conclusion
                    else -> "completed; outcome unknown"
                }
                else -> "status unknown"
            }
            return "#$number · $label"
        }
    }

    /** Build metadata is informational; only the separately signed V1000 release is installable. */
    suspend fun latestSuccessfulBuild(repoSlug: String, branch: String, token: String): Int? =
        withContext(Dispatchers.IO) {
            if (!UpdateTransferPolicy.validRepo(repoSlug) || branch !in setOf("v115-omega-brain", "main"))
                return@withContext null
            kotlinx.coroutines.withTimeoutOrNull(5_000L) {
                try {
                    val req = Request.Builder()
                        .url("https://api.github.com/repos/$repoSlug/actions/runs?branch=$branch&status=success&per_page=10")
                        .addHeader("Accept", "application/vnd.github+json")
                        .apply { if (token.isNotBlank()) addHeader("Authorization", "Bearer ${token.trim()}") }.build()
                    client.newCall(req).awaitParsed { resp ->
                        if (!resp.isSuccessful) return@awaitParsed null
                        val rows = JSONObject(resp.boundedJsonText(2L * 1024L * 1024L)).optJSONArray("workflow_runs")
                            ?: return@awaitParsed null
                        (0 until rows.length()).mapNotNull { i ->
                            val row = rows.optJSONObject(i) ?: return@mapNotNull null
                            row.optInt("run_number").takeIf { it > 0 && row.optString("head_branch") == branch &&
                                row.optString("conclusion") == "success" && row.optString("name").contains("APK", true) }
                        }.maxOrNull()
                    }
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { null }
            }
        }

    suspend fun checkLatestRelease(repoSlug: String, token: String): Result<ReleaseUpdateInfo> = withContext(Dispatchers.IO) {
        if (!UpdateTransferPolicy.validRepo(repoSlug.trim())) return@withContext Result.failure(IllegalArgumentException("Set GitHub Repo (owner/repo) first."))
        runCatching {
            val req = Request.Builder()
                .url("https://api.github.com/repos/${repoSlug.trim()}/releases?per_page=100")
                .addHeader("Accept", "application/vnd.github+json")
                .apply { if (token.isNotBlank()) addHeader("Authorization", "Bearer ${token.trim()}") }
                .get()
                .build()

            val obj = client.newCall(req).awaitParsed { resp ->
                if (!resp.isSuccessful) throw IOException("Release check HTTP ${resp.code}")
                val releases = org.json.JSONArray(resp.boundedJsonText(8L * 1024L * 1024L))
                (0 until releases.length()).mapNotNull { i -> releases.optJSONObject(i) }
                    .filter { !it.optBoolean("draft") && !it.optBoolean("prerelease") &&
                        ReleaseVersionPolicy.omegaBuildCode(it.optString("tag_name")) != null }
                    .maxByOrNull { ReleaseVersionPolicy.omegaBuildCode(it.optString("tag_name")) ?: 0L }
                    ?: throw IOException("No signed V1000 release published yet")
            }
            val tag = obj.optString("tag_name", "unknown")
            val body = obj.optString("body", "No changelog provided.")
            val assets = obj.optJSONArray("assets")

            require(!obj.optBoolean("draft") && !obj.optBoolean("prerelease")) { "Only completed stable releases are eligible" }
            require((assets?.length() ?: 0) <= 1000) { "Too many release assets to validate safely" }
            val valid = (0 until (assets?.length() ?: 0)).mapNotNull { i ->
                val a = assets?.optJSONObject(i) ?: return@mapNotNull null
                val name = a.optString("name")
                val url = a.optString("browser_download_url")
                if (a.optString("state") == "uploaded" && a.optLong("size", -1L) > 0L &&
                    UpdateTransferPolicy.belongsTo(url, repoSlug.trim(), tag, name)) name to url else null
            }
            val apks = valid.filter { it.first.endsWith(".apk", ignoreCase = true) }
            val apk = apks.singleOrNull() ?: throw IOException("Release must contain exactly one eligible APK; ambiguous or missing APK blocked")
            val (apkName, apkUrl) = apk
            require(apkName == "JARVIS-V1000-OMEGA-CORE.apk") { "Unexpected V1000 release asset" }
            val checksums = valid.filter { it.first == "$apkName.sha256" || it.first == apkName.removeSuffix(".apk") + ".sha256" || it.first == "SHA256SUMS.txt" }
            val expectedSha: String? = if (checksums.isNotEmpty()) {
                val hashes = checksums.map { (name, url) ->
                    client.newCall(Request.Builder().url(url).get().build()).awaitParsed { sr ->
                        if (!sr.isSuccessful) throw IOException("Checksum download HTTP ${sr.code}")
                        UpdateTransferPolicy.checksumFor(sr.boundedJsonText(65_536L), apkName, name != "SHA256SUMS.txt")
                            ?: throw IOException("Checksum does not identify selected APK")
                    }
                }.toSet()
                hashes.singleOrNull() ?: throw IOException("Conflicting APK checksums")
            } else {
                Regex("""(?im)^SHA256:\s*([a-fA-F0-9]{64})\s*$""").findAll(body).map { it.groupValues[1].lowercase(java.util.Locale.ROOT) }.toSet().singleOrNull()
            }
            val isNewer = ReleaseVersionPolicy.newerBuild(tag, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE.toLong())
            val fullBytes = (0 until (assets?.length() ?: 0)).mapNotNull { i -> assets?.optJSONObject(i) }
                .singleOrNull { it.optString("name") == apkName }?.optLong("size", -1L) ?: -1L
            require(fullBytes in 1L..UpdateTransferPolicy.MAX_APK_BYTES) { "Invalid APK size" }
            val info = ReleaseUpdateInfo(tag, body, apkUrl, expectedSha, isNewer, apkBytes = fullBytes)
            // Split installs or altered APK bytes cannot use a monolithic signed APK patch.
            if (!isNewer || !context.applicationInfo.splitSourceDirs.isNullOrEmpty()) return@runCatching info
            val installed = File(context.applicationInfo.sourceDir)
            if (!installed.isFile || installed.length() !in 1L..UpdateTransferPolicy.MAX_APK_BYTES) return@runCatching info
            val baseHash = try { VerifiedApkUpdater.sha256OfFile(installed) }
            catch (e: CancellationException) { throw e }
            catch (_: IOException) { return@runCatching info }
            val patchName = UpdateTransferPolicy.deltaName(BuildConfig.VERSION_CODE.toLong(), baseHash)
            val patchUrl = valid.singleOrNull { it.first == patchName }?.second ?: return@runCatching info
            val patchChecksumUrl = valid.singleOrNull { it.first == "$patchName.sha256" }?.second ?: return@runCatching info
            val sizeByName = (0 until (assets?.length() ?: 0)).mapNotNull { i ->
                assets?.optJSONObject(i)?.let { it.optString("name") to it.optLong("size", -1L) }
            }.toMap()
            val patchSize = sizeByName[patchName] ?: return@runCatching info
            val apkSize = sizeByName[apkName] ?: return@runCatching info
            if (patchSize !in 1L..UpdateTransferPolicy.MAX_APK_BYTES || apkSize !in 1L..UpdateTransferPolicy.MAX_APK_BYTES || patchSize >= apkSize) return@runCatching info
            val patchHash = try {
                client.newCall(Request.Builder().url(patchChecksumUrl).get().build()).awaitParsed { sr ->
                    if (!sr.isSuccessful) throw IOException("Delta checksum download HTTP ${sr.code}")
                    UpdateTransferPolicy.checksumFor(sr.boundedJsonText(65_536L), patchName, false)
                        ?: throw IOException("Missing delta checksum")
                }
            } catch (e: CancellationException) { throw e }
            catch (_: IOException) { return@runCatching info }
            info.copy(deltaDownloadUrl = patchUrl, deltaSha256 = patchHash, deltaBytes = patchSize, deltaBaseSha256 = baseHash)
        }.onFailure { if (it is CancellationException) throw it }
    }

    /**
     * Downloads a verified delta when available or the full signed APK, creates an encrypted backup,
     * enforces MANDATORY SHA-256 & Signing Certificate checks,
     * and launches Android's user-approved installation dialog.
     */
    suspend fun downloadVerifyAndPromptInstall(
        release: ReleaseUpdateInfo,
        onProgress: (String) -> Unit
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            require(release.isNewerThanInstalled) { "Release is not a newer recognized version" }
            require(ReleaseVersionPolicy.omegaBuildCode(release.tagName)?.let { it > BuildConfig.VERSION_CODE } == true) {
                "Update is outside the V1000 channel or is not newer"
            }
            require(UpdateTransferPolicy.validHash(release.expectedSha256)) { "Missing or invalid SHA-256" }
            require(UpdateTransferPolicy.allowedAsset(release.apkDownloadUrl) &&
                release.apkBytes in 1L..UpdateTransferPolicy.MAX_APK_BYTES) { "Invalid full APK metadata" }
            val installed = File(context.applicationInfo.sourceDir)
            val deltaUrl = release.deltaDownloadUrl
            val useDelta = deltaUrl != null && UpdateTransferPolicy.allowedAsset(deltaUrl) &&
                UpdateTransferPolicy.validHash(release.deltaSha256) && UpdateTransferPolicy.validHash(release.deltaBaseSha256) &&
                release.deltaBytes in 1L until release.apkBytes &&
                context.applicationInfo.splitSourceDirs.isNullOrEmpty() && installed.isFile &&
                runCatching { VerifiedApkUpdater.sha256OfFile(installed) }
                    .getOrNull()?.equals(release.deltaBaseSha256, ignoreCase = true) == true
            // 1. Mandatory pre-update encrypted backup
            onProgress("Creating encrypted pre-update backup...")
            val backupDir = File(context.filesDir, "backups").apply { mkdirs() }
            val backupFile = File.createTempFile("pre_update_", ".enc", backupDir)
            try {
                val snapshot = preferences.exportEncryptedBackupJson()
                check(snapshot.startsWith("ENC1:")) { "Encrypted backup unavailable" }
                backupFile.writeText(snapshot)
                check(backupFile.readText() == snapshot) { "Backup verification failed" }
            } catch (e: Exception) { backupFile.delete(); throw e }
            // Keep only the three newest owned encrypted settings snapshots.
            backupDir.listFiles()?.filter { it.isFile && it.name.startsWith("pre_update_") && it.name.endsWith(".enc") }
                ?.filter { it != backupFile }?.sortedByDescending { it.lastModified() }?.drop(2)?.forEach { it.delete() }

            // 2. Mandatory SHA-256 presence check
            val expectedHash = release.expectedSha256
                ?: throw SecurityException("Update blocked: Release missing mandatory SHA-256 checksum.")

            // 3. Persistent private staging: Android cache eviction must not remove the installer.
            UpdateTransferPolicy.updateDirectory(context.filesDir)
            runCatching { UpdateTransferPolicy.pruneStaleUpdates(context.filesDir) }
            runCatching { UpdateTransferPolicy.pruneStaleUpdates(context.cacheDir) }

            suspend fun download(url: String, size: Long, target: File) {
                require(UpdateTransferPolicy.allowedAsset(url) && size in 1L..UpdateTransferPolicy.MAX_APK_BYTES) {
                    "Invalid transfer metadata"
                }
                val req = Request.Builder().url(url).get().build()
                var downloaded = false
                val transferContext = coroutineContext
                for (attempt in 1..3) {
                    coroutineContext.ensureActive()
                    try {
                        val dir = UpdateTransferPolicy.updateDirectory(context.filesDir)
                        require(target.parentFile == dir && target.canonicalFile == target.absoluteFile) {
                            "Unsafe update target"
                        }
                        client.newCall(req).awaitParsed { resp ->
                            if (!resp.isSuccessful) throw IOException("Update download failed HTTP ${resp.code}")
                            val body = resp.body ?: throw IOException("Empty update stream")
                            require(body.contentLength() < 0L || body.contentLength() == size) { "Update size mismatch" }
                            body.byteStream().use { input ->
                                target.outputStream().use { output ->
                                    val buffer = ByteArray(64 * 1024)
                                    var total = 0L
                                    while (true) {
                                        transferContext.ensureActive()
                                        val n = input.read(buffer)
                                        if (n < 0) break
                                        if (n == 0) throw IOException("Update stream made no progress")
                                        total += n
                                        require(total <= size) { "Update exceeds size limit" }
                                        output.write(buffer, 0, n)
                                    }
                                    if (total != size) throw IOException("Incomplete update stream")
                                }
                            }
                        }
                        downloaded = true
                        break
                    } catch (e: IOException) {
                        coroutineContext.ensureActive()
                        if (attempt == 3) throw e
                        // Recreate private staging on the next attempt rather than truncating an absent file.
                        onProgress("Download interrupted — retrying (" + (attempt + 1) + "/3)")
                        kotlinx.coroutines.delay(750L * attempt)
                    }
                }
                check(downloaded) { "Update download incomplete" }
            }

            suspend fun installAttempt(delta: Boolean): String {
                coroutineContext.ensureActive()
                val apkFile = File.createTempFile("infinity-update-", ".apk",
                    UpdateTransferPolicy.updateDirectory(context.filesDir))
                var handedOff = false
                var patchFile: File? = null
                try {
                    if (delta) {
                        val patch = File.createTempFile("infinity-update-", ".jdp.gz",
                            UpdateTransferPolicy.updateDirectory(context.filesDir))
                        patchFile = patch
                        // Delta failures are recoverable only by downloading the independent full signed asset.
                        try {
                            onProgress("Downloading verified delta...")
                            download(requireNotNull(deltaUrl), release.deltaBytes, patch)
                            require(VerifiedApkUpdater.sha256OfFile(patch).equals(release.deltaSha256, ignoreCase = true)) { "Delta SHA-256 mismatch" }
                            onProgress("Reconstructing signed APK locally...")
                            val updateContext = coroutineContext
                            UpdateTransferPolicy.applyDelta(installed, patch, apkFile) { updateContext.ensureActive() }
                            require(apkFile.length() == release.apkBytes &&
                                VerifiedApkUpdater.sha256OfFile(apkFile).equals(expectedHash, ignoreCase = true)) { "Reconstructed APK integrity mismatch" }
                        } catch (e: CancellationException) { throw e }
                        catch (e: IOException) { throw DeltaTransferFailure(e) }
                        catch (e: IllegalArgumentException) { throw DeltaTransferFailure(e) }
                        finally { patch.delete() }
                    } else {
                        onProgress("Downloading signed full APK...")
                        download(release.apkDownloadUrl, release.apkBytes, apkFile)
                    }

                    // 4. Verify the exact private path and full signed APK bytes independently.
                    onProgress("Verifying SHA-256 integrity...")
                    UpdateTransferPolicy.verifiedApkPath(context.filesDir, apkFile)
                    require(apkFile.length() == release.apkBytes) { "APK size mismatch" }
                    val actualHash = VerifiedApkUpdater.sha256OfFile(apkFile)
                    if (!actualHash.equals(expectedHash, ignoreCase = true)) {
                        throw SecurityException("SHA-256 mismatch! Update rejected.")
                    }

                    // 5. Mandatory signer, package and release version checks remain independent of transfer type.
                    onProgress("Verifying APK signing certificate...")
                    val installedCerts = getInstalledAppCertFingerprints()
                    val downloadedCerts = getApkArchiveCertFingerprints(apkFile.absolutePath)
                    UpdateTransferPolicy.verifiedApkPath(context.filesDir, apkFile)
                    if (installedCerts.isEmpty() || downloadedCerts.isEmpty() || installedCerts != downloadedCerts) {
                        throw SecurityException("Signing certificate mismatch! APK is not signed with the same certificate as installed app.")
                    }
                    val archive = context.packageManager.getPackageArchiveInfo(apkFile.absolutePath, 0)
                        ?: throw SecurityException("Unreadable APK")
                    @Suppress("DEPRECATION")
                    val incomingCode = if (Build.VERSION.SDK_INT >= 28) archive.longVersionCode else archive.versionCode.toLong()
                    require(incomingCode == ReleaseVersionPolicy.omegaBuildCode(release.tagName)) { "Release tag and APK version mismatch" }

                    // 6. No silent install or relaxation of security checks.
                    onProgress("Verified! Launching user-approved installer...")
                    coroutineContext.ensureActive()
                    return VerifiedApkUpdater.verifyAndInstall(context, apkFile, expectedHash).also { handedOff = true }
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    if (!handedOff && UpdateTransferPolicy.recoverMissingApk(e, apkFile)) throw MissingTransferFailure(e)
                    throw e
                } finally {
                    patchFile?.delete()
                    if (!handedOff) apkFile.delete()
                }
            }

            if (useDelta) {
                try { return@runCatching installAttempt(true) }
                catch (e: DeltaTransferFailure) { onProgress("Delta failed — downloading complete signed APK...") }
                catch (e: MissingTransferFailure) { onProgress("Reconstructed APK missing — downloading complete signed APK...") }
            }
            try { installAttempt(false) }
            catch (e: MissingTransferFailure) {
                coroutineContext.ensureActive()
                onProgress("Downloaded APK missing — recovering once with a fresh signed APK...")
                installAttempt(false)
            }
        }.onFailure { if (it is CancellationException) throw it }
    }

    private class DeltaTransferFailure(cause: Throwable) : IOException("Delta transfer failed", cause)
    private class MissingTransferFailure(cause: Throwable) : IOException("Downloaded APK missing after transfer", cause)

    private fun getInstalledAppCertFingerprints(): Set<String> {
        val pm = context.packageManager
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
        }
        return extractCertHashes(info)
    }

    private fun getApkArchiveCertFingerprints(apkPath: String): Set<String> {
        val pm = context.packageManager
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pm.getPackageArchiveInfo(apkPath, PackageManager.GET_SIGNING_CERTIFICATES)
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageArchiveInfo(apkPath, PackageManager.GET_SIGNATURES)
        } ?: return emptySet()
        return extractCertHashes(info)
    }

    private fun extractCertHashes(info: android.content.pm.PackageInfo): Set<String> {
        val sigs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.apkContentsSigners ?: emptyArray()
        } else {
            @Suppress("DEPRECATION")
            info.signatures ?: emptyArray()
        }
        val md = MessageDigest.getInstance("SHA-256")
        return sigs.map { sig ->
            md.digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
        }.toSet()
    }
}
