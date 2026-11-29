package com.example

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.voice.OfflineHdVoicePacks
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OfflineVoiceRuntimeTest {
    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun externalPacksAreDisabled() = runBlocking {
        assertFalse(OfflineHdVoicePacks.externalPacksEnabled)
        for (pack in OfflineHdVoicePacks.Pack.entries) {
            assertFalse(OfflineHdVoicePacks.installed(context, pack))
            assertTrue(OfflineHdVoicePacks.install(context, pack).isFailure)
        }
    }

    private fun verify(locale: String, text: String) = runBlocking {
        val result = OfflineHdVoicePacks.synthesizeSystem(context, text, locale)
        // Device-dependent: a local voice must be provisioned by the owner.
        assumeTrue(result.exceptionOrNull()?.message.orEmpty(), result.isSuccess)
        val bytes = result.getOrThrow()
        assertTrue(bytes.size > 44)
        assertEquals("RIFF", String(bytes, 0, 4, Charsets.US_ASCII))
    }

    @Test fun androidEnglish() = verify("en-IN", "Yes boss. Jarvis is ready.")
    @Test fun androidTelugu() = verify("te-IN", "నమస్కారం బాస్. నేను మీ జార్విస్.")
}
