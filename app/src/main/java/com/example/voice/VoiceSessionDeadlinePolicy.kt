package com.example.voice

/** One monotonic time budget shared by recognition attempts. No wall-clock dependency. */
internal object VoiceSessionDeadlinePolicy {
    const val SETUP_TIMEOUT_MS = 2_500L
    const val FINAL_RESULT_TIMEOUT_MS = 3_500L
    const val END_SILENCE_MS = 2_200L
    fun remaining(deadlineMs: Long, nowMs: Long): Long =
        if (nowMs < 0L || deadlineMs <= nowMs) 0L else deadlineMs - nowMs
    val offlineCommands = listOf("torch on", "torch off", "volume up", "volume down", "battery level")

    /** No new locked capture, cloud fallback, or generic action on an offline wake. */
    fun backgroundOfflineAllowed(wakeAuthorized: Boolean, unlockedInteractive: Boolean,
        appForeground: Boolean, internetValidated: Boolean, hardwareEnabled: Boolean,
        biometricRequired: Boolean, language: String): Boolean =
        wakeAuthorized && unlockedInteractive && !appForeground && !internetValidated &&
            hardwareEnabled && !biometricRequired && language != "te-IN"

    fun confirmOfflineCommand(json: org.json.JSONObject): String? {
        val command = json.optString("text").trim().lowercase(java.util.Locale.ROOT)
        if (command !in offlineCommands) return null
        val words = json.optJSONArray("result") ?: return null
        val expected = command.split(' ')
        if (words.length() != expected.size) return null
        for (i in expected.indices) {
            val word = words.optJSONObject(i) ?: return null
            val confidence = word.optDouble("conf", Double.NaN)
            if (word.optString("word") != expected[i] || !confidence.isFinite() || confidence !in 0.85..1.0) return null
        }
        return command
    }

    fun acceptFinal(callbackGeneration: Long, activeGeneration: Long, deadlineMs: Long, nowMs: Long): Boolean =
        callbackGeneration == activeGeneration && remaining(deadlineMs, nowMs) > 0L

    fun canRetry(remainingMs: Long, retryDelayMs: Long): Boolean =
        retryDelayMs >= 0L && remainingMs > retryDelayMs
    fun cloudExpired(elapsedMs: Long, budgetMs: Long, captureStarted: Boolean): Boolean =
        elapsedMs >= budgetMs || (!captureStarted && elapsedMs >= SETUP_TIMEOUT_MS)

    fun cloudPhaseExpired(totalMs: Long, setupMs: Long, budgetMs: Long, captureStarted: Boolean): Boolean =
        totalMs >= budgetMs || (!captureStarted && setupMs >= SETUP_TIMEOUT_MS)

    fun setupFallbackAllowed(error: String, connectedMs: Long, partial: String,
        attemptedModel: String, remainingMs: Long, alreadyRetried: Boolean): Boolean =
        !alreadyRetried && connectedMs == 0L && partial.isBlank() && attemptedModel.isNotBlank() &&
            remainingMs >= 6_500L && (error == "Transcription setup timed out" ||
            error == "Transcription connection failed HTTP 404" ||
            error == "Transcription connection failed HTTP 503" ||
            error == "Transcription provider rejected session (code 404)" ||
            error == "Transcription provider rejected session (code 503)")

    fun finalResultExpired(nowMs: Long, finalizingAtMs: Long, backgroundCommand: Boolean = false): Boolean =
        finalizingAtMs > 0L && nowMs >= finalizingAtMs &&
            nowMs - finalizingAtMs >= (if (backgroundCommand) 5_000L else FINAL_RESULT_TIMEOUT_MS)

    /** Provider policy, authentication and quota rejection must end the capture. */
    fun providerRejectedSpeech(error: String): Boolean =
        error == "Transcription closed (1008)" ||
            listOf(401, 403, 429).any { code ->
                error == "Transcription connection failed HTTP $code" ||
                    error == "Transcription provider rejected session (code $code)"
            }

    /** Recapture, never replay an incomplete transcript; no quota/auth retries. */
    fun finalRecaptureAllowed(error: String, attemptedModel: String, remainingMs: Long, alreadyRetried: Boolean): Boolean =
        !alreadyRetried && attemptedModel.isNotBlank() && remainingMs >= 6_500L &&
            error in setOf("Transcription final result timed out", "Transcription completed without text")

    fun transcriptionText(input: org.json.JSONObject?): String {
        if (input == null) return ""
        val text = input.optString("text")
        if (text.isNotBlank()) return text.take(2000)
        val parts = input.optJSONArray("parts") ?: return ""
        val joined = StringBuilder()
        for (i in 0 until minOf(parts.length(), 128)) {
            val part = parts.optJSONObject(i)?.optString("text").orEmpty()
            if (part.isBlank()) continue
            if (joined.isNotEmpty() && joined.length < 2000) joined.append(' ')
            val room = 2000 - joined.length
            if (room <= 0) break
            joined.append(part.take(room))
        }
        return joined.toString()
    }

