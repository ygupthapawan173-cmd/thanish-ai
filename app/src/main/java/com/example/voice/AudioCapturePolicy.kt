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
    // English custom phrases depend on the bundled model vocabulary. Telugu conversation is handled after wake.
    fun normalizeCustomWake(raw: String): String {
        val normalized = java.text.Normalizer.normalize(raw.trim().lowercase(java.util.Locale.ROOT), java.text.Normalizer.Form.NFC).replace(Regex("\\s+"), " ")
        if (normalized.length !in 5..48) return ""
        return normalized.takeIf { Regex("[a-z]{2,16}(?: [a-z]{2,16}){1,3}").matches(it) }.orEmpty()
    }
    const val FRIDAY_WAKE_PHRASE = "hey friday"
    fun acceptsFridayWake(final: Boolean, phrase: String, words: List<Pair<String, Double>>): Boolean =
        phrase.trim().equals(FRIDAY_WAKE_PHRASE, ignoreCase = true) &&
            acceptsConfiguredWake(final, phrase, words, FRIDAY_WAKE_PHRASE)

    fun acceptsConfiguredWake(final: Boolean, phrase: String, words: List<Pair<String, Double>>, custom: String): Boolean {
        if (acceptsEliteWake(final, phrase, words)) return true
        val selected = normalizeCustomWake(custom)
        val normalized = phrase.trim().lowercase(java.util.Locale.ROOT)
        if (!final || selected.isBlank() || normalized != selected || words.size !in 2..4) return false
        if (words.joinToString(" ") { it.first.lowercase(java.util.Locale.ROOT) } != selected) return false
        return words.all { confidenceAccepted(it.second, 0.70) } && words.map { it.second }.average() >= 0.80
    }
    fun ownerWakeAllowed(filterEnabled: Boolean, verified: Boolean) = !filterEnabled || verified
}

/** Per-command acoustic evidence only. Does not alter PCM, wake thresholds or microphone ownership. */
internal class CommandSpeechActivity {
    private var floor = 35.0
    private var previous = 0.0
    private var quietEvidence = 0
    private var softEvidence = 0
    // Read on the capture thread only; no extra processing or threshold changes.
    val noiseFloorRms: Double get() = floor

    fun observe(rms: Double, mean: Double): Boolean {
        if (!rms.isFinite() || !mean.isFinite() || rms !in 0.0..32768.0 || kotlin.math.abs(mean) > rms + 0.001) {
            quietEvidence = 0
            softEvidence = 0
            previous = 0.0
            return false
        }
        val level = kotlin.math.sqrt((rms * rms - mean * mean).coerceAtLeast(0.0))
        val normalSpeech = level > maxOf(90.0, floor * 1.65)
        val quietCandidate = level > maxOf(45.0, floor * 1.35)
        val changing = kotlin.math.abs(level - previous) >= maxOf(8.0, floor * 0.15)
        quietEvidence = when {
            !quietCandidate -> 0
            changing -> (quietEvidence + 1).coerceAtMost(3)
            else -> (quietEvidence - 1).coerceAtLeast(0)
        }
        // Extra sensitivity only after a quiet baseline and several modulated low-level frames.
        // Steady hum and DC offset must not qualify. Do not alter transmitted PCM or wake thresholds.
        val softCandidate = floor <= 30.0 && level in 35.0..45.0 && level > floor * 1.4
        softEvidence = when {
            !softCandidate -> 0
            kotlin.math.abs(level - previous) >= 6.0 -> (softEvidence + 1).coerceAtMost(3)
            else -> (softEvidence - 1).coerceAtLeast(0)
        }
        previous = level
        val speech = normalSpeech || (quietCandidate && quietEvidence >= 2) || (softCandidate && softEvidence >= 3)
        if (!speech) {
            floor = (floor * 0.95 + level * 0.05).coerceIn(20.0, 600.0)
        }
        return speech
    }
}

/** Capture-thread-only FIFO. Bounded memory, chronological frames, no disk or retained audio. */
internal class PreconnectPcmBuffer(private val maxBytes: Int) {
    private val frames = ArrayDeque<ByteArray>()
    private var bytes = 0
    fun offer(pcm: ByteArray, count: Int) {
        if (!AudioCapturePolicy.validPcmRead(count, pcm.size) || count > maxBytes) return
        while (count > maxBytes - bytes && frames.isNotEmpty()) bytes -= frames.removeFirst().size
        frames.add(pcm.copyOf(count))
        bytes += count
    }
    fun clear() { frames.clear(); bytes = 0 }
    fun drain(send: (ByteArray) -> Boolean): Boolean {
        // A failed transport must not leave stale frames for a later drain.
        try {
            while (frames.isNotEmpty()) {
                val frame = frames.removeFirst()
                bytes -= frame.size
                if (!send(frame)) return false
            }
            return true
        } finally { clear() }
    }
}

