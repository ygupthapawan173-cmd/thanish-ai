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
    private val _liveState = MutableStateFlow("Idle")
    val liveState: StateFlow<String> = _liveState.asStateFlow()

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
            !UpdateTransferPolicy.belongsTo(release.apkDownloadUrl, "ygupthapawan173-cmd/thanish-ai",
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

}

data class PostUpdateHealth(val evidenceAvailable: Boolean, val fatalExitCount: Int,
    val suspectedCrashLoop: Boolean, val settingsBackup: File?)

/** Inert migration endpoints for WorkManager jobs persisted by previous APKs. */
class EvolutionSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = Result.success()
}

class EvolutionQueueWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = Result.success()
}
