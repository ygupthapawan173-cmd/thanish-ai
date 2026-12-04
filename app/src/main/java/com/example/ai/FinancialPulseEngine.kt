package com.example.ai

import java.util.Locale
import kotlin.math.pow

/** Explicit local calculators; no live prices, predictions, transactions or network. */
internal object FinancialPulseEngine {
    /** Public headline subscriptions are not numeric price or investment alerts. */
    internal enum class MarketTopic(val label: String, val query: String, val terms: Set<String>) {
        GOLD("Gold", "gold price India today", setOf("gold")),
        SILVER("Silver", "silver price India today", setOf("silver")),
        FUEL("Fuel", "petrol diesel price India today", setOf("petrol", "diesel")),
        USD("USD / INR", "US dollar rupee exchange rate India today", setOf("dollar", "usd", "rupee", "inr"))
    }

    internal fun recentMarketHeadline(topic: MarketTopic, sources: List<WebSourceReference>,
        now: java.time.Instant): WebSourceReference? {
        return sources.asSequence().take(12).filter { it.provider == "Google News RSS" }
            .mapNotNull { source ->
                val uri = runCatching { java.net.URI(source.url) }.getOrNull() ?: return@mapNotNull null
                if (uri.scheme != "https" || uri.host != "news.google.com" || uri.userInfo != null ||
                    uri.port !in setOf(-1, 443) || !uri.path.orEmpty().startsWith("/rss/articles/")) return@mapNotNull null
                val words = Regex("[a-z]+").findAll(source.title.lowercase(Locale.ROOT)).map { it.value }.toSet()
                if (words.intersect(topic.terms).isEmpty() || source.title.isBlank() ||
                    com.example.security.DiagnosticRedaction.clean(source.title) != source.title) return@mapNotNull null
                val date = runCatching {
                    java.time.ZonedDateTime.parse(source.excerpt.substringAfterLast(" | Published: ", "").trim(),
                        java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME).toInstant()
                }.getOrNull() ?: return@mapNotNull null
                if (date.isAfter(now) || date.isBefore(now.minusSeconds(48L * 3600L))) return@mapNotNull null
                date to source
            }.maxByOrNull { it.first }?.second
    }

    private val command = Regex("""^(gst|gold cost|emi|sip)\s+([0-9]{1,10}(?:\.[0-9]{1,4})?)\s+([0-9]{1,10}(?:\.[0-9]{1,4})?)(?:\s+([0-9]{1,10}(?:\.[0-9]{1,4})?))?(?:\s+([0-9]{1,10}(?:\.[0-9]{1,4})?))?$""")
    private fun money(value: Double) = String.format(Locale.ROOT, "₹%.2f", value)
    /** Compare user-supplied quotes of the same item, currency and unit; never invent market rates. */
    internal fun compareQuotes(raw: String, telugu: Boolean): String? {
        val q = raw.trim()
        val prefix = Regex("(?i)^(?:compare quotes|ధరల పోలిక)\\s*:\\s*")
        if (!prefix.containsMatchIn(q)) return null
        val help = if (telugu) "ఒకే వస్తువు, యూనిట్, కరెన్సీలో 2–10 ధరలు ఇవ్వండి: compare quotes: 100, 120, 95"
            else "Supply 2–10 prices for the same item, unit and currency: compare quotes: 100, 120, 95"
        if (q.length > 250) return help
        val fields = q.replaceFirst(prefix, "").split(',').map { it.trim() }
        if (fields.size !in 2..10 || fields.any { !it.matches(Regex("[0-9]{1,10}(?:\\.[0-9]{1,4})?")) }) return help
        val amounts = fields.map { it.toBigDecimal() }
        if (amounts.any { it.signum() <= 0 }) return help
        val minimum = amounts.minOrNull() ?: return help
        val maximum = amounts.maxOrNull() ?: return help
        val best = amounts.mapIndexedNotNull { i, value -> (i+1).takeIf { value.compareTo(minimum) == 0 } }.joinToString(", ")
        fun fmt(value: java.math.BigDecimal) = value.stripTrailingZeros().toPlainString()
        return if (telugu) "మీరు ఇచ్చిన ధరల్లో తక్కువ: " + fmt(minimum) + " (ఎంపిక $best); ఎక్కువ: " + fmt(maximum) + "; తేడా: " + fmt(maximum.subtract(minimum)) + ". లైవ్ ధరలు తనిఖీ చేయలేదు."
            else "Lowest supplied quote: " + fmt(minimum) + " (option $best); highest: " + fmt(maximum) + "; spread: " + fmt(maximum.subtract(minimum)) + ". No live prices checked."
    }

    fun answer(raw: String): String? {
        if (raw.length > 150) return null
        val q = raw.trim().lowercase(Locale.ROOT).replace(Regex("^(?:calculate|compute)\\s+"), "").trimEnd('?').trim()
        val m = command.matchEntire(q) ?: return null
        val kind = m.groupValues[1]
        val a = m.groupValues[2].toDoubleOrNull() ?: return null
        val b = m.groupValues[3].toDoubleOrNull() ?: return null
        val c = m.groupValues[4].toDoubleOrNull()
        val d = m.groupValues[5].toDoubleOrNull()
        if (a <= 0.0) return "Enter a positive amount."
        return when (kind) {
            "gst" -> {
                if (c != null || d != null || b > 100.0) return "Use gst amount tax-percent (0–100)."
                "GST: ${money(a * b / 100)}; total: ${money(a * (1 + b / 100))}."
            }
            "gold cost" -> {
                if (c == null || d == null || c > 100 || d > 100 || a > 100000) return "Use gold cost grams price-per-gram wastage-percent tax-percent."
                val base = a * b
                val taxable = base * (1 + c / 100)
                "Metal: ${money(base)}; wastage: ${money(taxable - base)}; tax: ${money(taxable * d / 100)}; total: ${money(taxable * (1 + d / 100))}. Assumes tax applies to metal plus wastage; excludes other fees."
            }
            else -> {
                if (c == null || d != null || c !in 1.0..600.0 || c % 1 != 0.0 || b > 100.0) return "Use $kind amount annual-percent months (1–600)."
                val r = b / 1200
                val n = c.toInt()
                val factor = (1 + r).pow(n)
                if (kind == "emi") {
                    val monthly = if (r == 0.0) a / n else a * r / (1 - 1 / factor)
                    "Monthly EMI: ${money(monthly)}; total interest: ${money((monthly * n - a).coerceAtLeast(0.0))}. Fixed rate, excluding fees."
                } else {
                    val total = if (r == 0.0) a * n else a * (factor - 1) / r
                    "Monthly contribution: ${money(a)}; estimated value: ${money(total)}; invested: ${money(a * n)}. End-of-month contributions, hypothetical constant return, not guaranteed."
                }
            }
        }
    }
}
