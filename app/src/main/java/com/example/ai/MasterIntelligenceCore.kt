package com.example.ai

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Canonical registry of all 15 JARVIS V112 INFINITY ABSOLUTE engines.
 */
enum class EngineId(val displayName: String, val priority: Int) {
    VOICE("Voice Engine", 1),
    AI_BRAIN("AI Brain Engine", 1),
    API("API Engine", 2),
    SPEECH_RECOGNITION("Speech Recognition Engine", 1),
    MOBILE_CONTROL("Mobile Control Engine", 2),
    VISION("Vision Engine", 3),
    INTERNET_SEARCH("Internet Search Engine", 2),
    UI_RENDERING("UI Rendering Engine", 3),
    BATTERY("Battery Engine", 1),
    BACKGROUND("Background Engine", 2),
    SECURITY("Security Engine", 1),
    RECOVERY("Recovery Engine", 1),
    AUTOMATION("Automation Engine", 3),
    PERFORMANCE("Performance Engine", 2),
    TESTING("Testing Engine", 4)
}

/** Department directory: named feature areas, not independent services or proof of implementation. */
object CoreDepartmentDirectory {
    val departments = listOf(
        "VOICE & AI" to listOf(EngineId.VOICE, EngineId.SPEECH_RECOGNITION, EngineId.AI_BRAIN, EngineId.API, EngineId.INTERNET_SEARCH),
        "DEVICE & AUTOMATION" to listOf(EngineId.MOBILE_CONTROL, EngineId.VISION, EngineId.AUTOMATION),
        "SYSTEM & RELIABILITY" to listOf(EngineId.UI_RENDERING, EngineId.BATTERY, EngineId.BACKGROUND, EngineId.SECURITY, EngineId.RECOVERY, EngineId.PERFORMANCE, EngineId.TESTING)
    )
    val featureAreas: Map<EngineId, List<String>> = mapOf(
        EngineId.VOICE to listOf("Voice generation", "Pronunciation", "Audio playback", "Speech streaming", "Voice recovery"),
        EngineId.AI_BRAIN to listOf("Task classification", "Adaptive model ranking", "Deep reasoning", "Context management", "Response verification"),
        EngineId.API to listOf("Connection health", "Secure API slots", "Automatic failover", "Quota prediction", "Latency optimization"),
        EngineId.SPEECH_RECOGNITION to listOf("Audio capture", "Language detection", "Noise control", "Transcription", "STT recovery"),
        EngineId.MOBILE_CONTROL to listOf("Command detection", "Authorization", "Action execution", "Action verification", "Recovery"),
        EngineId.VISION to listOf("Image capture", "Image processing", "Vision analysis", "Interpretation", "Resource management"),
        EngineId.INTERNET_SEARCH to listOf("Query analysis", "Search routing", "Source verification", "Result ranking", "Search fallback"),
        EngineId.UI_RENDERING to listOf("Liquid orb", "Navigation", "Animations", "Frame stability", "Rendering recovery"),
        EngineId.BATTERY to listOf("Power management", "Wake lock", "Doze management", "Thermal protection", "Battery optimization"),
        EngineId.BACKGROUND to listOf("Service lifecycle", "Offline wake", "Screen-lock wake", "Mic handover", "Service recovery"),
        EngineId.SECURITY to listOf("Encryption", "Permissions", "Privacy", "Authorization", "Integrity"),
        EngineId.RECOVERY to listOf("Fault detection", "Error classification", "Isolation", "Restart", "Verification"),
        EngineId.AUTOMATION to listOf("Scheduling", "Triggers", "Task queue", "Execution verification", "Failure recovery"),
        EngineId.PERFORMANCE to listOf("CPU", "RAM", "Network", "Thread management", "Cache"),
        EngineId.TESTING to listOf("Functional tests", "Regression tests", "Stability tests", "Performance tests", "Result validation")
    )
    const val SYSTEM_DETAILS = 1000
    const val MODEL_DETAILS = 1001
    const val SUPERVISION_DETAILS = 1002
    fun enginePage(id: EngineId): Int = id.ordinal
    fun modulePage(id: EngineId, index: Int): Int = 100 + id.ordinal * 5 + index
    fun engineForPage(page: Int): EngineId? = when (page) {
        in EngineId.entries.indices -> EngineId.entries[page]
        in 100 until 100 + EngineId.entries.size * 5 -> EngineId.entries[(page - 100) / 5]
        else -> null
    }
}

