package com.example.ai

import org.json.JSONArray
import org.json.JSONObject

/**
 * Exact ELITE CAM (com.(?:jarvis|jervis).assistant 1.8.7) Gemini function declarations.
 * The catalog is shared by the foreground model schema and the Live bridge so
 * both routes speak the original tool language instead of repo-internal names.
 */
internal object EliteCamTools {
    val names: Set<String> = linkedSetOf(
        "open_app", "open_website", "search_in_chrome", "search_and_play_youtube",
        "search_youtube", "youtube_accessibility_action", "media_playback_control",
        "send_whatsapp_message", "whatsapp_call", "call_contact", "set_volume",
        "set_brightness", "builtin_chrome_search", "go_to_background", "set_flashlight",
        "click_ui_element", "type_text", "scroll_screen", "press_key", "task_completed",
        "inspect_screen"
    )

    fun isElite(name: String): Boolean = name in names

    private fun prop(type: String, description: String, enum: List<String>? = null): JSONObject =
        JSONObject().put("type", type).put("description", description).apply {
            if (enum != null) put("enum", JSONArray(enum))
        }

    private fun add(
        out: JSONArray,
        name: String,
        description: String,
        properties: Map<String, JSONObject> = emptyMap(),
        required: List<String> = emptyList()
    ) {
        val declaration = JSONObject().put("name", name).put("description", description)
        if (properties.isNotEmpty()) {
            val params = JSONObject().put("type", "OBJECT").put("properties", JSONObject().apply {
                properties.forEach { (key, value) -> put(key, value) }
            })
            if (required.isNotEmpty()) params.put("required", JSONArray(required))
            declaration.put("parameters", params)
        }
        out.put(declaration)
    }

    /** The original 21 declarations, in the original order. */
    fun declarations(): JSONArray = JSONArray().apply {
        add(this, "open_app",
            "Opens an app installed on the user's phone, e.g. YouTube, WhatsApp, Camera, Settings. If multiple instances exist, app_number specifies 1 or 2.",
            mapOf("app_name" to prop("STRING", "The name of the app to open (e.g. \"YouTube\", \"WhatsApp\", \"Instagram\")."),
                "app_number" to prop("INTEGER", "Optional 1-based index (1 or 2) when opening a dual/cloned app instance.")),
            listOf("app_name"))
        add(this, "open_website",
            "Opens one or more websites/URLs in Google Chrome in separate tabs. Use whenever the user asks to open a website, visit a URL, or open multiple websites/URLs in different tabs.",
            mapOf("urls" to prop("ARRAY", "Array of website URLs or domain names to open, each in its own tab (e.g. [\"github.com\", \"names21st.dev\"]).").put("items", JSONObject().put("type", "STRING")),
                "query" to prop("STRING", "Optional string containing the website URL(s) or query.")))
        add(this, "search_in_chrome",
            "Opens Google Chrome and searches for a topic/question, or opens a website URL in a tab (e.g. \"search xyz in Chrome\", \"google xyz\").",
            mapOf("query" to prop("STRING", "Query or topic to search in Google Chrome, or website URL.")), listOf("query"))
        add(this, "search_and_play_youtube",
            "Searches YouTube and IMMEDIATELY OPENS AND PLAYS the requested video or song. Use whenever the user directly commands you to PLAY a video or song. If the user says 'play', ALWAYS use this tool, NEVER search_youtube.",
            mapOf("query" to prop("STRING", "What video/song to search for and immediately play, e.g. \"Tum Hi Ho Arijit Singh\".")), listOf("query"))
        add(this, "search_youtube",
            "Opens YouTube and searches for a topic/query, displaying the SEARCH RESULTS SCREEN ONLY WITHOUT auto-playing or tapping any video. Use ONLY when the user explicitly asks to SEARCH on YouTube without asking to play.",
            mapOf("query" to prop("STRING", "The query/topic to search on YouTube, e.g. \"Python tutorial\", \"latest news\".")), listOf("query"))
        add(this, "youtube_accessibility_action",
            "Performs an in-app YouTube action using accessibility: skipping an ad ('skip_ad'), liking the video ('like'), subscribing to the channel ('subscribe'), opening the channel ('open_channel'), or toggling fullscreen ('fullscreen').",
            mapOf("action" to prop("STRING", "YouTube action.", listOf("skip_ad", "like", "subscribe", "open_channel", "fullscreen", "click_first"))),
            listOf("action"))
        add(this, "media_playback_control",
            "Controls whatever video/audio is currently playing (e.g. YouTube): play, pause, next, previous, stop.",
            mapOf("action" to prop("STRING", "Playback action.", listOf("play", "pause", "next", "previous", "stop"))),
            listOf("action"))
        add(this, "send_whatsapp_message",
            "Opens WhatsApp and queues sending a text to a named contact (e.g. \"message Rahul that I will be late\"). The tool response distinguishes opening/queuing from a verified send; inspect the current chat before claiming the message was sent. If 2 WhatsApp apps exist and app_number is not specified, ask the user which one.",
            mapOf("recipient_name" to prop("STRING", "Name of the contact as spoken by the user (e.g. \"Rahul\", \"Priya\", \"Dad\")."),
                "message" to prop("STRING", "The text message content to send to the recipient."),
                "app_number" to prop("INTEGER", "Optional 1-based index (1 or 2) if dual WhatsApp is installed."),
                "confirmed" to prop("BOOLEAN", "True if user already confirmed sending.")),
            listOf("recipient_name", "message"))
        add(this, "whatsapp_call",
            "Initiates a WhatsApp voice call or WhatsApp video call to a contact (e.g. \"WhatsApp call Mom\", \"WhatsApp video call Rahul\").",
            mapOf("recipient_name" to prop("STRING", "Name of the contact to call as spoken by the user."),
                "call_type" to prop("STRING", "\"voice\" for voice call or \"video\" for video call."),
                "app_number" to prop("INTEGER", "Optional 1-based index (1 or 2) if dual WhatsApp is installed."),
                "confirmed" to prop("BOOLEAN", "True if user already confirmed calling.")),
            listOf("recipient_name", "call_type"))
        add(this, "call_contact",
            "Places a standard phone call to a saved contact by spoken name, e.g. \"call mom\", \"call Rahul\", \"phone Dad\".",
            mapOf("contact_name" to prop("STRING", "The contact's name as the user said it, e.g. \"mom\", \"Rahul\".")),
            listOf("contact_name"))
        add(this, "set_volume",
            "Adjusts media volume on device. Supports relative commands ('increase', 'decrease') or exact level ('set').",
            mapOf("action" to prop("STRING", "Action to perform: 'increase', 'decrease', or 'set'."),
                "percentage" to prop("INTEGER", "Target percentage level from 0 to 100 if specified.")),
            listOf("action"))
        add(this, "set_brightness",
            "Adjusts screen brightness on device. Supports relative commands ('increase', 'decrease') or exact level ('set').",
            mapOf("action" to prop("STRING", "Action to perform: 'increase', 'decrease', or 'set'."),
                "percentage" to prop("INTEGER", "Target percentage level from 0 to 100 if specified.")),
            listOf("action"))
        add(this, "builtin_chrome_search",
            "Performs invisible, background web research using JARVIS's built-in Chrome engine. Use whenever the user asks a question, topic, real-time factual query, news, weather, or live information that you don't know off-hand.",
            mapOf("query" to prop("STRING", "Search query or topic to look up on the web.")), listOf("query"))
        add(this, "go_to_background",
            "Sends JARVIS to the background, minimizes the app to the home screen, and enters standby wake-word listening. Use immediately whenever user says 'go to background', 'go background', 'minimize', 'close', 'background me jao', 'go to home screen', 'go to sleep', or 'enter standby'.")
        add(this, "set_flashlight",
            "Turns the phone's torch or flashlight on or off. ALWAYS call this tool unconditionally whenever the user commands to turn on, enable, turn off, or disable the torch/flashlight.",
            mapOf("enabled" to prop("BOOLEAN", "True to turn on the torch/flashlight, false to turn it off.")), listOf("enabled"))
        add(this, "click_ui_element",
            "Clicks or toggles a specific UI button, switch, link, icon, tab, or element. Prefer a unique current element_id or target_name. When Screen Share is active, normalized coordinates x/y (0-1000) may be used for a clearly visible unlabeled target; the tool checks the hit target and returns whether a screen change was verified. Never treat a dispatched gesture alone as proof of success.",
            mapOf("target_name" to prop("STRING", "Label, text, icon name, or description of the UI element to click (e.g., 'Generate', 'Arrow', 'Video', 'Search', 'Install')."),
                "x" to prop("INTEGER", "Normalized X coordinate (0-1000) of the visual center of the element on screen."),
                "y" to prop("INTEGER", "Normalized Y coordinate (0-1000) of the visual center of the element on screen."),
                "element_id" to prop("INTEGER", "Optional 1-based element ID if known from current screen state summary."),
                "is_toggle" to prop("BOOLEAN", "True if flipping a toggle switch or checkbox."),
                "description" to prop("STRING", "Additional visual context.")),
            listOf("target_name"))
        add(this, "type_text",
            "Types text into a grounded input field. The result is successful only when the text is read back from the target; a clipboard paste or dispatched gesture alone is not proof. Never report text entered unless success=true and verified=true.",
            mapOf("text" to prop("STRING", "The exact text query or prompt to type."),
                "x" to prop("INTEGER", "Normalized X coordinate (0-1000) of the text box center on screen."),
                "y" to prop("INTEGER", "Normalized Y coordinate (0-1000) of the text box center on screen."),
                "target_input_name" to prop("STRING", "Optional name or hint of the input field (e.g., 'What do you want to create', 'Search')."),
                "submit" to prop("BOOLEAN", "Whether to submit or press enter after typing.")),
            listOf("text"))
        add(this, "scroll_screen",
            "Scrolls the active screen in a given direction to reveal elements that are offscreen. Supports gentle line-by-line scrolling for inspecting photos and lists.",
            mapOf("direction" to prop("STRING", "Direction to scroll: 'down', 'up', 'left', or 'right'."),
                "distance" to prop("STRING", "Optional scroll distance: 'small' (gentle line-by-line scroll), 'medium' (half screen), or 'large' (full page). Defaults to 'small'.")),
            listOf("direction"))
        add(this, "press_key",
            "Executes system-level navigation gestures: 'back', 'home', or 'recents'.",
            mapOf("key" to prop("STRING", "The system action: 'back', 'home', or 'recents'.")), listOf("key"))
        add(this, "task_completed",
            "Call this tool only after the user's requested task is visibly confirmed complete. Do not call it right after typing into a search bar; when searching for a chat or file, first open the matching result and verify the resulting screen.",
            mapOf("summary" to prop("STRING", "Brief summary of what was completed.")), listOf("summary"))
        add(this, "inspect_screen",
            "Reads the foreground app, screen title, and accessible UI elements (text, buttons, tabs). This tool returns accessibility text, not a visual image. Only claim live visual access when Screen Share is confirmed active and a recent captured frame has been received.")
    }

    private fun looksLikeYouTubePlayIntent(query: String): Boolean {
        val q = query.trim().lowercase(java.util.Locale.ROOT)
        if (q.isBlank()) return false
        return q.startsWith("play ") ||
            q in setOf("play", "video", "play video", "a video", "song", "play song", "a song", "music") ||
            q.endsWith(" chalao") || q.endsWith(" bajao")
    }

    private fun stripLeadingPlay(query: String): String =
        query.replace(Regex("(?i)^play\\s+"), "").trim().ifBlank { query.trim() }

