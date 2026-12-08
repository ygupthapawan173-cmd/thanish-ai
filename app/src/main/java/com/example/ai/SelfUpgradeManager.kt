package com.example.ai

import com.example.security.CrashRecoveryHandler
import com.example.security.CrashLogEntry
import com.example.voice.HandsFreeWakePolicy
import com.example.voice.VoiceSpeechPolicy
import java.util.Locale
import com.example.BuildConfig
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Source repair and signed release installation are distinct capabilities.
 * APKs have no source checkout or repository write credential. Source repair
 * uses a separate owner-reviewed Evolution workflow; explicit authorized voice requests can submit proposals.
 */
object SelfUpgradeManager {
    private const val REPO = "ygupthapawan173-cmd/thanish-ai"
    private const val BRANCH = "main"
    private const val ROOT = "app/src/main/java/com/example/"
    private val shaPattern = Regex("[a-f0-9]{40}")
    private val sourcePath = Regex("""app/src/(?:main|test|androidTest)/(?:java|kotlin)/(?:[A-Za-z0-9_]+/)*[A-Za-z0-9_]+\.(?:kt|java)""")
    private val engineeringSourcePath = Regex("""(?:ci|tools|scripts)/(?:[A-Za-z0-9_-]+/)*[A-Za-z0-9_-]+\.(?:py|sh|kt|kts|json)|\.github/workflows/[A-Za-z0-9_-]+\.ya?ml|app/src/(?:main|test|androidTest)/res/(?:[A-Za-z0-9_-]+/)*[A-Za-z0-9_-]+\.(?:xml|agsl|html|css|js|svg)""")
    private val configPaths = setOf("app/build.gradle.kts", "build.gradle.kts", "settings.gradle.kts",
        "gradle/libs.versions.toml", "gradle/wrapper/gradle-wrapper.properties", "app/src/main/AndroidManifest.xml",
        "app/proguard-rules.pro")

    private fun explicitSourcePaths(raw: String): List<String> =
        raw.split(Regex("\\s+")).map { it.trim('`', '"', '\'', ',', ';', '(', ')', '[', ']')
            .trimEnd('.', '!', '?').replace(Regex(":[1-9][0-9]{0,5}$"), "") }
            .filter(::allowedSourcePath).distinct()

    /** Only exact repository source paths are data, not instructions to the phone-action guard. */
    internal fun sourcePathGuardText(raw: String): String =
        explicitSourcePaths(raw).fold(raw) { text, path -> text.replace(path, "source-file") }
    private val http by lazy {
        OkHttpClient.Builder().connectTimeout(5, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).build()
    }
    private val sourceMutex = Mutex()
    internal data class SourceFile(val path: String, val blob: String)
    private data class Snapshot(val commit: String, val files: List<SourceFile>, val checkedAt: Long)
    internal data class Excerpt(val path: String, val first: Int, val last: Int, val total: Int,
        val code: String, val symbols: List<String>, val imports: List<String>)
    internal data class SourceFact(val path: String, val line: Int, val kind: String, val value: String)
    internal data class RuntimeSignal(val category: String, val priority: String, val candidates: List<String>,
        val frames: List<Pair<String, Int>>)
    internal data class RiskHint(val path: String, val line: Int, val kind: String, val priority: String, val check: String)
    internal data class SourceReview(val commit: String, val installed: Boolean, val requestedLatest: Boolean,
        val fileCount: Int, val packages: List<String>, val excerpts: List<Excerpt>,
        val packageCounts: Map<String, Int>, val facts: List<SourceFact>, val unavailable: List<String>,
        val risks: List<RiskHint>, val runtime: RuntimeSignal?) {
        fun references(): List<WebSourceReference> {
            val base = "https://github.com/" + REPO + "/blob/" + commit + "/"
            val read = excerpts.map {
                WebSourceReference(it.path.substringAfterLast('/'), base + it.path + "#L" + it.first + "-L" + it.last,
                    "GitHub source", it.path + ":" + it.first + "-" + it.last)
            }
            return (read + facts.take(6).map {
                WebSourceReference(it.path.substringAfterLast('/') + ":" + it.line, base + it.path + "#L" + it.line,
                    "GitHub source declaration", it.kind + ": " + it.value)
            } + risks.take(5).map {
                WebSourceReference(it.path.substringAfterLast('/') + ":" + it.line, base + it.path + "#L" + it.line,
                    "Potential source risk", it.kind + ": " + it.check)
            }).distinctBy { it.url }
        }
    }
    private var installedSnapshot: Snapshot? = null
    private var latestSnapshot: Snapshot? = null
    private val codeCache = LinkedHashMap<String, String>(8, 0.75f, true)

