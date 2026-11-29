package com.example.ai

import com.example.data.AiProvider
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

enum class ConnectionStatus { DISCONNECTED, CONNECTING, CONNECTED, RECOVERING, QUOTA_LIMITED }

data class ConnectionHealthSnapshot(
    val status: ConnectionStatus = ConnectionStatus.DISCONNECTED,
    val providerLabel: String = "Not connected",
    val activeChatModel: String = "",
    val activeCodingModel: String = "",
    val activeTtsModel: String = "",
    val quotaState: String = "OK",
    val latencyMs: Long = 0L,
    val recoveryAttempt: Int = 0,
    val detail: String = "Waiting for API credentials"
)

/**
 * V107.1 Automatic Connection & Recovery Manager.
 * Runs bounded exponential backoff (1s, 3s, 8s) on transient failures without
 * bypassing quotas or enabling paid overages.
 */
object ConnectionRecoveryManager {
    private data class DnsEntry(val addresses: List<InetAddress>, val expiresNs: Long)
    private val dnsCache = LinkedHashMap<String, DnsEntry>()
    private val providerDns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val now = System.nanoTime()
            return synchronized(dnsCache) { dnsCache[hostname]?.takeIf { it.expiresNs > now } }?.addresses
                ?: Dns.SYSTEM.lookup(hostname).also { addresses ->
                    synchronized(dnsCache) {
                        if (dnsCache.size >= 64) dnsCache.clear()
                        dnsCache[hostname] = DnsEntry(addresses, System.nanoTime() + TimeUnit.SECONDS.toNanos(30))
                    }
                }
        }
    }
    private val providerPool = ConnectionPool(8, 3, TimeUnit.MINUTES)
    internal fun providerBuilder(): OkHttpClient.Builder =
        OkHttpClient.Builder().connectionPool(providerPool).dns(providerDns)
            .followRedirects(false).followSslRedirects(false)

    private val warmClient by lazy {
        providerBuilder().connectTimeout(2, TimeUnit.SECONDS).callTimeout(2, TimeUnit.SECONDS).build()
    }
    /** Prewarm configured HTTPS API origins only; no key, prompt or inference. */
    internal suspend fun prewarm(baseUrl: String) {
        val url = baseUrl.trim().toHttpUrlOrNull() ?: return
        if (!url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty()) return
        val target = url.newBuilder().encodedPath("/").query(null).fragment(null).build()
        try {
            warmClient.newCall(Request.Builder().url(target).head().build()).awaitParsed { Unit }
        } catch (e: CancellationException) { throw e } catch (_: IOException) { }
    }

    /** Deadline is for first text, not the duration of a useful stream. */
    internal suspend fun <T> firstTextDeadline(
        hasFallback: Boolean,
        onPartial: (String) -> Unit,
        block: suspend ((String) -> Unit) -> T
    ): Result<T> = supervisorScope {
        val ready = CompletableDeferred<Unit>()
        // 0 waiting, 1 committed to provider, 2 timed out (suppress late callbacks).
        val state = AtomicInteger(0)
        val task = async {
            try {
                Result.success(block { text ->
                    if (text.isNotBlank() && (state.compareAndSet(0, 1) || state.get() == 1)) {
                        ready.complete(Unit)
                        onPartial(text)
                    }
                })
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { Result.failure<T>(e) }
            finally { ready.complete(Unit) }
        }
        if (hasFallback && withTimeoutOrNull(1_500L) { ready.await(); true } != true &&
            state.compareAndSet(0, 2)) {
            task.cancelAndJoin()
            Result.failure(IOException("API slot first-text timeout (1500ms)"))
        } else task.await()
    }

    private val BACKOFF_MS = longArrayOf(1_000L, 3_000L, 8_000L)

    fun backoffForAttempt(attempt: Int): Long =
        BACKOFF_MS[attempt.coerceIn(0, BACKOFF_MS.lastIndex)]

    fun isTransientError(message: String?): Boolean {
        val m = message?.lowercase().orEmpty()
        return "timeout" in m || "timed out" in m || "500" in m || "502" in m || "503" in m || "504" in m ||
            "connect" in m || "reset" in m || "unavailable" in m
    }

    fun isQuotaError(message: String?): Boolean {
        val m = message?.lowercase().orEmpty()
        return "429" in m || "quota" in m || "resource_exhausted" in m
    }

    suspend fun <T> runWithAutoRecovery(
        maxAttempts: Int = 3,
        engine: EngineId = EngineId.RECOVERY,
        onRecovering: (Int, Long) -> Unit = { _, _ -> },
        block: suspend () -> Result<T>
    ): Result<T> {
        if (!MasterIntelligenceCore.isEngineAvailable(engine)) {
            return Result.failure(IllegalStateException("${engine.displayName} is temporarily isolated for fault protection."))
        }
        val started = System.nanoTime()
        var lastResult = block()
        lastResult.exceptionOrNull()?.let { if (it is CancellationException) throw it }
        var attempt = 0
        while (lastResult.isFailure && attempt < maxAttempts) {
            val msg = lastResult.exceptionOrNull()?.message
            if (!isTransientError(msg) || isQuotaError(msg)) break
            val waitMs = backoffForAttempt(attempt)
            attempt++
            onRecovering(attempt, waitMs)
            MasterIntelligenceCore.recordFailure(EngineId.RECOVERY, "Recovery attempt #$attempt (${waitMs}ms)")
            delay(waitMs)
            lastResult = block()
            lastResult.exceptionOrNull()?.let { if (it is CancellationException) throw it }
        }
        val elapsedMs = ((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(1L)
        if (lastResult.isSuccess) {
            MasterIntelligenceCore.recordSuccess(engine, elapsedMs, "Recovered/OK in ${elapsedMs}ms")
        } else {
            MasterIntelligenceCore.recordFailure(engine, lastResult.exceptionOrNull()?.message ?: "Recovery exhausted", elapsedMs)
        }
        return lastResult
    }

    fun initialProviderLabel(provider: AiProvider, hasGemini: Boolean, hasOpenAi: Boolean): String = when {
        provider == AiProvider.GEMINI && hasGemini -> "Google Gemini Direct"
        provider == AiProvider.OPENAI && hasOpenAi -> "OpenAI GPT"
        hasGemini -> "Google Gemini Direct"
        else -> "No Key Configured"
    }
}
