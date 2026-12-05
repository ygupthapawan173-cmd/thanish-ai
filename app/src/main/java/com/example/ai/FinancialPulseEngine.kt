package com.example.ai

import java.util.Locale
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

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
    private val hundred = BigDecimal("100")
    private val monthsPercent = BigDecimal("1200")
    private val precision = MathContext.DECIMAL128
    private fun money(value: BigDecimal) = "₹" + value.setScale(2, RoundingMode.HALF_UP).toPlainString()
    private fun percentage(rate: BigDecimal) = rate.divide(hundred)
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
        val a = m.groupValues[2].toBigDecimalOrNull() ?: return null
        val b = m.groupValues[3].toBigDecimalOrNull() ?: return null
        val c = m.groupValues[4].toBigDecimalOrNull()
        val d = m.groupValues[5].toBigDecimalOrNull()
        if (a.signum() <= 0) return "Enter a positive amount."
        return when (kind) {
            "gst" -> {
                if (c != null || d != null || b > hundred) return "Use gst amount tax-percent (0–100)."
                val tax = a.multiply(percentage(b))
                "GST: ${money(tax)}; total: ${money(a.add(tax))}."
            }
            "gold cost" -> {
                if (c == null || d == null || c > hundred || d > hundred || a > BigDecimal("100000"))
                    return "Use gold cost grams price-per-gram wastage-percent tax-percent."
                val base = a.multiply(b)
                val wastage = base.multiply(percentage(c))
                val taxable = base.add(wastage)
                val tax = taxable.multiply(percentage(d))
                "Metal: ${money(base)}; wastage: ${money(wastage)}; tax: ${money(tax)}; total: ${money(taxable.add(tax))}. Assumes tax applies to metal plus wastage; excludes other fees."
            }
            else -> {
                if (c == null || d != null || c < BigDecimal.ONE || c > BigDecimal("600") ||
                    c.stripTrailingZeros().scale() > 0 || b > hundred)
                    return "Use $kind amount annual-percent months (1–600)."
                val r = b.divide(monthsPercent, precision)
                val n = c.toInt()
                val months = BigDecimal.valueOf(n.toLong())
                val factor = BigDecimal.ONE.add(r, precision).pow(n, precision)
                val growth = factor.subtract(BigDecimal.ONE)
                if (kind == "emi") {
                    val monthly = if (r.signum() == 0) a.divide(months, precision)
                        else a.multiply(r, precision).multiply(factor, precision).divide(growth, precision)
                    val interest = monthly.multiply(months, precision).subtract(a).max(BigDecimal.ZERO)
                    "Monthly EMI: ${money(monthly)}; total interest: ${money(interest)}. Fixed rate, excluding fees."
                } else {
                    val total = if (r.signum() == 0) a.multiply(months)
                        else a.multiply(growth, precision).divide(r, precision)
                    "Monthly contribution: ${money(a)}; estimated value: ${money(total)}; invested: ${money(a.multiply(months))}. End-of-month contributions, hypothetical constant return, not guaranteed."
                }
            }
        }
    }
}
