package com.example.cognitive

import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * 100% Free, Zero-Billing-Risk Real-Time Search Router for JARVIS & FRIDAY.
 * 1. Open-Meteo API -> Unlimited free live weather (no API key).
 * 2. Google News Search RSS -> Unlimited free real-time news, gold/silver rates, scores (no API key).
 * 3. TinyFish TinySearch API -> 12,000 free general web searches/day (no credit card, HTTP 429 hard stop).
 * 4. Optional Self-Hosted SearXNG -> Unlimited open-source metasearch fallback.
 */
class FreeTriSourceSearchRouter(
    private val tinySearchApiKey: String = "",
    private val selfHostedSearxngUrl: String = ""
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    data class RoutedSearchBundle(
        val formattedContext: String,
        val citations: List<SearchCitation>,
        val engineUsed: String
    )

    suspend fun smartSearch(
        query: String,
        lat: Double = 16.9565,
        lon: Double = 81.1167
    ): RoutedSearchBundle = withContext(Dispatchers.IO) {
        val qLower = query.lowercase()
        val isTelugu = containsTelugu(query)

        // Route 1: Live Weather -> Open-Meteo (0 search credits used)
        if (isWeatherQuery(qLower)) {
            val weatherSummary = getOpenMeteoWeather(lat, lon)
            val citation = SearchCitation(
                title = "Open-Meteo Live Meteorological Forecast",
                url = "https://open-meteo.com/",
                snippet = weatherSummary,
                sourceEngine = "Open-Meteo"
            )
            return@withContext RoutedSearchBundle(
                formattedContext = weatherSummary,
                citations = listOf(citation),
                engineUsed = "Open-Meteo"
            )
        }

        // Route 2: Live News, Bullion (Gold/Silver), Sports, Current Affairs -> Google News Search RSS
        if (isNewsOrBullionQuery(qLower)) {
            val newsCitations = searchGoogleNewsRss(query, isTelugu)
            if (newsCitations.isNotEmpty()) {
                val contextText = newsCitations.joinToString("
") {
                    "- ${it.title} [Source: ${it.url}]"
                }
                return@withContext RoutedSearchBundle(
                    formattedContext = contextText,
                    citations = newsCitations,
                    engineUsed = "GoogleNewsRSS"
                )
            }
        }

        // Route 3: General Real-Time Web Search -> TinyFish TinySearch (12,000/day free)
        if (tinySearchApiKey.isNotBlank()) {
            val webCitations = searchTinyFish(query)
            if (webCitations.isNotEmpty()) {
                val contextText = webCitations.joinToString("
") {
                    "- ${it.title}: ${it.snippet} [Source: ${it.url}]"
                }
                return@withContext RoutedSearchBundle(
                    formattedContext = contextText,
                    citations = webCitations,
                    engineUsed = "TinySearch"
                )
            }
        }

        // Route 4: Optional Self-Hosted SearXNG
        if (selfHostedSearxngUrl.isNotBlank()) {
            val searxCitations = searchSearxng(query, isTelugu)
            if (searxCitations.isNotEmpty()) {
                val contextText = searxCitations.joinToString("
") {
                    "- ${it.title}: ${it.snippet} [Source: ${it.url}]"
                }
                return@withContext RoutedSearchBundle(
                    formattedContext = contextText,
                    citations = searxCitations,
                    engineUsed = "SearXNG"
                )
            }
        }

        // Route 5: Zero-Key Universal Fallback -> Google News Search RSS
        val fallbackNews = searchGoogleNewsRss(query, isTelugu)
        val fallbackText = if (fallbackNews.isNotEmpty()) {
            fallbackNews.joinToString("
") { "- ${it.title} [Source: ${it.url}]" }
        } else {
            "No live external results returned for: $query"
        }

        RoutedSearchBundle(
            formattedContext = fallbackText,
            citations = fallbackNews,
            engineUsed = "GoogleNewsRSS-Fallback"
        )
    }

    suspend fun getOpenMeteoWeather(lat: Double, lon: Double): String = withContext(Dispatchers.IO) {
        val url = "https://api.open-meteo.com/v1/forecast" +
            "?latitude=$lat&longitude=$lon" +
            "&current=temperature_2m,relative_humidity_2m,apparent_temperature,precipitation,wind_speed_10m" +
            "&daily=temperature_2m_max,temperature_2m_min,precipitation_probability_max" +
            "&timezone=auto&forecast_days=1"

        runCatching {
            val req = Request.Builder().url(url).get().build()
            client.newCall(req).execute().use { res ->
                val body = res.body?.string() ?: return@use "Weather data unavailable."
                val root = JSONObject(body)
                val current = root.getJSONObject("current")
                val daily = root.getJSONObject("daily")
                val temp = current.getDouble("temperature_2m")
                val feelsLike = current.getDouble("apparent_temperature")
                val humidity = current.getInt("relative_humidity_2m")
                val wind = current.getDouble("wind_speed_10m")
                val maxTemp = daily.getJSONArray("temperature_2m_max").getDouble(0)
                val minTemp = daily.getJSONArray("temperature_2m_min").getDouble(0)
                val rainProb = daily.getJSONArray("precipitation_probability_max").getInt(0)

                "Current Temperature: ${temp}°C (Feels like ${feelsLike}°C), " +
                    "Today High/Low: ${maxTemp}°C / ${minTemp}°C, " +
                    "Humidity: ${humidity}%, Rain Probability: ${rainProb}%, Wind: ${wind} km/h."
            }
        }.getOrElse { "Unable to reach Open-Meteo weather service." }
    }

    suspend fun searchGoogleNewsRss(query: String, isTelugu: Boolean): List<SearchCitation> =
        withContext(Dispatchers.IO) {
            val encoded = URLEncoder.encode(query, "UTF-8")
            val url = if (isTelugu) {
                "https://news.google.com/rss/search?q=$encoded&hl=te&gl=IN&ceid=IN:te"
            } else {
                "https://news.google.com/rss/search?q=$encoded&hl=en-IN&gl=IN&ceid=IN:en"
            }

            runCatching {
                val req = Request.Builder().url(url).get().build()
                client.newCall(req).execute().use { res ->
                    if (!res.isSuccessful) return@use emptyList()
                    val xml = res.body?.string() ?: return@use emptyList()
                    parseRssXml(xml, maxItems = 5)
                }
            }.getOrDefault(emptyList())
        }

    suspend fun searchTinyFish(query: String): List<SearchCitation> = withContext(Dispatchers.IO) {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val url = "https://api.search.tinyfish.ai?q=$encoded&limit=5"

        runCatching {
            val req = Request.Builder()
                .url(url)
                .header("X-API-Key", tinySearchApiKey)
                .get()
                .build()

            client.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@use emptyList()
                val body = res.body?.string() ?: return@use emptyList()
                val items = JSONObject(body).optJSONArray("results") ?: return@use emptyList()
                val list = mutableListOf<SearchCitation>()
                for (i in 0 until minOf(items.length(), 5)) {
                    val obj = items.getJSONObject(i)
                    val title = obj.optString("title")
                    val link = obj.optString("url")
                    val snippet = obj.optString("snippet", obj.optString("description", ""))
                    if (title.isNotBlank() && link.isNotBlank()) {
                        list.add(SearchCitation(title, link, snippet, "TinySearch"))
                    }
                }
                list
            }
        }.getOrDefault(emptyList())
    }

    suspend fun searchSearxng(query: String, isTelugu: Boolean): List<SearchCitation> =
        withContext(Dispatchers.IO) {
            val encoded = URLEncoder.encode(query, "UTF-8")
            val lang = if (isTelugu) "te-IN" else "en-IN"
            val baseUrl = selfHostedSearxngUrl.trimEnd('/')
            val url = "$baseUrl/search?q=$encoded&format=json&language=$lang"

            runCatching {
                val req = Request.Builder()
                    .url(url)
                    .header("X-Forwarded-For", "127.0.0.1")
                    .get()
                    .build()

                client.newCall(req).execute().use { res ->
                    if (!res.isSuccessful) return@use emptyList()
                    val body = res.body?.string() ?: return@use emptyList()
                    val items = JSONObject(body).optJSONArray("results") ?: return@use emptyList()
                    val list = mutableListOf<SearchCitation>()
                    for (i in 0 until minOf(items.length(), 5)) {
                        val obj = items.getJSONObject(i)
                        val title = obj.optString("title")
                        val link = obj.optString("url")
                        val snippet = obj.optString("content")
                        if (title.isNotBlank() && link.isNotBlank()) {
                            list.add(SearchCitation(title, link, snippet, "SearXNG"))
                        }
                    }
                    list
                }
            }.getOrDefault(emptyList())
        }

    private fun parseRssXml(xml: String, maxItems: Int): List<SearchCitation> {
        val parser = Xml.newPullParser()
        parser.setInput(StringReader(xml))
        val results = mutableListOf<SearchCitation>()
        var insideItem = false
        var title = ""
        var link = ""
        var pubDate = ""

        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT && results.size < maxItems) {
            val tagName = parser.name
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    when {
                        tagName == "item" -> insideItem = true
                        insideItem && tagName == "title" -> title = parser.nextText()
                        insideItem && tagName == "link" -> link = parser.nextText()
                        insideItem && tagName == "pubDate" -> pubDate = parser.nextText()
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (tagName == "item" && insideItem) {
                        if (title.isNotBlank() && link.isNotBlank()) {
                            results.add(
                                SearchCitation(
                                    title = title,
                                    url = link,
                                    snippet = pubDate,
                                    sourceEngine = "GoogleNewsRSS"
                                )
                            )
                        }
                        insideItem = false
                        title = ""
                        link = ""
                        pubDate = ""
                    }
                }
            }
            eventType = parser.next()
        }
        return results
    }

    private fun isWeatherQuery(q: String): Boolean {
        val keys = listOf("weather", "temperature", "rain", "forecast", "వాతావరణం", "వర్షం", "ఎండ", "ఉష్ణోగ్రత")
        return keys.any { q.contains(it) }
    }

    private fun isNewsOrBullionQuery(q: String): Boolean {
        val keys = listOf(
            "gold", "silver", "rate", "price", "news", "headline", "cricket", "score", "election",
            "బంగారం", "వెండి", "ధర", "వార్తలు", "న్యూస్", "స్కోర్"
        )
        return keys.any { q.contains(it) }
    }

    private fun containsTelugu(text: String): Boolean = text.any { it in '\u0C00'..'\u0C7F' }
}
