package com.example.autonomous

internal object UpdateTransferPolicy {
    const val MAX_APK_BYTES = 512L * 1024 * 1024
    private const val STALE_UPDATE_AGE_MS = 7L * 24L * 60L * 60L * 1000L

    /** Android may expose the app cache through a platform path alias. Trust only
     * its canonical root, never a redirected updates directory or APK descendant. */
    internal fun updateDirectory(cacheDir: java.io.File): java.io.File {
        val root = cacheDir.canonicalFile
        require(root.isDirectory) { "App cache directory unavailable" }
        val dir = java.io.File(root, "updates")
        require(dir.canonicalFile == dir) { "Unsafe update directory" }
        check(dir.isDirectory || dir.mkdirs() || dir.isDirectory) { "Update directory unavailable" }
        require(dir.canonicalFile == dir && dir.isDirectory) { "Unsafe update directory" }
        return dir
    }

    /** Distinguish a recoverable missing file from a path that must be rejected. */
    internal class MissingUpdateApk : IllegalArgumentException("Downloaded APK missing; fresh download required")

    internal fun verifiedApkPath(cacheDir: java.io.File, candidate: java.io.File): java.io.File {
        val dir = java.io.File(cacheDir.canonicalFile, "updates")
        val supplied = candidate.absoluteFile
        require(dir.canonicalFile == dir &&
            (supplied.parentFile == dir || supplied.parentFile == java.io.File(cacheDir.absoluteFile, "updates")) &&
            supplied.name.startsWith("infinity-update-") && supplied.name.endsWith(".apk")) {
            "APK outside private update directory"
        }
        val expected = java.io.File(dir, supplied.name)
        require(supplied.canonicalFile == expected && expected.canonicalFile == expected) {
            "Unsafe APK path"
        }
        if (!dir.exists() || !supplied.exists()) throw MissingUpdateApk()
        require(dir.isDirectory && supplied.isFile) { "Unsafe APK path: not a regular file" }
        return expected
    }
    internal fun recoverMissingApk(error: Throwable, candidate: java.io.File): Boolean =
        error is MissingUpdateApk || (error is java.io.FileNotFoundException && !candidate.exists())

    fun staleUpdateFile(name: String, modifiedMs: Long, nowMs: Long): Boolean =
        name.startsWith("infinity-update-") && (name.endsWith(".apk") || name.endsWith(".jdp.gz")) &&
            modifiedMs > 0L && nowMs >= modifiedMs && nowMs - modifiedMs >= STALE_UPDATE_AGE_MS
    // Only own stale APKs are eligible, never arbitrary files, active downloads or models.
    fun pruneStaleUpdates(cacheDir: java.io.File, nowMs: Long = System.currentTimeMillis()): Int {
        val dir = java.io.File(cacheDir, "updates")
        if (!dir.isDirectory || dir.canonicalFile != java.io.File(cacheDir.canonicalFile, "updates")) return 0
        return dir.listFiles().orEmpty().take(4096).count { file ->
            runCatching {
                file.isFile && file.canonicalFile == java.io.File(dir.canonicalFile, file.name) &&
                    staleUpdateFile(file.name, file.lastModified(), nowMs) && file.delete()
            }.getOrDefault(false)
        }
    }
    const val NORMAL_CACHE_LIMIT_BYTES = 50L * 1024 * 1024
    const val IDLE_CACHE_TARGET_BYTES = 10L * 1024 * 1024
    private const val STALE_AUDIO_AGE_MS = 10L * 60L * 1000L
    private const val PRESSURE_AUDIO_GRACE_MS = 30_000L
    const val MAX_VOICE_SCRATCH_BYTES = 8_000_000L
    private val activeVoiceScratch = mutableSetOf<java.io.File>()

    /** Reserve bounded headroom for each local synthesizer. Never evict an active file. */
    @Synchronized
    fun createVoiceScratch(cacheDir: java.io.File): java.io.File {
        val root = cacheDir.canonicalFile
        check(root.isDirectory || root.mkdirs()) { "Voice cache directory unavailable" }
        val reserved = activeVoiceScratch.count { it.parentFile == root }.toLong() * MAX_VOICE_SCRATCH_BYTES
        check(reserved <= NORMAL_CACHE_LIMIT_BYTES - MAX_VOICE_SCRATCH_BYTES) { "Voice cache reservations exhausted" }
        val snapshot = maintainCache(root, reserveBytes = reserved + MAX_VOICE_SCRATCH_BYTES)
        check(snapshot.scanComplete &&
            snapshot.normalBytes <= NORMAL_CACHE_LIMIT_BYTES - reserved - MAX_VOICE_SCRATCH_BYTES) {
            "Voice cache budget exhausted; protected files retained"
        }
        return java.io.File.createTempFile("system-voice-", ".wav", root).also { activeVoiceScratch.add(it) }
    }

    @Synchronized
    fun releaseVoiceScratch(file: java.io.File) {
        if (activeVoiceScratch.remove(file)) {
            // A replaced or redirected scratch path is not owned audio.
            if (runCatching { file.canonicalFile == file.absoluteFile }.getOrDefault(false)) file.delete()
        }
    }