    /**
     * Converts an original ELITE CAM call into the repo-internal executor
     * contract without changing the user's arguments or widening permissions.
     */
    fun normalize(name: String, args: JSONObject): Pair<String, JSONObject> {
        val out = JSONObject(args.toString())
        return when (name) {
            "send_whatsapp_message" -> "whatsapp_draft" to out.apply {
                if (!has("target")) put("target", optString("recipient_name"))
                if (!has("recipient_label")) put("recipient_label", optString("recipient_name"))
            }
            "whatsapp_call" -> "whatsapp_call" to out.apply {
                if (!has("target")) put("target", optString("recipient_name"))
                if (!has("recipient_label")) put("recipient_label", optString("recipient_name"))
                if (!has("video")) put("video", optString("call_type", "voice").equals("video", true))
            }
            "call_contact" -> "dial_contact" to JSONObject().apply {
                put("contact_or_number", out.optString("contact_name"))
            }
            "search_in_chrome" -> "browser_search" to out
            "builtin_chrome_search" -> "live_web_search" to out
            "search_and_play_youtube" -> "youtube_play" to out.apply {
                put("query", stripLeadingPlay(optString("query")))
            }
            // Original ELITE CAM reroutes a play-intent search to immediate playback.
            "search_youtube" -> if (looksLikeYouTubePlayIntent(out.optString("query")))
                "youtube_play" to out.apply { put("query", stripLeadingPlay(optString("query"))) }
            else "youtube_search" to out
            "media_playback_control" -> "media_control" to out.apply {
                put("action", optString("action").lowercase(java.util.Locale.ROOT))
            }
            "set_volume" -> "set_volume_action" to out
            "set_brightness" -> if (out.has("percent") && !out.has("action") && !out.has("percentage"))
                "set_brightness" to out
            else "set_brightness_action" to out
            "set_flashlight" -> "toggle_flashlight" to out
            "go_to_background" -> "go_background" to out
            "youtube_accessibility_action" -> "youtube_accessibility_action" to out.apply {
                put("action", optString("action").lowercase(java.util.Locale.ROOT))
            }
            "press_key" -> "press_key" to out
            "open_website" -> {
                if (!out.has("urls") && out.optString("query").isNotBlank()) {
                    out.put("urls", JSONArray().put(out.optString("query")))
                }
                "open_website" to out
            }
            else -> name to out
        }
    }
}

/** Only explicit, bounded utterances may cause a local device action. */
internal object DirectDeviceCommand {
    data class Action(val tool: String, val argument: Any? = null)
    val liveHardwareTools = setOf("toggle_flashlight", "set_media_volume", "adjust_media_volume", "get_battery_status",
        "set_brightness", "adjust_brightness", "media_control", "set_volume_action", "set_brightness_action",
        "set_auto_rotation", "set_adaptive_brightness", "set_screen_timeout", "set_torch_strength", "get_torch_status",
        "set_ring_volume", "set_alarm_volume", "get_audio_levels", "get_playback_status", "seek_media", "get_media_queue", "get_audio_output",
        "set_fixed_rotation", "vibrate_once", "get_vibrator_status",
        "get_ringer_status", "get_dnd_status", "get_communication_audio", "get_display_status", "get_radio_status", "get_oem_restriction_status",
        "get_doze_status", "get_app_standby_status", "get_thermal_status", "get_network_metering_status", "get_notification_readiness",
        "get_sensor_sample", "get_usb_host_status")
    val liveForegroundTools = setOf("open_app", "set_alarm", "set_timer", "open_system_settings", "open_website",
        "browser_search", "youtube_search", "youtube_play", "youtube_fullscreen", "go_background", "navigate_device",
        "scroll_screen", "open_app_instance", "youtube_subscribe", "youtube_first_result", "youtube_like",
        "youtube_skip_ad", "youtube_open_channel", "inspect_screen", "press_key", "open_app_info", "get_app_version",
        "get_app_package", "get_app_permissions", "get_app_install_details", "get_app_signing_certificate", "get_app_splits", "social_feed_control")
    val ordinaryTools = liveHardwareTools + liveForegroundTools

    /** Exact, low-risk commands use the local backend before general AI routing. */
    internal fun priorityLocalCommand(raw: String): Boolean {
        val plan = parsePlan(raw) ?: return false
        // The existing explicit ordinary-tool policy is the single source of
        // truth; do not maintain a narrower, drifting fast-path allowlist.
        return plan.isNotEmpty() && plan.all { it.tool in ordinaryTools }
    }

    /** Only previously recognized, exact local hardware/navigation requests may
     * finish dispatch after network loss. This is not an offline speech recognizer. */
    internal fun connectionIndependentLocalCommand(raw: String): Boolean {
        val plan = parsePlan(raw) ?: return false
        return plan.isNotEmpty() && plan.all { action ->
            action.tool in setOf("toggle_flashlight", "set_media_volume", "adjust_media_volume",
                "get_battery_status", "set_brightness", "adjust_brightness", "open_app",
                "open_app_instance", "open_system_settings", "navigate_device", "scroll_screen",
                "set_alarm", "set_timer") ||
                (action.tool == "social_feed_control" && action.argument in
                    setOf("start", "stop", "resume", "faster", "slower"))
        }
    }

    // Explicit screen mutations still use the existing foreground and biometric
    // authorization path, not the ordinary background-device allowlist.
    internal fun foregroundDirectScreenCommand(raw: String): Boolean =
        parsePlan(raw)?.singleOrNull()?.tool in setOf("click_ui_element", "type_text", "edit_focused_text")

    /** Confirmed ordinary actions hand off to the existing local route; the native
     * tool validator and attempted-tool replay guard remain unchanged. */
    internal fun priorityLiveHandoff(raw: String): Boolean =
        priorityLocalCommand(raw) || foregroundDirectScreenCommand(raw)

    /** No app launch, screen access, private data, communications or model-proposed tool calls. */
    internal fun lockedHardwareAction(raw: String): Action? {
        val action = parsePlan(raw)?.singleOrNull() ?: return null
        return when (action.tool) {
            "toggle_flashlight" -> action.takeIf { it.argument is Boolean }
            "set_media_volume" -> action.takeIf { (it.argument as? Int)?.let { value -> value in 0..100 } == true }
            "adjust_media_volume" -> action.takeIf { it.argument in setOf("up", "down") }
            else -> null
        }
    }
    val explicitCommunicationTools = setOf("dial_contact", "send_sms", "whatsapp_draft", "whatsapp_call")
    val sensitiveTools = explicitCommunicationTools + setOf("whatsapp_delete", "reply_notification", "run_routine")
    val foregroundScreenTools = setOf("click_ui_element", "type_text", "task_completed", "youtube_accessibility_action", "app_management", "open_app_deep_link", "get_app_components", "edit_focused_text", "workflow_control")
    val explicitAllowedTools = ordinaryTools + sensitiveTools + foregroundScreenTools
    data class Sms(val target: String, val message: String)
    data class Alarm(val hour24: Int, val minute: Int, val tomorrow: Boolean = false)
    data class AppInstance(val label: String, val number: Int)
    data class AppManagement(val label: String, val operation: String)
    data class AppDeepLink(val label: String, val url: String)
    data class DeleteMessage(val target: String, val everyone: Boolean)
    data class Draft(val target: String, val message: String, val typingOnly: Boolean = false, val explicitSend: Boolean = false)
    data class NotificationReply(val sender: String, val message: String)
    data class WhatsAppCall(val target: String, val video: Boolean, val appNumber: Int? = null)
    fun confirmation(raw: String): Boolean? = when (raw.trim().lowercase(java.util.Locale.ROOT).trimEnd('.', '!', '?').trim()) {
        "yes", "yeah", "yup", "send", "send it", "confirm", "do it", "sure", "okay", "go ahead", "please send",
        "haan", "haanji", "kardo", "theek hai", "avunu", "sare", "chey", "aamaa", "sari", "ho", "thik ache", "thik ahe",
        "kar da", "kar do", "అవును", "సరే", "పంపించు" -> true
        "no", "nope", "cancel", "don't", "dont", "never mind", "stop", "abort", "nahi", "mat karo", "ruko",
        "vaddu", "oddu", "vendaam", "nako", "thamba", "naahi", "mat kara", "వద్దు", "ఆపు", "క్యాన్సిల్" -> false
        else -> null
    }
    /** User-edited, manual-only routine. Validate the entire sequence before storing it. */
    internal fun macroSteps(raw: String): List<Action>? {
        if (raw.length !in 3..400 || raw.any { it.isISOControl() }) return null
        val parts = raw.split(';').map { it.trim() }
        if (parts.size !in 1..4 || parts.any { it.isBlank() }) return null
        val steps = parts.map { parse(it) ?: return null }
        if (steps.any { action ->
            when (action.tool) {
                "toggle_flashlight" -> action.argument !is Boolean
                "set_media_volume", "set_brightness" -> (action.argument as? Int)?.let { it !in 0..100 } != false
                else -> true
            }
        } || steps.map { it.tool }.distinct().size != steps.size) return null
        return steps
    }

    internal fun validMacroName(raw: String): Boolean =
        Regex("""[\p{L}\p{M}\p{N} _.-]{1,60}""").matches(raw.trim()) &&
            raw.trim().any { it.isLetterOrDigit() }

