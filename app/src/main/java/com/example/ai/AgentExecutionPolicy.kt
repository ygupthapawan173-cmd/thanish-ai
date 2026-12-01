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
        "get_battery_status", "open_system_settings", "run_routine"
    )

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
            m.startsWith("multiple apps matched") || m.contains("missing or ambiguous")) return "failed"
        return when (tool) {
            "open_app" -> if (m.startsWith("app foreground verified: ")) "verified" else "dispatched_unverified"
            "toggle_flashlight" -> if (m in setOf("flashlight turned on.", "flashlight turned off.")) "verified" else "unverified"
            "set_media_volume", "adjust_media_volume" -> if (m.startsWith("media volume set to ")) "verified" else "unverified"
            "get_battery_status" -> if (m.startsWith("battery is at ")) "verified" else "unverified"
            "capture_screen_vision" -> if (m.startsWith("live screen screenshot captured")) "verified" else "unverified"
            "dial_contact", "make_phone_call", "reply_notification", "set_timer", "set_alarm", "create_calendar_event" -> "pending_confirmation"
            else -> "dispatched_unverified"
        }
    }
    fun isScreenMutation(tool: String): Boolean = tool in setOf(
        "open_app", "tap_ui_text", "tap_screen_coordinates", "type_screen_text",
        "scroll_screen", "navigate_device", "open_system_settings"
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
