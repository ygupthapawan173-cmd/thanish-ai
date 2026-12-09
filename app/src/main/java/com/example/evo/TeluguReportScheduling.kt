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


/** Owner-configured, read-only public website monitor. Never executes page content. */
internal object WebsiteWatchPolicy {
    private const val PREFS = "jarvis_public_website_watch"
    private const val WORK = "jarvis-public-website-watch"
    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val plainHttps = Regex("""https://[A-Za-z0-9][A-Za-z0-9.-]*(?::443)?(?:/[A-Za-z0-9._~%/!$&'()*+,;=:@-]*)?""", RegexOption.IGNORE_CASE)

    fun normalizedUrl(raw: String): String? {
        val value = raw.trim()
        if (value.length !in 9..500 || !plainHttps.matches(value)) return null
        val uri = runCatching { java.net.URI(value) }.getOrNull() ?: return null
        val host = uri.host?.lowercase(java.util.Locale.ROOT) ?: return null
        if (uri.scheme.lowercase(java.util.Locale.ROOT) != "https" || uri.userInfo != null ||
            uri.rawQuery != null || uri.rawFragment != null || uri.port !in setOf(-1, 443) ||
            !host.contains('.') || host.endsWith(".local") || host.endsWith(".internal") ||
            host.endsWith(".localhost") || host.endsWith(".test") || host.all { it.isDigit() || it == '.' }) return null
        return value
    }

    fun currentUrl(context: Context): String = prefs(context).getString("url", "").orEmpty()
    fun status(context: Context): String = prefs(context).getString("status", "Not scheduled.").orEmpty()

    suspend fun start(context: Context, raw: String): Boolean {
        val url = normalizedUrl(raw) ?: return false
        if (!kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                com.example.ai.WebResearchClient().isPublicHttpsUrl(url)
            }) return false
        val token = java.util.UUID.randomUUID().toString()
        return runCatching {
            synchronized(this) {
                val request = PeriodicWorkRequestBuilder<WebsiteWatchWorker>(15, TimeUnit.MINUTES)
                    .setConstraints(androidx.work.Constraints.Builder()
                        .setRequiredNetworkType(androidx.work.NetworkType.CONNECTED).build())
                    .setInputData(androidx.work.workDataOf("generation" to token))
                    .build()
                check(prefs(context).edit().clear().putString("url", url).putString("generation", token)
                    .putString("status", "Scheduled; initial fingerprint pending.").commit())
                WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK,
                    ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE, request)
            }
            true
        }.getOrElse { stop(context); false }
    }

    @Synchronized fun stop(context: Context) {
        prefs(context).edit().clear().commit()
        WorkManager.getInstance(context).cancelUniqueWork(WORK)
    }

    @Synchronized fun selected(context: Context, token: String): String? =
        currentUrl(context).takeIf { token.isNotBlank() && prefs(context).getString("generation", "") == token }

    @Synchronized fun record(context: Context, token: String, digest: String?): Boolean {
        if (selected(context, token).isNullOrBlank()) return false
        val storage = prefs(context)
        val old = storage.getString("hash", null)
        val changed = digest != null && old != null && old != digest
        val previousChanges = storage.getInt("changes", 0).coerceAtLeast(0)
        val changes = if (changed && previousChanges < Int.MAX_VALUE) previousChanges + 1 else previousChanges
        val now = java.time.ZonedDateTime.now().toString().substringBefore('[')
        val status = when {
            digest == null -> "Last check unavailable"
            old == null -> "Baseline captured"
            changed -> "Text change detected"
            else -> "No text change"
        } + " · Changes: " + changes + " · " + now
        val edit = storage.edit().putString("status", status).putInt("changes", changes)
        if (digest != null) edit.putString("hash", digest)
        return edit.commit() && changed
    }
}

class WebsiteWatchWorker(context: Context, params: androidx.work.WorkerParameters) :
    androidx.work.CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val generation = inputData.getString("generation").orEmpty()
        val url = WebsiteWatchPolicy.selected(applicationContext, generation) ?: return Result.success()
        // Existing protected website transport validates DNS and denies redirects.
        val content = com.example.ai.WebResearchClient()
            .fetchUntrustedWebsiteSummary(url).getOrNull()
        val digest = content?.let {
            java.security.MessageDigest.getInstance("SHA-256").digest(it.toByteArray(Charsets.UTF_8))
                .joinToString("") { byte -> "%02x".format(byte) }
        }
        val changed = WebsiteWatchPolicy.record(applicationContext, generation, digest)
        if (changed) runCatching {
            val manager = applicationContext.getSystemService(android.app.NotificationManager::class.java)
            if (manager != null && manager.areNotificationsEnabled() &&
                WebsiteWatchPolicy.selected(applicationContext, generation) == url) {
                val channel = "jarvis_website_watch"
                if (android.os.Build.VERSION.SDK_INT >= 26) manager.createNotificationChannel(
                    android.app.NotificationChannel(channel, "Website changes", android.app.NotificationManager.IMPORTANCE_DEFAULT))
                val notification = androidx.core.app.NotificationCompat.Builder(applicationContext, channel)
                    .setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle("JARVIS website watch")
                    .setContentText("A monitored page changed. Open Control Center for details.")
                    .setVisibility(androidx.core.app.NotificationCompat.VISIBILITY_PRIVATE)
                    .setAutoCancel(true).build()
                manager.notify(79104, notification)
            }
        }
        return Result.success()
    }
}


/** No retry: owner authorization is consumed even when physical delivery cannot be confirmed. */
class OwnedIrSleepWorker(context: Context, params: androidx.work.WorkerParameters) :
    androidx.work.CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val token = inputData.getString("token").orEmpty()
        if (token.isNotBlank()) com.example.control.PhoneControlManager(applicationContext).transmitScheduledIr(token)
        return Result.success()
    }
}
