package com.example.ai

import com.example.voice.AntiGhostWakePolicy
import com.example.voice.HandsFreeWakePolicy
import com.example.voice.VoiceSpeechPolicy
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** JVM routing and source-contract regressions; hardware behavior requires instrumentation. */
class JarvisEndToEndDeviceVerificationTest {
    @Test fun minimalHomeAndBottomComposerRetireManualPanels() {
        val ui = source("ui/InfinityScreens.kt")
        val home = ui.substringAfter("fun HomeTabScreen(").substringBefore("/** Expire recent-completion")
        assertTrue(home.contains("SapphireMicOrb("))
        assertTrue(home.contains("Color.Black"))
        assertTrue(home.contains("JarvisTab.SETTINGS"))
        assertFalse(home.contains("Text("))
        assertFalse(home.contains("ParticleRibbonWaveform("))
        assertFalse(ui.contains("fun ControlTabScreen("))
        assertFalse(ui.contains("fun AdvancedHardwareTools("))
        val chat = ui.substringAfter("fun AiBrainTabScreen(").substringBefore("private fun ChatComposer(")
        assertTrue(chat.indexOf("LazyColumn(Modifier.weight(1f)") in 0 until chat.indexOf("ChatComposer("))
        assertFalse(source("ui/OmegaDashboardApp.kt").contains("DashboardCommandPalette("))
    }

    @Test fun advancedSettingsRoutesRemainDiscoverable() {
        val policy = com.example.ui.SettingsSearchPolicy
        assertTrue(policy.findDestinations("advanced settings").any { it.page == 14 })
        assertTrue(policy.findDestinations("website watch").isEmpty())
        assertTrue(policy.findDestinations("gpu performance").any { it.page == 16 })
    }

    @Test fun neuralSpectrumExpiryUsesCaptureTimeNotUiArrivalTime() {
        assertEquals(250L, com.example.ui.components.neuralSpectrumRemainingMs(1000L, 1000L))
        assertEquals(50L, com.example.ui.components.neuralSpectrumRemainingMs(1000L, 1200L))
        assertEquals(1L, com.example.ui.components.neuralSpectrumRemainingMs(1000L, 1249L))
        assertEquals(0L, com.example.ui.components.neuralSpectrumRemainingMs(1000L, 1250L))
        assertEquals(0L, com.example.ui.components.neuralSpectrumRemainingMs(1000L, 1500L))
        assertEquals(0L, com.example.ui.components.neuralSpectrumRemainingMs(0L, 1000L))
        assertEquals(0L, com.example.ui.components.neuralSpectrumRemainingMs(2000L, 1000L))
    }
    @Test fun neuralPortraitLayoutReservesSpaceAndHandlesSmallScreens() {
        assertEquals(200f, com.example.ui.neuralPortraitOrbSize(360f, 520f, false))
        assertEquals(190f, com.example.ui.neuralPortraitOrbSize(360f, 520f, true))
        assertEquals(96f, com.example.ui.neuralPortraitOrbSize(320f, 300f, false))
        assertTrue(com.example.ui.neuralPortraitOrbSize(Float.NaN, Float.NaN, false).isFinite())
    }

    @Test fun neuralTelemetryIndicatorsExpireWithoutNewFrames() {
        assertEquals(2000L, com.example.ui.neuralEventRemainingMs(1000L, 1000L))
        assertEquals(1L, com.example.ui.neuralEventRemainingMs(1000L, 2999L))
        assertEquals(0L, com.example.ui.neuralEventRemainingMs(1000L, 3000L))
        assertEquals(0L, com.example.ui.neuralEventRemainingMs(0L, 1000L))
        assertEquals(0L, com.example.ui.neuralEventRemainingMs(2000L, 1000L))
    }

    @Test
    fun neuralQualityAllowsFullGeometryAtThirtyFpsWithoutChangingLegacyPolicy() {
        assertEquals(2f, com.example.ui.components.neuralOrbPixelLimit(1f, 33L))
        assertEquals(1.5f, com.example.ui.components.neuralOrbPixelLimit(0.75f, 33L))
        assertEquals(1.25f, com.example.ui.components.neuralOrbPixelLimit(0.5f, 33L))
        assertEquals(1f, com.example.ui.components.neuralOrbPixelLimit(1f, 66L))
        assertEquals(1f, com.example.ui.components.neuralOrbPixelLimit(Float.NaN, 33L))
        assertEquals(1.25f, com.example.ui.components.adaptiveOrbPixelLimit(1f, 33L))
    }

    @Test
    fun neuralSpectrumBridgeFiltersDirectionFreshnessAndInvalidSamples() {
        val listening = com.example.ai.AiActivityState.LISTENING
        val speaking = com.example.ai.AiActivityState.SPEAKING
        val samples = listOf(0.5f, Float.NaN, -1f, 2f)
        val mic = com.example.ui.components.neuralSpectrumBands(listening, false, true, samples)
        assertEquals(16, mic.size)
        assertEquals(listOf(0.5f, 0f, 0f, 1f), mic.take(4))
        assertEquals(mic, com.example.ui.components.neuralSpectrumBands(speaking, true, true, samples))
        assertTrue(com.example.ui.components.neuralSpectrumBands(listening, true, true, samples).all { it == 0f })
        assertTrue(com.example.ui.components.neuralSpectrumBands(speaking, false, true, samples).all { it == 0f })
        assertTrue(com.example.ui.components.neuralSpectrumBands(listening, false, false, samples).all { it == 0f })
        assertTrue(com.example.ui.components.neuralSpectrumBands(com.example.ai.AiActivityState.STANDBY, false, true, samples).all { it == 0f })
    }

    @Test fun smsSentCallbackDoesNotClaimRecipientDelivery() {
        assertEquals("dispatched_unverified", AgentExecutionPolicy.resultStatus("send_sms",
            "SMS sent confirmed by Android; recipient delivery not verified."))
        assertEquals("failed", AgentExecutionPolicy.resultStatus("send_sms",
            "SMS error: Android reported a failed part; delivery unknown. No automatic retry."))
    }

    @Test fun smsDeliveryRequiresEveryPartAndDoesNotClaimReadStatus() {
        val policy = AgentExecutionPolicy
        val delivered = policy.smsReceiptMessage(2, 2, false, 2)
        assertEquals("verified", policy.resultStatus("send_sms", delivered))
        assertTrue(delivered.contains("read status unknown"))
        assertEquals("dispatched_unverified", policy.resultStatus("send_sms", policy.smsReceiptMessage(2, 2, false, 1)))
        assertEquals("dispatched_unverified", policy.resultStatus("send_sms", policy.smsReceiptMessage(2, 1, false, 2)))
        assertEquals("failed", policy.resultStatus("send_sms", policy.smsReceiptMessage(2, 2, true, 2)))
    }

    @Test fun explicitSmsVoiceGrammarKeepsMessageBodyAndPriority() {
        val sms = requireNotNull(DirectDeviceCommand.parse("Ravi కి sms పంపు రేపు రావద్దు"))
        assertEquals("send_sms", sms.tool)
        assertEquals("రేపు రావద్దు", (sms.argument as DirectDeviceCommand.Sms).message)
        val english = requireNotNull(DirectDeviceCommand.parse("send sms to Ravi saying Don't come tomorrow"))
        assertEquals("Don't come tomorrow", (english.argument as DirectDeviceCommand.Sms).message)
        assertTrue(SmartAiTaskRouter.requiresPriorityLocalRoute("send sms to Ravi: hello"))
        assertNull(DirectDeviceCommand.parse("don't send sms to Ravi: hello"))
        assertNull(DirectDeviceCommand.parse("send sms to someone: hello"))
        assertNull(DirectDeviceCommand.parse("send sms to Ravi: don\'t send"))
        assertNull(DirectDeviceCommand.parse("do not send sms to Ravi saying hello"))
        assertNull(DirectDeviceCommand.parse("Ravi కి sms పంపు వద్దు"))
        assertNull(DirectDeviceCommand.lockedHardwareAction("send sms to Ravi: hello"))
        assertEquals("failed", AgentExecutionPolicy.resultStatus("send_sms", "Android SMS permission is not granted."))
    }

    @Test fun explicitWhatsAppSendPreservesBodyWithoutNegationBypass() {
        val action = requireNotNull(DirectDeviceCommand.parse("Ravi కి వాట్సాప్ లో మెసేజ్ పంపు రేపు రావద్దు"))
        val draft = action.argument as DirectDeviceCommand.Draft
        assertEquals("whatsapp_draft", action.tool)
        assertEquals("రేపు రావద్దు", draft.message)
        assertTrue(draft.explicitSend)
        assertNull(DirectDeviceCommand.parse("don't send whatsapp message to Ravi: hello"))
        assertNull(DirectDeviceCommand.parse("రమేష్ కి వాట్సాప్ మెసేజ్ పంపు వద్దు"))
        assertNull(DirectDeviceCommand.parse("రమేష్ కి వాట్సాప్ మెసేజ్ పంపు చెయ్యకు"))
        assertNull(DirectDeviceCommand.parse("Ravi కి sms పంపు వద్దు"))
        assertNull(DirectDeviceCommand.parse("send whatsapp message to Ravi: don't send"))
        assertNull(DirectDeviceCommand.parse("send whatsapp message to someone: hello"))
        assertNull(DirectDeviceCommand.lockedHardwareAction("send whatsapp message to Ravi: hello"))
        assertFalse((requireNotNull(DirectDeviceCommand.parse("whatsapp message to Ravi: Hello")).argument as DirectDeviceCommand.Draft).explicitSend)
        assertEquals("pending_confirmation", AgentExecutionPolicy.resultStatus("whatsapp_draft",
            "WhatsApp draft requested; automatic sending requires enabled Accessibility. Check the chat and tap Send."))
    }

