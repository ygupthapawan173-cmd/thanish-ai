package com.example.evo

import android.content.Context
import com.example.BuildConfig
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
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

    fun readLocal(): String? {
        val file = reportFile
        if (!file.isFile) return null
        return runCatching { file.readText() }.getOrNull()
    }

    fun writeLocal(raw: String): Boolean {
        return runCatching {
            val file = reportFile
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "$FILE_NAME.tmp")
            tmp.writeText(raw)
            if (!tmp.renameTo(file)) {
                file.delete()
                if (!tmp.renameTo(file)) error("Atomic report replace failed")
            }
            true
        }.getOrDefault(false)
    }

    /** Refresh the cache from the owner-configured public URL. Never throws. */
    fun refreshFromRemote(): Boolean {
        if (!remoteUrl.startsWith("https://")) return false
        return runCatching {
            val request = Request.Builder().url(remoteUrl).get().build()
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return false
                val body = response.body?.string() ?: return false
                if (DailyTeluguReport.parse(body) == null) return false
                writeLocal(body)
            }
        }.getOrDefault(false)
    }

    companion object {
        const val FILE_NAME = "latest_telugu_report.json"
        val DEFAULT_CLIENT: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
    }
}
