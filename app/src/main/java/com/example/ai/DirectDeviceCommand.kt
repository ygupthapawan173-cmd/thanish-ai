package com.example.ai

/** Only explicit, bounded utterances may cause a local device action. */
internal object DirectDeviceCommand {
    data class Action(val tool: String, val argument: Any? = null)
    val liveHardwareTools = setOf("toggle_flashlight", "set_media_volume", "adjust_media_volume", "get_battery_status",
        "set_brightness", "adjust_brightness", "media_control")
    val liveForegroundTools = setOf("open_app", "set_timer", "open_system_settings", "open_website",
        "browser_search", "youtube_search", "youtube_play", "youtube_fullscreen", "go_background", "navigate_device",
        "scroll_screen", "open_app_instance", "youtube_subscribe", "youtube_first_result")
    val ordinaryTools = liveHardwareTools + liveForegroundTools
    val sensitiveTools = setOf("dial_contact", "whatsapp_draft", "whatsapp_call", "whatsapp_delete")
    data class AppInstance(val label: String, val number: Int)
    data class DeleteMessage(val target: String, val everyone: Boolean)
    data class Draft(val target: String, val message: String)
    data class WhatsAppCall(val target: String, val video: Boolean)
    fun confirmation(raw: String): Boolean? = when (raw.trim().lowercase(java.util.Locale.ROOT).trimEnd('.', '!', '?').trim()) {
        "yes", "yeah", "yup", "send", "send it", "confirm", "do it", "sure", "okay", "go ahead", "please send",
        "haan", "haanji", "kardo", "theek hai", "avunu", "sare", "chey", "aamaa", "sari", "ho", "thik ache", "thik ahe",
        "kar da", "kar do", "అవును", "సరే", "పంపించు" -> true
        "no", "nope", "cancel", "don't", "dont", "never mind", "stop", "abort", "nahi", "mat karo", "ruko",
        "vaddu", "oddu", "vendaam", "nako", "thamba", "naahi", "mat kara", "వద్దు", "ఆపు", "క్యాన్సిల్" -> false
        else -> null
    }
    fun parsePlan(raw: String): List<Action>? {
        if (raw.length > 400) return null
        parse(raw)?.let { return listOf(it) }
        val parts = raw.trim().split(Regex("(?i)\\s+(?:and then|then|and|తర్వాత|తరువాత|ఆ తర్వాత)\\s+"))
        if (parts.size !in 2..4) return null
        val actions = parts.map { parse(it) ?: return null }
        if (actions.any { it.tool !in liveHardwareTools }) return null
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
        if (q in setOf("increase brightness","brightness up","raise brightness","turn up brightness","more brightness","brighter","screen brighter","make it brighter","brightness badhao","brightness badha do","light badhao","బ్రైట్నెస్ పెంచు","బ్రైట్నెస్ పెంచండి")) return Action("adjust_brightness","up")
        if (q in setOf("lower brightness","less brightness","turn down brightness","brightness down","reduce brightness","dim the screen","screen dimmer","make it dimmer","light kam","light kam karo","dim brightness","brightness kam","brightness kam karo","dimmer","decrease brightness","బ్రైట్నెస్ తగ్గించు","బ్రైట్నెస్ తగ్గించండి")) return Action("adjust_brightness","down")
        if (q in setOf("brightest","maximum brightness","max brightness","full brightness")) return Action("set_brightness",100)
        if (q in setOf("dimmest","lowest brightness","min brightness","minimum brightness")) return Action("set_brightness",0)
        val vol = Regex("^(?:(?:set|make|turn|put) )?(?:the )?(?:media )?(?:volume|sound|వాల్యూమ్|సౌండ్)\\s*(?:to |at |ko )?$percent\\s*(?:%|percent|karo|శాతం)?(?: చేయి| పెట్టు)?$").matchEntire(q)
        if (vol != null) return number(vol.groupValues[1])?.let { Action("set_media_volume", it) }
        if (q in setOf("sound up","crank up","up the volume","volume badha do","make it louder","raise the volume","audio up","volume badhao","raise volume","awaz badhao","turn up volume","volume increase","awaz badha do","pump up the volume","more volume","louder")) return Action("adjust_media_volume","up")
        if (q in setOf("sound down","lower the volume","volume kam karo","make it quieter","lower volume","audio down","volume kam","turn down volume","volume decrease","less volume","quieter","softer")) return Action("adjust_media_volume","down")
        val media = when (q) {
            "pause", "pause music", "pause song", "pause playback", "stop music", "pause video", "పాట ఆపు" -> "pause"
            "resume", "resume music", "resume playback", "continue playing", "play music", "play song", "play", "పాట ప్లే చేయి" -> "play"
            "next", "next song", "next track", "skip song", "skip to next", "తర్వాత పాట" -> "next"
            "previous", "previous song", "previous track", "last song", "go to previous", "ముందు పాట" -> "previous"
            else -> null
        }
        if (media != null) return Action("media_control",media)
        // ELITE CAM's explicit subscribe and first-result commands.
        if (Regex("^(?:subscribe|hit\\s+subscribe|click\\s+subscribe|press\\s+subscribe|subscribe\\s+to\\s+(?:this|the)\\s+channel|subscribe\\s+(?:karo|kardo|kar\\s+do)|youtube subscribe|సబ్స్క్రైబ్ చేయి)$").matches(q))
            return Action("youtube_subscribe")
        if (q in setOf("play first video","play the first video","open first youtube result","click first youtube result","play first youtube result","first video play karo")) return Action("youtube_first_result")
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
        if (q in setOf("go to background","go background","go in background","go in the background","minimize","minimize jarvis","hide jarvis","go to home screen","background me jao","background mein jao","background ki vellu","background po","background ch jao","background la ja","background e jao","send to background","go to sleep","sleep jarvis","enter standby","standby mode","so jao","paduko","sleep","బ్యాక్ గ్రౌండ్ లోకి వెళ్ళు")) return Action("go_background")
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
            "scroll paiki", "పైకి స్క్రోల్ చేయి",
            "పైకి స్క్రోల్ చెయ్" -> "up"
            "scroll kindaki", "కిందకి స్క్రోల్ చేయి",
            "కిందికి స్క్రోల్ చేయి" -> "down"
            "ఎడమకు స్క్రోల్ చేయి", "scroll edamaki" -> "left"
            "కుడికి స్క్రోల్ చేయి", "scroll kudiki" -> "right"
            else -> null
        }
        if (direction != null)
            return Action("scroll_screen", direction)

