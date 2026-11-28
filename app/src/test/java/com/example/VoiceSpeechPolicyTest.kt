package com.example
import com.example.voice.VoiceSpeechPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceSpeechPolicyTest {
    @Test fun mixedTextKeepsTelugu() = assertEquals("te-IN", VoiceSpeechPolicy.language("బాస్ Open YouTube", "en-IN"))
    @Test fun englishUsesEnglish() = assertEquals("en-IN", VoiceSpeechPolicy.language("Hello boss", "te-IN"))
    @Test fun explicitPreviewWins() = assertEquals("te-IN", VoiceSpeechPolicy.language("Hello", "en-IN", "te-IN"))
    @Test fun promptPreservesText() = assertTrue(VoiceSpeechPolicy.geminiPrompt("నమస్కారం Boss", "te-IN").endsWith("నమస్కారం Boss"))
}
