package com.example.ai

import org.json.JSONObject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Deterministic Android Automation Compiler, Zero-Conflict Hardware Shortcut Gate,
 * Command Center Execution State, Focused Text Editing Engine, and 280-Feature Matrix
 * (IDs 128-129, 136-140, 164-169, 179, 181-195, 197-200).
 */
internal object AutomationWorkflowCompiler {

    data class Precondition(
        val minBatteryPercent: Int? = null,
        val requireValidatedNetwork: Boolean = false,
        val requireUnlockedDevice: Boolean = true
    )

    data class CompiledNode(
        val id: String,
        val action: DirectDeviceCommand.Action,
        val dependsOn: List<String> = emptyList()
    )

    data class CompiledWorkflow(
        val skillName: String,
        val precondition: Precondition,
        val nodes: List<CompiledNode>,
        val offlineCapable: Boolean
    )

    data class RollbackSnapshot(
        val previousTorchOn: Boolean? = null,
        val previousVolumePercent: Int? = null,
        val previousBrightnessPercent: Int? = null
    )

    enum class ExecutionPhase { IDLE, RUNNING, PAUSED, TAKEN_OVER, COMPLETED, ROLLED_BACK, FAILED }

    data class CommandCenterState(
        val activeSkill: String = "",
        val phase: ExecutionPhase = ExecutionPhase.IDLE,
        val completedSteps: Int = 0,
        val totalSteps: Int = 0,
        val lastCheckpointJson: String = "",
        val auditTrail: List<String> = emptyList(),
        val stepOutcomes: Map<Int, Boolean> = emptyMap()
    )

    /**
     * IDs 136-140: Pure, zero-conflict microphone lifecycle gate for hardware shortcuts.
     * Prevents Accessibility key events from colliding with active MicLease holders,
     * TTS playback/echo cooldown, background Live voice, lock-continuity turns, or active calls.
     */
    object HardwareShortcutPolicy {
        const val DEBOUNCE_MS = 2_500L

        fun canTriggerShortcut(
            serviceAvailable: Boolean,
            appInForeground: Boolean,
            mainMicBusy: Boolean,
            micLeaseBusy: Boolean,
            ttsBusy: Boolean,
            wakeAcousticBlocked: Boolean,
            backgroundLiveActive: Boolean,
            lockContinuityArmed: Boolean,
            isHeadsetButton: Boolean,
            audioModeNormal: Boolean,
            musicActive: Boolean,
            lastTriggeredMs: Long,
            nowMs: Long
        ): Boolean {
            if (!serviceAvailable || !appInForeground) return false
            if (mainMicBusy || micLeaseBusy || ttsBusy || wakeAcousticBlocked) return false
            if (backgroundLiveActive || lockContinuityArmed) return false
            if (isHeadsetButton && (!audioModeNormal || musicActive)) return false
            if (lastTriggeredMs > 0L && nowMs >= lastTriggeredMs && (nowMs - lastTriggeredMs) < DEBOUNCE_MS) {
                return false
            }
            return true
        }
    }

    /** Backlog allocation only; IDs are not claims of implementation or device acceptance. Device-owner operations require actual owner provisioning. */
    object MasterFeatureMatrix {
        val existingBaselineIds: Set<Int> = setOf(
            5, 7, 8, 25, 26, 32, 35, 36, 43, 45, 49, 58,
            61, 62, 63, 64, 65, 66, 67, 68,
            73, 74, 75, 76, 77, 78, 79, 80, 81, 82, 83,
            91, 92, 95, 99, 101, 107, 117, 119, 156, 158,
            201, 202, 203, 204, 205, 206, 207, 208, 209, 210, 211,
            216, 217, 218, 222, 233, 234, 235, 238, 239,
            241, 243, 244, 247, 276, 277, 279
        )

        val restrictedIds: Set<Int> = setOf(
            1, 2, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23,
            28, 29, 30, 50, 51, 52, 53, 57, 60,
            106, 110, 111, 112, 113,
            121, 122, 123, 124, 125, 126, 127, 130,
            131, 132, 133, 134, 135,
            141, 142, 145, 146, 147,
            152, 154,
            161, 162, 163, 170,
            172, 173, 174, 175, 176, 177, 178, 180,
            196, 280
        )

        val patch01Ids: Set<Int> = setOf(
            3, 4, 6, 9, 10, 11, 12,
            24, 27, 31, 33, 34,
            37, 38, 39, 40, 41, 42, 44, 46, 47, 48,
            54, 55, 56, 59,
            69, 70, 71, 72,
            84, 85, 86, 87, 88, 89, 90, 93, 94, 96,
            97, 98, 100, 102, 103, 104, 105, 108, 109,
            114, 115, 116, 118, 120,
            143, 144, 148, 149, 150,
            151, 153, 155, 157, 159, 160,
            171
        )

