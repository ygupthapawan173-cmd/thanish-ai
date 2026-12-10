package com.example.ai

/** Bounded keyword bridge; reject unknown script instead of dropping facts or names. */
internal object OmniWebSwarmEngine {
    private val terms = linkedMapOf(
        "ఆంధ్రప్రదేశ్" to "Andhra Pradesh", "ఆంధ్ర ప్రదేశ్" to "Andhra Pradesh", "విజయవాడ" to "Vijayawada",
        "హైదరాబాద్" to "Hyderabad", "తెలంగాణ" to "Telangana", "విశాఖపట్నం" to "Visakhapatnam",
        "తిరుపతి" to "Tirupati", "గుంటూరు" to "Guntur", "భారతదేశం" to "India", "భారతదేశ" to "India",
        "భారత్" to "India", "ఇండియా" to "India", "అమెరికా" to "USA", "రూపాయలు" to "INR",
        "ఈ రోజు" to "today", "ఈరోజు" to "today", "నేటి" to "today", "తాజా" to "latest",
        "రేపు" to "tomorrow", "నిన్న" to "yesterday", "ఇప్పుడు" to "now", "ధరలు" to "prices",
        "ధర" to "price", "రేటు" to "price", "రేట్" to "price", "వార్తలు" to "news",
        "బంగారం" to "gold", "గోల్డు" to "gold", "గోల్డ్" to "gold", "వెండి" to "silver",
        "పెట్రోలు" to "petrol", "పెట్రోల్" to "petrol", "డీజిలు" to "diesel", "డీజిల్" to "diesel",
        "డాలరు" to "dollar", "డాలర్" to "dollar", "వాతావరణం" to "weather", "వర్షం" to "rain",
        "ఉష్ణోగ్రత" to "temperature", "క్రికెట్" to "cricket", "స్కోర్" to "score", "ఎన్నికలు" to "election",
        "క్యారెట్లు" to "karat", "క్యారెట్ల" to "karat", "క్యారెట్స్" to "karat", "క్యారెట్" to "karat", "కారెట్ల" to "karat", "ప్రైస్" to "price", "లైవ్" to "live", "ప్రెసెంట్" to "current", "గ్రాములు" to "grams", "గ్రాము" to "gram",
        "ఎంత ఉంది" to "how much", "ఎంత ఉన్నది" to "how much", "ఎంత ఉందో" to "how much", "ఎలా ఉంది" to "how",
        "ఈ రోజు ఉదయం" to "this morning", "ప్రస్తుతం" to "current", "లేటెస్ట్" to "latest", "ప్రస్తుత" to "current", "నేడు" to "today",
        "న్యూస్" to "news", "వెదర్" to "weather", "స్కోరు" to "score", "రేట్లు" to "prices",
        "చెప్పగలవా" to "", "చెప్పగలరా" to "",
        "ఎంత" to "how much", "ఎక్కడ" to "where", "ఎప్పుడు" to "when", "ఎందుకు" to "why",
        "ఎవరు" to "who", "ఏమిటి" to "what", "ఏంటి" to "what", "ఎలా" to "how",
        "లేదు" to "not", "కాదు" to "not", "లో" to "in", "కి" to "to", "గురించి" to "about",
        "సెర్చ్ చేసి చెప్పు" to "", "సెర్చ్ చేయి" to "", "వెతికి చెప్పు" to "", "చెప్పండి" to "",
        "చెప్పు" to "", "నాకు" to "", "మాకు" to ""
    )
    private val tokens = Regex(terms.keys.sortedByDescending { it.length }.joinToString("|") { Regex.escape(it) })
    private val telugu = Regex("[\\u0C00-\\u0C7F]")
    private val knownLocations = "Andhra Pradesh|Vijayawada|Hyderabad|Telangana|Visakhapatnam|Tirupati|Guntur|India|USA"
    private val locationFirst = Regex("(?i)^($knownLocations)\\s+(?:in|lo)\\s+(.+)$")
    private val purity = Regex("(?i)\\b(18|22|24)\\s*(?:karat|carat|kt)\\b")
    fun englishIndexQuery(normalized: String): String? {
        if (normalized.length !in 3..400) return null
        if (normalized.any { it.isISOControl() && !it.isWhitespace() }) return null
        val bridged = tokens.replace(normalized.replace("\u200C", "").replace("\u200D", "")) { " " + terms.getValue(it.value) + " " }
            .replace(Regex("\\s+"), " ").trim()
        if (bridged.length !in 3..400 || telugu.containsMatchIn(bridged) || bridged.none { it.isLetter() }) return null
        val scoped = locationFirst.matchEntire(bridged)?.let { m ->
            m.groupValues[2].trim().replace(Regex("(?i)\\s+how much[?]?$"), "") + " in " + m.groupValues[1]
        } ?: bridged
        return purity.replace(scoped) { it.groupValues[1] + "k" }.takeIf { it.length in 3..400 }
    }
}
