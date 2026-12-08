package com.example.evo

import android.app.KeyguardManager
import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.BuildConfig
import com.example.control.AgentHudBus
import java.time.ZonedDateTime
import com.example.data.OmegaPreferences
import com.example.voice.TeluguTtsController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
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
        val started = ZonedDateTime.now(zone)
        val today = started.toLocalDate()
        val now = started.toLocalDateTime()
        val prefs = applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val lastSpoken = prefs.getString(KEY_LAST_SPOKEN_DATE, null)

        val config = TeluguReportScheduling.config(applicationContext)
        if (!config.enabled || !TeluguReportGate.isDue(today, lastSpoken, now, config.hour)) return Result.success()

        val store = TeluguReportStore(applicationContext)
        val preferences = OmegaPreferences(applicationContext)
        if (!preferences.settings.value.autoSpeak || preferences.settings.value.micPrivacyMuted || preferences.settings.value.silentExecution) return Result.success()
        val report = withContext(Dispatchers.IO) {
            if (config.preferRemote) {
                if (store.hasRemoteSource()) store.refreshFromRemote(today)
                DailyTeluguReport.parse(store.readLocal())?.takeIf { it.isForDate(today) }
            } else null
        } ?: localReport(started, preferences.settings.value)

        val locked = runCatching {
            applicationContext.getSystemService(KeyguardManager::class.java).isDeviceLocked
        }.getOrDefault(true)
        val micBusy = !audioIdle()

        val decision = TeluguReportGate.decide(
            report = report,
            todayIst = today,
            nowIst = now,
            lastSpokenDateIst = lastSpoken,
            deviceLocked = locked,
            micBusy = micBusy,
            hourIst = config.hour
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

        if (LocalDate.now(zone) != today) return Result.retry()
        val spoken = speakLocalOnly(report.spokenTeluguText)
        return if (spoken) {
            prefs.edit().putString(KEY_LAST_SPOKEN_DATE, today.toString()).apply()
            Result.success()
        } else {
            Result.retry()
        }
    }

    private fun localReport(now: ZonedDateTime, settings: com.example.data.OmegaSettings): DailyTeluguReport {
        val wake = if (settings.wakeWordEnabled) "ఆన్" else "ఆఫ్"
        val ai = if (settings.geminiEnabled) "ఆన్" else "ఆఫ్"
        val text = "బాస్, ఇది నా స్థానిక రోజువారీ నివేదిక. యాప్ వెర్షన్ ${BuildConfig.VERSION_NAME}. " +
            "వేక్ వర్డ్ సెట్టింగ్ $wake. జెమినీ సెట్టింగ్ $ai. " +
            "సర్వర్ నుండి నిర్ధారించిన కోడ్ మార్పుల నివేదిక అందుబాటులో లేదు. " +
            "ఈ స్థానిక నివేదికలో ధృవీకరించని అప్‌డేట్లు లేదా సమస్యల సంఖ్యను చెప్పడం లేదు."
        return DailyTeluguReport(now.toLocalDate().toString(), now.toOffsetDateTime().toString(), text, DailyTeluguReport.VOICE_ROUTE)
    }

    private fun audioIdle(): Boolean = runCatching {
        !AgentHudBus.isMainMicBusy.value && !AgentHudBus.isTtsBusy.value &&
            !com.example.voice.VoiceMic.lease.isBusy() &&
            applicationContext.getSystemService(android.media.AudioManager::class.java)?.mode ==
                android.media.AudioManager.MODE_NORMAL
    }.getOrDefault(false)

    private suspend fun speakLocalOnly(text: String): Boolean = withContext(Dispatchers.Main) {
        if (text.isBlank()) return@withContext false
        val preferences = OmegaPreferences(applicationContext)
        if (!TeluguReportScheduling.config(applicationContext).enabled || !preferences.settings.value.autoSpeak || preferences.settings.value.micPrivacyMuted || preferences.settings.value.silentExecution) return@withContext false
        if (runCatching { applicationContext.getSystemService(KeyguardManager::class.java).isDeviceLocked }.getOrDefault(true) ||
            !audioIdle()) return@withContext false
        val controller = TeluguTtsController(
            context = applicationContext,
            backgroundOwned = true,
            cloudSettings = { preferences.settings.value },
            slotManager = null,
            // Local-only report speech, gated by the owner's own auto-speak/privacy settings.
            backgroundCloudAllowed = {
                preferences.settings.value.autoSpeak && !preferences.settings.value.micPrivacyMuted &&
                    !preferences.settings.value.silentExecution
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