    @Test fun navigationPaletteIsBoundedAndOnlySelectsRealDestinations() {
        val policy = com.example.ui.SettingsSearchPolicy
        val all = policy.findDestinations("")
        assertEquals(all.size, all.map { it.tab to it.page }.distinct().size)
        assertTrue(all.all { it.page == -1 || it.tab == com.example.ui.JarvisTab.SETTINGS })
        assertEquals(6, policy.findDestinations("signed updates").single().page)
        assertTrue(policy.findDestinations("flashlight").isEmpty())
        assertTrue(policy.findDestinations("తెలుగు").any { it.page == 1 })
        assertTrue(policy.findDestinations("delete all files").isEmpty())
    }

    @Test fun sectionTenNativeShaderRequiresApiHardwareAndNormalRendering() {
        assertEquals(2f, com.example.ui.components.adaptiveOrbPixelLimit(1f, 16L))
        assertEquals(1.5f, com.example.ui.components.adaptiveOrbPixelLimit(0.8f, 25L))
        assertEquals(1.25f, com.example.ui.components.adaptiveOrbPixelLimit(0.5f, 33L))
        assertEquals(1f, com.example.ui.components.adaptiveOrbPixelLimit(Float.NaN, 16L))
        assertEquals(1f, com.example.ui.components.adaptiveOrbPixelLimit(1f, 66L))
        assertTrue(com.example.ui.components.useNativeLiquidShader(33, true, false, false))
        assertTrue(com.example.ui.components.useNativeLiquidShader(36, true, false, false))
        assertFalse(com.example.ui.components.useNativeLiquidShader(32, true, false, false))
        assertFalse(com.example.ui.components.useNativeLiquidShader(36, false, false, false))
        assertFalse(com.example.ui.components.useNativeLiquidShader(36, true, true, false))
        assertFalse(com.example.ui.components.useNativeLiquidShader(36, true, false, true))
    }

    @Test fun workflowReportSeparatesVerifiedAndPartialOutcomes() {
        val complete = LocalCommandRouter.Companion.WorkflowReceipt(2,
            listOf(LocalCommandRouter.Companion.StepReceipt("toggle_flashlight", "verified", true),
                LocalCommandRouter.Companion.StepReceipt("set_media_volume", "verified", true)), "verified")
        val partial = LocalCommandRouter.Companion.WorkflowReceipt(3,
            listOf(LocalCommandRouter.Companion.StepReceipt("set_screen_timeout", "verified", true)), "cancelled")
        val report = LocalCommandRouter.workflowReport(listOf(complete, partial), false)
        assertTrue(report.contains("fully verified: 1"))
        assertTrue(report.contains("Latest workflow: cancelled; 1/3 step outcomes"))
        assertTrue(report.contains("not rolled back"))
        assertTrue(LocalCommandRouter.workflowReport(emptyList(), false).contains("records in this process: 0"))
        assertEquals(PhoneHealthQuery.WORKFLOW, PhoneHealthQuery.parse("workflow report"))
        assertTrue(SmartAiTaskRouter.requiresPriorityLocalRoute("execution receipts"))
        assertNull(PhoneHealthQuery.parse("workflow report and call Ravi"))
    }

    @Test fun sectionEightWorkflowCancellationFenceAndBoundedReceipts() {
        assertTrue(LocalCommandRouter.sequenceAuthorized(10L, 10L, true))
        assertFalse(LocalCommandRouter.sequenceAuthorized(10L, 11L, true))
        assertFalse(LocalCommandRouter.sequenceAuthorized(10L, 10L, false))
        repeat(25) {
            LocalCommandRouter.recordWorkflowReceipt(LocalCommandRouter.Companion.WorkflowReceipt(2,
                listOf(LocalCommandRouter.Companion.StepReceipt("toggle_flashlight", "verified", true)), "cancelled"))
        }
        val receipts = LocalCommandRouter.recentWorkflowReceipts()
        assertEquals(20, receipts.size)
        assertEquals("cancelled", receipts.last().status)
        assertEquals(2, receipts.last().planned)
        assertEquals(1, receipts.last().steps.size)
        assertTrue(receipts.last().steps.single().verified)
    }

    @Test fun nativeTorchStrengthAndStatusRemainExplicit() {
        action("torch brightness 50%", "set_torch_strength", 50)
        action("set torch brightness to 100%", "set_torch_strength", 100)
        action("టార్చ్ బ్రైట్నెస్ ౫౦ శాతం పెట్టు", "set_torch_strength", 50)
        action("torch status", "get_torch_status", null)
        assertNull(DirectDeviceCommand.parsePlan("torch brightness 0%"))
        assertNull(DirectDeviceCommand.parsePlan("torch brightness 101%"))
        assertNull(DirectDeviceCommand.parsePlan("don't set torch brightness to 50%"))
        assertNull(DirectDeviceCommand.lockedHardwareAction("torch brightness 50%"))
        assertNull(DirectDeviceCommand.lockedHardwareAction("torch status"))
        assertTrue(SmartAiTaskRouter.requiresPriorityLocalRoute("torch brightness 50%"))
        assertEquals(50, LocalCommandRouter.arguments(requireNotNull(DirectDeviceCommand.parse("torch brightness 50%"))).getInt("percent"))
        assertEquals("verified", AgentExecutionPolicy.resultStatus("set_torch_strength", "Torch brightness verified: level 3 of 6."))
        assertEquals("verified", AgentExecutionPolicy.resultStatus("get_torch_status", "Flashlight status verified: OFF."))
        assertEquals("unverified", AgentExecutionPolicy.resultStatus("set_torch_strength", "Torch brightness request not verified."))
    }

    @Test fun additionalNativeHardwareRoutesStayBounded() {
        action("set screen rotation to portrait", "set_fixed_rotation", "portrait")
        action("set screen rotation to landscape", "set_fixed_rotation", "landscape")
        action("vibrate for 300 milliseconds", "vibrate_once", 300)
        action("vibrator status", "get_vibrator_status", null)
        assertNull(DirectDeviceCommand.parsePlan("vibrate for 9999 milliseconds"))
        assertNull(DirectDeviceCommand.parsePlan("don't vibrate for 300 milliseconds"))
        assertNull(DirectDeviceCommand.lockedHardwareAction("vibrate for 300 milliseconds"))
        assertNull(DirectDeviceCommand.lockedHardwareAction("set screen rotation to landscape"))
        assertEquals(300, LocalCommandRouter.arguments(requireNotNull(DirectDeviceCommand.parse("vibrate for 300 milliseconds"))).getInt("milliseconds"))
        assertEquals("dispatched_unverified", AgentExecutionPolicy.resultStatus("vibrate_once", "Vibration requested: 300 ms; physical output not verified."))
        assertEquals("dispatched_unverified", AgentExecutionPolicy.resultStatus("set_fixed_rotation", "Fixed rotation preference verified: portrait; actual screen orientation not verified."))
        assertEquals("verified", AgentExecutionPolicy.resultStatus("get_vibrator_status", "Vibration hardware verified: available."))
    }

    @Test fun sectionTwoRadioRoutesDoNotClaimProtectedMutations() {
        val commands = mapOf(
            "turn on wifi" to "wifi", "turn off wi-fi" to "wifi", "manage saved wifi networks" to "wifi",
            "turn off bluetooth" to "bluetooth",
            "connect bluetooth device" to "bluetooth", "disconnect bluetooth device" to "bluetooth",
            "turn on mobile data" to "mobile network", "turn off mobile data" to "mobile network",
            "turn on airplane mode" to "airplane mode", "turn off airplane mode" to "airplane mode",
            "open hotspot settings" to "internet", "open usb tethering settings" to "internet",
            "open private dns settings" to "internet", "open network recovery settings" to "internet",
            "connect vpn" to "vpn", "disconnect vpn" to "vpn")
        for ((command, section) in commands) {
            action(command, "open_system_settings", section)
            assertTrue(SmartAiTaskRouter.requiresPriorityLocalRoute(command))
            assertNull(DirectDeviceCommand.lockedHardwareAction(command))
        }
        action("turn on bluetooth", "open_system_settings", "bluetooth")
        assertTrue(SmartAiTaskRouter.requiresPriorityLocalRoute("turn on bluetooth"))
        assertNull(DirectDeviceCommand.lockedHardwareAction("turn on bluetooth"))
        assertEquals("dispatched_unverified", AgentExecutionPolicy.resultStatus("open_system_settings", "Requested bluetooth settings; no setting changed."))
        assertNull(DirectDeviceCommand.parsePlan("do not turn on bluetooth"))
        for (command in listOf("wifi status", "radio status", "airplane mode status", "mobile data status")) {
            action(command, "get_radio_status", null)
            assertTrue(SmartAiTaskRouter.requiresPriorityLocalRoute(command))
            assertNull(DirectDeviceCommand.lockedHardwareAction(command))
            assertEquals(0, LocalCommandRouter.arguments(requireNotNull(DirectDeviceCommand.parse(command))).length())
        }
        assertNull(DirectDeviceCommand.parsePlan("do not turn on wifi"))
        assertNull(DirectDeviceCommand.parsePlan("do not connect vpn"))
        assertEquals("unverified", AgentExecutionPolicy.resultStatus("get_radio_status", "Radio status unavailable."))
        assertEquals("verified", AgentExecutionPolicy.resultStatus("get_radio_status", "Radio status observed: Wi-Fi on; airplane mode off; active transport Wi-Fi; Android validated true. Mobile-data toggle and Bluetooth state not inspected. No settings changed."))
        assertEquals("dispatched_unverified", AgentExecutionPolicy.resultStatus("open_system_settings", "Requested wifi settings; no setting changed."))
    }