        val patch02Ids: Set<Int> = setOf(
            128, 129, 136, 137, 138, 139, 140,
            164, 165, 166, 167, 168, 169, 179,
            181, 182, 183, 184, 185, 186, 187, 188, 189, 190,
            191, 192, 193, 194, 195, 197, 198, 199, 200,
            212, 213, 214, 215, 219, 220, 221, 223, 224, 225,
            226, 227, 228, 229, 230, 231, 232, 236, 237, 240,
            242, 245, 246, 248, 249, 250, 251, 252, 253, 254,
            255, 256, 257, 258, 259, 260, 261, 262, 263, 264,
            265, 266, 267, 268, 269, 270, 271, 272, 273, 274,
            275, 278
        )
    }

    private val activeRoutine = AtomicBoolean(false)
    private val paused = AtomicBoolean(false)
    private val humanTakeover = AtomicBoolean(false)
    private val state = MutableStateFlow(CommandCenterState())
    val stateFlow = state.asStateFlow()
    private val lastRollback = AtomicReference<RollbackSnapshot?>(null)
    private val lastShortcutMs = AtomicLong(0L)

    fun currentState(): CommandCenterState = state.value

    // Persist only progress metadata, never workflow names, command text, arguments,
    // contact information or credentials. Restoration is informational, never a replay.
    internal data class StoredProgress(val completed: Int, val total: Int, val phase: String)

    internal fun encodeProgress(snapshot: CommandCenterState): String = JSONObject()
        .put("schema", 1).put("completed", snapshot.completedSteps)
        .put("total", snapshot.totalSteps).put("phase", snapshot.phase.name).toString()

    internal fun decodeProgress(raw: String): StoredProgress? = runCatching {
        val json = JSONObject(raw)
        val completed = json.optInt("completed", -1)
        val total = json.optInt("total", -1)
        val phase = ExecutionPhase.valueOf(json.optString("phase"))
        if (json.optInt("schema") != 1 || total !in 1..1000 || completed !in 0..total ||
            phase == ExecutionPhase.IDLE) return null
        StoredProgress(completed, total,
            if (phase == ExecutionPhase.RUNNING || phase == ExecutionPhase.PAUSED) "INTERRUPTED" else phase.name)
    }.getOrNull()

    internal fun persistProgress(context: android.content.Context) {
        val snapshot = currentState()
        if (snapshot.totalSteps <= 0) return
        runCatching {
            context.applicationContext.getSharedPreferences("jarvis_workflow_progress", android.content.Context.MODE_PRIVATE)
                .edit().putString("last_progress", encodeProgress(snapshot)).apply()
        }
    }

    internal fun readPersistedProgress(context: android.content.Context): StoredProgress? = runCatching {
        val raw = context.applicationContext
            .getSharedPreferences("jarvis_workflow_progress", android.content.Context.MODE_PRIVATE)
            .getString("last_progress", null) ?: return null
        decodeProgress(raw)
    }.getOrNull()

    @Synchronized fun beginRoutine(name: String, total: Int): Boolean {
        if (total <= 0 || !activeRoutine.compareAndSet(false, true)) return false
        paused.set(false)
        humanTakeover.set(false)
        state.value = CommandCenterState(activeSkill = name, phase = ExecutionPhase.RUNNING, totalSteps = total)
        return true
    }

    fun routinePaused(): Boolean = paused.get()
    fun routineTakenOver(): Boolean = humanTakeover.get()

    fun recordRoutineStep(completed: Int, verified: Boolean) {
        state.update { current ->
            if (completed !in 1..current.totalSteps) return@update current
            val outcomes = current.stepOutcomes + (completed to verified)
            val detail = "Step $completed: ${if (verified) "verified" else "unverified"}"
            val verifiedSteps = outcomes.values.count { it }
            val checkpoint = JSONObject().put("skill", current.activeSkill)
                .put("completed", verifiedSteps).put("total", current.totalSteps).toString()
            current.copy(completedSteps = verifiedSteps, lastCheckpointJson = checkpoint,
                auditTrail = (current.auditTrail + detail).takeLast(32), stepOutcomes = outcomes)
        }
    }

    @Synchronized fun finishRoutine(success: Boolean, context: android.content.Context? = null) {
        state.update { current -> current.copy(phase = when {
            humanTakeover.get() -> ExecutionPhase.TAKEN_OVER
            success -> ExecutionPhase.COMPLETED
            else -> ExecutionPhase.FAILED
        }) }
        paused.set(false)
        if (context != null) persistProgress(context)
        activeRoutine.set(false)
    }

    internal fun lastShortcutTimestampMs(): Long = lastShortcutMs.get()

    internal fun markShortcutTriggered(nowMs: Long) {
        lastShortcutMs.set(nowMs)
    }

