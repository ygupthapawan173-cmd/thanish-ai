package com.example.control

import com.example.ai.DirectDeviceCommand

/**
 * Push 2: Unified Device Control Engine (Non-Invasive Facade).
 * Handles both hardware/app controls and explicit communication controls (WhatsApp, Calls, SMS)
 * without touching wake-word, microphone lease, or audio playback queues.
 */
object DeviceControlEngine {
    @Volatile
    var enabled: Boolean = true

    enum class Domain { HARDWARE_APP, COMMUNICATION }

    sealed class ControlResult {
        data class Handled(
            val reply: String,
            val tool: String,
            val verified: Boolean,
            val domain: Domain = Domain.HARDWARE_APP
        ) : ControlResult()

        object PassThrough : ControlResult()
    }

    fun classifyDomain(transcript: String): Domain? {
        if (!enabled || transcript.isBlank()) return null
        val plan = DirectDeviceCommand.parsePlan(transcript) ?: return null
        if (plan.isEmpty()) return null
        return when {
            plan.all { it.tool in DirectDeviceCommand.ordinaryTools } -> Domain.HARDWARE_APP
            plan.singleOrNull()?.tool in DirectDeviceCommand.explicitCommunicationTools -> Domain.COMMUNICATION
            else -> null
        }
    }

    fun isHardwareOrAppCommand(transcript: String): Boolean =
        classifyDomain(transcript) == Domain.HARDWARE_APP

    fun isSupportedCommand(transcript: String): Boolean =
        classifyDomain(transcript) != null

    suspend fun tryExecute(
        transcript: String,
        allowed: () -> Boolean,
        executeLocal: suspend (String, () -> Boolean) -> ControlResult.Handled?
    ): ControlResult {
        val domain = classifyDomain(transcript) ?: return ControlResult.PassThrough
        if (!allowed()) return ControlResult.PassThrough
        return executeLocal(transcript, allowed)?.copy(domain = domain) ?: ControlResult.PassThrough
    }
}