    fun parsePlan(raw: String): List<Action>? {
        if (raw.length > 400) return null
        parse(raw)?.let { return listOf(it) }
        val parts = raw.trim().split(Regex("(?i)\\s+(?:and then|then|and|తర్వాత|తరువాత|ఆ తర్వాత|మరియు)\\s+"))
        if (parts.size !in 2..4) return null
        val actions = parts.map { parse(it) ?: return null }
        // Only bounded, independently parsed, non-sensitive action sequences.
        // Never split a contact/message payload into an executable chain.
        val chainTools = liveHardwareTools + setOf("open_app", "open_app_instance", "youtube_search",
            "youtube_play", "browser_search", "open_website", "set_alarm", "set_timer", "open_system_settings")
        if (actions.any { it.tool !in chainTools }) return null
        return actions
    }
    private fun parseEliteCommand(q: String, original: String): Action? {
        val brightness = "(?:screen )?(?:brightness|బ్రైట్నెస్|బ్రైట్‌నెస్)"
        val percent = "(\\d{1,3}|zero|mute|min|minimum|lowest|silence|nil|off|ten|twenty|twenty five|quarter|thirty|forty|fifty|half|sixty|seventy|seventy five|eighty|ninety|hundred|full|max|maximum|highest|సగం)"
        fun number(value: String): Int? = value.toIntOrNull()?.takeIf { it in 0..100 } ?: when (value) {
            "zero", "mute", "min", "minimum", "lowest", "silence", "nil", "off" -> 0
            "ten" -> 10; "twenty" -> 20; "twenty five", "quarter" -> 25; "thirty" -> 30
            "forty" -> 40; "fifty", "half", "సగం" -> 50; "sixty" -> 60; "seventy" -> 70
            "seventy five" -> 75; "eighty" -> 80; "ninety" -> 90
            "hundred", "full", "max", "maximum", "highest" -> 100
            else -> null
        }
        val b = Regex("^(?:(?:set|make|turn|put|bring) )?(?:the )?$brightness\\s*(?:to |at |is |ko |=\\s*)?$percent\\s*(?:%|percent|karo|శాతం)?(?: చేయి| పెట్టు)?$").matchEntire(q)
        if (b != null) return number(b.groupValues[1])?.let { Action("set_brightness", it) }
        if (q in setOf("brightness up chey", "brightness penchey", "బ్రైట్‌నెస్ పెంచు", "బ్రైట్నెస్ అప్ చెయ్", "increase brightness","brightness up","raise brightness","turn up brightness","more brightness","brighter","screen brighter","make it brighter","brightness badhao","brightness badha do","light badhao","బ్రైట్నెస్ పెంచు","బ్రైట్నెస్ పెంచండి","brightness penchu","brightness penchandi","బ్రైట్నెస్ కొంచెం పెంచు","బ్రైట్నెస్ పెంచేయ్")) return Action("adjust_brightness","up")
        if (q in setOf("brightness down chey", "brightness tagginchey", "బ్రైట్‌నెస్ తగ్గించు", "బ్రైట్నెస్ డౌన్ చెయ్", "lower brightness","less brightness","turn down brightness","brightness down","reduce brightness","dim the screen","screen dimmer","make it dimmer","light kam","light kam karo","dim brightness","brightness kam","brightness kam karo","dimmer","decrease brightness","బ్రైట్నెస్ తగ్గించు","బ్రైట్నెస్ తగ్గించండి","brightness tagginchu","brightness tagginchandi","బ్రైట్నెస్ కొంచెం తగ్గించు","బ్రైట్నెస్ తగ్గించేయ్")) return Action("adjust_brightness","down")
        if (q in setOf("brightest","maximum brightness","max brightness","full brightness")) return Action("set_brightness",100)
        if (q in setOf("dimmest","lowest brightness","min brightness","minimum brightness")) return Action("set_brightness",0)
        val vol = Regex("^(?:(?:set|make|turn|put) )?(?:the )?(?:media )?(?:volume|sound|వాల్యూమ్|సౌండ్)\\s*(?:to |at |ko )?$percent\\s*(?:%|percent|karo|శాతం)?(?: చేయి| పెట్టు)?$").matchEntire(q)
        if (vol != null) return number(vol.groupValues[1])?.let { Action("set_media_volume", it) }
        if (q in setOf("sound up","crank up","up the volume","volume badha do","make it louder","raise the volume","audio up","volume badhao","raise volume","awaz badhao","turn up volume","volume increase","awaz badha do","pump up the volume","more volume","louder")) return Action("adjust_media_volume","up")
        if (q in setOf("sound down","lower the volume","volume kam karo","make it quieter","lower volume","audio down","volume kam","turn down volume","volume decrease","less volume","quieter","softer")) return Action("adjust_media_volume","down")
        val media = when (q) {
            "pause", "pause music", "pause song", "pause playback", "pause video", "పాట ఆపు" -> "pause"
            "resume", "resume music", "resume playback", "continue playing", "play music", "play song", "play", "పాట ప్లే చేయి" -> "play"
            "next", "next song", "next track", "skip song", "skip to next", "తర్వాత పాట" -> "next"
            "previous", "previous song", "previous track", "last song", "go to previous", "ముందు పాట" -> "previous"
            "stop", "stop music", "stop song", "stop playback", "stop video", "stop playing", "పాట ఆపేయి", "వీడియో ఆపు" -> "stop"
            else -> null
        }
        if (media != null) return Action("media_control",media)
        // ELITE CAM's explicit subscribe, like, skip-ad, channel and first-result commands.
        if (Regex("^(?:subscribe|hit\\s+subscribe|click\\s+subscribe|press\\s+subscribe|subscribe\\s+to\\s+(?:this|the)\\s+channel|subscribe\\s+(?:karo|kardo|kar\\s+do)|youtube subscribe|సబ్స్క్రైబ్ చేయి)$").matches(q))
            return Action("youtube_subscribe")
        if (Regex("^(?:like|hit\\s+like|click\\s+like|press\\s+like|like\\s+(?:this|the)\\s+video|youtube like|లైక్ చేయి)$").matches(q))
            return Action("youtube_like")
        if (Regex("^(?:skip\\s+(?:the\\s+)?ad|skip\\s+ads?|youtube skip ad|ప్రకటన దాటవేయి)$").matches(q))
            return Action("youtube_skip_ad")
        if (Regex("^(?:open|go\\s+to)\\s+(?:the\\s+)?(?:youtube\\s+)?channel(?:\\s+page)?$|^(?:open\\s+channel|youtube channel)$").matches(q))
            return Action("youtube_open_channel")
        if (q in setOf("play first video","play the first video","open first youtube result","click first youtube result","play first youtube result","first video play karo")) return Action("youtube_first_result")
        if (q in setOf("inspect screen","inspect the screen","read my screen","read the screen","describe my screen",
                "what's on my screen","what is on my screen","what is on the screen","screen pe kya hai",
                "screen pe kya dikh raha hai","screen lo emi undi","screen chudu","నా స్క్రీన్లో ఏమి ఉంది",
                "స్క్రీన్ చూడు","స్క్రీన్ను చూడు","స్క్రీన్ వివరించు")) return Action("inspect_screen")
        val clone = Regex("^(?:open|launch) (?:the )?([\\p{L}\\p{M}\\p{N} ._-]{1,60}?) (?:app |instance |clone |number )?(1|2|one|two|first|second)$").matchEntire(q)
        val regionalClone = Regex(
            """^([\p{L}\p{M}\p{N} ._-]{1,60}?) (1|2) (?:open chey|open cheyyi|ఓపెన్ చేయి|తెరువు)$"""
        ).matchEntire(q)
        if (regionalClone != null) {
            val label = SmartActionPolicy.canonicalAppLabel(regionalClone.groupValues[1])
            if (!Regex("""\b(and|then|or|not|delete|send|pay|if)\b""").containsMatchIn(label))
                return Action("open_app_instance",
                    AppInstance(label,regionalClone.groupValues[2].toInt()))
        }
        if (clone != null) {
            val label = SmartActionPolicy.canonicalAppLabel(clone.groupValues[1].trim())
            if (label.isNotBlank() && !Regex("\\b(and|then|or|not|delete|send|pay|if)\\b").containsMatchIn(label))
                return Action("open_app_instance",AppInstance(label,if(clone.groupValues[2] in setOf("2","two","second")) 2 else 1))
        }
        val delEveryone = Regex("^delete\\s+(?:the\\s+)?(?:last\\s+|my\\s+|that\\s+)?(?:whatsapp\\s+)?message(?:\\s+(?:on|from|in)\\s+whatsapp)?\\s*(?:from|for)\\s+everyone(?:\\s+(?:to|for|from)\\s+([\\p{L}\\p{M}\\p{N}+ .()-]{1,80}))?$").matchEntire(q)
        if (delEveryone != null) return Action("whatsapp_delete",DeleteMessage(delEveryone.groupValues[1].trim(),true))
        val delMine = Regex("^delete\\s+(?:the\\s+)?(?:last\\s+|my\\s+|that\\s+)?(?:whatsapp\\s+)?message(?:\\s+(?:on|from|in)\\s+whatsapp)?(?:\\s+for me)?(?:\\s+(?:to|for)\\s+([\\p{L}\\p{M}\\p{N}+ .()-]{1,80}))?$").matchEntire(q)
        if (delMine != null) return Action("whatsapp_delete",DeleteMessage(delMine.groupValues[1].trim(),false))
        if (Regex("^(?:(?:make it|go|make) )?full\\s*screen(?: mode| karo| kardo| kar do)?$").matches(q) ||
            Regex("^(?:expand|maximi[sz]e) (?:the )?(?:video|screen|player)$").matches(q) ||
            q in setOf("youtube fullscreen","youtube full screen","ఫుల్ స్క్రీన్ చేయి")) return Action("youtube_fullscreen")
        if (q in setOf("go to background","go background","go in background","go in the background","minimize","minimize (?:jarvis|jervis)","hide (?:jarvis|jervis)","go to home screen","background me jao","background mein jao","background ki vellu","background po","background ch jao","background la ja","background e jao","send to background","go to sleep","sleep (?:jarvis|jervis)","enter standby","standby mode","so jao","paduko","sleep","బ్యాక్ గ్రౌండ్ లోకి వెళ్ళు")) return Action("go_background")
        if (q in setOf("open camera app", "launch camera app",
            "camera open chey", "camera open cheyyi",
            "కెమెరా తెరువు", "కెమెరా ఓపెన్ చేయి",
            "ఫోటో తీయాలి"))
            return Action("open_app", "camera")

        if (q in setOf("open gallery app", "gallery open chey",
            "gallery open cheyyi", "గ్యాలరీ తెరువు",
            "గ్యాలరీ ఓపెన్ చేయి"))
            return Action("open_app", "gallery")

        val direction = when(q) {
            "scroll paiki", "scroll up chey", "scroll up cheyyi", "స్క్రోల్ పైకి చేయి", "పైకి స్క్రోల్ చేయి",
            "పైకి స్క్రోల్ చెయ్", "స్క్రోల్ పైకి చెయ్", "scroll up cheyi" -> "up"
            "scroll kindaki", "scroll down chey", "scroll down cheyyi", "స్క్రోల్ కిందకి చేయి", "కిందకి స్క్రోల్ చేయి",
            "కిందికి స్క్రోల్ చేయి", "కిందికి స్క్రోల్ చెయ్", "కిందకి స్క్రోల్ చెయ్", "స్క్రోల్ కిందకి చెయ్", "స్క్రోల్ కిందికి చెయ్", "scroll down cheyi" -> "down"
            "ఎడమకు స్క్రోల్ చేయి", "scroll edamaki" -> "left"
            "కుడికి స్క్రోల్ చేయి", "scroll kudiki" -> "right"
            else -> null
        }
        if (direction != null)
            return Action("scroll_screen", direction)
        val scrollWithDistance = Regex("^(?:scroll|swipe) (up|down|left|right)(?: (a little|a bit|small|slowly|gently|medium|large|full page|one page))?$").matchEntire(q)
        if (scrollWithDistance != null) {
            val dir = scrollWithDistance.groupValues[1]
            val size = when (scrollWithDistance.groupValues[2]) {
                "medium" -> "medium"
                "large", "full page", "one page" -> "large"
                "a little", "a bit", "small", "slowly", "gently" -> "small"
                else -> ""
            }
            return Action("scroll_screen", if (size.isBlank()) dir else "$dir:$size")
        }

        val nav = when(q) {
            "go home","home screen","press home","home ki vellu","home screen ki vellu","home chey","హోమ్‌కి వెళ్ళు","హోమ్కి వెళ్ళు","హోమ్కి వెళ్లు","హోమ్ కి వెళ్ళు","హోమ్ కి వెళ్లు","హోమ్ స్క్రీన్ కి వెళ్ళు","హోమ్ స్క్రీన్ కి వెళ్లు","హోమ్ చేయి" -> "home"
            "go back","press back","back","back ki vellu","back chey","back cheyyi","వెనక్కి వెళ్ళు","వెనక్కి వెళ్లు","బ్యాక్ చేయి" -> "back"
            "open recent apps","recent apps","recents","press recents","రీసెంట్ యాప్స్ తెరువు" -> "recents"
            "open notifications","show notifications","నోటిఫికేషన్స్ తెరువు","నోటిఫికేషన్స్ ఓపెన్ చేయి" -> "notifications"
            "open quick settings","show quick settings","quick settings","క్విక్ సెట్టింగ్స్ తెరువు","క్విక్ సెట్టింగ్స్ ఓపెన్ చేయి" -> "quick_settings"
            "toggle split screen","టాగుల్ స్ప్లిట్ స్క్రీన్","స్ప్లిట్ స్క్రీన్ టాగుల్ చేయి" -> "split_screen"
            else -> null
        }
        if (nav != null) return Action("navigate_device",nav)
        if (q in setOf("scroll up","scroll down","scroll left","scroll right")) return Action("scroll_screen",q.substringAfter("scroll "))
        // Restricted network and power controls use Android's owner-visible settings.
        // Opening a settings page does not imply the setting itself was changed.
        val section = Regex("^(?:open|launch) (wifi|wi-fi|internet|bluetooth|display|brightness|sound|volume|battery|accessibility|general|airplane mode|vpn|mobile network|data usage|battery saver|nfc|installed apps|default apps|keyboard|date and time|language|storage|security|privacy|location|notification access|usage access|modify system|printing|cast|sync|captions|night display) settings$").matchEntire(q)
        if (section != null) return Action("open_system_settings",section.groupValues[1])
        val extraSettings = mapOf(
            "ఎయిర్‌ప్లేన్ మోడ్ సెట్టింగ్స్ ఓపెన్ చేయి" to "airplane mode",
            "వీపీఎన్ సెట్టింగ్స్ ఓపెన్ చేయి" to "vpn",
            "మొబైల్ నెట్‌వర్క్ సెట్టింగ్స్ ఓపెన్ చేయి" to "mobile network",
            "డేటా యూసేజ్ సెట్టింగ్స్ ఓపెన్ చేయి" to "data usage",
            "బ్యాటరీ సేవర్ సెట్టింగ్స్ ఓపెన్ చేయి" to "battery saver",
            "ఎన్ఎఫ్‌సీ సెట్టింగ్స్ ఓపెన్ చేయి" to "nfc",
            "కీబోర్డ్ సెట్టింగ్స్ ఓపెన్ చేయి" to "keyboard"
        )
        extraSettings.entries.firstOrNull { it.key.replace(Regex("[\\u200C\\u200D]"), "") == q }?.let {
            return Action("open_system_settings", it.value)
        }
        val regionalSettings = Regex("""^(wifi|wi-fi|వైఫై|వై ఫై|bluetooth|బ్లూటూత్|బ్లూటూతు) (?:settings|సెట్టింగ్స్|సెట్టింగులు) (?:open chey|open cheyyi|open cheyi|ఓపెన్ చెయ్|ఓపెన్ చేయి|తెరువు|తెరవండి)$""").matchEntire(q)
        if (regionalSettings != null) return Action("open_system_settings", if (regionalSettings.groupValues[1] in setOf("bluetooth", "బ్లూటూత్", "బ్లూటూతు")) "bluetooth" else "wifi")
        if (q in setOf("open settings","launch settings","సెట్టింగ్స్ ఓపెన్ చేయి","సెట్టింగ్స్ తెరువు")) return Action("open_system_settings","general")
        // Generic explicit YouTube song requests select a public search topic, not a guessed personal preference.
        if (q in setOf("యూట్యూబ్ లో పాటలు పెట్టు", "యూట్యూబ్‌లో పాటలు పెట్టు", "యూట్యూబ్లో పాటలు పెట్టు",
                "యూట్యూబ్ లో పాట పెట్టు", "యూట్యూబ్‌లో పాట పెట్టు", "యూట్యూబ్లో పాట పెట్టు",
                "youtube lo song pettu", "youtube lo songs pettu", "play songs on youtube",
                "play music on youtube", "play a song on youtube"))
            return Action("youtube_play", if (q.startsWith("యూట్యూబ్") || q.startsWith("youtube lo")) "Telugu songs" else "songs")
        // Common spoken "open YouTube and play" is one native play operation.
        val openAndPlay = Regex(
            """^(?:యూట్యూబ్|youtube)\s+(?:ఓపెన్\s+చేసి|open\s+chesi|తెరిచి)\s+(.{1,140}?)\s+(?:ప్లే\s+(?:చేయి|చెయ్|చెయ్యి|చేయండి|చేసేయ్)|పెట్టు|play\s+(?:chey|cheyyi|cheyandi)|pettu)$""",
            RegexOption.IGNORE_CASE).matchEntire(original)
        if (openAndPlay != null) {
            val title = openAndPlay.groupValues[1].trim()
            val query = if (title.lowercase(java.util.Locale.ROOT) in setOf("నాకు ఒక పాట", "ఒక పాట", "oka song", "naku oka song", "నాకు పాట", "song")) "Telugu songs" else title
            return Action("youtube_play", query)
        }
        val teluguPlay = Regex(
            """^(.{1,160}?) (?:యూట్యూబ్‌లో|యూట్యూబ్లో|youtube lo) (?:ప్లే చేయి|ప్లే చెయ్|play chey|play cheyyi)$""",
            RegexOption.IGNORE_CASE).matchEntire(original)
        if (teluguPlay != null)
            return Action("youtube_play", teluguPlay.groupValues[1].trim())

        val teluguSearch = Regex(
            """^(.{1,160}?) (?:యూట్యూబ్‌లో|యూట్యూబ్లో|youtube lo) (?:సెర్చ్ చేయి|సెర్చ్ చెయ్|search chey|search cheyyi)$""",
            RegexOption.IGNORE_CASE).matchEntire(original)
        if (teluguSearch != null)
            return Action("youtube_search", teluguSearch.groupValues[1].trim())

        val regionalYouTubePlay = Regex(
            """^(?:యూట్యూబ్‌లో|యూట్యూబ్లో|యూట్యూబ్ లో|youtube lo) (.{1,140}?) (?:పాట పెట్టు|పాట ప్లే చేయి|ప్లే చేయి|ప్లే చెయ్|play chey|play cheyyi|song pettu|song play chey)$""",
            RegexOption.IGNORE_CASE).matchEntire(original)
        if (regionalYouTubePlay != null)
            return Action("youtube_play", regionalYouTubePlay.groupValues[1].trim())

        val youtubePlay = Regex("^play (?:on|in|from) youtube (.{1,160})$",RegexOption.IGNORE_CASE).matchEntire(original)
            ?: Regex("^play (.{1,160}) (?:on|in|from) youtube$",RegexOption.IGNORE_CASE).matchEntire(original)
            ?: Regex("^open youtube (?:and |& )?play (.{1,160})$",RegexOption.IGNORE_CASE).matchEntire(original)
            ?: Regex("^(.{1,160}?) (?:song |gana |video |track )?(?:play karo|play kardo|chalao|laga do|chala do|bajao|baja do)$",RegexOption.IGNORE_CASE).matchEntire(original)
        if (youtubePlay != null) return Action("youtube_play",youtubePlay.groupValues[1].trim())
        if (q in setOf("play my favorite song","play favorite song","play my favourite song","play favourite song")) return Action("youtube_play","my favorite song")
        val namedPlay = Regex("^(?:play|chalao|bajao) (?:a |the )?(?:song |video )?(.{1,160})$",RegexOption.IGNORE_CASE).matchEntire(original)
        if (namedPlay != null && q !in setOf("play music","play song","play video") &&
            namedPlay.groupValues[1].trim().lowercase(java.util.Locale.ROOT) !in setOf("something","anything","it","that","this","music","song","video","track"))
            return Action("youtube_play",namedPlay.groupValues[1].trim())
        val youtube = Regex("^(?:search (?:on |in )?youtube(?: for)?|youtube search(?: for)?) (.{1,160})$",RegexOption.IGNORE_CASE).matchEntire(original)
            ?: Regex("^search (?:for )?(.{1,160}) (?:on|in) youtube$",RegexOption.IGNORE_CASE).matchEntire(original)
            ?: Regex("^open youtube (?:and |& )?search (.{1,160})$",RegexOption.IGNORE_CASE).matchEntire(original)
            ?: Regex("^(.{1,160}) (?:youtube pe search karo|youtube search karo)$",RegexOption.IGNORE_CASE).matchEntire(original)
        if (youtube != null) return Action("youtube_search",youtube.groupValues[1].trim())
        val browser = Regex("^(?:search (?:on |in )?(?:chrome|google)(?: for)?|chrome search(?: for)?) (.{1,200})$",RegexOption.IGNORE_CASE).matchEntire(original)
            ?: Regex("^search (.{1,200}) (?:on|in) (?:chrome|google)$",RegexOption.IGNORE_CASE).matchEntire(original)
            ?: Regex("^(.{1,200}) (?:google karo|google pe search karo|chrome pe search karo)$",RegexOption.IGNORE_CASE).matchEntire(original)
        if (browser != null) return Action("browser_search",browser.groupValues[1].trim())
        val website = Regex("^(?:open website|open site|visit website|visit site|open url|navigate to|visit|open) (.{1,330})$",RegexOption.IGNORE_CASE).matchEntire(original)
        if (website != null) {
            val body = website.groupValues[1].trim()
            val parts = body.split(Regex("\\s*(?:,| and | then | మరియు )\\s*",RegexOption.IGNORE_CASE))
            if (parts.size in 1..4) {
                val urls = parts.map { publicWebsite(it) }
                if (urls.all { it != null }) return Action("open_website",urls.filterNotNull().distinct())
            }
        }
        // A typing request must never press Send, even when Accessibility is active.
        val typingMessage = Regex(
            """^(.{1,80}?)\s*(?:కి|కు| ki)\s+(?:whatsapp|వాట్సాప్)(?:లో| lo)?\s+(?:message|మెసేజ్|మెసేజి)\s+(?:టైప్ చేయి|టైప్ చెయ్|టైప్ చెయ్యి|type chey|type cheyyi|రాయి|రాయ్)\s*[:,-]?\s+(.{1,300})$""",
            RegexOption.IGNORE_CASE).matchEntire(original)
            ?: Regex("""^(?:type|draft|compose) (?:a )?(?:whatsapp )?message (?:to|for) (.{1,80}?)(?:\s+on whatsapp)?\s*:\s*(.{1,300})$""",
                RegexOption.IGNORE_CASE).matchEntire(original)
        if (typingMessage != null) return Action("whatsapp_draft", Draft(
            typingMessage.groupValues[1].trim(), typingMessage.groupValues[2].trim(), typingOnly = true))

        val regionalCall = Regex(
            """^([\p{L}\p{M}\p{N}+ ._-]{1,80}?) (?:కి|కు|ki) (?:whatsapp|వాట్సాప్) (video|voice|వీడియో|వాయిస్) (?:call chey|call cheyyi|కాల్ చేయి|కాల్ చెయ్)$""",
            RegexOption.IGNORE_CASE).matchEntire(original)
        if (regionalCall != null)
            return Action("whatsapp_call", WhatsAppCall(
                regionalCall.groupValues[1].trim(),
                regionalCall.groupValues[2].lowercase(java.util.Locale.ROOT)
                    in setOf("video","వీడియో")))

        val msg = Regex("^(?:send (?:a )?whatsapp message to|whatsapp message to|message on whatsapp to) ([^:\\n]{1,80}):\\s*(.{1,500})$",RegexOption.IGNORE_CASE).matchEntire(original)
            ?: Regex("^(?:whatsapp|message) (.{1,80}?) (?:on whatsapp )?(?:saying|message) (.{1,500})$",RegexOption.IGNORE_CASE).matchEntire(original)
            ?: Regex("^(?:send (?:a )?whatsapp message to|whatsapp message to|send whatsapp to|whatsapp to) ([\\p{L}\\p{M}\\p{N}+_-]{1,80}) (?:that |saying )?(.{1,500})$",RegexOption.IGNORE_CASE).matchEntire(original)
            ?: Regex("^([\\p{L}\\p{M}\\p{N}+_-]{1,80}) ko whatsapp (?:message|msg)?\\s*(?:bhejo|karo|bhej do)\\s*(.{1,500})$",RegexOption.IGNORE_CASE).matchEntire(original)
        if (msg != null) {
            val send = Regex("^(?:send (?:a )?whatsapp message to|send whatsapp to)\\s+", RegexOption.IGNORE_CASE)
                .containsMatchIn(original) ||
                Regex("""^[\p{L}\p{M}\p{N}+_-]{1,80} ko whatsapp (?:message|msg)?\s*(?:bhejo|bhej do)\s+""", RegexOption.IGNORE_CASE)
                    .containsMatchIn(original)
            if (send && !validExplicitMessage(msg.groupValues[1], msg.groupValues[2], 500)) return null
            return Action("whatsapp_draft", Draft(msg.groupValues[1].trim(), msg.groupValues[2].trim(),
                typingOnly = !send, explicitSend = send))
        }
        val wa = Regex("^(?:whatsapp (voice|video) call|(?:make (?:a )?)?(voice|video) call on whatsapp) (?:to )?(.{1,80})$",RegexOption.IGNORE_CASE).matchEntire(original)
        if (wa != null) return Action("whatsapp_call",WhatsAppCall(wa.groupValues[3].trim(),
            (wa.groupValues[1]+wa.groupValues[2]).equals("video",true)))
        val waVoice = Regex("^(?:whatsapp call(?: to)?|make a whatsapp call to) (.{1,80})$",RegexOption.IGNORE_CASE).matchEntire(original)
            ?: Regex("^call (.{1,80}) on whatsapp$",RegexOption.IGNORE_CASE).matchEntire(original)
            ?: Regex("^(.{1,80}) ko whatsapp call (?:karo|lagao|kardo)$",RegexOption.IGNORE_CASE).matchEntire(original)
        if (waVoice != null) return Action("whatsapp_call",WhatsAppCall(waVoice.groupValues[1].trim(),false))
        val dualCall = Regex("^(?:whatsapp|wa) ([12]) (voice|video) call (?:to )?(.{1,80})$",RegexOption.IGNORE_CASE).matchEntire(original)
            ?: Regex("^(voice|video) call (?:to )?(.{1,80}) on whatsapp ([12])$",RegexOption.IGNORE_CASE).matchEntire(original)
        if (dualCall != null) {
            val first = dualCall.groupValues[1]
            if (first in setOf("1","2")) {
                return Action("whatsapp_call", WhatsAppCall(
                    dualCall.groupValues[3].trim(),
                    dualCall.groupValues[2].equals("video", true),
                    first.toInt()))
            }
            return Action("whatsapp_call", WhatsAppCall(
                dualCall.groupValues[2].trim(),
                first.equals("video", true),
                dualCall.groupValues[3].toInt()))
        }
        val teluguCall = Regex("""^([\p{L}\p{M}\p{N}+ .()_-]{1,80}?)\s*(?:కి|కు| ki)\s+(?:కాల్|ఫోన్|call|phone)\s+(?:చేయి|చెయ్|చెయ్యి|చేయండి|చేసేయ్|chey|cheyyi|cheyandi)$""",
            RegexOption.IGNORE_CASE).matchEntire(original)
        if (teluguCall != null) return Action("dial_contact", teluguCall.groupValues[1].trim())
        val call = Regex("^(?:make (?:a )?(?:phone )?call to|phone call to|call(?: to)?|dial|phone) ([\\p{L}\\p{M}\\p{N}+ .()_-]{1,80})$",RegexOption.IGNORE_CASE).matchEntire(original)
            ?: Regex("^([\\p{L}\\p{M}\\p{N}+ .()_-]{1,80}) (?:ki call chey|call chey|కి కాల్ చేయి|కి ఫోన్ చేయి|ko call karo|ko call lagao|ko phone karo|ko phone lagao)$",RegexOption.IGNORE_CASE).matchEntire(original)
        if (call != null) {
            val target = call.groupValues[1].trim()
            if (target.lowercase(java.util.Locale.ROOT) !in setOf("him","her","them","someone","anyone","later","back") &&
                !Regex("\\b(and|then|or|not|after|before|if|whatsapp|video)\\b",RegexOption.IGNORE_CASE).containsMatchIn(target)) return Action("dial_contact",target)
        }
        return null
    }
    internal fun supportedAppLink(raw: String): String? {
        if (raw.length !in 9..300 || !raw.startsWith("https://", true) || raw.any { it.isWhitespace() || it.isISOControl() }) return null
        return runCatching {
            val uri = java.net.URI(raw)
            val host = uri.host ?: return null
            if (!uri.scheme.equals("https", true) || uri.userInfo != null || uri.port !in setOf(-1, 443) ||
                !host.contains('.') || host.all { it.isDigit() || it == '.' } ||
                host.endsWith(".local", true)) null else uri.toASCIIString()
        }.getOrNull()
    }