    private fun normalizedReview(raw: String): String = HandsFreeWakePolicy.commandAfterWake(raw)
        .lowercase(Locale.ROOT).replace(Regex("[\\u200C\\u200D]"), "").trim()
        .replace(Regex("^(?:jarvis|friday|జార్విస్|ఫ్రైడే)[,:\\s]+"), "")
        .replace(Regex("\\s+"), " ").trimEnd('.', '!', '?').trim()

    internal fun isSourceReviewRequest(raw: String): Boolean {
        if (!SmartActionPolicy.permits(sourcePathGuardText(raw)) || raw.length > 400 ||
            com.example.security.DiagnosticRedaction.clean(raw) != raw) return false
        val q = normalizedReview(raw)
        val own = listOf("your code", "your own code", "your source", "your own source", "your codebase",
            "your repository", "your architecture", "your voice", "your latest code", "your installed code",
            "your engines", "your dependencies", "నీ కోడ్", "నీ సొంత కోడ్", "నీ సోర్స్", "నీ లేటెస్ట్ కోడ్", "నీ వాయిస్",
            "నీ ఆర్కిటెక్చర్", "నీ ఇంజిన్లు", "నీ ఇంజిన్స్", "నీ డిపెండెన్సీలు", "నీలో ఎన్ని ఇంజిన్లు",
            "నీ కోడ్‌బేస్", "నీ కోడ్బేస్", "నీ రిపోజిటరీ", "నీ సోర్స్ కోడ్", "nee code", "nee source",
            "ni code", "nee kod", "your own app code").any { q.contains(it) }
        val read = listOf("read", "review", "audit", "inspect", "check", "explain", "analyze", "analyse",
            "list", "how", "చదువు", "చదివి", "రీడ్", "చెక్", "పరిశీలించు", "పరిశీలించి", "చెప్పు",
            "చూడండి", "చూడు", "చూసుకో", "చూసుకోవాలి", "చూడగలవా", "చదవగలవా",
            "చదువుకో", "చదువుకోగలవా", "రీడ్ చేసుకో", "రీడ్ చేసుకోగలవా", "చెక్ చేసుకో", "chusuko", "chusko", "chaduvu", "read chesuko", "check chesuko",
            "ఎలా", "సమస్య", "ప్రాబ్లమ్", "ఎన్ని", "వివరించు").any { q.contains(it) }
        return ((own || explicitSourcePaths(raw).isNotEmpty()) && read) || q in setOf("self code review", "self code audit", "self code reading",
            "read source code", "read own code", "self code read", "source code audit", "source code read chey",
            "సోర్స్ కోడ్ రీడ్ చేయి", "సోర్స్ కోడ్ చదువు", "నీ సోర్స్ కోడ్ చదువు",
            "సెల్ఫ్ కోడ్ రివ్యూ", "సెల్ఫ్ కోడ్ ఆడిట్", "నీ సోర్స్ చదువు", "read your own source code",
            "detect your bugs", "detect bugs in your code", "detect issues in jarvis",
            "diagnose your bugs", "diagnose your runtime errors", "నీ సమస్యలు గుర్తించు", "నీ బగ్స్ గుర్తించు",
            "నీ ఎర్రర్స్ చెక్ చేసుకో", "నీ ప్రాబ్లమ్స్ చెక్ చేసుకో")
    }

    internal fun allowedSourcePath(path: String): Boolean = path.length <= 240 &&
        (sourcePath.matches(path) || engineeringSourcePath.matches(path) || path in configPaths)

    /** Read-only review scope, including an optional exact positive line anchor. */
    internal fun allowedReviewSpec(spec: String): Boolean {
        if (spec.length !in 1..250) return false
        val path = spec.substringBefore(':')
        return allowedSourcePath(path) &&
            (spec == path || spec.substringAfter(':').matches(Regex("[1-9][0-9]{0,5}")))
    }

    internal fun isDiagnosticReview(command: String): Boolean = isSourceReviewRequest(command) &&
        listOf("bug", "problem", "issue", "error", "diagnos", "crash", "audit", "సమస్య", "ప్రాబ్లమ్",
            "బగ్", "ఎర్రర్", "లోపం", "ఆడిట్").any { normalizedReview(command).contains(it) }

