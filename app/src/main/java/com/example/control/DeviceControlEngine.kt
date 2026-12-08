package com.example.control

import com.example.ai.DirectDeviceCommand

/**
 * Push 3: Full Unified Device Control Engine (Non-Invasive Facade).
 * Covers hardware/app, communication, routines, and all custom/screen commands
 * defined in DirectDeviceCommand.explicitAllowedTools without touching the voice pipeline.
 */
object DeviceControlEngine {
    @Volatile
    var enabled: Boolean = true

    enum class Domain { HARDWARE_APP, COMMUNICATION, ROUTINE, CUSTOM_CONTROL }

    sealed class ControlResult {
        data class Handled(
            val reply: String,
            val tool: String,
            val verified: Boolean,
            val domain: Domain = Domain.HARDWARE_APP,
            val status: String = if (verified) "verified" else "unverified"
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
            plan.singleOrNull()?.tool == "run_routine" -> Domain.ROUTINE
            plan.all { it.tool in DirectDeviceCommand.explicitAllowedTools } -> Domain.CUSTOM_CONTROL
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
        // A recognized command is claimed by the kernel even if authorization
        // expires or the backend cannot confirm an outcome. Never fall through
        // to another executor after a possibly side-effecting dispatch.
        if (!allowed()) return ControlResult.Handled(
            "Device action no longer authorized.", "device_control", false, domain, "blocked"
        )
        return executeLocal(transcript, allowed)?.copy(domain = domain)
            ?: ControlResult.Handled(
                "Command result unavailable; not retrying automatically.",
                "device_control", false, domain, "unverified"
            )
    }
}