    private fun publicWebsite(raw: String): String? {
        val value = raw.trim().trimEnd(',', ';', '.', '!')
        val alias = when(value.lowercase(java.util.Locale.ROOT)) {
            "google flow","flow website","flow ai","flow" -> "https://flow.google.com"
            "chatgpt website","chatgpt site" -> "https://chatgpt.com"
            "canva website","canva site" -> "https://www.canva.com"
            "gemini website","gemini site" -> "https://gemini.google.com"
            "runway","runway website" -> "https://runwayml.com"
            "pika","pika website" -> "https://pika.art"
            "luma","luma website" -> "https://lumalabs.ai"
            "midjourney","midjourney website" -> "https://www.midjourney.com"
            "kling","kling website" -> "https://klingai.com"
            else -> value
        }
        val url = if (alias.startsWith("https://",true) || alias.startsWith("http://",true)) alias else "https://"+alias
        return runCatching {
            val uri = java.net.URI(url)
            val host = uri.host ?: return null
            if (uri.scheme.lowercase(java.util.Locale.ROOT) !in setOf("http","https") ||
                uri.userInfo != null || uri.port !in setOf(-1,80,443) ||
                !host.matches(Regex("(?i)(?:[a-z0-9-]+\\.)+(?:com|in|org|net|io|co|dev|app|ai|gov|edu|me|tech|info|online|xyz|site|store|cc|tv|uk|us|ca|de|fr|jp|cn|biz)"))) null else uri.toASCIIString()
        }.getOrNull()
    }

