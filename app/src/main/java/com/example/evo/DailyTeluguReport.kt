package com.example.evo

import org.json.JSONObject
import java.time.LocalDate

/**
 * A single daily Telugu report produced by the V1000 autonomous evolution engine.
 *
 * The parser is deliberately strict: an unparseable, blank, wrong-date or
 * wrong-route payload is rejected rather than spoken, so the device never invents
 * or replays stale reporting.
 */
data class DailyTeluguReport(
    val dateIst: String,
    val generatedAtIst: String,
    val spokenTeluguText: String,
    val voiceRoute: String
) {
    fun isForDate(todayIst: LocalDate): Boolean = dateIst == todayIst.toString()

    companion object {
        const val VOICE_ROUTE = "JARVIS_V1000_VERIFIED_TTS_PIPELINE"

        fun parse(raw: String?): DailyTeluguReport? {
            if (raw.isNullOrBlank()) return null
            return runCatching {
                val obj = JSONObject(raw)
                val date = obj.optString("date_ist", "").trim()
                val text = obj.optString("spoken_telugu_text", "").trim()
                val route = obj.optString("voice_route", "").trim()
                if (text.isEmpty() || route != VOICE_ROUTE) return null
                LocalDate.parse(date)
                DailyTeluguReport(
                    dateIst = date,
                    generatedAtIst = obj.optString("generated_at_ist", "").trim(),
                    spokenTeluguText = text,
                    voiceRoute = route
                )
            }.getOrNull()
        }
    }
}
