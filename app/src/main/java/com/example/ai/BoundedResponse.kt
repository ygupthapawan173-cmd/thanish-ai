package com.example.ai

import okhttp3.Response
import java.io.IOException

/** Bound decoded HTTP JSON (including gzip); reject rather than truncate. */
internal fun Response.boundedJsonText(maxBytes: Long = 8L * 1024 * 1024): String {
    require(maxBytes in 1..(32L * 1024 * 1024))
    val data = body ?: throw IOException("Empty provider response")
    if (data.contentLength() > maxBytes) throw IOException("Provider response exceeds safe size")
    val source = data.source()
    if (source.request(maxBytes + 1)) throw IOException("Provider response exceeds safe size")
    return source.readUtf8()
}

/** Speech only: retain source links in the displayed reply, not the spoken sentence. */
internal fun formatForSpeech(raw: String, maxChars: Int = 240): String {
    val limit = maxChars.coerceIn(1, 1_500)
    val clean = raw.replace(Regex("""https?://[^\s\]]+""", RegexOption.IGNORE_CASE), "")
        .replace(Regex("""\[\d+]|\[\s*]"""), "")
        .replace(Regex("""\s+"""), " ").trim()
    if (clean.length <= limit) return clean
    val sentences = clean.split(Regex("""(?<=[.!?।])\s+"""))
    val out = StringBuilder()
    for (sentence in sentences) {
        val extra = if (out.isEmpty()) 0 else 1
        if (out.length + extra + sentence.length > limit) break
        if (extra != 0) out.append(' ')
        out.append(sentence)
    }
    if (out.isNotEmpty()) return out.toString()
    return AgentExecutionPolicy.boundedContext(clean, limit - 1).trimEnd() + "…"
}