        val nav = when(q) {
            "go home","home screen","press home","home ki vellu","హోమ్‌కి వెళ్ళు" -> "home"
            "go back","press back","back","back ki vellu","వెనక్కి వెళ్ళు" -> "back"
            "open recent apps","recent apps","recents","రీసెంట్ యాప్స్ తెరువు" -> "recents"
            "open notifications","show notifications" -> "notifications"
            else -> null
        }
        if (nav != null) return Action("navigate_device",nav)
        if (q in setOf("scroll up","scroll down","scroll left","scroll right")) return Action("scroll_screen",q.substringAfter("scroll "))
        val section = Regex("^(?:open|launch) (wifi|wi-fi|internet|bluetooth|display|brightness|sound|volume|battery|accessibility|general) settings$").matchEntire(q)
        if (section != null) return Action("open_system_settings",section.groupValues[1])
        if (q in setOf("open settings","launch settings","సెట్టింగ్స్ ఓపెన్ చేయి","సెట్టింగ్స్ తెరువు")) return Action("open_system_settings","general")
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
        val regionalMessage = Regex(
            """^([\p{L}\p{M}\p{N}+ ._-]{1,80}?) (?:కి|కు|ki) (?:whatsapp|వాట్సాప్) (?:message|మెసేజ్) (?:పంపు|పంపించు|pampu):\s*(.{1,300})$""",
            RegexOption.IGNORE_CASE).matchEntire(original)
        if (regionalMessage != null)
            return Action("whatsapp_draft", Draft(
                regionalMessage.groupValues[1].trim(),
                regionalMessage.groupValues[2].trim()))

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
        if (msg != null) return Action("whatsapp_draft",Draft(msg.groupValues[1].trim(),msg.groupValues[2].trim()))
        val wa = Regex("^(?:whatsapp (voice|video) call|(?:make (?:a )?)?(voice|video) call on whatsapp) (?:to )?(.{1,80})$",RegexOption.IGNORE_CASE).matchEntire(original)
        if (wa != null) return Action("whatsapp_call",WhatsAppCall(wa.groupValues[3].trim(),
            (wa.groupValues[1]+wa.groupValues[2]).equals("video",true)))
        val waVoice = Regex("^(?:whatsapp call(?: to)?|make a whatsapp call to) (.{1,80})$",RegexOption.IGNORE_CASE).matchEntire(original)
            ?: Regex("^call (.{1,80}) on whatsapp$",RegexOption.IGNORE_CASE).matchEntire(original)
            ?: Regex("^(.{1,80}) ko whatsapp call (?:karo|lagao|kardo)$",RegexOption.IGNORE_CASE).matchEntire(original)
        if (waVoice != null) return Action("whatsapp_call",WhatsAppCall(waVoice.groupValues[1].trim(),false))
        val call = Regex("^(?:make (?:a )?(?:phone )?call to|phone call to|call(?: to)?|dial|phone) ([\\p{L}\\p{M}\\p{N}+ .()_-]{1,80})$",RegexOption.IGNORE_CASE).matchEntire(original)
            ?: Regex("^([\\p{L}\\p{M}\\p{N}+ .()_-]{1,80}) (?:ki call chey|call chey|కి కాల్ చేయి|కి ఫోన్ చేయి|ko call karo|ko call lagao|ko phone karo|ko phone lagao)$",RegexOption.IGNORE_CASE).matchEntire(original)
        if (call != null) {
            val target = call.groupValues[1].trim()
            if (target.lowercase(java.util.Locale.ROOT) !in setOf("him","her","them","someone","anyone","later","back") &&
                !Regex("\\b(and|then|or|not|after|before|if|whatsapp|video)\\b",RegexOption.IGNORE_CASE).containsMatchIn(target)) return Action("dial_contact",target)
        }
        return null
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

