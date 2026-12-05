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
        module("Voice", "వాయిస్", "Cached wake acknowledgement|Sentence queue", "Offline wake|Locked wake|Gemini Live|Telugu recognition|English recognition|Local TTS|Robotic voice", "Verified sub-second reply"),
        module("Intelligence", "మేధస్సు", "Task classification|Language selection|Four-perspective council|Session context", "Gemini text|LLM Gateway free routing|Deep reasoning|Image analysis|Model discovery|Separate expert-role model calls", "Guaranteed factual accuracy"),
        module("Public web", "వెబ్ శోధన", "Public query privacy filter|Query normalization|Evidence cache", "Keyless retrieval|Cited excerpts|Multi-source retrieval|Website extraction|News publication timeline", "Guaranteed truth verification|Automatic price comparison"),
        module("Device control", "ఫోన్ నియంత్రణ", "Explicit command parsing", "Torch|Volume|Brightness|App launch|Settings launch|Phone call|SMS|WhatsApp|Timer", ""),
        module("Finance", "ఆర్థిక లెక్కలు", "GST calculator|Gold wastage calculator|EMI calculator|SIP estimator", "Public rate lookup|Encrypted daily expense ledger|Gold headline alerts|Silver headline alerts|Fuel headline alerts|USD headline alerts", ""),
        module("Cyber safety", "సైబర్ భద్రత", "Credential redaction|Scam text heuristic|Breach response checklist", "Verified APK signature checks|External breach lookup link|Encrypted private note|Local note line retrieval|Vault session lockout|Opt-in phishing notification warnings|Play Protect instructions", "Intruder alerts"),
        module("Visual interface", "విజువల్ ఇంటర్‌ఫేస్", "State-driven reactor|Rendering budget|Telemetry labels", "PCM waveform|Playback spectrum|Camera preview|Acoustic pitch telemetry|Night whisper playback|Evolution progress sync|Evolution timeline", ""),
        module("Reliability", "స్థిరత్వం", "Exclusive mic ownership|Bounded deadlines|Circuit breaker|Resource budgeting|Anti-ghost wake policy", "Connection recovery|Wake recovery and acoustic cooldown", "Guaranteed 200 ms recovery|Offline replay|Zero-crash guarantee"),
        module("Evolution", "అప్‌డేట్లు", "Release intent parsing|Package identity checks|Source guards|Local diagnostic brief", "Signed update check|Verified install|Owner-reviewed utility proposals|Bounded three-attempt proposal refinement|Encrypted optional Actions token|Failed build diagnosis|Baseline QA dispatch|Public source index and read-only voice review", "Autonomous unrestricted code repair"),
        module("Utilities", "స్థానిక సాధనాలు", "Capability inventory|Arithmetic|Unit conversions|Expense export", "Alarms|Scheduled routines|Notification handling|Bounded offline reference Q&A|Bounded manual voice macros", "Dynamic verified extension registry")
    )
    private val questions = setOf("what features do you have", "what are your features", "list your capabilities", "what can you do", "list your features", "నీలో ఏమేమి ఫీచర్లు ఉన్నాయి", "నువ్వు ఏమేమి చేయగలవు", "నీ ఫీచర్లు చెప్పు", "నీ సామర్థ్యాలు చెప్పు", "neelo ememi features unnayi", "nuvvu ememi cheyagalavu", "nee features cheppu")
    internal fun isRequest(raw: String): Boolean {
        if (raw.length !in 3..200) return false
        val q = raw.trim().lowercase(Locale.ROOT).replace(Regex("^(?:(?:hey |hi )?jarvis|హే జార్విస్|జార్విస్)[, :]+"), "")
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
