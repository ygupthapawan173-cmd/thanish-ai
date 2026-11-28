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
    suspend fun execute(
        nodes: List<ScheduledTaskNode>,
        maxParallel: Int = MasterIntelligenceCore.currentBudget().maxParallelTasks
    ): Map<String, String> = coroutineScope {
        val startedNs = System.nanoTime()
        val semaphore = Semaphore(maxParallel.coerceIn(1, 4))
        val results = java.util.concurrent.ConcurrentHashMap<String, String>()
        val remaining = nodes.associateBy { it.id }.toMutableMap()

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
                            try {
                                results[node.id] = node.action()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                results[node.id] = "Error: ${e.message ?: "failed"}"
                            }
                        }
                    }
                }
            }
        }
        val elapsedMs = ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(1L)
        MasterIntelligenceCore.recordSuccess(EngineId.AUTOMATION, elapsedMs, "Executed ${nodes.size} task(s)")
        results.toMap()
    }
}