    fun parse(raw: String): Action? {
        if (raw.length > 400) return null
        val original = raw.trim().trimEnd('.', '!', '?', ':', ';').trim()
            .replace(Regex("^(?:(?:hey|hi|hello|ok|okay) )?jarvis[, :]+|^service[, :]+", RegexOption.IGNORE_CASE), "")
            .replace(Regex("^(?:(?:హే|హేయ్|ఏ) )?జార్విస్[ ,:]+"), "")
            .replace(Regex("^(?:(?:can|could|would) you |please |just )+", RegexOption.IGNORE_CASE), "")
        val q = raw.lowercase(java.util.Locale.ROOT).trim().trimEnd('.', '!', '?', ':', ';').trim()
            .replace(Regex("[\\u200C\\u200D]"), "")
            .replace(Regex("\\s+"), " ").replace(Regex("^(?:(?:hey|hi|hello|ok|okay) )?jarvis[, :]+|^service[, :]+"), "")
        val normalizedDigits = q.map { ch ->
            if (ch in '\u0C66'..'\u0C6F') ('0'.code + (ch.code - '\u0C66'.code)).toChar() else ch
        }.joinToString("")
        val core = normalizedDigits.replace(Regex("^(?:(?:హే|హేయ్|ఏ) )?జార్విస్[ ,:]+"), "")
            .replace(Regex("^(?:(?:can|could|would) you |please |just )+"), "")
            .removeSuffix(" please").trim()
        if (!SmartActionPolicy.permits(core)) return null
        val extra = parseEliteCommand(core.trimEnd('?').trim(), original)
        if (extra != null) return extra
        val torch = "(?:flash[ -]?(?:light|lite)|flash|torch|light|batti|టార్చ్|ఫ్లాష్[‌ -]?లైట్|ఫ్లాష్[‌ -]?లైటు)"
        val on = "(?:on|ఆన్|chalu)"; val off = "(?:off|ఆఫ్|bandh|band)"
        val suffix = "(?: (?:chey|cheyi|cheyyi|cheyu|chesey|cheyandi|karo|pannu|veyi|చేయి|చెయ్|చెయ్యి|చేయండి|వేయి|చెయ్యండి|చేసేయ్|పెట్టు))?"
        val torchCommand = core.trimEnd('?').trim()
        if (Regex("^(?:open|enable) (?:the )?$torch$suffix$").matches(torchCommand)) return Action("toggle_flashlight", true)
        if (Regex("^(?:close|disable) (?:the )?$torch$suffix$").matches(torchCommand)) return Action("toggle_flashlight", false)
        if (Regex("^(?:turn |switch )?$on (?:the )?$torch$suffix$").matches(torchCommand) || Regex("^(?:turn |switch )?(?:the )?$torch $on$suffix$").matches(torchCommand)) return Action("toggle_flashlight", true)
        if (Regex("^(?:turn |switch )?$off (?:the )?$torch$suffix$").matches(torchCommand) || Regex("^(?:turn |switch )?(?:the )?$torch $off$suffix$").matches(torchCommand)) return Action("toggle_flashlight", false)
        if (Regex("^$torch (?:jalao|chalu karo|chalu kar do|jwalao|veyi|వేయి|వెయ్యి|పెట్టు|వెలిగించు)$").matches(torchCommand)) return Action("toggle_flashlight", true)
        if (Regex("^$torch (?:band karo|bandh karo|band kar do|bujhao|nibhao|ఆపు|ఆపేయ్|ఆర్పు|ఆర్పేయ్|ఆపండి)$").matches(torchCommand)) return Action("toggle_flashlight", false)
        val volume = Regex("^(?:set |change )?(?:media )?(?:volume|sound|వాల్యూమ్|సౌండ్) (?:to )?(\\d{1,3})\\s*(?:%|percent|శాతం)?$suffix$").matchEntire(core)
        if (volume != null) return volume.groupValues[1].toIntOrNull()?.takeIf { it in 0..100 }?.let { Action("set_media_volume", it) }
        if (core in setOf("mute", "mute volume", "volume mute", "volume zero", "volume silent")) return Action("set_media_volume", 0)
        if (core in setOf("volume max", "volume full", "maximum volume")) return Action("set_media_volume", 100)
        if (core in setOf("volume half", "volume medium", "half volume", "set volume to half", "వాల్యూమ్ సగం పెట్టు", "సౌండ్ సగం పెట్టు", "సౌండ్ సగం చేయి")) return Action("set_media_volume", 50)
        if (core in setOf("volume up", "increase volume", "increase the volume", "turn up the volume", "వాల్యూమ్ పెంచు", "వాల్యూమ్ పెంచండి", "వాల్యూమ్ కొంచెం పెంచు", "సౌండ్ పెంచు", "సౌండ్ కొంచెం పెంచు", "volume penchu")) return Action("adjust_media_volume", "up")
        if (core in setOf("volume down", "decrease volume", "decrease the volume", "turn down the volume", "వాల్యూమ్ తగ్గించు", "వాల్యూమ్ తగ్గించండి", "వాల్యూమ్ కొంచెం తగ్గించు", "సౌండ్ తగ్గించు", "సౌండ్ కొంచెం తగ్గించు", "volume tagginchu")) return Action("adjust_media_volume", "down")
        if (core.trimEnd('?') in setOf("battery", "battery level", "battery percentage", "how much battery is left", "what is my battery percentage", "బ్యాటరీ", "బ్యాటరీ ఎంత", "బ్యాటరీ ఎంత ఉంది", "బ్యాటరీ శాతం", "battery entha", "బ్యాటరీ ఎంత మిగిలింది")) return Action("get_battery_status")
        val timer = Regex("^(?:set |start )?(?:a )?timer (?:for )?(\\d{1,5}) (seconds?|minutes?|hours?)$suffix$").matchEntire(core)
        if (timer != null) {
            val unit = timer.groupValues[2]; val factor = if (unit.startsWith("hour")) 3600L else if (unit.startsWith("minute")) 60L else 1L
            val seconds = timer.groupValues[1].toLong() * factor
            if (seconds in 1..86400) return Action("set_timer", seconds.toInt())
            return null
        }
        val label = "[\\p{L}\\p{N}][\\p{L}\\p{M}\\p{N} ._-]{0,59}"
        val openWord = "(?:open|launch|ఓపెన్|తెరువు|తెరవండి|తెరుచు)"
        val appCommand = core.trimEnd('?').trim()
        val app = (Regex("^$openWord (?:the )?($label)$").matchEntire(appCommand)?.groupValues?.get(1)
            ?: Regex("^($label) $openWord$suffix$").matchEntire(appCommand)?.groupValues?.get(1)
            ?: Regex("^($label) (?:pettu|petti|పెట్టు)$").matchEntire(appCommand)?.groupValues?.get(1))
            ?.replace(Regex("\\s+(?:app|application|please|for me|now|యాప్|అప్)$"), "")?.trim()
        if (app != null && app !in setOf("door", "window", "gate", "bottle", "box", "bag",
                "something", "anything", "background", "tab", "website", "site") &&
            !Regex("\\b(and|then|or|not|chesi|after|before|if|to|what|how|delete|send|pay)\\b").containsMatchIn(app) &&
            listOf("వద్దు", "చేయకు", "తర్వాత", "తరువాత").none { it in app })
            return Action("open_app", SmartActionPolicy.canonicalAppLabel(app))
        return null
    }
}
