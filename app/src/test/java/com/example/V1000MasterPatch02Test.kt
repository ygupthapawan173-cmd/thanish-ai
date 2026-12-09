package com.example

import com.example.ai.AgentExecutionPolicy
import com.example.ai.AutomationWorkflowCompiler
import com.example.ai.DirectDeviceCommand
import com.example.ai.SmartAiTaskRouter
import org.junit.Assert.*
import org.junit.Test

class V1000MasterPatch02Test {

    @Test
    fun compilerBuildsAcyclicWorkflowAndCheckpoints() {
        AutomationWorkflowCompiler.clearTakeover()
        val wf = requireNotNull(
            AutomationWorkflowCompiler.compile(
                skillName = "Night Safe Mode",
                rawSteps = "torch off; volume 20; brightness 25",
                precondition = AutomationWorkflowCompiler.Precondition(
                    minBatteryPercent = 15,
                    requireValidatedNetwork = false,
                    requireUnlockedDevice = true
                )
            )
        )
        assertEquals(3, wf.nodes.size)
        assertTrue(wf.offlineCapable)
        assertTrue(AutomationWorkflowCompiler.isAcyclic(wf.nodes))

        assertNull(AutomationWorkflowCompiler.evaluatePreconditions(wf.precondition, 50, true, true))
        assertNotNull(AutomationWorkflowCompiler.evaluatePreconditions(wf.precondition, 10, true, true))
        assertNotNull(AutomationWorkflowCompiler.evaluatePreconditions(wf.precondition, 50, true, false))

        val cp = AutomationWorkflowCompiler.checkpoint(wf, 2, "Volume set")
        assertTrue(cp.contains("\"completed\":2"))
        assertEquals(AutomationWorkflowCompiler.ExecutionPhase.RUNNING, AutomationWorkflowCompiler.currentState().phase)

        AutomationWorkflowCompiler.pauseExecution()
        assertEquals(AutomationWorkflowCompiler.ExecutionPhase.PAUSED, AutomationWorkflowCompiler.currentState().phase)

        AutomationWorkflowCompiler.resumeExecution()
        assertEquals(AutomationWorkflowCompiler.ExecutionPhase.RUNNING, AutomationWorkflowCompiler.currentState().phase)

        AutomationWorkflowCompiler.triggerHumanTakeover("Owner override")
        assertEquals(AutomationWorkflowCompiler.ExecutionPhase.TAKEN_OVER, AutomationWorkflowCompiler.currentState().phase)
    }

    @Test
    fun compilerRejectsCyclicDagAndSensitiveCommands() {
        assertNull(AutomationWorkflowCompiler.compile("Bad Macro", "torch off; call Ravi"))
        val cyclic = listOf(
            AutomationWorkflowCompiler.CompiledNode("a", DirectDeviceCommand.Action("toggle_flashlight", false), listOf("b")),
            AutomationWorkflowCompiler.CompiledNode("b", DirectDeviceCommand.Action("set_media_volume", 20), listOf("a"))
        )
        assertFalse(AutomationWorkflowCompiler.isAcyclic(cyclic))
    }

    @Test
    fun dependencyValidationHandlesUnorderedBranchesWithoutParallelExecution() {
        val compiler = AutomationWorkflowCompiler
        val action = DirectDeviceCommand.Action("toggle_flashlight", false)
        val root = AutomationWorkflowCompiler.CompiledNode("root", action)
        val left = AutomationWorkflowCompiler.CompiledNode("left", action, listOf("root"))
        val right = AutomationWorkflowCompiler.CompiledNode("right", action, listOf("root"))
        val join = AutomationWorkflowCompiler.CompiledNode("join", action, listOf("left", "right"))
        assertEquals(listOf("root", "left", "right", "join"), compiler.topologicalOrder(listOf(join, left, right, root)))
        assertNull(compiler.topologicalOrder(listOf(join, root)))
        assertNull(compiler.topologicalOrder(listOf(root, root)))
        assertNull(compiler.topologicalOrder(listOf(root.copy(dependsOn = listOf("root")))))
        assertEquals(listOf("root", "left"), compiler.topologicalOrder(listOf(
            left.copy(dependsOn = listOf("root", "root")), root)))
        val long = (1..1000).map { index -> AutomationWorkflowCompiler.CompiledNode(
            "n$index", action, if (index == 1) emptyList() else listOf("n${index - 1}")) }
        assertEquals(long.map { it.id }, compiler.topologicalOrder(long.reversed()))
    }

