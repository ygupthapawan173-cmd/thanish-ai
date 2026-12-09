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

    }

    private fun verify(locale: String, text: String) = runBlocking {
        val result = OfflineHdVoicePacks.synthesizeSystem(context, text, locale)
        // Device-dependent: a local voice must be provisioned by the owner.
        assumeTrue(result.exceptionOrNull()?.message.orEmpty(), result.isSuccess)
        val bytes = result.getOrThrow()
        assertTrue(bytes.size > 44)
        assertEquals("RIFF", String(bytes, 0, 4, Charsets.US_ASCII))
    }

    @Test fun android16ManifestAndPrivateInstallerUri() {
        assumeTrue(android.os.Build.VERSION.SDK_INT >= 36)
        val pm = context.packageManager
        @Suppress("DEPRECATION")
        val service = pm.getServiceInfo(android.content.ComponentName(context.packageName,
            "com.example.omega.OnlineBackgroundVoiceService"), 0)
        assertFalse(service.exported)
        assertEquals(android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or
            android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK, service.foregroundServiceType)
        val dir = java.io.File(context.filesDir, "updates")
        assertTrue(dir.isDirectory || dir.mkdirs())
        val file = java.io.File.createTempFile("infinity-update-instrumentation-", ".apk", dir)
        try {
            val bytes = byteArrayOf(1, 2, 3, 4)
            file.writeBytes(bytes)
            val uri = androidx.core.content.FileProvider.getUriForFile(context,
                context.packageName + ".fileprovider", file)
            assertEquals("content", uri.scheme)
            val read = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            assertArrayEquals(bytes, requireNotNull(read))
            context.contentResolver.openFileDescriptor(uri, "r")?.use {
                assertEquals(bytes.size.toLong(), it.statSize)
            } ?: fail("Private installer URI did not open")
        } finally { file.delete() }
    }

    @Test fun androidEnglish() = verify("en-IN", "Yes boss. Jarvis is ready.")
    @Test fun androidTelugu() = verify("te-IN", "నమస్కారం బాస్. నేను మీ జార్విస్.")
}