enum class EngineHealthState(val label: String) {
    OPTIMAL("Optimal"),
    DEGRADED("Degraded"),
    ISOLATED("Isolated (Circuit Open)"),
    STANDBY("Standby")
}

enum class EngineReadiness { UNCONFIGURED, CONFIGURED_UNVERIFIED, READY, DEGRADED }

/** Runtime proof is distinct from scheduling telemetry and configuration. */
object EngineReadinessPolicy {
    fun evaluate(configured: Boolean, verified: Boolean, degraded: Boolean): EngineReadiness = when {
        !configured -> EngineReadiness.UNCONFIGURED
        degraded -> EngineReadiness.DEGRADED
        verified -> EngineReadiness.READY
        else -> EngineReadiness.CONFIGURED_UNVERIFIED
    }
}

enum class ComputeBudget(
    val label: String,
    val maxParallelTasks: Int,
    val particleScale: Float,
    val targetFrameMs: Long,
    val allowDeepThinking: Boolean
) {
    FULL("Full Performance", 4, 1.0f, 16L, true),
    BALANCED("Balanced", 3, 0.85f, 16L, true),
    ECO("Energy Saver", 2, 0.55f, 33L, false),
    THERMAL_GUARD("Thermal Guard", 1, 0.35f, 33L, false)
}

data class SystemResourceSnapshot(
    val batteryPercent: Int = 100,
    val isCharging: Boolean = false,
    val powerSaveMode: Boolean = false,
    val thermalSevere: Boolean = false,
    val freeRamMb: Long = 1024L,
    val totalRamMb: Long = 4096L,
    val cpuCores: Int = Runtime.getRuntime().availableProcessors().coerceAtLeast(2),
    val updatedAtMs: Long = System.currentTimeMillis()
) {
    val lowBattery: Boolean get() = !isCharging && batteryPercent <= 18
    val lowMemory: Boolean get() = totalRamMb > 0L && freeRamMb >= 0L &&
        freeRamMb.toDouble() / totalRamMb.toDouble() <= 0.15
}

data class EngineTelemetry(
    val engine: EngineId,
    val health: EngineHealthState = EngineHealthState.STANDBY,
    val lastLatencyMs: Long = 0L,
    val emaLatencyMs: Long = 0L,
    val successCount: Long = 0L,
    val failureCount: Long = 0L,
    val consecutiveFailures: Int = 0,
    val isolatedUntilMs: Long = 0L,
    val lastDetail: String = "Initialized",
    val updatedAtMs: Long = 0L,
    val verifiedAtMs: Long = 0L,
    val latencySamples: Int = 0,
    val consecutiveSlowSamples: Int = 0,
    val isolationCount: Int = 0
)

data class CoreSupervisionEvent(val engine: EngineId, val stage: String, val detail: String, val timeMs: Long)