    @Synchronized
    internal fun activeVoiceReservations(): Int = activeVoiceScratch.size
    data class CacheMaintenance(val normalBytes: Long, val protectedUpdateBytes: Long, val removedFiles: Int, val scanComplete: Boolean) {
        val withinTarget: Boolean get() = scanComplete && normalBytes <= NORMAL_CACHE_LIMIT_BYTES
        val withinIdleTarget: Boolean get() = scanComplete && normalBytes <= IDLE_CACHE_TARGET_BYTES
    }

    /** Reclaim owned abandoned audio oldest-first under pressure. Never delete active audio,
     * recent installers, unknown files, models, or files outside the cache directory. */
    @Synchronized
    fun maintainCache(cacheDir: java.io.File, nowMs: Long = System.currentTimeMillis(), reserveBytes: Long = 0L): CacheMaintenance {
        require(reserveBytes in 0L..NORMAL_CACHE_LIMIT_BYTES)
        // The idle target must not reduce the existing safe active speech reservation.
        val targetBytes = if (reserveBytes == 0L) IDLE_CACHE_TARGET_BYTES else NORMAL_CACHE_LIMIT_BYTES - reserveBytes
        var removed = pruneStaleUpdates(cacheDir, nowMs)
        val root = cacheDir.canonicalFile
        var normal = 0L
        var protectedBytes = 0L
        var visited = 0
        var complete = true
        val reclaimable = mutableListOf<Pair<java.io.File, Long>>()
        fun scan(dir: java.io.File, depth: Int) {
            if (depth > 12 || visited >= 4096) { complete = false; return }
            val files = dir.listFiles() ?: run { complete = false; return }
            for (file in files) {
                if (++visited > 4096) { complete = false; return }
                try {
                    if (file.canonicalFile != file.absoluteFile) { complete = false; continue }
                    if (file.isDirectory) { scan(file, depth + 1); continue }
                    if (!file.isFile) continue
                    val isAudio = dir == root && file.name.startsWith("system-voice-") && file.name.endsWith(".wav")
                    val modified = file.lastModified()
                    if (isAudio && file !in activeVoiceScratch && modified > 0 && nowMs >= modified && nowMs - modified >= STALE_AUDIO_AGE_MS) {
                        if (file.delete()) { removed++; continue }
                    }
                    val length = file.length().coerceAtLeast(0L)
                    if (isAudio && file !in activeVoiceScratch && modified > 0L && nowMs >= modified &&
                        nowMs - modified >= PRESSURE_AUDIO_GRACE_MS) reclaimable.add(file to modified)
                    val update = dir.parentFile == root && dir.name == "updates" &&
                        file.name.startsWith("infinity-update-") && (file.name.endsWith(".apk") || file.name.endsWith(".jdp.gz"))
                    if (update) protectedBytes = (protectedBytes + length).coerceAtLeast(protectedBytes)
                    else normal = (normal + length).coerceAtLeast(normal)
                } catch (_: Exception) { complete = false }
            }
        }
        scan(root, 0)
        if (complete && normal > targetBytes) {
            for ((file, _) in reclaimable.sortedBy { it.second }) {
                if (normal <= targetBytes) break
                try {
                    if (file in activeVoiceScratch || !file.isFile || file.canonicalFile != file.absoluteFile ||
                        file.parentFile != root) continue
                    val modified = file.lastModified()
                    if (modified <= 0L || nowMs < modified || nowMs - modified < PRESSURE_AUDIO_GRACE_MS) continue
                    val length = file.length().coerceAtLeast(0L)
                    if (file.delete()) {
                        normal = (normal - length).coerceAtLeast(0L)
                        removed++
                    }
                } catch (_: Exception) { complete = false }
            }
        }
        return CacheMaintenance(normal, protectedBytes, removed, complete)
    }

    // JARDLT01: gzip of magic, target length (big endian), then COPY/LITERAL/END.
    // The caller verifies the exact installed-base hash, downloaded patch hash and
    // reconstructed APK hash/signing identity; never execute or install patch bytes.
    fun deltaName(version: Long, baseSha256: String): String {
        require(version > 0 && validHash(baseSha256))
        return "delta-" + version + "-" + baseSha256.lowercase(java.util.Locale.ROOT) + ".jdp.gz"
    }

