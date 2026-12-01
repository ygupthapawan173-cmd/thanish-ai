package com.example.voice

internal object VoiceSpeechPolicy {
    // Shared selection for Live, persisted preferences and Gemini speech synthesis.
    val geminiNaturalVoices = listOf("Aoede", "Charon", "Kore", "Fenrir", "Puck", "Leda", "Orus", "Zephyr")
    fun geminiVoice(name: String): String = name.takeIf { it in geminiNaturalVoices } ?: "Puck"

    // Central language policy. Response language and literal speech pronunciation
    // are distinct: never reinterpret a literal Telugu string as English audio.
    private val romanTelugu = Regex("\\b(?:cheppu|cheppandi|chudu|choodandi|cheyandi|cheyali|enti|emiti|ela|enduku|ippudu|epudu|naku|naaku|telugulo|telugu lo|matladu|matladandi|kavali|undali|chesey|chestava|avuthundi|vundi|chestundi|chesanu|chestunnanu|ivvu|evu|cheya|sare|ledu|kadha|kada|khadu|khada)\\b", RegexOption.IGNORE_CASE)
    fun mode(configured: String): String = when {
        configured.equals("te-IN", true) -> "te-IN"
        configured.equals("en-IN", true) -> "en-IN"
        else -> "auto"
    }

    fun recognizedLocale(text: String, fallback: String = "te-IN"): String = when {
        text.any { it in '\u0C00'..'\u0C7F' } || romanTelugu.containsMatchIn(text) -> "te-IN"
        text.any { it in 'A'..'Z' || it in 'a'..'z' } -> "en-IN"
        else -> if (fallback == "en-IN") "en-IN" else "te-IN"
    }

    fun responseLocale(text: String, configured: String, fallback: String = "te-IN"): String =
        mode(configured).let { if (it == "auto") recognizedLocale(text, fallback) else it }

    fun liveLanguageInstruction(configured: String): String = when (mode(configured)) {
        "te-IN" -> "Respond in natural conversational Andhra Telugu. Every spoken answer, greeting, acknowledgement and clarification must be in Telugu, retaining English names and technical terms where appropriate. Understand Telugu, English and code-mixed input."
        "en-IN" -> "Respond in natural conversational English for all spoken answers, greetings, acknowledgements and clarifications. Understand Telugu, English and code-mixed input."
        else -> "Default to Telugu when the language is ambiguous. Respond in Telugu for Telugu or Telugu-English mixed input, including Romanized Telugu. Respond in English for clearly English input. Respect explicit language requests."
    } + " Speak clearly at a relaxed, natural pace, with short natural pauses. Do not rush, exaggerate an accent, or use robotic syllable timing."

    fun transcriptionInstruction(configured: String): String = when (mode(configured)) {
        "te-IN" -> "Prioritize Telugu recognition; preserve spoken English names and terms."
        "en-IN" -> "Prioritize English recognition; preserve spoken Telugu words."
        else -> "Prioritize Telugu when ambiguous; recognize English and Telugu-English mixed speech."
    } + " Transcribe exactly what was spoken in the original languages. Never translate, paraphrase or invent words."

    fun premiumMaleVoice(configured: String): String =
        configured.takeIf { it in listOf("Charon", "Fenrir", "Puck") } ?: "Puck"

    // Android Voice has no gender field. Never infer male from a substring of "female".
    fun isMaleVoiceName(name: String): Boolean {
        val id = name.lowercase(java.util.Locale.ROOT)
        if ("female" in id || "woman" in id) return false
        return id in setOf("te-in-x-teb-local", "te-in-x-ted-local", "en-in-x-end-local") ||
            Regex("(?:^|[^a-z])male(?:$|[^a-z])").containsMatchIn(id)
    }

    fun language(text: String, configured: String, preview: String? = null): String {
        if (preview == "te-IN" || preview == "en-IN") return preview
        return recognizedLocale(text, if (configured == "en-IN") "en-IN" else "te-IN")
    }
    fun normalizeForSpeech(rawText: String, isTelugu: Boolean): String {
        return rawText
            .replace(Regex("```[\\s\\S]*?```"), if (isTelugu) " కోడ్ వివరాలు స్క్రీన్‌పై ఉన్నాయి. " else " Code shown on screen. ")
            .replace(Regex("https?://\\S+"), if (isTelugu) " లింక్ " else " link ")
            .replace("*", "")
            .replace("#", "")
            .replace("`", "")
            .replace("•", ", ")
            .replace("°C", if (isTelugu) " డిగ్రీల సెల్సియస్" else " degrees Celsius")
            .replace("%", if (isTelugu) " శాతం" else " percent")
            .replace("&", if (isTelugu) " మరియు " else " and ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(2400)
    }

    fun geminiPrompt(text: String, language: String): String {
        val style = if (language == "te-IN")
            "Speak naturally in conversational Andhra Telugu, with relaxed normal speaking pace and brief natural pauses. Pronounce Telugu words clearly and preserve English words with natural English pronunciation. Avoid rushed or robotic syllable timing."
        else "Speak in natural conversational Indian English, with clear pronunciation and relaxed pacing."
        return "$style Read only the following text aloud, without adding commentary:\n\n" + text.take(1500)
    }
}
