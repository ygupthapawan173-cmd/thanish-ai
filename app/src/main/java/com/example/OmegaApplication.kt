package com.example

import android.app.Application
import com.example.security.CrashRecoveryHandler

class OmegaApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashRecoveryHandler.install(this)
        com.example.data.ApiQuotaTracker.attach(com.example.data.PersistentApiTelemetry(this))
        com.example.data.ApiQuotaTracker.attachModelBudget(this)
        if (com.example.data.OmegaPreferences.smartOptimizationEnabled(this)) {
            Thread({ runCatching { com.example.autonomous.UpdateTransferPolicy.pruneStaleUpdates(cacheDir) } },
                "jarvis-cache-maintenance").apply { isDaemon = true; start() }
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
