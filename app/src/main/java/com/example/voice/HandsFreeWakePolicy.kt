package com.example.voice

import java.util.Locale

/**
 * Fixed "Hey JARVIS" wake detector policy (Sections 6, 7, 16):
 * - No Custom Wake Word, no Owner Voice filtering.
 * - Supports bilingual English & Telugu phonetic wake matches and partial-transcript wake detection.
 */
internal object HandsFreeWakePolicy {
    val phrases = listOf(
        "hey jarvis",
        "hey jervis",
        "hey jar vis",
        "hey jar vice",
        "hey jarvish",
        "hey jarves",
        "hey javis",
        "hey charvis",
        "hi jarvis",
        "hello jarvis",
        "ok jarvis",
        "okay jarvis",
        "hey friday"
    )

    private val teluguPhrases = listOf("హే జార్విస్", "ఏ జార్విస్", "హేయ్ జార్విస్", "హే జార్విస్‌")

    // Match only an explicit leading greeting and complete wake phrase.
    // Use one matcher for detection and command extraction; longest aliases first.
    private val WAKE_PREFIX_REGEX = Regex(
        "^(?:" + (phrases + teluguPhrases).sortedByDescending { it.length }
            .joinToString("|") { Regex.escape(it) } + ")(?=$|[\\s,:.!?;])",
        RegexOption.IGNORE_CASE
    )

    private fun normalizedTranscript(text: String): String =
        text.trim().replace(Regex("\\s+"), " ")

    fun accept(text: String, confidence: List<Double>, threshold: Double): Boolean {
        val heard = text.trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")
        return heard in phrases &&
            confidence.size == heard.split(" ").size &&
            confidence.all { AudioCapturePolicy.confidenceAccepted(it, threshold) }
    }

    fun matchesPartialWake(transcript: String): Boolean =
        WAKE_PREFIX_REGEX.find(normalizedTranscript(transcript)) != null

    fun stripWakePrefix(transcript: String): String {
        val clean = normalizedTranscript(transcript)
        val match = WAKE_PREFIX_REGEX.find(clean) ?: return ""
        return clean.substring(match.range.last + 1).trimStart(' ', ',', ':', '.', '!', '?', ';')
    }

    /** Keyless ASR accepts a complete explicit wake phrase; bare JARVIS only on final results. */
    fun matchesKeylessWake(transcript: String, finalResult: Boolean): Boolean {
        val clean = normalizedTranscript(transcript).lowercase(Locale.ROOT).trimEnd('.', '!', '?', ',')
        return clean in phrases || clean in teluguPhrases ||
            (finalResult && (clean == "jarvis" || clean == "జార్విస్"))
    }

    /** Only a complete standalone wake is consumed locally; commands keep their content. */
    fun isWakeOnly(transcript: String): Boolean = matchesKeylessWake(transcript, true)

    fun commandAfterWake(transcript: String): String = when {
        isWakeOnly(transcript) -> ""
        matchesPartialWake(transcript) -> stripWakePrefix(transcript)
        else -> transcript.trim()
    }

    /** Early wake only for a complete standalone phrase, never a partial command. */
    fun matchesEarlyOnlineWake(transcript: String): Boolean = matchesKeylessWake(transcript, false)

    /** Cloud-only wake accepts the explicit leading phrase or final bare JARVIS. */
    fun matchesOnlineWake(transcript: String): Boolean = matchesKeylessWake(transcript, true) || matchesPartialWake(transcript)

    fun onlineCaptureAllowed(cloudConsent: Boolean, ambientConsent: Boolean, internet: Boolean,
        unlocked: Boolean, lockEnabled: Boolean, audioBusy: Boolean): Boolean =
        cloudConsent && ambientConsent && internet && (unlocked || lockEnabled) && !audioBusy

    fun offlineCaptureAllowed(ambientConsent: Boolean, unlocked: Boolean, lockEnabled: Boolean, audioBusy: Boolean): Boolean =
        ambientConsent && (unlocked || lockEnabled) && !audioBusy

    const val OFFLINE_WAKE_THRESHOLD = 0.5f
    fun acceptsOfflineScore(score: Float): Boolean = score.isFinite() && score in OFFLINE_WAKE_THRESHOLD..1f

