package com.example.autonomous

internal object AutoUpdateCheckPolicy {
    const val INTERVAL_MS = 6L * 60 * 60 * 1000
    fun shouldCheck(enabled: Boolean, online: Boolean, busy: Boolean, last: Long?, now: Long): Boolean =
        enabled && online && !busy && (last == null || now >= last && now - last >= INTERVAL_MS)
}
