package com.example.cognitive

enum class AssistantPersonaMode(
    val displayName: String,
    val subtitle: String,
    val geminiVoiceName: String,
    val hudPrimaryHex: Long,
    val hudSecondaryHex: Long
) {
    JARVIS(
        displayName = "JARVIS",
        subtitle = "TACTICAL SYSTEM 1 CORE",
        geminiVoiceName = "Charon",
        hudPrimaryHex = 0xFF00E5FF,   // Sapphire Cyan
        hudSecondaryHex = 0xFF2979FF  // Deep Sapphire Blue
    ),
    FRIDAY(
        displayName = "FRIDAY",
        subtitle = "COGNITIVE SYSTEM 2 OS",
        geminiVoiceName = "Aoede",
        hudPrimaryHex = 0xFFFFAB00,   // Amber Gold
        hudSecondaryHex = 0xFFAA00FF  // Holographic Violet
    )
}

data class CognitiveMemoryNode(
    val key: String,
    val content: String,
    val timestampMs: Long,
    var strength: Float = 1.0f
)

data class SearchCitation(
    val title: String,
    val url: String,
    val snippet: String,
    val sourceEngine: String
)

data class CognitiveTrace(
    val mode: AssistantPersonaMode,
    val complexityScore: Int,
    val systemPath: String,
    val subGoalsExecuted: List<String>,
    val citations: List<SearchCitation>,
    val confidenceScore: Double,
    val finalAnswer: String,
    val latencyMs: Long
)