    fun mergeTranscript(target: StringBuilder, text: String) {
        if (text.isBlank()) return
        val old = target.toString()
        if (old == text || old.endsWith(text)) return
        if (text.startsWith(old)) target.clear()
        val room = 2000 - target.length
        if (room > 0) target.append(text.take(room))
    }
}

/** Single-microphone, bounded in-memory PCM recovery. Caller serializes session ownership. */
internal class LiveTranscriptSafetyNet {
    companion object {
        const val SPEECH_RMS = 360f
        const val TRANSCRIPT_MS = 2_500L
        const val SILENCE_MS = 900L
        const val MAX_CAPTURE_MS = 8_000L
        const val MAX_BYTES = 512_000
        private const val PRE_ROLL_BYTES = 16_000
    }
    private val pcm = ByteArray(MAX_BYTES)
    private var size = 0
    private var firstSpeech = -1L
    private var lastSpeech = -1L
    private var lastTranscript = -1L
    private var pending = false
    private var streamEndAt = -1L
    val streamEnded: Boolean get() = streamEndAt >= 0L
    private var noiseFloor = 100f
    private var previousRms = 0f
    private var stableFrames = 0
    val hasSpeech: Boolean get() = firstSpeech >= 0L

    fun frame(bytes: ByteArray, count: Int, rms: Float, now: Long) {
        if (streamEnded || count <= 0 || count > bytes.size || count % 2 != 0 || now < 0L) return
        // A stationary loud floor is not continuous speech. Adapt slowly on
        // quiet frames and sustained low-variation energy; do not raise the wake threshold.
        val level = rms.takeIf { it.isFinite() && it >= 0f } ?: 0f
        val steady = previousRms > 0f && kotlin.math.abs(level - previousRms) <= maxOf(25f, previousRms * 0.10f)
        stableFrames = if (steady) (stableFrames + 1).coerceAtMost(100) else 0
        val threshold = maxOf(SPEECH_RMS, noiseFloor * 1.5f)
        val speech = level > threshold && stableFrames < 12
        if (!speech && (level <= threshold || stableFrames >= 12)) {
            noiseFloor = (noiseFloor * 0.88f + level * 0.12f).coerceIn(80f, 1800f)
        }
        previousRms = level
        if (speech) {
            if (!hasSpeech) firstSpeech = now
            lastSpeech = now
        }
        if (!hasSpeech) {
            val n = minOf(count, PRE_ROLL_BYTES)
            val retain = minOf(size, PRE_ROLL_BYTES - n)
            pcm.copyInto(pcm, 0, size - retain, size)
            bytes.copyInto(pcm, retain, count - n, count)
            size = retain + n
        } else {
            val n = minOf(count, pcm.size - size)
            bytes.copyInto(pcm, size, 0, n)
            size += n
        }
    }
    fun transcript(text: String, now: Long) {
        if (hasSpeech && text.isNotBlank()) lastTranscript = now
    }
    // Automatic server VAD remains enabled. Explicitly flush a finished local
    // utterance, then give the provider a separate bounded final transcript window.
    fun shouldEndStream(now: Long): Boolean = hasSpeech && !streamEnded &&
        (now - lastSpeech >= SILENCE_MS || now - firstSpeech >= MAX_CAPTURE_MS || size == pcm.size)

    fun markStreamEnd(now: Long) {
        if (hasSpeech && !streamEnded && now >= lastSpeech) streamEndAt = now
    }

    fun shouldHandoff(now: Long): Boolean {
        if (!hasSpeech) return false
        if (streamEnded) return now - streamEndAt >= TRANSCRIPT_MS
        // Missing first transcript OR a partial transcript whose final event never arrives.
        if (lastTranscript < firstSpeech && now - firstSpeech >= TRANSCRIPT_MS ||
            lastTranscript >= firstSpeech && now - maxOf(lastSpeech, lastTranscript) >= TRANSCRIPT_MS) pending = true
        return (pending && now - lastSpeech >= SILENCE_MS) ||
            now - firstSpeech >= MAX_CAPTURE_MS || size == pcm.size
    }
    fun take(): ByteArray? {
        // Preserve the captured utterance, including quiet syllables after the last RMS hit.
        val result = if (hasSpeech && size > 0) pcm.copyOf(size) else null
        clear()
        return result
    }
    fun clear() {
        pcm.fill(0)
        size = 0; firstSpeech = -1L; lastSpeech = -1L; lastTranscript = -1L; pending = false
        noiseFloor = 100f; previousRms = 0f; stableFrames = 0; streamEndAt = -1L
    }
}
