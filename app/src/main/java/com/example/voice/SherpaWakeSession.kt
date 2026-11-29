package com.example.voice

import android.content.Context
import com.example.security.CrashRecoveryHandler

/** Retired compatibility entry point. Never loads the removed native runtime. */
class SherpaWakeSession(
    private val context: Context,
    private val onReady: () -> Unit,
    private val onWake: () -> Unit,
    private val onFailure: () -> Unit
) {
    fun start() {
        CrashRecoveryHandler.recordRecoverable(context, "Wake engine", "Sherpa permanently disabled; configure Porcupine.")
        onFailure()
    }
    fun stop() = Unit
}