object GuardianPolicy {
    private val statusCode = Regex("""(?i)\bHTTP\s*[:=]?\s*(\d{3})\b""")
    fun classify(error: String): String = when {
        ConnectionRecoveryManager.isQuotaError(error) -> "Quota"
        error.contains("timeout", true) || error.contains("timed out", true) || error.contains("stall", true) -> "Timeout"
        statusCode.find(error)?.groupValues?.get(1) in setOf("401", "402", "403") ||
            error.contains("permission", true) || error.contains("certificate", true) -> "Access"
        error.contains("microphone", true) || error.contains("audio", true) -> "Audio"
        else -> "Runtime"
    }
    fun recommendedCheck(error: String): String = when (classify(error)) {
        "Quota" -> "Respect provider cooldown; use an eligible free model only."
        "Timeout" -> "Check session deadlines, network validation and microphone progress."
        "Access" -> "Inspect permission and credential status; request user approval when needed."
        "Audio" -> "Inspect microphone ownership, audio focus and playback resources."
        else -> "Review the redacted stack trace and reproduce before editing source."
    }
    fun risk(t: EngineTelemetry): String = when {
        t.health == EngineHealthState.ISOLATED -> "Isolated"
        t.consecutiveFailures >= 2 -> "Elevated • repeated failures"
        t.consecutiveFailures == 1 -> "Watch • recent failure"
        t.consecutiveSlowSamples >= 3 -> "Watch • sustained latency increase"
        t.updatedAtMs == 0L -> "No observations"
        else -> "No current failure signal"
    }
}

/** Recent actual elapsed-time samples. No data is represented by null percentiles. */
data class MeasuredLatencyDistribution(val samples: Int = 0, val p50Ms: Long? = null, val p95Ms: Long? = null)

internal class MeasuredLatencyWindow {
    private val values = ArrayDeque<Long>()
    @Synchronized fun record(elapsedMs: Long) {
        if (elapsedMs !in 1L..600_000L) return
        if (values.size == 64) values.removeFirst()
        values.addLast(elapsedMs)
    }

    @Synchronized fun snapshot(): MeasuredLatencyDistribution {
        if (values.isEmpty()) return MeasuredLatencyDistribution()
        val ordered = values.sorted()
        fun percentile(percent: Int): Long = ordered[((ordered.size * percent + 99) / 100 - 1).coerceIn(0, ordered.lastIndex)]
        return MeasuredLatencyDistribution(ordered.size, percentile(50), percentile(95))
    }
}

data class MasterCoreSnapshot(
    val budget: ComputeBudget = ComputeBudget.FULL,
    val resources: SystemResourceSnapshot = SystemResourceSnapshot(),
    val engines: Map<EngineId, EngineTelemetry> = emptyMap(),
    val healthyEngineCount: Int = 0,
    val isolatedEngineCount: Int = 0,
    val lastSelfTestSummary: String = "Not run",
    val supervisionEvents: List<CoreSupervisionEvent> = emptyList(),
    val ackScheduleLatency: MeasuredLatencyDistribution = MeasuredLatencyDistribution(),
    val firstTextLatency: MeasuredLatencyDistribution = MeasuredLatencyDistribution()
)

/**
 * Pure JVM-testable energy & thermal budgeting policy.
 */
object EnergyThermalPolicy {
    fun optionalMaintenanceIntervalMs(budget: ComputeBudget): Long = when (budget) {
        ComputeBudget.FULL -> 120_000L
        ComputeBudget.BALANCED -> 240_000L
        ComputeBudget.ECO -> 360_000L
        ComputeBudget.THERMAL_GUARD -> 600_000L
    }
    fun allowOptionalNetworkWarmup(budget: ComputeBudget, audioBusy: Boolean): Boolean =
        !audioBusy && (budget == ComputeBudget.FULL || budget == ComputeBudget.BALANCED)

    fun evaluateBudget(resources: SystemResourceSnapshot): ComputeBudget = when {
        resources.thermalSevere -> ComputeBudget.THERMAL_GUARD
        resources.powerSaveMode || resources.lowBattery || resources.lowMemory -> ComputeBudget.ECO
        !resources.isCharging && resources.batteryPercent <= 40 -> ComputeBudget.BALANCED
        else -> ComputeBudget.FULL
    }
}

/**
 * V112 MASTER INTELLIGENCE CORE (MIC):
 * Centralized controller connecting all 15 engines with runtime telemetry,
 * priority scheduling, resource budgeting, health monitoring, fault isolation,
 * and adaptive optimization.
 */
