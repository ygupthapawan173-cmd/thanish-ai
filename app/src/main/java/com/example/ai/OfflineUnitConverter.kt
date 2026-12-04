package com.example.ai

import java.util.Locale
import java.math.BigDecimal
import java.math.MathContext

/** Deterministic offline conversions; no network or model. */
object OfflineUnitConverter {
    private data class UnitDef(val dimension: String, val factor: String)
    private val units = mapOf(
        "mm" to UnitDef("length", "0.001"), "cm" to UnitDef("length", "0.01"), "m" to UnitDef("length", "1"), "km" to UnitDef("length", "1000"),
        "in" to UnitDef("length", "0.0254"), "ft" to UnitDef("length", "0.3048"), "mi" to UnitDef("length", "1609.344"),
        "mg" to UnitDef("mass", "0.001"), "g" to UnitDef("mass", "1"), "kg" to UnitDef("mass", "1000"), "lb" to UnitDef("mass", "453.59237"),
        "ml" to UnitDef("volume", "1"), "l" to UnitDef("volume", "1000"),
        "sec" to UnitDef("time", "1"), "min" to UnitDef("time", "60"), "hr" to UnitDef("time", "3600"))
    private val pattern = Regex("^(?:convert\\s+)?([+-]?\\d{1,15}(?:\\.\\d{1,12})?)\\s*([a-z]+)\\s+(?:to|in|లోకి)\\s+([a-z]+)\\s*\\??$")
    /** Small, explicit offline reference dictionary; not open-domain knowledge. */
    internal fun referenceAnswer(raw: String, telugu: Boolean): String? {
        if (raw.length > 180) return null
        val q = raw.trim().lowercase(Locale.ROOT).trimEnd('?', '.', '!').trim()
        val key = when (q) {
            "offline what is a prime number", "ఆఫ్‌లైన్ ప్రధాన సంఖ్య" -> 1
            "offline what is photosynthesis", "ఆఫ్‌లైన్ కిరణజన్య సంయోగక్రియ" -> 2
            "offline what is gravity", "ఆఫ్‌లైన్ గురుత్వాకర్షణ" -> 3
            "offline what is a byte", "ఆఫ్‌లైన్ బైట్" -> 4
            "offline what is the pythagorean theorem", "ఆఫ్‌లైన్ పైథాగరస్ సిద్ధాంతం" -> 5
            "offline what is the water cycle", "ఆఫ్‌లైన్ నీటి చక్రం" -> 6
            else -> return null
        }
        return if (telugu) when (key) {
            1 -> "1 కంటే పెద్దదై, 1 మరియు తనతో మాత్రమే నిశ్శేషంగా భాగించబడే సహజ సంఖ్య ప్రధాన సంఖ్య."
            2 -> "కాంతి శక్తిని ఉపయోగించి మొక్కలు, శైవలాలు తదితర జీవులు చక్కెరలను తయారు చేసే ప్రక్రియ కిరణజన్య సంయోగక్రియ."
            3 -> "ద్రవ్యరాశి ఉన్న వస్తువుల మధ్య ఆకర్షణకు సంబంధించిన ప్రకృతి దృగ్విషయం గురుత్వాకర్షణ."
            4 -> "ఒక బైట్ సాధారణంగా ఎనిమిది బిట్లు."
            5 -> "లంబకోణ త్రిభుజంలో కర్ణం వర్గం మిగిలిన రెండు భుజాల వర్గాల మొత్తానికి సమానం."
            else -> "నీరు ఆవిరై, ఘనీభవించి, వర్షం వంటి అవపాతం ద్వారా భూమికి తిరిగి వచ్చే చక్రం."
        } else when (key) {
            1 -> "A prime number is an integer greater than one with exactly two positive divisors: one and itself."
            2 -> "Photosynthesis uses light energy to make organic compounds, such as sugars, in plants, algae and some bacteria."
            3 -> "Gravity is the phenomenon by which objects with mass attract one another."
            4 -> "A byte conventionally contains eight bits."
            5 -> "In a right triangle, the square of the hypotenuse equals the sum of the squares of the other two sides."
            else -> "The water cycle moves water through evaporation, condensation, precipitation and collection."
        }
    }

    /** Bounded arithmetic and unit conversion only: no model, no code evaluation. */
    fun answer(input: String): String? {
        convert(input)?.let { return it }
        if (input.length > 120) return null
        val raw = input.trim().lowercase(Locale.ROOT)
        val q = raw.replace(Regex("^(?:calculate|compute|what is)\\s+"), "").trimEnd('?').trim()
        val m = Regex("""^([+-]?\d{1,15}(?:\.\d{1,12})?)\s*([+*/×÷−-])\s*([+-]?\d{1,15}(?:\.\d{1,12})?)$""").matchEntire(q) ?: return null
        if (raw == q && m.groupValues[2] == "-" && !q.contains(" ")) return null
        val left = BigDecimal(m.groupValues[1])
        val right = BigDecimal(m.groupValues[3])
        val value = when (m.groupValues[2]) {
            "+" -> left.add(right)
            "-", "−" -> left.subtract(right)
            "*", "×" -> left.multiply(right)
            "/", "÷" -> if (right.signum() == 0) return "Division by zero is undefined." else left.divide(right, MathContext.DECIMAL64)
            else -> return null
        }
        return q + " = " + value.stripTrailingZeros().toPlainString()
    }

    fun convert(input: String): String? {
        if (input.length > 120) return null
        val m = pattern.matchEntire(input.trim().lowercase(Locale.ROOT)) ?: return null
        val (amount, from, to) = m.destructured
        val source = units[from] ?: return null
        val dest = units[to] ?: return null
        if (source.dimension != dest.dimension) return null
        val result = BigDecimal(amount).multiply(BigDecimal(source.factor)).divide(BigDecimal(dest.factor), MathContext.DECIMAL64).stripTrailingZeros().toPlainString()
        return "$amount $from ≈ $result $to"
    }
}
