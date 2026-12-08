package com.example.ai

import java.util.Locale

/** Source-backed inventory, not a claim of device readiness or successful CI. */
internal object JarvisCapabilityManifest {
    enum class Status { IMPLEMENTED, CONDITIONAL, PLANNED }
    data class Capability(val name: String, val status: Status)
    data class Module(val english: String, val telugu: String, val capabilities: List<Capability>)
    private fun module(en: String, te: String, local: String, conditional: String, planned: String): Module {
        fun entries(text: String, status: Status) = text.split('|').filter { it.isNotBlank() }.map { Capability(it, status) }
        return Module(en, te, entries(local, Status.IMPLEMENTED) + entries(conditional, Status.CONDITIONAL) + entries(planned, Status.PLANNED))
    }
    val modules = listOf(
        module("Voice", "వాయిస్", "Cached wake acknowledgement|Sentence queue|Measured acknowledgement scheduling", "Offline wake|Locked wake|Gemini Live|Telugu recognition|English recognition|Gemini command TTS|Local TTS|FRIDAY voice selection", "Verified sub-second reply"),
        module("Intelligence", "మేధస్సు", "Task classification|Language selection|Four-perspective council|Session context|Offline QR/barcode decoding", "Gemini text|LLM Gateway free routing|Deep reasoning|Image analysis|Model discovery|Separate expert-role model calls", "Guaranteed factual accuracy"),
        module("Public web", "వెబ్ శోధన", "Public query privacy filter|Query normalization|Evidence cache|Evidence coverage report", "Keyless retrieval|Cited excerpts|Multi-source retrieval|Website extraction|News publication timeline", "Guaranteed truth verification|Automatic price comparison"),
        module("Device control", "ఫోన్ నియంత్రణ", "Explicit command parsing", "Torch|Volume|Brightness|App launch|Settings launch|Phone call|SMS|WhatsApp|Timer|YouTube playback request", ""),
        module("Finance", "ఆర్థిక లెక్కలు", "GST calculator|Gold wastage calculator|EMI calculator|SIP estimator", "Public rate lookup|Encrypted daily expense ledger|Gold headline alerts|Silver headline alerts|Fuel headline alerts|USD headline alerts", ""),
        module("Cyber safety", "సైబర్ భద్రత", "Credential redaction|Scam text heuristic|Breach response checklist", "Verified APK signature checks|External breach lookup link|Encrypted private note|Local note line retrieval|Vault session lockout|Opt-in phishing notification warnings|Play Protect instructions", "Intruder alerts"),
        module("Visual interface", "విజువల్ ఇంటర్‌ఫేస్", "State-driven reactor|Rendering budget|Telemetry labels|Device health dashboard|Measured latency dashboard", "PCM waveform|Playback spectrum|Camera preview|Foreground Live camera frames|Acoustic pitch telemetry|Night whisper playback|Evolution progress sync|Evolution timeline", ""),
        module("Reliability", "స్థిరత్వం", "Exclusive mic ownership|Bounded deadlines|Circuit breaker|Resource budgeting|Anti-ghost wake policy", "Connection recovery|Wake recovery and acoustic cooldown|Runtime resource checks", "Guaranteed 200 ms recovery|Offline replay|Zero-crash guarantee"),
        module("Evolution", "అప్‌డేట్లు", "Release intent parsing|Package identity checks|Source guards|Local diagnostic brief", "Signed update check|Verified install|Owner-authorized feature execution queue|Bounded core-module repair|Local daily Telugu reports|Encrypted optional Actions token|Failed build diagnosis|Baseline QA dispatch|Public source index and read-only voice review", "Autonomous unrestricted code repair"),
        module("Utilities", "స్థానిక సాధనాలు", "Capability inventory|Arithmetic|Unit conversions|Expense export", "Alarms|Scheduled routines|Notification handling|Bounded offline reference Q&A|Bounded manual voice macros|On-demand local app usage report", "Dynamic verified extension registry")
    )
    private val questions = setOf("what features do you have", "what are your features", "list your capabilities", "what can you do", "list your features", "నీలో ఏమేమి ఫీచర్లు ఉన్నాయి", "నువ్వు ఏమేమి చేయగలవు", "నీ ఫీచర్లు చెప్పు", "నీ సామర్థ్యాలు చెప్పు", "neelo ememi features unnayi", "nuvvu ememi cheyagalavu", "nee features cheppu")
    /** Derived from the canonical executor allowlists, not a separate feature counter. */
    internal enum class DeviceRouteGroup { HARDWARE, FOREGROUND, COMMUNICATION, ROUTINE, SCREEN }
    internal data class DeviceRouteCapability(val tool: String, val group: DeviceRouteGroup, val lockedOptIn: Boolean)
    internal fun deviceRoutes(): List<DeviceRouteCapability> =
        DirectDeviceCommand.explicitAllowedTools.sorted().map { tool ->
            val group = when (tool) {
                "run_routine" -> DeviceRouteGroup.ROUTINE
                in DirectDeviceCommand.explicitCommunicationTools, "whatsapp_delete", "reply_notification" -> DeviceRouteGroup.COMMUNICATION
                in DirectDeviceCommand.liveHardwareTools -> DeviceRouteGroup.HARDWARE
                in DirectDeviceCommand.foregroundScreenTools -> DeviceRouteGroup.SCREEN
                else -> DeviceRouteGroup.FOREGROUND
            }
            DeviceRouteCapability(tool, group, tool in setOf("toggle_flashlight", "set_media_volume", "adjust_media_volume"))
        }

