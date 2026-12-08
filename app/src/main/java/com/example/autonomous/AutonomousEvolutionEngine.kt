package com.example.autonomous

import android.app.Activity
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.ai.SelfUpgradeManager
import com.example.data.OmegaPreferences
import com.example.data.OmegaSettings
import com.example.security.CrashRecoveryHandler
import com.example.security.DiagnosticRedaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

/** Owner-initiated dispatch and credential-free durable tracking metadata. */
class AutonomousEvolutionEngine(
    context: Context,
    private val preferences: OmegaPreferences
) {
    private val appContext = context.applicationContext
    private val bridge = CodingDispatchBridge(appContext, preferences)
    private val history = appContext.getSharedPreferences("evolution_orchestrator_v1", Context.MODE_PRIVATE)
    private val _liveState = MutableStateFlow("Idle")
    val liveState: StateFlow<String> = _liveState.asStateFlow()

    suspend fun triggerSelfHealingIfNeeded(actionToken: String, authorized: () -> Boolean = { true }): Result<String> =
        withContext(Dispatchers.IO) {
            mutationMutex.withLock {
                if (!authorized()) return@withLock failure("Coding authorization changed; no task dispatched.")
                val crash = CrashRecoveryHandler.lastException.value
                    ?: return@withLock submitDiagnosticReview(actionToken,
                        "No recorded runtime exception. Inspect the repository for evidenced defects and recommend tests.",
                        CodingDispatchPolicy.REPOSITORY_OVERVIEW, authorized)
                val signal = SelfUpgradeManager.runtimeSignal(crash)
                val brief = SelfUpgradeManager.diagnosticBrief(crash)
                val category = signal?.category ?: "REVIEW_REQUIRED"
                // Provider/network/security errors are not evidence of a Kotlin defect.
                if (category != "RUNTIME_STATE" || signal == null || signal.frames.isEmpty()) {
                    val source = signal?.candidates?.firstOrNull { TARGET_PATH.matches(it) }
                        ?: CodingDispatchPolicy.REPOSITORY_OVERVIEW
                    return@withLock submitDiagnosticReview(actionToken, brief, source, authorized)
                }
                val evidence = DiagnosticRedaction.clean(buildString {
                    append("Investigate recorded runtime issue ").append(category).append(". ")
                    append("Source hints: ").append(signal.candidates.joinToString(", ")).append(". ")
                    append("Frames: ").append(signal.frames.joinToString(", ") { "${it.first}:${it.second}" }).append(". ")
                    append(brief)
                    append(". Repair only an evidenced defect, preserve existing security and voice contracts.")
                })
                val fingerprint = CodingDispatchPolicy.sha256(crash.timestamp + "\n" + evidence)
                if (history.getString("last_dispatched_issue", null) == fingerprint) {
                    return@withLock failure("This runtime issue already has a submitted repair request.")
                }
                val task = CodingDispatchPolicy.FEATURE_EXECUTE_PREFIX + evidence
                val result = dispatch(actionToken, task, true, authorized)
                if (result.isSuccess && !CodingDispatchBridge.isLocallyQueued(result.getOrThrow()) &&
                    !history.edit().putString("last_dispatched_issue", fingerprint).commit()) {
                    _liveState.value = "Repair submitted; local deduplication record could not be saved. Check CI before retrying."
                }
                result
            }
        }

    /** Weak or missing runtime evidence must trigger diagnosis, not an invented repair or a dead end. */
    private suspend fun submitDiagnosticReview(token: String, evidence: String, source: String,
        authorized: () -> Boolean): Result<String> {
        val cleanToken = token.trim()
        if (!OmegaSettings.validEvolutionToken(cleanToken)) return failure("Add a valid owner Actions token for cloud diagnosis.")
        if (!authorized()) return failure("Coding authorization changed; no task dispatched.")
        val task = DiagnosticRedaction.clean("Read-only self-healing diagnosis. " + evidence +
            " Inspect source evidence, cite locations and recommend regression tests. Do not modify source.")
        if (SecureSelfUpdater.evolutionProposalInputs(task, source) == null) return failure("Diagnostic request rejected by source policy.")
        _liveState.value = "Submitting read-only diagnosis..."
        val result = try {
            bridge.submit(cleanToken, task, source, queueIfBusy = true, authorized = authorized)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return failure("Diagnosis dispatch outcome uncertain. Inspect Evolution CI before retrying.")
        }
        if (result.isFailure) {
            _liveState.value = "Diagnosis not confirmed. Check Evolution CI."
            return result
        }
        if (CodingDispatchBridge.isLocallyQueued(result.getOrThrow())) {
            _liveState.value = result.getOrThrow()
            return result
        }
        val receipt = bridge.storedReceipt()
        val reportedRun = RUN_ID.find(result.getOrThrow())?.groupValues?.get(1)?.toLongOrNull()
        if (receipt != null && receipt.readOnly && receipt.runId == reportedRun &&
            receipt.taskSha256 == CodingDispatchPolicy.sha256(task.trim() + "\n" + source.trim())) {
            EvolutionSessionVault.set(cleanToken)
            try {
                enqueueTracking(receipt.runId, false)
            } catch (_: Exception) {
                _liveState.value = "Diagnosis accepted; reconnect in Evolution Hub to track the result."
            }
        }
        val message = result.getOrThrow() + " Diagnostic review only; no source changes or APK installation authorized."
        _liveState.value = message
        return Result.success(message)
    }

    suspend fun executeFeatureUpgrade(
        actionToken: String,
        featureDescription: String,
        targetKotlinPath: String = "",
        autoStageApk: Boolean = true,
        authorized: () -> Boolean = { true }
    ): Result<String> = withContext(Dispatchers.IO) {
        mutationMutex.withLock {
            if (!authorized()) return@withLock failure("Coding authorization changed; no task dispatched.")
            val feature = featureDescription.trim().removePrefix(CodingDispatchPolicy.FEATURE_EXECUTE_PREFIX).trim()
            val target = targetKotlinPath.trim()
            if (feature.isBlank()) return@withLock failure("Describe the feature first.")
            if (target.isNotEmpty() && !TARGET_PATH.matches(target)) {
                return@withLock failure("Target must be an application Kotlin source path.")
            }
            val task = CodingDispatchPolicy.FEATURE_EXECUTE_PREFIX + feature +
                if (target.isEmpty()) "" else "\nTarget source hint: $target"
            dispatch(actionToken, task, autoStageApk, authorized)
        }
    }

    private suspend fun dispatch(token: String, task: String, autoStageRelease: Boolean, authorized: () -> Boolean): Result<String> {
        val cleanToken = token.trim()
        if (!OmegaSettings.validEvolutionToken(cleanToken)) return failure("Add a valid owner Actions token.")
        if (task.length > CodingDispatchPolicy.MAX_TASK_CHARS) return failure("Coding task exceeds policy length.")
        if (SecureSelfUpdater.evolutionProposalInputs(task, "") == null) return failure("Coding task rejected by existing dispatch policy.")
        _liveState.value = "Submitting owner-authorized Evolution request..."
        // Nonempty review_source means read-only under the existing bridge contract.
        val result = try {
            if (!authorized()) return failure("Coding authorization changed; no task dispatched.")
            bridge.submit(cleanToken, task, "", queueIfBusy = true, authorized = authorized)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return failure("Dispatch outcome uncertain. Inspect Evolution CI before retrying.")
        }
        if (result.isFailure) {
            _liveState.value = "Dispatch unsuccessful or unconfirmed. Check Evolution CI before retrying."
            return result
        }
        if (CodingDispatchBridge.isLocallyQueued(result.getOrThrow())) {
            _liveState.value = result.getOrThrow()
            return result
        }
        val receipt = bridge.storedReceipt()
        val expectedHash = CodingDispatchPolicy.sha256(task.trim() + "\n")
        val reportedRun = RUN_ID.find(result.getOrThrow())?.groupValues?.get(1)?.toLongOrNull()
        if (receipt == null || receipt.readOnly || receipt.taskSha256 != expectedHash ||
            reportedRun != receipt.runId) {
            _liveState.value = "Dispatch accepted; exact local receipt unavailable. Open Evolution CI; do not resubmit automatically."
            return result
        }
        EvolutionSessionVault.set(cleanToken)
        try {
            enqueueTracking(receipt.runId, autoStageRelease)
            _liveState.value = result.getOrThrow()
        } catch (_: Exception) {
            _liveState.value = "Dispatch accepted; local tracking could not start. Reconnect to run #${receipt.runId}."
        }
        return result
    }

    /** Reconnect after process restart with an owner-supplied session token. */
    fun reconnect(actionToken: String, autoStageRelease: Boolean = true): Boolean {
        val token = actionToken.trim()
        if (!OmegaSettings.validEvolutionToken(token)) return false
        val receipt = bridge.storedReceipt() ?: return false
        EvolutionSessionVault.set(token)
        enqueueTracking(receipt.runId, autoStageRelease)
        return true
    }

    fun scheduleBackgroundTracking(autoStageRelease: Boolean = true) {
        val receipt = bridge.storedReceipt() ?: return
        enqueueTracking(receipt.runId, autoStageRelease)
    }

    private fun enqueueTracking(runId: Long, autoStageRelease: Boolean) {
        require(CodingDispatchPolicy.validRunId(runId))
        val request = OneTimeWorkRequestBuilder<EvolutionSyncWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInitialDelay(15, TimeUnit.SECONDS)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 20, TimeUnit.SECONDS)
            .setInputData(workDataOf(EvolutionSyncWorker.KEY_RUN_ID to runId,
                EvolutionSyncWorker.KEY_AUTO_STAGE to autoStageRelease))
            .build()
        WorkManager.getInstance(appContext).enqueueUniqueWork(EvolutionSyncWorker.workName(runId),
            ExistingWorkPolicy.KEEP, request)
    }

    /** Observe worker progress in the UI; no token is stored in WorkManager. */
    fun trackingInfo(runId: Long): androidx.lifecycle.LiveData<List<WorkInfo>> =
        WorkManager.getInstance(appContext).getWorkInfosForUniqueWorkLiveData(EvolutionSyncWorker.workName(runId))

    /** Consume only exact verified worker evidence; this never downloads or installs an APK. */
    internal suspend fun releaseCheckRequested(runId: Long): Boolean = withContext(Dispatchers.IO) {
        val receipt = bridge.storedReceipt()
        if (receipt?.runId != runId || receipt.readOnly || receipt.phase != CodingRunPhase.VERIFIED)
            return@withContext false
        try {
            val infos = WorkManager.getInstance(appContext)
                .getWorkInfosForUniqueWork(EvolutionSyncWorker.workName(runId)).get(2, TimeUnit.SECONDS)
            infos.any { info -> info.state == WorkInfo.State.SUCCEEDED &&
                info.outputData.getLong(EvolutionSyncWorker.KEY_RUN_ID, -1L) == runId &&
                info.outputData.getBoolean(EvolutionSyncWorker.KEY_RELEASE_CHECK_REQUESTED, false) } &&
                bridge.storedReceipt() == receipt
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { false }
    }

    /** Independent, explicitly selected signed-release installation; call from a visible Activity. */
    suspend fun installSelectedRelease(activity: Activity, release: ReleaseUpdateInfo,
        onProgress: (String) -> Unit = {}): Result<String> {
        val foreground = withContext(Dispatchers.Main.immediate) {
            !activity.isFinishing && !activity.isDestroyed && activity.hasWindowFocus() &&
                com.example.control.AgentHudBus.isAppInForeground.value &&
                activity.getSystemService(android.app.KeyguardManager::class.java)?.isDeviceLocked == false
        }
        if (!foreground) {
            return failure("Open JARVIS in the foreground to install the verified update.")
        }
        if (!UpdateTransferPolicy.validHash(release.expectedSha256) ||
            !UpdateTransferPolicy.belongsTo(release.apkDownloadUrl, CodingDispatchPolicy.REPO,
                release.tagName, "JARVIS-V1000-OMEGA-CORE.apk")) {
            return failure("Selected release metadata is invalid.")
        }
        val result = SecureSelfUpdater(activity, preferences).downloadVerifyAndPromptInstall(release) { progress ->
            if (!com.example.control.AgentHudBus.isAppInForeground.value || activity.isFinishing || activity.isDestroyed ||
                activity.getSystemService(android.app.KeyguardManager::class.java)?.isDeviceLocked != false) {
                throw IllegalStateException("Update paused: return to unlocked JARVIS to approve installation.")
            }
            _liveState.value = progress
            onProgress(progress)
        }
        _liveState.value = if (result.isSuccess) result.getOrThrow() else "Update failed or was not handed to the installer."
        return result
    }

    /** Evidence-based post-update health report. A settings backup is NOT an APK rollback. */
    fun postUpdateHealth(): PostUpdateHealth {
        if (Build.VERSION.SDK_INT < 30) return PostUpdateHealth(false, 0, false, null)
        return runCatching {
            val installedAt = appContext.packageManager.getPackageInfo(appContext.packageName, 0).lastUpdateTime
            val manager = appContext.getSystemService(ActivityManager::class.java)
                ?: return PostUpdateHealth(false, 0, false, null)
            val crashes = manager.getHistoricalProcessExitReasons(appContext.packageName, 0, 64)
                .filter { it.reason == ApplicationExitInfo.REASON_CRASH || it.reason == ApplicationExitInfo.REASON_CRASH_NATIVE }
                .map { it.timestamp }.distinct().filter { it >= installedAt && it - installedAt <= 600_000L }.sorted()
            val loop = crashes.indices.any { i -> i >= 2 && crashes[i] - crashes[i - 2] <= 120_000L }
            val backup = if (loop) File(appContext.filesDir, "backups").listFiles().orEmpty()
                .filter { it.isFile && it.name.startsWith("pre_update_") && it.name.endsWith(".enc") && it.lastModified() <= installedAt }
                .maxByOrNull { it.lastModified() } else null
            PostUpdateHealth(true, crashes.size, loop, backup)
        }.getOrDefault(PostUpdateHealth(false, 0, false, null))
    }

    fun verifyPostUpdateHealth(): File? = postUpdateHealth().settingsBackup

    private fun failure(message: String): Result<String> {
        _liveState.value = message
        return Result.failure(IllegalStateException(message))
    }

    companion object {
        private val mutationMutex = Mutex()

        internal fun isBareRepairRequest(raw: String): Boolean {
            val command = com.example.voice.HandsFreeWakePolicy.commandAfterWake(raw)
                .lowercase(java.util.Locale.ROOT).trim().trimEnd('.', '!').trim()
                .replace(Regex("^(?:jarvis|friday|జార్విస్|ఫ్రైడే)[,:\\s]+"), "")
                .removePrefix("please ").removeSuffix(" please").replace(Regex("\\s+"), " ")
            return command in setOf("self repair", "self-repair", "start self repair", "repair yourself",
                "repair your code", "repair your detected bugs", "fix your own code", "fix your code", "fix yourself",
                "automatic bug repair", "auto repair your code", "self repair chey", "సెల్ఫ్ రిపేర్", "సెల్ఫ్ రిపేర్ చేయి",
                "కోడ్ ఫిక్స్ చేయి", "నీ కోడ్ ఫిక్స్ చేసుకో", "నీ కోడ్ ని ఫిక్స్ చేసుకో", "నిన్ను నువ్వు ఫిక్స్ చేసుకో",
                "self repair cheyi", "నీ కోడ్ లో బగ్స్ గుర్తించి ఫిక్స్ చేసుకో",
                "నీ కోడ్‌లో బగ్స్ గుర్తించి ఫిక్స్ చేసుకో", "find and fix bugs in your code")
        }
        private val TARGET_PATH = Regex("app/src/main/java/com/example/(?:[A-Za-z0-9_]+/)*[A-Za-z0-9_]+\\.kt")
        private val RUN_ID = Regex("Coding task #([1-9][0-9]{0,19}) submitted")
    }
}