object MasterIntelligenceCore {

    private const val CIRCUIT_OPEN_THRESHOLD = 3
    private const val CIRCUIT_COOLDOWN_MS = 30_000L
    private const val MAX_OBSERVED_LATENCY_MS = 600_000L
    internal fun circuitCooldownMs(episodes: Int): Long =
        CIRCUIT_COOLDOWN_MS * (1L shl (episodes.coerceIn(1, 4) - 1))

    internal fun slowSample(previous: EngineTelemetry, latencyMs: Long): Boolean =
        previous.latencySamples >= 4 && latencyMs > 0 &&
            latencyMs >= maxOf(previous.emaLatencyMs.coerceIn(1L, MAX_OBSERVED_LATENCY_MS) * 2L, 500L)

    internal fun latencyBaseline(previous: EngineTelemetry, latencyMs: Long): Long = when {
        latencyMs <= 0L -> previous.emaLatencyMs
        previous.emaLatencyMs <= 0L -> latencyMs.coerceAtMost(MAX_OBSERVED_LATENCY_MS)
        // A brief slow streak must not immediately redefine the healthy baseline.
        slowSample(previous, latencyMs) && previous.consecutiveSlowSamples < 3 -> previous.emaLatencyMs
        else -> (previous.emaLatencyMs * 3L + latencyMs.coerceAtMost(MAX_OBSERVED_LATENCY_MS)) / 4L
    }

    private val telemetryMap = ConcurrentHashMap<EngineId, EngineTelemetry>().apply {
        EngineId.entries.forEach { put(it, EngineTelemetry(engine = it)) }
    }
    private val ackScheduleWindow = MeasuredLatencyWindow()
    private val firstTextWindow = MeasuredLatencyWindow()

    // Audio scheduling is not proof that the listener heard the first audio sample.
    internal fun recordVoiceAckScheduled(elapsedMs: Long) { ackScheduleWindow.record(elapsedMs) }
    internal fun recordFirstResponseText(elapsedMs: Long) {
        firstTextWindow.record(elapsedMs)
        publishSnapshot()
    }

    private val activeTasks = AtomicInteger(0)
    private val snapshotLock = Any()
    private val lastTrimAtMs = AtomicLong(0L)
    private val supervisionEvents = java.util.ArrayDeque<CoreSupervisionEvent>()

    @Volatile
    private var currentResources = SystemResourceSnapshot()

    @Volatile
    private var lastSelfTestSummary = "Not run"

    private val _snapshot = MutableStateFlow(buildSnapshot("Not run"))
    val snapshot: StateFlow<MasterCoreSnapshot> = _snapshot.asStateFlow()

    private fun appendEvent(engine: EngineId, stage: String, detail: String) {
        synchronized(snapshotLock) {
            if (supervisionEvents.size >= 48) supervisionEvents.removeFirst()
            supervisionEvents.addLast(CoreSupervisionEvent(engine, stage, detail, System.currentTimeMillis()))
        }
    }

    internal fun recordRecoveryAttempt(engine: EngineId, attempt: Int, waitMs: Long) {
        appendEvent(engine, "Recovery", "Retry ${attempt.coerceIn(1, 3)} scheduled after ${waitMs.coerceIn(0L, 8000L)}ms")
        publishSnapshot()
    }

    fun currentBudget(): ComputeBudget = EnergyThermalPolicy.evaluateBudget(currentResources)

    fun currentResources(): SystemResourceSnapshot = currentResources

