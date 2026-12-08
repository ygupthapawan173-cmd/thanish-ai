package com.example.autonomous

import org.json.JSONObject
import org.json.JSONArray
import java.security.MessageDigest

/** Lifecycle of one owner-authorized cloud coding task. */
enum class CodingRunPhase { NONE, SUBMITTED, QUEUED, RUNNING, VERIFYING, VERIFIED, FAILED, CANCELLED, UNKNOWN }

/**
 * Reconnection record persisted on the device. It intentionally holds no
 * credential: the Actions token is never stored here, so a lost/token-less
 * session can still refresh status but cannot submit or cancel.
 */
data class CodingRunReceipt(
    val runId: Long,
    val taskSha256: String,
    val submittedAtEpochMs: Long,
    val branch: String,
    val readOnly: Boolean,
    val phase: CodingRunPhase = CodingRunPhase.SUBMITTED
) {
    fun encode(): JSONObject = JSONObject()
        .put("run_id", runId)
        .put("task_sha256", taskSha256)
        .put("submitted_at", submittedAtEpochMs)
        .put("branch", branch)
        .put("read_only", readOnly)
        .put("phase", phase.name)

    companion object {
        fun decode(raw: String?): CodingRunReceipt? {
            if (raw.isNullOrBlank()) return null
            return runCatching {
                val json = JSONObject(raw)
                val id = json.optLong("run_id", -1L)
                val digest = json.optString("task_sha256")
                val branch = json.optString("branch")
                val phase = runCatching { CodingRunPhase.valueOf(json.optString("phase")) }
                    .getOrDefault(CodingRunPhase.UNKNOWN)
                if (!CodingDispatchPolicy.validRunId(id) ||
                    !digest.matches(Regex("[a-f0-9]{64}")) ||
                    branch != CodingDispatchPolicy.BRANCH) null
                else CodingRunReceipt(
                    runId = id,
                    taskSha256 = digest,
                    submittedAtEpochMs = json.optLong("submitted_at", 0L).coerceAtLeast(0L),
                    branch = branch,
                    readOnly = json.optBoolean("read_only", false),
                    phase = phase
                )
            }.getOrNull()
        }
    }
}

/** Plain serialization is internal only; the bridge always encrypts it before disk writes. */
internal data class CodingPendingTask(val task: String, val source: String, val tokenDigest: String)

internal data class CodingPendingQueue(val tasks: List<CodingPendingTask> = emptyList(), val paused: Boolean = false) {
    fun encode(): JSONObject = JSONObject().put("version", 1).put("paused", paused)
        .put("tasks", JSONArray().apply {
            tasks.forEach { task -> put(JSONObject().put("task", task.task)
                .put("source", task.source).put("owner_digest", task.tokenDigest)) }
        })

    companion object {
        const val MAX_PENDING = 8

        fun decode(raw: String): CodingPendingQueue {
            val json = JSONObject(raw)
            require(json.getInt("version") == 1)
            val entries = json.getJSONArray("tasks")
            require(entries.length() <= MAX_PENDING)
            val tasks = (0 until entries.length()).map { i ->
                val entry = entries.getJSONObject(i)
                val task = CodingPendingTask(entry.getString("task"), entry.getString("source"), entry.getString("owner_digest"))
                require(task.tokenDigest.matches(Regex("[a-f0-9]{64}")))
                require(CodingDispatchPolicy.validateTask(task.task, task.source) == null)
                task
            }
            require(tasks.distinct().size == tasks.size)
            require(tasks.map { it.tokenDigest }.distinct().size <= 1)
            return CodingPendingQueue(tasks, json.getBoolean("paused"))
        }
    }
}

data class CodingArtifact(val name: String, val expired: Boolean, val sizeBytes: Long, val downloadUrl: String)

data class CodingJob(
    val name: String,
    val status: String,
    val conclusion: String,
    val failedStep: String?
)

data class CodingRunSnapshot(
    val runId: Long,
    val status: String,
    val conclusion: String,
    val headSha: String,
    val branch: String,
    val event: String,
    val runAttempt: Int,
    val htmlUrl: String,
    val jobs: List<CodingJob>,
    val artifacts: List<CodingArtifact>,
    val workflowPath: String = ""
)

