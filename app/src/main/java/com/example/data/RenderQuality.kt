package com.example.data

import com.example.ai.ComputeBudget
import com.example.ai.EngineId
import com.example.ai.MasterIntelligenceCore

/** Particle density policy, not a display refresh rate guarantee. */
enum class RenderQuality(val label: String) {
    ADAPTIVE("Adaptive Smooth"), HIGH("High Detail"), SAVER("Battery Saver");
    private val lastReportedScale = java.util.concurrent.atomic.AtomicInteger(-1)
    fun reduced(powerSave: Boolean, lowBattery: Boolean, thermalSevere: Boolean = false): Boolean =
        this == SAVER || powerSave || thermalSevere || (this == ADAPTIVE && lowBattery)

    fun adaptiveParticleScale(budget: ComputeBudget = MasterIntelligenceCore.currentBudget()): Float {
        val scale = when (this) {
            HIGH -> if (budget == ComputeBudget.THERMAL_GUARD) 0.55f else 1.0f
            SAVER -> 0.45f
            ADAPTIVE -> budget.particleScale
        }
        // Report policy changes, not every recomposition; this is not measured FPS.
        val percent = (scale * 100).toInt()
        if (lastReportedScale.getAndSet(percent) != percent) {
            MasterIntelligenceCore.recordSuccess(EngineId.UI_RENDERING, 0L, "$label • scale=$percent%")
        }
        return scale
    }

    fun targetFrameIntervalMs(budget: ComputeBudget = MasterIntelligenceCore.currentBudget()): Long = when (this) {
        HIGH -> if (budget == ComputeBudget.THERMAL_GUARD) 33L else 16L
        SAVER -> 33L
        ADAPTIVE -> budget.targetFrameMs
    }

    companion object {
        fun fromStored(value: String?): RenderQuality = entries.firstOrNull { it.name == value } ?: ADAPTIVE
    }
}
