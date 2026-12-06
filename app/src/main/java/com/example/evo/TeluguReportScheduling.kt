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
    private const val CHECK_WORK = "jarvis-daily-telugu-report-window"
    private const val KEY_ENABLED = "daily_report_enabled"
    private const val KEY_HOUR = "daily_report_hour"
    private const val KEY_REMOTE = "daily_report_remote"

    data class Config(val enabled: Boolean = true, val hour: Int = 9, val preferRemote: Boolean = true)

    fun config(context: Context): Config {
        val prefs = context.getSharedPreferences(DailyTeluguVoiceWorker.PREFS, Context.MODE_PRIVATE)
        return Config(prefs.getBoolean(KEY_ENABLED, true), prefs.getInt(KEY_HOUR, 9).coerceIn(0, 23), prefs.getBoolean(KEY_REMOTE, true))
    }

    fun save(context: Context, config: Config) {
        context.getSharedPreferences(DailyTeluguVoiceWorker.PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_ENABLED, config.enabled).putInt(KEY_HOUR, config.hour.coerceIn(0, 23))
            .putBoolean(KEY_REMOTE, config.preferRemote).apply()
        schedule(context)
    }

    fun schedule(context: Context) {
        val manager = WorkManager.getInstance(context.applicationContext)
        manager.cancelUniqueWork(WORK_NAME)
        if (!config(context).enabled) {
            manager.cancelUniqueWork(CHECK_WORK)
            return
        }
        // Frequent bounded checks allow delivery after an unlock or a changed schedule.
        // The worker enforces the once-per-IST-day and privacy gates.
        val request = PeriodicWorkRequestBuilder<DailyTeluguVoiceWorker>(15, TimeUnit.MINUTES)
            .setBackoffCriteria(BackoffPolicy.LINEAR, 15, TimeUnit.MINUTES)
            .build()
        manager.enqueueUniquePeriodicWork(CHECK_WORK, ExistingPeriodicWorkPolicy.KEEP, request)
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