/**
 * Pure status/verification policy for the Android-to-cloud coding bridge.
 *
 * "Verified" means GitHub itself reports a successful run, every required job
 * succeeded, the run is on the V1000 integration branch and the expected review
 * artifact exists. It never means the patch was installed on the device.
 */
object CodingDispatchPolicy {
    const val BRANCH = "main"
    const val WORKFLOW = "autonomous-self-upgrade.yml"
    const val REPO = "ygupthapawan173-cmd/thanish-ai"
    const val REPOSITORY_OVERVIEW = "repository-overview"
    const val CODE_DRAFT = "code-draft"
    const val FEATURE_EXECUTE_PREFIX = "JARVIS_FEATURE_EXECUTE: "
    const val MAX_REVIEW_ARCHIVE_BYTES = 262_144
    const val MAX_REVIEW_JSON_BYTES = 65_536
    // Allow a 15k user requirement plus trusted routing instructions/prefix.
    const val MAX_TASK_CHARS = 16_000
    const val MAX_SOURCE_CHARS = 250
    const val POLL_CEILING_MS = 20_000L

    val PATCH_ARTIFACTS = setOf("FRIDAY-owner-review-candidate", "FRIDAY-proposal-preflight-report")
    val REVIEW_ARTIFACTS = setOf("FRIDAY-read-only-source-review")
    val REQUIRED_JOBS = setOf("propose")
    const val VERIFICATION_JOB = "proposal_preflight"

    fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    fun validRunId(id: Long): Boolean = id > 0L

    fun matchesTrackedWorkflow(snapshot: CodingRunSnapshot, expectedRunId: Long): Boolean =
        snapshot.runId == expectedRunId && validRunId(expectedRunId) &&
            snapshot.branch == BRANCH && snapshot.event == "workflow_dispatch" &&
            snapshot.workflowPath.substringBefore('@') == ".github/workflows/$WORKFLOW"

    fun expectedArtifacts(readOnly: Boolean): Set<String> =
        if (readOnly) REVIEW_ARTIFACTS else PATCH_ARTIFACTS

    /** Returns a short reason, or null when the task may be dispatched. */
    fun validateTask(task: String, source: String): String? {
        val clean = task.trim()
        if (clean.isEmpty()) return "Describe the coding task first"
        if (clean.length > MAX_TASK_CHARS) return "Task is too long"
        if (source.trim().length > MAX_SOURCE_CHARS) return "Source path is too long"
        return null
    }

    fun phaseOf(snapshot: CodingRunSnapshot, readOnly: Boolean): CodingRunPhase = when {
        snapshot.status != "completed" -> when (snapshot.status) {
            "queued", "requested", "waiting", "pending" -> CodingRunPhase.QUEUED
            "in_progress" -> CodingRunPhase.RUNNING
            else -> CodingRunPhase.UNKNOWN
        }
        snapshot.conclusion == "success" -> verifySnapshot(snapshot, readOnly)
        snapshot.conclusion == "cancelled" -> CodingRunPhase.CANCELLED
        snapshot.conclusion.isBlank() -> CodingRunPhase.UNKNOWN
        else -> CodingRunPhase.FAILED
    }