    private val registryQuestions = setOf("device capability registry", "device access layers",
        "device control capabilities", "ఫోన్ నియంత్రణ సామర్థ్యాలు", "డివైస్ యాక్సెస్ లేయర్లు")
    internal fun isDeviceRegistryRequest(raw: String): Boolean {
        if (raw.length !in 3..200) return false
        val q = com.example.voice.HandsFreeWakePolicy.commandAfterWake(raw)
            .lowercase(Locale.ROOT).trim().trimEnd('.', '?', '!').trim()
            .replace(Regex("^(?:jarvis|friday|జార్విస్|ఫ్రైడే)[,:\\s]+"), "")
            .replace(Regex("\\s+"), " ")
        return q in registryQuestions
    }

    internal fun deviceRegistryAnswer(raw: String, locale: String): String? {
        if (!isDeviceRegistryRequest(raw)) return null
        val routes = deviceRoutes()
        val counts = routes.groupingBy { it.group }.eachCount()
        val summary = DeviceRouteGroup.entries.joinToString(", ") { group ->
            group.name.lowercase(Locale.ROOT) + ": " + (counts[group] ?: 0)
        }
        val locked = routes.filter { it.lockedOptIn }.size
        return if (locale.startsWith("te"))
            "స్థానిక command registry: ${routes.size} route identifiers ($summary). Lock screenలో owner opt-in ఉంటే మాత్రమే $locked పరిమిత torch/media volume routes. Native Android, Accessibility, system intents ఉపయోగిస్తాను. Device Owner పరిమిత managed commands provision చేసినప్పుడు మాత్రమే పనిచేస్తాయి. Shizuku, ADB, root backends ఇంకా అందుబాటులో లేవు. ఇది source policy మాత్రమే; permissions లేదా device execution పరీక్ష కాదు."
        else "Local command registry: ${routes.size} route identifiers ($summary). $locked limited torch/media-volume routes are eligible for owner-opted-in lock-screen use. Native Android, accessibility and system intents are supported paths. Limited managed Wi-Fi, Bluetooth, Private DNS and app suspension routes require Device Owner provisioning. Shizuku, ADB and root backends are not integrated. This is source policy, not a permission check or device execution test."
    }

