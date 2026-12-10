package com.example
import com.example.voice.VoiceSpeechPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceSpeechPolicyTest {
    @Test fun spokenCurrencyAndTemperaturePreserveNumbers() {
        val text = VoiceSpeechPolicy.normalizeForSpeech("₹7500, 28°C", true)
        assertTrue(text.contains("7500"))
        assertTrue(text.contains("రూపాయలు"))
        assertTrue(text.contains("28"))
        assertTrue(text.contains("డిగ్రీల సెల్సియస్"))
    }

    @Test fun optionalRoboticEffectPreservesWaveContainer() {
        val original = com.example.voice.GeminiSpeechOutput.wav(ByteArray(4800) { if (it % 2 == 0) 100.toByte() else 10.toByte() }, 24000)
        val changed = VoiceSpeechPolicy.roboticWav(original)
        assertEquals(original.size, changed.size)
        assertTrue(original.copyOfRange(0, 44).contentEquals(changed.copyOfRange(0, 44)))
        assertTrue(!original.contentEquals(changed))
        val unsupported = byteArrayOf(1, 2, 3)
        assertTrue(unsupported === VoiceSpeechPolicy.roboticWav(unsupported))
    }
    @Test fun naturalVoiceSelectionUsesOneSharedAllowlist() {
        assertEquals(listOf("Aoede", "Charon", "Kore", "Fenrir", "Puck", "Leda", "Orus", "Zephyr"), VoiceSpeechPolicy.geminiNaturalVoices)
        VoiceSpeechPolicy.geminiNaturalVoices.forEach { assertEquals(it, VoiceSpeechPolicy.geminiVoice(it)) }
        assertEquals("Puck", VoiceSpeechPolicy.geminiVoice(""))
        assertEquals("Puck", VoiceSpeechPolicy.geminiVoice("unknown"))
    }

    @org.junit.Test
    fun maleVoiceSelectionAndRequestedQueues() {
        check(com.example.voice.VoiceSpeechPolicy.isMaleVoiceName("te-in-x-teb-local"))
        check(com.example.voice.VoiceSpeechPolicy.isMaleVoiceName("English Male"))
        check(!com.example.voice.VoiceSpeechPolicy.isMaleVoiceName("English Female"))
        check(!com.example.voice.VoiceSpeechPolicy.isMaleVoiceName("Voice II"))
        val ids = listOf("gemini-2.5-flash", "gemma-4-31b", "gemini-3.5-flash-lite", "gemini-3.1-flash-lite", "gemma-4-26b")
        check(com.example.ai.GeminiModelSelectionPolicy.orderedFreeQueue(ids) ==
            listOf("gemini-3.5-flash-lite", "gemini-3.1-flash-lite", "gemma-4-31b", "gemma-4-26b", "gemini-2.5-flash"))
        check(com.example.ai.GeminiModelSelectionPolicy.liveQueue(listOf("gemini-3-flash-live", "gemini-3.8-live")) ==
            listOf("gemini-3.8-live", "gemini-3-flash-live"))
    }

    @Test fun mixedTextKeepsTelugu() = assertEquals("te-IN", VoiceSpeechPolicy.language("బాస్ Open YouTube", "en-IN"))
    @Test fun englishUsesEnglish() = assertEquals("en-IN", VoiceSpeechPolicy.language("Hello boss", "te-IN"))
    @Test fun explicitPreviewWins() = assertEquals("te-IN", VoiceSpeechPolicy.language("Hello", "en-IN", "te-IN"))
    @Test fun promptPreservesText() = assertTrue(VoiceSpeechPolicy.geminiPrompt("నమస్కారం Boss", "te-IN").endsWith("నమస్కారం Boss"))

    @Test fun tenglishKeepsTechnicalWordsAndScript() {
        val p = VoiceSpeechPolicy
        val text = "ఈ రోజు gold rate ఎంత?"
        assertEquals("Tenglish (TE + EN)", p.conversationLabel("auto"))
        assertEquals("te-IN", p.responseLocale(text, "auto"))
        assertEquals("en-IN", p.responseLocale("Explain Kotlin coroutines", "auto"))
        assertEquals("te-IN", p.responseLocale("ivala gold rate entha", "auto"))
        assertEquals("en-IN", p.responseLocale(text, "en-IN"))
        assertEquals(text, p.prepareSpeech(text, "auto").text)
        assertEquals("C# C++ Kotlin API గురించి చెప్పు", p.prepareSpeech("C# C++ Kotlin API గురించి చెప్పు", "auto").text)
        assertEquals("te-IN", p.prepareSpeech(text, "auto").locale)
        assertEquals(listOf("te-IN", "en-IN", "te-IN"), p.pronunciationRuns(text).map { it.locale })
        assertEquals("gold rate", p.pronunciationRuns(text).filter { it.locale == "en-IN" }.joinToString(" ") { text.substring(it.start, it.endExclusive) })
        assertTrue(p.pronunciationRuns("Kotlin API").isEmpty())
        assertTrue(p.pronunciationRuns("తెలుగు").isEmpty())
        assertTrue(p.responseStyle("te-IN").contains("Tenglish"))
        assertTrue(p.liveLanguageInstruction("auto").contains("Tenglish"))
        assertTrue(p.transcriptionInstruction("auto").contains("Never translate"))
        assertTrue(p.geminiPrompt(text, "en-IN").endsWith(text))
        val plan = com.example.ai.MasterAiBrain.classifyAndPlan(text)
        assertEquals("te-IN", plan.responseLanguage)
        assertTrue(plan.workflowInstruction.contains("Tenglish"))
        assertTrue(plan.requiresWebSearch)
        assertEquals("today gold price", com.example.ai.SmartAiTaskRouter.englishIndexSearchQuery(text))
    }

    @Test fun mixedAlarmPreservesTomorrowAndNeverGuessesTime() {
        val d = com.example.ai.DirectDeviceCommand
        val q = "tomorrow morning 7 కి alarm పెట్టు"
        val a = d.parsePlan(q)!!.single()
        assertEquals("set_alarm", a.tool)
        assertEquals(com.example.ai.DirectDeviceCommand.Alarm(7, 0, true), a.argument)
        assertTrue(com.example.ai.LocalCommandRouter.arguments(a).getBoolean("tomorrow"))
        assertEquals(com.example.ai.DirectDeviceCommand.Alarm(19, 30), d.parseMixedAlarm("evening 7:30 కి alarm పెట్టు"))
        assertEquals(com.example.ai.DirectDeviceCommand.Alarm(0, 0, true), d.parseMixedAlarm("రేపు ఉదయం 12 కి అలారం పెట్టు"))
        assertEquals(null, d.parseMixedAlarm("tomorrow morning 25 కి alarm పెట్టు"))
        assertEquals(null, d.parseMixedAlarm("tomorrow morning 7:65 కి alarm పెట్టు"))
        assertEquals(null, d.parsePlan("do not set tomorrow morning 7 కి alarm పెట్టు"))
        assertTrue(d.nextAlarmIsTomorrow(7, 0, java.time.LocalTime.of(8, 0)))
        assertTrue(!d.nextAlarmIsTomorrow(7, 0, java.time.LocalTime.of(6, 0)))
        assertTrue(!d.nextAlarmIsTomorrow(7, 0, java.time.LocalTime.of(7, 0, 30)))
        assertTrue(!com.example.ai.SmartAiTaskRouter.isPublicVoiceLookup(q))
        assertTrue(!com.example.ai.MasterAiBrain.classifyAndPlan(q).requiresWebSearch)
    }

    @Test fun autoConversationRetainsLanguageForAmbiguousFragments() {
        val p = VoiceSpeechPolicy
        val session = com.example.voice.AutoLanguageSession
        try {
            session.reset()
            assertEquals("te-IN", session.recordRecognizedText("తెలుగు ఎలా ఉంది?"))
            listOf("Okay", "Next", "Correct", "API status", "GitHub", "build status", "YouTube",
                "APK", "fine", "Thank you").forEach {
                assertEquals(it, "te-IN", session.recordRecognizedText(it))
                assertEquals(it, "te-IN", p.responseLocale(it, "auto"))
            }
            assertEquals("en-IN", session.recordRecognizedText("What is the weather today?"))
            listOf("Okay", "Next", "API status", "GitHub", "build status").forEach {
                assertEquals(it, "en-IN", session.recordRecognizedText(it))
            }
            assertEquals("te-IN", session.recordRecognizedText("switch to Telugu"))
            assertEquals("en-IN", session.recordRecognizedText("ఇంగ్లీష్‌లో మాట్లాడు"))
            assertEquals("te-IN", session.recordRecognizedText("తెలుగులో చెప్పు"))
            assertEquals(null, p.requestedLocale("don't speak English"))
            assertEquals(null, p.requestedLocale("he said speak English"))
            listOf("inka work emaina unda", "build ayipoyindi", "voice spastanga ledu",
                "avunu", "meeku cheppali", "manam chesam", "ayinda").forEach {
                assertEquals(it, "te-IN", p.recognizedLocale(it, "en-IN"))
            }
            assertEquals("te-IN", p.prepareSpeech("API status", "te-IN").locale)
            assertEquals("te-IN", p.language("ఇంగ్లీష్‌లో మాట్లాడు", "en-IN"))
            assertTrue(p.liveLanguageInstruction("auto").contains("established conversation language"))
            assertTrue(p.geminiPrompt("నమస్కారం", "te-IN").contains("vowel"))
        } finally { session.reset() }
    }

    @Test fun offlineVoiceMustMatchLiteralSpeechLanguage() {
        val p = VoiceSpeechPolicy
        assertTrue(p.offlineVoiceRank("te", "IN", "female", "te") >= 0)
        assertEquals(-1, p.offlineVoiceRank("en", "IN", "male", "te"))
        assertEquals(-1, p.offlineVoiceRank("te", "IN", "male", "en"))
        assertTrue(p.offlineVoiceRank("en", "IN", "male", "en") >= 0)
        assertEquals(-1, p.offlineVoiceRank("te", "US", "male", "te"))
    }

    @Test fun numericTechnicalFragmentsRetainConversationAndPoliteSwitchesWork() {
        val p = VoiceSpeechPolicy
        val session = com.example.voice.AutoLanguageSession
        try {
            session.reset()
            for (fragment in listOf("GPU 80%", "CPU 35%", "build 647", "API ready", "network offline", "CI green", "TTS 900ms")) {
                assertEquals(fragment, "te-IN", session.recordRecognizedText(fragment))
                assertEquals(fragment, "te-IN", p.language(fragment, "te-IN"))
            }
            assertEquals("en-IN", session.recordRecognizedText("please speak English", "te-IN"))
            assertEquals("en-IN", session.recordRecognizedText("GPU 80%"))
            assertEquals("te-IN", session.recordRecognizedText("switch to Telugu please", "en-IN"))
            assertEquals(null, p.requestedLocale("please do not speak English"))
            assertEquals("en-IN", p.requestedLocale("English please"))
            assertEquals("te-IN", p.requestedLocale("Telugu please"))
            assertEquals("en-IN", p.responseLocale("Explain Kotlin coroutines", "auto"))
            assertTrue(p.liveLanguageInstruction("auto").contains("initial conversation language is te-IN"))
            assertTrue(p.transcriptionInstruction("auto").contains("Rayalaseema"))
            assertTrue(p.geminiPrompt("Yes Boss.", "te-IN").contains("Keep the phrase under two seconds"))
        } finally { session.reset() }
    }

    @Test fun explicitLockAndAudioSignalGuards() {
        val p = VoiceSpeechPolicy
        val session = com.example.voice.AutoLanguageSession
        try {
            session.reset()
            assertEquals("te-IN", session.recordRecognizedText("ఎప్పుడూ తెలుగులో మాట్లాడు"))
            assertEquals("te-IN", session.recordRecognizedText("What is the weather today?"))
            assertEquals("te-IN", p.responseLocale("What is the weather today?", "auto"))
            assertEquals("te-IN", session.resolveEffectiveLocale("auto"))
            assertEquals("en-IN", p.responseLocale("తెలుగు", "en-IN"))
            assertEquals(null, p.languageLockRequest("don't lock telugu language"))
            assertEquals(null, p.languageLockRequest("he said always speak telugu"))
            session.recordRecognizedText("speak English")
            assertEquals("en-IN", p.responseLocale("వాతావరణం ఎలా ఉంది?", "auto"))
            session.recordRecognizedText("unlock language")
            assertEquals(null, session.currentLockLocale())
            assertEquals("te-IN", p.responseLocale("తెలుగు", "auto"))
            assertTrue(p.usableSynthesizedPcm(byteArrayOf(1, 0, 2, 0), 24000))
            assertTrue(!p.usableSynthesizedPcm(ByteArray(640), 24000))
            assertTrue(!p.usableSynthesizedPcm(byteArrayOf(1, 0, 2), 24000))
            assertTrue(!p.usableSynthesizedPcm(byteArrayOf(1, 0, 2, 0), 0))
        } finally { session.reset() }
    }

    @Test fun synthesizedWaveRejectsFlatSignalAndMalformedContainer() {
        val p = VoiceSpeechPolicy
        val pcm = byteArrayOf(1, 0, 2, 0, 3, 0, 4, 0)
        val wave = com.example.voice.GeminiSpeechOutput.wav(pcm, 24000)
        assertTrue(p.usableSynthesizedWave(wave))
        assertTrue(!p.usableSynthesizedPcm(byteArrayOf(20, 0, 20, 0), 24000))
        assertTrue(!p.usableSynthesizedWave(com.example.voice.GeminiSpeechOutput.wav(ByteArray(640), 24000)))
        assertTrue(!p.usableSynthesizedWave(com.example.voice.GeminiSpeechOutput.wav(byteArrayOf(20, 0, 20, 0), 24000)))
        assertTrue(!p.usableSynthesizedWave(wave.copyOf(wave.size - 1)))
        assertTrue(!p.usableSynthesizedWave(wave.copyOf().apply { this[8] = 0 }))
        assertTrue(!p.usableSynthesizedWave(wave.copyOf().apply {
            java.nio.ByteBuffer.wrap(this).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(40, Int.MAX_VALUE)
        }))
        // RIFF permits a padded, odd-length ancillary chunk before data.
        val extra = java.nio.ByteBuffer.allocate(wave.size + 10).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        extra.put(wave, 0, 36)
        extra.put("JUNK".toByteArray(Charsets.US_ASCII)).putInt(1).put(7.toByte()).put(0.toByte())
        extra.put(wave, 36, wave.size - 36)
        extra.putInt(4, extra.capacity() - 8)
        assertTrue(p.usableSynthesizedWave(extra.array()))
        assertTrue(!p.usableSynthesizedWave(ByteArray(44)))
    }

    @Test fun sharedLanguageMandateAndRecognition() {
        assertEquals("te-IN", VoiceSpeechPolicy.responseLocale("Open camera", "te-IN"))
        assertEquals("en-IN", VoiceSpeechPolicy.responseLocale("తెలుగు", "en-IN"))
        assertEquals("te-IN", VoiceSpeechPolicy.responseLocale("weather ఎలా ఉంది", "auto"))
        assertEquals("te-IN", VoiceSpeechPolicy.recognizedLocale("naku weather cheppu", "en-IN"))
        assertEquals("en-IN", VoiceSpeechPolicy.responseLocale("Open camera", "auto"))
        assertTrue(VoiceSpeechPolicy.liveLanguageInstruction("te-IN").contains("must be in Telugu"))
        assertTrue(VoiceSpeechPolicy.transcriptionInstruction("auto").contains("Never translate"))
        assertEquals("Puck", VoiceSpeechPolicy.premiumMaleVoice("Kore"))
    }
}
