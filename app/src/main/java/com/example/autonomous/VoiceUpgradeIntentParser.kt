package com.example.autonomous

import java.util.Locale

enum class ReleaseVoiceAction {
    CHECK_FOR_UPDATES,
    UPGRADE_SELF
}

/**
 * Recognizes explicit voice commands to check or apply verified release updates (Section 15):
 * - "Hey JARVIS, install the latest update."
 * - "Hey JARVIS, check for updates."
 * - "JARVIS, కొత్త version ఉందా?"
 */
object VoiceUpgradeIntentParser {

    private val TELUGU_UPDATE_QUERY = Regex(
        "(కొత్త\\s*version|కొత్త\\s*వెర్షన్|అప్.?డేట్\\s*ఉందా|కొత్త\\s*అప్.?డేట్|కొత్త\\s*వెర్షన్\\s*ఉందా)",
        RegexOption.IGNORE_CASE
    )
    private val CHECK_UPDATES = Regex(
        "^(?:hey\\s+)?(?:jarvis(?:\\s+infinity)?[,:\\s]+)?(?:please\\s+)?(?:check\\s+(?:for\\s+)?updates?|is\\s+there\\s+(?:a\\s+)?new\\s+version|kotha\\s+version\\s+undha|new\\s+version\\s+available)\\b.*$",
        RegexOption.IGNORE_CASE
    )
    private val UPGRADE_SELF = Regex(
        "^(?:hey\\s+)?(?:jarvis(?:\\s+infinity)?[,:\\s]+)?(?:please\\s+)?(?:update\\s+yourself|install\\s+(?:the\\s+)?(?:latest\\s+)?update)(?:\\s+please)?$",
        RegexOption.IGNORE_CASE
    )

    fun parse(utterance: String): ReleaseVoiceAction? {
        val clean = utterance.trim().replace(Regex("\\s+"), " ")
        if (clean.isBlank() || clean.length > 300) return null
        val lower = clean.lowercase(Locale.ROOT)
        if (!com.example.ai.SmartActionPolicy.permits(lower)) return null
        // Retired engineering commands are blocked locally, never passed to the APK installer.
        if (com.example.ai.CodingRequestPolicy.selfCodingAction(clean) != null) return null
        val command = com.example.voice.HandsFreeWakePolicy.commandAfterWake(lower)
            .replace(Regex("^(?:jarvis(?:\\s+infinity)?|friday|జార్విస్|ఫ్రైడే)[,:\\s]+", RegexOption.IGNORE_CASE), "")
            .trimEnd('.', '!', '?').trim()
        return when {
            command in setOf("అప్గ్రేడ్ చేసుకో", "అప్‌గ్రేడ్ చేసుకో", "అప్ గ్రేడ్ చేసుకో",
                "నిన్ను నువ్వు అప్డేట్ చేసుకో", "నిన్ను నువ్వు అప్‌డేట్ చేసుకో",
                "లేటెస్ట్ అప్డేట్ ఇన్‌స్టాల్ చేయి", "కొత్త ఏపీకే ఇన్‌స్టాల్ చేయి") -> ReleaseVoiceAction.UPGRADE_SELF
            (UPGRADE_SELF.matches(command) || UPGRADE_SELF.matches(clean.trimEnd('.', '!', '?'))) && !com.example.ai.SelfUpgradeManager.isUpgradeTrigger(clean) -> ReleaseVoiceAction.UPGRADE_SELF
            CHECK_UPDATES.matches(command) || CHECK_UPDATES.matches(clean) || TELUGU_UPDATE_QUERY.containsMatchIn(lower) ->
                ReleaseVoiceAction.CHECK_FOR_UPDATES
            else -> null
        }
    }
}