    private fun verifySnapshot(snapshot: CodingRunSnapshot, readOnly: Boolean): CodingRunPhase {
        if (snapshot.event != "workflow_dispatch" || snapshot.branch != BRANCH ||
            !snapshot.headSha.matches(Regex("[a-f0-9]{40}"))) return CodingRunPhase.UNKNOWN
        val jobs = snapshot.jobs.associateBy { it.name }
        val featureIntake = jobs["owner_feature_intake"]
        if (!readOnly && featureIntake != null && featureIntake.conclusion != "skipped") {
            if (featureIntake.conclusion != "success") return CodingRunPhase.FAILED
            val required = listOf("propose", VERIFICATION_JOB, "verify", "publish")
            if (required.none { jobs[it] != null }) return CodingRunPhase.UNKNOWN // old queue-only receipt
            if (required.any { jobs[it]?.conclusion != "success" }) return CodingRunPhase.FAILED
            val artifacts = snapshot.artifacts.filterNot { it.expired }.map { it.name }.toSet()
            return if ((PATCH_ARTIFACTS + "FRIDAY-reviewed-rollback").all { it in artifacts })
                CodingRunPhase.VERIFIED else CodingRunPhase.UNKNOWN
        }
        val propose = jobs["propose"] ?: return CodingRunPhase.UNKNOWN
        if (propose.conclusion != "success") return CodingRunPhase.FAILED
        if (!readOnly && (jobs[VERIFICATION_JOB]?.conclusion != "success" ||
                jobs["owner_queue_intake"]?.conclusion != "success")) return CodingRunPhase.FAILED
        val available = snapshot.artifacts.filterNot { it.expired }.map { it.name }.toSet()
        return if (expectedArtifacts(readOnly).all { it in available }) CodingRunPhase.VERIFIED
        else CodingRunPhase.UNKNOWN
    }

    fun cancelAllowed(phase: CodingRunPhase): Boolean = phase in setOf(
        CodingRunPhase.SUBMITTED, CodingRunPhase.QUEUED, CodingRunPhase.RUNNING
    )

    /** UNKNOWN or VERIFYING is not proof that a previous run has finished. */
    internal fun requiresCompletionCheck(phase: CodingRunPhase): Boolean =
        phase !in setOf(CodingRunPhase.VERIFIED, CodingRunPhase.FAILED, CodingRunPhase.CANCELLED)

    /** Backoff for reconnecting status polling; never tight-loops the API. */
    fun pollDelayMs(attempt: Int): Long {
        val step = attempt.coerceIn(1, 12)
        return (2_000L * step).coerceAtMost(POLL_CEILING_MS)
    }

    fun failedJobDetail(snapshot: CodingRunSnapshot): String? {
        val failed = snapshot.jobs.firstOrNull {
            it.conclusion in setOf("failure", "cancelled", "timed_out") || it.failedStep != null
        } ?: return null
        val step = failed.failedStep?.let { " at step \"$it\"" }.orEmpty()
        return "${failed.name}$step (${failed.conclusion.ifBlank { "failed" }})"
    }

    fun summary(snapshot: CodingRunSnapshot, readOnly: Boolean): String {
        val phase = phaseOf(snapshot, readOnly)
        val base = "#${snapshot.runId} · ${phase.name.lowercase()}"
        return when (phase) {
            CodingRunPhase.VERIFIED -> {
                val artifacts = expectedArtifacts(readOnly).joinToString(", ")
                if (!readOnly && snapshot.jobs.any { it.name == "owner_feature_intake" && it.status == "completed" && it.conclusion == "success" })
                    "$base · two source verification gates passed · verified main publication completed · signed APK build dispatched; installation not yet confirmed"
                else if (readOnly) "$base · review artifact verified ($artifacts) · no code changed"
                else "$base · compile + unit tests passed on ${snapshot.headSha.take(7)} · " +
                    "review artifact ready ($artifacts) · durable queue accepted · not installed on this device"
            }
            CodingRunPhase.FAILED -> "$base · " + (failedJobDetail(snapshot) ?: "see GitHub run") +
                " · source " + snapshot.headSha.takeIf { it.matches(Regex("[a-f0-9]{40}")) }.orEmpty().ifBlank { "unknown" } +
                if (snapshot.jobs.any { it.name == "publish" && it.conclusion != "skipped" })
                    " · check publication status before retrying" else " · nothing applied"
            CodingRunPhase.CANCELLED -> if (snapshot.jobs.any { it.name == "publish" && it.conclusion != "skipped" })
                "$base · run cancelled; verify publication and release status before retrying"
            else "$base · run cancelled; no publication job reported"
            CodingRunPhase.UNKNOWN -> "$base · result unverified; open GitHub run"
            else -> "$base · still executing"
        }
    }

