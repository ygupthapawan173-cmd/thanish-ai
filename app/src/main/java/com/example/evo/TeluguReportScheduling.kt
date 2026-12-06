package com.example.evo

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.time.Duration
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/** Durable once-per-day scheduling of the Telugu report delivery. */
object TeluguReportScheduling {
    const val WORK_NAME = "jarvis-daily-telugu-report"
    private val IST: ZoneId = ZoneId.of("Asia/Kolkata")

    fun schedule(context: Context) {
        val request = PeriodicWorkRequestBuilder<DailyTeluguVoiceWorker>(1, TimeUnit.DAYS)
            .setInitialDelay(initialDelayMillis(), TimeUnit.MILLISECONDS)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    /** Milliseconds until the next 09:00 IST delivery window. */
    fun initialDelayMillis(now: ZonedDateTime = ZonedDateTime.now(IST)): Long {
        var next = now.withHour(TeluguReportGate.SCHEDULE_HOUR_IST)
            .withMinute(0)
            .withSecond(0)
            .withNano(0)
        if (!next.isAfter(now)) next = next.plusDays(1)
        return Duration.between(now, next).toMillis()
    }
}