    // Separate a strictly parsed user command envelope from literal message data.
    // Recipient resolution, device unlock, runtime permissions and send checks remain in the executor.
    private fun validExplicitMessage(target: String, message: String, maximum: Int): Boolean {
        val recipient = target.trim()
        val body = message.trim()
        val lower = body.lowercase(java.util.Locale.ROOT)
        if (recipient.length !in 1..80 || body.length !in 1..maximum ||
            recipient.any { it.isISOControl() } || body.any { it.isISOControl() } ||
            !SmartActionPolicy.permits(recipient) ||
            !Regex("""[\p{L}\p{M}\p{N}+ ._()-]+""").matches(recipient) ||
            recipient.lowercase(java.util.Locale.ROOT) in setOf("him", "her", "them", "someone", "anyone") ||
            Regex("""(?i)\b(and|then|or|after|before|if)\b""").containsMatchIn(recipient) ||
            lower.contains("action_v1")) return false
        val cancel = lower.trimEnd('.', '!', '?', ' ', ':', ';')
        if (cancel in setOf("no", "stop", "cancel", "don't", "dont", "do not", "never",
                "వద్దు", "చేయకు", "చెయకు", "చెయ్యకు", "పంపకు", "పంపించకు", "ఆపు", "క్యాన్సిల్", "vaddu", "oddu") ||
            Regex("""^(?:please\s+)?(?:don't|dont|do not|never)\s+(?:send|message|text|sms|execute|do it)\b""").containsMatchIn(cancel) ||
            Regex("""^(?:వద్దు|పంపకు|పంపించకు|చేయకు|చెయ్యకు)(?:\s|$)""").containsMatchIn(cancel)) return false
        return true
    }

    private fun parseExplicitSms(raw: String): Action? {
        val text = raw.trim()
            .replace(Regex("^(?:(?:hey|hi|hello|ok|okay) )?(?:jarvis|jervis|friday)[, :]+|^service[, :]+", RegexOption.IGNORE_CASE), "")
            .replace(Regex("^(?:(?:హే|హేయ్|ఏ) )?(?:జార్విస్|జెర్విస్|ఫ్రైడే)[ ,:]+"), "")
            .replace(Regex("^(?:(?:can|could|would) you |please |just )+", RegexOption.IGNORE_CASE), "")
        val match = Regex("""^(?:send (?:an? )?sms to)\s+([^:\r\n]{1,80}):\s*(.{1,300})$""", RegexOption.IGNORE_CASE).matchEntire(text)
            ?: Regex("""^(?:send (?:an? )?sms to)\s+([\p{L}\p{M}\p{N}+ ._()-]{1,80}?)\s+saying\s+(.{1,300})$""", RegexOption.IGNORE_CASE).matchEntire(text)
            ?: Regex("""^([\p{L}\p{M}\p{N}+ ._()-]{1,80}?)\s+(?:ki|కి|కు)\s+(?:sms|ఎస్ఎంఎస్|ఎస్‌ఎంఎస్)\s+(?:pampu|పంపు|పంపించు)(?:\s*:\s*|\s+)(.{1,300})$""", RegexOption.IGNORE_CASE).matchEntire(text)
            ?: return null
        val target = match.groupValues[1].trim()
        val message = match.groupValues[2].trim()
        if (!validExplicitMessage(target, message, 300)) return null
        return Action("send_sms", Sms(target, message))
    }

    private fun parseExplicitWhatsApp(text: String): Action? {
        val match = Regex("""^([\p{L}\p{M}\p{N}+ ._()-]{1,80}?)\s*(?:కి|కు| ki)\s+(?:whatsapp|వాట్సాప్)(?:\s*లో| lo)?\s+(?:message|మెసేజ్|మెసేజి)\s+(?:పంపు|పంపించు|పంపేయ్|pampu)(?:\s*[:,-]\s*|\s+)(.{1,300})$""",
            RegexOption.IGNORE_CASE).matchEntire(text)
            ?: Regex("""^(?:send (?:a )?whatsapp message to|send whatsapp to)\s+([^:\r\n]{1,80}):\s*(.{1,500})$""", RegexOption.IGNORE_CASE).matchEntire(text)
            ?: return null
        val target = match.groupValues[1].trim()
        val message = match.groupValues[2].trim()
        if (!validExplicitMessage(target, message, 500)) return null
        return Action("whatsapp_draft", Draft(target, message, explicitSend = true))
    }

    /** Exact mixed-language time request. Do not translate arbitrary commands or discard dates. */
    internal fun parseMixedAlarm(core: String): Alarm? {
        val match = Regex("""^(?:(tomorrow|రేపు|repu)\s+)?(morning|ఉదయం|udayam|evening|సాయంత్రం|sayankalam)\s+(\d{1,2})(?::(\d{2}))?\s*(?:కి|కు|ki|ku)\s+(?:alarm|అలారం)\s+(?:పెట్టు|pettu|set\s+chey(?:i|yi)?)$""").matchEntire(core) ?: return null
        val hour = match.groupValues[3].toIntOrNull() ?: return null
        val minute = if (match.groupValues[4].isEmpty()) 0 else match.groupValues[4].toIntOrNull() ?: return null
        if (hour !in 1..12 || minute !in 0..59) return null
        val pm = match.groupValues[2] in setOf("evening", "సాయంత్రం", "sayankalam")
        return Alarm(hour % 12 + if (pm) 12 else 0, minute, match.groupValues[1].isNotEmpty())
    }

    /** ACTION_SET_ALARM cannot choose an arbitrary calendar date. Check next occurrence. */
    internal fun nextAlarmIsTomorrow(hour: Int, minute: Int, now: java.time.LocalTime): Boolean =
        hour in 0..23 && minute in 0..59 &&
            java.time.LocalTime.of(hour, minute).isBefore(now.truncatedTo(java.time.temporal.ChronoUnit.MINUTES))

    private fun parseExplicitAlarm(core: String): Action? {
        parseMixedAlarm(core)?.let { return Action("set_alarm", it) }
        val match = Regex("""^(?:set (?:an )?alarm (?:for|at)|alarm (?:for|at)|అలారం)\s+(\d{1,2})(?::(\d{2}))?\s*(am|pm)?(?:\s+(?:పెట్టు|pettu))?$""").matchEntire(core) ?: return null
        val hour = match.groupValues[1].toIntOrNull() ?: return null
        val minute = match.groupValues[2].toIntOrNull() ?: 0
        val meridiem = match.groupValues[3]
        if (minute !in 0..59) return null
        val hour24 = if (meridiem.isEmpty()) {
            if (match.groupValues[2].isEmpty() || hour !in 0..23) return null
            hour
        } else {
            if (hour !in 1..12) return null
            hour % 12 + if (meridiem == "pm") 12 else 0
        }
        return Action("set_alarm", Alarm(hour24, minute))
    }

