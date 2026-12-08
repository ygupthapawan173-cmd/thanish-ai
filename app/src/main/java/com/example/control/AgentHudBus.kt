package com.example.control

import android.graphics.Rect
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface AgentHudState {
    data object Hidden : AgentHudState
    data class Active(
        val statusText: String,
        val isThinking: Boolean = false,
        val highlightBox: Rect? = null,
        val audioAmplitude: Float = 0.2f
    ) : AgentHudState
}

sealed interface HudVisualEvent {
    data class TapRipple(val x: Float, val y: Float) : HudVisualEvent
    data class SwipeTrail(val startX: Float, val startY: Float, val endX: Float, val endY: Float) : HudVisualEvent
}

data class TimedWakeTrigger(val inlineCommand: String, val detectedAtElapsedMs: Long)

object AgentHudBus {
    private val _state = MutableStateFlow<AgentHudState>(AgentHudState.Hidden)
    val state: StateFlow<AgentHudState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<HudVisualEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<HudVisualEvent> = _events.asSharedFlow()

    private val _abortSignal = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val abortSignal: SharedFlow<Unit> = _abortSignal.asSharedFlow()

    private val _wakeTriggers = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val wakeTriggers: SharedFlow<String> = _wakeTriggers.asSharedFlow()
    private val _timedWakeTriggers = MutableSharedFlow<TimedWakeTrigger>(extraBufferCapacity = 4)
    val timedWakeTriggers: SharedFlow<TimedWakeTrigger> = _timedWakeTriggers.asSharedFlow()

    private val _isMainMicBusy = MutableStateFlow(false)
    private val micOwners = mutableSetOf<Any>()
    private val speakerOwners = mutableSetOf<Any>()
    private var lastPlaybackEndMs: Long? = null

    /** Monotonic standby-only echo protection, also used by native Live playback. */
    @Synchronized internal fun notePlaybackEnded() {
        lastPlaybackEndMs = android.os.SystemClock.elapsedRealtime()
    }
    @Synchronized internal fun wakeAcousticBlocked(): Boolean =
        speakerOwners.isNotEmpty() || com.example.voice.AntiGhostWakePolicy.coolingDown(
            lastPlaybackEndMs, android.os.SystemClock.elapsedRealtime())
    private val _isTtsBusy = MutableStateFlow(false)
    val isTtsBusy: StateFlow<Boolean> = _isTtsBusy.asStateFlow()
    val isMainMicBusy: StateFlow<Boolean> = _isMainMicBusy.asStateFlow()


    private val _isAppInForeground = MutableStateFlow(false)
    val isAppInForeground: StateFlow<Boolean> = _isAppInForeground.asStateFlow()

    fun updateState(newState: AgentHudState) { _state.value = newState }
    fun emitEvent(event: HudVisualEvent) { _events.tryEmit(event) }
    // A generation fence remains observable even when the best-effort event is dropped.
    private val abortGeneration = java.util.concurrent.atomic.AtomicLong(0L)
    internal fun currentAbortGeneration(): Long = abortGeneration.get()
    private val _hardwareAbortCount = MutableStateFlow(0L)
    internal val hardwareAbortCount: StateFlow<Long> = _hardwareAbortCount.asStateFlow()

    /** Record only actual delivered abort presses; never retain unrelated key events. */
    @Synchronized internal fun triggerHardwareAbort() {
        _hardwareAbortCount.value = (_hardwareAbortCount.value + 1L).coerceAtLeast(0L)
        triggerAbort()
    }

    fun triggerAbort() {
        abortGeneration.incrementAndGet()
        _abortSignal.tryEmit(Unit)
    }
    fun emitWakeTrigger(inlineCommand: String, detectedAtElapsedMs: Long = android.os.SystemClock.elapsedRealtime()) {
        _timedWakeTriggers.tryEmit(TimedWakeTrigger(inlineCommand, detectedAtElapsedMs))
        _wakeTriggers.tryEmit(inlineCommand)
    }
    @Synchronized fun setMainMicBusy(busy: Boolean, owner: Any = "manual") {
        if (busy) micOwners.add(owner) else micOwners.remove(owner)
        _isMainMicBusy.value = micOwners.isNotEmpty()
    }
    @Synchronized fun setTtsBusy(owner: Any, busy: Boolean, applyEchoCooldown: Boolean = true) {
        val hadPlayback = speakerOwners.isNotEmpty()
        if (busy) speakerOwners.add(owner) else speakerOwners.remove(owner)
        if (hadPlayback && speakerOwners.isEmpty() && applyEchoCooldown) lastPlaybackEndMs = android.os.SystemClock.elapsedRealtime()
        _isTtsBusy.value = speakerOwners.isNotEmpty()
    }
    fun setAppInForeground(inForeground: Boolean) { _isAppInForeground.value = inForeground }
}
