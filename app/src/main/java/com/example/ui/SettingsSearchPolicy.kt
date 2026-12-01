package com.example.ui

internal object SettingsSearchPolicy {
    const val MAX_QUERY = 256
    const val UPDATE_PAGE = 6

    // Centre dock position is an action; it is never selected as a destination.
    fun dockIndex(tab: JarvisTab, page: Int): Int = when (tab) {
        JarvisTab.HOME -> 0
        JarvisTab.AI_BRAIN -> 1
        JarvisTab.SETTINGS -> if (page == UPDATE_PAGE) 4 else 3
        else -> 3
    }
    fun matches(query: String, title: String, description: String, aliases: String): Boolean {
        val text = "$title $description $aliases"
        return query.take(MAX_QUERY).trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.all { text.contains(it, ignoreCase = true) }
    }
}
