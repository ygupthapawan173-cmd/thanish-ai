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