    @Test
    fun hardwareShortcutPolicyPreventsMicrophoneAndCallConflicts() {
        val p = AutomationWorkflowCompiler.HardwareShortcutPolicy
        fun check(
            available: Boolean = true,
            foreground: Boolean = true,
            mainMicBusy: Boolean = false,
            micLeaseBusy: Boolean = false,
            ttsBusy: Boolean = false,
            echoBlocked: Boolean = false,
            bgLive: Boolean = false,
            lockContinuity: Boolean = false,
            headset: Boolean = false,
            audioNormal: Boolean = true,
            musicActive: Boolean = false,
            lastMs: Long = 0L,
            nowMs: Long = 10_000L
        ): Boolean = p.canTriggerShortcut(
            available, foreground, mainMicBusy, micLeaseBusy, ttsBusy, echoBlocked,
            bgLive, lockContinuity, headset, audioNormal, musicActive, lastMs, nowMs
        )

        assertTrue(check())
        assertTrue(check(headset = true, audioNormal = true, musicActive = false))
        assertFalse(check(available = false))
        assertFalse(check(foreground = false))
        assertFalse(check(mainMicBusy = true))
        assertFalse(check(micLeaseBusy = true))
        assertFalse(check(ttsBusy = true))
        assertFalse(check(echoBlocked = true))
        assertFalse(check(bgLive = true))
        assertFalse(check(lockContinuity = true))
        assertFalse(check(headset = true, audioNormal = false))
        assertFalse(check(headset = true, musicActive = true))
        assertFalse(check(lastMs = 8_000L, nowMs = 10_000L))
        assertTrue(check(lastMs = 7_500L, nowMs = 10_000L))
    }

    @Test
    fun textEditorTransformsAndCommandsWorkDeterministically() {
        assertEquals("hello", AutomationWorkflowCompiler.transformText("delete_last_word", "hello world"))
        assertEquals("Hello World", AutomationWorkflowCompiler.transformText("title_case", "hello world"))
        assertEquals("• First\n• Second", AutomationWorkflowCompiler.transformText("bullet_list", "First\nSecond"))
        assertEquals("Hello JARVIS", AutomationWorkflowCompiler.transformText("replace", "Hello World", "World -> JARVIS"))
        assertEquals("One. Two.", AutomationWorkflowCompiler.transformText("summarize_local", "One. Two. Three."))
        assertEquals("", AutomationWorkflowCompiler.transformText("clear", "anything"))
        assertNull(AutomationWorkflowCompiler.transformText("unknown_op", "text"))

        val edit = requireNotNull(DirectDeviceCommand.parsePlan("replace text foo with bar")).single()
        assertEquals("edit_focused_text", edit.tool)
        assertEquals("replace" to "foo->bar", edit.argument)
        assertEquals("replace", com.example.ai.LocalCommandRouter.arguments(edit).getString("operation"))
        assertEquals("foo->bar", com.example.ai.LocalCommandRouter.arguments(edit).getString("argument"))
        assertNull(DirectDeviceCommand.parsePlan("do not replace text foo with bar"))
        assertNull(DirectDeviceCommand.lockedHardwareAction("replace text foo with bar"))
        assertEquals("verified", AgentExecutionPolicy.resultStatus("edit_focused_text", "Text updated and verified."))

        val pause = requireNotNull(DirectDeviceCommand.parsePlan("pause workflow")).single()
        assertEquals("workflow_control", pause.tool)
        assertEquals("pause", pause.argument)
        assertEquals("pause", com.example.ai.LocalCommandRouter.arguments(pause).getString("command"))
        assertNull(DirectDeviceCommand.lockedHardwareAction("pause workflow"))
        assertEquals("dispatched_unverified", AgentExecutionPolicy.resultStatus("workflow_control", "Workflow pause requested; current step may finish."))
        assertEquals("dispatched_unverified", AgentExecutionPolicy.resultStatus("workflow_control", "Workflow resume requested."))
        assertEquals("verified", AgentExecutionPolicy.resultStatus("workflow_control", "Workflow status: phase=PAUSED, steps=1/2."))
        assertTrue(SmartAiTaskRouter.requiresPriorityLocalRoute("pause workflow"))
    }

    @Test
    fun resourceConcurrencyAndPermissionDiagnosisAreBounded() {
        assertEquals(1, AutomationWorkflowCompiler.maxParallelTasks(thermalStatus = 3, lowMemory = false, powerSaveMode = false))
        assertEquals(1, AutomationWorkflowCompiler.maxParallelTasks(thermalStatus = 0, lowMemory = true, powerSaveMode = false))
        assertEquals(2, AutomationWorkflowCompiler.maxParallelTasks(thermalStatus = 0, lowMemory = false, powerSaveMode = true))
        assertEquals(4, AutomationWorkflowCompiler.maxParallelTasks(thermalStatus = 0, lowMemory = false, powerSaveMode = false))
        assertNotNull(AutomationWorkflowCompiler.diagnosePermissionGap("set_dnd_mode", true, true, true, false))
        assertNull(AutomationWorkflowCompiler.diagnosePermissionGap("set_dnd_mode", true, true, true, true))
    }

