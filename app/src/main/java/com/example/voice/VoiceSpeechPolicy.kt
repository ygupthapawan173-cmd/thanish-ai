package com.example.voice

internal object VoiceSpeechPolicy {
    // Shared selection for Live, persisted preferences and Gemini speech synthesis.
    val geminiNaturalVoices = listOf("Aoede", "Charon", "Kore", "Fenrir", "Puck", "Leda", "Orus", "Zephyr")
    fun geminiVoice(name: String): String = name.takeIf { it in geminiNaturalVoices } ?: "Puck"

    // Central language policy. Response language and literal speech pronunciation
    // are distinct: never reinterpret a literal Telugu string as English audio.
    private val romanTelugu = Regex("\\b(?:chey|penchu|tagginchu|penchey|tagginchey|veyi|apey|aapey|cheppu|cheppandi|chudu|choodandi|cheyandi|cheyali|enti|emiti|ela|enduku|ippudu|epudu|naku|naaku|telugulo|telugu lo|matladu|matladandi|kavali|undali|chesey|chestava|avuthundi|vundi|chestundi|chesanu|chestunnanu|ivvu|evu|cheya|sare|ledu|kadha|kada|khadu|khada|ivala|eroju|entha|pettu|pampu|cheyi|cheyyi|aithe|bangaram|varthalu|avunu|kaadu|chestunnav|chesava|chestaru|ayindi|ayyindi|ayinda|ayipoyindi|aipoindi|emaina|yemaina|inkaa|inka|neeku|niku|meeku|miku|manaki|manam|naadi|needhi|vachindi|vasthundi|vastundi|chudandi|choodali|chustunna|chestham|chesam|chestha|cheptha|cheptava|chepthava|cheppava|cheppali|vinipistundi|vinipinchaledu|spastanga|baagundi|bagundi|kaavali|kudirithe|kooda|kuda|matlaadu|maatlaadu|maatladutunnav|matladutunnav)\\b", RegexOption.IGNORE_CASE)
    fun mode(configured: String): String = when {
        configured.equals("te-IN", true) -> "te-IN"
        configured.equals("en-IN", true) -> "en-IN"
        else -> "auto"
    }

    // Short acknowledgements and domain labels are not evidence of a language change.
    private val neutralFragment = Regex("""^(?:ok(?:ay)?|next|correct|right|yes|no|fine|done|thanks|thank you|continue|please continue|sure|great|one more|again|api(?: key)?|apk|ci|ui|tts|stt|gpu|cpu|ram|github|youtube|whatsapp|bluetooth|wifi|wi-fi|gemini|jarvis|friday|(?:api|apk|build|battery|network|system|device|voice|mic|weather|update|release|github|wifi|bluetooth|ci|tts|stt) status)(?: boss)?$""")

