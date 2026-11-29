package com.example.autonomous

internal object ReleaseVersionPolicy {
    private val version = Regex("(?i)^v?([0-9]{1,9})(?:\\.([0-9]{1,9}))?(?:\\.([0-9]{1,9}))?(?:[\\s._+-].*)?$")

    private fun parts(s: String): List<Int>? =
        version.matchEntire(s.trim())?.groupValues?.drop(1)?.map { if (it.isEmpty()) 0 else it.toInt() }

    // Build tags distinguish multiple verified builds that share the human-readable version name.
    fun newerBuild(tag: String, installed: String, installedCode: Long): Boolean {
        val match = Regex("(?i)^v113-build-([1-9][0-9]{0,9})$").matchEntire(tag.trim())
        if (match != null) {
            val code = match.groupValues[1].toLong()
            return code in 122L..2100000000L && code > installedCode
        }
        return newer(tag, installed)
    }

    fun newer(tag: String, installed: String): Boolean {
        val a = parts(tag) ?: return false
        val b = parts(installed) ?: return false
        for (i in a.indices) if (a[i] != b[i]) return a[i] > b[i]
        return false
    }
}