    @Test
    fun runnerPolicyKeepsLocalCommandsAvailableAndExplainsActualPermissionFailures() {
        val c = AutomationWorkflowCompiler
        assertNull(c.evaluatePreconditions(AutomationWorkflowCompiler.Precondition(), 1, false, true))
        assertNotNull(c.evaluatePreconditions(AutomationWorkflowCompiler.Precondition(), 100, true, false))
        assertNotNull(c.evaluatePreconditions(AutomationWorkflowCompiler.Precondition(requireValidatedNetwork = true), 100, false, true))
        assertEquals(0L, c.interStepDelayMs(0, false, false))
        assertEquals(320L, c.interStepDelayMs(2, false, false))
        assertEquals(640L, c.interStepDelayMs(3, false, false))
        assertEquals(640L, c.interStepDelayMs(0, true, false))
        assertNotNull(c.permissionFailureHint("set_brightness", "System Settings permission not granted.", false, true, false, true, true))
        assertNull(c.permissionFailureHint("set_brightness", "Brightness request not verified.", false, true, false, true, true))
        assertNull(c.permissionFailureHint("set_brightness", "System Settings permission not granted.", true, true, false, true, true))
        assertNull(c.permissionFailureHint("toggle_flashlight", "Camera permission not granted.", false, true, false, true, true))
        assertNotNull(c.permissionFailureHint("set_dnd_mode", "Do Not Disturb policy access not granted.", false, true, true, true, false))
        assertNotNull(c.permissionFailureHint("edit_focused_text", "Accessibility Automation Service is OFF.", false, false, true, true, true))
    }

    @Test
    fun rollbackSnapshotRoundTripsOnce() {
        AutomationWorkflowCompiler.recordRollbackSnapshot(
            AutomationWorkflowCompiler.RollbackSnapshot(previousTorchOn = true, previousVolumePercent = 60, previousBrightnessPercent = 80)
        )
        val snap = requireNotNull(AutomationWorkflowCompiler.consumeRollbackSnapshot())
        assertEquals(true, snap.previousTorchOn)
        assertEquals(60, snap.previousVolumePercent)
        assertEquals(80, snap.previousBrightnessPercent)
        assertNull(AutomationWorkflowCompiler.consumeRollbackSnapshot())
    }

    @Test
    fun savedRoutineLifecycleTracksRealProgressAndRejectsParallelSession() {
        val compiler = AutomationWorkflowCompiler
        assertTrue(compiler.beginRoutine("test", 2))
        try {
            assertFalse(compiler.beginRoutine("overlap", 1))
            compiler.pauseExecution()
            assertTrue(compiler.routinePaused())
            compiler.resumeExecution()
            assertFalse(compiler.routinePaused())
            compiler.recordRoutineStep(1, true)
            assertEquals(1, compiler.stateFlow.value.completedSteps)
            assertTrue(compiler.stateFlow.value.lastCheckpointJson.contains("\"completed\":1"))
            compiler.recordRoutineStep(2, false)
            assertEquals(1, compiler.currentState().completedSteps)
            assertEquals(mapOf(1 to true, 2 to false), compiler.currentState().stepOutcomes)
            compiler.recordRoutineStep(3, true)
            assertEquals(mapOf(1 to true, 2 to false), compiler.currentState().stepOutcomes)
            compiler.triggerHumanTakeover("test")
            assertTrue(compiler.routineTakenOver())
        } finally {
            compiler.finishRoutine(false)
        }
        assertEquals(AutomationWorkflowCompiler.ExecutionPhase.TAKEN_OVER, compiler.currentState().phase)
        assertTrue(compiler.beginRoutine("next", 1))
        compiler.finishRoutine(true)
        assertEquals(AutomationWorkflowCompiler.ExecutionPhase.COMPLETED, compiler.currentState().phase)
    }

    @Test
    fun persistedProgressContainsNoCommandsAndNeverRestoresAnActiveSession() {
        val compiler = AutomationWorkflowCompiler
        val state = AutomationWorkflowCompiler.CommandCenterState(
            activeSkill = "private command text",
            phase = AutomationWorkflowCompiler.ExecutionPhase.RUNNING,
            completedSteps = 1, totalSteps = 3, auditTrail = listOf("private arguments")
        )
        val encoded = compiler.encodeProgress(state)
        assertFalse(encoded.contains("private"))
        assertEquals(AutomationWorkflowCompiler.StoredProgress(1, 3, "INTERRUPTED"), compiler.decodeProgress(encoded))
        assertEquals(AutomationWorkflowCompiler.StoredProgress(3, 3, "COMPLETED"),
            compiler.decodeProgress(compiler.encodeProgress(state.copy(
                phase = AutomationWorkflowCompiler.ExecutionPhase.COMPLETED, completedSteps = 3))))
        assertNull(compiler.decodeProgress("invalid"))
        assertNull(compiler.decodeProgress(compiler.encodeProgress(state.copy(completedSteps = 4))))
    }

    @Test
    fun masterFeatureMatrixCoversAll280IdsWithoutOverlap() {
        val m = AutomationWorkflowCompiler.MasterFeatureMatrix
        assertEquals(68, m.existingBaselineIds.size)
        assertEquals(61, m.restrictedIds.size)
        assertEquals(66, m.patch01Ids.size)
        assertEquals(85, m.patch02Ids.size)
        val all = m.existingBaselineIds + m.restrictedIds + m.patch01Ids + m.patch02Ids
        assertEquals(280, all.size)
        assertEquals((1..280).toSet(), all)
    }
}
