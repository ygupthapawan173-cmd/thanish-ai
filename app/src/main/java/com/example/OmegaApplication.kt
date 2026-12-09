package com.example

import android.app.Application
import com.example.security.CrashRecoveryHandler

class OmegaApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashRecoveryHandler.install(this)
        // Remove only retired coding credentials and queued source jobs. Keep voice,
        // signing, signed-update preferences and ordinary crash diagnostics intact.
        runCatching {
            getSharedPreferences("jarvis_coding_network_v1", MODE_PRIVATE).edit().clear().commit()
            deleteSharedPreferences("jarvis_coding_network_v1")
            getSharedPreferences("coding_dispatch_v1", MODE_PRIVATE).edit().clear().commit()
            deleteSharedPreferences("coding_dispatch_v1")
            getSharedPreferences("evolution_orchestrator_v1", MODE_PRIVATE).edit().clear().commit()
            deleteSharedPreferences("evolution_orchestrator_v1")
            android.util.AtomicFile(java.io.File(noBackupFilesDir, "evolution_pending_queue.enc")).delete()
            android.util.AtomicFile(java.io.File(filesDir, "jarvis_pending_crash_repair.txt")).delete()
            androidx.work.WorkManager.getInstance(this).cancelUniqueWork("jarvis_evolution_pending_queue")
            getSystemService(android.app.NotificationManager::class.java)?.cancel(79103)
        }.onFailure { CrashRecoveryHandler.reportEngineFailure("Retired coding data cleanup", it) }
        // Durable once-per-day Telugu report delivery through the verified speech pipeline.
        runCatching { com.example.evo.TeluguReportScheduling.schedule(this) }
            .onFailure { CrashRecoveryHandler.reportEngineFailure("Daily Telugu report scheduling", it) }
        com.example.data.ApiQuotaTracker.attach(com.example.data.PersistentApiTelemetry(this))
        com.example.data.ApiQuotaTracker.attachModelBudget(this)
        Thread({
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

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            // Clear only replayable in-memory responses; current playback retains its buffer.
            com.example.voice.VoiceResponseCache.clear()
        }
    }
}
