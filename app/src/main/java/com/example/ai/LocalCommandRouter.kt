package com.example.ai

import com.example.control.DeviceActionExecutor
import org.json.JSONObject

data class LocalRouteResult(val replyText: String, val executedTool: String, val executedTools: List<String> = listOf(executedTool), val verified: Boolean = false, val status: String = if (verified) "verified" else "unverified")

class LocalCommandRouter(
    private val executor: DeviceActionExecutor
) {
    /** Shared foreground explicit direct command path; no model output executes here. */
    suspend fun executeExplicit(rawPrompt: String, allowed: () -> Boolean = { true }): LocalRouteResult? {
        val plan = DirectDeviceCommand.parsePlan(rawPrompt) ?: return null
        val messages = mutableListOf<String>()
        val executed = mutableListOf<String>()
        var verifiedCount = 0
        var status = "blocked"
        for (action in plan) {
            if (!allowed()) {
                status = "blocked"
                messages.add("Device action no longer authorized.")
                break
            }
            val args = JSONObject()
            when (action.tool) {
                "toggle_flashlight" -> args.put("enabled", action.argument as Boolean)
                "set_media_volume" -> args.put("percent", action.argument as Int)
                "adjust_media_volume" -> args.put("direction", action.argument as String)
                "set_timer" -> args.put("seconds", action.argument as Int)
                "open_app" -> args.put("app_name", action.argument as String)
            }
            val out = executor.executeExplicitTool(action.tool, args, allowed)
            status = out.responseJson.optString("status", "unverified")
            executed.add(action.tool)
            messages.add(out.responseJson.optString("result"))
            if (!out.responseJson.optBoolean("verified")) {
                if (status != "pending_confirmation") {
                    com.example.security.CrashRecoveryHandler.recordProviderFailure(
                        "native-device", "Device command", "${action.tool}: $status")
                }
                if (plan.size > 1) messages.add("Remaining actions stopped; previous outcome not verified.")
                break
            }
            verifiedCount++
        }
        return LocalRouteResult(messages.joinToString(" "), executed.firstOrNull().orEmpty(), executed.toList(), verifiedCount == plan.size, if (verifiedCount == plan.size) "verified" else status)
    }
}
