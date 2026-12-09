package com.example.autonomous

/** Legacy receipt classifier only. Source automation has no transport or credential store. */
internal object CodingDispatchBridge {
    internal fun isLocallyQueued(reply: String): Boolean = reply.startsWith("Queued locally:")
}