    fun parseRun(raw: String): CodingRunSnapshot? = runCatching {
        val json = JSONObject(raw)
        val id = json.optLong("id", -1L)
        if (!validRunId(id)) return@runCatching null
        CodingRunSnapshot(
            runId = id,
            status = json.optString("status"),
            conclusion = json.optString("conclusion"),
            headSha = json.optString("head_sha"),
            branch = json.optString("head_branch"),
            event = json.optString("event"),
            runAttempt = json.optInt("run_attempt", 1),
            htmlUrl = json.optString("html_url"),
            jobs = emptyList(),
            artifacts = emptyList(),
            workflowPath = json.optString("path")
        )
    }.getOrNull()

    fun parseJobs(raw: String): List<CodingJob> = runCatching {
        val rows = JSONObject(raw).optJSONArray("jobs") ?: return@runCatching emptyList()
        (0 until minOf(rows.length(), 50)).mapNotNull { index ->
            val job = rows.optJSONObject(index) ?: return@mapNotNull null
            val steps = job.optJSONArray("steps")
            val failedStep = (0 until (steps?.length() ?: 0)).asSequence()
                .mapNotNull { steps?.optJSONObject(it) }
                .firstOrNull { it.optString("conclusion") == "failure" }
                ?.optString("name")
                ?.takeIf { it.isNotBlank() }
            CodingJob(
                name = job.optString("name").take(120),
                status = job.optString("status"),
                conclusion = job.optString("conclusion"),
                failedStep = failedStep?.take(160)
            )
        }
    }.getOrDefault(emptyList())

    /** Only the fixed repository artifact API may receive the owner token. */
    internal fun allowedArtifactApi(url: String): Boolean = url.matches(Regex(
        "https://api\\.github\\.com/repos/" + Regex.escape(REPO) + "/actions/artifacts/[1-9][0-9]{0,19}/zip"))

    /** GitHub signed storage redirects are fetched without the API Authorization header. */
    internal fun allowedArtifactRedirect(raw: String): Boolean = runCatching {
        val uri = java.net.URI(raw)
        val host = uri.host?.lowercase(java.util.Locale.ROOT).orEmpty()
        uri.scheme == "https" && uri.userInfo == null && uri.fragment == null && uri.port in setOf(-1, 443) &&
            (host.matches(Regex("productionresultssa[a-z0-9]*\\.blob\\.core\\.windows\\.net")) ||
                host.endsWith(".actions.githubusercontent.com"))
    }.getOrDefault(false)

    internal fun decodeReviewArchive(bytes: ByteArray, expectedSha: String): String? = runCatching {
        if (bytes.size !in 1..MAX_REVIEW_ARCHIVE_BYTES || !expectedSha.matches(Regex("[a-f0-9]{40}"))) return@runCatching null
        java.util.zip.ZipInputStream(bytes.inputStream()).use { zip ->
            val entry = zip.nextEntry ?: return@use null
            if (entry.isDirectory || entry.name != "friday-source-review.json") return@use null
            val output = java.io.ByteArrayOutputStream()
            val buf = ByteArray(4096)
            while (true) {
                val n = zip.read(buf)
                if (n < 0) break
                if (output.size() + n > MAX_REVIEW_JSON_BYTES) return@use null
                output.write(buf, 0, n)
            }
            if (zip.nextEntry != null) return@use null
            val obj = JSONObject(output.toString("UTF-8"))
            if (obj.optString("base_sha") != expectedSha || obj.optString("mode") != "read_only") return@use null
            val review = obj.optString("review").trim()
            if (review.isBlank() || review.toByteArray(Charsets.UTF_8).size > 12000 ||
                com.example.security.DiagnosticRedaction.clean(review) != review) return@use null
            review
        }
    }.getOrNull()

    fun parseArtifacts(raw: String): List<CodingArtifact> = runCatching {
        val rows = JSONObject(raw).optJSONArray("artifacts") ?: return@runCatching emptyList()
        (0 until minOf(rows.length(), 100)).mapNotNull { index ->
            val artifact = rows.optJSONObject(index) ?: return@mapNotNull null
            CodingArtifact(
                name = artifact.optString("name").take(160),
                expired = artifact.optBoolean("expired", true),
                sizeBytes = artifact.optLong("size_in_bytes", 0L).coerceAtLeast(0L),
                downloadUrl = artifact.optString("archive_download_url")
            )
        }
    }.getOrDefault(emptyList())
}
