package com.example.ai

import java.net.URI
import java.util.Locale

/** Offline, user-invoked heuristic. No URL fetch, secret storage, telemetry or breach claim. */
internal object CyberSentinelEngine {
    private val prefix = Regex("""(?i)^(?:check scam|check phishing|scam check|check link|లింక్ చెక్|స్కామ్ చెక్|మోసం చెక్)\s*:\s*""")
    private val signals = Regex("""(?i)\b(?:otp|password|passcode|urgent|verify account|gift card|remote access|screen sharing|refund fee|seed phrase|private key|kyc update)\b|ఓటీపీ|పాస్‌వర్డ్|పాస్వర్డ్|బహుమతి|తక్షణమే""")
    private val url = Regex("""(?i)https?://[^\s<>"']+""")
    /** Narrow notification warning: require a link and a suspicious signal. No storage or upload. */
    internal fun notificationRisk(title: String, body: String): Boolean {
        val text = title.take(200) + " " + body.take(2000)
        return url.containsMatchIn(text) && (signals.containsMatchIn(text) || suspiciousLink(text))
    }

    private fun suspiciousLink(text: String): Boolean =
        url.findAll(text).take(20).any { match ->
            val uri = runCatching { URI(match.value.trimEnd('.', ',', ')')) }.getOrNull()
            val host = uri?.host.orEmpty().lowercase(Locale.ROOT)
            uri == null || !uri.scheme.equals("https", ignoreCase = true) || uri.userInfo != null || host.isBlank() ||
                uri.port !in setOf(-1, 443) || host.contains(':') ||
                host.split('.').any { it.startsWith("xn--") } || host.matches(Regex("[0-9.]+")) ||
                host in setOf("bit.ly", "tinyurl.com", "t.co")
        }

    fun answer(raw: String, locale: String): String? {
        val te = locale == "te-IN"
        val q = raw.trim()
        if (q.lowercase(Locale.ROOT) in setOf("breach checklist", "data breach checklist", "డేటా లీక్ చెక్‌లిస్ట్")) {
            return if (te) "ఖాతా పాస్‌వర్డ్ మార్చండి, ఇతర సెషన్లు తొలగించండి, రెండు దశల ధృవీకరణ ఆన్ చేయండి, అధికారిక సేవలో లీక్ నోటీసు చూడండి. లీక్ జరిగిందని నేను ధృవీకరించలేదు."
                else "Change affected passwords, revoke sessions, enable MFA, and check official breach notices. No breach lookup was performed."
        }
        if (!prefix.containsMatchIn(q)) return null
        val text = q.replaceFirst(prefix, "")
        if (text.isBlank() || text.length > 2000) return if (te) "చెక్ చేయాల్సిన టెక్స్ట్ ఇవ్వండి (గరిష్ఠం 2000 అక్షరాలు)." else "Provide text to check (up to 2000 characters)."
        val suspiciousUrl = suspiciousLink(text)
        val risk = suspiciousUrl || signals.containsMatchIn(text)
        return if (te) (if (risk) "మోసానికి సంబంధించిన హెచ్చరిక సంకేతాలు కనిపించాయి. " else "సాధారణ హెచ్చరిక సంకేతాలు కనిపించలేదు; ఇది సురక్షితం అనే నిర్ధారణ కాదు. ") +
            "లింక్ తెరవకుండా అధికారిక యాప్‌లో తనిఖీ చేయండి. ఓటీపీ లేదా పాస్‌వర్డ్ ఇవ్వకండి. ఆన్‌లైన్ పరిశీలన జరగలేదు."
        else (if (risk) "Scam warning signs detected. " else "No common warning signs detected; this does not establish safety. ") +
            "Verify via the official app or website independently. Never share passwords or OTPs. No online scan was performed."
    }
}
