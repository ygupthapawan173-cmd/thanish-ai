package com.example.security

import android.content.Context
import android.util.AtomicFile
import com.example.autonomous.CodingDispatchBridge
import com.example.data.OmegaSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/** Durable, minimal crash repair intake; the existing fatal handler retains the full redacted log. */
internal object CrashSelfRepairHandler {
    private val attempted = AtomicBoolean(false)
    // Mirrors the non-privileged owner-approved automatic candidate scope.
    // CI independently validates every target; other crashes receive diagnosis only.
    private val automaticTargets = setOf(
        "app/src/main/java/com/example/ai/FinancialPulseEngine.kt",
        "app/src/main/java/com/example/ai/OfflineUnitConverter.kt",
        "app/src/main/java/com/example/ai/MasterIntelligenceCore.kt",
        "app/src/main/java/com/example/data/RenderQuality.kt",
        "app/src/main/java/com/example/ui/SettingsSearchPolicy.kt",
        "app/src/main/java/com/example/ui/components/GyroscopeParallax.kt",
        "app/src/main/java/com/example/ui/components/ParticleRibbonWaveform.kt",
        "app/src/main/java/com/example/ui/components/RenderQualityProvider.kt",
        "app/src/main/java/com/example/ui/components/SapphireMicOrb.kt",
        "app/src/main/java/com/example/ui/theme/JarvisColors.kt",
        "app/src/main/java/com/example/ui/theme/OmegaTheme.kt",
        "app/src/main/java/com/example/control/HapticFeedbackHelper.kt",
        "app/src/main/java/com/example/evo/DailyTeluguReport.kt",
        "app/src/main/java/com/example/ai/CreatorIdentity.kt",
        "app/src/main/java/com/example/ai/OmniWebSwarmEngine.kt",
        "app/src/main/java/com/example/ai/OmegaSupremeOrchestrator.kt"
    )

    internal fun diagnosticTarget(className: String, fileName: String?, line: Int): String? {
        if (line !in 1..999999 || !className.startsWith("com.example.") ||
            !className.matches(Regex("[A-Za-z0-9_.$]+")) ||
            fileName == null || !fileName.matches(Regex("[A-Za-z0-9_]+[.]kt"))) return null
        val path = "app/src/main/java/" + className.substringBeforeLast('.').replace('.', '/') + "/" + fileName
        return "$path:$line".takeIf(com.example.ai.SelfUpgradeManager::allowedReviewSpec)
    }

    internal fun automaticTarget(className: String, fileName: String?, line: Int, runtimeState: Boolean): String? {
        if (!runtimeState) return null
        val target = diagnosticTarget(className, fileName, line) ?: return null
        return target.takeIf { it.substringBefore(':') in automaticTargets }
    }
    /** Only the first real application frame can authorize a bounded repair target. */
    internal fun repairTargetFromStack(stack: String): String? {
        val first = Regex("""\bat com\.example\.[^\r\n]+""").find(stack.take(16384))?.value ?: return null
        val frame = Regex("""at (com\.example\.[A-Za-z0-9_.$]+)\.([A-Za-z0-9_$<>]+)\(([A-Za-z0-9_]+\.kt):([1-9][0-9]{0,5})\)""")
            .matchEntire(first.trim()) ?: return null
        return automaticTarget(frame.groupValues[1], frame.groupValues[3], frame.groupValues[4].toInt(), true)
    }

    private fun marker(context: Context) = AtomicFile(File(context.filesDir, "jarvis_pending_crash_repair.txt"))

    @Synchronized fun capture(context: Context, error: Throwable) {
        // Do not export exception messages, arguments, user text, or full stack traces.
        val frames = error.stackTrace.filter { it.className.startsWith("com.example.") }.take(12)
        val hint = frames.firstOrNull()?.let {
            automaticTarget(it.className, it.fileName, it.lineNumber,
                error is NullPointerException || error is IllegalStateException)
        }
        val diagnosis = frames.firstNotNullOfOrNull { diagnosticTarget(it.className, it.fileName, it.lineNumber) }
        val evidence = DiagnosticRedaction.clean(
            "Investigate a prior JARVIS runtime crash: " + error.javaClass.name + "\n" +
                (hint?.let { "Auto repair target: " + it + "\n" } ?: "") +
                (diagnosis?.let { "Read-only source location: " + it + "\n" } ?: "") +
                frames.joinToString("\n") { it.className + "." + it.methodName + ":" + it.lineNumber }
                    .ifBlank { "No reliable application frame; source diagnosis required." }
        ).take(1800)
        val file = marker(context)
        val stream = file.startWrite()
        try {
            stream.write(evidence.toByteArray(Charsets.UTF_8))
            file.finishWrite(stream)
        } catch (failure: Throwable) {
            file.failWrite(stream)
            throw failure
        }
    }

    @Synchronized private fun readEvidence(context: Context): String? =
        runCatching {
            marker(context).openRead().use { stream ->
                if (stream.channel.size() !in 1L..8192L) null
                else stream.bufferedReader(Charsets.UTF_8).readText()
            }
        }.getOrNull()

    @Synchronized private fun clearIfUnchanged(context: Context, evidence: String) {
        if (readEvidence(context) == evidence) marker(context).delete()
    }

    suspend fun submitPending(context: Context, bridge: CodingDispatchBridge, token: String,
        authorized: () -> Boolean) {
        if (!authorized() || !OmegaSettings.validEvolutionToken(token)) return
        val evidence = withContext(Dispatchers.IO) { readEvidence(context) } ?: return
        if (!attempted.compareAndSet(false, true)) return
        if (DiagnosticRedaction.clean(evidence) != evidence) return
        val fingerprint = com.example.autonomous.CodingDispatchPolicy.sha256(evidence)
        val hint = Regex("""(?m)^Auto repair target: (app/src/main/java/com/example/(?:[A-Za-z0-9_]+/)*[A-Za-z0-9_]+\.kt):([1-9][0-9]{0,5})$""")
            .find(evidence)?.takeIf { it.groupValues[1] in automaticTargets }
        val task = if (hint != null) {
            com.example.autonomous.CodingDispatchPolicy.FEATURE_EXECUTE_PREFIX +
                "Investigate runtime-state crash at " + hint.value.substringAfter(": ") +
                " (fingerprint " + fingerprint + "). " + evidence.lineSequence().first() +
                ". Repair only a source-evidenced defect; otherwise abstain. Preserve existing behavior and regression checks."
        } else {
            "Read-only crash diagnosis (fingerprint " + fingerprint +
                "). Identify source-evidenced defects and tests; do not modify source. " + evidence
        }
        val exactDiagnosis = evidence.lineSequence().firstOrNull { it.startsWith("Read-only source location: ") }
            ?.substringAfter("Read-only source location: ")?.takeIf(com.example.ai.SelfUpgradeManager::allowedReviewSpec)
        val source = if (hint != null) "" else exactDiagnosis ?: com.example.autonomous.CodingDispatchPolicy.REPOSITORY_OVERVIEW
        // An abandoned owner prompt never consumes the crash marker for the whole process.
        if (hint != null && !com.example.MainActivity.confirmEvolutionAuthorization(task)) {
            attempted.set(false)
            return
        }
        if (!authorized()) { attempted.set(false); return }
        // Existing encrypted FIFO handles a busy runner; no duplicate submission on an uncertain result.
        val result = bridge.submit(token, task, source, queueIfBusy = true, authorized = authorized)
        if (result.isSuccess) withContext(Dispatchers.IO) { clearIfUnchanged(context, evidence) }
    }

    @Synchronized fun clear(context: Context) { marker(context).delete() }
}