data class PostUpdateHealth(val evidenceAvailable: Boolean, val fatalExitCount: Int,
    val suspectedCrashLoop: Boolean, val settingsBackup: File?)

/** Tracks exactly one run. Never installs an APK or launches UI from a background worker. */
class EvolutionSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val runId = inputData.getLong(KEY_RUN_ID, -1L)
        if (!CodingDispatchPolicy.validRunId(runId)) return@withContext failure("Invalid tracked run ID.")
        val bridge = CodingDispatchBridge(applicationContext)
        val receipt = bridge.storedReceipt()
        if (receipt?.runId != runId) return@withContext failure("Tracked receipt changed; reconnect to exact run in Evolution CI.")
        val token = EvolutionSessionVault.token().orEmpty()
        val result = try {
            bridge.refresh(token, runId)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return@withContext retryOrFail("Unable to refresh Evolution run.")
        }
        if (result.isFailure) {
            if (token.isEmpty()) return@withContext failure("Status unavailable without a session token; reconnect in Settings.")
            return@withContext retryOrFail("Unable to refresh Evolution run.")
        }
        val updated = bridge.storedReceipt()
        if (updated?.runId != runId) return@withContext failure("Tracked receipt changed; no update authorized.")
        when (updated.phase) {
            CodingRunPhase.SUBMITTED, CodingRunPhase.QUEUED, CodingRunPhase.RUNNING,
            CodingRunPhase.VERIFYING, CodingRunPhase.UNKNOWN, CodingRunPhase.NONE ->
                retryOrFail("Run #$runId: ${updated.phase.name}; awaiting verified result.")
            CodingRunPhase.VERIFIED -> {
                val requested = inputData.getBoolean(KEY_AUTO_STAGE, true) && !updated.readOnly
                Result.success(workDataOf(KEY_STATUS to "Evolution run verified. Signed APK release is a separate check.",
                    KEY_RUN_ID to runId, KEY_RELEASE_CHECK_REQUESTED to requested))
            }
            CodingRunPhase.FAILED, CodingRunPhase.CANCELLED -> failure("Run #$runId: ${updated.phase.name}.")
        }
    }

    private suspend fun retryOrFail(message: String): Result {
        if (runAttemptCount >= MAX_ATTEMPTS - 1) return failure("$message Tracking limit reached; reconnect manually.")
        setProgress(workDataOf(KEY_STATUS to message))
        return Result.retry()
    }

    private fun failure(message: String): Result = Result.failure(workDataOf(KEY_STATUS to message))

    companion object {
        const val UNIQUE_WORK_NAME = "jarvis_evolution_sync_worker"
        const val KEY_RUN_ID = "run_id"
        const val KEY_AUTO_STAGE = "auto_stage_release"
        const val KEY_STATUS = "status"
        const val KEY_RELEASE_CHECK_REQUESTED = "release_check_requested"
        private const val MAX_ATTEMPTS = 24
        fun workName(runId: Long): String = "$UNIQUE_WORK_NAME-$runId"
    }
}

/** One FIFO entry at a time. WorkManager persists scheduling metadata only. */
class EvolutionQueueWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = when (CodingDispatchBridge(applicationContext).drainPending()) {
        CodingDispatchBridge.QueueDrain.WAIT, CodingDispatchBridge.QueueDrain.SENT -> Result.retry()
        CodingDispatchBridge.QueueDrain.STOP -> Result.success()
    }
}

/** Existing security contract: session-only token, never persisted to disk or worker data. */
object EvolutionSessionVault {
    @Volatile private var activeToken: String? = null
    internal fun set(token: String) { activeToken = token }
    internal fun token(): String? = activeToken
    fun clear(context: Context) {
        activeToken = null
        runCatching { CodingDispatchBridge(context).clearPending() }
    }
}