    internal fun chooseSourceFiles(command: String, indexed: List<SourceFile>,
        runtime: RuntimeSignal? = null): List<SourceFile> {
        val q = normalizedReview(command)
        val available = indexed.filter { allowedSourcePath(it.path) }
        val named = available.filter {
            val name = it.path.substringAfterLast('/').lowercase(Locale.ROOT)
            q.contains(name) || (name.endsWith(".kt") && name.length > 8 && q.contains(name.removeSuffix(".kt")))
        }
        val focus = when {
            listOf("wake", "mic", "voice", "speech", "lock", "వాయిస్", "మైక్", "వేక్", "లాక్").any { q.contains(it) } ->
                listOf(ROOT + "omega/OnlineBackgroundVoiceService.kt", ROOT + "ai/GeminiLiveDuplexEngine.kt", ROOT + "voice/MicLease.kt")
            listOf("search", "rss", "web", "సెర్చ్", "శోధన", "ఇంటర్నెట్").any { q.contains(it) } ->
                listOf(ROOT + "ai/WebResearchClient.kt", ROOT + "ai/PanduAiRepository.kt", ROOT + "ai/SmartAiTaskRouter.kt")
            listOf("dependenc", "gradle", "sdk", "డిపెండెన్సీ", "డిపెండెన్సీలు").any { q.contains(it) } ->
                listOf("app/build.gradle.kts", "gradle/libs.versions.toml", "app/src/main/AndroidManifest.xml")
            listOf("update", "upgrade", "evolution", "అప్డేట్", "అప్‌గ్రేడ్", "అప్గ్రేడ్").any { q.contains(it) } ->
                listOf(ROOT + "ai/SelfUpgradeManager.kt", ROOT + "autonomous/SecureSelfUpdater.kt", ROOT + "security/VerifiedApkUpdater.kt")
            listOf("torch", "flashlight", "device", "టార్చ్", "ఫ్లాష్").any { q.contains(it) } ->
                listOf(ROOT + "control/DeviceActionExecutor.kt", ROOT + "ai/DirectDeviceCommand.kt", ROOT + "ai/LocalCommandRouter.kt")
            else -> listOf(ROOT + "ai/PanduAiRepository.kt", ROOT + "ai/MasterAiBrain.kt", ROOT + "ai/SmartAiTaskRouter.kt")
        }
        val observed = runtime?.let { evidence ->
            val exact = evidence.frames.mapNotNull { (file, _) ->
                available.singleOrNull { it.path.substringAfterLast('/') == file }
            }
            exact + evidence.candidates.mapNotNull { path -> available.firstOrNull { it.path == path } }
        }.orEmpty()
        val exactPaths = explicitSourcePaths(command)
        val explicit = exactPaths.mapNotNull { path -> available.firstOrNull { it.path == path } }
        val preferred = explicit + named + observed + focus.mapNotNull { path -> available.firstOrNull { it.path == path } }
        return preferred.distinctBy { it.path }.take(3)
    }

    /** File-path-derived package inventory; not a runtime engine count or resolved call graph. */
    internal fun packageInventory(indexed: List<SourceFile>): Map<String, Int> = indexed.asSequence()
        .map { it.path }.filter { allowedSourcePath(it) && it.endsWith(".kt") }.distinct()
        .map { it.substringAfter("/com/example/").substringBeforeLast('/', "").replace('/', '.') }
        .map { if (it.isBlank()) "com.example" else "com.example." + it }
        .groupingBy { it }.eachCount().toSortedMap()

    private val localImport = Regex("^\\s*import\\s+(com\\.example\\.[A-Za-z0-9_.]+)(?:\\s+as\\s+[A-Za-z0-9_]+)?\\s*$")
    private fun importCandidate(imported: String, indexed: List<SourceFile>): SourceFile? =
        indexed.asSequence().filter { allowedSourcePath(it.path) && it.path.endsWith(".kt") }
            .map { file -> file to ("com.example." + file.path.substringAfter("/com/example/").removeSuffix(".kt").replace('/', '.')) }
            .filter { (_, name) -> imported == name || imported.startsWith(name + ".") }
            .maxByOrNull { it.second.length }?.first

    internal fun relatedSourceFiles(code: String, indexed: List<SourceFile>): List<SourceFile> =
        code.lineSequence().mapNotNull { localImport.matchEntire(it)?.groupValues?.get(1) }
            .mapNotNull { importCandidate(it, indexed) }.distinctBy { it.path }.take(12).toList()

