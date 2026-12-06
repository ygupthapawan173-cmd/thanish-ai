package com.example.evo

import java.time.LocalDate
import java.time.LocalDateTime

data class TeluguReportDecision(val speak: Boolean, val reason: String)

/**
 * Pure once-per-day delivery policy for the daily Telugu report.
 *
 * Kept free of Android types so the exact delivery rules are unit-testable:
 * scheduled hour, once per IST day, freshness, lock-screen privacy and mic ownership.
 */
object TeluguReportGate {
    const val SCHEDULE_HOUR_IST = 9

    const val REASON_BEFORE_SCHEDULE = "before_schedule_hour"
    const val REASON_ALREADY_SPOKEN = "already_spoken_today"
    const val REASON_NO_REPORT = "no_report_available"
    const val REASON_STALE_REPORT = "report_not_for_today"
    const val REASON_DEVICE_LOCKED = "device_locked"
    const val REASON_MIC_BUSY = "microphone_busy"
    const val REASON_SPEAK = "speak"

    fun isDue(todayIst: LocalDate, lastSpokenDateIst: String?, nowIst: LocalDateTime, hourIst: Int = SCHEDULE_HOUR_IST): Boolean {
        if (nowIst.hour < hourIst.coerceIn(0, 23)) return false
        return lastSpokenDateIst != todayIst.toString()
    }

    fun decide(
        report: DailyTeluguReport?,
        todayIst: LocalDate,
        nowIst: LocalDateTime,
        lastSpokenDateIst: String?,
        deviceLocked: Boolean,
        micBusy: Boolean,
        hourIst: Int = SCHEDULE_HOUR_IST
    ): TeluguReportDecision {
        if (nowIst.hour < hourIst.coerceIn(0, 23)) return TeluguReportDecision(false, REASON_BEFORE_SCHEDULE)
        if (lastSpokenDateIst == todayIst.toString()) return TeluguReportDecision(false, REASON_ALREADY_SPOKEN)
        if (report == null || report.spokenTeluguText.isBlank()) {
            return TeluguReportDecision(false, REASON_NO_REPORT)
        }
        if (!report.isForDate(todayIst)) return TeluguReportDecision(false, REASON_STALE_REPORT)
        // Never speak over a locked device or while a voice session owns the mic.
        if (deviceLocked) return TeluguReportDecision(false, REASON_DEVICE_LOCKED)
        if (micBusy) return TeluguReportDecision(false, REASON_MIC_BUSY)
        return TeluguReportDecision(true, REASON_SPEAK)
    }
}
