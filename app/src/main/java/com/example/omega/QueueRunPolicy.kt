package com.example.omega

import com.example.ai.EngineId
import com.example.ai.MasterIntelligenceCore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** A stale, cancelled, stopped or previous-day job must not produce device side effects. */
object QueueRunPolicy {
    fun allowed(token: String, currentToken: String?, receivedEpoch: Long, currentEpoch: Long,
                day: String, currentDay: String, stopped: Boolean): Boolean =
        token.isNotBlank() && token == currentToken && receivedEpoch >= 0 && receivedEpoch == currentEpoch &&
            day.isNotBlank() && day == currentDay && !stopped
}

data class ScheduledTaskNode(
    val id: String,
    val dependencies: Set<String> = emptySet(),
    val action: suspend () -> String
)

/**
 * Dependency-aware task scheduler with bounded parallelism and cancellation propagation.
 */
object AutomationTaskGraph {
    internal fun failureResult(value: String): Boolean {
        val normalized = value.trim().lowercase(java.util.Locale.ROOT)
        return normalized.isEmpty() || listOf("error:", "failed:", "blocked:", "skipped:", "unverified:", "pending confirmation", "not completed:").any { normalized.startsWith(it) }
    }

    suspend fun execute(
        nodes: List<ScheduledTaskNode>,
        maxParallel: Int = MasterIntelligenceCore.currentBudget().maxParallelTasks
    ): Map<String, String> = coroutineScope {
        val startedNs = System.nanoTime()
        val semaphore = Semaphore(maxParallel.coerceIn(1, 4))
        val results = java.util.concurrent.ConcurrentHashMap<String, String>()
        val remaining = nodes.associateBy { it.id }.toMutableMap()
        require(nodes.size <= 128 && remaining.size == nodes.size && nodes.all { it.id.isNotBlank() }) { "Invalid or duplicate automation task IDs" }
        require(nodes.all { it.dependencies.all(remaining::containsKey) }) { "Missing automation task dependency" }
        // Preflight the complete DAG before any action can produce a side effect.
        val unchecked = remaining.toMutableMap()
        val checked = mutableSetOf<String>()
        while (unchecked.isNotEmpty()) {
            val ready = unchecked.values.filter { checked.containsAll(it.dependencies) }
            require(ready.isNotEmpty()) { "Cyclic automation task dependency" }
            ready.forEach { checked.add(it.id); unchecked.remove(it.id) }
        }
        val failed = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

        while (remaining.isNotEmpty()) {
            val ready = remaining.values.filter { node -> node.dependencies.all { results.containsKey(it) } }
            if (ready.isEmpty()) {
                throw IllegalStateException("Cyclic or unsatisfied automation task dependency detected")
            }
            ready.forEach { remaining.remove(it.id) }
            coroutineScope {
                ready.forEach { node ->
                    launch {
                        semaphore.withPermit {
                            if (node.dependencies.any { it in failed }) {
                                failed.add(node.id)
                                results[node.id] = "Skipped: dependency failed"
                                return@withPermit
                            }
                            try {
                                val value = node.action()
                                results[node.id] = value
                                if (failureResult(value)) failed.add(node.id)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                failed.add(node.id)
                                results[node.id] = "Error: " + com.example.security.DiagnosticRedaction.clean(e.message ?: "failed").take(240)
                            }
                        }
                    }
                }
            }
        }
        val elapsedMs = ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(1L)
        if (failed.isEmpty()) MasterIntelligenceCore.recordSuccess(EngineId.AUTOMATION, elapsedMs, "Executed ${nodes.size} task(s)")
        else MasterIntelligenceCore.recordFailure(EngineId.AUTOMATION, "${failed.size} failed or skipped task(s)", elapsedMs)
        results.toMap()
    }
}
