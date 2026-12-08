package com.example.autonomous

import android.content.Context
import android.util.AtomicFile
import com.example.security.KeystoreCryptoManager
import java.io.File
import java.io.FileNotFoundException
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.example.ai.awaitParsed
import com.example.ai.boundedJsonText
import com.example.data.OmegaPreferences
import com.example.data.OmegaSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Owner-authorized Android-to-cloud coding dispatch bridge.
 *
 * Submission uses the same bounded workflow inputs as the reviewed Evolution
 * pipeline. The APK never contains or persists a repository write credential:
 * the owner supplies an Actions token per session. Run receipts and encrypted,
 * token-bound pending requests support explicit reconnection after a restart.
 *
 * Cancellation, status and verification are read back from GitHub. A verified
 * run means GitHub reports successful compile/unit-test jobs and the expected
 * review artifact. Only verified read-only report text may be retrieved; no patch is applied or installed.
 */
class CodingDispatchBridge(
    context: Context,
    @Suppress("UNUSED_PARAMETER") preferences: OmegaPreferences? = null
) {
    private val appContext = context.applicationContext
    private val store = appContext.getSharedPreferences(STORE, Context.MODE_PRIVATE)
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .build()

    fun storedReceipt(): CodingRunReceipt? = CodingRunReceipt.decode(store.getString(KEY_RECEIPT, null))

    /** Local receipt changes only; no network calls, tokens or new polling. */
    internal fun observeReceipt(): Flow<CodingRunReceipt?> = callbackFlow {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == KEY_RECEIPT || key == null) trySend(storedReceipt())
        }
        store.registerOnSharedPreferenceChangeListener(listener)
        trySend(storedReceipt())
        awaitClose { store.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    private fun persist(receipt: CodingRunReceipt, phase: CodingRunPhase) {
        val updated = receipt.copy(phase = phase)
        store.edit().putString(KEY_RECEIPT, updated.encode().toString()).apply()
    }

    private fun clear() {
        store.edit().remove(KEY_RECEIPT).apply()
    }

    /** Submits one bounded coding/review task and records the exact run for reconnection. */
    suspend fun submit(actionToken: String, task: String, source: String,
        queueIfBusy: Boolean = false, authorized: () -> Boolean = { true }): Result<String> =
        withContext(Dispatchers.IO) {
          submissionMutex.withLock {
            if (!authorized()) return@withLock Result.failure(IllegalStateException("Coding authorization changed; no task dispatched."))
            val token = actionToken.trim()
            if (!OmegaSettings.validEvolutionToken(token)) {
                return@withLock Result.failure(IllegalArgumentException(INVALID_TOKEN))
            }
            val reason = CodingDispatchPolicy.validateTask(task, source)
            if (reason != null) return@withLock Result.failure(IllegalArgumentException(reason))
            val inputs = SecureSelfUpdater.evolutionProposalInputs(task, source)
                ?: return@withLock Result.failure(IllegalArgumentException(TASK_REJECTED))
            val queued = try { synchronized(queueLock) { readQueueLocked() } }
                catch (_: Exception) { return@withLock queueUnavailable() }
            if (queued.paused)
                return@withLock Result.failure(IllegalStateException("Queue paused after an unconfirmed dispatch. Inspect Evolution CI and cancel the pending queue before retrying."))
            if (queued.tasks.isNotEmpty()) {
                if (!queueIfBusy || !authorized()) return@withLock Result.failure(IllegalStateException("Authorized tasks are already queued; wait for the queue or cancel it."))
                return@withLock enqueuePending(token, task, source)
            }
            val existing = storedReceipt()
            if (existing != null && CodingDispatchPolicy.requiresCompletionCheck(existing.phase)) {
                val previous = snapshot(token, existing.runId)
                if (previous == null || previous.status != "completed") {
                    if (queueIfBusy && authorized()) return@withLock enqueuePending(token, task, source)
                    return@withLock Result.failure(IllegalStateException("Previous coding task has not been confirmed complete; refresh its status."))
                }
                persist(existing, CodingDispatchPolicy.phaseOf(previous, existing.readOnly))
            }
            if (!authorized()) return@withLock Result.failure(IllegalStateException("Coding authorization changed; no task dispatched."))
            dispatchLocked(token, task, source, inputs)
          }
        }

    /** Queue commands are encrypted with the existing Android Keystore key.
     * A restarted process cannot dispatch them before explicit owner reconnection. */
    private fun queueFile() = AtomicFile(File(appContext.noBackupFilesDir, "evolution_pending_queue.enc"))

    private fun readQueueLocked(): CodingPendingQueue {
        val file = queueFile()
        val encrypted = try {
            file.openRead().use { input ->
                require(input.channel.size() in 1L..1_500_000L)
                input.readBytes().toString(Charsets.UTF_8)
            }
        } catch (missing: FileNotFoundException) {
            if (file.baseFile.exists()) throw missing
            return CodingPendingQueue()
        }
        return CodingPendingQueue.decode(KeystoreCryptoManager.decryptStrict(encrypted))
    }

    private fun writeQueueLocked(queue: CodingPendingQueue) {
        val file = queueFile()
        if (queue.tasks.isEmpty() && !queue.paused) {
            file.delete()
            check(!file.baseFile.exists())
            return
        }
        val encrypted = KeystoreCryptoManager.encrypt(queue.encode().toString())
        require(encrypted.startsWith("ENC1:"))
        val output = file.startWrite()
        try {
            output.write(encrypted.toByteArray(Charsets.UTF_8))
            file.finishWrite(output)
        } catch (e: Exception) {
            file.failWrite(output)
            throw e
        }
    }

    private fun queueUnavailable(): Result<String> = Result.failure(IllegalStateException(
        "Encrypted coding queue unavailable. Open Evolution Hub and cancel the pending queue before retrying."))

    private fun scheduleQueue() {
        val work = OneTimeWorkRequestBuilder<EvolutionQueueWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.LINEAR, 15, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(appContext).enqueueUniqueWork(QUEUE_WORK, ExistingWorkPolicy.APPEND_OR_REPLACE, work)
            .result.get(10, TimeUnit.SECONDS)
    }

    private fun enqueuePending(token: String, task: String, source: String): Result<String> {
        val pending = CodingPendingTask(task, source, CodingDispatchPolicy.sha256(token))
        val count = try {
            synchronized(queueLock) {
                val current = readQueueLocked()
                if (current.paused) return Result.failure(IllegalStateException("Queue paused; inspect Evolution CI before retrying."))
                if (current.tasks.any { it.tokenDigest != pending.tokenDigest })
                    return Result.failure(IllegalStateException("Pending tasks belong to a different owner session. Cancel them before submitting."))
                val duplicate = pending in current.tasks
                if (!duplicate && current.tasks.size >= CodingPendingQueue.MAX_PENDING)
                    return Result.failure(IllegalStateException("Coding queue is full (${CodingPendingQueue.MAX_PENDING} pending tasks)."))
                val updated = if (duplicate) current else current.copy(tasks = current.tasks + pending)
                if (!duplicate) writeQueueLocked(updated)
                queueSessionDigest = pending.tokenDigest
                EvolutionSessionVault.set(token)
                updated.tasks.size
            }
        } catch (_: Exception) {
            return queueUnavailable()
        }
        return try {
            scheduleQueue()
            Result.success("Queued locally: $count pending request(s). Saved encrypted; waits for the previous GitHub run to complete.")
        } catch (_: Exception) {
            // The encrypted entry is retained; explicit status/reconnect can resume.
            Result.success("Queued locally: $count saved request(s). Scheduling not confirmed; open Evolution status to resume.")
        }
    }

    /** Explicit, already-authorized status request may reactivate the saved queue. */
    internal suspend fun resumePending(actionToken: String, authorized: () -> Boolean): String =
        withContext(Dispatchers.IO) {
            submissionMutex.withLock {
                val token = actionToken.trim()
                if (!authorized() || !OmegaSettings.validEvolutionToken(token)) return@withLock "Queue not resumed."
                val count = try {
                    synchronized(queueLock) {
                        val queue = readQueueLocked()
                        if (queue.paused) return@withLock "Queue paused; inspect Evolution CI before cancelling or resubmitting."
                        if (queue.tasks.isEmpty()) return@withLock "No pending local tasks."
                        val digest = CodingDispatchPolicy.sha256(token)
                        if (queue.tasks.any { it.tokenDigest != digest } || !authorized())
                            return@withLock "Saved queue belongs to another owner session."
                        queueSessionDigest = digest
                        EvolutionSessionVault.set(token)
                        queue.tasks.size
                    }
                } catch (_: Exception) { return@withLock "Encrypted queue unavailable; cancel it before resubmitting." }
                try {
                    scheduleQueue()
                    "$count saved pending task(s) resumed."
                } catch (_: Exception) { "$count saved task(s); scheduling unconfirmed." }
            }
        }

    internal suspend fun drainPending(): QueueDrain = withContext(Dispatchers.IO) {
        submissionMutex.withLock {
            val current = try { synchronized(queueLock) { readQueueLocked() } }
                catch (_: Exception) { return@withLock QueueDrain.STOP }
            val pending = current.tasks.firstOrNull()?.takeUnless { current.paused }
                ?: return@withLock QueueDrain.STOP
            val token = EvolutionSessionVault.token().orEmpty()
            val preferences = OmegaPreferences(appContext)
            fun sessionValid() = OmegaSettings.validEvolutionToken(token) &&
                EvolutionSessionVault.token() == token &&
                preferences.settings.value.evolutionActionsToken.trim() == token &&
                CodingDispatchPolicy.sha256(token) == pending.tokenDigest &&
                synchronized(queueLock) { queueSessionDigest == pending.tokenDigest }
            // After process death, keep encrypted commands but do not execute them
            // until an explicit owner-authorized reconnect reactivates the session.
            if (!sessionValid()) return@withLock QueueDrain.STOP
            val existing = storedReceipt()
            if (existing != null && CodingDispatchPolicy.requiresCompletionCheck(existing.phase)) {
                val previous = snapshot(token, existing.runId) ?: return@withLock QueueDrain.WAIT
                if (previous.status != "completed") return@withLock QueueDrain.WAIT
                persist(existing, CodingDispatchPolicy.phaseOf(previous, existing.readOnly))
            }
            val inputs = SecureSelfUpdater.evolutionProposalInputs(pending.task, pending.source)
                ?: return@withLock QueueDrain.STOP
            if (!sessionValid()) return@withLock QueueDrain.STOP
            val reserved = current.copy(tasks = current.tasks.drop(1), paused = true)
            try {
                synchronized(queueLock) {
                    if (readQueueLocked() != current || !sessionValid()) return@withLock QueueDrain.STOP
                    // Persist a durable ambiguity marker BEFORE the POST. A crash or
                    // missing run ID must never silently replay this operation.
                    writeQueueLocked(reserved)
                }
            } catch (_: Exception) { return@withLock QueueDrain.STOP }
            if (!sessionValid()) return@withLock QueueDrain.STOP
            val result = dispatchLocked(token, pending.task, pending.source, inputs)
            if (result.isFailure) return@withLock QueueDrain.STOP
            try {
                synchronized(queueLock) {
                    if (readQueueLocked() == reserved && sessionValid()) {
                        writeQueueLocked(reserved.copy(paused = false))
                    }
                }
            } catch (_: Exception) { return@withLock QueueDrain.STOP }
            runCatching {
                AutonomousEvolutionEngine(appContext, preferences).scheduleBackgroundTracking(autoStageRelease = pending.source.isBlank())
            }
            QueueDrain.SENT
        }
    }

    internal fun clearPending(): Int = synchronized(queueLock) {
        queueSessionDigest = null
        val count = runCatching { readQueueLocked().tasks.size }.getOrDefault(0)
        val file = queueFile()
        file.delete()
        check(!file.baseFile.exists()) { "Encrypted pending queue could not be removed." }
        count
    }

    internal fun queueSummary(): String = synchronized(queueLock) {
        try {
            val queue = readQueueLocked()
            "${queue.tasks.size} saved pending task(s)" + when {
                queue.paused -> " · paused; inspect Evolution CI before retrying"
                queue.tasks.isNotEmpty() && queueSessionDigest == null -> " · open Evolution status to resume"
                else -> ""
            }
        } catch (_: Exception) { "Encrypted queue unavailable; cancel before retrying." }
    }

    private suspend fun dispatchLocked(token: String, task: String, source: String, inputs: JSONObject): Result<String> {
            val readOnly = source.trim().isNotEmpty()
            return runCatching {
                val body = JSONObject()
                    .put("ref", CodingDispatchPolicy.BRANCH)
                    .put("return_run_details", true)
                    .put("inputs", inputs)
                    .toString().toRequestBody(JSON.toMediaType())
                val request = Request.Builder()
                    .url(dispatchUrl())
                    .addHeader("Accept", "application/vnd.github+json")
                    .addHeader("Authorization", "Bearer $token")
                    .post(body)
                    .build()
                client.newCall(request).awaitParsed { response ->
                    if (response.code !in setOf(200, 201, 202, 204)) {
                        throw IllegalStateException(dispatchFailure(response.code))
                    }
                    val raw = if (response.code == 204) "" else response.boundedJsonText(262_144L)
                    val runId = runCatching { JSONObject(raw).optLong("workflow_run_id", -1L) }.getOrDefault(-1L)
                    if (!CodingDispatchPolicy.validRunId(runId)) {
                        throw IllegalStateException(
                            "GitHub accepted the request but did not return a run ID. " +
                                "Open Evolution CI; this task cannot be tracked locally."
                        )
                    }
                    val receipt = CodingRunReceipt(
                        runId = runId,
                        taskSha256 = CodingDispatchPolicy.sha256(task.trim() + "\n" + source.trim()),
                        submittedAtEpochMs = System.currentTimeMillis(),
                        branch = CodingDispatchPolicy.BRANCH,
                        readOnly = readOnly,
                        phase = CodingRunPhase.SUBMITTED
                    )
                    persist(receipt, CodingRunPhase.SUBMITTED)
                    val detail = when {
                        task.startsWith(CodingDispatchPolicy.FEATURE_EXECUTE_PREFIX) ->
                            "Owner-authorized feature execution requested; bounded coding, two verification gates and verified main publication run in GitHub Actions."
                        readOnly -> "Read-only review requested."
                        else -> "Utility correction requested; preflight and queue intake are required."
                    }
                    "Coding task #$runId submitted on ${CodingDispatchPolicy.BRANCH}. $detail Tracking is active. Queue acceptance is not implementation or installation."
                }
            }.onFailure { if (it is CancellationException) throw it }
    }

    /** Refreshes the tracked run (or an explicit run ID) and persists the verified phase. */
    suspend fun refresh(actionToken: String, runId: Long? = null): Result<String> =
        withContext(Dispatchers.IO) {
          submissionMutex.withLock {
            val receipt = storedReceipt()
            val id = runId ?: receipt?.runId
            if (id == null || !CodingDispatchPolicy.validRunId(id)) {
                return@withLock Result.failure(IllegalStateException("No tracked coding task. Submit one first."))
            }
            val readOnly = receipt?.takeIf { it.runId == id }?.readOnly ?: runId?.let { false } ?: false
            runCatching {
                val snapshot = snapshot(actionToken, id)
                    ?: throw IllegalStateException("GitHub did not return run #$id. Check the token and network.")
                val phase = CodingDispatchPolicy.phaseOf(snapshot, readOnly)
                receipt?.takeIf { it.runId == id }?.let { persist(it, phase) }
                val summary = CodingDispatchPolicy.summary(snapshot, readOnly)
                if (readOnly && phase == CodingRunPhase.VERIFIED) {
                    val review = fetchVerifiedReview(actionToken, snapshot)
                    val runLink = "https://github.com/${CodingDispatchPolicy.REPO}/actions/runs/$id"
                    if (review != null) "$summary\nAI draft / analysis (not independently verified):\n$review\n$runLink"
                    else "$summary\nReview content unavailable on device. Open verified artifact: $runLink"
                } else summary + "\nhttps://github.com/${CodingDispatchPolicy.REPO}/actions/runs/$id"
            }.onFailure { if (it is CancellationException) throw it }
          }
        }

    /** Cancels the tracked run only while GitHub can still cancel it. */
    suspend fun cancel(actionToken: String): Result<String> = withContext(Dispatchers.IO) {
        val token = actionToken.trim()
        if (!OmegaSettings.validEvolutionToken(token)) {
            return@withContext Result.failure(IllegalArgumentException(INVALID_TOKEN))
        }
        submissionMutex.withLock {
        val removed = try { clearPending() }
            catch (_: Exception) { return@withLock queueUnavailable() }
        val receipt = storedReceipt()
            ?: return@withLock if (removed > 0) Result.success("Cancelled $removed locally queued request(s).")
                else Result.failure(IllegalStateException("No tracked coding task to cancel."))
        runCatching {
            val snapshot = snapshot(token, receipt.runId)
                ?: throw IllegalStateException("Run #${receipt.runId} is not readable; cancellation not sent.")
            val phase = CodingDispatchPolicy.phaseOf(snapshot, receipt.readOnly)
            if (!CodingDispatchPolicy.cancelAllowed(phase)) {
                throw IllegalStateException("Run #${receipt.runId} is already ${phase.name.lowercase()}; nothing to cancel.")
            }
            val request = Request.Builder()
                .url("${runUrl(receipt.runId)}/cancel")
                .addHeader("Accept", "application/vnd.github+json")
                .addHeader("Authorization", "Bearer $token")
                .post("".toRequestBody(null))
                .build()
            client.newCall(request).awaitParsed { response ->
                when (response.code) {
                    202 -> {
                        // GitHub accepted cancellation; keep receipt until final status is confirmed.
                        "Cancelled $removed locally queued request(s). Cancellation requested for run #${receipt.runId}. " +
                            "Refresh to confirm GitHub's final state; no code is applied on this device."
                    }
                    403, 404, 409 -> throw IllegalStateException(
                        "GitHub refused cancellation (HTTP ${response.code}). The run may have finished; refresh status."
                    )
                    else -> throw IllegalStateException("Cancellation outcome unknown (HTTP ${response.code}). Refresh status.")
                }
            }
        }.onFailure { if (it is CancellationException) throw it }.let { result ->
            if (removed > 0 && result.isFailure) Result.failure(IllegalStateException(
                "Cancelled $removed locally queued request(s). " + (result.exceptionOrNull()?.message ?: "Cloud cancellation was not confirmed.")))
            else result
        }
        }
    }

    private suspend fun snapshot(token: String, runId: Long): CodingRunSnapshot? {
        val run = get(runUrl(runId), token)?.let(CodingDispatchPolicy::parseRun) ?: return null
        if (!CodingDispatchPolicy.matchesTrackedWorkflow(run, runId)) return null
        val jobs = get("${runUrl(runId)}/jobs?per_page=50", token)
            ?.let(CodingDispatchPolicy::parseJobs).orEmpty()
        val artifacts = get("${runUrl(runId)}/artifacts?per_page=100", token)
            ?.let(CodingDispatchPolicy::parseArtifacts).orEmpty()
        return run.copy(jobs = jobs, artifacts = artifacts)
    }

    private suspend fun fetchVerifiedReview(token: String, snapshot: CodingRunSnapshot): String? {
        val artifact = snapshot.artifacts.singleOrNull { it.name in CodingDispatchPolicy.REVIEW_ARTIFACTS && !it.expired } ?: return null
        if (artifact.sizeBytes !in 1L..CodingDispatchPolicy.MAX_REVIEW_ARCHIVE_BYTES.toLong() ||
            !CodingDispatchPolicy.allowedArtifactApi(artifact.downloadUrl)) return null
        return try {
            val request = Request.Builder().url(artifact.downloadUrl)
                .addHeader("Accept", "application/vnd.github+json")
                .apply { if (token.trim().isNotEmpty()) addHeader("Authorization", "Bearer ${token.trim()}") }
                .build()
            val redirect = client.newCall(request).awaitParsed { response ->
                if (response.code in setOf(301, 302, 303, 307, 308)) response.header("Location") else null
            } ?: return null
            if (!CodingDispatchPolicy.allowedArtifactRedirect(redirect)) return null
            // New request, no token, no redirects; bounded in-memory archive only.
            val bytes = client.newCall(Request.Builder().url(redirect).build()).awaitParsed { response ->
                if (!response.isSuccessful) return@awaitParsed null
                val body = response.body ?: return@awaitParsed null
                val limit = CodingDispatchPolicy.MAX_REVIEW_ARCHIVE_BYTES
                if (body.contentLength() > limit) return@awaitParsed null
                val output = java.io.ByteArrayOutputStream()
                val input = body.byteStream()
                val buf = ByteArray(4096)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    if (output.size() + n > limit) return@awaitParsed null
                    output.write(buf, 0, n)
                }
                output.toByteArray()
            } ?: return null
            CodingDispatchPolicy.decodeReviewArchive(bytes, snapshot.headSha)
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { null }
    }

    private suspend fun get(url: String, token: String): String? = try {
        val request = Request.Builder()
            .url(url)
            .addHeader("Accept", "application/vnd.github+json")
            .addHeader("User-Agent", "JARVIS-V1000-Coding-Bridge")
            .apply { if (token.trim().isNotEmpty()) addHeader("Authorization", "Bearer ${token.trim()}") }
            .get()
            .build()
        client.newCall(request).awaitParsed { response ->
            if (!response.isSuccessful) null else response.boundedJsonText(2L * 1024L * 1024L)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private fun dispatchUrl(): String =
        "https://api.github.com/repos/${CodingDispatchPolicy.REPO}/actions/workflows/" +
            "${CodingDispatchPolicy.WORKFLOW}/dispatches"

    private fun runUrl(runId: Long): String =
        "https://api.github.com/repos/${CodingDispatchPolicy.REPO}/actions/runs/$runId"

    private fun dispatchFailure(code: Int): String = when (code) {
        401, 403 -> "GitHub rejected the owner token or it lacks Actions write access."
        404 -> "Workflow or branch not available to this token."
        422 -> "GitHub rejected the workflow inputs or branch."
        429 -> "GitHub rate limit reached; retry later."
        else -> "GitHub returned HTTP $code; no task submitted."
    }

    internal enum class QueueDrain { WAIT, SENT, STOP }

    companion object {
        private val submissionMutex = Mutex()
        private val queueLock = Any()
        private var queueSessionDigest: String? = null
        private const val QUEUE_WORK = "jarvis_evolution_pending_queue"
        internal fun isLocallyQueued(reply: String): Boolean = reply.startsWith("Queued locally:")
        private const val STORE = "coding_dispatch_v1"
        private const val KEY_RECEIPT = "receipt"
        private const val JSON = "application/json"
        internal const val INVALID_TOKEN = "Add a valid owner Actions token in Settings."
        internal const val TASK_REJECTED =
            "Task rejected by input validation. Use a supported source target, keep the task within 16000 characters, and do not include credentials or unsupported control characters."
    }
}