    fun pauseExecution() {
        paused.set(true)
        state.update { if (it.phase == ExecutionPhase.RUNNING) it.copy(phase = ExecutionPhase.PAUSED) else it }
    }

    fun resumeExecution() {
        paused.set(false)
        state.update { if (it.phase == ExecutionPhase.PAUSED) it.copy(phase = ExecutionPhase.RUNNING) else it }
    }

    /** ID 129 & ID 195: Instant human takeover halts any active workflow immediately. */
    fun triggerHumanTakeover(reason: String = "Human touch/voice takeover") {
        humanTakeover.set(true)
        paused.set(false)
        state.update {
            it.copy(
                phase = ExecutionPhase.TAKEN_OVER,
                auditTrail = (it.auditTrail + "TAKEOVER: $reason").takeLast(32)
            )
        }
    }

    fun clearTakeover() {
        humanTakeover.set(false)
        paused.set(false)
    }

    fun recordRollbackSnapshot(snapshot: RollbackSnapshot) {
        lastRollback.set(snapshot)
    }

    fun consumeRollbackSnapshot(): RollbackSnapshot? = lastRollback.getAndSet(null)

    /** ID 198: Resource-aware parallel concurrency cap derived from thermal and memory state. */
    fun maxParallelTasks(thermalStatus: Int, lowMemory: Boolean, powerSaveMode: Boolean): Int {
        return when {
            lowMemory || thermalStatus >= 3 -> 1
            powerSaveMode || thermalStatus >= 2 -> 2
            else -> 4
        }
    }

    // A device mutation sequence is deliberately ordered. Resource pressure only
    // adjusts inter-step pacing; no artificial battery/network gate for local commands.
    internal fun interStepDelayMs(thermalStatus: Int, lowMemory: Boolean, powerSaveMode: Boolean): Long =
        when (maxParallelTasks(thermalStatus, lowMemory, powerSaveMode)) {
            1 -> 640L
            2 -> 320L
            else -> 0L
        }

    internal fun permissionFailureHint(
        tool: String, message: String, verified: Boolean,
        accessibilityConnected: Boolean, canWriteSettings: Boolean,
        notificationAccess: Boolean, dndAccess: Boolean
    ): String? {
        if (verified) return null
        val normalized = message.lowercase(Locale.ROOT)
        // Never infer a missing permission from a generic failure or a pending dispatch.
        if (listOf("permission not granted", "policy access not granted", "accessibility automation service is off",
                "accessibility unavailable", "notification listener is disconnected",
                "notification access not granted").none { it in normalized }) return null
        return diagnosePermissionGap(tool, accessibilityConnected, canWriteSettings, notificationAccess, dndAccess)
    }

    /** ID 197: Deterministic permission failure diagnosis without modifying settings. */
    fun diagnosePermissionGap(
        tool: String,
        accessibilityConnected: Boolean,
        canWriteSettings: Boolean,
        notificationAccess: Boolean,
        dndAccess: Boolean
    ): String? {
        return when (tool) {
            "set_brightness", "adjust_brightness", "set_brightness_action", "set_auto_rotation", "set_adaptive_brightness", "set_screen_timeout", "set_fixed_rotation" ->
                if (!canWriteSettings) "Missing WRITE_SETTINGS access: grant Modify system settings in Android App Info." else null
            "set_dnd_mode" ->
                if (!dndAccess) "Missing Do Not Disturb access: allow Notification Policy access in Android Settings." else null
            "navigate_device", "scroll_screen", "social_feed_control", "click_ui_element", "type_text", "long_press_screen", "pinch_zoom_screen", "edit_focused_text" ->
                if (!accessibilityConnected) "Accessibility service is disconnected: enable JARVIS V1000 Automation in Accessibility settings." else null
            "read_notifications", "reply_notification", "get_playback_status", "get_media_queue", "skip_media_queue" ->
                if (!notificationAccess) "Notification Listener is disconnected: grant Notification Access to JARVIS." else null
            else -> null
        }
    }

    /** IDs 181, 182, 184, 185, 186, 187: Compile bounded multi-step workflow into a validated DAG. */
    fun compile(
        skillName: String,
        rawSteps: String,
        precondition: Precondition = Precondition()
    ): CompiledWorkflow? {
        val cleanName = skillName.trim().take(60)
        if (cleanName.isBlank() || !DirectDeviceCommand.validMacroName(cleanName)) return null
        val actions = DirectDeviceCommand.macroSteps(rawSteps) ?: return null
        val nodes = actions.mapIndexed { index, action ->
            val id = "step_${index + 1}"
            val deps = if (index == 0) emptyList() else listOf("step_$index")
            CompiledNode(id = id, action = action, dependsOn = deps)
        }
        if (!isAcyclic(nodes)) return null
        val offline = nodes.all { it.action.tool in DirectDeviceCommand.liveHardwareTools }
        return CompiledWorkflow(cleanName, precondition, nodes, offline)
    }

