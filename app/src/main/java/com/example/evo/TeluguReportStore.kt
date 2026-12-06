package com.example.evo

import android.content.Context
import com.example.BuildConfig
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import android.util.AtomicFile
import java.util.concurrent.TimeUnit

/**
 * Device-side cache of the daily Telugu report JSON.
 *
 * The report is produced by the autonomous runner. The device either receives it as a
 * file drop into its own storage, or refreshes it from an owner-configured public HTTPS
 * URL. No credentials are used or stored here.
 */
class TeluguReportStore(
    private val appContext: Context,
    private val remoteUrl: String = BuildConfig.EVO_REPORT_URL,
    private val httpClient: OkHttpClient = DEFAULT_CLIENT
) {
    private val reportFile: File
        get() = File(File(appContext.filesDir, "evo"), FILE_NAME)

    fun readLocal(): String? = synchronized(CACHE_LOCK) {
        runCatching {
            AtomicFile(reportFile).openRead().use { stream ->
                val buffer = java.io.ByteArrayOutputStream()
                val chunk = ByteArray(4096)
                while (true) {
                    val count = stream.read(chunk)
                    if (count < 0) break
                    if (buffer.size().toLong() + count > MAX_REPORT_BYTES) return@use null
                    buffer.write(chunk, 0, count)
                }
                buffer.toString(Charsets.UTF_8.name()).takeIf { DailyTeluguReport.parse(it) != null }
            }
        }.getOrNull()
    }

    fun writeLocal(raw: String): Boolean = synchronized(CACHE_LOCK) {
        val bytes = raw.toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_REPORT_BYTES || DailyTeluguReport.parse(raw) == null) return@synchronized false
        runCatching {
            val file = reportFile
            file.parentFile?.mkdirs()
            val atomic = AtomicFile(file)
            val stream = atomic.startWrite()
            try {
                stream.write(bytes)
                atomic.finishWrite(stream)
            } catch (error: Exception) {
                atomic.failWrite(stream)
                throw error
            }
            true
        }.getOrDefault(false)
    }

    fun hasRemoteSource(): Boolean = remoteUrl.toHttpUrlOrNull()?.let {
        it.isHttps && it.username.isEmpty() && it.password.isEmpty() && it.fragment == null
    } == true

    /** Refresh only today's payload from the owner-configured HTTPS URL. */
    fun refreshFromRemote(today: LocalDate = LocalDate.now(ZoneId.of("Asia/Kolkata"))): Boolean {
        if (!hasRemoteSource()) return false
        return runCatching {
            val request = Request.Builder().url(remoteUrl).get().build()
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return false
                val body = response.body ?: return false
                if (body.contentLength() > MAX_REPORT_BYTES) return false
                val source = body.source()
                if (source.request(MAX_REPORT_BYTES + 1)) return false
                val raw = source.readUtf8()
                if (DailyTeluguReport.parse(raw)?.isForDate(today) != true) return false
                writeLocal(raw)
            }
        }.getOrDefault(false)
    }

    companion object {
        const val FILE_NAME = "latest_telugu_report.json"
        private const val MAX_REPORT_BYTES = 65_536L
        private val CACHE_LOCK = Any()
        val DEFAULT_CLIENT: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }
}
