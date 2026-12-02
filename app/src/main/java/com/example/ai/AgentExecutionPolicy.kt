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
        "get_battery_status", "open_system_settings", "run_routine", "execute_approved_chain"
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

    fun resultStatus(tool: String, message: String): String {
        val m = message.trim().lowercase(java.util.Locale.ROOT)
        if (m.isBlank() || (m.startsWith("action ") && m.contains(" failed:")) ||
            m.startsWith("unknown tool") || m.contains("error:") || m.contains("permission not granted") ||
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
        return when (tool) {
            "open_app" -> if (m.startsWith("app foreground verified: ")) "verified" else "dispatched_unverified"
            "youtube_subscribe" -> if (m.startsWith("already subscribed")) "verified" else "dispatched_unverified"
            "whatsapp_delete" -> "pending_confirmation"
            "toggle_flashlight" -> if (m in setOf("flashlight turned on.", "flashlight turned off.")) "verified" else "unverified"
            "set_media_volume", "adjust_media_volume" -> if (m.startsWith("media volume set to ")) "verified" else "unverified"
            "set_brightness", "adjust_brightness" -> if (m.startsWith("screen brightness set to ")) "verified" else "unverified"
            "whatsapp_draft" -> when {
                m.startsWith("whatsapp draft opened") -> "pending_confirmation"
                m.startsWith("whatsapp send requested") -> "dispatched_unverified"
                else -> "unverified"
            }
            "whatsapp_call" -> if (m.startsWith("whatsapp chat opened")) "pending_confirmation" else "dispatched_unverified"
            "get_battery_status" -> if (m.startsWith("battery is at ")) "verified" else "unverified"
            "type_screen_text" -> if (m == "typed text; field value verified.") "verified" else "dispatched_unverified"
            "capture_screen_vision" -> if (m.startsWith("live screen screenshot captured")) "verified" else "unverified"
            "dial_contact", "make_phone_call", "reply_notification", "set_timer", "set_alarm", "create_calendar_event" -> "pending_confirmation"
            else -> "dispatched_unverified"
        }
    }
    fun isScreenMutation(tool: String): Boolean = tool in setOf(
        "open_app", "tap_ui_text", "tap_screen_coordinates", "type_screen_text",
        "scroll_screen", "navigate_device", "open_system_settings", "execute_approved_chain"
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