    @Test fun sectionOneDisplayDiagnosticsAndOwnerSettings() {
        for (command in listOf("screen status", "screen power status", "screen refresh rate", "screen resolution", "display density", "battery saver status", "display status")) {
            action(command, "get_display_status", null)
            assertTrue(SmartAiTaskRouter.requiresPriorityLocalRoute(command))
            assertNull(DirectDeviceCommand.lockedHardwareAction(command))
            assertEquals(0, LocalCommandRouter.arguments(requireNotNull(DirectDeviceCommand.parse(command))).length())
        }
        for (command in listOf("open refresh rate settings", "open display density settings", "open screen resolution settings", "open screen timeout settings", "open adaptive brightness settings", "open auto rotation settings")) {
            action(command, "open_system_settings", "display")
            assertTrue(SmartAiTaskRouter.requiresPriorityLocalRoute(command))
            assertNull(DirectDeviceCommand.lockedHardwareAction(command))
        }
        action("open extra dim settings", "open_system_settings", "accessibility")
        action("open night light settings", "open_system_settings", "night display")
        assertNull(DirectDeviceCommand.parsePlan("do not open refresh rate settings"))
        assertEquals("unverified", AgentExecutionPolicy.resultStatus("get_display_status", "Display status unavailable."))
        assertEquals("verified", AgentExecutionPolicy.resultStatus("get_display_status", "Display status observed: 1080 x 2400 px; 60.0 Hz; app density 420 dpi; interactive true; battery saver false. No settings changed."))
    }

    @Test fun nativeDisplayControlsUseExactUnlockedLocalCommands() {
        action("auto rotate on", "set_auto_rotation", true)
        action("auto rotation off", "set_auto_rotation", false)
        action("ఆటో రొటేషన్ ఆన్ చేయి", "set_auto_rotation", true)
        action("adaptive brightness on", "set_adaptive_brightness", true)
        action("auto brightness off", "set_adaptive_brightness", false)
        action("set screen timeout to 30 seconds", "set_screen_timeout", 30)
        action("స్క్రీన్ టైమౌట్ ౬౦ సెకన్లు పెట్టు", "set_screen_timeout", 60)
        assertNull(DirectDeviceCommand.parsePlan("don't enable auto rotation"))
        assertNull(DirectDeviceCommand.parsePlan("set screen timeout to 999 seconds"))
        assertNull(DirectDeviceCommand.lockedHardwareAction("auto rotate on"))
        assertNull(DirectDeviceCommand.lockedHardwareAction("adaptive brightness on"))
        assertNull(DirectDeviceCommand.lockedHardwareAction("set screen timeout to 30 seconds"))
        assertTrue(SmartAiTaskRouter.requiresPriorityLocalRoute("auto rotate on"))
        assertEquals(true, LocalCommandRouter.arguments(requireNotNull(DirectDeviceCommand.parse("auto rotate on"))).getBoolean("enabled"))
        assertEquals(30, LocalCommandRouter.arguments(requireNotNull(DirectDeviceCommand.parse("set screen timeout to 30 seconds"))).getInt("seconds"))
        assertEquals("verified", AgentExecutionPolicy.resultStatus("set_auto_rotation", "Auto rotation disabled; setting verified."))
        assertEquals("verified", AgentExecutionPolicy.resultStatus("set_adaptive_brightness", "Adaptive brightness enabled; setting verified."))
        assertEquals("verified", AgentExecutionPolicy.resultStatus("set_screen_timeout", "Screen timeout set to 30 seconds; setting verified."))
        assertEquals("unverified", AgentExecutionPolicy.resultStatus("set_screen_timeout", "Display setting request not verified."))
        assertEquals("failed", AgentExecutionPolicy.resultStatus("set_auto_rotation", "System Settings permission not granted."))
    }

    @Test fun masterKernelClaimsBlockedAndUnverifiedCommandsWithoutRetry() = kotlinx.coroutines.runBlocking {
        val kernel = com.example.control.DeviceControlEngine
        var dispatches = 0
        val blocked = kernel.tryExecute("torch on", { false }) { _, _ ->
            dispatches++
            null
        } as com.example.control.DeviceControlEngine.ControlResult.Handled
        assertEquals("blocked", blocked.status)
        assertFalse(blocked.verified)
        assertEquals(0, dispatches)

        val unknown = kernel.tryExecute("torch on", { true }) { _, _ ->
            dispatches++
            null
        } as com.example.control.DeviceControlEngine.ControlResult.Handled
        assertEquals("unverified", unknown.status)
        assertEquals("Command result unavailable; not retrying automatically.", unknown.reply)
        assertFalse(unknown.verified)
        assertEquals(1, dispatches)

        val verified = kernel.tryExecute("torch on", { true }) { _, _ ->
            dispatches++
            com.example.control.DeviceControlEngine.ControlResult.Handled(
                "Torch on", "toggle_flashlight", true
            )
        } as com.example.control.DeviceControlEngine.ControlResult.Handled
        assertTrue(verified.verified)
        assertEquals("verified", verified.status)
        assertEquals("toggle_flashlight", verified.tool)
        assertEquals(com.example.control.DeviceControlEngine.Domain.HARDWARE_APP, verified.domain)
        assertEquals(2, dispatches)

        val unrelated = kernel.tryExecute("photosynthesis", { true }) { _, _ ->
            dispatches++
            null
        }
        assertSame(com.example.control.DeviceControlEngine.ControlResult.PassThrough, unrelated)
        assertEquals(2, dispatches)
    }

    private fun action(text: String, tool: String, arg: Any?) {
        val result = requireNotNull(DirectDeviceCommand.parsePlan(text)) { text }.single()
        assertEquals(text, tool, result.tool)
        assertEquals(text, arg, result.argument)
        assertFalse(text, SmartAiTaskRouter.isPublicVoiceLookup(text))
    }
    private fun torch(text: String, enabled: Boolean) = action(text, "toggle_flashlight", enabled)
    @Test fun s01TorchOnTelugu() = torch("టార్చ్ ఆన్ చెయ్", true)
    @Test fun s02TorchOnLight() = torch("టార్చ్ లైట్ వేయి", true)
    @Test fun s03TorchOnShort() = torch("లైట్ ఆన్ చెయ్", true)
    @Test fun s04TorchOnEnglish() { torch("flashlight on", true); torch("torch on", true); torch("torch on chey", true) }
    @Test fun s05TorchOffTelugu() = torch("టార్చ్ ఆఫ్ చెయ్", false)
    @Test fun s06TorchOffLight() = torch("టార్చ్ లైట్ ఆపేయ్", false)
    @Test fun s07TorchOffBand() { torch("లైట్ బంద్ చెయ్", false); torch("లైట్ ఆఫ్ చెయ్", false) }
    @Test fun s08TorchOffEnglish() { torch("flashlight off", false); torch("torch off", false); torch("torch off chey", false) }
    @Test fun s09TorchSequenceAndNegation() {
        val plan = requireNotNull(DirectDeviceCommand.parsePlan("torch on then torch off"))
        assertEquals(listOf(true, false), plan.map { it.argument })
        assertNull(DirectDeviceCommand.parsePlan("don't turn on flashlight"))
        val controller = source("control/PhoneControlManager.kt")
        assertTrue(controller.contains("cm.setTorchMode(id, enabled)"))
        assertTrue(controller.contains("registerTorchCallback"))
        assertTrue(controller.contains("unregisterTorchCallback"))
        assertTrue(controller.contains("CameraCharacteristics.LENS_FACING_BACK"))
        assertTrue(SmartAiTaskRouter.requiresPriorityLocalRoute("torch off"))
        assertTrue(SmartAiTaskRouter.requiresPriorityLocalRoute("టార్చ్ ఆన్ చెయ్"))
        assertFalse(SmartAiTaskRouter.requiresPriorityLocalRoute("don't turn on flashlight"))
    }
    @Test fun s10VolumeUp() = action("volume penchu", "adjust_media_volume", "up")
    @Test fun s11VolumeDown() = action("వాల్యూమ్ తగ్గించు", "adjust_media_volume", "down")
    @Test fun s12VolumeMute() = action("వాల్యూమ్ మ్యూట్ చెయ్", "set_media_volume", 0)
    @Test fun s13BrightnessUp() = action("brightness penchu", "adjust_brightness", "up")
    @Test fun s14BrightnessDown() = action("బ్రైట్నెస్ తగ్గించు", "adjust_brightness", "down")
    @Test fun s15AlarmsAndTimers() {
        action("రేపు ఉదయం 7 కి అలారం పెట్టు", "set_alarm", DirectDeviceCommand.Alarm(7, 0, true))
        action("5 నిమిషాల టైమర్ పెట్టు", "set_timer", 300)
    }
    @Test fun extendedNativeConnectivitySettingsStayOwnerVisible() {
        for (section in listOf("airplane mode", "vpn", "mobile network", "data usage", "battery saver", "nfc", "installed apps", "default apps", "keyboard", "date and time", "language", "storage", "security", "privacy", "location", "notification access", "usage access", "modify system", "printing", "cast", "sync", "captions", "night display")) {
            val command = "open $section settings"
            action(command, "open_system_settings", section)
            assertTrue(SmartAiTaskRouter.requiresPriorityLocalRoute(command))
            assertNull(DirectDeviceCommand.lockedHardwareAction(command))
        }
        action("బ్యాటరీ సేవర్ సెట్టింగ్స్ ఓపెన్ చేయి", "open_system_settings", "battery saver")
        assertNull(DirectDeviceCommand.parsePlan("don't open vpn settings"))
        assertEquals("dispatched_unverified", AgentExecutionPolicy.resultStatus("open_system_settings", "Requested vpn settings; no setting changed."))
        assertEquals("failed", AgentExecutionPolicy.resultStatus("open_system_settings", "Settings error: requested page unavailable."))
    }

