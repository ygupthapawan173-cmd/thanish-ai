package com.example.autonomous

internal object ReleaseVersionPolicy {
    private val version = Regex("(?i)^v?([0-9]{1,9})(?:\\.([0-9]{1,9}))?(?:\\.([0-9]{1,9}))?(?:[\\s._+-].*)?$")

    private fun parts(s: String): List<Int>? =
        version.matchEntire(s.trim())?.groupValues?.drop(1)?.map { if (it.isEmpty()) 0 else it.toInt() }

    /** Separate channel: never infer an APK version from a workflow run on another branch. */
    fun omegaBuildCode(tag: String): Long? =
        Regex("(?i)^v1000-build-([1-9][0-9]{0,9})$").matchEntire(tag.trim())
            ?.groupValues?.get(1)?.toLongOrNull()?.takeIf { it in 1001L..2100000000L }

    // Build tags distinguish multiple verified builds that share the human-readable version name.
    fun newerBuild(tag: String, installed: String, installedCode: Long): Boolean {
        if (installed.startsWith("V1000.", ignoreCase = true) || tag.startsWith("v1000-build-", ignoreCase = true))
            return omegaBuildCode(tag)?.let { it > installedCode } == true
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
