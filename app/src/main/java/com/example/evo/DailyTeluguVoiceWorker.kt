package com.example.evo

import android.app.KeyguardManager
import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.control.AgentHudBus
import com.example.data.OmegaPreferences
import com.example.voice.TeluguTtsController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Speaks the daily Telugu report through the existing verified JARVIS speech pipeline.
 *
 * Delivery is intentionally conservative: local-only synthesis (no cloud audio), one
 * speech per IST day, never while the device is locked or the mic is owned by a session.
 */
class DailyTeluguVoiceWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val zone = ZoneId.of("Asia/Kolkata")
        val today = LocalDate.now(zone)
        val now = LocalDateTime.now(zone)
        val prefs = applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val lastSpoken = prefs.getString(KEY_LAST_SPOKEN_DATE, null)

        if (!TeluguReportGate.isDue(today, lastSpoken, now)) return Result.success()

        val store = TeluguReportStore(applicationContext)
        val preferences = OmegaPreferences(applicationContext)
        if (!preferences.settings.value.autoSpeak || preferences.settings.value.micPrivacyMuted) return Result.success()
        val report = withContext(Dispatchers.IO) {
            store.refreshFromRemote(today)
            DailyTeluguReport.parse(store.readLocal())
        }

        val locked = runCatching {
            applicationContext.getSystemService(KeyguardManager::class.java).isDeviceLocked
        }.getOrDefault(true)
        val micBusy = runCatching { AgentHudBus.isMainMicBusy.value }.getOrDefault(true)

        val decision = TeluguReportGate.decide(
            report = report,
            todayIst = today,
            nowIst = now,
            lastSpokenDateIst = lastSpoken,
            deviceLocked = locked,
            micBusy = micBusy
        )
        if (!decision.speak) {
            return when (decision.reason) {
                TeluguReportGate.REASON_DEVICE_LOCKED,
                TeluguReportGate.REASON_MIC_BUSY -> Result.retry()
                TeluguReportGate.REASON_NO_REPORT,
                TeluguReportGate.REASON_STALE_REPORT -> if (store.hasRemoteSource() && runAttemptCount < 5) Result.retry() else Result.success()
                else -> Result.success()
            }
        }

        val spoken = speakLocalOnly(report?.spokenTeluguText.orEmpty())
        return if (spoken) {
            prefs.edit().putString(KEY_LAST_SPOKEN_DATE, today.toString()).apply()
            Result.success()
        } else {
            Result.retry()
        }
    }

    private suspend fun speakLocalOnly(text: String): Boolean = withContext(Dispatchers.Main) {
        if (text.isBlank()) return@withContext false
        val preferences = OmegaPreferences(applicationContext)
        if (!preferences.settings.value.autoSpeak || preferences.settings.value.micPrivacyMuted) return@withContext false
        if (runCatching { applicationContext.getSystemService(KeyguardManager::class.java).isDeviceLocked }.getOrDefault(true) ||
            AgentHudBus.isMainMicBusy.value) return@withContext false
        val controller = TeluguTtsController(
            context = applicationContext,
            backgroundOwned = true,
            cloudSettings = { preferences.settings.value },
            slotManager = null,
            // Local-only report speech, gated by the owner's own auto-speak/privacy settings.
            backgroundCloudAllowed = {
                preferences.settings.value.autoSpeak && !preferences.settings.value.micPrivacyMuted
            }
        )
        try {
            controller.configure("te-IN", localOnly = true)
            val finished = CompletableDeferred<Boolean>()
            controller.setOnSpeechFinished { finished.complete(controller.lastSpeechSucceeded) }
            controller.speak(text, previewLanguage = "te-IN")
            withTimeoutOrNull(SPEECH_TIMEOUT_MS) { finished.await() } ?: false
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            false
        } finally {
            runCatching { controller.release() }
        }
    }

    companion object {
        const val PREFS = "jarvis_evo_daily_report"
        const val KEY_LAST_SPOKEN_DATE = "last_spoken_date_ist"
        private const val SPEECH_TIMEOUT_MS = 120_000L
    }
}