    @Test fun s16ConnectivitySettings() {
        action("వైఫై సెట్టింగ్స్ ఓపెన్ చెయ్", "open_system_settings", "wifi")
        action("bluetooth settings open chey", "open_system_settings", "bluetooth")
    }
    @Test fun sectionFourMediaSessionActionsRemainBounded() {
        action("seek media to 60 seconds", "seek_media", 60)
        action("మీడియా ౩౦ సెకన్లకు జరుపు", "seek_media", 30)
        action("media queue status", "get_media_queue", null)
        action("audio output status", "get_audio_output", null)
        assertNull(DirectDeviceCommand.parsePlan("seek media to 99999 seconds"))
        assertNull(DirectDeviceCommand.parsePlan("don't seek media to 60 seconds"))
        assertNull(DirectDeviceCommand.lockedHardwareAction("seek media to 60 seconds"))
        assertTrue(SmartAiTaskRouter.requiresPriorityLocalRoute("seek media to 60 seconds"))
        assertEquals(60, LocalCommandRouter.arguments(requireNotNull(DirectDeviceCommand.parse("seek media to 60 seconds"))).getInt("seconds"))
        assertEquals("verified", AgentExecutionPolicy.resultStatus("seek_media", "Media seek verified: 60 seconds."))
        assertEquals("unverified", AgentExecutionPolicy.resultStatus("seek_media", "Media seek requested; position not verified."))
        assertEquals("verified", AgentExecutionPolicy.resultStatus("get_media_queue", "Media queue verified: 3 items."))
        assertEquals("unverified", AgentExecutionPolicy.resultStatus("get_audio_output", "Available audio outputs: speaker; active route not verified."))
    }

    @Test fun audioPolicyQueriesDoNotMutateCallOrDndState() {
        action("ringer mode status", "get_ringer_status", null)
        action("dnd status", "get_dnd_status", null)
        action("communication audio status", "get_communication_audio", null)
        action("open do not disturb access settings", "open_system_settings", "do not disturb access")
        action("open dnd access settings", "open_system_settings", "do not disturb access")
        action("do not disturb status", "get_dnd_status", null)
        assertNull(DirectDeviceCommand.parsePlan("do not open do not disturb access settings"))
        assertNull(DirectDeviceCommand.parsePlan("don't open dnd access settings"))
        assertNull(DirectDeviceCommand.parsePlan("how to open do not disturb access settings"))
        assertFalse(SmartActionPolicy.permits("do not open settings"))
        assertNull(DirectDeviceCommand.lockedHardwareAction("open do not disturb access settings"))
        assertTrue(SmartAiTaskRouter.requiresPriorityLocalRoute("dnd status"))
        assertNull(DirectDeviceCommand.lockedHardwareAction("dnd status"))
        assertNull(DirectDeviceCommand.lockedHardwareAction("communication audio status"))
        assertNull(DirectDeviceCommand.parsePlan("don't check dnd status"))
        assertEquals("verified", AgentExecutionPolicy.resultStatus("get_ringer_status", "Ringer mode verified: silent."))
        assertEquals("verified", AgentExecutionPolicy.resultStatus("get_dnd_status", "Interruption filter verified: priority."))
        assertEquals("unverified", AgentExecutionPolicy.resultStatus("get_dnd_status", "Interruption filter unavailable."))
        assertEquals("unverified", AgentExecutionPolicy.resultStatus("get_communication_audio", "Communication audio mode: in-call; selected communication device: speaker."))
    }

    @Test fun sectionFourAudioControlsAreExplicitAndVerified() {
        action("set ring volume to 50%", "set_ring_volume", 50)
        action("set alarm volume to 80%", "set_alarm_volume", 80)
        action("అలారం వాల్యూమ్ ౫౦ శాతం పెట్టు", "set_alarm_volume", 50)
        action("audio levels", "get_audio_levels", null)
        action("playback status", "get_playback_status", null)
        assertNull(DirectDeviceCommand.parsePlan("set alarm volume to 0%"))
        assertNull(DirectDeviceCommand.parsePlan("set ring volume to 101%"))
        assertNull(DirectDeviceCommand.parsePlan("don't set ring volume to 50%"))
        assertNull(DirectDeviceCommand.lockedHardwareAction("set alarm volume to 80%"))
        assertTrue(SmartAiTaskRouter.requiresPriorityLocalRoute("playback status"))
        assertEquals(50, LocalCommandRouter.arguments(requireNotNull(DirectDeviceCommand.parse("set ring volume to 50%"))).getInt("percent"))
        assertEquals("verified", AgentExecutionPolicy.resultStatus("set_ring_volume", "Audio level verified: ring 50%."))
        assertEquals("unverified", AgentExecutionPolicy.resultStatus("set_alarm_volume", "Audio level verified: ring 50%."))
        assertEquals("unverified", AgentExecutionPolicy.resultStatus("get_playback_status", "Playback status unavailable."))
        assertEquals("verified", AgentExecutionPolicy.resultStatus("get_playback_status", "Playback status verified: paused."))
    }

    @Test fun sectionThreeNavigationKeepsLockAndOutcomeBoundaries() {
        action("open quick settings", "navigate_device", "quick_settings")
        action("toggle split screen", "navigate_device", "split_screen")
        action("క్విక్ సెట్టింగ్స్ తెరువు", "navigate_device", "quick_settings")
        action("scroll left full page", "scroll_screen", "left:large")
        assertTrue(SmartAiTaskRouter.requiresPriorityLocalRoute("open quick settings"))
        assertTrue(SmartAiTaskRouter.requiresPriorityLocalRoute("scroll left full page"))
        assertNull(DirectDeviceCommand.lockedHardwareAction("open quick settings"))
        assertNull(DirectDeviceCommand.lockedHardwareAction("toggle split screen"))
        assertNull(DirectDeviceCommand.parsePlan("don't open quick settings"))
        assertEquals("quick_settings", LocalCommandRouter.arguments(requireNotNull(DirectDeviceCommand.parse("open quick settings"))).getString("action"))
        assertEquals("dispatched_unverified", AgentExecutionPolicy.resultStatus("navigate_device", "Navigation requested: quick_settings; resulting screen not verified."))
        assertEquals("unverified", AgentExecutionPolicy.resultStatus("navigate_device", "Navigation unavailable on this device."))
        assertEquals("failed", AgentExecutionPolicy.resultStatus("navigate_device", "Failed quick_settings."))
        assertEquals("unverified", AgentExecutionPolicy.resultStatus("scroll_screen", "Scroll cancelled."))
    }

    @Test fun signingAndSplitInspectionUseExplicitUnlockedRoutes() {
        action("installed app signing certificate of youtube", "get_app_signing_certificate", "youtube")
        action("installed app splits of whatsapp", "get_app_splits", "whatsapp")
        assertTrue(SmartAiTaskRouter.requiresPriorityLocalRoute("installed app signing certificate of youtube"))
        assertNull(DirectDeviceCommand.lockedHardwareAction("installed app splits of whatsapp"))
        assertNull(DirectDeviceCommand.parsePlan("installed app splits of whatsapp and delete files"))
        assertEquals("whatsapp", LocalCommandRouter.arguments(requireNotNull(DirectDeviceCommand.parse("installed app splits of whatsapp"))).getString("app_name"))
        assertEquals("verified", AgentExecutionPolicy.resultStatus("get_app_signing_certificate", "Installed app signing certificate fingerprints verified: YouTube; SHA-256 abc."))
        assertEquals("unverified", AgentExecutionPolicy.resultStatus("get_app_signing_certificate", "Installed app signing certificate unavailable."))
        assertEquals("verified", AgentExecutionPolicy.resultStatus("get_app_splits", "Installed app split metadata verified: YouTube; base APK plus 2 splits."))
    }