    /** Conservative lexical facts, not semantic dependency resolution or compiler output. */
    internal fun sourceFacts(path: String, code: String, indexed: List<SourceFile>): List<SourceFact> {
        val result = mutableListOf<SourceFact>()
        val dependency = Regex("""^\s*(implementation|api|testImplementation|androidTestImplementation|coreLibraryDesugaring|runtimeOnly|compileOnly)\s*\(\s*(?:platform\s*\(\s*)?"([A-Za-z0-9_.-]+:[A-Za-z0-9_.-]+(?::[A-Za-z0-9_.+-]+)?(?:@[A-Za-z0-9_.-]+)?)""" + "\"")
        val sdk = Regex("""^\s*(compileSdk|minSdk|targetSdk)\s*=\s*([0-9]{1,3})\s*$""")
        val version = Regex("""^\s*(agp|kotlin|composeBom)\s*=\s*"([A-Za-z0-9_.+-]+)"\s*$""")
        val bom = Regex("""^\s*val\s+composeBom\s*=\s*platform\("([A-Za-z0-9_.:-]+)"\)""")
        for ((n, line) in code.lineSequence().withIndex()) {
            if (result.size >= 32) break
            if (path == "app/build.gradle.kts") {
                val d = dependency.find(line)
                val s = sdk.matchEntire(line)
                val b = bom.find(line)
                when {
                    d != null -> result.add(SourceFact(path, n + 1, "declared dependency", d.groupValues[1] + ": " + d.groupValues[2]))
                    s != null -> result.add(SourceFact(path, n + 1, "SDK", s.groupValues[1] + "=" + s.groupValues[2]))
                    b != null -> result.add(SourceFact(path, n + 1, "declared platform", b.groupValues[1]))
                }
            } else if (path == "gradle/libs.versions.toml") {
                version.matchEntire(line)?.let { result.add(SourceFact(path, n + 1, "declared version", it.groupValues[1] + "=" + it.groupValues[2])) }
            } else if (path.endsWith(".kt")) {
                val imported = localImport.matchEntire(line)?.groupValues?.get(1) ?: continue
                val target = importCandidate(imported, indexed) ?: continue
                if (target.path != path) result.add(SourceFact(path, n + 1, "local import candidate", imported + " -> " + target.path))
            }
        }
        return result
    }

    private class SourceHttpException(val status: Int) : IOException("GitHub source HTTP " + status)

    private suspend fun readPublic(url: String, limit: Long, actionToken: String = ""): String {
        suspend fun fetch(token: String?): String =
            http.newCall(Request.Builder().url(url).header("User-Agent", "JARVIS-ReadOnly-Source")
                .header("Accept", "*/*").apply {
                    if (token != null) header("Authorization", "Bearer " + token)
                }.get().build()).awaitParsed { response ->
                    if (!response.isSuccessful) throw SourceHttpException(response.code)
                    response.boundedJsonText(limit)
                }
        return try {
            fetch(null)
        } catch (e: SourceHttpException) {
            val token = actionToken.trim()
            // The existing repository-scoped credential is never sent to raw or third-party URLs.
            if (e.status !in setOf(403, 429) || !url.startsWith("https://api.github.com/repos/" + REPO + "/") ||
                !com.example.data.OmegaSettings.validEvolutionToken(token)) throw e
            fetch(token)
        }
    }

    private suspend fun snapshot(latest: Boolean, actionToken: String): Snapshot {
        val pinned = BuildConfig.SOURCE_COMMIT.takeIf { shaPattern.matches(it) }
        val useLatest = latest || pinned == null
        val cached = if (useLatest) latestSnapshot else installedSnapshot
        val now = android.os.SystemClock.elapsedRealtime()
        if (cached != null && (!useLatest || now - cached.checkedAt in 0L..300_000L)) return cached
        val api = "https://api.github.com/repos/" + REPO
        val revision = if (useLatest) BRANCH else requireNotNull(pinned)
        val commit = JSONObject(readPublic(api + "/commits/" + revision, 1_048_576L, actionToken))
        val id = commit.optString("sha")
        val tree = commit.optJSONObject("commit")?.optJSONObject("tree")?.optString("sha").orEmpty()
        require(shaPattern.matches(id) && shaPattern.matches(tree) && (useLatest || id == pinned))
        val body = JSONObject(readPublic(api + "/git/trees/" + tree + "?recursive=1", 1_048_576L, actionToken))
        require(!body.optBoolean("truncated", true))
        val rows = body.getJSONArray("tree")
        require(rows.length() <= 4000)
        val files = (0 until rows.length()).mapNotNull { n ->
            val row = rows.optJSONObject(n) ?: return@mapNotNull null
            val path = row.optString("path")
            val blob = row.optString("sha")
            if (row.optString("type") == "blob" && row.optString("mode") in setOf("100644", "100755") &&
                allowedSourcePath(path) && shaPattern.matches(blob) && row.optLong("size", -1L) in 1L..262_144L)
                SourceFile(path, blob) else null
        }
        require(files.isNotEmpty())
        return Snapshot(id, files, now).also {
            if (useLatest) latestSnapshot = it else installedSnapshot = it
        }
    }

