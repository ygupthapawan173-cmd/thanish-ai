package com.example

import com.example.ai.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test

class V113MasterCoreConcurrencyTest {
    @Test fun healthyCountExcludesStandbyAndDegraded() {
        val engine = EngineId.VISION
        MasterIntelligenceCore.resetCircuit(engine)
        try {
            fun verify() {
                val s = MasterIntelligenceCore.snapshot.value
                assertEquals(15, s.engines.size)
                assertEquals(s.engines.values.count { it.health == EngineHealthState.OPTIMAL && it.successCount > 0 }, s.healthyEngineCount)
            }
            verify()
            MasterIntelligenceCore.recordSuccess(engine, 12L, "Test telemetry")
            verify()
            assertEquals(EngineHealthState.OPTIMAL, MasterIntelligenceCore.snapshot.value.engines[engine]?.health)
            MasterIntelligenceCore.recordFailure(engine, "Test failure")
            verify()
            assertEquals(EngineHealthState.DEGRADED, MasterIntelligenceCore.snapshot.value.engines[engine]?.health)
            MasterIntelligenceCore.resetCircuit(engine)
            verify()
        } finally { MasterIntelligenceCore.resetCircuit(engine) }
    }

    @Test fun simultaneousNonCriticalAdmissionsRespectThermalCap() {
        val previous = MasterIntelligenceCore.currentResources()
        val engine = EngineId.VISION
        MasterIntelligenceCore.resetCircuit(engine)
        MasterIntelligenceCore.updateResources(SystemResourceSnapshot(thermalSevere = true))
        val count = 16
        val start = CountDownLatch(1)
        val ready = CountDownLatch(count)
        val attempted = CountDownLatch(count)
        val release = CountDownLatch(1)
        val acquired = AtomicInteger()
        val workers = Executors.newFixedThreadPool(count)
        val tasks = (1..count).map {
            workers.submit {
                ready.countDown()
                if (!start.await(10, TimeUnit.SECONDS)) return@submit
                val slot = MasterIntelligenceCore.tryAcquireExecutionSlot(engine)
                if (slot) acquired.incrementAndGet()
                attempted.countDown()
                if (slot) try { release.await(10, TimeUnit.SECONDS) } finally { MasterIntelligenceCore.releaseExecutionSlot() }
            }
        }
        try {
            assertTrue(ready.await(5, TimeUnit.SECONDS))
            start.countDown()
            assertTrue(attempted.await(5, TimeUnit.SECONDS))
            assertEquals("Thermal cap must admit only one simultaneous non-critical task", 1, acquired.get())
        } finally {
            start.countDown()
            release.countDown()
            workers.shutdown()
            try { tasks.forEach { it.get(15, TimeUnit.SECONDS) } }
            finally { workers.shutdownNow(); MasterIntelligenceCore.updateResources(previous) }
        }
    }

    @Test fun recoveryResetsToStandbyNotVerifiedHealth() {
        val engine = EngineId.AUTOMATION
        MasterIntelligenceCore.resetCircuit(engine)
        try {
            repeat(3) { MasterIntelligenceCore.recordFailure(engine, "Test failure") }
            assertFalse(MasterIntelligenceCore.isEngineAvailable(engine))
            val expiry = MasterIntelligenceCore.snapshot.value.engines.getValue(engine).isolatedUntilMs
            MasterIntelligenceCore.runSelfDiagnostics(expiry - 1)
            assertEquals(EngineHealthState.ISOLATED, MasterIntelligenceCore.snapshot.value.engines.getValue(engine).health)
            val s = MasterIntelligenceCore.runSelfDiagnostics(expiry + 1)
            assertEquals(EngineHealthState.STANDBY, s.engines.getValue(engine).health)
            assertEquals(s.engines.values.count { it.health == EngineHealthState.OPTIMAL && it.successCount > 0 }, s.healthyEngineCount)
        } finally { MasterIntelligenceCore.resetCircuit(engine) }
    }
    @Test fun adaptiveCooldownIsBoundedAndDoesNotExtendWhileAlreadyIsolated() {
        val engine = EngineId.VISION
        MasterIntelligenceCore.resetCircuit(engine)
        try {
            assertEquals(30_000L, MasterIntelligenceCore.circuitCooldownMs(1))
            assertEquals(240_000L, MasterIntelligenceCore.circuitCooldownMs(100))
            repeat(3) { MasterIntelligenceCore.recordFailure(engine, "Test") }
            val before = MasterIntelligenceCore.snapshot.value.engines.getValue(engine)
            MasterIntelligenceCore.recordFailure(engine, "Late failure")
            assertEquals(before.isolatedUntilMs, MasterIntelligenceCore.snapshot.value.engines.getValue(engine).isolatedUntilMs)
            MasterIntelligenceCore.runSelfDiagnostics(before.isolatedUntilMs + 1)
            repeat(3) { MasterIntelligenceCore.recordFailure(engine, "Test again") }
            assertEquals(2, MasterIntelligenceCore.snapshot.value.engines.getValue(engine).isolationCount)
        } finally { MasterIntelligenceCore.resetCircuit(engine) }
    }

    @Test fun transientSlowSamplesDoNotImmediatelyRedefineBaseline() {
        val sample = com.example.ai.EngineTelemetry(engine = com.example.ai.EngineId.INTERNET_SEARCH,
            emaLatencyMs = 300L, latencySamples = 8, consecutiveSlowSamples = 1)
        assertEquals(300L, MasterIntelligenceCore.latencyBaseline(sample, 800L))
        assertTrue(MasterIntelligenceCore.latencyBaseline(sample.copy(consecutiveSlowSamples = 3), 800L) > 300L)
    }

    @Test fun latencyWatchRequiresMeasuredBaseline() {
        val sample = EngineTelemetry(EngineId.VOICE, emaLatencyMs = 300L, latencySamples = 4)
        assertTrue(MasterIntelligenceCore.slowSample(sample, 650L))
        assertFalse(MasterIntelligenceCore.slowSample(sample.copy(latencySamples = 3), 650L))
        assertFalse(MasterIntelligenceCore.slowSample(sample, 350L))
    }

}
