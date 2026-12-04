package com.example.ai

import com.example.security.CrashRecoveryHandler
import com.example.voice.HandsFreeWakePolicy
import com.example.voice.VoiceSpeechPolicy
import java.util.Locale

/**
 * Source repair and signed release installation are distinct capabilities.
 * APKs have no source checkout or authorized code-writing backend. Keep this
 * request read-only until such a backend is explicitly provisioned.
 */
object SelfUpgradeManager {
    fun isUpgradeTrigger(text: String): Boolean {
        val command = HandsFreeWakePolicy.commandAfterWake(text)
            .lowercase(Locale.ROOT)
            .replace(Regex("[\\u200C\\u200D]"), "")
            .trim().trimEnd('.', '!', '?').trim()
            .replace(Regex("\\s+"), " ")
        return command in setOf(
            "self repair", "repair yourself", "repair your code", "fix your own code",
            "self upgrade code", "detect your bugs", "detect issues in jarvis",
            "జార్విస్ కోడ్ ఫిక్స్ చేయి", "నీ కోడ్ ఫిక్స్ చేసుకో",
            "నిన్ను నువ్వు ఫిక్స్ చేసుకో", "నీ సమస్యలు గుర్తించు",
            "సెల్ఫ్ రిపేర్", "సెల్ఫ్ అప్ గ్రేడ్ కోడ్"
        )
    }

    internal fun diagnosticReply(hasRecordedIssue: Boolean, telugu: Boolean): String {
        return if (telugu) {
            val evidence = if (hasRecordedIssue) "డయాగ్నస్టిక్స్‌లో గతంలో నమోదైన సమస్య ఉంది. " else
                "చివరి exception నమోదు కాలేదు; అన్ని సమస్యలు పరిష్కారమయ్యాయని దీని అర్థం కాదు. "
            evidence + "సోర్స్ కోడ్ మార్చడానికి లేదా GitHubకి పుష్ చేయడానికి అనుమతించిన backend లేదు. ఏ కోడ్ మార్పూ జరగలేదు. Settingsలో Diagnostics లేదా Updateలో owner-reviewed Evolution CI తెరవండి."
        } else {
            val evidence = if (hasRecordedIssue) "Diagnostics contains a previously recorded issue. " else
                "No last exception is recorded; this does not prove the app is bug-free. "
            evidence + "No authorized source-repair backend is configured. No code was changed or pushed. Open Diagnostics or the owner-reviewed Evolution CI in Settings > Update."
        }
    }

    fun runtimeReply(command: String): String =
        diagnosticReply(CrashRecoveryHandler.lastException.value != null,
            VoiceSpeechPolicy.recognizedLocale(command) == "te-IN")

    fun backgroundUpdateReply(command: String): String =
        if (VoiceSpeechPolicy.recognizedLocale(command) == "te-IN")
            "ఫోన్ అన్‌లాక్ చేసి JARVIS Settingsలో Update తెరవండి. సంతకం, చెక్‌సమ్ ధృవీకరించిన APK మాత్రమే ఇన్‌స్టాల్ చేయవచ్చు."
        else "Unlock and open JARVIS Settings, then Update. Only a verified signed APK can be installed after Android installer approval."
}
