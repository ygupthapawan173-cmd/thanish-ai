package com.example.ai

import java.time.LocalDate
import java.util.Locale

/** Private daily INR totals. Storage must encrypt, authenticate and commit atomically. */
internal class VoiceExpenseLedger(private val store: Store) {
    interface Store {
        fun load(): String?
        fun save(value: String): Boolean
    }
    private data class Entry(val date: LocalDate, val category: String, val paise: Long, val count: Int)
    companion object {
        private val lock = Any()
        private val add = Regex("""(?i)^(?:expense|ఖర్చు)\s+([0-9]{1,8}(?:\.[0-9]{1,2})?)\s+([\p{L}\p{M}]+)$""")
        private val categories = mapOf("food" to "food", "ఆహారం" to "food", "travel" to "travel", "ప్రయాణం" to "travel", "fuel" to "fuel", "ఇంధనం" to "fuel", "shopping" to "shopping", "షాపింగ్" to "shopping", "health" to "health", "ఆరోగ్యం" to "health", "bills" to "bills", "బిల్లులు" to "bills", "other" to "other", "ఇతర" to "other")
        private val summary = setOf("today expenses", "today's expenses", "daily expenses", "ఈరోజు ఖర్చులు", "నేటి ఖర్చులు")
        private fun clean(raw: String) = raw.trim().lowercase(Locale.ROOT).trimEnd('?', '.', '!').trim()
        fun isRequest(raw: String): Boolean {
            val q = clean(raw)
            return q in summary || q.startsWith("expense ") || q.startsWith("ఖర్చు ")
        }
        private fun money(paise: Long) = String.format(Locale.ROOT, "₹%d.%02d", paise / 100, paise % 100)
    }
    fun answer(raw: String, today: LocalDate, telugu: Boolean, authorized: () -> Boolean): String? {
        if (!isRequest(raw)) return null
        fun denied() = if (telugu) "వ్యక్తిగత ఖర్చుల కోసం ఫోన్ అన్‌లాక్ చేసి JARVIS తెరవండి." else "Open unlocked JARVIS to access your private expenses."
        fun failed() = if (telugu) "ఖర్చుల నిల్వ అందుబాటులో లేదు. ఏ మార్పూ చేయలేదు." else "Expense storage unavailable; no change confirmed."
        return synchronized(lock) {
            if (!authorized()) return@synchronized denied()
            try {
                val q = clean(raw)
                val entries = decode(store.load().orEmpty()).filter { !it.date.isBefore(today.minusDays(89)) }.toMutableList()
                if (!authorized()) return@synchronized denied()
                if (q in summary) {
                    val rows = entries.filter { it.date == today }
                    val total = rows.sumOf { it.paise }
                    val count = rows.sumOf { it.count }
                    return@synchronized if (telugu) "ఈరోజు ఖర్చు: ${money(total)}; $count నమోదులు." else "Today's expenses: ${money(total)} across $count entries."
                }
                val match = add.matchEntire(q)
                val category = match?.groupValues?.get(2)?.let(categories::get)
                val amount = match?.groupValues?.get(1)?.toBigDecimalOrNull()?.movePointRight(2)?.longValueExact()
                if (category == null || amount == null || amount !in 1L..9_999_999_999L) {
                    return@synchronized if (telugu) "ఉదాహరణ: ఖర్చు 250 ఆహారం. విభాగాలు: food, travel, fuel, shopping, health, bills, other." else "Use expense 250 food. Categories: food, travel, fuel, shopping, health, bills, other."
                }
                val index = entries.indexOfFirst { it.date == today && it.category == category }
                val old = entries.getOrNull(index)
                val updated = Entry(today, category, (old?.paise ?: 0L) + amount, (old?.count ?: 0) + 1)
                if (updated.paise > 999_999_999_999L || updated.count > 10_000 || (index < 0 && entries.size >= 630)) return@synchronized failed()
                if (index >= 0) entries[index] = updated else entries.add(updated)
                if (!authorized()) return@synchronized denied()
                if (!store.save(entries.joinToString("\n") { "${it.date}|${it.category}|${it.paise}|${it.count}" })) return@synchronized failed()
                val total = entries.filter { it.date == today }.sumOf { it.paise }
                if (telugu) "${money(amount)} ఖర్చు నమోదు చేశాను. ఈరోజు మొత్తం ${money(total)}." else "Recorded ${money(amount)} for $category. Today's total: ${money(total)}."
            } catch (_: Exception) { failed() }
        }
    }
    /** User-initiated export only; never routed through AI or spoken replies. */
    fun exportCsv(today: LocalDate, authorized: () -> Boolean): String? = synchronized(lock) {
        if (!authorized()) return@synchronized null
        try {
            val rows = decode(store.load().orEmpty())
                .filter { it.date in today.minusDays(89)..today }
                .sortedWith(compareBy<Entry> { it.date }.thenBy { it.category })
            if (!authorized()) return@synchronized null
            buildString {
                append("date,category,amount_inr,entry_count\n")
                rows.forEach { row ->
                    append(row.date).append(',').append(row.category).append(',')
                    append(java.math.BigDecimal.valueOf(row.paise, 2).toPlainString())
                    append(',').append(row.count).append('\n')
                }
            }
        } catch (_: Exception) { null }
    }

    private fun decode(raw: String): List<Entry> {
        require(raw.length <= 100_000)
        if (raw.isBlank()) return emptyList()
        val rows = raw.lineSequence().map { line ->
            val fields = line.split('|')
            require(fields.size == 4 && fields[1] in categories.values)
            val row = Entry(LocalDate.parse(fields[0]), fields[1], fields[2].toLong(), fields[3].toInt())
            require(row.paise in 1L..999_999_999_999L && row.count in 1..10_000)
            row
        }.toList()
        require(rows.size <= 630 && rows.distinctBy { it.date to it.category }.size == rows.size)
        return rows
    }
}
