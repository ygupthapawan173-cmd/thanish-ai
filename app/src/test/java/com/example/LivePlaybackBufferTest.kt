package com.example

import com.example.ai.LivePlaybackBuffer
import org.junit.Assert.*
import org.junit.Test

class LivePlaybackBufferTest {
    @Test fun fifoAndByteBudget() {
        val queue = LivePlaybackBuffer()
        val pcm = ByteArray(LivePlaybackBuffer.MAX_BUFFER_BYTES)
        assertTrue(queue.offer(1L, pcm))
        assertFalse(queue.offer(1L, ByteArray(2)))
        assertTrue(queue.offer(1L, ByteArray(0)))
        val first = queue.frames.tryReceive().getOrThrow()
        assertSame(pcm, first.second)
        queue.consumed(first.second)
        assertTrue(queue.offer(2L, ByteArray(2)))
        assertEquals(0, queue.frames.tryReceive().getOrThrow().second.size)
        queue.discardPending()
        assertTrue(queue.offer(3L, pcm))
        queue.close()
        assertFalse(queue.offer(4L, ByteArray(2)))
    }

    @Test fun shortPacketBurstRemainsFifo() {
        val queue = LivePlaybackBuffer()
        repeat(1000) { assertTrue(queue.offer(it.toLong(), ByteArray(2))) }
        repeat(1000) {
            val frame = queue.frames.tryReceive().getOrThrow()
            assertEquals(it.toLong(), frame.first)
            queue.consumed(frame.second)
        }
        queue.close()
    }
}
