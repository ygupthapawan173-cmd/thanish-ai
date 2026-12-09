package com.example.ai

import com.example.control.DeviceActionExecutor
import com.example.control.AgentHudBus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import org.json.JSONObject

data class LocalRouteResult(val replyText: String, val executedTool: String, val executedTools: List<String> = listOf(executedTool), val verified: Boolean = false, val status: String = if (verified) "verified" else "unverified")

class LocalCommandRouter(
    private val executor: DeviceActionExecutor
) {
    private data class ContactChoice(val action: DirectDeviceCommand.Action, val choices: List<com.example.control.ContactMatch>, val expiresAt: Long)
    private val pendingContact = java.util.concurrent.atomic.AtomicReference<ContactChoice?>(null)

    internal fun handlesFollowUp(raw: String): Boolean {
        val pending = pendingContact.get() ?: return false
        return android.os.SystemClock.elapsedRealtime() < pending.expiresAt &&
            (
                DirectDeviceCommand.confirmation(raw) == false ||
                selectContact(raw,pending.choices) != null ||
                isContactChoiceReply(raw) ||
                pending.choices.any {
                    it.displayName.equals(raw.trim(), true)
                })
    }

    private fun normalizeChoice(raw: String): String =
        raw.trim().trimEnd('.', '!', '?')
            .lowercase(java.util.Locale.ROOT)
            .map { ch ->
                if (ch in '౦'..'౯')
                    ('0'.code + ch.code - '౦'.code).toChar()
                else ch
            }.joinToString("")

    private fun isContactChoiceReply(raw: String): Boolean {
        val text = normalizeChoice(raw)
        return text.matches(Regex("[0-9]{1,2}")) ||
            text.startsWith("option ") ||
            text.startsWith("number ") ||
            text in setOf("first", "second", "third",
                "one", "two", "three", "మొదటిది",
                "రెండవది", "మూడవది")
    }

    private fun selectContact(raw: String, choices: List<com.example.control.ContactMatch>): com.example.control.ContactMatch? {
        val text = normalizeChoice(raw)
        val index = when (text.removePrefix("number ").removePrefix("option ")) {
            "1","one","first","మొదటిది" -> 0
            "2","two","second","రెండవది" -> 1
            "3","three","third","మూడవది" -> 2
            else -> -1
        }
        if (index >= 0) return choices.getOrNull(index)
        return choices.filter { it.displayName.equals(text,true) || text.matches(Regex("\\+?[0-9]{4,15}")) &&
            (it.phoneNumber == text || (text.length==4 && it.phoneNumber.endsWith(text))) }.singleOrNull()
    }
    private fun choicePrompt(choice: ContactChoice): LocalRouteResult {
        val entries = choice.choices.mapIndexed { i,c -> "${i+1}. ${c.displayName} (ending ${c.phoneNumber.takeLast(4)})" }
        return LocalRouteResult("Which contact? "+entries.joinToString("; ")+". Say the number or exact name.",
            choice.action.tool,status="pending_confirmation")
    }
    private fun contactActionAllowed(tool: String): Boolean =
        if (tool in DirectDeviceCommand.explicitCommunicationTools) executor.explicitCommunicationAllowed()
        else executor.foregroundActionAllowed()

    private suspend fun routeContact(action: DirectDeviceCommand.Action, recipient: com.example.control.ContactMatch, allowed: () -> Boolean, ambiguousLabel: Boolean = false): LocalRouteResult {
        if (!allowed() || !contactActionAllowed(action.tool)) return LocalRouteResult("Open JARVIS for this command.",action.tool,status="blocked")
        val verifiedLabel = if (ambiguousLabel) recipient.phoneNumber else recipient.displayName
        if (action.tool=="whatsapp_draft") {
            val draft = action.argument as DirectDeviceCommand.Draft
            // The current, locally parsed request plus a resolved recipient authorizes
            // only its exact draft. A non-send request never presses Send.
            val out = executor.executeExplicitTool("whatsapp_draft", JSONObject()
                .put("target", recipient.phoneNumber).put("recipient_label", verifiedLabel)
                .put("message", draft.message), allowed, approvedDraft = true,
                draftOnly = draft.typingOnly || !draft.explicitSend)
            return LocalRouteResult(out.responseJson.optString("result"), "whatsapp_draft",
                verified = out.responseJson.optBoolean("verified"),
                status = out.responseJson.optString("status", "unverified"))
        }
        val args = arguments(action)
        when(action.tool) {
            "dial_contact" -> args.put("contact_or_number",recipient.phoneNumber)
            "send_sms" -> args.put("target",recipient.phoneNumber)
            "whatsapp_call" -> args.put("target",recipient.phoneNumber).put("recipient_label",verifiedLabel)
            "whatsapp_delete" -> args.put("target",recipient.phoneNumber).put("recipient_label",verifiedLabel)
        }
        val out = executor.executeExplicitTool(action.tool,args,allowed)
        return LocalRouteResult(out.responseJson.optString("result"),action.tool,
            verified=out.responseJson.optBoolean("verified"),status=out.responseJson.optString("status","unverified"))
    }

    internal companion object {
        // Receipts deliberately contain only tool identifiers and outcome states.
        // Never persist command text, contacts, messages or tool arguments here.
        internal data class StepReceipt(val tool: String, val status: String, val verified: Boolean)
        internal data class WorkflowReceipt(val planned: Int, val steps: List<StepReceipt>, val status: String)
        private val receiptLock = Any()
        private val receipts = ArrayDeque<WorkflowReceipt>()
        // Reject overlapping multi-step plans rather than queueing stale commands.
        private val sequenceLease = kotlinx.coroutines.sync.Mutex()
        internal fun workflowReport(history: List<WorkflowReceipt>, te: Boolean): String {
            val recent = history.takeLast(20)
            val latest = recent.lastOrNull()
            val verified = recent.count { it.status == "verified" && it.steps.size == it.planned && it.steps.all { step -> step.verified } }
            val prefix = if (te) "ఈ ప్రాసెస్‌లో వర్క్‌ఫ్లో రికార్డులు: ${recent.size}; నిర్ధారించినవి: $verified."
                else "Workflow records in this process: ${recent.size}; fully verified: $verified."
            if (latest == null) return prefix
            val steps = latest.steps.joinToString(", ") { step -> "${step.tool}: ${step.status}" }
            return prefix + if (te) " చివరి వర్క్‌ఫ్లో: ${latest.status}; ${latest.steps.size}/${latest.planned} చర్యల ఫలితాలు. $steps. పూర్తి చేసిన చర్యలు తిరిగి మార్చలేదు."
                else " Latest workflow: ${latest.status}; ${latest.steps.size}/${latest.planned} step outcomes. $steps. Completed actions were not rolled back."
        }
        internal fun recentWorkflowReceipts(): List<WorkflowReceipt> = synchronized(receiptLock) { receipts.toList() }
        internal fun recordWorkflowReceipt(receipt: WorkflowReceipt) {
            synchronized(receiptLock) {
                receipts.addLast(receipt.copy(steps = receipt.steps.toList()))
                while (receipts.size > 20) receipts.removeFirst()
            }
        }
        internal fun sequenceAuthorized(originalGeneration: Long, currentGeneration: Long, allowed: Boolean): Boolean =
            allowed && originalGeneration == currentGeneration

        fun arguments(action: DirectDeviceCommand.Action): JSONObject = JSONObject().apply {
            when (action.tool) {
                "toggle_flashlight", "set_auto_rotation", "set_adaptive_brightness" -> put("enabled", action.argument as Boolean)
                "get_display_status", "get_radio_status", "get_oem_restriction_status",
                "get_doze_status", "get_app_standby_status", "get_thermal_status", "get_network_metering_status",
                "get_notification_readiness", "get_usb_host_status", "screen_wake_on",
                "measure_network_latency", "inspect_multi_window", "rollback_last_setting", "request_bluetooth_enable" -> Unit
                "managed_device_action" -> put("operation", action.argument as String)
                "get_backend_status" -> put("kind", action.argument as String)
                "set_dnd_mode", "pinch_zoom_screen" -> put("enabled", action.argument as Boolean)
                "set_ringer_mode" -> put("mode", action.argument as String)
                "set_call_audio_route" -> put("route", action.argument as String)
                "skip_media_queue" -> put("index", action.argument as Int)
                "long_press_screen" -> (action.argument as? Pair<*, *>)?.let {
                    put("x_norm", it.first as Int); put("y_norm", it.second as Int)
                }
                "edit_focused_text" -> (action.argument as? Pair<*, *>)?.let {
                    put("operation", it.first as String); put("argument", it.second as String)
                }
                "workflow_control" -> put("command", action.argument as String)
                "social_feed_control" -> put("action", action.argument as String)
                "inspect_app_intents" -> put("app_name", action.argument as String)
                "verify_app_integrity" -> (action.argument as? Pair<*, *>)?.let {
                    put("app_name", it.first as String); put("sha256", it.second as String)
                }
                "get_sensor_sample" -> put("kind", action.argument as String)
                "set_screen_timeout", "seek_media" -> put("seconds", action.argument as Int)
                "vibrate_once" -> put("milliseconds", action.argument as Int)
                "set_fixed_rotation" -> put("orientation", action.argument as String)
                "set_media_volume", "set_brightness", "set_torch_strength", "set_ring_volume", "set_alarm_volume" -> put("percent", action.argument as Int)
                "adjust_media_volume", "adjust_brightness" -> put("direction", action.argument as String)
                "set_timer" -> put("seconds", action.argument as Int)
                "set_alarm" -> (action.argument as DirectDeviceCommand.Alarm).let {
                    put("hour_24", it.hour24); put("minute", it.minute)
                    if (it.tomorrow) put("tomorrow", true)
                }
                "send_sms" -> (action.argument as DirectDeviceCommand.Sms).let {
                    put("target", it.target); put("message", it.message)
                }
                "open_app", "open_app_info", "get_app_version", "get_app_package",
                "get_app_permissions", "get_app_install_details", "get_app_signing_certificate", "get_app_splits", "get_app_components" -> put("app_name", action.argument as String)
                "app_management" -> (action.argument as DirectDeviceCommand.AppManagement).let {
                    put("app_name", it.label); put("operation", it.operation)
                }
                "open_app_deep_link" -> (action.argument as DirectDeviceCommand.AppDeepLink).let {
                    put("app_name", it.label); put("url", it.url)
                }
                "open_app_instance" -> (action.argument as DirectDeviceCommand.AppInstance).let {
                    put("app_name",it.label); put("app_number",it.number)
                }
                "whatsapp_delete" -> (action.argument as DirectDeviceCommand.DeleteMessage).let {
                    put("target",it.target); put("everyone",it.everyone)
                }
                "open_system_settings" -> put("section", action.argument as String)
                "media_control", "navigate_device" -> put("action", action.argument as String)
                "scroll_screen" -> {
                    val raw = action.argument as String
                    val parts = raw.split(":", limit = 2)
                    put("direction", parts[0])
                    if (parts.size == 2) put("distance", parts[1])
                }
                "open_website" -> put("urls", org.json.JSONArray(action.argument as List<*>))
                "browser_search", "youtube_search", "youtube_play" -> put("query", action.argument as String)
                "dial_contact" -> put("contact_or_number", action.argument as String)
                "run_routine" -> put("routine_name", action.argument as String)
                "reply_notification" -> (action.argument as DirectDeviceCommand.NotificationReply).let {
                    put("sender_or_app", it.sender); put("reply_text", it.message)
                }
                "whatsapp_draft" -> (action.argument as DirectDeviceCommand.Draft).let {
                    put("target",it.target); put("message",it.message)
                }
                "whatsapp_call" -> (action.argument as DirectDeviceCommand.WhatsAppCall).let {
                    put("target",it.target); put("video",it.video)
                    it.appNumber?.let { number -> put("app_number", number) }
                }
                "youtube_accessibility_action", "youtube_like", "youtube_skip_ad",
                "youtube_subscribe", "youtube_open_channel", "youtube_fullscreen" -> {
                    val mapped = when (action.tool) {
                        "youtube_like" -> "like"
                        "youtube_skip_ad" -> "skip_ad"
                        "youtube_subscribe" -> "subscribe"
                        "youtube_open_channel" -> "open_channel"
                        "youtube_fullscreen" -> "fullscreen"
                        else -> action.argument as? String ?: ""
                    }
                    put("action", mapped)
                }
                "press_key" -> put("key", action.argument as String)
                "inspect_screen", "task_completed" -> Unit
                else -> Unit
            }
        }
    }

    /** Shared foreground explicit direct command path; no model output executes here. */
    /** Single claim path for foreground text, confirmed voice and local follow-ups. */
    internal suspend fun executeUnified(rawPrompt: String, allowed: () -> Boolean): LocalRouteResult? {
        // Preserve the existing contact selection lifecycle, including cancellation.
        if (handlesFollowUp(rawPrompt)) return executeExplicit(rawPrompt, allowed)
        var localResult: LocalRouteResult? = null
        return when (val result = com.example.control.DeviceControlEngine.tryExecute(rawPrompt, allowed) { command, permitted ->
            executeExplicit(command, permitted)?.also { localResult = it }?.let { hit ->
                com.example.control.DeviceControlEngine.ControlResult.Handled(
                    hit.replyText, hit.executedTool.ifBlank { "device_control" }, hit.verified && hit.status == "verified",
                    status = hit.status
                )
            }
        }) {
            is com.example.control.DeviceControlEngine.ControlResult.Handled ->
                localResult ?: LocalRouteResult(result.reply, result.tool, verified = result.verified, status = result.status)
            com.example.control.DeviceControlEngine.ControlResult.PassThrough -> executeExplicit(rawPrompt, allowed)
        }
    }

    suspend fun executeExplicit(rawPrompt: String, allowed: () -> Boolean = { true }): LocalRouteResult? {
        val contact = pendingContact.getAndSet(null)
        if (contact != null && android.os.SystemClock.elapsedRealtime() < contact.expiresAt && allowed()) {
            if (DirectDeviceCommand.confirmation(rawPrompt) == false)
                return LocalRouteResult("Contact selection cancelled.",contact.action.tool,status="cancelled")
            val recipient = selectContact(rawPrompt,contact.choices)
            if (recipient != null) return routeContact(contact.action,recipient,allowed,
                ambiguousLabel=contact.choices.count { it.displayName.equals(recipient.displayName,true) } > 1)
            val choiceText = normalizeChoice(rawPrompt)
            if (
                isContactChoiceReply(rawPrompt) ||
                choiceText.startsWith("option ") || choiceText.startsWith("number ") ||
                contact.choices.any { it.displayName.equals(choiceText,true) }) {
                if (pendingContact.compareAndSet(null, contact)) return choicePrompt(contact)
                return LocalRouteResult("Contact selection changed. Repeat the intended command.", contact.action.tool, status = "cancelled")
            }
        }
        val plan = DirectDeviceCommand.parsePlan(rawPrompt) ?: return null
        val messages = mutableListOf<String>()
        val executed = mutableListOf<String>()
        var verifiedCount = 0
        var status = "blocked"
        val sequence = plan.size > 1
        val generation = AgentHudBus.currentAbortGeneration()
        val evidence = mutableListOf<StepReceipt>()
        if (sequence) executor.workflowPreconditionFailure()?.let {
            return LocalRouteResult(it, "device_control", status = "blocked")
        }
        if (sequence && !sequenceLease.tryLock())
            return LocalRouteResult("Another multi-step workflow is active; repeat after it finishes.", "device_control", status = "blocked")
        val workflow = AutomationWorkflowCompiler
        if (sequence && !workflow.beginRoutine("Manual command sequence", plan.size)) {
            sequenceLease.unlock()
            return LocalRouteResult("Another workflow is active.", "device_control", status = "blocked")
        }
        if (sequence) workflow.persistProgress(executor.webSearchContext)
        val stepAllowed: () -> Boolean = {
            allowed() && (!sequence || (!workflow.routineTakenOver() &&
                sequenceAuthorized(generation, AgentHudBus.currentAbortGeneration(), true)))
        }
        try {
        for ((index, action) in plan.withIndex()) {
            coroutineContext.ensureActive()
            while (sequence && workflow.routinePaused() && stepAllowed()) kotlinx.coroutines.delay(150L)
            if (!stepAllowed()) {
                status = if (sequence && (workflow.routineTakenOver() || generation != AgentHudBus.currentAbortGeneration())) "cancelled" else "blocked"
                messages.add(if (status == "cancelled") "Remaining actions cancelled by owner; completed actions were not undone."
                    else "Device action no longer authorized.")
                break
            }
            if (action.tool in setOf("dial_contact","send_sms","whatsapp_call","whatsapp_draft","whatsapp_delete")) {
                val target = when(action.tool) {
                    "dial_contact" -> action.argument as String
                    "send_sms" -> (action.argument as DirectDeviceCommand.Sms).target
                    "whatsapp_call" -> (action.argument as DirectDeviceCommand.WhatsAppCall).target
                    "whatsapp_draft" -> (action.argument as DirectDeviceCommand.Draft).target
                    else -> (action.argument as DirectDeviceCommand.DeleteMessage).target
                }
                if (target.isNotBlank()) {
                    if (!contactActionAllowed(action.tool)) return LocalRouteResult("Unlock JARVIS for this command.",action.tool,status="blocked")
                    if (!executor.phoneControl.ensureRecipientPermission(target))
                        return LocalRouteResult("Contacts permission not granted or request cancelled.",action.tool,status="blocked")
                    if (!allowed() || !contactActionAllowed(action.tool))
                        return LocalRouteResult("Command authorization expired.",action.tool,status="blocked")
                    val candidates = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        executor.phoneControl.explicitRecipientChoices(target)
                    }
                    if (!allowed() || !contactActionAllowed(action.tool)) return LocalRouteResult("Command authorization expired.",action.tool,status="blocked")
                    if (candidates.isEmpty()) return LocalRouteResult("I couldn't find a phone number for $target.",action.tool,status="failed")
                    if (candidates.size == 1) {
                        val exactRequired = action.tool in setOf("dial_contact", "send_sms", "whatsapp_call") ||
                            (action.tool == "whatsapp_draft" && (action.argument as DirectDeviceCommand.Draft).explicitSend)
                        val exact = !exactRequired || kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            executor.phoneControl.resolveExplicitRecipient(target)?.phoneNumber == candidates.single().phoneNumber
                        }
                        if (exact) return routeContact(action, candidates.single(), allowed)
                        // A single fuzzy contact match is not sufficient for automatic sending.
                    }
                    val choice = ContactChoice(action,candidates.take(3),android.os.SystemClock.elapsedRealtime()+30_000L)
                    pendingContact.set(choice)
                    return choicePrompt(choice)
                }
            }
            if (sequence) {
                val failure = executor.workflowPreconditionFailure()
                if (failure != null) {
                    status = "blocked"
                    messages.add(failure)
                    break
                }
            }
            val args = arguments(action)
            val out = executor.executeExplicitTool(action.tool, args, stepAllowed)
            status = out.responseJson.optString("status", "unverified")
            executed.add(action.tool)
            val reply = out.responseJson.optString("result")
            val verified = out.responseJson.optBoolean("verified")
            if (sequence) {
                evidence.add(StepReceipt(action.tool, status, verified))
                workflow.recordRoutineStep(index + 1, verified)
                workflow.persistProgress(executor.webSearchContext)
            }
            val telugu = com.example.voice.VoiceSpeechPolicy.recognizedLocale(rawPrompt) == "te-IN"
            messages.add(if (verified && telugu && action.tool == "toggle_flashlight") {
                if (action.argument == true) "Boss, టార్చ్ ఆన్ అయింది." else "Boss, టార్చ్ ఆఫ్ అయింది."
            } else if (verified && telugu && action.tool == "open_app") {
                "Boss, ${action.argument} ఓపెన్ చేశాను."
            } else reply)
            if (!out.responseJson.optBoolean("verified")) {
                if (status in setOf("failed","blocked")) {
                    com.example.security.CrashRecoveryHandler.recordProviderFailure(
                        "native-device", "Device command", "${action.tool}: $status")
                }
                if (plan.size > 1) messages.add("Remaining actions stopped; previous outcome not verified.")
                break
            }
            verifiedCount++
            if (sequence && index < plan.lastIndex) {
                val pacing = executor.workflowStepDelayMs()
                if (pacing > 0L) kotlinx.coroutines.delay(pacing)
            }
        }
        } catch (e: CancellationException) {
            status = "cancelled"
            throw e
        } catch (e: Exception) {
            status = "failed"
            throw e
        } finally {
            if (sequence) {
                try {
                    recordWorkflowReceipt(WorkflowReceipt(plan.size, evidence.toList(),
                        if (verifiedCount == plan.size) "verified" else status))
                } finally {
                    try { workflow.finishRoutine(verifiedCount == plan.size, executor.webSearchContext) }
                    finally { sequenceLease.unlock() }
                }
            }
        }
        return LocalRouteResult(messages.joinToString(" "), executed.firstOrNull().orEmpty(), executed.toList(), verifiedCount == plan.size, if (verifiedCount == plan.size) "verified" else status)
    }
}