// Capture-thread-only buffer for a fresh speech burst during a blocking tool.
// Keep the input gate closed until the response, never persist or retry a tool.
internal class DeferredToolPcmBuffer(maxBytes: Int = 96_000) {
    private val queue = PreconnectPcmBuffer(maxBytes)
    private var epoch = Long.MIN_VALUE
    private var quietSamples = 0
    private var lastSpeechAt = -1L
    private var capturing = false

    fun clear() {
        queue.clear()
        epoch = Long.MIN_VALUE
        quietSamples = 0
        lastSpeechAt = -1L
        capturing = false
    }

    fun offer(pcm: ByteArray, count: Int, rms: Float, now: Long, turnEpoch: Long) {
        if (!AudioCapturePolicy.validPcmRead(count, pcm.size) || !rms.isFinite()) return
        if (epoch != turnEpoch) {
            clear()
            epoch = turnEpoch
        }
        if (rms <= 150f) {
            quietSamples = (quietSamples + count / 2).coerceAtMost(3200)
        } else {
            if (quietSamples >= 3200) capturing = true
            quietSamples = 0
            if (capturing) lastSpeechAt = now
        }
        if (capturing) queue.offer(pcm, count)
    }

    fun drain(now: Long, turnEpoch: Long, send: (ByteArray) -> Boolean): Boolean {
        val recent = capturing && epoch == turnEpoch && lastSpeechAt >= 0L && now - lastSpeechAt in 0L..2500L
        return try { !recent || queue.drain(send) } finally { clear() }
    }
}

/** Speaker similarity is evaluated only on model-generated embeddings, never on volume or pitch. */
internal object OwnerSpeakerPolicy {
    const val ENROLLMENT_SAMPLES = 3
    const val SAMPLE_BYTES = 96_000 // 3 seconds at 16 kHz mono PCM16
    const val ENROLLMENT_BYTES = 128_000 // 4 seconds per enrollment sample
    const val MIN_SPEAKER_FRAMES = 100
    private const val MATCH = 0.65
    private const val ENROLLMENT_MATCH = 0.55

    fun normalized(values: DoubleArray): DoubleArray? {
        if (values.size !in 64..512 || values.any { !it.isFinite() || kotlin.math.abs(it) > 1e6 }) return null
        val norm = kotlin.math.sqrt(values.sumOf { it * it })
        if (!norm.isFinite() || norm < 1e-9) return null
        return DoubleArray(values.size) { values[it] / norm }
    }
    private fun similarity(a: DoubleArray, b: DoubleArray): Double {
        if (a.size != b.size) return -1.0
        return a.indices.sumOf { a[it] * b[it] }
    }
    fun validEnrollment(samples: List<DoubleArray>): Boolean {
        if (samples.size != ENROLLMENT_SAMPLES) return false
        val vectors = samples.map { normalized(it) ?: return false }
        return vectors.indices.all { i ->
            (i + 1 until vectors.size).all { j -> similarity(vectors[i], vectors[j]) >= ENROLLMENT_MATCH }
        }
    }
    fun matches(samples: List<DoubleArray>, probe: DoubleArray): Boolean {
        if (!validEnrollment(samples)) return false
        val candidate = normalized(probe) ?: return false
        return samples.count { similarity(normalized(it) ?: return false, candidate) >= MATCH } >= 2
    }
}

/** One bounded candidate during playback; no new recorder or persisted PCM. */
internal class OwnerInterruptionWindow {
    private val buffer = ByteArray(OwnerSpeakerPolicy.SAMPLE_BYTES)
    private var used = 0
    private var consecutive = 0
    private var voicedBytes = 0

    fun reset() {
        if (used > 0) buffer.fill(0, 0, used)
        used = 0; consecutive = 0; voicedBytes = 0
    }

    fun offer(pcm: ByteArray, count: Int, rms: Float): ByteArray? {
        if (!AudioCapturePolicy.validPcmRead(count, pcm.size) || !rms.isFinite() || rms < 0f) {
            reset()
            return null
        }
        if (used == 0) {
            consecutive = if (rms >= 1100f) consecutive + 1 else 0
            if (consecutive < 3) return null
        }
        val n = minOf(count, buffer.size - used)
        pcm.copyInto(buffer, used, 0, n)
        if (rms >= 350f) voicedBytes += n
        used += n
        if (used < buffer.size) return null
        val result = if (voicedBytes >= 32_000) buffer.copyOf() else null
        reset()
        return result
    }
}
