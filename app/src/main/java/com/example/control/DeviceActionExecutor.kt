package com.example.control

import android.content.Context
import com.example.ai.AgentExecutionPolicy
import com.example.data.AppDatabase
import com.example.data.OmegaPreferences
import com.example.data.VoiceRoutine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.coroutineContext

data class ToolExecutionOutput(
    val responseJson: JSONObject,
    val capturedImageBase64: String? = null
)

class DeviceActionExecutor(
    context: Context,
    private val database: AppDatabase,
    private val preferences: OmegaPreferences
) {
    private val appContext = context.applicationContext
    internal val webSearchContext: Context get() = appContext
    val phoneControl = PhoneControlManager(appContext)

    fun getBatteryPercent(): Int = phoneControl.getBatteryPercent()
    fun getDeviceContextLine(): String = com.example.ai.DeviceContextProvider.capture(appContext).toPromptLine()

    private fun deviceUnlocked(): Boolean = runCatching {
        appContext.getSystemService(android.app.KeyguardManager::class.java)?.isDeviceLocked == false
    }.getOrDefault(false)

    internal fun foregroundActionAllowed(): Boolean = AgentHudBus.isAppInForeground.value && deviceUnlocked()

    private fun blocked(message: String): ToolExecutionOutput = ToolExecutionOutput(
        JSONObject().put("result", message).put("verified", false).put("status", "blocked")
    )

    /** Model output is an untrusted proposal, never an authorization token. */
    internal suspend fun executeAuthorizedModelTool(
        userRequest: String,
        name: String,
        args: JSONObject,
        webSearchRunner: suspend (String) -> String
    ): ToolExecutionOutput {
        if (!AgentExecutionPolicy.modelProposalAllowed(userRequest, name) || !foregroundActionAllowed())
            return blocked("Action blocked: no eligible unlocked foreground request.")
        if (name == "live_web_search" && !preferences.settings.value.webSearchGrounding)
            return blocked("Web search is disabled.")
        val explicit = com.example.ai.DirectDeviceCommand.parsePlan(userRequest)?.singleOrNull()
        if (explicit != null && explicit.tool == name && name in com.example.ai.DirectDeviceCommand.ordinaryTools) {
            val expected = com.example.ai.LocalCommandRouter.arguments(explicit)
            if (expected.length() == args.length() && expected.keys().asSequence().all { key ->
                    expected.opt(key)?.toString() == args.opt(key)?.toString() && expected.has(key) && args.has(key)
                }) return executeExplicitTool(name, expected, ::foregroundActionAllowed)
        }
        val chain = if (name == "execute_approved_chain") {
            AgentExecutionPolicy.parseApprovedChain(args.optString("steps_json"))
                ?: return blocked("Invalid or unsupported chain. No actions dispatched.")
        } else null
        val routine = if (name == "run_routine") {
            withContext(Dispatchers.IO) { database.findRoutineByNameOrTrigger(args.optString("routine_name")) }
                ?: return blocked("Routine missing or ambiguous.")
        } else null
        val proposedArguments = if (routine != null) args.toString() + "\nStored steps: " + routine.stepsJson else args.toString()
        if (!com.example.MainActivity.confirmModelAction(name, proposedArguments, userRequest))
            return blocked("Action not approved by user.")
        coroutineContext.ensureActive()
        if (!foregroundActionAllowed() ||
            (name == "live_web_search" && !preferences.settings.value.webSearchGrounding))
            return blocked("Action authorization expired or settings changed.")
        val biometricRequired = name != "live_web_search" && name != "run_routine" &&
            preferences.settings.value.biometricSafetyLock
        if (biometricRequired && !com.example.MainActivity.confirmDeviceActionBiometric(name))
            return blocked("Action cancelled: biometric approval unavailable.")
        coroutineContext.ensureActive()
        if (!foregroundActionAllowed() ||
            (name != "live_web_search" && name != "run_routine" &&
                preferences.settings.value.biometricSafetyLock && !biometricRequired))
            return blocked("Action authorization expired or settings changed.")
        if (chain != null) return executeApprovedChain(chain, biometricRequired)
        if (routine != null) {
            val expiry = if (preferences.settings.value.biometricSafetyLock) {
                if (!com.example.MainActivity.confirmRoutineBiometric(routine.name))
                    return blocked("Routine cancelled: biometric approval unavailable.")
                android.os.SystemClock.elapsedRealtime() + 30_000L
            } else 0L
            val message = executeRoutineByName(routine.name, approvedRoutine = routine, biometricExpiresAt = expiry)
            val verified = message.startsWith("Automation '${routine.name}' completed:")
            return ToolExecutionOutput(JSONObject().put("result", message).put("verified", verified)
                .put("status", if (verified) "verified" else "unverified"))
        }
        return executeToolInternal(name, args, webSearchRunner = webSearchRunner, forceConfirmation = true)
    }

    private suspend fun executeApprovedChain(steps: List<AgentExecutionPolicy.ChainStep>, biometricApproved: Boolean): ToolExecutionOutput {
        val svc = PanduAccessibilityService.instance ?: return blocked("Enable Accessibility before approving an app chain.")
        if (!foregroundActionAllowed() || (preferences.settings.value.biometricSafetyLock && !biometricApproved))
            return blocked("Chain authorization unavailable.")
        val installed = withContext(Dispatchers.Main) { phoneControl.getInstalledLauncherApps().map { it.packageId }.toSet() }
        if (steps.any { it.tool == "open_app" && it.args.optString("app_name") !in installed })
            return blocked("An approved app is not installed.")
        val deadline = android.os.SystemClock.elapsedRealtime() + 20_000L
        var activePackage = ""
        var completed = 0
        fun active(): Boolean = deviceUnlocked() && (!preferences.settings.value.biometricSafetyLock || biometricApproved) &&
            android.os.SystemClock.elapsedRealtime() < deadline && PanduAccessibilityService.instance === svc &&
            runCatching { appContext.getSystemService(android.os.PowerManager::class.java)?.isInteractive == true }.getOrDefault(false)
        for (step in steps) {
            coroutineContext.ensureActive()
            if (!active() || (activePackage.isNotBlank() && !svc.foregroundPackageMatches(activePackage)))
                return blocked("Chain paused at step ${completed + 1}; app changed, device locked, or approval expired. $completed steps verified.")
            if (!active()) return blocked("Chain authorization expired. $completed steps verified.")
            val out = executeToolInternal(step.tool, step.args, forceConfirmation = true)
            if (!out.responseJson.optBoolean("verified"))
                return ToolExecutionOutput(JSONObject().put("result",
                    "Chain paused at step ${completed + 1}: ${out.responseJson.optString("result")}. $completed prior steps verified.")
                    .put("verified", false).put("status", "unverified"))
            if (step.tool == "open_app") {
                activePackage = step.args.optString("app_name")
                if (!svc.foregroundPackageMatches(activePackage))
                    return blocked("Chain paused: expected app not active.")
            }
            completed++
        }
        return ToolExecutionOutput(JSONObject().put("result", "Approved chain completed: $completed verified steps.")
            .put("verified", true).put("status", "verified"))
    }

    /** Local parsed command: preserve background hardware access only when biometric lock is off. */
    internal suspend fun executeExplicitTool(name: String, args: JSONObject, allowed: () -> Boolean, approvedDraft: Boolean = false): ToolExecutionOutput {
        if (!allowed() || !deviceUnlocked()) return blocked("Device action no longer authorized.")
        // Explicit, local, low-risk user commands already carry the user's intent.
        val directHardware = name in com.example.ai.DirectDeviceCommand.ordinaryTools
        if (name !in com.example.ai.DirectDeviceCommand.ordinaryTools &&
            name !in com.example.ai.DirectDeviceCommand.sensitiveTools)
            return blocked("Unsupported direct command.")
        if (name == "whatsapp_draft" && !approvedDraft) return blocked("WhatsApp draft requires spoken confirmation.")
        if (name in com.example.ai.DirectDeviceCommand.sensitiveTools && !foregroundActionAllowed())
            return blocked("Unlock and open JARVIS for this action.")
        val needsBiometric = !directHardware && preferences.settings.value.biometricSafetyLock
        if (needsBiometric && (!foregroundActionAllowed() ||
                !com.example.MainActivity.confirmDeviceActionBiometric(name)))
            return blocked("Unlock and open JARVIS for biometric approval.")
        coroutineContext.ensureActive()
        if (!allowed() || !deviceUnlocked() || (!directHardware && !foregroundActionAllowed()) ||
            (!directHardware && preferences.settings.value.biometricSafetyLock && !needsBiometric))
            return blocked("Device action authorization expired.")
        // ELITE CAM-style exact local call commands are already explicit requests.
        // The separate model/routine path still requires authorization.
        return executeToolInternal(name, args, explicitCall = name in setOf("dial_contact","whatsapp_call"),
            confirmedWhatsAppDraft = approvedDraft)
    }

    suspend fun executeTool(
        name: String,
        args: JSONObject,
        webSearchRunner: suspend (String) -> String = { "Web search unavailable." },
        onActionLog: (String) -> Unit = {}
    ): ToolExecutionOutput = executeToolInternal(name, args, webSearchRunner, onActionLog)

    private suspend fun executeToolInternal(
        name: String,
        args: JSONObject,
        webSearchRunner: suspend (String) -> String = { "Web search unavailable." },
        onActionLog: (String) -> Unit = {},
        forceConfirmation: Boolean = false,
        explicitCall: Boolean = false,
        confirmedWhatsAppDraft: Boolean = false
    ): ToolExecutionOutput {
        coroutineContext.ensureActive()
        if (name != "live_web_search" && !deviceUnlocked())
            return blocked("Device locked; action blocked.")
        val statusLabel = when (name) {
            "live_web_search" -> "Searching: ${args.optString("query")}"
            "open_app" -> "Opening ${args.optString("app_name")}"
            "tap_ui_text" -> "Tapping ${args.optString("target_text")}"
            "tap_screen_coordinates" -> "Visual Tap (${args.optInt("x_norm")},${args.optInt("y_norm")})"
            "type_screen_text" -> "Typing text..."
            "scroll_screen" -> "Scrolling ${args.optString("direction")}"
            "navigate_device" -> "Navigating ${args.optString("action")}"
            "capture_screen_vision" -> "Capturing Vision..."
            "toggle_flashlight" -> "Flashlight"
            "set_media_volume" -> "Volume ${args.optInt("percent")}%"
            "adjust_media_volume" -> "Volume ${args.optString("direction")}"
            "set_alarm" -> "Setting alarm"
            "set_timer" -> "Starting timer"
            "lookup_contact" -> "Searching contacts"
            "dial_contact", "make_phone_call" -> "Preparing call"
            "read_calendar" -> "Checking calendar"
            "create_calendar_event" -> "Adding event"
            "open_system_settings" -> "Opening settings"
            "read_notifications" -> "Checking notifications"
            "reply_notification" -> "Preparing message reply"
            "get_battery_status" -> "Battery status"
            "run_routine" -> "Scheduled Automation: ${args.optString("routine_name")}"
            else -> "Running $name"
        }

        AgentHudBus.updateState(AgentHudState.Active(statusLabel, isThinking = true, audioAmplitude = 0.55f))
        onActionLog(statusLabel)

        val startedNs = System.nanoTime()
        coroutineContext.ensureActive()
        var screenshotBase64: String? = null
        val confirmSensitive = forceConfirmation || preferences.settings.value.confirmSensitiveActions
        val message = try {
            when (name) {
                "live_web_search" -> webSearchRunner(args.optString("query"))
                "open_app" -> phoneControl.openAppVerified(args.optString("app_name"))
                "open_app_instance" -> phoneControl.openAppInstance(args.optString("app_name"),args.optInt("app_number",0))
                "youtube_subscribe" -> PanduAccessibilityService.instance?.youtubeSubscribe()
                    ?: "Accessibility Automation Service is OFF."
                "youtube_first_result" -> PanduAccessibilityService.instance?.youtubeFirstResult()
                    ?: "Accessibility Automation Service is OFF."
                "whatsapp_delete" -> phoneControl.openWhatsAppDelete(args.optString("target"),args.optString("recipient_label"),args.optBoolean("everyone"))
                "toggle_flashlight" -> (args.opt("enabled") as? Boolean)?.let { phoneControl.setFlashlightVerified(it) }
                    ?: "Invalid flashlight argument."
                "set_media_volume" -> args.optInt("percent", -1).takeIf { it in 0..100 }?.let { phoneControl.setMediaVolume(it) }
                    ?: "Invalid volume argument."
                "adjust_media_volume" -> phoneControl.adjustMediaVolume(args.optString("direction"))
                "set_brightness" -> phoneControl.setBrightness(args.optInt("percent",-1))
                "adjust_brightness" -> phoneControl.adjustBrightness(args.optString("direction"))
                "media_control" -> phoneControl.mediaCommand(args.optString("action"))
                "open_website" -> phoneControl.openWebsites(args.optJSONArray("urls"))
                "browser_search" -> phoneControl.openBrowserSearch(args.optString("query"))
                "youtube_search" -> phoneControl.openYouTubeSearch(args.optString("query"))
                "youtube_play" -> phoneControl.openYouTubePlay(args.optString("query"))
                "youtube_fullscreen" -> PanduAccessibilityService.instance?.youtubeFullscreen()
                    ?: "Accessibility is required to control YouTube fullscreen."
                "go_background" -> phoneControl.goBackground()
                "whatsapp_draft" -> if (confirmedWhatsAppDraft)
                    phoneControl.openWhatsAppDraft(args.optString("target"),args.optString("message"),args.optString("recipient_label"))
                    else "WhatsApp draft requires spoken confirmation."
                "whatsapp_call" -> phoneControl.openWhatsAppCall(args.optString("target"),args.optBoolean("video"),allowDirect=explicitCall,recipientLabel=args.optString("recipient_label"))
                "dial_contact", "make_phone_call" -> {
                    val target = args.optString("contact_or_number").ifBlank { args.optString("phone_number") }
                    if (confirmSensitive && !explicitCall) phoneControl.dialForConfirmation(target)
                    else phoneControl.callContactOrNumber(target)
                }
                "get_battery_status" -> phoneControl.getBatterySummary()
                "set_alarm" -> phoneControl.setAlarm(args.optInt("hour_24", 7), args.optInt("minute", 0), args.optString("label"))
                "set_timer" -> phoneControl.setTimer(args.optInt("seconds", 60), args.optString("label"))
                "lookup_contact" -> phoneControl.lookupContact(args.optString("name"))
                "read_calendar" -> phoneControl.readUpcomingCalendarEvents(args.optInt("days", 2))
                "create_calendar_event" -> phoneControl.createCalendarEvent(args.optString("title"), args.optString("description"))
                "open_system_settings" -> phoneControl.openSystemSetting(args.optString("section", "general"))
                "read_notifications" -> NotificationInbox.formatForAgent(args.optInt("limit", 6))
                "reply_notification" -> {
                    val sender = args.optString("sender_or_app")
                    val text = args.optString("reply_text")
                    if (confirmSensitive) {
                        NotificationInbox.queueReplyForConfirmation(sender, text)
                    } else {
                        NotificationInbox.sendDirectReply(appContext, sender, text)
                    }
                }
                "run_routine" -> executeRoutineByName(args.optString("routine_name"), onActionLog)
                "tap_ui_text" -> PanduAccessibilityService.instance?.clickNodeByText(args.optString("target_text"))
                    ?: "Accessibility Automation Service is OFF. Enable it in Control > Accessibility."
                "tap_screen_coordinates" -> PanduAccessibilityService.instance?.tapNormalizedCoordinates(
                    args.optInt("x_norm", 500), args.optInt("y_norm", 500), args.optString("label", "Visual Tap")
                ) ?: "Accessibility Automation Service is OFF."
                "type_screen_text" -> {
                    val svc = PanduAccessibilityService.instance
                    val label = args.optString("target_label")
                    if (svc == null) "Accessibility Automation Service is OFF."
                    else if (label.isNotBlank()) svc.typeTextIntoLabeledField(label, args.optString("target_package"), args.optString("text"))
                    else svc.typeTextIntoFocusedField(args.optString("text"))
                }
                "scroll_screen" -> PanduAccessibilityService.instance?.scrollScreen(args.optString("direction", "down"))
                    ?: "Accessibility Automation Service is OFF."
                "navigate_device" -> PanduAccessibilityService.instance?.performDeviceNavigation(args.optString("action", "back"))
                    ?: "Accessibility Automation Service is OFF."
                "capture_screen_vision" -> {
                    val svc = PanduAccessibilityService.instance
                    if (svc == null) {
                        "Accessibility Automation Service is OFF."
                    } else {
                        val b64 = svc.captureScreenBase64Jpeg()
                        if (b64 != null) {
                            screenshotBase64 = b64
                            "Live screen screenshot captured for visual inspection."
                        } else {
                            "Screenshot capture requires Android 11+."
                        }
                    }
                }
                else -> "Unknown tool: $name"
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            "Action $name failed: ${e.message ?: "unknown error"}"
        }

        coroutineContext.ensureActive()
        val elapsedMs = ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(1L)
        val outcome = AgentExecutionPolicy.resultStatus(name, message)
        val verifiedOk = outcome == "verified"
        if (verifiedOk) {
            com.example.ai.MasterIntelligenceCore.recordSuccess(
                com.example.ai.EngineId.MOBILE_CONTROL,
                elapsedMs,
                "$name verified (${elapsedMs}ms)"
            )
        } else if (outcome == "failed") {
            com.example.ai.MasterIntelligenceCore.recordFailure(
                com.example.ai.EngineId.MOBILE_CONTROL,
                "$name: $message",
                elapsedMs
            )
        }
        return ToolExecutionOutput(JSONObject().put("result", message).put("verified", verifiedOk).put("status", outcome), screenshotBase64)
    }

    suspend fun executeRoutineByName(
        query: String,
        onActionLog: (String) -> Unit = {},
        approvedRoutine: VoiceRoutine? = null,
        biometricExpiresAt: Long = 0L
    ): String {
        if (!foregroundActionAllowed()) return "Routine blocked: unlock and open JARVIS."
        val routine = withContext(Dispatchers.IO) { database.findRoutineByNameOrTrigger(query) }
            ?: return "No unique scheduled automation found matching '$query'."
        if (approvedRoutine != null && approvedRoutine != routine) return "Routine changed; approve again."
        fun authorized(): Boolean = foregroundActionAllowed() &&
            (!preferences.settings.value.biometricSafetyLock ||
                (approvedRoutine == routine && android.os.SystemClock.elapsedRealtime() < biometricExpiresAt))
        if (!authorized()) return "Routine blocked: biometric approval required."
        val steps = runCatching { JSONArray(routine.stepsJson) }.getOrNull() ?: return "Invalid automation steps."
        if (!AgentExecutionPolicy.routineAllowed(steps.length())) return "Invalid step count; no actions dispatched."
        val validated = (0 until steps.length()).map { i ->
            val step = steps.optJSONObject(i) ?: return "Invalid automation step."
            val tool = step.optString("tool")
            if (!AgentExecutionPolicy.validRoutineTool(tool)) return "Invalid nested tool."
            val args = step.optJSONObject("args") ?: return "Invalid arguments."
            tool to args
        }
        val results = mutableListOf<String>()
        for ((tool, args) in validated) {
            coroutineContext.ensureActive()
            if (!authorized()) return "Routine paused: authorization expired."
            val unchanged = withContext(Dispatchers.IO) { database.findRoutineByNameOrTrigger(query) == routine }
            if (!unchanged || !authorized()) return "Routine changed or authorization expired; approve again."
            if (tool.isNotBlank() && tool != "run_routine") {
                val out = executeToolInternal(tool, args, onActionLog = onActionLog, forceConfirmation = true)
                results.add(out.responseJson.optString("result"))
                if (!AgentExecutionPolicy.routineMayContinue(out.responseJson.optString("status"))) {
                    return "Automation paused at an unsuccessful or unconfirmed step: " + results.joinToString(" | ")
                }
                delay(320)
            }
        }
        return "Automation '${routine.name}' completed: ${results.joinToString(" | ")}"
    }
}