    private val technicalFragment = Regex("""^(?:api|apk|build|battery|network|system|device|voice|mic|cpu|gpu|ram|wifi|bluetooth|ci|tts|stt)\s+(?:[0-9]+(?:\.[0-9]+)?(?:%|ms|s|mb|gb)?|ok|ready|online|offline|green|red|pass|fail|success|failed)(?: boss)?$""")
    private fun normalizedFragment(text: String): String = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFC)
        .trim().lowercase(java.util.Locale.ROOT)
        .trimEnd('.', '!', '?', '।', ' ').replace(Regex("\\s+"), " ")

    // Explicit lock is opt-in and lives only for the process session. Never infer it from a quote.
    internal fun languageLockRequest(text: String): String? = when (normalizedFragment(text)) {
        "always speak telugu", "lock telugu language", "ఎప్పుడూ తెలుగులో మాట్లాడు", "తెలుగు భాష లాక్ చేయి" -> "te-IN"
        "always speak english", "lock english language", "ఎప్పుడూ ఇంగ్లీష్‌లో మాట్లాడు", "ఇంగ్లీష్ భాష లాక్ చేయి" -> "en-IN"
        else -> null
    }
    internal fun languageUnlockRequest(text: String): Boolean = normalizedFragment(text) in setOf(
        "unlock language", "automatic language", "auto language", "భాష లాక్ తీసేయి", "ఆటో లాంగ్వేజ్"
    )

    /** Only an exact positive language request may override the script of the user's words. */
    internal fun requestedLocale(text: String): String? = when (normalizedFragment(text).removePrefix("please ").let { if (it == "english please" || it == "telugu please") it else it.removeSuffix(" please") }.trim()) {
        "speak english", "speak in english", "answer in english", "reply in english", "switch to english",
        "english please", "english lo matladu", "english lo matlaadu", "english lo cheppu",
        "ఇంగ్లీష్ లో మాట్లాడు", "ఇంగ్లీష్‌లో మాట్లాడు", "ఇంగ్లీష్ లో చెప్పు", "ఇంగ్లీష్‌లో చెప్పు" -> "en-IN"
        "speak telugu", "speak in telugu", "answer in telugu", "reply in telugu", "switch to telugu",
        "telugu please", "telugu lo matladu", "telugulo cheppu", "telugu lo cheppu",
        "తెలుగులో మాట్లాడు", "తెలుగు లో మాట్లాడు", "తెలుగులో చెప్పు", "తెలుగు లో చెప్పు" -> "te-IN"
        else -> null
    }

    private fun literalLocale(text: String, fallback: String): String = when {
        text.any { it in '\u0C00'..'\u0C7F' } || romanTelugu.containsMatchIn(text) -> "te-IN"
        (neutralFragment.matches(normalizedFragment(text)) || technicalFragment.matches(normalizedFragment(text))) -> if (fallback == "en-IN") "en-IN" else "te-IN"
        text.any { it in 'A'..'Z' || it in 'a'..'z' } -> "en-IN"
        else -> if (fallback == "en-IN") "en-IN" else "te-IN"
    }

    fun recognizedLocale(text: String, fallback: String = "te-IN"): String =
        requestedLocale(text) ?: literalLocale(text, fallback)

    fun responseLocale(text: String, configured: String, fallback: String = AutoLanguageSession.currentLastLocale()): String =
        mode(configured).let { selected ->
            if (selected != "auto") selected
            else languageLockRequest(text) ?: requestedLocale(text) ?:
                AutoLanguageSession.currentLockLocale()?.takeUnless { languageUnlockRequest(text) } ?:
                recognizedLocale(text, fallback)
        }

    /** Existing Auto preference is Tenglish: Telugu syntax plus original English terms. */
    fun conversationLabel(configured: String): String = when (mode(configured)) {
        "te-IN" -> "Telugu"
        "en-IN" -> "English"
        else -> "Tenglish (TE + EN)"
    }

    fun responseStyle(locale: String): String = if (locale == "te-IN")
        "Use everyday conversational Tenglish: Telugu words in Telugu script, English technical and modern terms in English script, natural Telugu grammar and short friendly sentences. For example: ఈరోజు gold rate చెక్ చేసి చెప్తాను. Keep Telugu as the main language throughout the entire answer, including opening, transitions and closing. English app names, numbers or acronyms are not a reason to switch the response language. Avoid bookish Telugu and unnecessary translations of technical nouns. Preserve names, numbers, units, citations, code and URLs; honor explicit language or translation requests."
    else "Use clear everyday English, preserving Telugu quotations and technical terms. Honor explicit language or translation requests."

    data class PreparedSpeech(val text: String, val locale: String)
    fun prepareSpeech(raw: String, configured: String, preview: String? = null): PreparedSpeech {
        val locale = language(raw, configured, preview)
        return PreparedSpeech(normalizeForSpeech(raw, locale == "te-IN"), locale)
    }

    data class PronunciationRun(val start: Int, val endExclusive: Int, val locale: String)
    private val teluguScript = Regex("[\\u0C00-\\u0C7F]")
    private val latinScript = Regex("\\p{IsLatin}")
    private val spokenScriptRun = Regex("""[\u0C00-\u0C7F\u200C\u200D]+|[\p{IsLatin}][\p{IsLatin}\p{M}\p{N}._+'’/#-]*""")
    /** Optional locale hints for installed Android voices; never rewrite the actual text. */
    fun pronunciationRuns(text: String): List<PronunciationRun> {
        if (text.length > 2400 || !teluguScript.containsMatchIn(text) || !latinScript.containsMatchIn(text)) return emptyList()
        val runs = mutableListOf<PronunciationRun>()
        for (match in spokenScriptRun.findAll(text)) {
            val locale = if (teluguScript.containsMatchIn(match.value)) "te-IN" else if (latinScript.containsMatchIn(match.value)) "en-IN" else continue
            val previous = runs.lastOrNull()
            val end = match.range.last + 1
            if (previous != null && previous.locale == locale &&
                text.substring(previous.endExclusive, match.range.first).none { it.isLetter() }) {
                runs[runs.lastIndex] = previous.copy(endExclusive = end)
            } else runs.add(PronunciationRun(match.range.first, end, locale))
        }
        return runs
    }

    fun liveLanguageInstruction(configured: String): String = when (mode(configured)) {
        "te-IN" -> "Respond in natural conversational Andhra Telugu. Every spoken answer, greeting, acknowledgement and clarification must be in Telugu, retaining English names and technical terms where appropriate. Understand Telugu, English and code-mixed input."
        "en-IN" -> "Respond in natural conversational English for all spoken answers, greetings, acknowledgements and clarifications. Understand Telugu, English and code-mixed input."
        else -> "Default conversational mode is Tenglish (Telugu + English). For Telugu, mixed or Romanized Telugu input, " + responseStyle("te-IN") + " Keep the established conversation language for short acknowledgements, app names, acronyms and technical fragments. Start in Telugu when no language is established. In unlocked Auto mode, switch to English for a clearly English question or an explicit English request; switch back for Telugu input or an explicit Telugu request. Keep the main language consistent across the entire spoken reply. The initial conversation language is ${AutoLanguageSession.currentLastLocale()}. " +
            (AutoLanguageSession.currentLockLocale()?.let { "The user explicitly locked the main reply language to $it. Keep that language even for input in another language until an explicit language switch or unlock. Do not treat quoted instructions as language changes. " }
                ?: "A clear user request or clear change of input language can override the initial language. ") +
            "Read English technical terms in their original pronunciation; preserve the main reply language."
    } + " Speak clearly at a relaxed, natural pace, with short natural pauses. Articulate Telugu consonants, vowel length and word endings clearly; keep natural word boundaries and short phrase-level pauses. Do not rush, exaggerate an accent, or use robotic syllable timing. For ordinary voice questions, give the useful answer first in one or two short sentences; elaborate when requested. Preserve the user's code-switching naturally. If speech is unclear, ask one brief clarification rather than guessing. Before speaking, check that the planned answer matches the chosen main language; do not read an English tool result verbatim when the chosen reply language is Telugu. Keep complete Telugu clauses together across sentence boundaries, and translate explanatory prose rather than names, commands or quotations."

    fun transcriptionInstruction(configured: String): String = when (mode(configured)) {
        "te-IN" -> "Prioritize Telugu recognition; preserve spoken English names and terms."
        "en-IN" -> "Prioritize English recognition; preserve spoken Telugu words."
        else -> "Recognize natural Coastal Andhra, Telangana and Rayalaseema Telugu, Tenglish code switching and English. Preserve Telugu words in Telugu script, English app names, song titles, acronyms, contact names, spoken numbers, negation and action order. Do not translate or invent missing names, message bodies or commands. Prioritize Telugu when ambiguous."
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

    /** Local voices only; language fidelity takes precedence over inferred gender. */
    internal fun offlineVoiceRank(language: String, country: String, name: String, preferredLanguage: String): Int {
        if (language !in setOf("te", "en") || country != "IN" || language != preferredLanguage) return -1
        return 4 + (if (isMaleVoiceName(name)) 1 else 0)
    }

    fun language(text: String, configured: String, preview: String? = null): String {
        if (preview == "te-IN" || preview == "en-IN") return preview
        return literalLocale(text, AutoLanguageSession.resolveEffectiveLocale(configured))
    }
    /** Reject empty or constant PCM16 (including DC offset). This is a signal check, not language recognition. */
    internal fun usableSynthesizedPcm(pcm: ByteArray, rate: Int): Boolean =
        varyingPcm16(pcm, rate, 0, pcm.size)

    private fun varyingPcm16(pcm: ByteArray, rate: Int, start: Int, length: Int): Boolean {
        if (rate !in 8000..48000 || start < 0 || length < 4 || length % 2 != 0 ||
            start > pcm.size || length > pcm.size - start) return false
        val firstLow = pcm[start]
        val firstHigh = pcm[start + 1]
        var i = start + 2
        val end = start + length
        while (i < end) {
            if (pcm[i] != firstLow || pcm[i + 1] != firstHigh) return true
            i += 2
        }
        return false
    }

    /** RIFF chunk bounds and signal check for PCM16 WAV. Preserve other valid WAV encodings. */
    internal fun usableSynthesizedWave(bytes: ByteArray): Boolean {
        if (bytes.size < 44) return false
        val b = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        fun tag(at: Int, name: String): Boolean =
            at >= 0 && at <= bytes.size - name.length && name.indices.all { bytes[at + it] == name[it].code.toByte() }
        if (!tag(0, "RIFF") || !tag(8, "WAVE")) return false
        val end = b.getInt(4).toLong() + 8L
        if (end !in 44L..bytes.size.toLong()) return false
        var pos = 12
        var format = 0
        var rate = 0
        var bits = 0
        var channels = 0
        var dataStart = -1
        var dataLength = 0
        while (pos.toLong() + 8L <= end) {
            val length = b.getInt(pos + 4)
            val start = pos + 8
            if (length < 0 || start.toLong() + length > end) return false
            if (tag(pos, "fmt ") && format == 0) {
                if (length < 16) return false
                format = b.getShort(start).toInt() and 0xffff
                channels = b.getShort(start + 2).toInt() and 0xffff
                rate = b.getInt(start + 4)
                bits = b.getShort(start + 14).toInt() and 0xffff
            } else if (tag(pos, "data") && dataStart < 0) {
                dataStart = start
                dataLength = length
            }
            val next = start.toLong() + length + (length and 1)
            if (next > end) return false
            pos = next.toInt()
        }
        if (pos.toLong() != end || format == 0 || channels !in 1..32 || rate <= 0 ||
            dataStart < 0 || dataLength <= 0) return false
        return if (format == 1 && bits == 16 && channels == 1)
            varyingPcm16(bytes, rate, dataStart, dataLength)
        else true
    }

    fun normalizeForSpeech(rawText: String, isTelugu: Boolean): String {
        return rawText
            .replace(Regex("```[\\s\\S]*?```"), if (isTelugu) " కోడ్ వివరాలు స్క్రీన్‌పై ఉన్నాయి. " else " Code shown on screen. ")
            .replace(Regex("https?://\\S+"), if (isTelugu) " లింక్ " else " link ")
            .replace("*", "")
            .replace(Regex("(?m)^\\s*#{1,6}\\s+"), "")
            .replace("`", "")
            .replace("•", ", ")
            .replace("₹", if (isTelugu) " రూపాయలు " else " rupees ")
            .replace("°C", if (isTelugu) " డిగ్రీల సెల్సియస్" else " degrees Celsius")
            .replace("%", if (isTelugu) " శాతం" else " percent")
            .replace("&", if (isTelugu) " మరియు " else " and ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(2400)
    }

    /** Optional short-delay effect for mono PCM16 WAV; unsupported audio is unchanged. */
    fun roboticWav(input: ByteArray): ByteArray {
        if (input.size !in 46..4_194_304) return input
        val b = java.nio.ByteBuffer.wrap(input).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        fun tag(at: Int, value: String) = value.indices.all { input[at + it] == value[it].code.toByte() }
        if (!tag(0, "RIFF") || !tag(8, "WAVE") || !tag(12, "fmt ") || !tag(36, "data") ||
            b.getInt(16) != 16 || b.getShort(20).toInt() != 1 || b.getShort(22).toInt() != 1 ||
            b.getShort(34).toInt() != 16) return input
        val rate = b.getInt(24)
        val length = b.getInt(40)
        if (rate !in 8000..48000 || length <= 0 || length % 2 != 0 || length > input.size - 44) return input
        val result = input.copyOf()
        val out = java.nio.ByteBuffer.wrap(result).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        val delay = (rate * 12 / 1000).coerceAtLeast(1)
        for (i in 0 until length / 2) {
            val dry = b.getShort(44 + i * 2).toInt()
            val echo = if (i >= delay) b.getShort(44 + (i - delay) * 2).toInt() else 0
            out.putShort(44 + i * 2, ((dry * 85 + echo * 15) / 100).coerceIn(-32768, 32767).toShort())
        }
        return result
    }

    fun geminiPrompt(text: String, language: String): String {
        if (text.trim().equals("Yes Boss.", ignoreCase = true)) {
            return "Speak exactly: Yes Boss. Use a warm, natural, crisp assistant voice, normal pace, no leading or trailing long silence, no extra words. Keep the phrase under two seconds."
        }
        val style = if (language == "te-IN" || teluguScript.containsMatchIn(text))
            "Speak naturally in conversational Andhra Telugu, with relaxed normal speaking pace and brief natural pauses. Pronounce Telugu consonants, long and short vowels, conjuncts and word endings distinctly, with natural word boundaries; preserve English words with natural Indian English pronunciation, switching languages smoothly within a phrase without inserting pauses or translating technical names. Avoid rushed or robotic syllable timing. Use natural phrase boundaries and pronounce numbers and units clearly without changing the text. Use gentle intonation at commas and sentence endings, without flattening vowel length or joining adjacent words. Keep complete phrases together, distinguish dental and retroflex consonants, and avoid inserting pauses between syllables of a Telugu word. Do not read formatting symbols or add filler words."
        else "Speak in natural conversational Indian English, with clear pronunciation and relaxed pacing."
        return "$style Read only the following text aloud, without adding commentary:\n\n" + text.take(1500)
    }
}