    private fun eliteRegionalAlias(q: String): Action? {
        val command = q.replace(Regex("""^(?:సరే|okay|ok|sare)\s*[, ]\s*"""), "")
            .replace(Regex("""\s+(?:boss|బాస్)$"""), "").trim()
        when (command) {
            "torch chey", "torch cheyyi", "flashlight chey", "టార్చ్ చెయ్",
            "టార్చ్ చేయ్", "టార్చ్ చేయి", "ఫ్లాష్ లైట్ వేయి", "వెలుతురు కావాలి" ->
                return Action("toggle_flashlight", true)
            "torch aapey", "torch bandh", "టార్చ్ బంద్", "ఫ్లాష్ ఆపేయ్" ->
                return Action("toggle_flashlight", false)
            "వాల్యూం పెంచు", "శబ్దం పెంచు", "sound ekkuva chey", "volume ekkuva chey" ->
                return Action("adjust_media_volume", "up")
            "వాల్యూం తగ్గించు", "శబ్దం తగ్గించు", "sound takkuva chey", "volume takkuva chey" ->
                return Action("adjust_media_volume", "down")
            "వెలుతురు పెంచు", "బ్రైట్ నెస్ పెంచు", "brightness ekkuva chey" ->
                return Action("adjust_brightness", "up")
            "వెలుతురు తగ్గించు", "బ్రైట్ నెస్ తగ్గించు", "brightness takkuva chey" ->
                return Action("adjust_brightness", "down")
            "battery status", "check battery", "charge entha", "బ్యాటరీ స్టేటస్",
            "ఛార్జింగ్ ఎంత", "చార్జ్ ఎంత", "ఛార్జ్ ఎంత" -> return Action("get_battery_status")
            "back vellu", "బ్యాక్ వెళ్ళు", "బ్యాక్ వెళ్లు" -> return Action("navigate_device", "back")
            "home ki po", "హోమ్ స్క్రీన్" -> return Action("navigate_device", "home")
            "open recents", "recents open", "ఇటీవలి యాప్స్", "రీసెంట్స్" -> return Action("navigate_device", "recents")
            "notifications open", "notification panel", "నోటిఫికేషన్ ప్యానెల్", "నోటిఫికేషన్స్ ఓపెన్" ->
                return Action("navigate_device", "notifications")
            "wifi settings", "wifi open chey", "వైఫై తెరువు", "వై ఫై సెట్టింగ్స్" ->
                return Action("open_system_settings", "wifi")
            "bluetooth settings", "bluetooth open chey", "బ్లూటూత్ తెరువు", "బ్లూ టూత్ సెట్టింగ్స్" ->
                return Action("open_system_settings", "bluetooth")
            "hotspot settings", "హాట్ స్పాట్ సెట్టింగ్స్" -> return Action("open_system_settings", "internet")
        }
        // Only the known ELITE CAM app names may use shorthand like "start" or
        // bare Telugu imperatives; other apps retain the explicit launch grammar.
        val known = setOf("youtube", "whatsapp", "instagram", "chrome", "camera",
            "gallery", "photos", "phone", "dialer", "messages", "settings")
        val verb = "(?:start|open|launch|theruvu|teruvu|chey|cheyi|cheyyi|చెయ్|చేయ్|చేయి|తెరువు|స్టార్ట్|ఓపెన్)"
        val target = (Regex("^$verb (.+)$").matchEntire(command)?.groupValues?.get(1)
            ?: Regex("^(.+?) $verb(?: (?:chey|cheyyi|చెయ్|చేయ్|చేయి))?$").matchEntire(command)?.groupValues?.get(1))
            ?.trim()?.let(SmartActionPolicy::canonicalAppLabel) ?: return null
        if (target !in known) return null
        return if (target == "settings") Action("open_system_settings", "general")
            else Action("open_app", target)
    }