    private suspend fun source(snapshot: Snapshot, file: SourceFile): String {
        val cacheKey = snapshot.commit + ":" + file.path
        codeCache[cacheKey]?.let { return it }
        val value = readPublic("https://raw.githubusercontent.com/" + REPO + "/" + snapshot.commit + "/" + file.path, 262_144L)
        val bytes = value.toByteArray(Charsets.UTF_8)
        val digest = java.security.MessageDigest.getInstance("SHA-1")
        digest.update(("blob " + bytes.size + "\u0000").toByteArray(Charsets.UTF_8))
        val hash = digest.digest(bytes).joinToString("") { "%02x".format(it) }
        require(hash == file.blob) { "Source blob identity mismatch" }
        // Source is public but do not pass credential-like literals to the model.
        require(!Regex("AIza[0-9A-Za-z_-]{30,}|github_pat_[A-Za-z0-9_]{20,}|gh[pousr]_[A-Za-z0-9]{20,}|-----BEGIN (?:[A-Z]+ )*PRIVATE KEY-----").containsMatchIn(value))
        codeCache[cacheKey] = value
        while (codeCache.size > 6) codeCache.remove(codeCache.keys.first())
        return value
    }

    internal fun excerpt(path: String, code: String, command: String): Excerpt {
        val lines = code.lines()
        val anchor = Regex("(?i)\\b" + Regex.escape(path.substringAfterLast('/')) + ":([1-9][0-9]{0,5})")
            .find(command)?.groupValues?.get(1)?.toIntOrNull()
        val terms = normalizedReview(command).split(Regex("[^a-z0-9_]+")).filter {
            it.length >= 4 && it !in setOf("your", "source", "code", "read", "review", "check", "explain", "jarvis", "friday", "latest", "installed")
        }.take(12)
        val hit = lines.indices.filter { lines[it].contains("fun ") || lines[it].contains("class ") || lines[it].contains("object ") }
            .maxByOrNull { n -> terms.count { lines[n].contains(it, true) } }
        val center = (anchor?.minus(1) ?: hit ?: 0).coerceIn(0, lines.lastIndex)
        val first = (center - 12).coerceAtLeast(0)
        val out = StringBuilder()
        var last = first
        for (n in first until minOf(lines.size, first + 90)) {
            val row = (n + 1).toString() + ": " + lines[n] + "\n"
            if (out.length + row.length > 6000) break
            out.append(row)
            last = n
        }
        val symbols = Regex("\\b(?:fun|class|object|interface)\\s+([A-Za-z_][A-Za-z0-9_]*)")
            .findAll(code).map { it.groupValues[1] }.distinct().take(24).toList()
        val imports = lines.map { it.trim() }.filter { it.startsWith("import ") }
            .map { it.removePrefix("import ") }.distinct().take(16)
        return Excerpt(path, first + 1, last + 1, lines.size, out.toString(), symbols, imports)
    }

