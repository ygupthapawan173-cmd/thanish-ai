package com.example

import com.example.evo.DailyTeluguReport
import com.example.evo.TeluguReportGate
import com.example.evo.TeluguReportScheduling
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class DailyTeluguReportGateTest {

    private val today: LocalDate = LocalDate.of(2026, 12, 6)

    private fun payload(
        date: String = today.toString(),
        text: String = "బాస్, ఈరోజు నా V1000 కోడ్‌బేస్‌ను పరిశీలించాను.",
        route: String = DailyTeluguReport.VOICE_ROUTE
    ): String = """
        {
          "date_ist": "$date",
          "generated_at_ist": "${date}T09:00:00+05:30",
          "spoken_telugu_text": "$text",
          "voice_route": "$route",
          "verified_metrics": {"bugs_fixed": 2}
        }
    """.trimIndent()

    @Test
    fun parsesValidReport() {
        val report = DailyTeluguReport.parse(payload())
        assertEquals(today.toString(), report?.dateIst)
        assertTrue(report?.isForDate(today) == true)
    }

    @Test
    fun rejectsMalformedOrUnsafePayloads() {
        assertNull(DailyTeluguReport.parse(null))
        assertNull(DailyTeluguReport.parse(""))
        assertNull(DailyTeluguReport.parse("not json"))
        assertNull(DailyTeluguReport.parse(payload(text = "   ")))
        assertNull(DailyTeluguReport.parse(payload(date = "06-12-2026")))
        assertNull(DailyTeluguReport.parse(payload(route = "UNVERIFIED_TTS")))
        assertNull(DailyTeluguReport.parse(payload().replace("T09:00:00+05:30", "T25:00:00+05:30")))
        assertNull(DailyTeluguReport.parse(payload(text = "x".repeat(4097))))
    }

    @Test
    fun speaksOncePerIstDay() {
        val atTen = LocalDateTime.of(2026, 12, 6, 10, 0)
        assertTrue(TeluguReportGate.isDue(today, null, atTen))
        assertFalse(TeluguReportGate.isDue(today, today.toString(), atTen))
        val atEight = LocalDateTime.of(2026, 12, 6, 8, 59)
        assertFalse(TeluguReportGate.isDue(today, null, atEight))
    }

    @Test
    fun configuredHourControlsDelivery() {
        val atTen = LocalDateTime.of(2026, 12, 6, 10, 0)
        assertFalse(TeluguReportGate.isDue(today, null, atTen, 11))
        assertTrue(TeluguReportGate.isDue(today, null, atTen, 10))
        val report = DailyTeluguReport.parse(payload())
        assertFalse(TeluguReportGate.decide(report, today, atTen, null, false, false, 11).speak)
    }

    @Test
    fun schedulesNextDeliverWindowAtNineIst() {
        val ist = java.time.ZoneId.of("Asia/Kolkata")
        val beforeNine = java.time.ZonedDateTime.of(2026, 12, 6, 8, 0, 0, 0, ist)
        assertEquals(60 * 60 * 1000L, TeluguReportScheduling.initialDelayMillis(beforeNine))

        val afterNine = java.time.ZonedDateTime.of(2026, 12, 6, 9, 30, 0, 0, ist)
        assertEquals(23 * 60 * 60 * 1000L + 30 * 60 * 1000L, TeluguReportScheduling.initialDelayMillis(afterNine))
    }

    @Test
    fun gateRefusesStaleLockedOrBusyStates() {
        val report = DailyTeluguReport.parse(payload())!!
        val atTen = LocalDateTime.of(2026, 12, 6, 10, 0)
        val speak = TeluguReportGate.decide(report, today, atTen, null, false, false)
        assertTrue(speak.speak)
        assertEquals(TeluguReportGate.REASON_SPEAK, speak.reason)

        assertEquals(
            TeluguReportGate.REASON_ALREADY_SPOKEN,
            TeluguReportGate.decide(report, today, atTen, today.toString(), false, false).reason
        )
        assertEquals(
            TeluguReportGate.REASON_NO_REPORT,
            TeluguReportGate.decide(null, today, atTen, null, false, false).reason
        )
        assertEquals(
            TeluguReportGate.REASON_STALE_REPORT,
            TeluguReportGate.decide(
                DailyTeluguReport.parse(payload(date = "2026-12-05")),
                today, atTen, null, false, false
            ).reason
        )
        assertEquals(
            TeluguReportGate.REASON_DEVICE_LOCKED,
            TeluguReportGate.decide(report, today, atTen, null, true, false).reason
        )
        assertEquals(
            TeluguReportGate.REASON_MIC_BUSY,
            TeluguReportGate.decide(report, today, atTen, null, false, true).reason
        )
        assertEquals(
            TeluguReportGate.REASON_BEFORE_SCHEDULE,
            TeluguReportGate.decide(report, today, LocalDateTime.of(2026, 12, 6, 7, 0), null, false, false).reason
        )
    }
}
