package com.example.ai

internal object GeminiCompatibility {
    fun isTts(id: String): Boolean = id.lowercase().contains("tts") || id.lowercase().contains("text-to-speech")
    fun isLive(id: String): Boolean = id.lowercase().let { "live" in it || "native-audio" in it }
    fun isChat(id: String): Boolean = id.removePrefix("models/").lowercase().let { it.startsWith("gemini-") && !isTts(it) && !isLive(it) && listOf("embedding", "image", "imagen", "robotics", "computer-use").none { part -> part in it } }
    fun isModalityMismatch(message: String): Boolean = message.lowercase().let { "http 400" in it && ("modality" in it || "modalities" in it || "audio output" in it || "text output" in it || "only supports audio" in it) }
    fun canDowngrade(message: String, hasTools: Boolean, hasToolHistory: Boolean): Boolean {
        val m = message.lowercase()
        return hasTools && !hasToolHistory && m.contains("http 400") &&
            ((m.contains("function calling") || m.contains("function declarations") || m.contains("tools")) &&
            (m.contains("not enabled") || m.contains("not supported") || m.contains("unsupported") || m.contains("does not support") || m.contains("not available")))
    }
    // A model access rejection is not necessarily a rejected API key.
    fun isModelAccessDenied(message: String): Boolean {
        val m = message.lowercase(java.util.Locale.ROOT)
        return "http 403" in m && "model" in m &&
            listOf("access", "permission", "not available", "not enabled", "not supported").any { it in m } &&
            listOf("api key invalid", "api key not valid", "api key expired", "api key blocked", "billing disabled", "project-wide", "project wide").none { it in m }
    }

    fun isIncompleteStream(message: String): Boolean = message.lowercase(java.util.Locale.ROOT).let {
        "incomplete gemini stream" in it || "empty gemini stream" in it || "invalid gemini stream frame" in it
    }

    fun tryAnotherTextModel(message: String): Boolean {
        val m = message.lowercase(java.util.Locale.ROOT)
        if (isModelAccessDenied(message)) return true
        if ("http 400" in m && "model" in m &&
            listOf("not supported", "does not support", "unsupported", "not available", "not enabled").any { it in m }) return true
        return tryAnotherModel(message) || "empty gemini model response" in m || isIncompleteStream(message)
    }

    fun tryAnotherModel(message: String): Boolean = listOf("HTTP 404", "HTTP 429", "HTTP 500", "HTTP 502", "HTTP 503", "HTTP 504").any { message.contains(it,ignoreCase=true) } || isModalityMismatch(message) || canDowngrade(message, true, false)
}
