package com.example.security

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.util.AtomicFile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class CrashLogEntry(val timestamp: String, val threadName: String, val summary: String, val stackTrace: String)
data class ProviderAttemptError(val chainId: String, val provider: String, val timestampMs: Long, val httpStatus: Int?, val message: String, val stackTrace: String)

object CrashRecoveryHandler {
    /** Root coroutine failures are isolated, redacted and reported without swallowing cancellation. */
    fun engineExceptionHandler(provider: String, recover: (Throwable) -> Unit = {}): kotlinx.coroutines.CoroutineExceptionHandler =
        kotlinx.coroutines.CoroutineExceptionHandler { _, error ->
            if (error !is kotlinx.coroutines.CancellationException) {
                reportEngineFailure(provider, error)
                try { recover(error) } catch (cleanup: Exception) { reportEngineFailure(provider + " cleanup", cleanup) }
            }
        }

    fun reportEngineFailure(provider: String, error: Throwable) {
        if (error is kotlinx.coroutines.CancellationException) return
        runCatching {
            recordProviderFailure(java.util.UUID.randomUUID().toString(), provider,
                error.message ?: error.javaClass.simpleName, error)
        }
    }

    private const val LOG_FILE = "omega_crash_logs.txt"
    private const val LAST_FILE = "omega_last_exception.txt"
    private const val FATAL_FILE = "omega_pending_fatal.txt"
    private val capturingFatal = java.util.concurrent.atomic.AtomicBoolean(false)
    private const val LIMIT = 262144
    private val _attempts = MutableStateFlow<List<ProviderAttemptError>>(emptyList())
    val attempts = _attempts.asStateFlow()
    private val _httpStatuses = MutableStateFlow<Map<String, Int>>(emptyMap())
    val httpStatuses = _httpStatuses.asStateFlow()
    private val _audioFocus = MutableStateFlow("Not requested")
    val audioFocus = _audioFocus.asStateFlow()
    fun recordAudioFocus(status: String) { _audioFocus.value = status }
    @Synchronized fun recordHttpStatus(provider: String, code: Int) {
        if (code in 100..599) {
            val safeProvider = DiagnosticRedaction.clean(provider).take(160)
            _httpStatuses.value = (_httpStatuses.value - safeProvider + (safeProvider to code)).entries.toList().takeLast(64).associate { it.key to it.value }
        }
    }
    private val io = java.util.concurrent.ThreadPoolExecutor(1, 1, 0L, java.util.concurrent.TimeUnit.MILLISECONDS,
        java.util.concurrent.ArrayBlockingQueue<Runnable>(32),
        java.util.concurrent.ThreadFactory { task -> Thread(task, "jarvis-diagnostic-io").apply { isDaemon = true } },
        java.util.concurrent.ThreadPoolExecutor.DiscardOldestPolicy())
    private val _lastException = MutableStateFlow<CrashLogEntry?>(null)
    val lastException = _lastException.asStateFlow()
    @Volatile private var installed = false
    @Volatile private var app: Context? = null
    // Access under the handler monitor; clearing diagnostics invalidates all queued writes.
    private var logEpoch = 0L
    private val http = Regex("(?i)\\bHTTP\\s*[:=]?\\s*(\\d{3})\\b")
    private fun stamp(ms: Long = System.currentTimeMillis()) = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date(ms))
    private fun bounded(s: String): String = if (s.length <= LIMIT) s else s.take(LIMIT) + "\n[Trace truncated at storage limit]"
    @Synchronized
    fun install(context: Context) {
        if (installed) return
        installed = true
        val ctx = context.applicationContext
        app = ctx
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                // Do not wait for the diagnostic monitor or queue on a dying process.
                if (capturingFatal.compareAndSet(false, true)) {
                    val entry = sanitize(CrashLogEntry(stamp(), thread.name,
                        throwable.javaClass.name + ": " + throwable.message.orEmpty(), throwable.stackTraceToString()))
                    writeFatalSnapshot(ctx, entry)
                    runCatching { CrashSelfRepairHandler.capture(ctx, throwable) }
                }
            } catch (_: Throwable) {
                // Best effort only: never prevent Android's fatal exception handling.
            } finally {
                if (previous != null) previous.uncaughtException(thread, throwable)
                else { android.os.Process.killProcess(android.os.Process.myPid()); kotlin.system.exitProcess(10) }
            }
        }
        Thread({
            runCatching { restoreLast(ctx) }
            runCatching { restoreFatalSnapshot(ctx) }
            if (Build.VERSION.SDK_INT >= 30) collectExitReasons(ctx)
        }, "jarvis-exit-diagnostics").apply { isDaemon = true; start() }
    }
    @Synchronized
    private fun restoreLast(ctx: Context) {
        if (_lastException.value != null) return
        val f = AtomicFile(File(ctx.filesDir, LAST_FILE))
        val fields = f.openRead().use { stream ->
            if (stream.channel.size() > LIMIT * 4L + 4096L) return
            DiagnosticRedaction.clean(stream.bufferedReader(Charsets.UTF_8).readText()).split("\n", limit = 4)
        }
        if (fields.size == 4) _lastException.value = CrashLogEntry(fields[0], fields[1], fields[2], fields[3])
    }
    private fun sanitize(raw: CrashLogEntry): CrashLogEntry = CrashLogEntry(
        raw.timestamp,
        DiagnosticRedaction.clean(raw.threadName).replace('\n', ' ').replace('\r', ' ').take(160),
        DiagnosticRedaction.clean(raw.summary).replace('\n', ' ').replace('\r', ' ').take(4096),
        bounded(DiagnosticRedaction.clean(raw.stackTrace))
    )

    private fun encode(entry: CrashLogEntry): String =
        listOf(entry.timestamp, entry.threadName, entry.summary, entry.stackTrace).joinToString("\n")

    private fun exceptionText(entry: CrashLogEntry): String =
        "=== EXCEPTION [" + entry.timestamp + "] " + entry.threadName + " ===\n" +
            entry.summary + "\n" + entry.stackTrace + "\n\n"

    private fun writeFatalSnapshot(ctx: Context, entry: CrashLogEntry) {
        val file = AtomicFile(File(ctx.filesDir, FATAL_FILE))
        val stream = file.startWrite()
        try {
            stream.write(encode(entry).toByteArray(Charsets.UTF_8))
            file.finishWrite(stream)
        } catch (failure: Throwable) {
            file.failWrite(stream)
            throw failure
        }
    }

    @Synchronized
    private fun restoreFatalSnapshot(ctx: Context) {
        val file = AtomicFile(File(ctx.filesDir, FATAL_FILE))
        val fields = file.openRead().use { stream ->
            if (stream.channel.size() > LIMIT * 4L + 32_768L) return
            DiagnosticRedaction.clean(stream.bufferedReader(Charsets.UTF_8).readText()).split("\n", limit = 4)
        }
        if (fields.size != 4) return
        val entry = sanitize(CrashLogEntry(fields[0], fields[1], fields[2], fields[3]))
        val retainLatest = _lastException.value?.timestamp?.let { it <= entry.timestamp } ?: true
        if (saveException(ctx, entry, retainLatest)) file.delete()
    }

    @Synchronized
    private fun saveException(ctx: Context, raw: CrashLogEntry, retainLatest: Boolean = true): Boolean {
        val e = sanitize(raw)
        val latestSaved = if (retainLatest) {
            _lastException.value = e
            runCatching {
                val file = AtomicFile(File(ctx.filesDir, LAST_FILE))
                val stream = file.startWrite()
                try {
                    stream.write(encode(e).toByteArray(Charsets.UTF_8))
                    file.finishWrite(stream)
                } catch (failure: Throwable) {
                    file.failWrite(stream)
                    throw failure
                }
            }.isSuccess
        } else true
        val historySaved = append(ctx, exceptionText(e))
        return latestSaved && historySaved
    }
    @Synchronized
    private fun append(ctx: Context, text: String): Boolean =
        runCatching {
            val f = File(ctx.filesDir, LOG_FILE)
            val existing = if (f.isFile && f.length() <= LIMIT * 4L) f.readText().takeLast(LIMIT) else ""
            f.writeText(DiagnosticRedaction.clean(existing + text).takeLast(LIMIT))
        }.isSuccess
    @Synchronized
    fun recordRecoverable(context: Context, component: String, reason: String) {
        val ctx = context.applicationContext
        val safe = DiagnosticRedaction.clean("=== RECOVERED [" + stamp() + "] " + component + " ===\n" + reason + "\n\n")
        val epoch = logEpoch
        io.execute { synchronized(this) { if (epoch == logEpoch) append(ctx, safe) } }
    }
    @Synchronized
    fun recordProviderFailure(chainId: String, provider: String, reason: String, throwable: Throwable? = null, httpStatus: Int? = null) {
        val message = DiagnosticRedaction.clean(reason).take(4096)
        val trace = DiagnosticRedaction.clean(throwable?.stackTraceToString() ?: "No exception object supplied").take(16_384)
        val now = System.currentTimeMillis()
        val safeChain = DiagnosticRedaction.clean(chainId).take(160)
        val safeProvider = DiagnosticRedaction.clean(provider).take(160)
        val event = ProviderAttemptError(safeChain, safeProvider, now, httpStatus ?: http.find(message)?.groupValues?.get(1)?.toIntOrNull(), message, trace)
        if (_attempts.value.any {
                it.provider == safeProvider && it.message == message && it.httpStatus == event.httpStatus &&
                    it.chainId == safeChain && it.stackTrace == trace && now - it.timestampMs in 0L..5_000L
            }) return
        _attempts.value = (_attempts.value + event).takeLast(64)
        event.httpStatus?.let { recordHttpStatus(safeProvider, it) }
        val entry = CrashLogEntry(stamp(now), safeProvider, message.replace('\n', ' '), trace)
        _lastException.value = entry
        val ctx = app ?: return
        val epoch = logEpoch
        io.execute {
            synchronized(this) {
                if (epoch == logEpoch) saveException(ctx, entry, _lastException.value == entry)
            }
        }
    }
    @android.annotation.TargetApi(30)
    private fun collectExitReasons(ctx: Context) {
        runCatching {
            val manager = ctx.getSystemService(ActivityManager::class.java) ?: return
            val prefs = ctx.getSharedPreferences("diagnostic_exit_cursor", Context.MODE_PRIVATE)
            val epoch = synchronized(this) { logEpoch }
            val cursor = prefs.getLong("timestamp", 0L)
            val exits = manager.getHistoricalProcessExitReasons(ctx.packageName, 0, 16)
                .filter { it.timestamp > cursor && (it.reason == ApplicationExitInfo.REASON_CRASH_NATIVE || it.reason == ApplicationExitInfo.REASON_ANR) }
                .sortedBy { it.timestamp }
            for (exit in exits) {
                val trace = if (exit.reason == ApplicationExitInfo.REASON_ANR) runCatching {
                    exit.traceInputStream?.bufferedReader()?.use { reader ->
                        val chars = CharArray(4096)
                        val out = StringBuilder()
                        while (out.length < LIMIT) {
                            val n = reader.read(chars, 0, minOf(chars.size, LIMIT - out.length))
                            if (n < 0) break
                            out.append(chars, 0, n)
                        }
                        out.toString()
                    }
                }.getOrNull() else null
                val kind = if (exit.reason == ApplicationExitInfo.REASON_CRASH_NATIVE) "Native crash" else "ANR"
                val entry = CrashLogEntry(stamp(exit.timestamp), exit.processName ?: ctx.packageName,
                    kind + "; status=" + exit.status + "; " + exit.description.orEmpty(),
                    trace ?: "Android did not provide a readable text trace; native tombstones may be binary.")
                synchronized(this) {
                    if (epoch != logEpoch) return
                    saveException(ctx, entry, _lastException.value?.timestamp?.let { it <= entry.timestamp } ?: true)
                    prefs.edit().putLong("timestamp", exit.timestamp).apply()
                }
            }
        }.onFailure { recordRecoverable(ctx, "Historical process exit", it.javaClass.simpleName + ": " + it.message.orEmpty()) }
    }
    @Synchronized
    fun readLogs(context: Context): String = runCatching {
        val f = File(context.applicationContext.filesDir, LOG_FILE)
        if (f.isFile && f.length() <= LIMIT * 4L) DiagnosticRedaction.clean(f.readText()).ifBlank { "No crashes recorded in this log." }
        else "No crashes recorded in this log."
    }.getOrDefault("Diagnostic log unavailable")
    @Synchronized
    fun clearLogs(context: Context) {
        logEpoch++
        val ctx = context.applicationContext
        File(ctx.filesDir, LOG_FILE).delete()
        AtomicFile(File(ctx.filesDir, LAST_FILE)).delete()
        AtomicFile(File(ctx.filesDir, FATAL_FILE)).delete()
        CrashSelfRepairHandler.clear(ctx)
        ctx.getSharedPreferences("diagnostic_exit_cursor", Context.MODE_PRIVATE).edit()
            .putLong("timestamp", System.currentTimeMillis()).apply()
        _attempts.value = emptyList()
        _httpStatuses.value = emptyMap()
        _lastException.value = null
    }
}
