package com.example

import com.example.ai.ConnectionRecoveryManager
import com.example.ai.WebResearchClient
import com.example.ai.WebResearchResult
import com.example.ai.WebSourceReference
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class V107StreamingTest {
    @Test fun recoveryRetriesAreBoundedAndRejectPermanentHttpFailures() {
        val manager = ConnectionRecoveryManager
        assertEquals(0, manager.retryLimit(-1))
        assertEquals(3, manager.retryLimit(Int.MAX_VALUE))
        assertTrue(manager.isTransientError("HTTP 503 service unavailable"))
        assertTrue(manager.isTransientError("HTTP 408 request timeout"))
        assertTrue(manager.isTransientError("Connection reset"))
        assertFalse(manager.isTransientError("HTTP 404 model unavailable"))
        assertFalse(manager.isTransientError("HTTP 402 connection failed"))
        assertFalse(manager.isTransientError("HTTP 429 quota exceeded"))
        assertFalse(manager.isTransientError("Device action already started; automatic replay disabled"))
        assertFalse(manager.isTransientError("Unexpected value 500"))
    }

    @Test fun changedAuthorizationPreventsRecoveryReplay() = runBlocking {
        var calls = 0
        val result = ConnectionRecoveryManager.runWithAutoRecovery(maxAttempts = 3,
            retryAllowed = { false }) {
            calls++
            Result.failure<String>(IOException("HTTP 503 service unavailable"))
        }
        assertTrue(result.isFailure)
        assertEquals(1, calls)
    }

    @Test fun slowFirstTextFailsOver() = runBlocking {
        val emitted = mutableListOf<String>()
        val result = ConnectionRecoveryManager.firstTextDeadline(true, { emitted.add(it) }) { partial ->
            delay(5_000L)
            partial("late")
            "late"
        }
        assertTrue(result.isFailure)
        assertTrue(emitted.isEmpty())
    }

    @Test fun firstTextPreservesLongerActiveStream() = runBlocking {
        val emitted = mutableListOf<String>()
        val result = ConnectionRecoveryManager.firstTextDeadline(true, { emitted.add(it) }) { partial ->
            partial("నమస్కారం.")
            delay(1_650L)
            partial("నమస్కారం. ఎలా ఉన్నారు?")
            "complete"
        }
        assertEquals("complete", result.getOrThrow())
        assertEquals(2, emitted.size)
    }

    @Test fun fastSearchRejectsUnsourcedReply() = runBlocking {
        val client = WebResearchClient()
        val grounded = WebResearchResult("Verified answer",
            listOf(WebSourceReference("Source", "https://example.com", "Test")), "Test")
        val attempts: List<suspend () -> Result<WebResearchResult>> = listOf(
            { Result.success(grounded.copy(answerText = "Unverified", sources = emptyList())) },
            { delay(25L); Result.success(grounded) }
        )
        assertEquals(grounded, client.firstGrounded(attempts))
    }
}
