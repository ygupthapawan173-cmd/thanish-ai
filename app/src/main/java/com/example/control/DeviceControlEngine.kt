package com.example.control

import com.example.ai.DirectDeviceCommand

/**
 * Push 1: Unified Device Control Engine (Non-Invasive Facade).
 * Intercepts explicit hardware and app commands before the cloud AI pipeline
 * without touching wake-word, microphone lease, or audio playback queues.
 */
object DeviceControlEngine {
    @Volatile
    var enabled: Boolean = true

    sealed class ControlResult {
        data class Handled(
            val reply: String,
            val tool: String,
            val verified: Boolean
        ) : ControlResult()

        object PassThrough : ControlResult()
    }

    /** Push 1 scope: hardware & app controls (flashlight, apps, volume, brightness, media). */
    fun isHardwareOrAppCommand(transcript: String): Boolean {
        if (!enabled || transcript.isBlank()) return false
        val plan = DirectDeviceCommand.parsePlan(transcript) ?: return false
        return plan.isNotEmpty() && plan.all { it.tool in DirectDeviceCommand.ordinaryTools }
    }

    suspend fun tryExecute(
        transcript: String,
        allowed: () -> Boolean,
        executeLocal: suspend (String, () -> Boolean) -> ControlResult.Handled?
    ): ControlResult {
        if (!isHardwareOrAppCommand(transcript)) return ControlResult.PassThrough
        if (!allowed()) return ControlResult.PassThrough
        return executeLocal(transcript, allowed) ?: ControlResult.PassThrough
    }
}
