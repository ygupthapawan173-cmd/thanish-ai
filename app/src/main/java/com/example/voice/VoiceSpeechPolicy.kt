package com.example.voice

internal object VoiceSpeechPolicy {
    // Shared selection for Live, persisted preferences and Gemini speech synthesis.
    val geminiNaturalVoices = listOf("Charon", "Fenrir", "Puck", "Kore", "Aoede")
    fun geminiVoice(name: String): String = name.takeIf { it in geminiNaturalVoices } ?: "Charon"

    // Android Voice has no gender field. Never infer male from a substring of "female".
    fun isMaleVoiceName(name: String): Boolean {
        val id = name.lowercase(java.util.Locale.ROOT)
        if ("female" in id || "woman" in id) return false
        return id in setOf("te-in-x-teb-local", "te-in-x-ted-local", "en-in-x-end-local") ||
            Regex("(?:^|[^a-z])male(?:$|[^a-z])").containsMatchIn(id)
    }

    fun language(text: String, configured: String, preview: String? = null): String {
        if (preview == "te-IN" || preview == "en-IN") return preview
        if (text.any { it in '\u0C00'..'\u0C7F' }) return "te-IN"
        if (text.any { it in 'A'..'Z' || it in 'a'..'z' }) return "en-IN"
        return if (configured.startsWith("te")) "te-IN" else "en-IN"
    }
    fun geminiPrompt(text: String, language: String): String {
        val style = if (language == "te-IN")
            "Speak naturally in conversational Andhra Telugu, with relaxed normal speaking pace and brief natural pauses. Pronounce Telugu words clearly and preserve English words with natural English pronunciation. Avoid rushed or robotic syllable timing."
        else "Speak in natural conversational Indian English, with clear pronunciation and relaxed pacing."
        return "$style Read only the following text aloud, without adding commentary:\n\n" + text.take(1500)
    }
}