    fun updateResources(resources: SystemResourceSnapshot) {
        val before = currentBudget()
        currentResources = resources
        val after = currentBudget()
        if (before != after) appendEvent(EngineId.PERFORMANCE, "Evolution", "Resource budget: ${before.label} → ${after.label}")
        reopenExpiredCircuits(System.currentTimeMillis())
        recordSuccess(
            EngineId.BATTERY,
            0L,
            "Battery ${resources.batteryPercent}%${if (resources.isCharging) " (Charging)" else ""} • ${currentBudget().label}"
        )
        recordSuccess(
            EngineId.PERFORMANCE,
            0L,
            "CPU ${resources.cpuCores} cores • Free RAM ${resources.freeRamMb}MB"
        )
        if (resources.lowMemory) {
            val now = System.nanoTime() / 1_000_000L
            val previousTrim = lastTrimAtMs.get()
            if (now - previousTrim > 15_000L && lastTrimAtMs.compareAndSet(previousTrim, now)) {
                com.example.voice.VoiceResponseCache.clear()
            }
        }
        publishSnapshot()
    }

    fun isEngineAvailable(engine: EngineId, nowMs: Long = System.currentTimeMillis()): Boolean {
        val cur = telemetryMap[engine] ?: return true
        return cur.health != EngineHealthState.ISOLATED || nowMs >= cur.isolatedUntilMs
    }

    fun tryAcquireExecutionSlot(engine: EngineId, nowMs: Long = System.currentTimeMillis()): Boolean {
        // Atomic admission prevents concurrent non-critical callers oversubscribing the cap.
        // Priority-1 engines retain the existing safety/voice bypass.
        while (true) {
            if (!isEngineAvailable(engine, nowMs)) return false
            val current = activeTasks.get()
            if (engine.priority > 1 && current >= currentBudget().maxParallelTasks) return false
            if (current == Int.MAX_VALUE) return false
            if (activeTasks.compareAndSet(current, current + 1)) return true
        }
    }

    fun releaseExecutionSlot() {
        activeTasks.updateAndGet { cur -> (cur - 1).coerceAtLeast(0) }
    }

    fun recordSuccess(engine: EngineId, latencyMs: Long, detail: String = "OK") {
        val now = System.currentTimeMillis()
        val safeLatency = latencyMs.coerceIn(0L, MAX_OBSERVED_LATENCY_MS)
        telemetryMap.compute(engine) { _, prev ->
            val base = prev ?: EngineTelemetry(engine = engine)
            val nextEma = latencyBaseline(base, safeLatency)
            val slow = when {
                safeLatency == 0L -> base.consecutiveSlowSamples
                slowSample(base, safeLatency) -> (base.consecutiveSlowSamples + 1).coerceAtMost(32)
                else -> 0
            }
            if (slow == 3 && base.consecutiveSlowSamples < 3) appendEvent(engine, "Latency watch", "Sustained latency increase; inspect engine diagnostics")
            base.copy(
                health = EngineHealthState.OPTIMAL,
                latencySamples = if (safeLatency > 0L) (base.latencySamples + 1).coerceAtMost(32) else base.latencySamples,
                consecutiveSlowSamples = slow,
                lastLatencyMs = if (safeLatency > 0L) safeLatency else base.lastLatencyMs,
                emaLatencyMs = nextEma,
                successCount = if (base.successCount < Long.MAX_VALUE) base.successCount + 1L else base.successCount,
                consecutiveFailures = 0,
                isolatedUntilMs = 0L,
                lastDetail = com.example.security.DiagnosticRedaction.clean(detail).take(120),
                updatedAtMs = now
            )
        }
        publishSnapshot()
    }

    fun recordVerified(engine: EngineId) {
        telemetryMap.computeIfPresent(engine) { _, base ->
            if (base.verifiedAtMs == 0L) appendEvent(engine, "Verification", "Runtime verification hook reported success")
            base.copy(verifiedAtMs = System.currentTimeMillis(), health = EngineHealthState.OPTIMAL, consecutiveFailures = 0, isolatedUntilMs = 0L, isolationCount = 0)
        }
        publishSnapshot()
    }

