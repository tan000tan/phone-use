package com.phoneuse.agent.engine.agent

import com.phoneuse.agent.contract.ActionIntent
import com.phoneuse.agent.contract.ActionResult
import com.phoneuse.agent.contract.ControlChannel
import com.phoneuse.agent.contract.DeviceControlEngine
import com.phoneuse.agent.contract.RectBounds
import com.phoneuse.agent.contract.SafetyDecision
import com.phoneuse.agent.contract.SafetyGatekeeper
import com.phoneuse.agent.contract.SafetyPermitToken
import com.phoneuse.agent.contract.SafetyPolicy
import com.phoneuse.agent.contract.ScreenPerceptionEngine
import com.phoneuse.agent.contract.ScreenSnapshot
import com.phoneuse.agent.contract.TaskRunState
import com.phoneuse.agent.contract.TaskStatus
import com.phoneuse.agent.contract.ToolRegistry
import com.phoneuse.agent.contract.ToolSchema
import com.phoneuse.agent.contract.UiNodeCompact
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskSessionControllerTest {

    private fun snap(hash: String, label: String = "按钮") = ScreenSnapshot(
        timestampMs = 1000L,
        packageName = "com.example.app",
        screenHash = hash,
        compressedUiTree = "[0] $label",
        interactiveNodes = listOf(
            UiNodeCompact(
                index = 0,
                text = label,
                bounds = RectBounds(0, 0, 100, 50),
                clickable = true
            )
        )
    )

    private fun allowAllSafety() = object : SafetyGatekeeper {
        @Volatile
        private var stopped = false
        override suspend fun evaluate(
            intent: ActionIntent,
            snapshot: ScreenSnapshot,
            stepCount: Int
        ): SafetyDecision = if (stopped) {
            SafetyDecision.Deny("EMERGENCY_STOPPED")
        } else {
            SafetyDecision.Allow(SafetyPermitToken("tok-$stepCount", 1000L, snapshot.screenHash))
        }

        override suspend fun verifyPostApproval(
            request: com.phoneuse.agent.contract.ApprovalRequest,
            currentSnapshot: ScreenSnapshot
        ): SafetyDecision = SafetyDecision.Allow(SafetyPermitToken("post", 1000L, currentSnapshot.screenHash))

        override fun triggerEmergencyStop(source: String) {
            stopped = true
        }

        override fun isEmergencyStopped(): Boolean = stopped

        override fun resetEmergencyStop() {
            stopped = false
        }
    }

    @Test
    fun `pause cancels execution, discards stale snapshot, and resume re-reads screen with supplemental instruction`() = runTest {
        var currentSnapshot = snap("before_pause_hash", "广告")
        val captureHistory = mutableListOf<String>()
        val perception = object : ScreenPerceptionEngine {
            override suspend fun captureSnapshot(includeSoMAnnotation: Boolean): ScreenSnapshot {
                captureHistory.add(currentSnapshot.screenHash)
                return currentSnapshot
            }
        }
        val firstLlmEntered = CompletableDeferred<Unit>()
        val blockFirstLlm = CompletableDeferred<Unit>()
        val capturedLlmRequests = mutableListOf<AgentLlmRequest>()
        var callCount = 0

        val llm = AgentLlmPort { req ->
            capturedLlmRequests.add(req)
            callCount++
            if (callCount == 1) {
                firstLlmEntered.complete(Unit)
                blockFirstLlm.await()
                """{"action":"tap","nodeIndex":0,"reason":"step 1"}"""
            } else {
                """{"action":"finish","summary":"按补充指令完成"}"""
            }
        }
        val control = object : DeviceControlEngine {
            override suspend fun execute(intent: ActionIntent, token: SafetyPermitToken): ActionResult =
                ActionResult(success = true, channelUsed = ControlChannel.ACCESSIBILITY, durationMs = 5L)
        }
        val toolRegistry = object : ToolRegistry {
            override fun listTools(readOnlyOnly: Boolean): List<ToolSchema> = emptyList()
            override suspend fun invoke(toolName: String, argumentsJson: String, token: SafetyPermitToken): ActionResult =
                error("unused")
        }
        val safety = allowAllSafety()
        val orchestrator = AgentOrchestrator(
            perceptionEngine = perception,
            safetyGatekeeper = safety,
            deviceControlEngine = control,
            toolRegistry = toolRegistry,
            llmPort = llm,
            approvalPromptPort = ApprovalPromptPort { ApprovalOutcome.Approved() },
            clockMs = { 1000L }
        )
        val controller = TaskSessionController(orchestrator, perception, safety, scope = this)

        controller.start(taskId = "t-pause", goal = "打开首页")
        firstLlmEntered.await()
        assertEquals("before_pause_hash", controller.currentActiveSnapshot()?.screenHash)

        // Pause immediately cancels running job & drops cached snapshot
        controller.pause("用户暂停调整页面")
        assertEquals(TaskStatus.WAITING_USER_TAKEOVER, controller.state.value.status)
        assertNull(controller.currentActiveSnapshot())

        // User manually changes the phone screen while paused
        currentSnapshot = snap("after_resume_fresh_hash", "跳过")

        // Resume with supplemental instruction
        val resumed = controller.resumeAndAwait(
            supplementalInstruction = "不要点广告，直接完成任务",
            policy = SafetyPolicy()
        )

        assertEquals(TaskStatus.COMPLETED, resumed.state.status)
        assertEquals("after_resume_fresh_hash", resumed.state.lastScreenHash)
        assertTrue(captureHistory.last() == "after_resume_fresh_hash")
        val lastLlmPrompt = capturedLlmRequests.last().messages.joinToString("\n") { it.content }
        assertTrue(lastLlmPrompt.contains("不要点广告，直接完成任务"))
        assertTrue(lastLlmPrompt.contains("跳过"))
    }

    @Test
    fun `exports and restores TaskRunState checkpoint across sessions`() = runTest {
        val currentSnapshot = snap("h_resume")
        val perception = object : ScreenPerceptionEngine {
            override suspend fun captureSnapshot(includeSoMAnnotation: Boolean): ScreenSnapshot = currentSnapshot
        }
        val llm = AgentLlmPort { req ->
            val joined = req.messages.joinToString("\n") { it.content }
            assertTrue("Should include restored history", joined.contains("上一步点击了登录"))
            """{"action":"finish","summary":"断点恢复完成"}"""
        }
        val control = object : DeviceControlEngine {
            override suspend fun execute(intent: ActionIntent, token: SafetyPermitToken): ActionResult =
                ActionResult(success = true, channelUsed = ControlChannel.ACCESSIBILITY, durationMs = 5L)
        }
        val toolRegistry = object : ToolRegistry {
            override fun listTools(readOnlyOnly: Boolean): List<ToolSchema> = emptyList()
            override suspend fun invoke(toolName: String, argumentsJson: String, token: SafetyPermitToken): ActionResult =
                error("unused")
        }
        val safety = allowAllSafety()
        val orchestrator = AgentOrchestrator(
            perceptionEngine = perception,
            safetyGatekeeper = safety,
            deviceControlEngine = control,
            toolRegistry = toolRegistry,
            llmPort = llm,
            approvalPromptPort = ApprovalPromptPort { ApprovalOutcome.Approved() },
            clockMs = { 1000L }
        )

        val checkpoint = AgentCheckpoint(
            taskId = "task-cp",
            goal = "完成签到",
            stepCount = 3,
            effectiveMaxSteps = 40,
            lastScreenHash = "h_old",
            historyEntries = listOf(
                AgentHistoryEntry(
                    stepIndex = 2,
                    routePhase = "ROUTE_L2_TREE",
                    screenHash = "h_old",
                    packageName = "com.example.app",
                    actionSummary = "上一步点击了登录",
                    outcomeSummary = "成功"
                )
            ),
            totalCompletedSteps = 3
        )
        val savedState = TaskRunState(
            taskId = "task-cp",
            goal = "完成签到",
            status = TaskStatus.WAITING_USER_TAKEOVER,
            stepCount = 3,
            lastScreenHash = "h_old",
            checkpointJson = AgentCheckpointCodec.encode(checkpoint),
            sessionExemptedCategories = setOf(com.phoneuse.agent.contract.ActionCategory.FORM_SUBMIT_OR_CONFIRM)
        )

        val controller = TaskSessionController(orchestrator, perception, safety, scope = this)
        val exportedJson = TaskRunStateSerializer.encode(savedState)
        val restoredState = TaskRunStateSerializer.decode(exportedJson)
        assertEquals(savedState, restoredState)

        controller.restoreFromState(restoredState)
        assertNotNull(controller.exportCheckpointJson())

        val result = controller.resumeAndAwait()
        assertEquals(TaskStatus.COMPLETED, result.state.status)
        assertEquals(4, result.state.stepCount)
        assertEquals("h_resume", result.state.lastScreenHash)
        assertEquals(
            setOf(com.phoneuse.agent.contract.ActionCategory.FORM_SUBMIT_OR_CONFIRM),
            result.state.sessionExemptedCategories
        )
    }

    @Test
    fun `emergencyStop triggers safety gatekeeper and sets STOPPED_BY_EMERGENCY`() = runTest {
        val perception = object : ScreenPerceptionEngine {
            override suspend fun captureSnapshot(includeSoMAnnotation: Boolean): ScreenSnapshot = snap("h1")
        }
        val enteredLlm = CompletableDeferred<Unit>()
        val holdLlm = CompletableDeferred<Unit>()
        val llm = AgentLlmPort {
            enteredLlm.complete(Unit)
            holdLlm.await()
            """{"action":"finish","summary":"never"}"""
        }
        val control = object : DeviceControlEngine {
            override suspend fun execute(intent: ActionIntent, token: SafetyPermitToken): ActionResult =
                ActionResult(success = true, channelUsed = ControlChannel.ACCESSIBILITY, durationMs = 5L)
        }
        val toolRegistry = object : ToolRegistry {
            override fun listTools(readOnlyOnly: Boolean): List<ToolSchema> = emptyList()
            override suspend fun invoke(toolName: String, argumentsJson: String, token: SafetyPermitToken): ActionResult =
                error("unused")
        }
        val safety = allowAllSafety()
        val orchestrator = AgentOrchestrator(
            perceptionEngine = perception,
            safetyGatekeeper = safety,
            deviceControlEngine = control,
            toolRegistry = toolRegistry,
            llmPort = llm,
            approvalPromptPort = ApprovalPromptPort { ApprovalOutcome.Approved() },
            clockMs = { 1000L }
        )
        val controller = TaskSessionController(orchestrator, perception, safety, scope = this)

        controller.start("t-emg", "测试急停")
        enteredLlm.await()
        controller.emergencyStop("FLOATING_BUTTON")

        assertTrue(safety.isEmergencyStopped())
        assertEquals(TaskStatus.STOPPED_BY_EMERGENCY, controller.state.value.status)
        assertNull(controller.currentActiveSnapshot())
    }
}