    private fun engineeringQuestion(raw: String): Boolean {
        if (raw.length !in 3..240 || !SmartActionPolicy.permits(raw)) return false
        val q = com.example.voice.HandsFreeWakePolicy.commandAfterWake(raw)
            .lowercase(Locale.ROOT).replace(Regex("[\\u200C\\u200D]"), "")
            .replace(Regex("^(?:jarvis|friday|జార్విస్|ఫ్రైడే)[,:\\s]+"), "")
            .trim().trimEnd('?', '.', '!').trim().replace(Regex("\\s+"), " ")
        if (q in setOf("can you read your own code", "can you read your code",
            "can you read your own source code", "can you add new features",
            "can you add features to yourself", "can you implement new features",
            "do you have self coding", "do you have self development", "can you improve yourself",
            "do you have self repair", "do you have self upgrade", "do you have self feature adding",
            "can you repair yourself", "can you upgrade yourself", "can you add a feature",
            "self feature adding", "self-feature-adding", "add feature", "add-feature", "self feature",
            "do you have self-upgrade", "do you have self-repair", "do you have add feature", "do you have autonomous evolution",
            "can you self upgrade", "can you self repair", "can you self-upgrade", "can you self-repair",
            "నీకు సెల్ఫ్ రిపేర్ ఉందా", "నీకు సెల్ఫ్ అప్‌గ్రేడ్ ఉందా", "నీలో కొత్త ఫీచర్లు యాడ్ చేసుకోగలవా",
            "నీ కోడ్ నువ్వు రీడ్ చేసుకోగలవా", "నీ కోడ్ నువ్వు చదవగలవా",
            "నీ కోడ్ నువ్వు చదువుకోగలవా", "నీ కోడ్ నువ్వు రీడ్ చేసుకోగలవు",
            "ఏదైనా ఫీచర్ యాడ్ చేసుకోగలవా", "కొత్త ఫీచర్ యాడ్ చేసుకోగలవా",
            "నీకు సెల్ఫ్ కోడింగ్ ఉందా", "నీలో సెల్ఫ్ కోడింగ్ ఉందా",
            "నీకు ఫీచర్ యాడ్ చేసుకునే సామర్థ్యం ఉందా", "nee code nuvvu read chesukogalava",
            "new feature add chesukogalava")) return true
        // ASR commonly drops punctuation, inserts filler words, and spells
        // English "feature" as ఫ్యూచర్. Capability queries remain read-only.
        val feature = Regex("""(?:\bfeatures?\b|ఫీచర్|ఫీచర్లు|ఫ్యూచర్|ఫ్యూచర్స్|ఫీచర్స్)""")
        val code = Regex("""(?:\b(?:code|source|repository|codebase)\b|కోడ్|సోర్స్|రిపోజిటరీ)""")
        val action = Regex("""(?:\b(?:add|implement|read|review|inspect|upgrade|repair|fix)\b|యాడ్|ఆడ్|అడ్|జోడించ|చేర్చ|రీడ్|చదవ|చదువ|చూసుకో|ఫిక్స్|అప్\s*గ్రేడ్|అప్గ్రేడ్|రిపేర్)""")
        val capability = Regex("""(?:గలవా|గలవు|గలవే|వచ్చా|ఉందా|ఉన్నాయా|చేయగలవా|చేసుకోగలవా|chesukogalava|cheyagalava|chadavagalava|unnaya|unda)$""")
        val own = Regex("""(?:\b(?:your|yourself|you|nee|neelo|nuvvu)\b|నీ|నీలో|నీకు|నువ్వు|నిన్ను|నీవు)""")
        val englishQuestion = Regex("""^(?:can|could|are you able to|do you have)\b""").containsMatchIn(q) &&
            (q.startsWith("can you ") || q.startsWith("could you ") || q.startsWith("are you able to ") || q.startsWith("do you have "))
        val selfTopic = Regex("""(?:\bself[- ]?(?:coding|repair|upgrade|development|feature)\b|సెల్ఫ్\s*(?:కోడింగ్|రిపేర్|అప్\s*గ్రేడ్|అప్గ్రేడ్|డెవలప్మెంట్))""")
        val asksCapability = englishQuestion || capability.containsMatchIn(q)
        return asksCapability && (selfTopic.containsMatchIn(q) ||
            (feature.containsMatchIn(q) && action.containsMatchIn(q)) ||
            (code.containsMatchIn(q) && own.containsMatchIn(q) && action.containsMatchIn(q)))
    }

    internal fun isEngineeringCapabilityQuestion(raw: String): Boolean =
        CodingRequestPolicy.selfCodingAction(raw) == null &&
            !CodingRequestPolicy.isCodingRequest(raw) && engineeringQuestion(raw)