    fun parse(raw: String): Action? {
        if (raw.length > 400) return null
        val original = raw.trim().trimEnd('.', '!', '?', ':', ';').trim()
            .replace(Regex("^(?:(?:hey|hi|hello|ok|okay) )?(?:jarvis|jervis|friday)[, :]+|^service[, :]+", RegexOption.IGNORE_CASE), "")
            .replace(Regex("^(?:(?:హే|హేయ్|ఏ) )?(?:జార్విస్|జెర్విస్|ఫ్రైడే)[ ,:]+"), "")
            .replace(Regex("^(?:(?:can|could|would) you |please |just )+", RegexOption.IGNORE_CASE), "")
        val q = raw.lowercase(java.util.Locale.ROOT).trim().trimEnd('.', '!', '?', ':', ';').trim()
            .replace(Regex("[\\u200C\\u200D]"), "")
            .replace(Regex("\\s+"), " ").replace(Regex("^(?:(?:hey|hi|hello|ok|okay) )?(?:jarvis|jervis|friday)[, :]+|^service[, :]+"), "")
        val normalizedDigits = q.map { ch ->
            if (ch in '\u0C66'..'\u0C6F') ('0'.code + (ch.code - '\u0C66'.code)).toChar() else ch
        }.joinToString("")
        val core = normalizedDigits.replace(Regex("^(?:(?:హే|హేయ్|ఏ) )?(?:జార్విస్|జెర్విస్|ఫ్రైడే)[ ,:]+"), "")
            .replace(Regex("^(?:(?:can|could|would) you |please |just )+"), "")
            .removeSuffix(" please").trim()
        // "Do not disturb" is the Android feature name, not a negated instruction.
        // Accept only these whole normalized commands; the general negation guard stays intact.
        when (core) {
            "do not disturb status" -> return Action("get_dnd_status")
            "open do not disturb access settings", "launch do not disturb access settings",
            "open dnd access settings", "launch dnd access settings" ->
                return Action("open_system_settings", "do not disturb access")
        }
        // Only these exact message grammars can treat negation inside the body as literal data.
        parseExplicitSms(raw)?.let { return it }
        parseExplicitWhatsApp(original)?.let { return it }
        if (!SmartActionPolicy.permits(core)) return null
        // Explicit visible label or focused text only; never infer coordinates or submit.
        val clickLabel = Regex("""^(?:click|tap) "([^"]{1,100})"$""", RegexOption.IGNORE_CASE)
            .matchEntire(original)?.groupValues?.get(1)?.trim()
        if (clickLabel != null) {
            if (clickLabel.isBlank() || clickLabel.any { it.isISOControl() } ||
                Regex("""(?i)\b(?:pay|transfer|purchase|buy|delete|send|install|allow|approve|confirm|password|otp|pin)\b|చెల్లించు|పంపు|తొలగించు""").containsMatchIn(clickLabel)) return null
            return Action("click_ui_element", clickLabel)
        }
        val focusedText = Regex("""^type "([^"]{1,300})"$""", RegexOption.IGNORE_CASE)
            .matchEntire(original)?.groupValues?.get(1)
        if (focusedText != null) {
            if (focusedText.isBlank() || focusedText.any { it.isISOControl() }) return null
            return Action("type_text", focusedText)
        }
        // Stop must be checked before start. Only exact user utterances are accepted.
        when (core) {
            "stop auto scroll", "stop auto scrolling", "stop scroll", "stop scrolling", "stop auto scroll now", "ఆటో స్క్రోల్ ఆపు", "స్క్రోల్ ఆపు", "ఆటో స్క్రోలింగ్ ఆపు", "స్క్రోలింగ్ ఆపేయ్", "స్క్రోలింగ్ ఆపు", "స్క్రోల్ ఆపేయ్", "ఆటో స్క్రోలింగ్ ఆపేయ్", "scroll aapu", "auto scroll aapu" -> return Action("social_feed_control", "stop")
            "auto scroll", "auto scrolling", "start auto scroll", "start auto scrolling", "auto scroll chey", "auto scrolling start chey", "ఆటో స్క్రోల్ చేయి", "ఆటో స్క్రోల్ చెయ్", "ఆటో స్క్రోలింగ్ స్టార్ట్ చేయి", "ఆటో స్క్రోలింగ్ స్టార్ట్ చెయ్", "ఆటో స్క్రోలింగ్ చేయి", "ఆటో స్క్రోలింగ్ చెయ్", "ఆటో స్క్రోల్ స్టార్ట్ చెయ్" -> return Action("social_feed_control", "start")
            "resume auto scroll", "resume auto scrolling", "continue auto scroll", "auto scroll resume", "ఆటో స్క్రోల్ మళ్ళీ మొదలు పెట్టు", "ఆటో స్క్రోలింగ్ కొనసాగించు" -> return Action("social_feed_control", "resume")
            "auto scroll faster", "faster auto scroll", "increase auto scroll speed", "ఆటో స్క్రోల్ స్పీడ్ పెంచు" -> return Action("social_feed_control", "faster")
            "auto scroll slower", "slower auto scroll", "decrease auto scroll speed", "ఆటో స్క్రోల్ స్పీడ్ తగ్గించు" -> return Action("social_feed_control", "slower")
            "next reel", "next short", "నెక్స్ట్ రీల్", "నెక్స్ట్ షార్ట్" -> return Action("social_feed_control", "next")
            "like this reel", "like this short", "ఈ రీల్ లైక్ చేయి", "ఈ షార్ట్ లైక్ చేయి" -> return Action("social_feed_control", "like")
            "close current app", "close this app", "exit current app", "ఈ యాప్ క్లోజ్ చేయి", "యాప్ క్లోజ్ చెయ్", "యాప్ క్లోజ్ చేయి" -> return Action("navigate_device", "home")
        }
        // Foreground-only text editing and workflow controls use the existing executor.
        val edit = Regex("""^replace text (.{1,200}?) with (.{1,200})$""", RegexOption.IGNORE_CASE).matchEntire(original)
        if (edit != null) {
            val from = edit.groupValues[1].trim()
            val to = edit.groupValues[2].trim()
            if (from.isBlank() || to.isBlank() || "->" in from || "->" in to ||
                from.any { it.isISOControl() } || to.any { it.isISOControl() }) return null
            return Action("edit_focused_text", "replace" to "$from->$to")
        }
        when (core) {
            "pause workflow" -> return Action("workflow_control", "pause")
            "resume workflow" -> return Action("workflow_control", "resume")
            "workflow status" -> return Action("workflow_control", "status")
            "take over workflow", "stop workflow" -> return Action("workflow_control", "takeover")
        }
        // Bounded media-session operations, no inferred track selection or private metadata.
        if (core in setOf("media queue status", "playback queue status", "మీడియా క్యూ స్టేటస్"))
            return Action("get_media_queue")
        if (core in setOf("audio output status", "media output status", "ఆడియో అవుట్‌పుట్ స్టేటస్".replace("\u200C", "").replace("\u200D", "")))
            return Action("get_audio_output")
        val seek = Regex("""^seek media to (\d{1,5}) seconds?$""").matchEntire(core)
            ?: Regex("""^మీడియా (\d{1,5}) సెకన్లకు జరుపు$""").matchEntire(core)
        if (seek != null) return seek.groupValues[1].toIntOrNull()?.takeIf { it in 0..86400 }?.let { Action("seek_media", it) }
        // Local audio policy observations; do not change DND, calls, or routes.
        if (core in setOf("ringer mode status", "ringer status", "రింగ్ మోడ్ స్టేటస్"))
            return Action("get_ringer_status")
        if (core in setOf("dnd status", "డీఎన్డీ స్టేటస్"))
            return Action("get_dnd_status")
        if (core in setOf("communication audio status", "call audio route status", "కాల్ ఆడియో స్టేటస్"))
            return Action("get_communication_audio")
        // Separate explicit ring/alarm requests from ordinary media volume.
        if (core in setOf("audio levels", "volume levels", "వాల్యూమ్ స్థాయిలు చెప్పు"))
            return Action("get_audio_levels")
        if (core in setOf("playback status", "media playback status", "మీడియా స్టేటస్ చెప్పు"))
            return Action("get_playback_status")
        val streamVolume = Regex("""^(?:set )?(ring|alarm) volume (?:to )?(\d{1,3})\s*(?:%|percent)$""").matchEntire(core)
            ?: Regex("""^(రింగ్|అలారం) వాల్యూమ్ (\d{1,3})\s*శాతం (?:పెట్టు|చేయి|చెయ్)$""").matchEntire(core)
        if (streamVolume != null) {
            val value = streamVolume.groupValues[2].toIntOrNull()?.takeIf { it in 1..100 } ?: return null
            return Action(if (streamVolume.groupValues[1] in setOf("ring", "రింగ్")) "set_ring_volume" else "set_alarm_volume", value)
        }
        // Inspect only an explicitly named installed application. No fuzzy match or mutation.
        val appInfoTarget = """([\p{L}\p{M}\p{N}][\p{L}\p{M}\p{N} ._-]{0,79})"""
        val management = Regex("^(force stop|clear cache for|update app|uninstall app|freeze app|unfreeze app|suspend app|resume app) $appInfoTarget$").matchEntire(core)
        if (management != null) {
            val target = management.groupValues[2].trim()
            if (Regex("""\b(and|then|or|not|after|before|if|delete|send|pay)\b""").containsMatchIn(target) ||
                listOf("తర్వాత", "తరువాత", "మరియు").any { it in target }) return null
            return Action("app_management", AppManagement(SmartActionPolicy.canonicalAppLabel(target), management.groupValues[1]))
        }
        val deepLink = Regex("^open app link in $appInfoTarget: (https://[^\\s]+)$", RegexOption.IGNORE_CASE).matchEntire(original)
        if (deepLink != null) {
            val target = deepLink.groupValues[1].trim()
            if (Regex("""\b(and|then|or|not|after|before|if|delete|send|pay)\b""", RegexOption.IGNORE_CASE).containsMatchIn(target)) return null
            val url = supportedAppLink(deepLink.groupValues[2]) ?: return null
            return Action("open_app_deep_link", AppDeepLink(SmartActionPolicy.canonicalAppLabel(target), url))
        }
        val components = Regex("^installed app components of $appInfoTarget$").matchEntire(core)
        val info = Regex("^open app info for $appInfoTarget$").matchEntire(core)
            ?: Regex("^$appInfoTarget యాప్ ఇన్ఫో ఓపెన్ చేయి$").matchEntire(core)
        val version = Regex("^installed app version of $appInfoTarget$").matchEntire(core)
            ?: Regex("^$appInfoTarget యాప్ వెర్షన్ చెప్పు$").matchEntire(core)
        val packageName = Regex("^installed app package of $appInfoTarget$").matchEntire(core)
            ?: Regex("^$appInfoTarget యాప్ ప్యాకేజ్ చెప్పు$").matchEntire(core)
        val permissions = Regex("^installed app permissions of $appInfoTarget$").matchEntire(core)
            ?: Regex("^$appInfoTarget యాప్ పర్మిషన్లు చెప్పు$").matchEntire(core)
        val installation = Regex("^installed app details of $appInfoTarget$").matchEntire(core)
            ?: Regex("^$appInfoTarget యాప్ వివరాలు చెప్పు$").matchEntire(core)
        val certificate = Regex("^installed app signing certificate of $appInfoTarget$").matchEntire(core)
        val splits = Regex("^installed app splits of $appInfoTarget$").matchEntire(core)
        val inspection = info ?: version ?: packageName ?: permissions ?: installation ?: certificate ?: splits ?: components
        if (inspection != null) {
            val target = inspection.groupValues[1].trim()
            if (Regex("""\b(and|then|or|not|after|before|if|delete|send|pay)\b""").containsMatchIn(target) ||
                listOf("తర్వాత", "తరువాత", "మరియు").any { it in target }) return null
            val tool = when {
                info != null -> "open_app_info"
                version != null -> "get_app_version"
                packageName != null -> "get_app_package"
                permissions != null -> "get_app_permissions"
                certificate != null -> "get_app_signing_certificate"
                splits != null -> "get_app_splits"
                components != null -> "get_app_components"
                else -> "get_app_install_details"
            }
            return Action(tool, SmartActionPolicy.canonicalAppLabel(target))
        }
        // Exact torch requests; no change to the locked-hardware allowlist.
        if (core in setOf("torch status", "flashlight status", "టార్చ్ స్టేటస్", "టార్చ్ స్టేటస్ చెప్పు"))
            return Action("get_torch_status")
        val strength = Regex("""^(?:set )?(?:torch|flashlight) (?:brightness|strength) (?:to )?([1-9][0-9]?)\s*(?:%|percent)$""").matchEntire(core)
            ?: Regex("""^టార్చ్ బ్రైట్నెస్ ([1-9][0-9]?)\s*శాతం (?:పెట్టు|చేయి|చెయ్)$""").matchEntire(core)
        if (strength != null) return Action("set_torch_strength", strength.groupValues[1].toInt())
        if (core in setOf("torch brightness 100%", "flashlight brightness 100%", "set torch brightness to 100%", "టార్చ్ బ్రైట్నెస్ 100 శాతం పెట్టు"))
            return Action("set_torch_strength", 100)
        // Bounded explicit hardware requests. No lock-screen expansion.
        if (core in setOf("vibrator status", "vibration hardware status", "వైబ్రేషన్ స్టేటస్"))
            return Action("get_vibrator_status")
        val vibration = Regex("""^vibrate (?:for )?(100|200|300|500|1000) (?:ms|milliseconds?)$""").matchEntire(core)
            ?: Regex("""^ఫోన్ (100|200|300|500|1000) మిల్లీసెకన్లు వైబ్రేట్ చేయి$""").matchEntire(core)
        if (vibration != null) return Action("vibrate_once", vibration.groupValues[1].toInt())
        when (core) {
            "set screen rotation to portrait", "screen rotation portrait", "స్క్రీన్ పోర్ట్రెయిట్ మోడ్ పెట్టు" ->
                return Action("set_fixed_rotation", "portrait")
            "set screen rotation to landscape", "screen rotation landscape", "స్క్రీన్ ల్యాండ్‌స్కేప్ మోడ్ పెట్టు".replace("\u200C", "") ->
                return Action("set_fixed_rotation", "landscape")
        }
        // Radio controls that require OS privileges are handed to native Settings.
        // Do not claim that opening a page actually changes a radio or connects a device.
        when (core) {
            "oem restriction status", "oem restriction detection", "background restriction status",
            "battery optimization status", "బ్యాక్గ్రౌండ్ పరిమితులు", "బ్యాటరీ ఆప్టిమైజేషన్ స్టేటస్" ->
                return Action("get_oem_restriction_status")
            "accelerometer reading", "accelerometer sample", "యాక్సిలరోమీటర్ రీడింగ్" -> return Action("get_sensor_sample", "accelerometer")
            "gyroscope reading", "gyroscope sample", "జైరోస్కోప్ రీడింగ్" -> return Action("get_sensor_sample", "gyroscope")
            "proximity sensor reading", "ప్రాక్సిమిటీ సెన్సార్ రీడింగ్" -> return Action("get_sensor_sample", "proximity")
            "ambient light reading", "లైట్ సెన్సార్ రీడింగ్" -> return Action("get_sensor_sample", "light")
            "usb host status", "usb devices status", "యూఎస్బీ స్టేటస్" -> return Action("get_usb_host_status")
            "doze status", "device idle mode status", "డోజ్ స్టేటస్" -> return Action("get_doze_status")
            "app standby bucket", "app standby status", "యాప్ స్టాండ్బై స్టేటస్" -> return Action("get_app_standby_status")
            "thermal throttling status", "thermal status", "థర్మల్ స్టేటస్" -> return Action("get_thermal_status")
            "network metering status", "metered network status", "మీటర్డ్ నెట్వర్క్ స్టేటస్" -> return Action("get_network_metering_status")
            "jarvis notification readiness", "jarvis notification permission status", "notification readiness", "notification permission status", "జార్విస్ నోటిఫికేషన్ స్టేటస్" -> return Action("get_notification_readiness")
            "wifi status", "wi-fi status", "airplane mode status", "radio status",
            "mobile data status", "వైఫై స్టేటస్", "ఎయిర్‌ప్లేన్ మోడ్ స్టేటస్".replace("\u200C", "") ->
                return Action("get_radio_status")
            "turn on wifi", "turn off wifi", "enable wifi", "disable wifi", "wifi on", "wifi off",
            "turn on wi-fi", "turn off wi-fi", "వైఫై ఆన్ చేయి", "వైఫై ఆఫ్ చేయి" ->
                return Action("open_system_settings", "wifi")
            "open saved wifi settings", "manage saved wifi networks", "open saved wi-fi settings" ->
                return Action("open_system_settings", "wifi")
            "turn on bluetooth", "turn off bluetooth", "enable bluetooth", "disable bluetooth",
            "bluetooth on", "bluetooth off", "connect bluetooth device", "disconnect bluetooth device",
            "pair bluetooth device", "బ్లూటూత్ ఆన్ చేయి", "బ్లూటూత్ ఆఫ్ చేయి" ->
                return Action("open_system_settings", "bluetooth")
            "turn on mobile data", "turn off mobile data", "mobile data on", "mobile data off",
            "మొబైల్ డేటా ఆన్ చేయి", "మొబైల్ డేటా ఆఫ్ చేయి" ->
                return Action("open_system_settings", "mobile network")
            "turn on airplane mode", "turn off airplane mode", "airplane mode on", "airplane mode off" ->
                return Action("open_system_settings", "airplane mode")
            "open hotspot settings", "open wifi hotspot settings", "turn on hotspot", "turn off hotspot",
            "open usb tethering settings", "enable usb tethering", "disable usb tethering",
            "open private dns settings", "open network recovery settings" ->
                return Action("open_system_settings", "internet")
            "connect vpn", "disconnect vpn", "manage vpn" -> return Action("open_system_settings", "vpn")
        }
        // Display diagnostics are read-only; protected controls use owner-visible settings.
        when (core) {
            "screen status", "screen power status", "screen refresh rate", "screen resolution",
            "display density", "battery saver status", "display status", "స్క్రీన్ స్టేటస్",
            "స్క్రీన్ రిఫ్రెష్ రేట్", "స్క్రీన్ రిజల్యూషన్", "బ్యాటరీ సేవర్ స్టేటస్" ->
                return Action("get_display_status")
            "open refresh rate settings", "open display density settings", "open screen resolution settings",
            "open screen timeout settings", "open adaptive brightness settings",
            "open auto rotation settings" -> return Action("open_system_settings", "display")
            "open extra dim settings" -> return Action("open_system_settings", "accessibility")
            "open night light settings", "నైట్ లైట్ సెట్టింగ్స్ తెరువు" ->
                return Action("open_system_settings", "night display")
        }
        // Exact display requests only; the locked-hardware allowlist is unchanged.
        when (core) {
            "auto rotate on", "auto rotation on", "enable auto rotation", "turn on auto rotate",
            "ఆటో రొటేషన్ ఆన్ చేయి", "ఆటో రొటేషన్ ఆన్ చెయ్" -> return Action("set_auto_rotation", true)
            "auto rotate off", "auto rotation off", "disable auto rotation", "turn off auto rotate",
            "ఆటో రొటేషన్ ఆఫ్ చేయి", "ఆటో రొటేషన్ ఆఫ్ చెయ్" -> return Action("set_auto_rotation", false)
            "adaptive brightness on", "enable adaptive brightness", "auto brightness on",
            "ఆటో బ్రైట్నెస్ ఆన్ చేయి", "ఆటో బ్రైట్నెస్ ఆన్ చెయ్" -> return Action("set_adaptive_brightness", true)
            "adaptive brightness off", "disable adaptive brightness", "auto brightness off",
            "ఆటో బ్రైట్నెస్ ఆఫ్ చేయి", "ఆటో బ్రైట్నెస్ ఆఫ్ చెయ్" -> return Action("set_adaptive_brightness", false)
        }
        val timeout = Regex("""^(?:set )?screen timeout (?:to )?(15|30|60|120) seconds?$""").matchEntire(core)
            ?: Regex("""^స్క్రీన్ టైమౌట్ (15|30|60|120) సెకన్లు (?:పెట్టు|చేయి|చెయ్)$""").matchEntire(core)
        if (timeout != null) return Action("set_screen_timeout", timeout.groupValues[1].toInt())
        parseExplicitAlarm(core)?.let { return it }
        // Explicit notification replies bind both the recipient and the body to this utterance.
        val reply = Regex("""^(?:reply to notification from|reply to notification by|notification reply to) (.{1,80}?):\s*(.{1,300})$""",
            RegexOption.IGNORE_CASE).matchEntire(original)
            ?: Regex("""^(.{1,80}?)\s*(?:కి|కు| ki)\s+(?:నోటిఫికేషన్|notification)\s+(?:రిప్లై చేయి|రిప్లై చెయ్|reply chey|reply cheyyi)\s*:\s*(.{1,300})$""",
                RegexOption.IGNORE_CASE).matchEntire(original)
        if (reply != null) return Action("reply_notification",
            NotificationReply(reply.groupValues[1].trim(), reply.groupValues[2].trim()))
        val routine = Regex("""^(?:run|start|execute) (?:routine|automation|macro) ([\p{L}\p{M}\p{N} ._-]{1,80})$""",
            RegexOption.IGNORE_CASE).matchEntire(original)
            ?: Regex("""^([\p{L}\p{M}\p{N} ._-]{1,80}) (?:రొటీన్|రూటీన్|routine|మ్యాక్రో) (?:రన్ చేయి|రన్ చెయ్|స్టార్ట్ చేయి|run chey|start chey)$""",
                RegexOption.IGNORE_CASE).matchEntire(original)
        if (routine != null) return Action("run_routine", routine.groupValues[1].trim())
        val extra = parseEliteCommand(core.trimEnd('?').trim(), original)
        if (extra != null) return extra
        // ELITE CAM-style short regional commands, bounded to an explicit whole
        // utterance. Do not restore the old substring-based action inference.
        eliteRegionalAlias(core)?.let { return it }
        val torch = "(?:flash[ -]?(?:light|lite)|flash|(?:torch|tourch|tarch)(?: light)?|light|batti|టార్చ్(?: లైట్)?|లైట్|ఫ్లాష్[ -]?లైట్|ఫ్లాష్[ -]?లైటు|ఫ్లాష్ లైటు|ఫ్లాష్‌లైట్|టార్చి)"
        val on = "(?:on|ఆన్|chalu)"; val off = "(?:off|ఆఫ్|bandh|band|బంద్|బండ్)"
        val suffix = "(?: (?:chey|cheyi|cheyyi|cheyu|chesey|cheyandi|karo|pannu|veyi|veyyi|చేయి|చెయ్|చేయ్|చెయ్యి|చేయండి|వేయి|వెయ్యి|వేసేయ్|వేయండి|చెయ్యండి|చేసేయ్|పెట్టు))?"
        val torchCommand = core.trimEnd('?').trim()
            .replace(Regex("\\btorch of chain\\b", RegexOption.IGNORE_CASE), "torch off")
            .replace(Regex("^(?:సరే|okay|ok|sare)\\s*[, ]\\s*"), "")
            .replace(Regex("^(?:నాకు|మాకు|naaku|naku)\\s+"), "")
            .replace(Regex("\\s+(?:boss|బాస్)$"), "").trim()
            .replace(Regex("^($torch)(?:\\s+(?:ని|ni)|ని)\\s+"), "$1 ")
        if (Regex("^(?:open|enable) (?:the )?$torch$suffix$").matches(torchCommand)) return Action("toggle_flashlight", true)
        if (Regex("^(?:close|disable) (?:the )?$torch$suffix$").matches(torchCommand)) return Action("toggle_flashlight", false)
        if (Regex("^(?:turn |switch )?$on (?:the )?$torch$suffix$").matches(torchCommand) || Regex("^(?:turn |switch )?(?:the )?$torch $on$suffix$").matches(torchCommand)) return Action("toggle_flashlight", true)
        if (Regex("^(?:turn |switch )?$off (?:the )?$torch$suffix$").matches(torchCommand) || Regex("^(?:turn |switch )?(?:the )?$torch $off$suffix$").matches(torchCommand)) return Action("toggle_flashlight", false)
        if (Regex("^$torch (?:jalao|chalu karo|chalu kar do|jwalao|veyi|వేయి|వెయ్యి|పెట్టు|వెలిగించు)$").matches(torchCommand)) return Action("toggle_flashlight", true)
        if (Regex("^$torch (?:band karo|bandh karo|band kar do|bujhao|nibhao|aapu|apey|aapey|aapeyyi|ఆపు|ఆపేయ్|ఆపెయ్|ఆపేయి|ఆర్పు|ఆర్పేయ్|ఆపండి)$").matches(torchCommand)) return Action("toggle_flashlight", false)
        val regionalLevel = Regex(
            """^(volume|sound|brightness|వాల్యూమ్|సౌండ్|బ్రైట్నెస్) (?:ni |ని )?(\d{1,3})\s*(?:%|percent|శాతం)?\s*(?:ki |కు )?(?:set chey|set cheyyi|pettu|పెట్టు|సెట్ చేయి|సెట్ చెయ్|చేయి|చెయ్)$"""
        ).matchEntire(core)
        if (regionalLevel != null) {
            val level = regionalLevel.groupValues[2].toIntOrNull()?.takeIf { it in 0..100 } ?: return null
            val tool = if (regionalLevel.groupValues[1] in setOf("brightness", "బ్రైట్నెస్")) "set_brightness" else "set_media_volume"
            return Action(tool, level)
        }
        val volume = Regex("^(?:set |change )?(?:media )?(?:volume|sound|వాల్యూమ్|సౌండ్) (?:to )?(\\d{1,3})\\s*(?:%|percent|శాతం)?$suffix$").matchEntire(core)
        if (volume != null) return volume.groupValues[1].toIntOrNull()?.takeIf { it in 0..100 }?.let { Action("set_media_volume", it) }
        if (core in setOf("mute", "mute volume", "volume mute", "volume zero", "volume silent", "volume mute chey", "sound mute chey", "volume mute cheyyi", "వాల్యూమ్ మ్యూట్ చెయ్", "వాల్యూమ్ మ్యూట్ చేయి", "సౌండ్ మ్యూట్ చెయ్", "సౌండ్ ఆఫ్ చెయ్", "వాల్యూమ్ ఆఫ్ చెయ్", "సౌండ్ బంద్ చెయ్")) return Action("set_media_volume", 0)
        if (core in setOf("volume max", "volume full", "maximum volume")) return Action("set_media_volume", 100)
        if (core in setOf("volume half", "volume medium", "half volume", "set volume to half", "వాల్యూమ్ సగం పెట్టు", "సౌండ్ సగం పెట్టు", "సౌండ్ సగం చేయి")) return Action("set_media_volume", 50)
        if (core in setOf("వాల్యూమ్ పెంచేయ్", "volume penchey", "sound penchu", "volume up chey", "వాల్యూమ్ అప్ చెయ్", "volume up", "increase volume", "increase the volume", "turn up the volume", "వాల్యూమ్ పెంచు", "వాల్యూమ్ పెంచండి", "వాల్యూమ్ కొంచెం పెంచు", "సౌండ్ పెంచు", "సౌండ్ కొంచెం పెంచు", "volume penchu")) return Action("adjust_media_volume", "up")
        if (core in setOf("వాల్యూమ్ తగ్గించేయ్", "volume tagginchey", "sound tagginchu", "volume down chey", "వాల్యూమ్ డౌన్ చెయ్", "volume down", "decrease volume", "decrease the volume", "turn down the volume", "వాల్యూమ్ తగ్గించు", "వాల్యూమ్ తగ్గించండి", "వాల్యూమ్ కొంచెం తగ్గించు", "సౌండ్ తగ్గించు", "సౌండ్ కొంచెం తగ్గించు", "volume tagginchu")) return Action("adjust_media_volume", "down")
        if (core.trimEnd('?') in setOf("battery", "battery level", "battery percentage", "how much battery is left", "what is my battery percentage", "బ్యాటరీ", "బ్యాటరీ ఎంత", "బ్యాటరీ ఎంత ఉంది", "బ్యాటరీ శాతం", "battery entha", "బ్యాటరీ ఎంత మిగిలింది")) return Action("get_battery_status")
        val mixedTimer = Regex("""^(\d{1,5})\s*(seconds?|secs?|సెకన్లు|సెకన్ల|minutes?|mins?|నిమిషాలు|నిమిషాల|nimishalu|nimishala|hours?|గంటలు|గంటల|gantalu|gantala)\s*(?:కి|కు|ki|ku)?\s*(?:timer|టైమర్)\s+(?:set chey|set cheyyi|pettu|పెట్టు|పెట్టండి|సెట్ చెయ్|సెట్ చేయి)$""").matchEntire(core)
        if (mixedTimer != null) {
            val unit = mixedTimer.groupValues[2]
            val factor = when {
                unit.startsWith("hour") || unit.startsWith("గంట") || unit.startsWith("ganta") -> 3600L
                unit.startsWith("min") || unit.startsWith("నిమిష") || unit.startsWith("nimisha") -> 60L
                else -> 1L
            }
            val seconds = mixedTimer.groupValues[1].toLong() * factor
            return if (seconds in 1..86400) Action("set_timer", seconds.toInt()) else null
        }
        val timer = Regex("^(?:set |start )?(?:a )?timer (?:for )?(\\d{1,5}) (seconds?|minutes?|hours?)$suffix$").matchEntire(core)
        if (timer != null) {
            val unit = timer.groupValues[2]; val factor = if (unit.startsWith("hour")) 3600L else if (unit.startsWith("minute")) 60L else 1L
            val seconds = timer.groupValues[1].toLong() * factor
            if (seconds in 1..86400) return Action("set_timer", seconds.toInt())
            return null
        }
        val label = "[\\p{L}\\p{N}][\\p{L}\\p{M}\\p{N} ._-]{0,59}"
        val openWord = "(?:open|launch|ఓపెన్ చెయ్|ఓపెన్ చేయి|ఓపెన్ చెయ్యి|ఓపెన్ చేయండి|ఓపెన్ చెయ్యండి|ఓపెన్ చేసేయ్|ఓపెన్ చేసేయి|ఓపెన్|తెరువు|తెరవండి|తెరుచు)"
        val appCommand = core.trimEnd('?').trim()
            .replace(Regex("^(?:సరే|okay|ok|sare)\\s*[, ]\\s*"), "")
            .replace(Regex("^(?:నాకు|మాకు|naaku|naku)\\s+"), "")
            .replace(Regex("\\s+(?:boss|బాస్)$"), "").trim()
        val app = (Regex("^$openWord (?:the )?($label)$").matchEntire(appCommand)?.groupValues?.get(1)
            ?: Regex("^($label) $openWord$suffix$").matchEntire(appCommand)?.groupValues?.get(1)
            ?: Regex("^($label) (?:pettu|petti|open chesey|open cheseyi|పెట్టు|తెరిచి పెట్టు|ఓపెన్ చేసేయ్|ఓపెన్ చేసేయి|ఓపెన్ చెయ్యి|ఓపెన్ చేయండి|ఓపెన్ చెయ్యండి|ఓపెన్ చెయ్యరా|ఓపెన్ చేయరా)$").matchEntire(appCommand)?.groupValues?.get(1))
            ?.replace(Regex("^my\\s+"), "")
            ?.replace(Regex("\\s+(?:ni|ని)$"), "")
            ?.replace(Regex("\\s+(?:app|application|please|for me|now|యాప్|అప్)$"), "")
            ?.replace(Regex("\\s+(?:ni|ని)$"), "")?.trim()
            ?.takeIf { it.isNotBlank() }
        if (app != null && app !in setOf("door", "window", "gate", "bottle", "box", "bag",
                "something", "anything", "background", "tab", "website", "site") &&
            !Regex("\\b(and|then|or|not|chesi|after|before|if|to|what|how|delete|send|pay)\\b").containsMatchIn(app) &&
            listOf("వద్దు", "చేయకు", "తర్వాత", "తరువాత").none { it in app })
            return Action("open_app", SmartActionPolicy.canonicalAppLabel(app))
        return null
    }
}