    /** Only fixed categories, known source paths and syntactically valid stack frames leave the log layer.
     * Historical line numbers are hints, not proof that the current revision caused an error. */
    internal fun runtimeSignal(entry: CrashLogEntry?): RuntimeSignal? {
        if (entry == null) return null
        val signal = (entry.threadName + "\n" + entry.summary + "\n" + entry.stackTrace.take(8192)).lowercase(Locale.ROOT)
        val category = when {
            "1008" in signal && ("live" in signal || "socket" in signal) -> "LIVE_POLICY_CLOSE"
            Regex("""\b30[12378]\b""").containsMatchIn(signal) && ("search" in signal || "rss" in signal) -> "SEARCH_REDIRECT"
            Regex("""\b429\b""").containsMatchIn(signal) || "resource_exhausted" in signal -> "PROVIDER_QUOTA"
            Regex("""\b(?:401|403)\b""").containsMatchIn(signal) -> "PROVIDER_AUTH"
            Regex("""\b402\b""").containsMatchIn(signal) -> "PROVIDER_PAYMENT_BLOCK"
            "transcription" in signal && ("timeout" in signal || "timed out" in signal) -> "TRANSCRIPTION_TIMEOUT"
            "securityexception" in signal || "permission" in signal -> "PERMISSION_OR_SECURITY"
            "outofmemoryerror" in signal -> "RESOURCE_PRESSURE"
            "sslhandshakeexception" in signal -> "TLS_HANDSHAKE"
            "unknownhostexception" in signal || "unable to resolve host" in signal -> "NETWORK_DNS"
            "nullpointerexception" in signal || "illegalstateexception" in signal -> "RUNTIME_STATE"
            "timeout" in signal || "timed out" in signal -> "TIMEOUT"
            else -> "REVIEW_REQUIRED"
        }
        val component = when {
            "rss" in signal || "search" in signal -> listOf("ai/WebResearchClient.kt", "ai/PanduAiRepository.kt")
            "transcription" in signal || "stt" in signal -> listOf("voice/CloudTranscribeClient.kt", "voice/VoiceInputController.kt")
            "gemini live" in signal || "live session" in signal -> listOf("ai/GeminiLiveDuplexEngine.kt", "ai/LiveRetryPolicy.kt")
            "microphone" in signal || "wake" in signal || "voice session" in signal -> listOf("omega/OnlineBackgroundVoiceService.kt", "voice/MicLease.kt")
            "update" in signal || "installer" in signal -> listOf("autonomous/SecureSelfUpdater.kt", "autonomous/UpdateTransferPolicy.kt")
            category == "PROVIDER_QUOTA" || category == "PROVIDER_AUTH" -> listOf("ai/GeminiModelSelectionPolicy.kt", "data/ApiQuotaTracker.kt")
            category == "RESOURCE_PRESSURE" -> listOf("ai/MasterIntelligenceCore.kt")
            else -> emptyList()
        }
        val frames = Regex("""\bat com\.example\.[A-Za-z0-9_.$]+\(([A-Za-z0-9_]+\.kt):([1-9][0-9]{0,5})\)""")
            .findAll(entry.stackTrace.take(16384)).take(5).map { it.groupValues[1] to it.groupValues[2].toInt() }
            .distinct().toList()
        val priority = if (category in setOf("PERMISSION_OR_SECURITY", "RESOURCE_PRESSURE", "TLS_HANDSHAKE",
                "PROVIDER_PAYMENT_BLOCK", "RUNTIME_STATE")) "HIGH" else "REVIEW"
        return RuntimeSignal(category, priority, component.map { ROOT + it }, frames)
    }

    /** Lexical review cues only: no execution, no invented root cause, no source-line contents in hints. */
    internal fun sourceRiskHints(path: String, code: String): List<RiskHint> {
        if (!path.endsWith(".kt") || !allowedSourcePath(path)) return emptyList()
        val rules = listOf(
            Triple(Regex("""\bGlobalScope\s*\."""),
                "UNSTRUCTURED_COROUTINE", "Check lifecycle ownership and cancellation."),
            Triple(Regex("""\brunBlocking\s*(?:\(|\{)"""),
                "BLOCKING_COROUTINE", "Check dispatcher and main-thread blocking."),
            Triple(Regex("""(?:[A-Za-z0-9_)\]])!!(?:[.\s),;\[]|$)"""),
                "NULL_ASSERTION", "Check the nullable value invariant and guarded callers."),
            Triple(Regex("""catch\s*\([^)]*:\s*(?:Throwable|Exception)\s*\)"""),
                "BROAD_CATCH", "Check cancellation propagation and cleanup."),
            Triple(Regex("""\b(?:AudioRecord|AudioTrack)\s*\("""),
                "AUDIO_RESOURCE", "Check release and exclusive ownership on every exit.")
        )
        val hints = mutableListOf<RiskHint>()
        for ((n, raw) in code.lineSequence().withIndex()) {
            val line = raw.trim()
            if (line.startsWith("//") || line.startsWith("*") || line.startsWith("/*") || line.startsWith("import ")) continue
            for ((pattern, kind, check) in rules) {
                if (pattern.containsMatchIn(line)) hints.add(RiskHint(path, n + 1, kind, "REVIEW", check))
                if (hints.size >= 16) return hints
            }
        }
        return hints
    }

