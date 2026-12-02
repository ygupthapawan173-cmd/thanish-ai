package com.example.ai

/** Only explicit, bounded utterances may cause a local device action. */
internal object DirectDeviceCommand {
    data class Action(val tool: String, val argument: Any? = null)
    val liveHardwareTools = setOf("toggle_flashlight", "set_media_volume", "adjust_media_volume", "get_battery_status")
    val liveForegroundTools = setOf("open_app", "set_timer")
    fun parsePlan(raw: String): List<Action>? {
        if (raw.length > 400) return null
        parse(raw)?.let { return listOf(it) }
        val parts = raw.trim().split(Regex("(?i)\\s+(?:and then|then|and|తర్వాత|తరువాత|ఆ తర్వాత)\\s+"))
        if (parts.size !in 2..4) return null
        val actions = parts.map { parse(it) ?: return null }
        if (actions.any { it.tool !in liveHardwareTools }) return null
        return actions
    }
    fun parse(raw: String): Action? {
        if (raw.length > 400) return null
        val q = raw.lowercase(java.util.Locale.ROOT).trim().trimEnd('.', '!').trim()
            .replace(Regex("[\\u200C\\u200D]"), "")
            .replace(Regex("\\s+"), " ").replace(Regex("^(?:(?:hey|hi|hello|ok|okay) )?jarvis[, :]+"), "")
        val normalizedDigits = q.map { ch ->
            if (ch in '\u0C66'..'\u0C6F') ('0'.code + (ch.code - '\u0C66'.code)).toChar() else ch
        }.joinToString("")
        val core = normalizedDigits.replace(Regex("^(?:(?:హే|హేయ్|ఏ) )?జార్విస్[ ,:]+"), "")
            .replace(Regex("^(?:(?:can|could|would) you |please |just )+"), "")
            .removeSuffix(" please").trim()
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
