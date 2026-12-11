package com.example.ai

/** Bounds provider-generated work; not an authorization decision. */
object AgentExecutionPolicy {
    const val MAX_CALLS_PER_HOP = 8
    const val MAX_CALLS_PER_REQUEST = 24
    const val MAX_ROUTINE_STEPS = 24
    fun batchAllowed(already: Int, incoming: Int): Boolean =
        already in 0..MAX_CALLS_PER_REQUEST && incoming in 1..MAX_CALLS_PER_HOP &&
            incoming <= MAX_CALLS_PER_REQUEST - already
    fun routineAllowed(count: Int): Boolean = count in 1..MAX_ROUTINE_STEPS
    fun validRoutineTool(name: String): Boolean = name.isNotBlank() && name != "run_routine"
    private val modelTools = setOf(
        "live_web_search", "open_app", "toggle_flashlight", "set_media_volume",
        "adjust_media_volume", "dial_contact", "tap_ui_text", "tap_screen_coordinates",
        "type_screen_text", "scroll_screen", "navigate_device", "capture_screen_vision",
        "read_notifications", "reply_notification", "set_alarm", "set_timer",
        "get_battery_status", "open_system_settings", "run_routine", "execute_approved_chain",
        // Original ELITE CAM tool names
        "open_website", "search_in_chrome", "search_and_play_youtube", "search_youtube",
        "youtube_accessibility_action", "media_playback_control", "send_whatsapp_message",
        "whatsapp_call", "call_contact", "set_volume", "set_brightness",
        "builtin_chrome_search", "go_to_background", "set_flashlight", "click_ui_element",
        "type_text", "press_key", "task_completed", "inspect_screen",
        // Internal aliases used by the shared normalizer
        "set_volume_action", "set_brightness_action"
    )

    internal data class ChainStep(val tool: String, val args: org.json.JSONObject)

    /** No arbitrary clicks, transactions, notifications, nested plans, or private data reads. */
    internal fun parseApprovedChain(raw: String): List<ChainStep>? {
        if (raw.length !in 2..1600) return null
        val steps = runCatching { org.json.JSONArray(raw) }.getOrNull() ?: return null
        if (steps.length() !in 2..4) return null
        val result = mutableListOf<ChainStep>()
        var app = ""
        for (i in 0 until steps.length()) {
            val step = steps.optJSONObject(i) ?: return null
            val tool = step.optString("tool")
            val args = step.optJSONObject("args") ?: return null
            when (tool) {
                "open_app" -> {
                    val pkg = args.optString("app_name")
                    if (!Regex("[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z0-9_]+)+").matches(pkg) || pkg.length > 160 || args.length() != 1) return null
                    app = pkg
                }
                "toggle_flashlight" -> if (args.length() != 1 || args.opt("enabled") !is Boolean) return null
                "set_media_volume" -> if (args.length() != 1 || args.opt("percent") !is Int || args.optInt("percent", -1) !in 0..100) return null
                "get_battery_status" -> if (args.length() != 0) return null
                "type_screen_text" -> {
                    if (app.isBlank() || args.length() != 3 || args.optString("target_package") != app ||
                        args.optString("target_label").length !in 1..120 || args.optString("text").length !in 1..500) return null
                }
                else -> return null
            }
            result.add(ChainStep(tool, args))
        }
        return result
    }

    /** Eligibility only; executor still requires fresh on-device approval before dispatch. */
    internal fun modelProposalAllowed(request: String, tool: String): Boolean =
        tool in modelTools && SmartActionPolicy.permits(request)

    internal fun exactSavedRoutineRequest(request: String, name: String, trigger: String): Boolean {
        if (!SmartActionPolicy.permits(request)) return false
        val action = DirectDeviceCommand.parsePlan(request)?.singleOrNull()
        val requested = if (action?.tool == "run_routine") action.argument as? String ?: return false
            else if (action == null) request.trim().trimEnd('.', '!', ':').trim() else return false
        return listOf(name, trigger).any { it.isNotBlank() && it.trim().equals(requested, ignoreCase = true) }
    }