    // Experimental calibration; VAD gates the more sensitive two-frame path.
    // Retain a high-confidence escape path for very quiet voices; calibrate with real recordings.
    const val CALIBRATED_WAKE_THRESHOLD = 0.38f
    fun acceptsCalibratedWake(score: Float, previousHit: Boolean, recentSpeech: Boolean): Boolean =
        score.isFinite() && score in 0f..1f &&
            (score >= 0.65f || (recentSpeech && (score >= OFFLINE_WAKE_THRESHOLD ||
                (previousHit && score >= CALIBRATED_WAKE_THRESHOLD))))

    fun foregroundBusy(inForeground: Boolean, micBusy: Boolean, ttsBusy: Boolean, thinking: Boolean): Boolean =
        micBusy || ttsBusy || (inForeground && thinking)

    // A short interim grace preserves inline commands while keeping standalone wake responsive.
    const val EARLY_WAKE_GRACE_MS = 250L
    const val COMMAND_CAPTURE_MS = 15_000L
    const val COMMAND_DEADLINE_MS = 17_000L
    const val REPLY_DEADLINE_MS = 90_000L
    // Discovery and websocket setup share one monotonic budget. Background fallback
    // gets enough time for both handshake and the spoken utterance.
    const val BACKGROUND_COMMAND_CAPTURE_MS = 25_000L
    const val BACKGROUND_COMMAND_DEADLINE_MS = 27_000L

    fun lockedConversationAllowed(wakeMode: Boolean, lockWake: Boolean, lockCloudConsent: Boolean,
        cloudConsent: Boolean, localConsent: Boolean, micMuted: Boolean): Boolean =
        wakeMode && lockWake && lockCloudConsent && cloudConsent && localConsent && !micMuted

    fun onlineConversationAllowed(screenReady: Boolean, lockedWakeSession: Boolean, lockedOptIn: Boolean): Boolean =
        if (lockedWakeSession) lockedOptIn else screenReady

    /**
     * A turn already authorized before the screen locked may finish in the
     * existing foreground service. This never starts a new locked session and
     * never overrides a muted microphone or missing cloud consent.
     */
    fun activeTurnSurvivesLock(active: Boolean, cloudConsent: Boolean, lockedConversationConsent: Boolean,
        micMuted: Boolean): Boolean = active && cloudConsent && lockedConversationConsent && !micMuted

    // A new locked wake can answer public questions; it never authorizes device actions.
    fun localActionAllowed(screenReady: Boolean, lockedWakeSession: Boolean, biometricLock: Boolean): Boolean =
        screenReady && !lockedWakeSession && !biometricLock
    /** Post-recognition dispatch only: network loss is not permission revocation. */
    fun confirmedLocalDispatchAllowed(sessionActive: Boolean, cloudConsent: Boolean,
        geminiEnabled: Boolean, nativeControlEnabled: Boolean, screenReady: Boolean,
        lockedWakeSession: Boolean): Boolean =
        sessionActive && cloudConsent && geminiEnabled && nativeControlEnabled &&
            localActionAllowed(screenReady, lockedWakeSession, false)

    fun wakeCandidate(interim: String, final: String): String? = when {
        matchesOnlineWake(final) -> final.trim()
        final.isNotBlank() -> null
        matchesEarlyOnlineWake(interim) -> interim.trim()
        else -> null
    }

    fun retryDelay(failures: Int): Long = if (failures <= 1) 500L
        else (1000L * failures.coerceIn(2, 10)).coerceAtMost(10000L)

    fun reconnectDelay(error: String, failures: Int, renewal: Boolean): Long = when {
        renewal -> 150L
        error.contains("429") || error.contains("1008") || error.contains("code 8") -> 60_000L
        else -> (500L * failures.coerceIn(1, 10)).coerceAtMost(5_000L)
    }

    /** Distinguish silence from a socket that no longer delivers transcripts after speech. */
    fun transcriptStalled(speechAt: Long, transcriptAt: Long, now: Long): Boolean =
        speechAt > 0L && transcriptAt < speechAt && now - speechAt >= 8_000L

    /** Explicit provider partial marker overrides an ambiguous transcript event type. */
    fun finalCommandTranscript(explicitFinal: Boolean?, finalEvent: Boolean): Boolean =
        explicitFinal ?: finalEvent
}
