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

    internal fun foregroundActionAllowed(): Boolean = deviceUnlocked()

    // Wait only for an already owner-enabled service to reconnect; never enable it
    // programmatically and never replay a dispatched action.
    private suspend fun awaitAccessibilityForCommand(allowed: () -> Boolean): Boolean {
        if (!allowed() || !deviceUnlocked()) return false
        if (PanduAccessibilityService.instance != null) return true
        val enabled = runCatching {
            val component = android.content.ComponentName(appContext, PanduAccessibilityService::class.java)
            android.provider.Settings.Secure.getString(appContext.contentResolver,
                android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
                .split(':').any { android.content.ComponentName.unflattenFromString(it) == component }
        }.getOrDefault(false)
        if (!enabled) return false
        repeat(6) {
            delay(100L)
            if (!allowed() || !deviceUnlocked()) return false
            if (PanduAccessibilityService.instance != null) return true
        }
        return false
    }

    internal fun workflowPreconditionFailure(
        condition: com.example.ai.AutomationWorkflowCompiler.Precondition = com.example.ai.AutomationWorkflowCompiler.Precondition()
    ): String? {
        val snapshot = SystemBackendGateway.observeLiveSystemState(appContext)
        return com.example.ai.AutomationWorkflowCompiler.evaluatePreconditions(
            condition, snapshot.batteryPercent, snapshot.networkValidated, deviceUnlocked())
    }

    internal fun workflowStepDelayMs(): Long {
        val snapshot = SystemBackendGateway.observeLiveSystemState(appContext)
        val lowMemory = runCatching {
            val manager = appContext.getSystemService(android.app.ActivityManager::class.java)
            val info = android.app.ActivityManager.MemoryInfo()
            manager?.getMemoryInfo(info)
            manager != null && info.lowMemory
        }.getOrDefault(false)
        return com.example.ai.AutomationWorkflowCompiler.interStepDelayMs(
            snapshot.thermalStatus, lowMemory, snapshot.powerSaveMode)
    }

    private fun permissionFailureHint(tool: String, message: String, verified: Boolean): String? {
        if (verified) return null
        return runCatching {
            val nm = appContext.getSystemService(android.app.NotificationManager::class.java)
            com.example.ai.AutomationWorkflowCompiler.permissionFailureHint(
                tool, message, verified, PanduAccessibilityService.isConnected.value,
                android.provider.Settings.System.canWrite(appContext),
                NotificationInbox.listenerConnected, nm?.isNotificationPolicyAccessGranted == true)
        }.getOrNull()
    }

    // Only explicit locally parsed communication may use this narrower gate.
    internal fun explicitCommunicationAllowed(): Boolean = deviceUnlocked()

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
        // Original ELITE CAM names are accepted on the same guarded model path.
        val (toolName, toolArgs) = com.example.ai.EliteCamTools.normalize(name, args)
        // Public retrieval is not a phone mutation. An explicit lookup authorizes
        // the user's own public query, not arbitrary strings generated by the model.
        if (toolName == "live_web_search") {
            if (!preferences.settings.value.webSearchGrounding)
                return blocked("Web search is turned off in Settings.")
            val query = com.example.ai.SmartAiTaskRouter.explicitPublicSearchQuery(userRequest)
            if (query != null) {
                coroutineContext.ensureActive()
                return executeToolInternal(toolName, JSONObject().put("query", query), webSearchRunner = webSearchRunner)
            }
        }
        if (!AgentExecutionPolicy.modelProposalAllowed(userRequest, name) || !foregroundActionAllowed())
            return blocked("Action blocked: no eligible unlocked foreground request.")
        val explicit = com.example.ai.DirectDeviceCommand.parsePlan(userRequest)?.singleOrNull()
        if (explicit != null && explicit.tool in com.example.ai.DirectDeviceCommand.ordinaryTools) {
            val expected = com.example.ai.LocalCommandRouter.arguments(explicit)
            val equivalent = when (toolName) {
                "set_volume_action" -> when (toolArgs.optString("action").lowercase(java.util.Locale.ROOT)) {
                    "set" -> explicit.tool == "set_media_volume" && explicit.argument == toolArgs.optInt("percentage", -1)
                    "increase" -> explicit.tool == "adjust_media_volume" && explicit.argument == "up"
                    "decrease" -> explicit.tool == "adjust_media_volume" && explicit.argument == "down"
                    else -> false
                }
                "set_brightness_action" -> when (toolArgs.optString("action").lowercase(java.util.Locale.ROOT)) {
                    "set" -> explicit.tool == "set_brightness" && explicit.argument == toolArgs.optInt("percentage", -1)
                    "increase" -> explicit.tool == "adjust_brightness" && explicit.argument == "up"
                    "decrease" -> explicit.tool == "adjust_brightness" && explicit.argument == "down"
                    else -> false
                }
                "press_key" -> explicit.tool == "navigate_device" && explicit.argument == toolArgs.optString("key")
                else -> explicit.tool == toolName && expected.length() == toolArgs.length() &&
                    expected.keys().asSequence().all { key ->
                        expected.opt(key)?.toString() == toolArgs.opt(key)?.toString() && expected.has(key) && toolArgs.has(key)
                    }
            }
            if (equivalent) return executeExplicitTool(explicit.tool, expected, ::foregroundActionAllowed)
            // Do not ask the owner to approve a mismatching model proposal for an
            // ordinary command. The local route is the sole source of exact intent.
            return blocked("Requested command and proposed action differ. Repeat the exact command.")
        }
        if (toolName in com.example.ai.DirectDeviceCommand.liveHardwareTools ||
            toolName in setOf("open_app", "open_system_settings", "open_app_instance",
                "media_control", "set_volume_action", "set_brightness_action")) {
            return blocked("Repeat the requested phone action with its exact target.")
        }
        val chain = if (name == "execute_approved_chain") {
            AgentExecutionPolicy.parseApprovedChain(args.optString("steps_json"))
                ?: return blocked("Invalid or unsupported chain. No actions dispatched.")
        } else null
        val routine = if (name == "run_routine") {
            withContext(Dispatchers.IO) { database.findRoutineByNameOrTrigger(args.optString("routine_name")) }
                ?: return blocked("Routine missing or ambiguous.")
        } else null
        if (routine != null) {
            // A stored routine can run directly only when the current user command names it.
            if (!AgentExecutionPolicy.exactSavedRoutineRequest(userRequest, routine.name, routine.triggerPhrase))
                return blocked("Say the exact saved routine name or trigger.")
            return executeNamedRoutine(routine, ::foregroundActionAllowed)
        }
        if (toolName == "task_completed") return blocked("Completion marker requires verified execution.")
        val directRegularTools = setOf(
            "toggle_flashlight", "set_flashlight", "open_app", "open_app_instance",
            "scroll_screen", "navigate_device", "set_media_volume", "adjust_media_volume",
            "set_brightness", "get_battery_status", "go_to_background"
        )
        val proposedArguments = args.toString()
        if (toolName !in directRegularTools && !com.example.MainActivity.confirmModelAction(name, proposedArguments, userRequest))
            return blocked("Action not approved by user.")
        coroutineContext.ensureActive()
        if (!foregroundActionAllowed() ||
            (toolName == "live_web_search" && !preferences.settings.value.webSearchGrounding))
            return blocked("Action authorization expired or settings changed.")
        val biometricRequired = toolName != "live_web_search" && toolName != "run_routine" &&
            preferences.settings.value.biometricSafetyLock
        if (biometricRequired && !com.example.MainActivity.confirmDeviceActionBiometric(toolName))
            return blocked("Action cancelled: biometric approval unavailable.")
        coroutineContext.ensureActive()
        if (!foregroundActionAllowed() ||
            (toolName != "live_web_search" && toolName != "run_routine" &&
                preferences.settings.value.biometricSafetyLock && !biometricRequired))
            return blocked("Action authorization expired or settings changed.")
        if (chain != null) return executeApprovedChain(chain, biometricRequired)
        return executeToolInternal(toolName, toolArgs, webSearchRunner = webSearchRunner, forceConfirmation = true,
            confirmedWhatsAppDraft = toolName == "whatsapp_draft")
    }

    /**
     * ELITE CAM Live tool call path. The provider supplies the original tool name
     * and arguments; authorization still flows through the same foreground,
     * biometric and recipient checks as the explicit command route.
     */
    internal suspend fun executeLiveTool(
        name: String,
        args: JSONObject,
        allowed: () -> Boolean
    ): ToolExecutionOutput? {
        if (!com.example.ai.EliteCamTools.isElite(name) || !allowed()) return null
        val (tool, toolArgs) = com.example.ai.EliteCamTools.normalize(name, args)
        if (tool !in com.example.ai.DirectDeviceCommand.explicitAllowedTools) return null
        // Recipient and call actions always require the foreground app.
        if ((tool in com.example.ai.DirectDeviceCommand.sensitiveTools ||
                tool in com.example.ai.DirectDeviceCommand.foregroundScreenTools) && !foregroundActionAllowed())
            return blocked("Unlock and open JARVIS for this action.")
        // A model-generated "confirmed" flag is not user approval. Sensitive
        // actions must use the existing explicit local/approved model route.
        if (tool in com.example.ai.DirectDeviceCommand.sensitiveTools)
            return blocked("Use an explicit spoken command for this contact action.")
        return executeExplicitTool(tool, toolArgs, allowed)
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

    private fun ordinaryRoutine(routine: VoiceRoutine): Boolean {
        val steps = runCatching { JSONArray(routine.stepsJson) }.getOrNull() ?: return false
        if (!AgentExecutionPolicy.routineAllowed(steps.length())) return false
        val tools = com.example.ai.DirectDeviceCommand.liveHardwareTools + setOf("open_app",
            "youtube_search", "youtube_play", "set_alarm", "set_timer")
        return (0 until steps.length()).all { i ->
            val step = steps.optJSONObject(i)
            step != null && step.optString("tool") in tools && step.optJSONObject("args") != null
        }
    }

    private suspend fun executeNamedRoutine(routine: VoiceRoutine, allowed: () -> Boolean): ToolExecutionOutput {
        if (!allowed() || !foregroundActionAllowed()) return blocked("Open JARVIS to run this routine.")
        val expiry = if (preferences.settings.value.biometricSafetyLock && !ordinaryRoutine(routine)) {
            if (!com.example.MainActivity.confirmRoutineBiometric(routine.name))
                return blocked("Routine cancelled: biometric approval unavailable.")
            android.os.SystemClock.elapsedRealtime() + 30_000L
        } else 0L
        coroutineContext.ensureActive()
        if (!allowed() || !foregroundActionAllowed()) return blocked("Routine no longer available.")
        val message = executeRoutineByName(routine.name, approvedRoutine = routine, biometricExpiresAt = expiry, ownerAllowed = allowed)
        val verified = message.startsWith("Automation '${routine.name}' completed:")
        return ToolExecutionOutput(JSONObject().put("result", message).put("verified", verified)
            .put("status", if (verified) "verified" else "unverified"))
    }

    /** Local parsed commands authorize exact ordinary actions and resolved communications; never replay a cancelled request. */
    internal suspend fun executeExplicitTool(name: String, args: JSONObject, allowed: () -> Boolean, approvedDraft: Boolean = false, draftOnly: Boolean = false): ToolExecutionOutput {
        if (!allowed() || !deviceUnlocked()) return blocked("Device action no longer authorized.")
        val (tool, toolArgs) = com.example.ai.EliteCamTools.normalize(name, args)
        // IAP: explicit torch requests take the verified native path, without model routing.
        if (tool == "toggle_flashlight" && toolArgs.opt("enabled") is Boolean && deviceUnlocked()) {
            if (!phoneControl.ensureRuntimePermission(android.Manifest.permission.CAMERA))
                return blocked("Android Camera permission is not granted.")
            coroutineContext.ensureActive()
            if (!allowed() || !deviceUnlocked()) return blocked("Device action authorization expired.")
            return executeToolInternal(tool, toolArgs, explicitAuthorization = allowed)
        }
        // Explicit, local, low-risk user commands already carry the user's intent.
        val directHardware = tool in com.example.ai.DirectDeviceCommand.ordinaryTools
        if (tool !in com.example.ai.DirectDeviceCommand.explicitAllowedTools)
            return blocked("Unsupported direct command.")
        // whatsapp_draft allowed directly
        val explicitCommunication = tool in com.example.ai.DirectDeviceCommand.explicitCommunicationTools
        if (((tool in com.example.ai.DirectDeviceCommand.sensitiveTools && !explicitCommunication) ||
                tool in com.example.ai.DirectDeviceCommand.foregroundScreenTools) && !foregroundActionAllowed())
            return blocked("Unlock and open JARVIS for this action.")
        if (tool == "run_routine") {
            val routine = withContext(Dispatchers.IO) {
                database.findRoutineByNameOrTrigger(toolArgs.optString("routine_name"))
            } ?: return blocked("No unique saved routine matched.")
            return executeNamedRoutine(routine, allowed)
        }
        val communicationTools = com.example.ai.DirectDeviceCommand.explicitCommunicationTools
        val recipient = if (tool == "dial_contact") toolArgs.optString("contact_or_number") else toolArgs.optString("target")
        val resolvedCommunication = com.example.ai.SmartActionPolicy.autoApproveResolvedCommunication(
            tool, recipient, toolArgs.optString("message"), approvedDraft
        )
        if (tool in communicationTools && !resolvedCommunication)
            return blocked("Missing or ambiguous explicit recipient or message.")
        if (tool == "toggle_flashlight" && toolArgs.opt("enabled") !is Boolean)
            return blocked("Invalid flashlight argument.")
        val permission = when (tool) {
            "toggle_flashlight", "set_torch_strength", "get_torch_status" -> android.Manifest.permission.CAMERA
            "dial_contact" -> android.Manifest.permission.CALL_PHONE
            "send_sms" -> android.Manifest.permission.SEND_SMS
            else -> null
        }
        if (permission != null && !phoneControl.ensureRuntimePermission(permission)) {
            val permissionName = when (permission) {
                android.Manifest.permission.CAMERA -> "Camera"
                android.Manifest.permission.CALL_PHONE -> "Phone"
                android.Manifest.permission.SEND_SMS -> "SMS"
                else -> "required"
            }
            return blocked("Android $permissionName permission is not granted or the request did not complete. Open unlocked JARVIS, check App info > Permissions, then repeat the command.")
        }
        coroutineContext.ensureActive()
        if (!allowed() || !deviceUnlocked() || (!directHardware && !resolvedCommunication && !foregroundActionAllowed()))
            return blocked("Device action authorization expired.")
        val biometricApplies = !directHardware && !resolvedCommunication
        val needsBiometric = biometricApplies && preferences.settings.value.biometricSafetyLock
        if (needsBiometric && (!foregroundActionAllowed() ||
                !com.example.MainActivity.confirmDeviceActionBiometric(tool)))
            return blocked("Unlock and open JARVIS for biometric approval.")
        coroutineContext.ensureActive()
        if (!allowed() || !deviceUnlocked() || (!directHardware && !resolvedCommunication && !foregroundActionAllowed()) ||
            (biometricApplies && preferences.settings.value.biometricSafetyLock && !needsBiometric))
            return blocked("Device action authorization expired.")
        if (tool in setOf("navigate_device", "scroll_screen", "social_feed_control",
                "inspect_screen", "click_ui_element", "type_text", "press_key") ||
            (tool == "open_app" && !AgentHudBus.isAppInForeground.value)) {
            if (!awaitAccessibilityForCommand(allowed)) {
                if (!allowed() || !deviceUnlocked()) return blocked("Device action authorization expired.")
                return blocked("Accessibility Automation Service is OFF or reconnecting. Check JARVIS Automation in Android Accessibility settings and repeat.")
            }
        }
        // ELITE CAM-style exact local call commands are already explicit requests.
        // The separate model/routine path still requires authorization.
        return executeToolInternal(tool, toolArgs, explicitCall = tool in setOf("dial_contact","whatsapp_call"),
            confirmedWhatsAppDraft = approvedDraft, draftOnly = draftOnly,
            explicitNotificationReply = tool == "reply_notification",
            explicitClockRequest = tool in setOf("set_alarm", "set_timer"),
            explicitSmsRequest = tool == "send_sms" && resolvedCommunication,
             explicitAuthorization = allowed)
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
        confirmedWhatsAppDraft: Boolean = false,
        draftOnly: Boolean = false,
        explicitNotificationReply: Boolean = false,
        explicitClockRequest: Boolean = false,
        explicitSmsRequest: Boolean = false,
        explicitAuthorization: () -> Boolean = { true }
    ): ToolExecutionOutput {
        coroutineContext.ensureActive()
        if (name != "live_web_search" && !deviceUnlocked())
            return blocked("Device locked; action blocked.")
        if (name != "live_web_search" && !explicitAuthorization())
            return blocked("Device action authorization expired.")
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
            "send_sms" -> "Preparing SMS"
            "set_volume_action" -> "Volume ${args.optString("action")}"
            "set_brightness_action" -> "Brightness ${args.optString("action")}"
            "inspect_screen" -> "Inspecting screen"
            "click_ui_element" -> "Tapping ${args.optString("target_name")}"
            "type_text" -> "Typing text..."
            "press_key" -> "Navigating ${args.optString("key")}"
            "youtube_accessibility_action" -> "YouTube ${args.optString("action")}"
            "task_completed" -> "Completing task"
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
        val message = try {
            when (name) {
                "live_web_search" -> webSearchRunner(args.optString("query"))
                "open_app" -> {
                    val appName = args.optString("app_name")
                    val number = args.optInt("app_number", 0)
                    if (number in 1..2) phoneControl.openAppInstance(appName, number)
                    else phoneControl.openAppVerified(appName, explicitAuthorization)
                }
                "open_app_instance" -> phoneControl.openAppInstance(args.optString("app_name"),args.optInt("app_number",0))
                "open_app_info" -> phoneControl.inspectInstalledApp(args.optString("app_name"), openInfo = true)
                "get_app_version" -> phoneControl.inspectInstalledApp(args.optString("app_name"), openInfo = false)
                "get_app_package" -> phoneControl.inspectAppMetadata(args.optString("app_name"), "package")
                "get_app_permissions" -> phoneControl.inspectAppMetadata(args.optString("app_name"), "permissions")
                "get_app_install_details" -> phoneControl.inspectAppMetadata(args.optString("app_name"), "install")
                "get_app_signing_certificate" -> phoneControl.inspectAppMetadata(args.optString("app_name"), "certificate")
                "get_app_splits" -> phoneControl.inspectAppMetadata(args.optString("app_name"), "splits")
                "get_app_components" -> phoneControl.inspectAppMetadata(args.optString("app_name"), "components")
                "app_management" -> phoneControl.openAppManagement(args.optString("app_name"), args.optString("operation"))
                "open_app_deep_link" -> phoneControl.openAppDeepLink(args.optString("app_name"), args.optString("url"))
                "youtube_subscribe" -> PanduAccessibilityService.instance?.youtubeSubscribe()
                    ?: "Accessibility Automation Service is OFF."
                "youtube_first_result" -> PanduAccessibilityService.instance?.youtubeFirstResult()
                    ?: "Accessibility Automation Service is OFF."
                "youtube_like" -> PanduAccessibilityService.instance?.youtubeAccessibilityAction("like")
                    ?: "Accessibility Automation Service is OFF."
                "youtube_skip_ad" -> PanduAccessibilityService.instance?.youtubeAccessibilityAction("skip_ad")
                    ?: "Accessibility Automation Service is OFF."
                "youtube_open_channel" -> PanduAccessibilityService.instance?.youtubeAccessibilityAction("open_channel")
                    ?: "Accessibility Automation Service is OFF."
                "youtube_accessibility_action" -> PanduAccessibilityService.instance?.youtubeAccessibilityAction(args.optString("action"))
                    ?: "Accessibility Automation Service is OFF."
                "whatsapp_delete" -> phoneControl.openWhatsAppDelete(args.optString("target"),args.optString("recipient_label"),args.optBoolean("everyone"))
                "toggle_flashlight" -> (args.opt("enabled") as? Boolean)?.let { phoneControl.setFlashlightVerified(it, allowPermissionRequest = true,
                    authorized = { explicitAuthorization() && deviceUnlocked() }) }
                    ?: "Invalid flashlight argument."
                "set_torch_strength" -> (args.opt("percent") as? Int)?.let { phoneControl.inspectOrSetTorchStrength(it) }
                    ?: "Invalid torch brightness."
                "get_torch_status" -> phoneControl.inspectOrSetTorchStrength()
                "set_media_volume" -> args.optInt("percent", -1).takeIf { it in 0..100 }?.let { phoneControl.setMediaVolume(it) }
                    ?: "Invalid volume argument."
                "adjust_media_volume" -> phoneControl.adjustMediaVolume(args.optString("direction"))
                "set_volume_action" -> phoneControl.setVolumeAction(
                    args.optString("action"),
                    if (args.has("percentage")) args.optInt("percentage") else null)
                "set_brightness" -> phoneControl.setBrightness(args.optInt("percent",-1))
                "adjust_brightness" -> phoneControl.adjustBrightness(args.optString("direction"))
                "set_auto_rotation" -> (args.opt("enabled") as? Boolean)?.let { phoneControl.setAutoRotation(it) }
                    ?: "Invalid auto rotation argument."
                "set_adaptive_brightness" -> (args.opt("enabled") as? Boolean)?.let { phoneControl.setAdaptiveBrightness(it) }
                    ?: "Invalid adaptive brightness argument."
                "set_screen_timeout" -> (args.opt("seconds") as? Int)?.let { phoneControl.setScreenTimeout(it) }
                    ?: "Invalid screen timeout argument."
                "set_fixed_rotation" -> phoneControl.setFixedRotation(args.optString("orientation"))
                "vibrate_once" -> (args.opt("milliseconds") as? Int)?.let { phoneControl.vibrateOnce(it) }
                    ?: "Invalid vibration duration."
                "get_vibrator_status" -> phoneControl.vibratorStatus()
                "set_brightness_action" -> phoneControl.setBrightnessAction(
                    args.optString("action"),
                    if (args.has("percentage")) args.optInt("percentage") else null)
                "media_control" -> phoneControl.mediaCommandVerified(args.optString("action"))
                "set_ring_volume" -> (args.opt("percent") as? Int)?.let { phoneControl.setSecondaryVolume("ring", it) }
                    ?: "Invalid audio level."
                "set_alarm_volume" -> (args.opt("percent") as? Int)?.let { phoneControl.setSecondaryVolume("alarm", it) }
                    ?: "Invalid audio level."
                "get_audio_levels" -> phoneControl.audioLevels()
                "get_ringer_status" -> phoneControl.ringerStatus()
                "set_ringer_mode" -> phoneControl.setRingerModeVerified(args.optString("mode"))
                "get_dnd_status" -> phoneControl.dndStatus()
                "set_dnd_mode" -> (args.opt("enabled") as? Boolean)?.let { phoneControl.setDoNotDisturbVerified(it) }
                    ?: "Invalid Do Not Disturb argument."
                "get_communication_audio" -> phoneControl.communicationAudioStatus()
                "set_call_audio_route" -> phoneControl.setCommunicationAudioRoute(args.optString("route"))
                "get_playback_status" -> phoneControl.playbackStatus()
                "seek_media" -> (args.opt("seconds") as? Int)?.let { phoneControl.seekMedia(it) }
                    ?: "Invalid media position."
                "get_media_queue" -> phoneControl.mediaQueueStatus()
                "skip_media_queue" -> phoneControl.skipToMediaQueueIndex(args.optInt("index", -1))
                "get_audio_output" -> phoneControl.audioOutputStatus()
                "managed_device_action" -> if (forceConfirmation) "Managed device actions require a direct owner command."
                    else phoneControl.executeManagedDeviceAction(args.optString("operation"))
                "get_backend_status" -> phoneControl.backendStatus(args.optString("kind"))
                "request_bluetooth_enable" -> phoneControl.requestBluetoothEnable()
                "screen_wake_on" -> phoneControl.pulseScreenWake()
                "measure_network_latency" -> phoneControl.measureNetworkLatency()
                "rollback_last_setting" -> phoneControl.rollbackLastSystemSetting()
                "inspect_app_intents" -> phoneControl.inspectAppIntentsAndIntegrity(args.optString("app_name"))
                "verify_app_integrity" -> phoneControl.inspectAppIntentsAndIntegrity(
                    args.optString("app_name"), args.optString("sha256")
                )
                "long_press_screen" -> {
                    val x = args.opt("x_norm") as? Int
                    val y = args.opt("y_norm") as? Int
                    if (x == null || y == null || x !in 0..1000 || y !in 0..1000) "Invalid long press coordinates."
                    else PanduAccessibilityService.instance?.longPressNormalizedCoordinates(x, y, args.optString("label"))
                        ?: "Accessibility Automation Service is OFF."
                }
                "pinch_zoom_screen" -> (args.opt("enabled") as? Boolean)?.let {
                    PanduAccessibilityService.instance?.pinchZoomNormalized(it) ?: "Accessibility Automation Service is OFF."
                } ?: "Invalid zoom direction."
                "inspect_multi_window" -> PanduAccessibilityService.instance?.inspectMultiWindowSummary()
                    ?: "Accessibility Automation Service is OFF."
                "edit_focused_text" -> PanduAccessibilityService.instance?.editFocusedText(
                    args.optString("operation"), args.optString("argument")
                ) ?: "Accessibility Automation Service is OFF."
                "workflow_control" -> when (args.optString("command")) {
                    "pause" -> {
                        com.example.ai.AutomationWorkflowCompiler.pauseExecution()
                        "Workflow pause requested; current step may finish."
                    }
                    "resume" -> {
                        com.example.ai.AutomationWorkflowCompiler.resumeExecution()
                        "Workflow resume requested."
                    }
                    "takeover" -> {
                        com.example.ai.AutomationWorkflowCompiler.triggerHumanTakeover("Voice command takeover")
                        AgentHudBus.triggerAbort()
                        "Human takeover requested; remaining steps cancelled."
                    }
                    else -> {
                        val s = com.example.ai.AutomationWorkflowCompiler.currentState()
                        "Workflow status: phase=${s.phase.name}, steps=${s.completedSteps}/${s.totalSteps}."
                    }
                }
                "open_website" -> phoneControl.openWebsites(args.optJSONArray("urls"))
                "browser_search" -> phoneControl.openBrowserSearch(args.optString("query"))
                "youtube_search" -> phoneControl.openYouTubeSearch(args.optString("query"))
                "youtube_play" -> phoneControl.openYouTubePlay(args.optString("query"))
                "youtube_fullscreen" -> PanduAccessibilityService.instance?.youtubeFullscreen()
                    ?: "Accessibility is required to control YouTube fullscreen."
                "go_background" -> phoneControl.goBackground()
                "whatsapp_draft" -> if (confirmedWhatsAppDraft)
                    phoneControl.openWhatsAppDraft(args.optString("target"),args.optString("message"),
                        args.optString("recipient_label"),if (args.has("app_number")) args.optInt("app_number") else null,
                        sendApproved = !draftOnly)
                    else "WhatsApp draft requires spoken confirmation."
                "whatsapp_call" -> phoneControl.openWhatsAppCall(args.optString("target"),args.optBoolean("video"),
                    allowDirect=explicitCall,recipientLabel=args.optString("recipient_label"),
                    appNumber=if (args.has("app_number")) args.optInt("app_number") else null)
                "dial_contact", "make_phone_call" -> {
                    val target = args.optString("contact_or_number").ifBlank { args.optString("phone_number") }
                    if (forceConfirmation || !explicitCall) phoneControl.dialForConfirmation(target)
                    else phoneControl.callContactOrNumber(target)
                }
                "send_sms" -> if (explicitSmsRequest && explicitCommunicationAllowed() && explicitAuthorization())
                    phoneControl.sendSmsDirect(args.optString("target"), args.optString("message")) { explicitAuthorization() && explicitCommunicationAllowed() }
                    else "Invalid SMS authorization."
                "get_battery_status" -> phoneControl.getBatterySummary()
                "get_display_status" -> phoneControl.getDisplayStatus()
                "get_radio_status" -> phoneControl.getRadioStatus()
                "get_sensor_sample" -> phoneControl.getSensorSample(args.optString("kind"))
                "get_usb_host_status" -> phoneControl.getUsbHostStatus()
                "get_oem_restriction_status" -> phoneControl.getOemRestrictionStatus()
                "get_doze_status", "get_app_standby_status", "get_thermal_status", "get_network_metering_status",
                "get_notification_readiness" -> phoneControl.getSystemDiagnosticStatus(name)
                "set_alarm" -> if (args.optBoolean("tomorrow", false)) {
                    if (explicitClockRequest) phoneControl.setTomorrowAlarm(args.optInt("hour_24", -1), args.optInt("minute", -1), args.optString("label"))
                    else "Could not schedule a date-specific alarm without an explicit local request."
                } else phoneControl.setAlarm(args.optInt("hour_24", 7), args.optInt("minute", 0), args.optString("label"), explicitClockRequest)
                "set_timer" -> phoneControl.setTimer(args.optInt("seconds", 60), args.optString("label"), explicitClockRequest)
                "lookup_contact" -> phoneControl.lookupContact(args.optString("name"))
                "read_calendar" -> phoneControl.readUpcomingCalendarEvents(args.optInt("days", 2))
                "create_calendar_event" -> phoneControl.createCalendarEvent(args.optString("title"), args.optString("description"))
                "open_system_settings" -> phoneControl.openSystemSettingForCommand(
                    args.optString("section", "general"), explicitAuthorization)
                "read_notifications" -> NotificationInbox.formatForAgent(args.optInt("limit", 6))
                "reply_notification" -> {
                    val sender = args.optString("sender_or_app")
                    val text = args.optString("reply_text")
                    if (explicitNotificationReply && !forceConfirmation && foregroundActionAllowed()) {
                        NotificationInbox.sendExactDirectReply(appContext, sender, text)
                    } else {
                        NotificationInbox.queueReplyForConfirmation(sender, text)
                    }
                }
                "run_routine" -> executeRoutineByName(args.optString("routine_name"), onActionLog)
                "inspect_screen" -> PanduAccessibilityService.instance?.inspectScreen()
                    ?: "Accessibility Automation Service is OFF. Enable it in Control > Accessibility."
                "click_ui_element" -> PanduAccessibilityService.instance?.clickUiElement(
                    args.optString("target_name"),
                    if (args.has("element_id")) args.optInt("element_id") else null,
                    args.optBoolean("is_toggle", false),
                    if (args.has("x")) args.optInt("x") else null,
                    if (args.has("y")) args.optInt("y") else null,
                    args.optString("description"))
                    ?: "Accessibility Automation Service is OFF."
                "type_text" -> PanduAccessibilityService.instance?.typeTextElite(
                    args.optString("text"),
                    args.optString("target_input_name"),
                    args.optBoolean("submit", false),
                    if (args.has("x")) args.optInt("x") else null,
                    if (args.has("y")) args.optInt("y") else null)
                    ?: "Accessibility Automation Service is OFF."
                "press_key" -> withContext(Dispatchers.Main) {
                    PanduAccessibilityService.instance?.performDeviceNavigation(args.optString("key"), explicitAuthorization)
                        ?: "Accessibility Automation Service is OFF."
                }
                "task_completed" -> {
                    val summary = args.optString("summary").trim()
                    if (summary.isBlank() || summary.length > 500) "Invalid completion summary."
                    else if (preferences.settings.value.silentExecution)
                        "SILENT EXECUTION: Do NOT speak or play audio. Task completed silently."
                    else "Task marked complete: $summary"
                }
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
                "social_feed_control" -> PanduAccessibilityService.instance?.socialFeedControl(args.optString("action"), explicitAuthorization)
                    ?: "Accessibility Automation Service is OFF."
                "scroll_screen" -> PanduAccessibilityService.instance?.scrollScreen(
                    args.optString("direction", "down"),
                    args.optString("distance", "small"), explicitAuthorization)
                    ?: "Accessibility Automation Service is OFF."
                "navigate_device" -> withContext(Dispatchers.Main) {
                    PanduAccessibilityService.instance?.performDeviceNavigation(args.optString("action"), explicitAuthorization)
                        ?: "Accessibility Automation Service is OFF."
                }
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
        val hint = permissionFailureHint(name, message, verifiedOk)
        val result = if (hint == null) message else "$message $hint"
        return ToolExecutionOutput(JSONObject().put("result", result).put("verified", verifiedOk).put("status", outcome), screenshotBase64)
    }

    suspend fun executeRoutineByName(
        query: String,
        onActionLog: (String) -> Unit = {},
        approvedRoutine: VoiceRoutine? = null,
        biometricExpiresAt: Long = 0L,
        ownerAllowed: () -> Boolean = { true }
    ): String {
        if (!foregroundActionAllowed()) return "Routine blocked: unlock and open JARVIS."
        val routine = withContext(Dispatchers.IO) { database.findRoutineByNameOrTrigger(query) }
            ?: return "No unique scheduled automation found matching '$query'."
        if (approvedRoutine != null && approvedRoutine != routine) return "Routine changed; request it again."
        fun authorized(): Boolean = ownerAllowed() && foregroundActionAllowed() &&
            (!preferences.settings.value.biometricSafetyLock ||
                (approvedRoutine == routine && (ordinaryRoutine(routine) ||
                    android.os.SystemClock.elapsedRealtime() < biometricExpiresAt)))
        if (!authorized()) return "Routine blocked: owner authorization or biometric approval required."
        workflowPreconditionFailure()?.let { return it }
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
        val workflow = com.example.ai.AutomationWorkflowCompiler
        if (!workflow.beginRoutine(routine.name, validated.size)) return "Another saved routine is active."
        workflow.persistProgress(appContext)
        val generation = AgentHudBus.currentAbortGeneration()
        var successful = false
        fun active(): Boolean = authorized() && !workflow.routineTakenOver() &&
            generation == AgentHudBus.currentAbortGeneration()
        try {
            for ((index, step) in validated.withIndex()) {
                val (tool, args) = step
                coroutineContext.ensureActive()
                while (workflow.routinePaused() && active()) delay(150)
                if (!active()) return "Routine stopped: owner cancellation or authorization expired."
                workflowPreconditionFailure()?.let { return it }
                val unchanged = withContext(Dispatchers.IO) { database.findRoutineByNameOrTrigger(query) == routine }
                if (!unchanged || !active()) return "Routine changed or authorization expired; request it again."
                if (tool.isNotBlank() && tool != "run_routine") {
                    val out = executeToolInternal(tool, args, onActionLog = onActionLog, forceConfirmation = true)
                    results.add(out.responseJson.optString("result"))
                    val verified = AgentExecutionPolicy.routineMayContinue(out.responseJson.optString("status"))
                    workflow.recordRoutineStep(index + 1, verified)
                    workflow.persistProgress(appContext)
                    if (!verified) return "Automation paused at an unsuccessful or unconfirmed step: " + results.joinToString(" | ")
                    if (!active()) return "Routine stopped after step ${index + 1}; completed actions were not undone."
                    if (index < validated.lastIndex) {
                        val pacing = workflowStepDelayMs()
                        if (pacing > 0L) delay(pacing)
                    }
                }
            }
            successful = true
            return "Automation '${routine.name}' completed: ${results.joinToString(" | ")}"
        } finally {
            workflow.finishRoutine(successful, appContext)
        }
    }
}
