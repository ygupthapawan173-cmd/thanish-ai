package com.example

import android.app.Application
import com.example.security.CrashRecoveryHandler

class OmegaApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashRecoveryHandler.install(this)
        // Synchronous startup migration; no retired token is read into application state.
        runCatching { com.example.data.OmegaPreferences.purgeRetiredRepositoryCredentials(this) }
            .onFailure { CrashRecoveryHandler.reportEngineFailure("Retired repository credential cleanup", it) }
        // Retire only the removed optional hardware and public-page schedules.
        runCatching { com.example.control.OwnedIrSleepTimer.cancel(this) }
            .onFailure { CrashRecoveryHandler.reportEngineFailure("Retired IR timer cleanup", it) }
        runCatching { com.example.evo.WebsiteWatchPolicy.stop(this) }
            .onFailure { CrashRecoveryHandler.reportEngineFailure("Retired website watch cleanup", it) }
        runCatching { getSystemService(android.app.NotificationManager::class.java)?.cancel(79104) }
            .onFailure { CrashRecoveryHandler.reportEngineFailure("Retired website notification cleanup", it) }
        // Durable once-per-day Telugu report delivery through the verified speech pipeline.
        runCatching { com.example.evo.TeluguReportScheduling.schedule(this) }
            .onFailure { CrashRecoveryHandler.reportEngineFailure("Daily Telugu report scheduling", it) }
        com.example.data.ApiQuotaTracker.attach(com.example.data.PersistentApiTelemetry(this))
        com.example.data.ApiQuotaTracker.attachModelBudget(this)
        Thread({
            cleanupRetiredCodingData()
            runCatching {
                // Only the retired coding integration's own credential storage.
                if (!getSharedPreferences("jarvis_chatgpt_connection", MODE_PRIVATE).edit().clear().commit()) {
                    error("Retired credential preferences could not be cleared")
                }
                deleteSharedPreferences("jarvis_chatgpt_connection")
                java.security.KeyStore.getInstance("AndroidKeyStore").apply {
                    load(null)
                    if (containsAlias("jarvis_chatgpt_session_v1")) deleteEntry("jarvis_chatgpt_session_v1")
                }
            }.onFailure { CrashRecoveryHandler.reportEngineFailure("Retired credential cleanup", it) }
            runCatching { com.example.security.VerifiedApkUpdater.cleanupInstalledUpdates(this) }
                .onFailure { CrashRecoveryHandler.reportEngineFailure("Update cache cleanup", it) }
            if (com.example.data.OmegaPreferences.smartOptimizationEnabled(this)) {
                runCatching { com.example.autonomous.UpdateTransferPolicy.maintainCache(cacheDir) }
                    .onFailure { CrashRecoveryHandler.reportEngineFailure("Cache maintenance", it) }
            }
        }, "jarvis-cache-maintenance").apply { isDaemon = true; start() }
    }

    /** Idempotent migration of retired source-automation data; never clear shared keys or all jobs. */
    private fun cleanupRetiredCodingData() {
        fun attempt(action: () -> Unit) {
            runCatching(action).onFailure {
                CrashRecoveryHandler.reportEngineFailure("Retired coding data cleanup", it)
            }
        }
        for (name in listOf("jarvis_coding_network_v1", "coding_dispatch_v1", "evolution_orchestrator_v1")) {
            attempt {
                check(getSharedPreferences(name, MODE_PRIVATE).edit().clear().commit()) {
                    "Retired preference cleanup failed"
                }
                deleteSharedPreferences(name)
            }
        }
        attempt {
            com.example.data.OmegaPreferences.purgeRetiredRepositoryCredentials(this)
        }
        attempt { android.util.AtomicFile(java.io.File(noBackupFilesDir, "evolution_pending_queue.enc")).delete() }
        attempt { android.util.AtomicFile(java.io.File(filesDir, "jarvis_pending_crash_repair.txt")).delete() }
        attempt {
            val work = androidx.work.WorkManager.getInstance(this)
            work.cancelUniqueWork("jarvis_evolution_pending_queue").result.get(5, java.util.concurrent.TimeUnit.SECONDS)
            work.cancelAllWorkByTag("com.example.autonomous.EvolutionQueueWorker").result.get(5, java.util.concurrent.TimeUnit.SECONDS)
            work.cancelAllWorkByTag("com.example.autonomous.EvolutionSyncWorker").result.get(5, java.util.concurrent.TimeUnit.SECONDS)
        }
        attempt {
            getSystemService(android.app.NotificationManager::class.java)?.apply {
                cancel(79103)
                if (android.os.Build.VERSION.SDK_INT >= 26) deleteNotificationChannel("evolution_owner_authorization")
            }
        }
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            // Clear only replayable in-memory responses; current playback retains its buffer.
            com.example.voice.VoiceResponseCache.clear()
        }
    }
}