    @Test fun sectionThreeAppManagementAndComponents() {
        for (operation in listOf("force stop", "clear cache for", "update app", "uninstall app", "freeze app", "unfreeze app", "suspend app", "resume app")) {
            val command = "$operation youtube"
            action(command, "app_management", DirectDeviceCommand.AppManagement("youtube", operation))
            assertTrue(SmartAiTaskRouter.requiresPriorityLocalRoute(command))
            assertNull(DirectDeviceCommand.lockedHardwareAction(command))
            val args = LocalCommandRouter.arguments(requireNotNull(DirectDeviceCommand.parse(command)))
            assertEquals(operation, args.getString("operation"))
            assertEquals("youtube", args.getString("app_name"))
        }
        action("installed app components of youtube", "get_app_components", "youtube")
        assertTrue(SmartAiTaskRouter.requiresPriorityLocalRoute("installed app components of youtube"))
        assertNull(DirectDeviceCommand.lockedHardwareAction("installed app components of youtube"))
        assertNull(DirectDeviceCommand.parsePlan("do not uninstall app youtube"))
        assertNull(DirectDeviceCommand.parsePlan("force stop youtube and delete files"))
        val url = "https://www.youtube.com/watch?v=AbCdEfGh123"
        action("open app link in youtube: $url", "open_app_deep_link", DirectDeviceCommand.AppDeepLink("youtube", url))
        assertNull(DirectDeviceCommand.supportedAppLink("intent://example.com"))
        assertNull(DirectDeviceCommand.supportedAppLink("https://user@example.com"))
        assertNull(DirectDeviceCommand.supportedAppLink("https://127.0.0.1"))
        assertNull(DirectDeviceCommand.lockedHardwareAction("open app link in youtube: $url"))
        assertEquals("blocked", AgentExecutionPolicy.resultStatus("app_management", "App management unsupported: freeze app requires authorized system or device-owner capabilities. No changes made."))
        assertEquals("dispatched_unverified", AgentExecutionPolicy.resultStatus("app_management", "App management page requested for YouTube; use Android settings for uninstall app. No changes made by JARVIS."))
        assertEquals("verified", AgentExecutionPolicy.resultStatus("get_app_components", "Installed app component metadata verified: YouTube; activities 1."))
    }

    @Test fun installedAppMetadataRequiresExactExplicitRequests() {
        action("installed app package of youtube", "get_app_package", "youtube")
        action("installed app permissions of whatsapp", "get_app_permissions", "whatsapp")
        action("installed app details of youtube", "get_app_install_details", "youtube")
        action("యూట్యూబ్ యాప్ ప్యాకేజ్ చెప్పు", "get_app_package", "youtube")
        assertNull(DirectDeviceCommand.lockedHardwareAction("installed app permissions of whatsapp"))
        assertNull(DirectDeviceCommand.parsePlan("don't inspect installed app permissions of whatsapp"))
        assertNull(DirectDeviceCommand.parsePlan("installed app details of youtube and delete files"))
        assertTrue(SmartAiTaskRouter.requiresPriorityLocalRoute("installed app permissions of whatsapp"))
        assertEquals("whatsapp", LocalCommandRouter.arguments(requireNotNull(DirectDeviceCommand.parse("installed app permissions of whatsapp"))).getString("app_name"))
        assertEquals("verified", AgentExecutionPolicy.resultStatus("get_app_package", "Installed package verified: YouTube; com.google.android.youtube."))
        assertEquals("unverified", AgentExecutionPolicy.resultStatus("get_app_permissions", "Installed app permission status unavailable."))
    }

    @Test fun appInspectionUsesExplicitExactInstalledTargets() {
        action("open app info for youtube", "open_app_info", "youtube")
        action("installed app version of whatsapp", "get_app_version", "whatsapp")
        action("యూట్యూబ్ యాప్ వెర్షన్ చెప్పు", "get_app_version", "youtube")
        assertNull(DirectDeviceCommand.lockedHardwareAction("open app info for youtube"))
        assertNull(DirectDeviceCommand.parsePlan("don't open app info for youtube"))
        assertNull(DirectDeviceCommand.parsePlan("open app info for youtube and delete files"))
        assertTrue(SmartAiTaskRouter.requiresPriorityLocalRoute("installed app version of whatsapp"))
        val apps = listOf(SmartActionPolicy.App("YouTube", "com.google.android.youtube"),
            SmartActionPolicy.App("YouTube Music", "com.google.android.apps.youtube.music"))
        assertEquals(listOf(apps.first()), SmartActionPolicy.exactAppMatches("youtube", apps))
        assertTrue(SmartActionPolicy.exactAppMatches("youtub", apps).isEmpty())
        assertEquals("verified", AgentExecutionPolicy.resultStatus("get_app_version", "Installed app version verified: YouTube 1.0."))
        assertEquals("unverified", AgentExecutionPolicy.resultStatus("get_app_version", "Installed app version unavailable."))
        assertEquals("dispatched_unverified", AgentExecutionPolicy.resultStatus("open_app_info", "App info requested for YouTube; foreground not verified."))
    }

    @Test fun s17CallsAndApps() {
        action("Ravi ki call chey", "dial_contact", "Ravi")
        action("వాట్సాప్ ఓపెన్ చెయ్", "open_app", "whatsapp")
        action("యూట్యూబ్ ఓపెన్ చెయ్", "open_app", "youtube")
        assertTrue(SmartAiTaskRouter.requiresPriorityLocalRoute("వాట్సాప్ ఓపెన్ చెయ్"))
        assertTrue(SmartAiTaskRouter.requiresPriorityLocalRoute("open YouTube"))
        assertTrue(source("control/PhoneControlManager.kt").contains("svc?.launchResolvedApp(match.packageId, authorized)"))
        assertTrue(source("control/PanduAccessibilityService.kt").contains("intent.component?.packageName != packageId || !available() || !authorized()"))
        assertTrue(source("MainActivity.kt").contains("fun launchVisibleDeviceActivity(intent: Intent): Boolean"))
        assertTrue(source("control/PhoneControlManager.kt").contains("PackageManager.MATCH_SYSTEM_ONLY"))
        assertTrue(source("control/PanduAccessibilityService.kt").contains("launchResolvedSystemSettings(intent: android.content.Intent, authorized: () -> Boolean)"))
    }
    @Test fun explicitCommandAuthorizationSurvivesDispatchOnlyWhileActive() {
        val executor = source("control/DeviceActionExecutor.kt")
        val service = source("control/PanduAccessibilityService.kt")
        val repository = source("ai/PanduAiRepository.kt")
        assertTrue(executor.contains("performDeviceNavigation(args.optString(\"action\"), explicitAuthorization)"))
        assertTrue(executor.contains("args.optString(\"distance\", \"small\"), explicitAuthorization)"))
        assertTrue(service.contains("rootInActiveWindow?.packageName?.toString() != activePackage"))
        assertTrue(repository.contains("commandJob?.isActive != false && settingsProvider().nativeLiveDeviceControl && allowExplicitLocal()"))
        assertTrue(repository.contains("!explicitScreen || com.example.control.AgentHudBus.isAppInForeground.value"))
        assertEquals("blocked", AgentExecutionPolicy.resultStatus("navigate_device", "Device action authorization expired."))
        assertEquals("unverified", AgentExecutionPolicy.resultStatus("scroll_screen", "Scroll cancelled."))
        assertNull(DirectDeviceCommand.lockedHardwareAction("open WhatsApp"))
        assertFalse(DirectDeviceCommand.priorityLocalCommand("do not open WhatsApp"))
    }

