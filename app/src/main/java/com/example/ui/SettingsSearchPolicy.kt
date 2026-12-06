package com.example.ui

import java.text.Normalizer

internal object SettingsSearchPolicy {
    const val MAX_QUERY = 256
    const val UPDATE_PAGE = 6
    private val whitespace = Regex("[\\s\\p{Z}]+")

    private fun normalize(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFKC)

    // Centre dock position is an action; it is never selected as a destination.
    fun dockIndex(tab: JarvisTab, page: Int): Int = when (tab) {
        JarvisTab.HOME -> 0
        JarvisTab.AI_BRAIN -> 1
        JarvisTab.SETTINGS -> 4
        else -> 3
    }
    fun matches(query: String, title: String, description: String, aliases: String): Boolean {
        val text = normalize("$title $description $aliases")
        return whitespace.split(normalize(query.take(MAX_QUERY)).trim()).asSequence()
            .filter { it.isNotEmpty() }
            .all { text.contains(it, ignoreCase = true) }
    }
}
