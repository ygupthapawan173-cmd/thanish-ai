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