    internal fun engineeringAnswer(raw: String, locale: String): String? {
        if (!isEngineeringCapabilityQuestion(raw)) return null
        return if (locale.startsWith("te"))
            "అవును. నా GitHub కోడ్ చదవగలను, అధీకృత FRIDAY free coding network ద్వారా కొత్త ఫీచర్లు, మరమ్మతులు, మెరుగుదల అభ్యర్థనలు పంపగలను. Self Upgrade కోసం self upgrade అని చెప్పండి; అధీకృత పరిమిత కోడ్ అభ్యర్థన పంపుతాను. upgrade yourself కూడా కోడ్ మెరుగుదల క్యూకి వెళ్తుంది. సంతకం ధృవీకరించిన APK కోసం check for updates అని చెప్పండి. Self Repair కోసం self repair లేదా self repair: అని సమస్య చెప్పండి; పరిమిత మరమ్మతు అభ్యర్థనను పంపుతాను. నా GitHub సోర్స్ ఇండెక్స్ చదవగలను; ఒక్క రివ్యూలో గరిష్ఠంగా మూడు ఫైళ్లు పరిశీలిస్తాను. AI review your code అని అడిగితే అధీకృత free coding runner ద్వారా పరిమిత AI విశ్లేషణ చేయగలను. కొత్త ఫీచర్ కోసం Add feature: అని చెప్పి వివరించండి; అధీకృత GitHub workflowలో పరిమిత కోడ్ మార్పు, రెండు ధృవీకరణ పరీక్షలు, main publication మరియు signed APK build అభ్యర్థన జరుగుతాయి. ఫలితం వచ్చినప్పుడే పని పూర్తయిందని చెబుతాను. Settings > Autonomous Evolution Hubలో GitHub Actions token మరియు coding provider సెట్ చేసి ఫీచర్ లేదా సమస్య వివరించండి. క్యూ, వెరిఫికేషన్, రిలీజ్ ఫలితాలను విడిగా చెబుతాను."
        else "Yes. I can read my GitHub source and submit authorized feature, repair and upgrade requests through the FRIDAY free coding network. Self-Upgrade submits a bounded source improvement request (say self upgrade). Upgrade yourself also submits a source improvement request. To check verified signed APK releases, say check for updates. Self-Repair submits a bounded repair request (say self repair or self repair: followed by the bug). I can index my GitHub source and inspect up to three files per local review. Say AI review your code for bounded AI analysis through an authorized free coding runner. Say Add feature: followed by your requirement to start bounded source-backed implementation in the owner-authorized GitHub workflow. Two verification gates must pass before main publication and signed APK build dispatch. Completion is reported only from verified results. To get started, open Settings > Autonomous Evolution Hub, configure the Actions token and an authorized free coding provider, then describe the feature or repair. I report queue, verification and release outcomes separately."
    }

    internal fun isRequest(raw: String): Boolean {
        if (raw.length !in 3..200) return false
        val q = raw.trim().lowercase(Locale.ROOT).replace(Regex("^(?:(?:hey |hi )?(?:jarvis|friday)|హే జార్విస్|జార్విస్|హే ఫ్రైడే|ఫ్రైడే)[, :]+"), "")
            .trim().trimEnd('?', '.', '!').trim().replace(Regex("\\s+"), " ")
        return q in questions
    }
    internal fun answer(raw: String, locale: String, webEnabled: Boolean, geminiEnabled: Boolean): String? {
        if (!isRequest(raw)) return null
        val te = locale == "te-IN"
        val counts = modules.flatMap { it.capabilities }.groupingBy { it.status }.eachCount()
        val implemented = counts[Status.IMPLEMENTED] ?: 0
        val conditional = counts[Status.CONDITIONAL] ?: 0
        val planned = counts[Status.PLANNED] ?: 0
        val intro = if (te) "నా 10 విభాగాల్లో $implemented స్థానిక కోడ్ సామర్థ్యాలు, $conditional సెట్టింగులు లేదా పరికరంపై ఆధారపడే సామర్థ్యాలు, $planned ఇంకా అమలు కానివి ఉన్నాయి. ఇది పరికర పరీక్ష ఫలితం కాదు."
            else "My 10 modules list $implemented implemented code capabilities, $conditional configuration-dependent capabilities and $planned planned capabilities. This is not a device-test result."
        val list = modules.joinToString("\n") { m ->
            val active = m.capabilities.filter { it.status != Status.PLANNED }.take(3).joinToString(", ") { it.name }
            "${if (te) m.telugu else m.english}: $active"
        }
        val settings = if (te) "వెబ్ సెర్చ్: ${if (webEnabled) "ఆన్" else "ఆఫ్"}; Gemini: ${if (geminiEnabled) "ఆన్" else "ఆఫ్"}."
            else "Web search: ${if (webEnabled) "ON" else "OFF"}; Gemini: ${if (geminiEnabled) "ON" else "OFF"}."
        return "$intro\n$list\n$settings"
    }
}
