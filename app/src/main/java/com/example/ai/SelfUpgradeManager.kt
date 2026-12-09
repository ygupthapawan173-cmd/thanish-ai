package com.example.ai

import com.example.security.CrashRecoveryHandler
import com.example.security.CrashLogEntry
import com.example.voice.HandsFreeWakePolicy
import com.example.voice.VoiceSpeechPolicy
import java.util.Locale

/**
 * Legacy utterance recognition and local diagnostics only. No repository transport or source execution.
 */
object SelfUpgradeManager {
    private val sourcePath = Regex("""app/src/(?:main|test|androidTest)/(?:java|kotlin)/(?:[A-Za-z0-9_]+/)*[A-Za-z0-9_]+\.(?:kt|java)""")
    private val engineeringSourcePath = Regex("""(?:ci|tools|scripts)/(?:[A-Za-z0-9_-]+/)*[A-Za-z0-9_-]+\.(?:py|sh|kt|kts|json)|\.github/workflows/[A-Za-z0-9_-]+\.ya?ml|app/src/(?:main|test|androidTest)/res/(?:[A-Za-z0-9_-]+/)*[A-Za-z0-9_-]+\.(?:xml|agsl|html|css|js|svg)""")
    private val configPaths = setOf("app/build.gradle.kts", "build.gradle.kts", "settings.gradle.kts",
        "gradle/libs.versions.toml", "gradle/wrapper/gradle-wrapper.properties", "app/src/main/AndroidManifest.xml",
        "app/proguard-rules.pro")

    private fun explicitSourcePaths(raw: String): List<String> =
        raw.split(Regex("\\s+")).map { it.trim('`', '"', '\'', ',', ';', '(', ')', '[', ']')
            .trimEnd('.', '!', '?').replace(Regex(":[1-9][0-9]{0,5}$"), "") }
            .filter(::allowedSourcePath).distinct()

    /** Only exact repository source paths are data, not instructions to the phone-action guard. */
    internal fun sourcePathGuardText(raw: String): String =
        explicitSourcePaths(raw).fold(raw) { text, path -> text.replace(path, "source-file") }
    private fun normalizedReview(raw: String): String = HandsFreeWakePolicy.commandAfterWake(raw)
        .lowercase(Locale.ROOT).replace(Regex("[\\u200C\\u200D]"), "").trim()
        .replace(Regex("^(?:jarvis|friday|జార్విస్|ఫ్రైడే)[,:\\s]+"), "")
        .replace(Regex("\\s+"), " ").trimEnd('.', '!', '?').trim()

    internal fun isSourceReviewRequest(raw: String): Boolean {
        if (!SmartActionPolicy.permits(sourcePathGuardText(raw)) || raw.length > 400 ||
            com.example.security.DiagnosticRedaction.clean(raw) != raw) return false
        val q = normalizedReview(raw)
        val own = listOf("your code", "your own code", "your source", "your own source", "your codebase",
            "your repository", "your architecture", "your voice", "your latest code", "your installed code",
            "your engines", "your dependencies", "నీ కోడ్", "నీ సొంత కోడ్", "నీ సోర్స్", "నీ లేటెస్ట్ కోడ్", "నీ వాయిస్",
            "నీ ఆర్కిటెక్చర్", "నీ ఇంజిన్లు", "నీ ఇంజిన్స్", "నీ డిపెండెన్సీలు", "నీలో ఎన్ని ఇంజిన్లు",
            "నీ కోడ్‌బేస్", "నీ కోడ్బేస్", "నీ రిపోజిటరీ", "నీ సోర్స్ కోడ్", "nee code", "nee source",
            "ni code", "nee kod", "your own app code").any { q.contains(it) }
        val read = listOf("read", "review", "audit", "inspect", "check", "explain", "analyze", "analyse",
            "list", "how", "చదువు", "చదివి", "రీడ్", "చెక్", "పరిశీలించు", "పరిశీలించి", "చెప్పు",
            "చూడండి", "చూడు", "చూసుకో", "చూసుకోవాలి", "చూడగలవా", "చదవగలవా",
            "చదువుకో", "చదువుకోగలవా", "రీడ్ చేసుకో", "రీడ్ చేసుకోగలవా", "చెక్ చేసుకో", "chusuko", "chusko", "chaduvu", "read chesuko", "check chesuko",
            "ఎలా", "సమస్య", "ప్రాబ్లమ్", "ఎన్ని", "వివరించు").any { q.contains(it) }
        return ((own || explicitSourcePaths(raw).isNotEmpty()) && read) || q in setOf("self code review", "self code audit", "self code reading",
            "read source code", "read own code", "self code read", "source code audit", "source code read chey",
            "సోర్స్ కోడ్ రీడ్ చేయి", "సోర్స్ కోడ్ చదువు", "నీ సోర్స్ కోడ్ చదువు",
            "సెల్ఫ్ కోడ్ రివ్యూ", "సెల్ఫ్ కోడ్ ఆడిట్", "నీ సోర్స్ చదువు", "read your own source code",
            "detect your bugs", "detect bugs in your code", "detect issues in jarvis",
            "diagnose your bugs", "diagnose your runtime errors", "నీ సమస్యలు గుర్తించు", "నీ బగ్స్ గుర్తించు",
            "నీ ఎర్రర్స్ చెక్ చేసుకో", "నీ ప్రాబ్లమ్స్ చెక్ చేసుకో")
    }

    internal fun allowedSourcePath(path: String): Boolean = path.length <= 240 &&
        (sourcePath.matches(path) || engineeringSourcePath.matches(path) || path in configPaths)

    /** Read-only review scope, including an optional exact positive line anchor. */
    internal fun allowedReviewSpec(spec: String): Boolean {
        if (spec.length !in 1..250) return false
        val path = spec.substringBefore(':')
        return allowedSourcePath(path) &&
            (spec == path || spec.substringAfter(':').matches(Regex("[1-9][0-9]{0,5}")))
    }

    internal fun isDiagnosticReview(command: String): Boolean = isSourceReviewRequest(command) &&
        listOf("bug", "problem", "issue", "error", "diagnos", "crash", "audit", "సమస్య", "ప్రాబ్లమ్",
            "బగ్", "ఎర్రర్", "లోపం", "ఆడిట్").any { normalizedReview(command).contains(it) }

    fun isUpgradeTrigger(text: String): Boolean {
        if (!SmartActionPolicy.permits(text)) return false
        if (CodingRequestPolicy.selfCodingAction(text) != null) return true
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
            evidence + "ఇది స్థానిక డయాగ్నస్టిక్ ఫలితం మాత్రమే. సోర్స్ ఆటోమేషన్ తొలగించబడింది. నమోదైన సమస్యలకు Diagnostics చూడండి."
        } else {
            val evidence = if (hasRecordedIssue) "Diagnostics contains a previously recorded issue. " else
                "No last exception is recorded; this does not prove the app is bug-free. "
            evidence + "No Evolution task has been submitted. Source automation has been removed. Review local Diagnostics for recorded errors."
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
