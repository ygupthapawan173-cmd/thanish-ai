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
    private fun marker(context: Context) = AtomicFile(File(context.filesDir, "jarvis_pending_crash_repair.txt"))

    @Synchronized fun capture(context: Context, error: Throwable) {
        // Do not export exception messages, arguments, user text, or full stack traces.
        val frames = error.stackTrace.filter { it.className.startsWith("com.example.") }
            .take(12).map { it.className + "." + it.methodName + ":" + it.lineNumber }
        if (frames.isEmpty()) return
        val evidence = DiagnosticRedaction.clean(
            "Investigate a prior JARVIS runtime crash: " + error.javaClass.name + "\n" +
                frames.joinToString("\n")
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

    suspend fun submitPending(context: Context, bridge: CodingDispatchBridge, token: String) {
        if (!OmegaSettings.validEvolutionToken(token)) return
        val evidence = withContext(Dispatchers.IO) { readEvidence(context) } ?: return
        if (!attempted.compareAndSet(false, true)) return
        if (DiagnosticRedaction.clean(evidence) != evidence) return
        val fingerprint = com.example.autonomous.CodingDispatchPolicy.sha256(evidence)
        val task = "Inspect prior runtime crash evidence (fingerprint " + fingerprint +
            "). Propose a minimal supported repair only when source evidence confirms the defect. Include reproducible regression checks. " + evidence
        // The dispatch bridge performs existing owner authorization, validation and run tracking.
        val result = bridge.submit(token, task, "")
        if (result.isSuccess) withContext(Dispatchers.IO) { clearIfUnchanged(context, evidence) }
    }

    @Synchronized fun clear(context: Context) { marker(context).delete() }
}
