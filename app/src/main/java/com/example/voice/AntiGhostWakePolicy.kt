package com.example.voice

import java.util.Locale

/** Conservative wake and command heuristics; not speaker identity or distance measurement. */
internal object AntiGhostWakePolicy {
    const val MIN_WAKE_RMS = 420
    const val WAKE_ENERGY_WINDOW_MS = 1600L
    const val POST_TTS_COOLDOWN_MS = 1200L
    private val wakeToken = Regex("""(?i)(?<![\p{L}\p{M}\p{N}_])(?:jarvis|జార్విస్[‌‍]?)(?![\p{L}\p{M}\p{N}_])""")
    private val words = Regex("""[\p{L}\p{M}\p{N}]+""")
    private val filler = setOf("um", "uh", "hmm", "hmmm", "ah", "erm", "mmm", "oh", "hey", "jarvis", "boss", "yes", "ok", "okay", "ఆ", "అ", "ఊ", "హమ్", "హ్మ్", "అం", "హే", "జార్విస్", "బాస్", "అవును", "సరే")
    private val intent = Regex("""(?i)\b(?:what|who|where|when|why|how|which|explain|define|tell|show|search|find|check|calculate|compare|list|open|close|launch|play|stop|pause|resume|turn|set|start|switch|increase|decrease|reduce|enable|disable|call|send|read|write|remind|weather|temperature|rain|news|price|prices|rate|rates|score|time|date|alarm|timer|gst|emi|sip|expense|breach|scam|phishing|entha|enti|emiti|ela|enduku|ekkada|eppudu|epudu|evaru|cheppu|cheppandi|chey|cheyi|cheyyi|cheyandi|cheyali|chesey|chestava|chestundi|kavali|undali|avuthundi|vundi|chudu|choodu|matladu|ivvu|evu|penchu|tagginchu|veyi|apey|aapey|pettu|pampu|vethuku|search|dhara|varthalu)\b|(?:చెప్పు|చెప్పండి|చెప్పగలవా|చెప్పగలరా|కావాలి|ఉండాలి|చేయాలి|చెయ్యి|చేసేయ్|చేస్తావా|చూడు|చూడండి|మాట్లాడు|ఇవ్వు|పెంచు|తగ్గించు|వేయి|ఆపేయ్|ఆపు|తెరుచు|వివరించు|వెతుకు|వెతికి|సెర్చ్|చేయి|చెయ్|పెట్టు|పంపు|తెరువు|ఆన్|ఆఫ్|ఎంత|ఏంటి|ఏమిటి|ఎలా|ఎందుకు|ఎక్కడ|ఎప్పుడు|ఎవరు|ధర|రేటు|వార్తలు|వాతావరణం|వర్షం|ఫీచర్లు|చేయగలవు|సామర్థ్యాలు|సమయం|అలారం|టైమర్|ఖర్చు|మోసం|చెక్)""")
    // Exact single-word public information requests, never ambiguous device actions.
    private val shortPublicQuestions = setOf("weather", "news", "time", "date",
        "వాతావరణం", "వార్తలు", "న్యూస్", "సమయం", "తేదీ", "వెదర్")

    fun recentEnergyAt(rms: Int, previous: Long?, nowMs: Long): Long? =
        if (rms >= MIN_WAKE_RMS) nowMs else previous?.takeIf { nowMs - it in 0L..WAKE_ENERGY_WINDOW_MS }
    fun hasWakeToken(text: String): Boolean = wakeToken.containsMatchIn(text)
    fun acceptsWake(finalizedMatch: Boolean, text: String, energyAtMs: Long?, nowMs: Long): Boolean =
        finalizedMatch && hasWakeToken(text) && energyAtMs != null && nowMs - energyAtMs in 0L..WAKE_ENERGY_WINDOW_MS
    fun coolingDown(lastPlaybackEndMs: Long?, nowMs: Long): Boolean =
        lastPlaybackEndMs != null && nowMs - lastPlaybackEndMs in 0L until POST_TTS_COOLDOWN_MS
    const val FIRST_AUDIO_DEADLINE_MS = 2500L
    fun acceptsCapturedCommand(text: String, explicitIntent: Boolean, nearFieldSeen: Boolean): Boolean =
        nearFieldSeen && acceptsCommand(text, explicitIntent)
    fun awaitingFirstAudio(confirmedText: String, toolPending: Boolean, toolAttempted: Boolean,
        audioStarted: Boolean, turnComplete: Boolean): Boolean =
        confirmedText.isNotBlank() && !toolPending && !toolAttempted && !audioStarted && !turnComplete

    /** Reason codes only: never log private transcript contents. */
    fun rejectionReason(text: String, explicitIntent: Boolean = false): String? {
        if (text.isBlank()) return "empty_or_wake_only"
        if (text.length !in 2..1000 || text.any { it.isISOControl() && !it.isWhitespace() }) return "invalid_text"
        val normalized = text.trim().lowercase(Locale.ROOT).trim('[', ']', '.', '!', '?', ' ')
        if (normalized in setOf("no_speech", "no speech", "no intelligible speech", "no speech detected",
                "silence", "inaudible", "unintelligible", "background noise", "music", "no audio", "empty")) return "no_intelligible_speech"
        val tokens = words.findAll(normalized).map { it.value }.filter { it !in filler }.take(2).count()
        if (tokens == 0) return "echo_or_filler"
        // A verified local intent may be one word (mute, stop, battery); no guessing.
        if (explicitIntent || normalized in shortPublicQuestions) return null
        if (tokens < 2) return "too_few_meaningful_words"
        if (!intent.containsMatchIn(text) && !text.trimEnd().endsWith("?")) return "unrecognized_intent"
        return null
    }

    // A provider-final transcript following a real wake and measured speech is
    // conversation, not a keyword command grammar. Device tools still require
    // their own exact local intent and authorization.
    fun confirmedSpeechRejectionReason(text: String): String? =
        rejectionReason(text, explicitIntent = true)

    fun acceptsCommand(text: String, explicitIntent: Boolean = false): Boolean =
        rejectionReason(text, explicitIntent) == null
}
