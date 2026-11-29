package com.example

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.ai.*
import com.example.control.DeviceActionExecutor
import com.example.control.PanduAccessibilityService
import com.example.data.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File

@RunWith(AndroidJUnit4::class)
class ExtendedFeatureRuntimeTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context: Context get() = instrumentation.targetContext
    private fun key(): String = File(context.cacheDir, "ci-gemini-key").readText().trim()
        .also { assertTrue("CI Gemini credential unavailable", it.isNotBlank()) }
    // Never print provider response/error bodies or credentials in instrumentation output.
    private fun <T> verified(result: Result<T>, label: String): T {
        val failure = result.exceptionOrNull()
        val code = Regex("HTTP [0-9]{3}").find(failure?.message.orEmpty())?.value
        assertTrue("$label failed (" + (code ?: failure?.javaClass?.simpleName ?: "unknown") + ")", result.isSuccess)
        return result.getOrThrow()
    }

    @Test fun liveModelDiscovery() = runBlocking {
        val catalog = verified(ModelDiscoveryService().discoverGeminiModels(key()), "Gemini model discovery")
        assertTrue("No eligible live chat models", catalog.chatModels.isNotEmpty())
        assertTrue(catalog.chatModels.all { it.startsWith("gemini-") })
    }

    @Test fun groundedSearch() = runBlocking {
        val result = verified(WebResearchClient().searchGeminiGrounded(key(), "gemini-3.5-flash-lite",
            "Use Google Search to find the official Android developer page describing Android 16. Give a short answer citing the source.",
            "Use grounded public sources; do not invent references."), "Grounded web search")
        assertTrue("Empty grounded response", result.answerText.isNotBlank())
        assertTrue("No provider grounding references", result.sources.any { it.url.startsWith("https://") })
    }

    private suspend fun withRepository(block: suspend (PanduAiRepository) -> Unit) {
        val prefs = OmegaPreferences(context)
        val db = AppDatabase(context)
        val original = prefs.settings.value
        val slots = ApiSlotManager(context, prefs)
        val id = "ci-live-gemini"
        try {
            prefs.update { it.copy(activeProvider=AiProvider.GEMINI, freeModelPriority=true, allowPaidModels=false,
                webSearchGrounding=false, deepResearchEnabled=false, languageTag="en-IN", autoSpeak=false,
                geminiChatModel="gemini-3.5-flash-lite") }
            slots.upsertSlot(ApiSlot(id=id,label="CI Gemini",provider=SlotProvider.GEMINI,apiKey=key(),
                preferredModel="gemini-3.5-flash-lite",priority=0,isPaidTier=false))
            val repo = PanduAiRepository({prefs.settings.value},slots,DeviceActionExecutor(context,db,prefs))
            try { block(repo) } finally { repo.clearSessionContext() }
        } finally {
            slots.deleteSlot(id)
            prefs.update { original }
            prefs.close()
            db.close()
        }
    }

    @Test fun deepReasoning() = runBlocking {
        withRepository { repo ->
            val reply = verified(repo.sendMessage("Solve the equation 3x + 5 = 56. Reply only with the integer x."), "Deep reasoning")
            assertEquals(IntelligenceMode.DEEP, reply.intelligenceMode)
            assertEquals(RouteTarget.DEEP_THINKING_ENGINE, repo.lastRouteResult?.target)
            assertTrue("Incorrect arithmetic result", Regex("\\b17\\b").containsMatchIn(reply.replyText))
        }
    }

    @Test fun imageUnderstanding() = runBlocking {
        withRepository { repo ->
            val bitmap = Bitmap.createBitmap(128,128,Bitmap.Config.ARGB_8888)
            val encoded = try {
                bitmap.eraseColor(Color.RED)
                val out = ByteArrayOutputStream()
                assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG,90,out))
                android.util.Base64.encodeToString(out.toByteArray(),android.util.Base64.NO_WRAP)
            } finally { bitmap.recycle() }
            val reply = verified(repo.sendMessage("What is the dominant color of this image? Reply only with its English name.", encoded), "Vision inference")
            assertEquals(KnowledgeDomain.IMAGE_UNDERSTANDING, reply.domain)
            assertTrue("Image color not recognized", Regex("\\bred\\b",RegexOption.IGNORE_CASE).containsMatchIn(reply.replyText))
        }
    }

    @Test fun multiTurnTextContext() = runBlocking {
        withRepository { repo ->
            val marker = "CI-" + java.util.UUID.randomUUID().toString().take(8)
            verified(repo.sendMessage("Remember this temporary test token: $marker. Reply OK."), "First context turn")
            val reply = verified(repo.sendMessage("Repeat the temporary test token exactly."), "Second context turn")
            assertTrue("Previous session context missing", reply.replyText.contains(marker,ignoreCase=true))
        }
    }

    @Test fun accessibilityNavigation() = runBlocking {
        // Default UiAutomation suppresses ordinary accessibility services.
        val automation = instrumentation.getUiAutomation(android.app.UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        fun shell(command: String): String =
            android.os.ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command))
                .bufferedReader().use { it.readText().trim() }
        val component = context.packageName + "/com.example.control.PanduAccessibilityService"
        val priorServices = shell("settings get secure enabled_accessibility_services")
        val priorEnabled = shell("settings get secure accessibility_enabled")
        try {
            val serviceList = (priorServices.takeUnless { it == "null" || it.isBlank() }?.split(":").orEmpty() + component).distinct().joinToString(":")
            shell("settings put secure enabled_accessibility_services $serviceList")
            shell("settings put secure accessibility_enabled 1")
            shell("am start -W -n " + context.packageName + "/com.example.MainActivity")
            val deadline = SystemClock.elapsedRealtime() + 30000
            while (!PanduAccessibilityService.isConnected.value && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(250)
            assertTrue("Accessibility service not connected",PanduAccessibilityService.isConnected.value)
            val reply = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                PanduAccessibilityService.instance?.performDeviceNavigation("home")
            }
            assertEquals("Performed home.",reply)
        } finally {
            if (priorServices == "null") shell("settings delete secure enabled_accessibility_services")
            else shell("settings put secure enabled_accessibility_services $priorServices")
            if (priorEnabled == "null") shell("settings delete secure accessibility_enabled")
            else shell("settings put secure accessibility_enabled $priorEnabled")
        }
    }
}