    @Test fun s18WakeAckNotCommand() {
        assertTrue(HandsFreeWakePolicy.isWakeOnly("Hey JARVIS"))
        assertFalse(AntiGhostWakePolicy.acceptsCommand("Yes Boss"))
        assertFalse(AntiGhostWakePolicy.acceptsCommand("NO_SPEECH"))
        assertFalse(AntiGhostWakePolicy.acceptsCommand("random ambient chatter"))
        assertTrue(AntiGhostWakePolicy.acceptsCommand("mute", true))
        assertTrue(AntiGhostWakePolicy.acceptsCommand("నాకు ఒక పాట కావాలి"))
        assertTrue(AntiGhostWakePolicy.acceptsCommand("volume penchu"))
        assertEquals("unrecognized_intent", AntiGhostWakePolicy.rejectionReason("random ambient chatter"))
        assertEquals("echo_or_filler", AntiGhostWakePolicy.rejectionReason("Yes Boss"))
        assertNull(AntiGhostWakePolicy.confirmedSpeechRejectionReason("హైదరాబాద్"))
        assertNull(AntiGhostWakePolicy.confirmedSpeechRejectionReason("photosynthesis"))
        assertNull(AntiGhostWakePolicy.confirmedSpeechRejectionReason("నాకు ఒక కథ"))
        assertNotNull(AntiGhostWakePolicy.confirmedSpeechRejectionReason("Yes Boss"))
        assertNotNull(AntiGhostWakePolicy.confirmedSpeechRejectionReason("NO_SPEECH"))
        assertTrue(source("ai/GeminiLiveDuplexEngine.kt").contains("primary native audio reply"))
        assertTrue(source("ai/GeminiLiveDuplexEngine.kt").contains("bufferPendingWakeOutput"))
        assertTrue(source("ai/GeminiLiveDuplexEngine.kt").contains("shouldRouteConfirmedInput(command)"))
        assertTrue(AntiGhostWakePolicy.acceptsCapturedCommand("torch off", true, true))
        assertTrue(source("omega/OnlineBackgroundVoiceService.kt").contains("Acknowledgement is not a completed reply"))
        assertTrue(source("ai/GeminiLiveDuplexEngine.kt").contains("Keep this microphone session alive"))
        val net = com.example.voice.LiveTranscriptSafetyNet()
        val audio = ByteArray(640) { 7 }
        net.frame(audio, audio.size, 360f, 0L)
        assertFalse(net.hasSpeech)
        net.frame(audio, audio.size, 361f, 100L)
        assertTrue(net.hasSpeech)
        assertFalse(net.shouldHandoff(2599L))
        assertTrue(net.shouldHandoff(2600L))
        assertArrayEquals(audio + audio, net.take())
        assertNull(net.take())
        net.frame(audio, audio.size, 500f, 3000L)
        net.transcript("టార్చ్", 4000L)
        assertFalse(net.shouldHandoff(5499L))
        assertTrue(net.shouldHandoff(6500L))
        net.clear()
        assertFalse(net.hasSpeech)
        // Sustained stationary energy must not keep the recovery window open indefinitely.
        for (i in 0..150) net.frame(audio, audio.size, 500f, i * 20L)
        assertTrue(net.shouldHandoff(3000L))
        assertNotNull(net.take())
        assertEquals(8_000L, com.example.voice.LiveTranscriptSafetyNet.MAX_CAPTURE_MS)
        net.frame(audio, audio.size, 600f, 100L)
        assertFalse(net.shouldEndStream(999L))
        assertTrue(net.shouldEndStream(1000L))
        net.markStreamEnd(1000L)
        assertTrue(net.streamEnded)
        assertFalse(net.shouldEndStream(2000L))
        assertFalse(net.shouldHandoff(3499L))
        assertTrue(net.shouldHandoff(3500L))
        net.frame(audio, audio.size, 700f, 2000L)
        assertArrayEquals(audio, net.take())
        assertFalse(net.streamEnded)
        val available = listOf("gemini-3.8-live", "gemini-3.1-flash-live-preview")
        assertEquals("gemini-3.1-flash-live-preview", GeminiModelSelectionPolicy.backgroundLiveQueue(available, "gemini-3.8-live").first())
        assertEquals(listOf("gemini-3.8-live"), GeminiModelSelectionPolicy.backgroundLiveQueue(listOf("gemini-3.8-live"), "gemini-3.8-live"))
        assertTrue(source("ai/GeminiLiveDuplexEngine.kt").contains("audioStreamEnd"))
        assertTrue(source("omega/OnlineBackgroundVoiceService.kt").contains("Command rejected:"))
        assertTrue(source("ai/GeminiLiveDuplexEngine.kt").contains("createMicRecorder(start = false)"))
        assertTrue(source("ai/GeminiLiveDuplexEngine.kt").contains("inputAudioTranscription"))
        assertTrue(source("omega/OnlineBackgroundVoiceService.kt").contains("transcribeBufferedCommand"))
    }
    @Test fun s19OfflineVoiceFallback() {
        val p = VoiceSpeechPolicy
        assertTrue(p.offlineVoiceRank("te","IN","female","te") > p.offlineVoiceRank("en","IN","male","te"))
        assertEquals(-1, p.offlineVoiceRank("en","IN","unknown","te"))
        assertEquals(-1, p.offlineVoiceRank("fr","FR","unknown","te"))
        val src = source("voice/OfflineHdVoicePacks.kt")
        assertTrue(src.contains("tts.setPitch(1.0f)"))
        assertFalse(src.contains("0.84f"))
        assertTrue(src.contains("!it.isNetworkConnectionRequired"))
        assertFalse(src.contains("No identified offline male"))
        assertTrue(source("voice/TeluguTtsController.kt").contains("9_000L"))
        assertTrue(source("voice/TeluguTtsController.kt").contains("localBackup?.await()"))
        assertTrue(source("voice/TeluguTtsController.kt").contains("localBackup?.cancel()"))
        val liveSource = source("ai/GeminiLiveDuplexEngine.kt")
        assertTrue(liveSource.contains("setStartThresholdInFrames(1)"))
        assertTrue(liveSource.contains("Native audio playback completed"))
        assertTrue(liveSource.contains("Drain stalled: rendered="))
        val inputSource = source("voice/VoiceInputController.kt")
        assertTrue(inputSource.contains("micBusyRetryUsed"))
        assertTrue(inputSource.contains("Microphone busy — handoff deadline exceeded"))
        assertTrue(source("omega/OnlineBackgroundVoiceService.kt").contains("Rearming offline wake"))
    }
    @Test fun s21MicrophoneOwnershipCannotBeStolen() {
        val lease = com.example.voice.MicLease()
        val wake = Any()
        val live = Any()
        assertNull(lease.ownership())
        assertTrue(lease.acquire(wake, "Offline Vosk wake"))
        assertEquals("Offline Vosk wake", lease.ownership()?.label)
        assertFalse(lease.acquire(live, "Background Gemini Live"))
        lease.release(live)
        assertTrue(lease.owns(wake))
        assertTrue(lease.acquire(wake, "different label"))
        assertEquals("Offline Vosk wake", lease.ownership()?.label)
        lease.release(wake)
        assertFalse(lease.isBusy())
        assertTrue(lease.acquire(live, "Background Gemini Live"))
        assertEquals("Background Gemini Live", lease.ownership()?.label)
        lease.release(wake)
        assertTrue(lease.owns(live))
        lease.release(live)
        assertNull(lease.ownership())
    }
    @Test fun s22TeardownAndRearmOrdering() {
        val service = source("omega/OnlineBackgroundVoiceService.kt")
        val teardown = service.substringAfter("private fun returnToWake(").substringBefore("private fun yieldForeground(")
        assertTrue(teardown.indexOf("phase = \"Releasing\"") in 0 until teardown.indexOf("live.disconnect()"))
        assertTrue(teardown.indexOf("input.stopListening()") in 0 until teardown.indexOf("phase = \"Wake idle\""))
        val vosk = source("omega/FastWakeDetector.kt")
        assertTrue(vosk.contains("closeMic()\n                    recognizer.close()"))
        assertTrue(service.contains("Offline wake recorder active; microphone rearm complete"))
        assertTrue(source("ui/PanduViewModel.kt").contains("manualEnded && manual.error"))
        assertTrue(source("voice/VoiceInputController.kt").contains("VoiceMic.lease.ownership()?.label"))
    }
    @Test fun s23DirectNativeParityKeepsToolBoundary() {
        val service = source("omega/OnlineBackgroundVoiceService.kt")
        val live = source("ai/GeminiLiveDuplexEngine.kt")
        val wake = source("omega/FastWakeDetector.kt")
        assertTrue(service.contains("requireConfirmedWakeCommand = { false }"))
        assertTrue(service.contains("captureStartAllowed = { !ackPlaying }"))
        assertTrue(live.contains("val nativeToolsAllowed = !backgroundOwned"))
        assertTrue(live.contains("maxOf(minimum * 8, 96_000)"))
        assertTrue(live.contains("setStartThresholdInFrames(1)"))
        assertTrue(wake.contains("val hit = AudioCapturePolicy.acceptsConfiguredWake"))
        assertTrue(service.contains("HandsFreeWakePolicy.localActionAllowed"))
    }
    @Test fun s24ContinuousVoiceAndExactOrdinaryCommandGuard() {
        val service = source("omega/OnlineBackgroundVoiceService.kt")
        val live = source("ai/GeminiLiveDuplexEngine.kt")
        val executor = source("control/DeviceActionExecutor.kt")
        assertTrue(service.contains("val continuous = true"))
        assertTrue(service.contains("!ordinaryCommand && !explicitCommunication && !explicitRoutine && prefs.settings.value.biometricSafetyLock"))
        assertTrue(service.contains("HandsFreeWakePolicy.localActionAllowed(screenReady(), lockedVoiceSession, false)"))
        assertTrue(live.contains("LiveSearchProtocol.safeDevicePlan(command, it.query)"))
        assertTrue(live.contains("Ignore empty turns"))
        assertTrue(live.contains("stop conversation"))
        assertTrue(executor.contains("phoneControl.ensureRuntimePermission(permission)"))
        assertTrue(executor.contains("!allowed() || !deviceUnlocked()"))
    }
    @Test fun s25E45CompoundTeluguAndPrivacyBoundaries() {
        val play = requireNotNull(DirectDeviceCommand.parsePlan("యూట్యూబ్ ఓపెన్ చేసి నాకు ఒక పాట పెట్టు")).single()
        assertEquals("youtube_play", play.tool)
        assertEquals("Telugu songs", play.argument)
        assertNull(DirectDeviceCommand.parsePlan("don't open youtube and play music"))
        assertTrue(WebResearchClient.authorizedSearchEngineOrder("latest news").all { it == "Google News RSS" })
        val live = source("ai/GeminiLiveDuplexEngine.kt")
        assertTrue(live.contains("Continuous reply drained; listening resumed"))
        assertTrue(live.contains("val nativeToolsAllowed = !backgroundOwned"))
        assertTrue(source("voice/GeminiSpeechOutput.kt").contains("say exactly Yes Boss once"))
        assertTrue(source("ai/PanduAiRepository.kt").contains("actionExecutor.foregroundActionAllowed()"))
    }
    @Test fun s26F17NativeSearchAndExplicitCommandBoundaries() {
        assertTrue(SmartAiTaskRouter.isPublicVoiceLookup("latest news"))
        assertFalse(SmartAiTaskRouter.safeAutomaticVoiceSearch("my password"))
        assertFalse(SmartAiTaskRouter.safeAutomaticVoiceSearch("don't search news"))
        assertFalse(SmartAiTaskRouter.safeAutomaticVoiceSearch("turn on flashlight"))
        assertTrue(DirectDeviceCommand.explicitCommunicationTools.contains("send_sms"))
        assertFalse(DirectDeviceCommand.explicitCommunicationTools.contains("whatsapp_delete"))
        assertFalse(DirectDeviceCommand.explicitCommunicationTools.contains("reply_notification"))
        val live = source("ai/GeminiLiveDuplexEngine.kt")
        val service = source("omega/OnlineBackgroundVoiceService.kt")
        assertTrue(live.contains("Returning public evidence on same Live socket"))
        assertTrue(live.contains("executor(confirmed)"))
        assertTrue(live.contains("SmartAiTaskRouter.safeAutomaticVoiceSearch(confirmed)"))
        assertTrue(live.contains("val nativeToolsAllowed = !backgroundOwned"))
        assertTrue(service.contains("searchEnabledProvider = { prefs.settings.value.webSearchGrounding && allowedOnlineAction() }"))
        assertFalse(service.contains("replyDeadline == 0L && !prefs.settings.value.continuousConversation"))
        assertTrue(source("ai/WebResearchClient.kt").contains("IN:te"))
        assertTrue(source("control/DeviceActionExecutor.kt").contains("ordinaryRoutine(routine)"))
        assertTrue(source("ui/SettingsScreen.kt").contains("Live command recorder active:"))
        val orb = File(root(), "app/src/main/assets/orb.html").readText()
        assertTrue(orb.contains("JARVIS Quantum Singularity Ultra"))
        assertTrue(orb.contains("window.JarvisOrb"))
        assertTrue(orb.contains("document.hidden"))
    }
    @Test fun s20TenglishOmegaAndSourceGuards() {
        assertEquals("today gold price", SmartAiTaskRouter.englishIndexSearchQuery("ఈ రోజు gold rate ఎంత ఉంది"))
        assertEquals("te-IN", MasterAiBrain.detectResponseLanguage("torch off chey", "auto"))
        assertTrue(MasterAiBrain.classifyAndPlan("ఈ రోజు gold rate ఎంత?").workflowInstruction.contains("Tenglish"))
        assertEquals(5, OmegaSupremeOrchestrator.Pillar.entries.size)
        assertEquals(EngineId.entries.toSet(), OmegaSupremeOrchestrator.Pillar.entries.flatMap { it.engines }.toSet())
        val guard = File(root(), "ci/check-v113-master-source.py").readText()
        assertTrue(guard.contains("captureStartAllowed"))
        assertTrue(source("omega/OnlineBackgroundVoiceService.kt").contains("captureStartAllowed = { !ackPlaying }"))
    }
    @Test fun confirmedCommandNeverRunsAfterAudioOrPriorDispatch() {
        val command = "వాట్సాప్ ఓపెన్ చేయి"
        assertTrue(LiveSearchProtocol.canHandoffConfirmedInput(command, true, false, false, false, false, false))
        assertFalse(LiveSearchProtocol.canHandoffConfirmedInput(command, false, false, false, false, false, false))
        assertFalse(LiveSearchProtocol.canHandoffConfirmedInput(command, true, false, false, false, false, false, audioStarted = true))
        assertTrue(LiveSearchProtocol.canHandoffConfirmedInput(command, true, false, false, false, false, false, audioStarted = true, allowLateDeviceRoute = true))
        assertFalse(LiveSearchProtocol.canHandoffConfirmedInput(command, true, false, false, false, false, true, audioStarted = true, allowLateDeviceRoute = true))
        assertFalse(LiveSearchProtocol.canHandoffConfirmedInput("send SMS to Ravi", true, false, false, false, false, false, audioStarted = true, allowLateDeviceRoute = true))
        assertFalse(LiveSearchProtocol.canHandoffConfirmedInput(command, true, false, false, false, false, true))
        assertFalse(LiveSearchProtocol.canHandoffConfirmedInput(command, true, true, false, false, false, false))
    }

