package com.example.voice

/** Shared bounded recovery rules for PCM capture and wake confidence. */
internal object AudioCapturePolicy {
    // Three seconds of PCM while a consented speech session connects; never persisted.
    const val PRECONNECT_SECONDS = 3
    fun speechEnergy(rms: Double, floor: Double): Boolean = rms.isFinite() && floor.isFinite() && rms > maxOf(90.0, floor * 1.65)
    fun nextNoiseFloor(rms: Double, floor: Double): Double = if (rms.isFinite()) (floor * 0.95 + rms * 0.05).coerceIn(20.0, 600.0) else floor
    const val MAX_EMPTY_READS = 100
    const val EMPTY_READ_DELAY_MS = 20L
    // Standby silence is normal. Recover only a recorder that stops delivering PCM.
    const val WAKE_PCM_STALL_MS = 8_000L
    fun wakeCaptureStalled(lastReadAtMs: Long, now: Long): Boolean =
        lastReadAtMs > 0L && now >= lastReadAtMs && now - lastReadAtMs >= WAKE_PCM_STALL_MS
    fun validPcmRead(read: Int, capacity: Int) = read > 0 && read <= capacity && read % 2 == 0
    fun emptyReadLimit(count: Int) = count >= MAX_EMPTY_READS
    fun wakeThreshold(sensitivity: Float): Double {
        val safe = if (sensitivity.isFinite()) sensitivity.coerceIn(0.2f, 1f) else 0.5f
        return (0.85 - 0.35 * safe.toDouble()).coerceIn(0.5, 0.8)
    }
    fun confidenceAccepted(confidence: Double, threshold: Double) =
        confidence.isFinite() && threshold.isFinite() && confidence in 0.0..1.0 && threshold in 0.0..1.0 && confidence >= threshold
    // Vosk word confidence is meaningful only for a finalized hypothesis.
    fun acceptsFinalJarvisWord(final: Boolean, confidence: Double) =
        final && confidenceAccepted(confidence, 0.70)
    // Recovered Elite CAM grammar and confidence thresholds. Reject partial hypotheses
    // and unknown words rather than executing on an unverified partial wake.
    val eliteWakePhrases = listOf("jarvis", "hey jarvis", "hi jarvis", "hello jarvis",
        "ok jarvis", "okay jarvis", "wake up jarvis", "sun jarvis", "suno jarvis", "jarvis jarvis")
    fun acceptsEliteWake(final: Boolean, phrase: String, words: List<Pair<String, Double>>): Boolean {
        val normalized = phrase.trim().lowercase(java.util.Locale.ROOT)
        if (!final || normalized !in eliteWakePhrases || words.isEmpty()) return false
        if (words.joinToString(" ") { it.first.lowercase(java.util.Locale.ROOT) } != normalized) return false
        if (words.any { !confidenceAccepted(it.second, 0.0) }) return false
        val jarvis = words.filter { it.first.equals("jarvis", true) }.maxOfOrNull { it.second } ?: return false
        return acceptsFinalJarvisWord(true, jarvis) &&
            words.map { it.second }.average() >= if (words.size == 1) 0.75 else 0.65
    }
    // Custom phrases depend on model vocabulary; Telugu uses an opt-in separate acoustic model.
    fun normalizeCustomWake(raw: String): String {
        val normalized = java.text.Normalizer.normalize(raw.trim().lowercase(java.util.Locale.ROOT), java.text.Normalizer.Form.NFC).replace(Regex("\\s+"), " ")
        if (normalized.length !in 5..48) return ""
        return normalized.takeIf { Regex("[a-z]{2,16}(?: [a-z]{2,16}){1,3}").matches(it) || isTeluguWake(it) }.orEmpty()
    }
    fun isTeluguWake(phrase: String): Boolean {
        if (phrase.length !in 5..48) return false
        val words = phrase.split(' ')
        return words.size in 2..4 && words.all { word ->
            word.isNotEmpty() && word.first().isLetter() && word.all { ch ->
                ch in '\u0C00'..'\u0C7F' && (ch.isLetter() ||
                    Character.getType(ch) in setOf(Character.NON_SPACING_MARK.toInt(), Character.COMBINING_SPACING_MARK.toInt(), Character.ENCLOSING_MARK.toInt()))
            }
        }
    }
    fun acceptsTeluguWake(final: Boolean, phrase: String, words: List<Pair<String, Double>>, custom: String): Boolean {
        val selected = normalizeCustomWake(custom)
        if (!final || !isTeluguWake(selected) || normalizeCustomWake(phrase) != selected || words.size !in 2..4) return false
        if (normalizeCustomWake(words.joinToString(" ") { it.first }) != selected) return false
        return words.all { confidenceAccepted(it.second, 0.80) } && words.map { it.second }.average() >= 0.85
    }
    fun acceptsConfiguredWake(final: Boolean, phrase: String, words: List<Pair<String, Double>>, custom: String): Boolean {
        if (acceptsEliteWake(final, phrase, words)) return true
        val selected = normalizeCustomWake(custom)
        val normalized = phrase.trim().lowercase(java.util.Locale.ROOT)
        if (!final || selected.isBlank() || isTeluguWake(selected) || normalized != selected || words.size !in 2..4) return false
        if (words.joinToString(" ") { it.first.lowercase(java.util.Locale.ROOT) } != selected) return false
        return words.all { confidenceAccepted(it.second, 0.70) } && words.map { it.second }.average() >= 0.80
    }
    fun ownerWakeAllowed(filterEnabled: Boolean, verified: Boolean) = !filterEnabled || verified
}

/** Capture-thread-only FIFO. Bounded memory, chronological frames, no disk or retained audio. */
internal class PreconnectPcmBuffer(private val maxBytes: Int) {
    private val frames = ArrayDeque<ByteArray>()
    private var bytes = 0
    fun offer(pcm: ByteArray, count: Int) {
        if (!AudioCapturePolicy.validPcmRead(count, pcm.size) || count > maxBytes) return
        while (bytes + count > maxBytes && frames.isNotEmpty()) bytes -= frames.removeFirst().size
        frames.addLast(pcm.copyOf(count))
        bytes += count
    }
    fun drain(send: (ByteArray) -> Boolean): Boolean {
        while (frames.isNotEmpty()) {
            val frame = frames.removeFirst()
            bytes -= frame.size
            if (!send(frame)) { frames.clear(); bytes = 0; return false }
        }
        return true
    }
}