    fun resultStatus(tool: String, message: String): String {
        val effective = when (tool) {
            "send_whatsapp_message" -> "whatsapp_draft"
            "call_contact" -> "dial_contact"
            "search_in_chrome" -> "browser_search"
            "builtin_chrome_search" -> "live_web_search"
            "search_and_play_youtube" -> "youtube_play"
            "search_youtube" -> "youtube_search"
            "media_playback_control" -> "media_control"
            "set_volume" -> "set_volume_action"
            "set_brightness" -> "set_brightness_action"
            "set_flashlight" -> "toggle_flashlight"
            "go_to_background" -> "go_background"
            else -> tool
        }
        val m = message.trim().lowercase(java.util.Locale.ROOT)
        if (m == "app launch authorization expired." || m == "device action authorization expired." ||
            m == "flashlight command no longer authorized." ||
            m.startsWith("accessibility automation service is off or reconnecting.")) return "blocked"
        if (m == "scroll cancelled." || m == "tap cancelled or blocked.") return "unverified"
        if (m.isBlank() || (m.startsWith("action ") && m.contains(" failed:")) ||
            m.startsWith("unknown tool") || m.contains("error:") || m.contains("permission not granted") || m.contains("permission is not granted") ||
            (m.contains("is off.") && !m.startsWith("flashlight turned")) ||
            m.startsWith("no rear flashlight") || m.startsWith("could not") ||
            m.startsWith("invalid") || m.startsWith("unable") || m.startsWith("no installed app") ||
            m.startsWith("accessibility unavailable") ||
            m.startsWith("accessibility automation service is off") ||
            m.startsWith("device locked") ||
            m.startsWith("failed ") ||
            m.startsWith("scroll unavailable") ||
            m.startsWith("app instance not available") ||
            m.startsWith("app instance 2 is not available") ||
            m.startsWith("multiple apps matched") || m.contains("missing or ambiguous")) return "failed"
        return when (effective) {
            "open_app" -> if (m.startsWith("app foreground verified: ")) "verified" else "dispatched_unverified"
            "open_system_settings" -> if (m.startsWith("requested ") && m.endsWith("settings; no setting changed."))
                "dispatched_unverified" else "unverified"
            "get_app_version" -> if (m.startsWith("installed app version verified: ")) "verified" else "unverified"
            "get_app_package" -> if (m.startsWith("installed package verified: ")) "verified" else "unverified"
            "get_app_permissions" -> if (m.startsWith("installed app permission flags verified: ")) "verified" else "unverified"
            "get_app_install_details" -> if (m.startsWith("installed app details verified: ")) "verified" else "unverified"
            "get_app_signing_certificate" -> if (m.startsWith("installed app signing certificate fingerprints verified: ")) "verified" else "unverified"
            "get_app_splits" -> if (m.startsWith("installed app split metadata verified: ")) "verified" else "unverified"
            "get_app_components" -> if (m.startsWith("installed app component metadata verified: ")) "verified" else "unverified"
            "app_management" -> when {
                m.startsWith("app management unsupported: ") -> "blocked"
                m.startsWith("app management page requested for ") || m.startsWith("app update page requested for ") -> "dispatched_unverified"
                else -> "unverified"
            }
            "open_app_deep_link" -> if (m.startsWith("app link requested for ")) "dispatched_unverified" else "unverified"
            "open_app_info" -> if (m.startsWith("app info requested for ")) "dispatched_unverified" else "unverified"
            "youtube_subscribe" -> if (m.startsWith("already subscribed")) "verified" else "dispatched_unverified"
            "youtube_play" -> if (m == "youtube requested video playback verified.") "verified" else "dispatched_unverified"
            "whatsapp_delete" -> "pending_confirmation"
            "toggle_flashlight" -> if (m in setOf("flashlight turned on.", "flashlight turned off.")) "verified" else "unverified"
            "set_media_volume", "adjust_media_volume", "set_volume_action" -> if (m.startsWith("media volume set to ")) "verified" else "unverified"
            "set_ring_volume" -> if (Regex("audio level verified: ring (?:100|[0-9]{1,2})%[.]").matches(m)) "verified" else "unverified"
            "set_alarm_volume" -> if (Regex("audio level verified: alarm (?:100|[0-9]{1,2})%[.]").matches(m)) "verified" else "unverified"
            "get_audio_levels" -> if (m.startsWith("audio levels verified: ")) "verified" else "unverified"
            "get_ringer_status" -> if (m in setOf("ringer mode verified: normal.", "ringer mode verified: vibrate.", "ringer mode verified: silent.")) "verified" else "unverified"
            "set_ringer_mode" -> if (m.endsWith("; verified.")) "verified" else "unverified"
            "get_dnd_status" -> if (m in setOf("interruption filter verified: all.", "interruption filter verified: priority.", "interruption filter verified: alarms.", "interruption filter verified: none.")) "verified" else "unverified"
            "set_dnd_mode" -> if (m.endsWith("; verified.")) "verified" else "unverified"
            "get_communication_audio" -> "unverified"
            "set_call_audio_route" -> if (m.startsWith("communication audio routed to ") && m.endsWith("; verified.")) "verified" else "unverified"
            "seek_media" -> if (Regex("media seek verified: [0-9]{1,5} seconds[.]").matches(m)) "verified" else "unverified"
            "get_media_queue" -> if (Regex("media queue verified: [0-9]+ items[.]").matches(m)) "verified" else "unverified"
            "skip_media_queue" -> if (m.startsWith("media queue item ") && m.endsWith("requested; playback not verified.")) "dispatched_unverified" else "unverified"
            "get_audio_output" -> "unverified"
            "managed_device_action" -> if (m.startsWith("managed action observed: ") && m.endsWith("; verified.")) "verified" else "unverified"
            "get_backend_status" -> if (m.startsWith("backend status observed: ")) "verified" else "unverified"
            "request_bluetooth_enable" -> if (m.startsWith("bluetooth already enabled")) "verified" else "dispatched_unverified"
            "screen_wake_on" -> if (m.contains("interactive state=true")) "verified" else "dispatched_unverified"
            "measure_network_latency" -> if (m.startsWith("network latency observed: ")) "verified" else "unverified"
            "rollback_last_setting" -> if (m.endsWith("; verified.")) "verified" else "unverified"
            "inspect_app_intents" -> if (m.startsWith("app intent & integrity summary")) "verified" else "unverified"
            "verify_app_integrity" -> if (m.startsWith("installed app integrity verified")) "verified" else "unverified"
            "long_press_screen", "pinch_zoom_screen" -> "dispatched_unverified"
            "inspect_multi_window" -> if (m.startsWith("multi-window inspection observed: ")) "verified" else "unverified"
            "edit_focused_text" -> if (m == "text updated and verified." || m.startsWith("selection updated (")) "verified" else "dispatched_unverified"
            "workflow_control" -> if (m.startsWith("workflow status: ")) "verified" else "dispatched_unverified"
            "social_feed_control" -> when {
                m == "auto scroll stopped." || m == "reel is already liked." ||
                    m == "auto scroll already running." ||
                    Regex("auto scroll interval set to (?:[2-9]|[12][0-9]|30) seconds[.]").matches(m) -> "verified"
                m.startsWith("feed action blocked:") -> "blocked"
                m.startsWith("feed swipe completed") || m.startsWith("reel like requested") || m.startsWith("auto scroll started") -> "dispatched_unverified"
                else -> "unverified"
            }
            "get_playback_status" -> if (m in setOf("playback status verified: playing.", "playback status verified: paused.", "playback status verified: stopped.", "playback status verified: buffering.")) "verified" else "unverified"
            "set_brightness", "adjust_brightness", "set_brightness_action" -> if (m.startsWith("screen brightness set to ")) "verified" else "unverified"
            "whatsapp_draft" -> when {
                m.startsWith("whatsapp draft requested") && (m.contains("requires enabled accessibility") || m.contains("could not be verified")) -> "pending_confirmation"
                m.startsWith("whatsapp draft requested") -> "dispatched_unverified"
                m.startsWith("whatsapp draft opened") -> "pending_confirmation"
                m.startsWith("whatsapp send requested") -> "dispatched_unverified"
                else -> "unverified"
            }
            "whatsapp_call" -> if (m.startsWith("whatsapp chat opened")) "pending_confirmation" else "dispatched_unverified"
            "get_battery_status" -> if (m.startsWith("battery is at ")) "verified" else "unverified"
            "get_display_status" -> if (m.startsWith("display status observed: ") && m.endsWith("no settings changed.")) "verified" else "unverified"
            "get_radio_status" -> if (m.startsWith("radio status observed: ") && m.endsWith("no settings changed.")) "verified" else "unverified"
            "get_sensor_sample" -> if (m.startsWith("sensor sample observed: ") && m.endsWith("one sample, no persistent monitoring.")) "verified" else "unverified"
            "get_usb_host_status" -> "unverified"
            "get_oem_restriction_status" -> "unverified"
            "get_doze_status", "get_app_standby_status", "get_thermal_status", "get_network_metering_status",
            "get_notification_readiness" -> if (m.startsWith("system diagnostic observed: ") && m.endsWith("no settings changed.")) "verified" else "unverified"
            "get_torch_status" -> if (m in setOf("flashlight status verified: on.", "flashlight status verified: off.")) "verified" else "unverified"
            "set_torch_strength" -> if (Regex("torch brightness verified: level [1-9][0-9]* of [1-9][0-9]*[.]").matches(m)) "verified" else "unverified"
            "set_auto_rotation" -> if (m in setOf("auto rotation enabled; setting verified.", "auto rotation disabled; setting verified.")) "verified" else "unverified"
            "set_adaptive_brightness" -> if (m in setOf("adaptive brightness enabled; setting verified.", "adaptive brightness disabled; setting verified.")) "verified" else "unverified"
            "set_screen_timeout" -> if (Regex("screen timeout set to (15|30|60|120) seconds; setting verified[.]").matches(m)) "verified" else "unverified"
            "set_fixed_rotation" -> if (m.startsWith("fixed rotation preference verified: ")) "dispatched_unverified" else "unverified"
            "vibrate_once" -> if (m.startsWith("vibration requested: ")) "dispatched_unverified" else "unverified"
            "get_vibrator_status" -> if (m in setOf("vibration hardware verified: available.", "vibration hardware verified: absent.")) "verified" else "unverified"
            "type_screen_text", "type_text" -> if (m == "typed text; field value verified.") "verified" else "dispatched_unverified"
            "capture_screen_vision" -> if (m.startsWith("live screen screenshot captured")) "verified" else "unverified"
            "inspect_screen" -> if (m.startsWith("screen inspected")) "verified" else "unverified"
            // A completion summary is not proof of a device mutation.
            "task_completed" -> if (m.startsWith("task marked complete: ") ||
                m.startsWith("silent execution:")) "dispatched_unverified" else "failed"
            "media_control" -> if (m in setOf("media play verified.", "media pause verified.",
                "media stop verified.", "media next verified.", "media previous verified."))
                "verified" else "dispatched_unverified"
            "navigate_device", "press_key" -> if (m.startsWith("navigation requested: ")) "dispatched_unverified" else "unverified"
            "scroll_screen" -> if (m.startsWith("scrolled ")) "dispatched_unverified" else "unverified"
            "click_ui_element", "youtube_accessibility_action" -> "dispatched_unverified"
            "dial_contact", "make_phone_call" -> if (m.startsWith("calling ")) "dispatched_unverified" else "pending_confirmation"
            "reply_notification" -> when {
                m.startsWith("sent reply to ") -> "dispatched_unverified"
                m.startsWith("reply drafted for ") -> "pending_confirmation"
                else -> "failed"
            }
            "set_timer", "set_alarm" -> if (m.startsWith("timer requested for ") || m.startsWith("alarm requested for "))
                "dispatched_unverified" else "pending_confirmation"
            "send_sms" -> when {
                m == "sms delivery verified by carrier for every part; recipient read status unknown." -> "verified"
                m.startsWith("sms send requested;") || m.startsWith("sms sent confirmed by android;") -> "dispatched_unverified"
                else -> "unverified"
            }
            "create_calendar_event" -> "pending_confirmation"
            else -> "dispatched_unverified"
        }
    }
    internal fun smsReceiptMessage(parts: Int, sent: Int, failed: Boolean, delivered: Int): String = when {
        failed -> "SMS error: Android reported a failed part; delivery unknown. No automatic retry."
        parts in 1..6 && sent == parts && delivered == parts ->
            "SMS delivery verified by carrier for every part; recipient read status unknown."
        parts in 1..6 && sent == parts -> "SMS sent confirmed by Android; recipient delivery not verified."
        else -> "SMS send requested; delivery not verified."
    }

    fun isScreenMutation(tool: String): Boolean = tool in setOf(
        "open_app", "tap_ui_text", "tap_screen_coordinates", "type_screen_text",
        "scroll_screen", "navigate_device", "open_system_settings", "execute_approved_chain",
        "click_ui_element", "type_text", "press_key", "youtube_accessibility_action",
        "open_website", "search_in_chrome", "search_and_play_youtube", "search_youtube",
        "media_playback_control", "send_whatsapp_message", "whatsapp_call", "call_contact",
        "go_to_background"
    )

    /** Never report a routine completed when a prior action was only dispatched. */
    fun routineMayContinue(status: String): Boolean = status == "verified"

    fun boundedContext(text: String, limit: Int): String {
        if (limit <= 0) return ""
        if (text.length <= limit) return text
        val end = if (Character.isHighSurrogate(text[limit - 1])) limit - 1 else limit
        return text.substring(0, end)
    }
}