    @Test fun confirmedEngineeringCanCorrectPrematureNativeSpeechWithoutReplayingTools() {
        val command = "ఫ్రైడే నువ్వు ఏమైనా ఫ్యూచర్ యాడ్ చేసుకోగలవా"
        assertTrue(LiveSearchProtocol.canHandoffConfirmedInput(command, true, false, false, false, false, false,
            audioStarted = true, allowLateEngineeringRoute = true))
        assertFalse(LiveSearchProtocol.canHandoffConfirmedInput(command, false, false, false, false, false, false,
            audioStarted = true, allowLateEngineeringRoute = true))
        assertFalse(LiveSearchProtocol.canHandoffConfirmedInput(command, true, false, false, true, false, false,
            audioStarted = true, allowLateEngineeringRoute = true))
        assertFalse(LiveSearchProtocol.canHandoffConfirmedInput(command, true, false, false, false, false, true,
            audioStarted = true, allowLateEngineeringRoute = true))
        assertFalse(LiveSearchProtocol.canHandoffConfirmedInput("hello", true, false, false, false, false, false,
            audioStarted = true, allowLateEngineeringRoute = true))
    }

    @Test fun selfRepairBriefContainsOnlyBoundedEvidence() {
        val entry = com.example.security.CrashLogEntry("now", "worker",
            "IllegalStateException private-message", "at com.example.ai.OfflineUnitConverter.answer(OfflineUnitConverter.kt:12)\nprivate-message")
        val brief = SelfUpgradeManager.diagnosticBrief(entry)
        assertTrue(brief.contains("RUNTIME_STATE"))
        assertTrue(brief.contains("OfflineUnitConverter.kt:12"))
        assertFalse(brief.contains("private-message"))
        assertTrue(SelfUpgradeManager.diagnosticBrief(null).contains("No recorded runtime exception"))
    }

    @Test fun sourceRepairIsExplicitAndCannotClaimAnUnconfiguredPush() {
        assertTrue(SelfUpgradeManager.isUpgradeTrigger("repair your code"))
        assertTrue(SelfUpgradeManager.isUpgradeTrigger("హే జార్విస్, నీ కోడ్ ఫిక్స్ చేసుకో"))
        for (query in listOf("problem", "సమస్య", "detect", "open WhatsApp", "WhatsApp problem", "yes", "no", "don't repair your code")) {
            assertFalse(query, SelfUpgradeManager.isUpgradeTrigger(query))
        }
        assertTrue(SelfUpgradeManager.diagnosticReply(true, false).contains("previously recorded issue"))
        assertTrue(SelfUpgradeManager.diagnosticReply(false, false).contains("No repository task was created"))
        assertNull(com.example.autonomous.VoiceUpgradeIntentParser.parse("self upgrade code"))
        assertNull(com.example.autonomous.VoiceUpgradeIntentParser.parse("don't upgrade yourself"))
        assertEquals(com.example.autonomous.ReleaseVoiceAction.UPGRADE_SELF,
            com.example.autonomous.VoiceUpgradeIntentParser.parse("హే జార్విస్, అప్‌గ్రేడ్ చేసుకో"))
    }

    @Test fun mixedLanguageAppCommandsRemainExact() {
        action("వాట్సాప్ ఓపెన్ చేయి", "open_app", "whatsapp")
        action("WhatsApp open cheyyi", "open_app", "whatsapp")
        action("WhatsApp ఓపెన్ చేసేయి", "open_app", "whatsapp")
        action("Instagram ఓపెన్ చెయ్యరా", "open_app", "instagram")
        assertNull(DirectDeviceCommand.parsePlan("WhatsApp ఓపెన్ చేయకు"))
        assertNull(DirectDeviceCommand.parsePlan("how to open WhatsApp"))
    }

    @Test fun fridayModePreservesSelectedJarvisVoice() {
        val original = com.example.data.OmegaSettings(geminiTtsVoice = "Fenrir")
        val friday = original.selectAssistant(com.example.cognitive.AssistantSelection.FRIDAY)
        assertEquals("Aoede", friday.geminiTtsVoice)
        assertEquals("Fenrir", friday.selectAssistant(com.example.cognitive.AssistantSelection.JARVIS).geminiTtsVoice)
        val auto = original.selectAssistant(com.example.cognitive.AssistantSelection.AUTO)
        assertEquals("Aoede", auto.selectTaskPersona("compare these two architectures").geminiTtsVoice)
        assertEquals("Fenrir", auto.selectTaskPersona("compare these two architectures").selectTaskPersona("open WhatsApp").geminiTtsVoice)
        assertNull(com.example.cognitive.AssistantSelection.parseCommand("do not switch to friday"))
        assertEquals(com.example.cognitive.AssistantSelection.FRIDAY, com.example.cognitive.AssistantSelection.parseCommand("ఫ్రైడే మోడ్"))
    }

    @Test fun fridayCannotBypassQuotaOrClaimFakeSearch() {
        assertTrue(source("ai/PanduAiRepository.kt").contains("postGeminiWithFallback"))
        assertEquals(listOf("Google News RSS"), WebResearchClient.authorizedSearchEngineOrder("public research"))
        val wake = source("omega/OnlineBackgroundVoiceService.kt")
        assertTrue(wake.contains("requireConfirmedWakeCommand = { false }"))
        assertTrue(wake.contains("val continuous = true"))
    }

    @Test fun fridayLocalPlannerAndStatsAreBounded() {
        val engine = com.example.cognitive.FridayTaskEngines
        assertEquals(com.example.cognitive.FridayTaskEngines.Role.ENGINEER, engine.plan("fix Kotlin build bug").roles.first())
        assertEquals(com.example.cognitive.FridayTaskEngines.Role.RESEARCHER, engine.plan("research current news").roles.first())
        assertEquals("10", requireNotNull(engine.stats("1,2,3,4")).sum.toPlainString())
        assertEquals("2.5", requireNotNull(engine.stats("1,2,3,4")).median.toPlainString())
        assertNull(engine.stats("1, invalid"))
        assertNull(engine.stats(List(129) { "1" }.joinToString(",")))
        assertNull(engine.localReply("do not friday stats 1 2", false))
        assertTrue(requireNotNull(engine.localReply("friday plan fix code", false)).contains("nothing executed"))
    }