    /** Validate the actual dependency graph, not the order of the input list.
     * A valid plan is still executed serially: device mutations never run in parallel.
     */
    fun isAcyclic(nodes: List<CompiledNode>): Boolean = topologicalOrder(nodes) != null

    internal fun topologicalOrder(nodes: List<CompiledNode>): List<String>? {
        if (nodes.size > 1000) return null
        val ids = nodes.map { it.id }.toSet()
        if (ids.size != nodes.size || ids.any { it.isBlank() }) return null
        if (nodes.any { node -> node.dependsOn.any { it !in ids || it == node.id } }) return null
        // Kahn traversal with deterministic input-order tie breaking.
        val order = nodes.mapIndexed { index, node -> node.id to index }.toMap()
        val indegree = nodes.associate { it.id to it.dependsOn.distinct().size }.toMutableMap()
        val dependents = mutableMapOf<String, MutableList<String>>()
        for (node in nodes) for (dep in node.dependsOn.distinct())
            dependents.getOrPut(dep) { mutableListOf() }.add(node.id)
        val ready = java.util.PriorityQueue<String>(compareBy { order.getValue(it) })
        nodes.filter { indegree.getValue(it.id) == 0 }.forEach { ready.add(it.id) }
        val visited = mutableListOf<String>()
        while (ready.isNotEmpty()) {
            val id = ready.remove()
            visited.add(id)
            for (child in dependents[id].orEmpty()) {
                val remaining = indegree.getValue(child) - 1
                indegree[child] = remaining
                if (remaining == 0) ready.add(child)
            }
        }
        return visited.takeIf { it.size == nodes.size }
    }

    /** ID 183 & ID 184: Evaluate device-state preconditions deterministically. */
    fun evaluatePreconditions(
        precondition: Precondition,
        batteryPercent: Int,
        networkValidated: Boolean,
        deviceUnlocked: Boolean
    ): String? {
        if (precondition.requireUnlockedDevice && !deviceUnlocked) {
            return "Precondition failed: device is locked."
        }
        if (precondition.minBatteryPercent != null && batteryPercent < precondition.minBatteryPercent) {
            return "Precondition failed: battery $batteryPercent% below required ${precondition.minBatteryPercent}%."
        }
        if (precondition.requireValidatedNetwork && !networkValidated) {
            return "Precondition failed: validated network unavailable."
        }
        return null
    }

    /** IDs 189, 190, 199, 200: Serialize checkpoint & append immutable audit entry. */
    fun checkpoint(workflow: CompiledWorkflow, completed: Int, stepDetail: String): String {
        val payload = JSONObject()
            .put("skill", workflow.skillName)
            .put("completed", completed)
            .put("total", workflow.nodes.size)
            .put("offlineCapable", workflow.offlineCapable)
            .toString()
        state.update { current ->
            val phase = when {
                humanTakeover.get() -> ExecutionPhase.TAKEN_OVER
                completed >= workflow.nodes.size -> ExecutionPhase.COMPLETED
                paused.get() -> ExecutionPhase.PAUSED
                else -> ExecutionPhase.RUNNING
            }
            current.copy(
                activeSkill = workflow.skillName,
                phase = phase,
                completedSteps = completed,
                totalSteps = workflow.nodes.size,
                lastCheckpointJson = payload,
                stepOutcomes = if (current.activeSkill == workflow.skillName) current.stepOutcomes else emptyMap(),
                auditTrail = (current.auditTrail + "${workflow.skillName}[$completed/${workflow.nodes.size}]: $stepDetail").takeLast(32)
            )
        }
        return payload
    }

    /** IDs 164-169: Pure bounded text transformation helpers for focused Accessibility fields. */
    fun transformText(operation: String, current: String, argument: String = ""): String? {
        if (current.length > 4000 || argument.length > 500) return null
        return when (operation.lowercase(Locale.ROOT)) {
            "clear" -> ""
            "delete_last_word" -> current.trimEnd().substringBeforeLast(' ', "").trimEnd()
            "title_case" -> current.split(' ').joinToString(" ") { w ->
                w.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }
            }
            "bullet_list" -> current.lines().filter { it.isNotBlank() }.joinToString("\n") { line ->
                val trimmed = line.trim().removePrefix("- ").removePrefix("• ")
                "• $trimmed"
            }
            "replace" -> {
                val parts = argument.split("->", limit = 2)
                if (parts.size != 2 || parts[0].isBlank()) null
                else current.replace(parts[0].trim(), parts[1].trim())
            }
            "summarize_local" -> {
                val sentences = current.trim().split(Regex("(?<=[.!?।])\\s+")).filter { it.isNotBlank() }
                if (sentences.isEmpty()) "" else sentences.take(2).joinToString(" ").take(280)
            }
            else -> null
        }
    }
}
