package com.example.ai

import com.example.security.CrashRecoveryHandler
import com.example.security.CrashLogEntry
import com.example.voice.HandsFreeWakePolicy
import com.example.voice.VoiceSpeechPolicy
import java.util.Locale

/**
 * Source repair and signed release installation are distinct capabilities.
 * APKs have no source checkout or repository write credential. Source repair
 * uses a separate owner-reviewed Evolution workflow; voice requests stay read-only.
 */
object SelfUpgradeManager {
    fun isUpgradeTrigger(text: String): Boolean {
        if (!SmartActionPolicy.permits(text)) return false
        val command = HandsFreeWakePolicy.commandAfterWake(text)
            .lowercase(Locale.ROOT)
            .replace(Regex("[\\u200C\\u200D]"), "")
            .trim().trimEnd('.', '!', '?').trim()
            .replace(Regex("^(?:jarvis(?:\\s+infinity)?|friday|జార్విస్|ఫ్రైడే)[,:\\s]+"), "")
            .removePrefix("please ").removeSuffix(" please").trim()
            .replace(Regex("\\s+"), " ")
        return command in setOf(
            "self repair", "repair yourself", "repair your code", "fix your own code",
            "self upgrade code", "detect your bugs", "detect issues in jarvis",
            "self coding", "self-coding", "review your code", "diagnose your code",
            "automatic bug repair", "auto repair your code",
            "జార్విస్ కోడ్ ఫిక్స్ చేయి", "కోడ్ ఫిక్స్ చేయి", "నీ కోడ్ ఫిక్స్ చేసుకో",
            "నిన్ను నువ్వు ఫిక్స్ చేసుకో", "నీ సమస్యలు గుర్తించు",
            "సెల్ఫ్ రిపేర్", "సెల్ఫ్ అప్ గ్రేడ్ కోడ్", "సెల్ఫ్ కోడింగ్",
            "నీ కోడ్ చెక్ చేసుకో", "నీ కోడ్ పరిశీలించు"
        )
    }

    internal fun diagnosticReply(hasRecordedIssue: Boolean, telugu: Boolean): String {
        return if (telugu) {
            val evidence = if (hasRecordedIssue) "డయాగ్నస్టిక్స్‌లో గతంలో నమోదైన సమస్య ఉంది. " else
                "చివరి exception నమోదు కాలేదు; అన్ని సమస్యలు పరిష్కారమయ్యాయని దీని అర్థం కాదు. "
            evidence + "ఈ voice request సోర్స్ కోడ్ మార్చదు లేదా GitHubకి పుష్ చేయదు. ఏ కోడ్ మార్పూ జరగలేదు. Settings > Updateలో owner-reviewed Evolution CI తెరవండి. Configured Gemini లేదా LLM Gateway secret తో proposal తయారు చేయవచ్చు; review, compile, tests తర్వాతే publish. FRIDAY branch QA APK మాత్రమే ఇస్తుంది."
        } else {
            val evidence = if (hasRecordedIssue) "Diagnostics contains a previously recorded issue. " else
                "No last exception is recorded; this does not prove the app is bug-free. "
            evidence + "No code was changed or pushed. Open the owner-reviewed Evolution CI in Settings > Update. A configured free Gemini or LLM Gateway credential can propose a patch for approved offline utilities. Select the intended branch; eligible transient infrastructure failures may retry once. Review, compilation and regression checks are required before publishing. FRIDAY builds remain isolated QA APKs."
        }
    }

    internal fun diagnosticBrief(entry: CrashLogEntry?): String {
        if (entry == null) return "No recorded runtime exception. This is not a clean-bill-of-health result."
        val signal = (entry.summary + "\n" + entry.stackTrace.take(8192)).lowercase(Locale.ROOT)
        val category = when {
            Regex("""\b429\b""").containsMatchIn(signal) || "resource_exhausted" in signal -> "PROVIDER_QUOTA"
            Regex("""\b(?:401|403)\b""").containsMatchIn(signal) -> "PROVIDER_AUTH"
            Regex("""\b402\b""").containsMatchIn(signal) -> "PROVIDER_PAYMENT_BLOCK"
            "securityexception" in signal || "permission" in signal -> "PERMISSION_OR_SECURITY"
            "outofmemoryerror" in signal -> "RESOURCE_PRESSURE"
            "timeout" in signal || "timed out" in signal -> "TIMEOUT"
            "unknownhostexception" in signal || "unable to resolve host" in signal -> "NETWORK_DNS"
            "sslhandshakeexception" in signal -> "TLS_HANDSHAKE"
            "nullpointerexception" in signal || "illegalstateexception" in signal -> "RUNTIME_STATE"
            else -> "REVIEW_REQUIRED"
        }
        val frames = Regex("""\bat (com\.example\.[A-Za-z0-9_.$]+)\(([A-Za-z0-9_]+\.kt):(\d{1,7})\)""")
            .findAll(entry.stackTrace.take(16384)).take(5).map {
                it.groupValues[2] + ":" + it.groupValues[3]
            }.distinct().toList()
        val severity = if (category in setOf("PERMISSION_OR_SECURITY", "RESOURCE_PRESSURE", "PROVIDER_PAYMENT_BLOCK", "TLS_HANDSHAKE")) "HIGH" else "REVIEW"
        val next = when (category) {
            "PROVIDER_PAYMENT_BLOCK" -> "Check free-only entitlement; do not enable paid fallback."
            "TLS_HANDSHAKE" -> "Check clock and certificate trust; never disable TLS verification."
            "NETWORK_DNS" -> "Check validated network and DNS before retrying."
            else -> GuardianPolicy.recommendedCheck(signal)
        }
        return "Runtime diagnosis: $category; priority: $severity; locations: " +
            frames.ifEmpty { listOf("unavailable") }.joinToString(", ") +
            ". Suggested check: $next Root cause not confirmed; no patch applied."
    }

    fun runtimeReply(command: String): String {
        val issue = CrashRecoveryHandler.lastException.value
        return diagnosticReply(issue != null, VoiceSpeechPolicy.recognizedLocale(command) == "te-IN") +
            if (issue == null) "" else "\n" + diagnosticBrief(issue)
    }

    fun backgroundUpdateReply(command: String): String =
        if (VoiceSpeechPolicy.recognizedLocale(command) == "te-IN")
            "ఫోన్ అన్‌లాక్ చేసి JARVIS Settingsలో Update తెరవండి. సంతకం, చెక్‌సమ్ ధృవీకరించిన APK మాత్రమే ఇన్‌స్టాల్ చేయవచ్చు."
        else "Unlock and open JARVIS Settings, then Update. Only a verified signed APK can be installed after Android installer approval."
}
