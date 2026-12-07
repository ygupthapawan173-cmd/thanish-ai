package com.example

import com.example.ai.LivePlaybackBuffer
import com.example.ai.LiveAudioRecoveryPolicy
import com.example.ai.LiveSearchProtocol
import org.junit.Assert.*
import org.junit.Test

class LivePlaybackBufferTest {
    @Test fun interruptedDrainKeepsCurrentPlaybackWorker() {
        assertTrue(LiveAudioRecoveryPolicy.keepWorkerAfterDrain(true, false, false))
        assertTrue(LiveAudioRecoveryPolicy.keepWorkerAfterDrain(true, false, true))
        assertTrue(LiveAudioRecoveryPolicy.keepWorkerAfterDrain(true, true, false))
        assertFalse(LiveAudioRecoveryPolicy.keepWorkerAfterDrain(true, true, true))
        assertFalse(LiveAudioRecoveryPolicy.keepWorkerAfterDrain(false, false, false))
    }

    @Test fun micBudgetResetsOnlyAfterStableCapture() {
        assertFalse(LiveAudioRecoveryPolicy.stableMicCapture(0L, 10_000L))
        assertFalse(LiveAudioRecoveryPolicy.stableMicCapture(1_000L, 999L))
        assertFalse(LiveAudioRecoveryPolicy.stableMicCapture(1_000L, 5_999L))
        assertTrue(LiveAudioRecoveryPolicy.stableMicCapture(1_000L, 6_000L))
    }

    @Test fun stalledReplyReturnsToWakeWithoutAmbientRecapture() {
        assertFalse(LiveAudioRecoveryPolicy.replyCompletionStalled(0L, 80_000L))
        assertFalse(LiveAudioRecoveryPolicy.replyCompletionStalled(1_000L, 35_999L))
        assertTrue(LiveAudioRecoveryPolicy.replyCompletionStalled(1_000L, 36_000L))
        assertFalse(LiveSearchProtocol.canRecaptureAfterFailure(true, "Live playback worker stopped"))
        assertFalse(LiveSearchProtocol.canRecaptureAfterFailure(true, "Live reply completion timed out"))
    }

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