    @Test fun fridayEvidenceIndexDoesNotCountDuplicateLinks() {
        val engine = com.example.cognitive.FridayTaskEngines
        val links = listOf(
            com.example.cognitive.SearchCitation("A", "https://example.com/a#x", "", ""),
            com.example.cognitive.SearchCitation("A", "https://example.com/a#y", "", ""),
            com.example.cognitive.SearchCitation("B", "https://example.org/b", "", ""),
            com.example.cognitive.SearchCitation("Invalid", "file:///tmp/a", "", "")
        )
        val graph = engine.evidenceGraph(links)
        assertEquals(2, graph.sourceCount)
        assertEquals(2, graph.hostCount)
    }

    @Test fun masterSearchFallbackRespectsAuthorizedProvidersAndRefresh() {
        for (query in listOf("latest news", "today gold price", "weather in Vijayawada", "history of India")) {
            assertEquals(listOf("Google News RSS"), WebResearchClient.authorizedSearchGroups(query).flatten())
        }
        assertTrue(SmartAiTaskRouter.isExplicitSearchRefresh("check again latest news"))
        assertTrue(SmartAiTaskRouter.isExplicitSearchRefresh("మళ్లీ చెక్ చేయి"))
        assertFalse(SmartAiTaskRouter.isExplicitSearchRefresh("latest news"))
    }

    @Test fun masterPatchPreservesNativeVoiceAndCommandOutcomeBoundaries() {
        val service = source("omega/OnlineBackgroundVoiceService.kt")
        assertTrue(service.contains("requireConfirmedWakeCommand = { false }"))
        assertTrue(service.contains("val continuous = true"))
        assertTrue(service.contains("captureStartAllowed = { !ackPlaying }"))
        val router = source("ai/LocalCommandRouter.kt")
        assertTrue(router.contains("executor.explicitCommunicationAllowed()"))
        assertTrue(router.contains("pendingContact.compareAndSet(null, contact)"))
        val repository = source("ai/PanduAiRepository.kt")
        // The no-retry outcome now belongs to the shared control kernel.
        val kernel = source("control/DeviceControlEngine.kt")
        assertTrue(kernel.contains("Command result unavailable; not retrying automatically."))
        assertTrue(repository.contains("DeviceControlEngine.tryExecute("))
        assertTrue(repository.contains("if (engineResult is com.example.control.DeviceControlEngine.ControlResult.Handled)"))
        assertTrue(repository.contains("BackgroundSearchReply(engineResult.reply)"))
        assertTrue(repository.contains("GeminiModelSelectionPolicy.isFreeTextModel(model)"))
    }

    @Test fun fridayScenarioAnalogyAndPanelBudget() {
        val engine = com.example.cognitive.FridayTaskEngines
        assertEquals(0, requireNotNull(engine.scenario("100 10 2")).result.compareTo("121".toBigDecimal()))
        assertNull(engine.scenario("100 10 61"))
        assertNull(engine.scenario("100 -101 2"))
        assertEquals(33, requireNotNull(engine.analogy("blue sky | blue sea")).overlapPercent)
        assertNull(engine.analogy("missing delimiter"))
        assertEquals("compare two designs", engine.panelQuestion("friday panel compare two designs"))
        assertNull(engine.panelQuestion("do not friday panel compare two designs"))
        val budget = com.example.cognitive.FridayTaskEngines.AttemptBudget(4)
        repeat(4) { assertTrue(budget.acquire()) }
        assertFalse(budget.acquire())
        assertEquals(4, budget.used)
    }

    @Test fun fridayForecastAndGroundedGraphRejectUnprovenInput() {
        val e = com.example.cognitive.FridayTaskEngines
        val f = requireNotNull(e.forecast("2 4 6 8"))
        assertEquals(10.0, f.next, 0.00001)
        assertEquals(0.0, f.lastPointError, 0.00001)
        assertNull(e.forecast("1 2 3"))
        val text = "Kotlin uses JVM. Kotlin supports Android."
        val graph = e.groundedClaims(text, "Kotlin | uses | JVM | Kotlin uses JVM.\nKotlin | hates | Android | Kotlin supports Android.")
        assertEquals(1, graph.size)
        assertEquals("JVM", graph.single().target)
        assertNull(e.panelQuestion("friday transcript https://youtube.com/watch?v=abc"))
        assertTrue(e.isSourceAnalysis(requireNotNull(e.panelQuestion("friday graph $text"))))
    }

    @Test fun fridayRouteExperienceIsBoundedAndDoesNotStoreText() {
        val e = com.example.cognitive.FridayTaskEngines
        e.clearExperience()
        try {
            val engineer = com.example.cognitive.FridayTaskEngines.Role.ENGINEER
            val analyst = com.example.cognitive.FridayTaskEngines.Role.ANALYST
            val researcher = com.example.cognitive.FridayTaskEngines.Role.RESEARCHER
            repeat(3) { e.recordOutcome(analyst, true, 10) }
            assertEquals(engineer, e.learnedRole(engineer)) // unrelated stage telemetry is ignored
            repeat(3) { e.recordRoute(engineer, engineer, false) }
            assertEquals(analyst, e.learnedRole(engineer)) // bounded exploration
            repeat(3) { e.recordRoute(engineer, analyst, true) }
            assertEquals(analyst, e.learnedRole(engineer))
            assertEquals(researcher, e.learnedRole(researcher)) // no cross-category transfer
            repeat(40) { e.recordOutcome(com.example.cognitive.FridayTaskEngines.Role.REVIEWER, true, 100) }
            assertEquals(32, e.replay().size)
        } finally { e.clearExperience() }
    }

    @Test fun fridaySourceFeedbackIsConsumedExactlyOnce() = kotlinx.coroutines.runBlocking {
        val e = com.example.cognitive.FridayTaskEngines
        e.clearExperience()
        try {
            val query = requireNotNull(e.panelQuestion("friday transcript A permitted transcript with enough characters to summarize."))
            assertNotNull(e.panel(query) { _, _ -> "Summary" })
            assertTrue(e.recordFeedback(true))
            assertFalse(e.recordFeedback(true))
            assertNull(e.panel(query) { _, _ -> null })
            assertFalse(e.recordFeedback(true))
        } finally { e.clearExperience() }
    }

    @Test fun fridayFeedbackDetectionAndAuthorizedSubtitleImport() {
        val e = com.example.cognitive.FridayTaskEngines
        assertEquals(true, e.feedbackCommand("friday feedback helpful"))
        assertEquals(false, e.feedbackCommand("friday feedback unhelpful"))
        assertNull(e.feedbackCommand("do not friday feedback helpful"))
        e.clearExperience()
        assertFalse(e.recordFeedback(true))
        val vtt = "WEBVTT\n\n00:00:01.000 --> 00:00:04.000\nKotlin supports the Android platform.\n\n00:00:05.000 --> 00:00:08.000\nIt can run on the JVM."
        val cleaned = requireNotNull(e.captionText(vtt))
        assertFalse(cleaned.contains("-->"))
        assertTrue(cleaned.contains("Kotlin supports the Android platform."))
        assertTrue(cleaned.contains("It can run on the JVM."))
        assertNull(e.captionText("WEBVTT\n\n00:00:01.000 --> 00:00:04.000\nshort"))
    }

    private fun root(): File = generateSequence(File(requireNotNull(System.getProperty("user.dir"))).absoluteFile) { it.parentFile }
        .first { File(it, "ci/check-v113-master-source.py").isFile }
    private fun source(path: String): String = File(root(), "app/src/main/java/com/example/$path").readText()

    @Test fun referenceStyleTorchAndTeluguLocalFeedback() {
        val on = com.example.ai.DirectDeviceCommand.Action("toggle_flashlight", true)
        val off = com.example.ai.DirectDeviceCommand.Action("toggle_flashlight", false)
        for (command in listOf("torch on boss", "నాకు టార్చ్ ని ఆన్ చేయి", "tourch on", "tarch on")) {
            assertEquals(command, on, com.example.ai.DirectDeviceCommand.parse(command))
        }
        assertEquals(off, com.example.ai.DirectDeviceCommand.parse("టార్చ్ ని ఆఫ్ చేయి"))
        assertNull(com.example.ai.DirectDeviceCommand.parse("don't turn on flashlight boss"))
        val denied = com.example.ai.LocalCommandRouter.teluguDeviceReply(on, "Camera permission not granted.", false)
        assertTrue(denied.contains("అనుమతి"))
        assertFalse(denied.contains("ఆన్ అయింది"))
        assertEquals("బాస్, టార్చ్ ఆన్ అయింది.",
            com.example.ai.LocalCommandRouter.teluguDeviceReply(on, "Flashlight turned ON.", true))
        assertEquals("blocked", com.example.ai.AgentExecutionPolicy.resultStatus("toggle_flashlight",
            "Flashlight command no longer authorized."))
        val controller = source("control/PhoneControlManager.kt")
        val torchMethod = controller.substringAfter("internal suspend fun setFlashlightVerified")
            .substringBefore("internal suspend fun inspectOrSetTorchStrength")
        assertTrue(torchMethod.indexOf("cm.setTorchMode(id, enabled)") < torchMethod.indexOf("catch (e: SecurityException)"))
        assertFalse(torchMethod.contains("!allowPermissionRequest || !ensureRuntimePermission"))
        assertTrue(torchMethod.contains("if (!authorized()) return@withContext"))
        assertTrue(torchMethod.contains("unregisterTorchCallback"))
    }

}
