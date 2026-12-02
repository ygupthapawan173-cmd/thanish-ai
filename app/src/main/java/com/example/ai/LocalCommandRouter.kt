package com.example.ai

import com.example.control.DeviceActionExecutor
import org.json.JSONObject

data class LocalRouteResult(val replyText: String, val executedTool: String, val executedTools: List<String> = listOf(executedTool), val verified: Boolean = false, val status: String = if (verified) "verified" else "unverified")

class LocalCommandRouter(
    private val executor: DeviceActionExecutor
) {
    private data class PendingDraft(val recipient: String, val label: String, val body: String, val expiresAt: Long)
    private val pendingDraft = java.util.concurrent.atomic.AtomicReference<PendingDraft?>(null)
    internal fun awaitingConfirmation(): Boolean = pendingDraft.get()?.let {
        android.os.SystemClock.elapsedRealtime() < it.expiresAt
    } == true

    internal companion object {
        fun arguments(action: DirectDeviceCommand.Action): JSONObject = JSONObject().apply {
            when (action.tool) {
                "toggle_flashlight" -> put("enabled", action.argument as Boolean)
                "set_media_volume", "set_brightness" -> put("percent", action.argument as Int)
                "adjust_media_volume", "adjust_brightness" -> put("direction", action.argument as String)
                "set_timer" -> put("seconds", action.argument as Int)
                "open_app" -> put("app_name", action.argument as String)
                "open_system_settings" -> put("section", action.argument as String)
                "media_control", "navigate_device" -> put("action", action.argument as String)
                "scroll_screen" -> put("direction", action.argument as String)
                "open_website" -> put("urls", org.json.JSONArray(action.argument as List<*>))
                "browser_search", "youtube_search", "youtube_play" -> put("query", action.argument as String)
                "dial_contact" -> put("contact_or_number", action.argument as String)
                "whatsapp_draft" -> (action.argument as DirectDeviceCommand.Draft).let {
                    put("target",it.target); put("message",it.message)
                }
                "whatsapp_call" -> (action.argument as DirectDeviceCommand.WhatsAppCall).let {
                    put("target",it.target); put("video",it.video)
                }
                else -> Unit
            }
        }
    }

    /** Shared foreground explicit direct command path; no model output executes here. */
    suspend fun executeExplicit(rawPrompt: String, allowed: () -> Boolean = { true }): LocalRouteResult? {
        val pending = pendingDraft.getAndSet(null)
        val confirmation = DirectDeviceCommand.confirmation(rawPrompt)
        if (pending != null && confirmation != null) {
            if (!confirmation) return LocalRouteResult("WhatsApp draft cancelled. Nothing sent.", "whatsapp_draft", status = "cancelled")
            if (!allowed() || !executor.foregroundActionAllowed() ||
                android.os.SystemClock.elapsedRealtime() >= pending.expiresAt)
                return LocalRouteResult("WhatsApp draft expired. Request it again.", "whatsapp_draft", status = "blocked")
            val result = executor.executeExplicitTool("whatsapp_draft", JSONObject()
                .put("target",pending.recipient).put("recipient_label",pending.label).put("message",pending.body), allowed, approvedDraft = true)
            return LocalRouteResult(result.responseJson.optString("result"),"whatsapp_draft",
                status=result.responseJson.optString("status","unverified"))
        }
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
            if (action.tool == "whatsapp_draft") {
                if (!executor.foregroundActionAllowed()) return LocalRouteResult("Open JARVIS to prepare a WhatsApp draft.", "whatsapp_draft", status = "blocked")
                val draft = action.argument as DirectDeviceCommand.Draft
                val recipient = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    executor.phoneControl.resolveExplicitRecipient(draft.target)
                } ?: return LocalRouteResult("Contact missing or ambiguous. Say the exact name or international number.", "whatsapp_draft", status = "failed")
                if (!allowed() || !executor.foregroundActionAllowed()) return LocalRouteResult("Draft authorization expired.", "whatsapp_draft", status = "blocked")
                pendingDraft.set(PendingDraft(recipient.phoneNumber,recipient.displayName,draft.message,android.os.SystemClock.elapsedRealtime()+30_000L))
                return LocalRouteResult("Draft ready for ${recipient.displayName}: ${draft.message}. Should I send it? Say yes or no.",
                    "whatsapp_draft",status="pending_confirmation")
            }
            val args = arguments(action)
            val out = executor.executeExplicitTool(action.tool, args, allowed)
            status = out.responseJson.optString("status", "unverified")
            executed.add(action.tool)
            messages.add(out.responseJson.optString("result"))
            if (!out.responseJson.optBoolean("verified")) {
                if (status in setOf("failed","blocked")) {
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