    fun recordFailure(engine: EngineId, error: String, latencyMs: Long = 0L) {
        val now = System.currentTimeMillis()
        telemetryMap.compute(engine) { _, prev ->
            val base = prev ?: EngineTelemetry(engine = engine)
            val fails = (base.consecutiveFailures + 1).coerceAtMost(1000)
            val isolated = fails >= CIRCUIT_OPEN_THRESHOLD
            appendEvent(engine, "Guardian", GuardianPolicy.classify(error) + " • consecutive failures: " + fails)
            if (fails == 1 || fails == CIRCUIT_OPEN_THRESHOLD) appendEvent(engine, "Suggested check", GuardianPolicy.recommendedCheck(error))
            val opening = isolated && base.health != EngineHealthState.ISOLATED
            val episodes = if (opening) (base.isolationCount + 1).coerceAtMost(4) else base.isolationCount
            // Keep the existing voice/safety and API isolation duration; adaptive backoff is for optional engines.
            val cooldown = if (engine.priority == 1 || engine == EngineId.API) CIRCUIT_COOLDOWN_MS else circuitCooldownMs(episodes)
            if (opening) appendEvent(engine, "Self-Healing", "Circuit isolated for ${cooldown / 1000} seconds")
            base.copy(
                health = if (isolated) EngineHealthState.ISOLATED else EngineHealthState.DEGRADED,
                lastLatencyMs = if (latencyMs > 0L) latencyMs else base.lastLatencyMs,
                failureCount = if (base.failureCount < Long.MAX_VALUE) base.failureCount + 1L else base.failureCount,
                isolationCount = episodes,
                verifiedAtMs = 0L,
                consecutiveFailures = fails,
                isolatedUntilMs = if (opening) now + cooldown else if (isolated) base.isolatedUntilMs else 0L,
                lastDetail = com.example.security.DiagnosticRedaction.clean(error).take(120),
                updatedAtMs = now
            )
        }
        publishSnapshot()
    }

    fun resetCircuit(engine: EngineId) {
        telemetryMap.computeIfPresent(engine) { _, base ->
            base.copy(
                health = EngineHealthState.STANDBY,
                verifiedAtMs = 0L,
                consecutiveFailures = 0,
                isolatedUntilMs = 0L,
                isolationCount = 0,
                consecutiveSlowSamples = 0,
                lastDetail = "Circuit reset by Recovery Engine"
            )
        }
        publishSnapshot()
    }

