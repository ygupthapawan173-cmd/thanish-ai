package com.example.cognitive

data class RoutedSearchBundle(val query: String, val formattedContext: String, val citations: List<SearchCitation>, val engineUsed: String) {
    val contextText: String get() = formattedContext
    val engineSummary: String get() = engineUsed
}

class FreeTriSourceSearchRouter {
    suspend fun smartSearch(query: String, lat: Double = 16.9565, lon: Double = 81.1167): RoutedSearchBundle {
        val q = query.trim().take(240)
        return RoutedSearchBundle(q, "No live evidence: use the app’s verified search pipeline.", emptyList(), "UNAVAILABLE")
    }
    companion object {
        suspend fun routeFreeSearch(query: String, lat: Double = 16.9565, lon: Double = 81.1167): RoutedSearchBundle = FreeTriSourceSearchRouter().smartSearch(query, lat, lon)
    }
}
