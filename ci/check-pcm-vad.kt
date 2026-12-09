package com.example.voice
fun main() {
    var checks = 0
    fun verify(value:Boolean) { check(value); checks++ }
    val data = ByteArray(2048) { i -> if (i % 2 == 0) 0 else if (i < 1024) 64 else -64 }
    val window = PcmVadWindow(); val outputs = mutableListOf<FloatArray>()
    window.feed(data.copyOfRange(0,1),1) { outputs.add(it) }
    verify(outputs.isEmpty())
    window.feed(data.copyOfRange(1,1023),1022) { outputs.add(it) }
    verify(outputs.isEmpty())
    window.feed(data.copyOfRange(1023,1024),1) { outputs.add(it) }
    verify(outputs.size == 1)
    verify(outputs[0].size == 576)
    verify(outputs[0].take(64).all { it == 0f })
    verify(outputs[0].drop(64).all { it == 0.5f })
    window.feed(data.copyOfRange(1024,2048),1024) { outputs.add(it) }
    verify(outputs.size == 2)
    verify(outputs[1].take(64).all { it == 0.5f })
    verify(outputs[1].drop(64).all { it == -0.5f })
    verify(runCatching { window.feed(data, data.size+1) {} }.isFailure)

    val buffer = PreconnectPcmBuffer(4)
    buffer.offer(byteArrayOf(1, 2), 2)
    buffer.offer(byteArrayOf(3, 4), 2)
    buffer.offer(byteArrayOf(5, 6), 2)
    val delivered = mutableListOf<Byte>()
    verify(buffer.drain { delivered.addAll(it.toList()); true })
    verify(delivered == listOf<Byte>(3, 4, 5, 6))
    for (throws in listOf(false, true)) {
        buffer.offer(byteArrayOf(1, 2), 2)
        buffer.offer(byteArrayOf(3, 4), 2)
        val failure = IllegalStateException("transport failed")
        if (throws) verify(runCatching { buffer.drain { throw failure } }.exceptionOrNull() === failure)
        else verify(!buffer.drain { false })
        verify(buffer.drain { error("Stale PCM") })
    }
    buffer.offer(byteArrayOf(7, 8), 2)
    verify(buffer.drain { it.contentEquals(byteArrayOf(7, 8)) })
    val deferred = DeferredToolPcmBuffer()
    deferred.offer(ByteArray(6400), 6400, 0f, 100L, 1L)
    deferred.offer(byteArrayOf(1, 2), 2, 200f, 101L, 1L)
    verify(deferred.drain(102L, 2L) { error("Stale epoch") })
    deferred.offer(ByteArray(6400), 6400, 0f, 200L, 2L)
    deferred.offer(byteArrayOf(3, 4), 2, 200f, 201L, 2L)
    var sent = 0
    verify(deferred.drain(202L, 2L) { sent++; it.contentEquals(byteArrayOf(3, 4)) })
    verify(sent == 1)
    val lease = MicLease()
    val old = Any(); val next = Any()
    verify(lease.acquire(old))
    verify(!lease.acquire(next))
    lease.release(old)
    verify(lease.acquire(next))
    lease.release(old)
    verify(lease.owns(next))
    lease.release(next)
    verify(!lease.isBusy())
    val jarvis = listOf("hey" to 0.9, "jarvis" to 0.9)
    val friday = listOf("hey" to 0.9, "friday" to 0.9)
    verify(AudioCapturePolicy.acceptsEliteWake(true, "hey jarvis", jarvis))
    verify(!AudioCapturePolicy.acceptsEliteWake(false, "hey jarvis", jarvis))
    verify(AudioCapturePolicy.acceptsFridayWake(true, "hey friday", friday))
    verify(!AudioCapturePolicy.acceptsFridayWake(false, "hey friday", friday))
    verify(!AudioCapturePolicy.acceptsFridayWake(true, "hey jarvis", jarvis))
    verify(!AudioCapturePolicy.acceptsEliteWake(true, "hey jarvis", listOf("hey" to 0.9, "jarvis" to 0.69)))
    println("PASS: $checks PCM, wake-confidence and mic-ownership checks; JVM only, no Android execution")
}