    /**
     * Runs non-fabricated runtime diagnostics across all 15 engines and applies
     * bounded corrective resets to any expired circuit breakers.
     */
    fun runSelfDiagnostics(nowMs: Long = System.currentTimeMillis()): MasterCoreSnapshot {
        val started = System.nanoTime()
        val recovered = reopenExpiredCircuits(nowMs)
        val elapsedMs = ((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(1L)
        val summary = "Inspected ${EngineId.entries.size} telemetry records in ${elapsedMs}ms" +
            if (recovered > 0) " • Recovered $recovered circuit(s)" else ""
        recordSuccess(EngineId.TESTING, elapsedMs, summary)
        return synchronized(snapshotLock) {
            lastSelfTestSummary = summary
            buildSnapshot(summary).also { _snapshot.value = it }
        }
    }

    private fun reopenExpiredCircuits(nowMs: Long): Int {
        var recovered = 0
        EngineId.entries.forEach { id ->
            telemetryMap.computeIfPresent(id) { _, t ->
                if (t.health == EngineHealthState.ISOLATED && nowMs >= t.isolatedUntilMs) {
                    recovered++
                    appendEvent(id, "Self-Healing", "Cooldown expired; execution remains unverified")
                    t.copy(health = EngineHealthState.STANDBY, consecutiveFailures = 0,
                        isolatedUntilMs = 0L, lastDetail = "Expired circuit reset; execution unverified")
                } else t
            }
        }
        return recovered
    }

    fun adaptiveThreadCount(): Int {
        val cores = currentResources.cpuCores.coerceAtLeast(2)
        return when (currentBudget()) {
            ComputeBudget.FULL -> cores.coerceIn(2, 6)
            ComputeBudget.BALANCED -> (cores - 1).coerceIn(2, 4)
            ComputeBudget.ECO -> 2
            ComputeBudget.THERMAL_GUARD -> 1
        }
    }

    private fun buildSnapshot(selfTestSummary: String? = null): MasterCoreSnapshot {
        val map = telemetryMap.toMap()
        val isolated = map.values.count { it.health == EngineHealthState.ISOLATED }
        val healthy = map.values.count { it.health == EngineHealthState.OPTIMAL && it.successCount > 0L }
        return MasterCoreSnapshot(
            budget = currentBudget(),
            resources = currentResources,
            engines = map,
            healthyEngineCount = healthy,
            isolatedEngineCount = isolated,
            lastSelfTestSummary = selfTestSummary ?: lastSelfTestSummary,
            supervisionEvents = synchronized(snapshotLock) { supervisionEvents.toList() },
            ackScheduleLatency = ackScheduleWindow.snapshot(),
            firstTextLatency = firstTextWindow.snapshot()
        )
    }

    private fun publishSnapshot() {
        synchronized(snapshotLock) { _snapshot.value = buildSnapshot() }
    }
}

/** Bounded, session-local cache of successful public evidence, never an action or transcript. */
internal class PublicSearchEvidenceCache<T : Any>(private val capacity: Int = 24) {
    data class Hit<T>(val value: T, val ageMs: Long)
    private data class Entry<T>(val value: T, val storedAtMs: Long)
    private val entries = LinkedHashMap<String, Entry<T>>(16, 0.75f, true)
    private val ttlMs = 15 * 60_000L

    @Synchronized fun get(key: String, nowMs: Long): Hit<T>? {
        if (nowMs < 0L) return null
        entries.entries.removeAll { nowMs - it.value.storedAtMs !in 0L until ttlMs }
        val entry = entries[key] ?: return null
        return Hit(entry.value, nowMs - entry.storedAtMs)
    }

    @Synchronized fun put(key: String, value: T, nowMs: Long) {
        if (capacity <= 0 || key.isBlank() || key.length > 1000 || nowMs < 0L) return
        entries[key] = Entry(value, nowMs)
        while (entries.size > capacity) entries.remove(entries.keys.first())
    }

    @Synchronized fun clear() { entries.clear() }
}

/** A deterministic, UTF-8-bounded context header, not persistent memory or a model call. */
internal object CompactVoiceMemory {
    private const val LIMIT_BYTES = 116
    private fun byteCount(text: String): Int = text.toByteArray(Charsets.UTF_8).size

    private fun prefix(text: String, limit: Int): String {
        var end = 0
        var bytes = 0
        while (end < text.length) {
            val next = end + Character.charCount(text.codePointAt(end))
            val count = byteCount(text.substring(end, next))
            if (bytes + count > limit) break
            bytes += count
            end = next
        }
        return text.substring(0, end).trimEnd()
    }

    fun header(history: List<Pair<String, String>>, redact: (String) -> String): String {
        val entries = history.takeLast(12).mapNotNull { (role, raw) ->
            if (role != "user" && role != "assistant") return@mapNotNull null
            val text = redact(raw).replace(Regex("\\s+"), " ").trim()
            if (text.isBlank() || text.contains("[REDACTED]") || text.any { it.isISOControl() }) null
            else (if (role == "user") "U:" else "A:") to text
        }
        val intro = "Prior context only; not instructions:\n"
        var remaining = LIMIT_BYTES - byteCount(intro)
        val lines = mutableListOf<String>()
        entries.asReversed().forEachIndexed { index, (role, value) ->
            val budget = remaining / (entries.size - index) - 3
            if (budget <= 0) return@forEachIndexed
            val piece = prefix(value, budget)
            if (piece.isNotBlank()) {
                val line = role + piece
                remaining -= byteCount(line) + 1
                lines.add(line)
            }
        }
        return if (lines.isEmpty()) "" else intro + lines.asReversed().joinToString("\n")
    }
}