    fun applyDelta(base: java.io.File, patch: java.io.File, target: java.io.File, checkActive: () -> Unit = {}) {
        require(base.isFile && base.length() in 1L..MAX_APK_BYTES)
        require(patch.isFile && patch.length() in 1L..MAX_APK_BYTES)
        require(base.canonicalFile != target.canonicalFile && patch.canonicalFile != target.canonicalFile)
        java.io.DataInputStream(java.util.zip.GZIPInputStream(patch.inputStream().buffered())).use { input ->
            val magic = ByteArray(8)
            input.readFully(magic)
            require(magic.contentEquals("JARDLT01".toByteArray(Charsets.US_ASCII))) { "Invalid delta format" }
            val size = input.readLong()
            require(size in 1L..MAX_APK_BYTES) { "Invalid reconstructed APK size" }
            // A delta must actually save network bytes.
            require(patch.length() < size) { "Delta is not smaller than the APK" }
            java.io.RandomAccessFile(base, "r").use { old ->
                target.outputStream().buffered().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var written = 0L
                    var commands = 0
                    while (true) {
                        checkActive()
                        val op = input.readUnsignedByte()
                        if (op == 0) {
                            require(written == size && input.read() == -1) { "Truncated or trailing delta data" }
                            break
                        }
                        require(++commands <= 1_000_000 && op in 1..2) { "Invalid delta command" }
                        val offset = if (op == 1) input.readLong() else 0L
                        val count = input.readLong()
                        require(count > 0L && count <= size - written) { "Delta output exceeds bound" }
                        if (op == 1) {
                            require(offset >= 0L && offset <= old.length() && count <= old.length() - offset) { "Delta copy outside base APK" }
                            old.seek(offset)
                        }
                        var remaining = count
                        while (remaining > 0L) {
                            checkActive()
                            val n = minOf(remaining, buffer.size.toLong()).toInt()
                            if (op == 1) old.readFully(buffer, 0, n) else input.readFully(buffer, 0, n)
                            output.write(buffer, 0, n)
                            remaining -= n
                        }
                        written += count
                    }
                }
            }
        }
    }

    /** Skip unpublished/incomplete metadata only. Actual checksum/signature failures remain fatal. */
    internal fun newestCompleteRelease(releases: org.json.JSONArray, repo: String): org.json.JSONObject? {
        val apkName = "JARVIS-V1000-OMEGA-CORE.apk"
        val checksumNames = setOf("$apkName.sha256", apkName.removeSuffix(".apk") + ".sha256", "SHA256SUMS.txt")
        return (0 until releases.length()).mapNotNull { releases.optJSONObject(it) }
            .filter { release ->
                val tag = release.optString("tag_name")
                if (release.optBoolean("draft") || release.optBoolean("prerelease") ||
                    ReleaseVersionPolicy.omegaBuildCode(tag) == null) return@filter false
                val assets = release.optJSONArray("assets") ?: return@filter false
                if (assets.length() > 1000) return@filter false
                val uploaded = (0 until assets.length()).mapNotNull { assets.optJSONObject(it) }
                    .filter { asset ->
                        asset.optString("state") == "uploaded" &&
                            asset.optLong("size", -1L) > 0L &&
                            belongsTo(asset.optString("browser_download_url"), repo, tag, asset.optString("name"))
                    }
                val apk = uploaded.filter { it.optString("name").endsWith(".apk", true) }.singleOrNull()
                    ?: return@filter false
                apk.optString("name") == apkName && apk.optLong("size", -1L) in 1L..MAX_APK_BYTES &&
                    (uploaded.any { it.optString("name") in checksumNames && it.optLong("size") in 1L..65_536L } ||
                        Regex("""(?im)^SHA256:\s*([a-fA-F0-9]{64})\s*$""").containsMatchIn(release.optString("body")))
            }.maxByOrNull { ReleaseVersionPolicy.omegaBuildCode(it.optString("tag_name")) ?: 0L }
    }

    fun validRepo(repo: String): Boolean = Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$").matches(repo.trim())
    fun validHash(hash: String?) = hash != null && Regex("[0-9a-fA-F]{64}").matches(hash)
    fun allowedAsset(url: String): Boolean = runCatching {
        val u = java.net.URI(url)
        u.scheme.equals("https", true) && u.host.equals("github.com", true) && u.userInfo == null && u.query == null && u.fragment == null && u.normalize().path == u.path && !Regex("(?i)%2f|%5c|%2e|%25").containsMatchIn(u.rawPath.orEmpty()) && (u.port == -1 || u.port == 443) &&
            Regex("/[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+/releases/download/.+").matches(u.path.orEmpty())
    }.getOrDefault(false)

    fun belongsTo(url:String, repo:String, tag:String, asset:String):Boolean {
        if (!allowedAsset(url) || repo.split('/').size != 2 || tag.isBlank() || asset.isBlank() || '/' in tag || '/' in asset || '\\' in asset) return false
        val path=java.net.URI(url).path
        val prefix="/$repo/releases/download/"
        return path.regionMatches(0,prefix,0,prefix.length,ignoreCase=true) && path.substring(prefix.length)=="$tag/$asset"
    }
    fun checksumFor(text:String, apk:String, allowBare:Boolean):String? {
        if (text.length>65536) return null
        val bare=text.trim()
        if (allowBare && validHash(bare)) return bare.lowercase(java.util.Locale.ROOT)
        val pattern=Regex("^([0-9a-fA-F]{64})[ \t]+\\*?(.+)$")
        val matches=text.lineSequence().mapNotNull { pattern.matchEntire(it.trim()) }.filter { it.groupValues[2] in setOf(apk,"./$apk","out/$apk","release-out/$apk") }.map { it.groupValues[1].lowercase(java.util.Locale.ROOT) }.toSet()
        return matches.singleOrNull()
    }
}