    internal suspend fun readOwnSource(command: String, entry: CrashLogEntry? = null,
        actionToken: String = ""): SourceReview = sourceMutex.withLock {
        require(isSourceReviewRequest(command))
        val q = normalizedReview(command)
        val latest = listOf("latest", "current branch", "లేటెస్ట్", "తాజా").any { q.contains(it) }
        val state = snapshot(latest, actionToken)
        val runtime = if (isDiagnosticReview(command)) runtimeSignal(entry) else null
        val selected = chooseSourceFiles(command, state.files, runtime)
        val risks = mutableListOf<RiskHint>()
        val excerpts = mutableListOf<Excerpt>()
        val facts = mutableListOf<SourceFact>()
        val unavailable = mutableListOf<String>()
        val attempted = mutableSetOf<String>()
        val related = mutableListOf<SourceFile>()
        suspend fun inspect(file: SourceFile) {
            if (!attempted.add(file.path)) return
            val code = try {
                kotlinx.coroutines.withTimeoutOrNull(5_000L) { source(state, file) }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { null }
            if (code == null) {
                unavailable.add(file.path)
                return
            }
            // Stack frame locations are historical: use only an in-range line hint on a matching file.
            val runtimeLine = runtime?.frames?.firstOrNull { it.first == file.path.substringAfterLast('/') }?.second
                ?.takeIf { it in 1..code.lines().size }
            val hasExplicitAnchor = Regex(":[1-9][0-9]{0,5}").containsMatchIn(command)
            val anchorCommand = if (!hasExplicitAnchor && runtimeLine != null)
                command + " " + file.path.substringAfterLast('/') + ":" + runtimeLine else command
            val part = excerpt(file.path, code, anchorCommand)
            if (part.code.isBlank()) {
                unavailable.add(file.path)
                return
            }
            excerpts.add(part)
            facts.addAll(sourceFacts(file.path, code, state.files))
            if (isDiagnosticReview(command)) risks.addAll(sourceRiskHints(file.path, code))
            related.addAll(relatedSourceFiles(code, state.files))
        }
        // Prefer the two most relevant roots; for architecture requests follow one actual import.
        for (file in selected.take(2)) inspect(file)
        val followImports = listOf("architecture", "relationship", "connections", "dependencies", "dependency", "ఆర్కిటెక్చర్", "సంబంధం", "డిపెండెన్సీ", "డిపెండెన్సీలు").any { q.contains(it) }
        val explicitlyNamed = selected.drop(2).firstOrNull { q.contains(it.path.substringAfterLast('/').lowercase(Locale.ROOT)) }
        val next = explicitlyNamed ?: (if (followImports) related.firstOrNull { it.path !in attempted } else null)
            ?: selected.firstOrNull { it.path !in attempted }
        if (next != null) inspect(next)
        require(excerpts.isNotEmpty())
        val counts = packageInventory(state.files)
        SourceReview(state.commit, state.commit == BuildConfig.SOURCE_COMMIT, latest, state.files.size,
            counts.keys.toList(), excerpts, counts, facts.distinct().take(64), unavailable,
            risks.distinctBy { Triple(it.path, it.line, it.kind) }.take(24), runtime)
    }

    fun isUpgradeTrigger(text: String): Boolean {
        if (!SmartActionPolicy.permits(text)) return false
        if (CodingRequestPolicy.selfCodingAction(text) != null) return true
        val command = HandsFreeWakePolicy.commandAfterWake(text)
            .lowercase(Locale.ROOT)
            .replace(Regex("[\\u200C\\u200D]"), "")
            .trim().trimEnd('.', '!', '?').trim()
            .replace(Regex("^(?:jarvis(?:\\s+infinity)?|friday|జార్విస్|ఫ్రైడే)[,:\\s]+"), "")
            .removePrefix("please ").removeSuffix(" please").trim()
            .replace(Regex("\\s+"), " ")
        return command in setOf(
            "self repair", "repair yourself", "repair your code", "fix your own code",
            "self upgrade code", "detect your bugs", "detect issues in jarvis",
            "self coding", "self-coding", "review your code", "diagnose your code",
            "automatic bug repair", "auto repair your code",
            "జార్విస్ కోడ్ ఫిక్స్ చేయి", "కోడ్ ఫిక్స్ చేయి", "నీ కోడ్ ఫిక్స్ చేసుకో",
            "నిన్ను నువ్వు ఫిక్స్ చేసుకో", "నీ సమస్యలు గుర్తించు",
            "సెల్ఫ్ రిపేర్", "సెల్ఫ్ అప్ గ్రేడ్ కోడ్", "సెల్ఫ్ కోడింగ్",
            "నీ కోడ్ చెక్ చేసుకో", "నీ కోడ్ పరిశీలించు"
        )
    }

    internal fun diagnosticReply(hasRecordedIssue: Boolean, telugu: Boolean): String {
        return if (telugu) {
            val evidence = if (hasRecordedIssue) "డయాగ్నస్టిక్స్‌లో గతంలో నమోదైన సమస్య ఉంది. " else
                "చివరి exception నమోదు కాలేదు; అన్ని సమస్యలు పరిష్కారమయ్యాయని దీని అర్థం కాదు. "
            evidence + "ఇది స్థానిక డయాగ్నస్టిక్ ఫలితం మాత్రమే; Evolution అభ్యర్థన ఇంకా పంపలేదు. Self repair: అని సమస్య చెప్పండి లేదా Self upgrade అని చెప్పండి. అధీకృత Evolution pipeline పని స్వీకరించినప్పుడు run IDతో చెబుతుంది; review, compile, tests తర్వాతే publish."
        } else {
            val evidence = if (hasRecordedIssue) "Diagnostics contains a previously recorded issue. " else
                "No last exception is recorded; this does not prove the app is bug-free. "
            evidence + "No Evolution task has been submitted by this diagnostic reply. Say Self repair: followed by the issue, or Self upgrade, to submit an authorized engineering request. The Evolution pipeline reports the run ID after acceptance; review, compilation and regression checks remain required before publication."
        }
    }

    internal fun diagnosticBrief(entry: CrashLogEntry?): String {
        if (entry == null) return "No recorded runtime exception. This is not a clean-bill-of-health result."
        val signal = (entry.summary + "\n" + entry.stackTrace.take(8192)).lowercase(Locale.ROOT)
        val category = when {
            Regex("""\b429\b""").containsMatchIn(signal) || "resource_exhausted" in signal -> "PROVIDER_QUOTA"
            Regex("""\b(?:401|403)\b""").containsMatchIn(signal) -> "PROVIDER_AUTH"
            Regex("""\b402\b""").containsMatchIn(signal) -> "PROVIDER_PAYMENT_BLOCK"
            "securityexception" in signal || "permission" in signal -> "PERMISSION_OR_SECURITY"
            "outofmemoryerror" in signal -> "RESOURCE_PRESSURE"
            "timeout" in signal || "timed out" in signal -> "TIMEOUT"
            "unknownhostexception" in signal || "unable to resolve host" in signal -> "NETWORK_DNS"
            "sslhandshakeexception" in signal -> "TLS_HANDSHAKE"
            "nullpointerexception" in signal || "illegalstateexception" in signal -> "RUNTIME_STATE"
            else -> "REVIEW_REQUIRED"
        }
        val frames = Regex("""\bat (com\.example\.[A-Za-z0-9_.$]+)\(([A-Za-z0-9_]+\.kt):(\d{1,7})\)""")
            .findAll(entry.stackTrace.take(16384)).take(5).map {
                it.groupValues[2] + ":" + it.groupValues[3]
            }.distinct().toList()
        val severity = if (category in setOf("PERMISSION_OR_SECURITY", "RESOURCE_PRESSURE", "PROVIDER_PAYMENT_BLOCK", "TLS_HANDSHAKE")) "HIGH" else "REVIEW"
        val next = when (category) {
            "PROVIDER_PAYMENT_BLOCK" -> "Check free-only entitlement; do not enable paid fallback."
            "TLS_HANDSHAKE" -> "Check clock and certificate trust; never disable TLS verification."
            "NETWORK_DNS" -> "Check validated network and DNS before retrying."
            else -> GuardianPolicy.recommendedCheck(signal)
        }
        return "Runtime diagnosis: $category; priority: $severity; locations: " +
            frames.ifEmpty { listOf("unavailable") }.joinToString(", ") +
            ". Suggested check: $next Root cause not confirmed; no patch applied."
    }

    fun runtimeReply(command: String): String {
        val issue = CrashRecoveryHandler.lastException.value
        return diagnosticReply(issue != null, VoiceSpeechPolicy.recognizedLocale(command) == "te-IN") +
            if (issue == null) "" else "\n" + diagnosticBrief(issue)
    }

    fun backgroundUpdateReply(command: String): String =
        if (VoiceSpeechPolicy.recognizedLocale(command) == "te-IN")
            "ఫోన్ అన్‌లాక్ చేసి JARVIS Settingsలో Update తెరవండి. సంతకం, చెక్‌సమ్ ధృవీకరించిన APK మాత్రమే ఇన్‌స్టాల్ చేయవచ్చు."
        else "Unlock and open JARVIS Settings, then Update. Only a verified signed APK can be installed after Android installer approval."
}
