package com.example.ui

import java.text.Normalizer

internal object SettingsSearchPolicy {
    const val MAX_QUERY = 256
    const val UPDATE_PAGE = 6
    private val whitespace = Regex("[\\s\\p{Z}]+")

    private fun normalize(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFKC)

    internal data class Destination(val title: String, val subtitle: String, val aliases: String,
        val tab: JarvisTab, val page: Int = -1)

    internal val destinations = listOf(
        Destination("Home", "Assistant home", "orb home జార్విస్", JarvisTab.HOME),
        Destination("AI Chat", "Conversation and questions", "chat text question చాట్", JarvisTab.AI_BRAIN),
        Destination("Voice Studio", "Live voice session", "voice mic వాయిస్", JarvisTab.VOICE),
        Destination("Dashboard", "System and engine health", "dashboard health డాష్‌బోర్డ్", JarvisTab.DASHBOARD),
        Destination("Control Center", "Device quick controls", "torch volume flashlight ఫ్లాష్ లైట్", JarvisTab.CONTROL),
        Destination("Settings", "All preferences", "settings సెట్టింగ్స్", JarvisTab.SETTINGS),
        Destination("API Connections", "Provider slots", "gemini api key quota", JarvisTab.SETTINGS, 0),
        Destination("Voice & Language", "Speech preferences", "telugu english తెలుగు భాష", JarvisTab.SETTINGS, 1),
        Destination("AI Models", "Model management", "model free discovery", JarvisTab.SETTINGS, 2),
        Destination("Background Service", "Battery and service settings", "battery wake background", JarvisTab.SETTINGS, 3),
        Destination("System Permissions", "Android access", "permission accessibility camera", JarvisTab.SETTINGS, 4),
        Destination("Privacy Shield", "Local privacy and stop control", "privacy security workflow", JarvisTab.SETTINGS, 5),
        Destination("App Updates", "Builds and signed updates", "app update release upgrade", JarvisTab.SETTINGS, 6),
        Destination("Wake & Persona", "JARVIS and FRIDAY", "wake friday lock", JarvisTab.SETTINGS, 8),
        Destination("Appearance", "Rendering and animation", "orb quality gpu saver", JarvisTab.SETTINGS, 10),
        Destination("Engine Diagnostics", "Local health evidence", "diagnostic engine crash", JarvisTab.SETTINGS, 11),
        Destination("Configuration Export", "Non-secret backup", "backup file export document workspace", JarvisTab.SETTINGS, 12),
        Destination("Advanced Settings", "Optional tools and reports", "advanced reports market", JarvisTab.SETTINGS, 14),
        Destination("Advanced Tools", "IR, USB and website monitoring", "infrared usb website watch", JarvisTab.SETTINGS, 15),
        Destination("Engine Details", "Runtime diagnostics and execution", "registry gpu performance graph", JarvisTab.SETTINGS, 16)
    )

    internal fun findDestinations(query: String): List<Destination> =
        destinations.filter { matches(query, it.title, it.subtitle, it.aliases) }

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
