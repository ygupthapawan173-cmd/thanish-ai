package com.example.voice

internal class MicLease {
    private var holder: Any? = null
    private var ownerLabel = ""
    private var acquiredAtNanos = 0L

    data class Ownership(val label: String, val heldMs: Long)

    @Synchronized fun acquire(owner: Any, label: String = "unspecified"): Boolean {
        if (holder != null && holder !== owner) return false
        if (holder == null) {
            holder = owner
            ownerLabel = label
            acquiredAtNanos = System.nanoTime()
        }
        return true
    }
    @Synchronized fun release(owner: Any) {
        if (holder === owner) {
            holder = null
            ownerLabel = ""
            acquiredAtNanos = 0L
        }
    }

    // Age is never permission to steal a live microphone.
    @Synchronized fun ownership(): Ownership? =
        if (holder == null) null else Ownership(ownerLabel,
            ((System.nanoTime() - acquiredAtNanos) / 1_000_000L).coerceAtLeast(0L))
    @Synchronized fun owns(owner: Any): Boolean = holder === owner
    @Synchronized fun isBusy(): Boolean = holder != null
}
internal object VoiceMic { val lease = MicLease() }
