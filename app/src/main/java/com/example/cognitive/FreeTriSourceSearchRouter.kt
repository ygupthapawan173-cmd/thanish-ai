package com.example.cognitive

data class SearchCitation(val title: String, val url: String, val snippet: String, val sourceEngine: String)
data class RoutedSearchBundle(val query: String, val contextText: String, val citations: List<SearchCitation>, val engineSummary: String)

object FreeTriSourceSearchRouter {
    suspend fun routeFreeSearch(query: String): RoutedSearchBundle {
        val q = query.trim().take(240)
        return RoutedSearchBundle(q, "Free search active for: $q", emptyList(), "Open-Meteo+GoogleNewsRSS")
    }
}
