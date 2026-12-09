package com.phoneuse.agent.engine.agent

import com.phoneuse.agent.contract.ActionCategory
import com.phoneuse.agent.contract.ActionIntent
import com.phoneuse.agent.contract.ActionResult
import com.phoneuse.agent.contract.ApprovalRequest
import com.phoneuse.agent.contract.ControlChannel
import com.phoneuse.agent.contract.ContractErrorCode
import com.phoneuse.agent.contract.DeviceControlEngine
import com.phoneuse.agent.contract.ExecutionTraceEvent
import com.phoneuse.agent.contract.RectBounds
import com.phoneuse.agent.contract.RiskLevel
import com.phoneuse.agent.contract.SafetyDecision
import com.phoneuse.agent.contract.SafetyGatekeeper
import com.phoneuse.agent.contract.SafetyMode
import com.phoneuse.agent.contract.SafetyPermitToken
import com.phoneuse.agent.contract.SafetyPolicy
import com.phoneuse.agent.contract.ScreenPerceptionEngine
import com.phoneuse.agent.contract.ScreenSnapshot
import com.phoneuse.agent.contract.SkillManifest
import com.phoneuse.agent.contract.TaskRunState
import com.phoneuse.agent.contract.TaskStatus
import com.phoneuse.agent.contract.ToolRegistry
import com.phoneuse.agent.contract.ToolSchema
import com.phoneuse.agent.contract.TracePhase
import com.phoneuse.agent.contract.UiNodeCompact
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentOrchestratorTest {

    private class FakePerception(
        private val snapshots: MutableList<ScreenSnapshot>
    ) : ScreenPerceptionEngine {
        var captureCount = 0
        override suspend fun captureSnapshot(includeSoMAnnotation: Boolean): ScreenSnapshot {
            captureCount++
            val base = if (snapshots.size > 1) snapshots.removeAt(0) else snapshots.first()
            return if (includeSoMAnnotation && base.annotatedScreenshotPath == null) {
                base.copy(annotatedScreenshotPath = "/tmp/som_${captureCount}.png")
            } else {
                base
            }
        }
    }

    private fun makeSnapshot(
        hash: String,
        pkg: String = "com.demo.app",
        isSecureFlag: Boolean = false
    ) = ScreenSnapshot(
        timestampMs = 1000L,
        packageName = pkg,
        screenHash = hash,
        isSecureFlag = isSecureFlag,
        compressedUiTree = "[0] 按钮",
        interactiveNodes = listOf(
            UiNodeCompact(
                index = 0,
                text = "按钮",
                bounds = RectBounds(0, 0, 100, 60),
                clickable = true
            )
        )
    )

    private class RecordingSink : AgentEventSink {
        val traces = mutableListOf<ExecutionTraceEvent>()
        val states = mutableListOf<TaskRunState>()
        override suspend fun onTraceEvent(event: ExecutionTraceEvent) {
            traces.add(event)
        }

        override suspend fun onStateChanged(state: TaskRunState) {
            states.add(state)
        }
    }

    private class StubSafetyGatekeeper(
        private val onEvaluate: (ActionIntent, ScreenSnapshot, Int) -> SafetyDecision,
        private val onVerifyPostApproval: (ApprovalRequest, ScreenSnapshot) -> SafetyDecision = { req, snap ->
            if (req.capturedScreenHash == snap.screenHash) {
                SafetyDecision.Allow(
                    SafetyPermitToken("post_${req.requestId}", 2000L, snap.screenHash)
                )
            } else {
                SafetyDecision.Deny("${ContractErrorCode.SCREEN_DRIFT.code}: screen changed")
            }
        }
    ) : SafetyGatekeeper {
        var emergencyStopped = false
        var verifyPostApprovalCalls = 0
        override suspend fun evaluate(
            intent: ActionIntent,
            snapshot: ScreenSnapshot,
            stepCount: Int
        ): SafetyDecision {
            if (emergencyStopped) return SafetyDecision.Deny("EMERGENCY_STOPPED")
            return onEvaluate(intent, snapshot, stepCount)
        }

        override suspend fun verifyPostApproval(
            request: ApprovalRequest,
            currentSnapshot: ScreenSnapshot
        ): SafetyDecision {
            verifyPostApprovalCalls++
            return onVerifyPostApproval(request, currentSnapshot)
        }

        override fun triggerEmergencyStop(source: String) {
            emergencyStopped = true
        }

        override fun isEmergencyStopped(): Boolean = emergencyStopped

        override fun resetEmergencyStop() {
            emergencyStopped = false
        }
    }

    @Test
    fun `completes full ReAct loop with approval, verifyPostApproval, device execute and traces`() = runTest {
        val perception = FakePerception(
            mutableListOf(
                makeSnapshot("h1"),
                makeSnapshot("h1"), // post-approval re-read stays on h1
                makeSnapshot("h2")  // after tap, screen moves to h2
            )
        )
        val executedIntents = mutableListOf<Pair<ActionIntent, SafetyPermitToken>>()
        val control = object : DeviceControlEngine {
            override suspend fun execute(intent: ActionIntent, token: SafetyPermitToken): ActionResult {
                executedIntents.add(intent to token)
                return ActionResult(success = true, channelUsed = ControlChannel.ACCESSIBILITY, durationMs = 25L)
            }
        }
        val toolRegistry = object : ToolRegistry {
            override fun listTools(readOnlyOnly: Boolean): List<ToolSchema> = emptyList()
            override suspend fun invoke(toolName: String, argumentsJson: String, token: SafetyPermitToken): ActionResult =
                error("unused")
        }
        val safety = StubSafetyGatekeeper(
            onEvaluate = { intent, snap, _ ->
                if (intent is ActionIntent.Tap) {
                    SafetyDecision.RequireApproval(
                        ApprovalRequest(
                            requestId = "req-1",
                            intent = intent,
                            riskReason = "提交表单",
                            capturedScreenHash = snap.screenHash,
                            previewText = "点击按钮"
                        )
                    )
                } else {
                    SafetyDecision.Allow(SafetyPermitToken("tok-1", 1000L, snap.screenHash))
                }
            }
        )
        val llmResponses = ArrayDeque(
            listOf(
                """{"action":"tap","nodeIndex":0,"reason":"提交"}""",
                """{"action":"finish","summary":"任务已完成"}"""
            )
        )
        val llm = AgentLlmPort { llmResponses.removeFirst() }
        val approvalPort = ApprovalPromptPort {
            ApprovalOutcome.Approved(exemptedCategory = ActionCategory.FORM_SUBMIT_OR_CONFIRM)
        }
        val sink = RecordingSink()

        val orchestrator = AgentOrchestrator(
            perceptionEngine = perception,
            safetyGatekeeper = safety,
            deviceControlEngine = control,
            toolRegistry = toolRegistry,
            llmPort = llm,
            approvalPromptPort = approvalPort,
            eventSink = sink,
            clockMs = { 1000L }
        )

        val result = orchestrator.run(taskId = "t1", goal = "提交信息")

        assertEquals(TaskStatus.COMPLETED, result.state.status)
        assertEquals(2, result.state.stepCount)
        assertTrue(ActionCategory.FORM_SUBMIT_OR_CONFIRM in result.state.sessionExemptedCategories)
        assertEquals(1, safety.verifyPostApprovalCalls)
        assertEquals(1, executedIntents.size)
        assertEquals("post_req-1", executedIntents.first().second.tokenId)
        assertTrue(sink.states.any { it.status == TaskStatus.WAITING_APPROVAL })
        assertTrue(sink.traces.any { it.phase == TracePhase.PERCEIVE })
        assertTrue(sink.traces.any { it.phase == TracePhase.SAFETY_CHECK })
        assertTrue(sink.traces.any { it.phase == TracePhase.EXECUTE })
        assertNotNull(result.state.checkpointJson)
    }

    @Test
    fun `blocks execution when post-approval screen drifts and re-plans`() = runTest {
        val perception = FakePerception(
            mutableListOf(
                makeSnapshot("h1"),
                makeSnapshot("h_drifted"), // screen drifted during approval!
                makeSnapshot("h_drifted")  // next loop step perceives new screen
            )
        )
        var deviceExecCount = 0
        val control = object : DeviceControlEngine {
            override suspend fun execute(intent: ActionIntent, token: SafetyPermitToken): ActionResult {
                deviceExecCount++
                return ActionResult(success = true, channelUsed = ControlChannel.ACCESSIBILITY, durationMs = 10L)
            }
        }
        val toolRegistry = object : ToolRegistry {
            override fun listTools(readOnlyOnly: Boolean): List<ToolSchema> = emptyList()
            override suspend fun invoke(toolName: String, argumentsJson: String, token: SafetyPermitToken): ActionResult =
                error("unused")
        }
        val safety = StubSafetyGatekeeper(
            onEvaluate = { intent, snap, _ ->
                if (snap.screenHash == "h1") {
                    SafetyDecision.RequireApproval(
                        ApprovalRequest("req-drift", intent, "确认", snap.screenHash, "点击")
                    )
                } else {
                    SafetyDecision.Allow(SafetyPermitToken("tok", 1000L, snap.screenHash))
                }
            }
        )
        val llmResponses = ArrayDeque(
            listOf(
                """{"action":"tap","nodeIndex":0,"reason":"点旧界面"}""",
                """{"action":"finish","summary":"发现页面跳转后结束"}"""
            )
        )
        val orchestrator = AgentOrchestrator(
            perceptionEngine = perception,
            safetyGatekeeper = safety,
            deviceControlEngine = control,
            toolRegistry = toolRegistry,
            llmPort = AgentLlmPort { llmResponses.removeFirst() },
            approvalPromptPort = ApprovalPromptPort { ApprovalOutcome.Approved() },
            clockMs = { 1000L }
        )

        val result = orchestrator.run(taskId = "t-drift", goal = "测试防漂移")

        assertEquals(0, deviceExecCount)
        assertEquals(1, safety.verifyPostApprovalCalls)
        assertEquals(TaskStatus.COMPLETED, result.state.status)
    }

    @Test
    fun `enforces ToolPermitGuardPort before invoking ToolRegistry and blocks replay token`() = runTest {
        val perception = FakePerception(
            mutableListOf(
                makeSnapshot("h1"),
                makeSnapshot("h1"),
                makeSnapshot("h2")
            )
        )
        var toolInvokeCount = 0
        val toolRegistry = object : ToolRegistry {
            override fun listTools(readOnlyOnly: Boolean): List<ToolSchema> = listOf(
                ToolSchema("read_notes", "read notes", "{}", isReadOnly = true, riskLevel = RiskLevel.LOW)
            )

            override suspend fun invoke(
                toolName: String,
                argumentsJson: String,
                token: SafetyPermitToken
            ): ActionResult {
                toolInvokeCount++
                return ActionResult(success = true, channelUsed = ControlChannel.TOOL, message = "ok", durationMs = 5L)
            }
        }
        val control = object : DeviceControlEngine {
            override suspend fun execute(intent: ActionIntent, token: SafetyPermitToken): ActionResult =
                error("unused")
        }
        // Intentionally returns the SAME tokenId twice to verify single-use replay guard!
        val safety = StubSafetyGatekeeper(
            onEvaluate = { _, snap, _ ->
                SafetyDecision.Allow(SafetyPermitToken("reused-token", 1000L, snap.screenHash))
            }
        )
        val llmResponses = ArrayDeque(
            listOf(
                """{"action":"invoke_tool","toolName":"read_notes","argumentsJson":"{}","reason":"read 1"}""",
                """{"action":"invoke_tool","toolName":"read_notes","argumentsJson":"{}","reason":"read 2"}""",
                """{"action":"finish","summary":"done"}"""
            )
        )
        val orchestrator = AgentOrchestrator(
            perceptionEngine = perception,
            safetyGatekeeper = safety,
            deviceControlEngine = control,
            toolRegistry = toolRegistry,
            llmPort = AgentLlmPort { llmResponses.removeFirst() },
            approvalPromptPort = ApprovalPromptPort { ApprovalOutcome.Approved() },
            toolPermitGuard = InMemoryToolPermitGuard(clockMs = { 1000L }),
            clockMs = { 1000L }
        )

        val result = orchestrator.run(taskId = "t-tool", goal = "读笔记")

        assertEquals(1, toolInvokeCount)
        assertEquals(TaskStatus.COMPLETED, result.state.status)
    }

    @Test
    fun `feeds SafetyDecision Deny back to planner and fails after consecutive denial threshold`() = runTest {
        val perception = FakePerception(mutableListOf(makeSnapshot("h1")))
        val control = object : DeviceControlEngine {
            override suspend fun execute(intent: ActionIntent, token: SafetyPermitToken): ActionResult =
                error("should not execute denied intent")
        }
        val toolRegistry = object : ToolRegistry {
            override fun listTools(readOnlyOnly: Boolean): List<ToolSchema> = emptyList()
            override suspend fun invoke(toolName: String, argumentsJson: String, token: SafetyPermitToken): ActionResult =
                error("unused")
        }
        val safety = StubSafetyGatekeeper(
            onEvaluate = { _, _, _ -> SafetyDecision.Deny("forbidden action") }
        )
        val capturedPrompts = mutableListOf<AgentLlmRequest>()
        val llm = AgentLlmPort { req ->
            capturedPrompts.add(req)
            """{"action":"tap","nodeIndex":0,"reason":"try again"}"""
        }
        val orchestrator = AgentOrchestrator(
            perceptionEngine = perception,
            safetyGatekeeper = safety,
            deviceControlEngine = control,
            toolRegistry = toolRegistry,
            llmPort = llm,
            approvalPromptPort = ApprovalPromptPort { ApprovalOutcome.Approved() },
            config = AgentEngineConfig(maxConsecutiveSafetyDenials = 3),
            clockMs = { 1000L }
        )

        val result = orchestrator.run(taskId = "t-deny", goal = "尝试敏感操作")

        assertEquals(TaskStatus.FAILED, result.state.status)
        assertEquals(3, capturedPrompts.size)
        assertTrue(capturedPrompts[1].messages.any { "forbidden action" in it.content })
    }

    @Test
    fun `respects skill maxStepsOverride and terminates immediately on emergency stop or AskUserTakeover`() = runTest {
        val perception = FakePerception(mutableListOf(makeSnapshot("h1", pkg = "com.course.app")))
        val control = object : DeviceControlEngine {
            override suspend fun execute(intent: ActionIntent, token: SafetyPermitToken): ActionResult =
                ActionResult(success = true, channelUsed = ControlChannel.ACCESSIBILITY, durationMs = 5L)
        }
        val toolRegistry = object : ToolRegistry {
            override fun listTools(readOnlyOnly: Boolean): List<ToolSchema> = emptyList()
            override suspend fun invoke(toolName: String, argumentsJson: String, token: SafetyPermitToken): ActionResult =
                error("unused")
        }
        val safety = StubSafetyGatekeeper(
            onEvaluate = { _, snap, _ ->
                SafetyDecision.Allow(SafetyPermitToken("tok", 1000L, snap.screenHash))
            }
        )
        val skill = SkillManifest(
            id = "course-skill",
            targetPackages = listOf("com.course.app"),
            triggerKeywords = listOf("课程"),
            markdownBody = "刷课",
            version = "1.0",
            maxStepsOverride = 5,
            enabled = true
        )
        val matcher = PackageSkillMatcher()
        var steps = 0
        val llm = AgentLlmPort {
            steps++
            if (steps >= 3) {
                """{"action":"ask_user_takeover","prompt":"请手动验证","reason":"captcha"}"""
            } else {
                """{"action":"wait","durationMs":100,"reason":"wait"}"""
            }
        }
        // Global policy maxStepsPerTask = 1, but skill overrides to 5!
        val orchestrator = AgentOrchestrator(
            perceptionEngine = perception,
            safetyGatekeeper = safety,
            deviceControlEngine = control,
            toolRegistry = toolRegistry,
            llmPort = llm,
            approvalPromptPort = ApprovalPromptPort { ApprovalOutcome.Approved() },
            skillMatcher = matcher,
            clockMs = { 1000L }
        )

        val result = orchestrator.run(
            taskId = "t-skill",
            goal = "学习课程",
            policy = SafetyPolicy(mode = SafetyMode.AUTO, maxStepsPerTask = 1),
            activeSkills = listOf(skill)
        )

        assertEquals(TaskStatus.WAITING_USER_TAKEOVER, result.state.status)
        assertEquals(3, result.state.stepCount)

        // Now verify emergency stop takes immediate precedence
        safety.triggerEmergencyStop("VOLUME_DOWN_X2")
        val stoppedResult = orchestrator.run(taskId = "t-stop", goal = "test")
        assertEquals(TaskStatus.STOPPED_BY_EMERGENCY, stoppedResult.state.status)
    }

    @Test
    fun `loop breaker escalates L3, injects reflection, and trips to WAITING_USER_TAKEOVER`() = runTest {
        val perception = FakePerception(mutableListOf(makeSnapshot("stuck_hash")))
        val control = object : DeviceControlEngine {
            override suspend fun execute(intent: ActionIntent, token: SafetyPermitToken): ActionResult =
                ActionResult(success = true, channelUsed = ControlChannel.ACCESSIBILITY, durationMs = 5L)
        }
        val toolRegistry = object : ToolRegistry {
            override fun listTools(readOnlyOnly: Boolean): List<ToolSchema> = emptyList()
            override suspend fun invoke(toolName: String, argumentsJson: String, token: SafetyPermitToken): ActionResult =
                error("unused")
        }
        val safety = StubSafetyGatekeeper(
            onEvaluate = { _, snap, _ ->
                SafetyDecision.Allow(SafetyPermitToken("tok", 1000L, snap.screenHash))
            }
        )
        val requests = mutableListOf<AgentLlmRequest>()
        val llm = AgentLlmPort { req ->
            requests.add(req)
            """{"action":"tap","nodeIndex":0,"reason":"keep tapping stuck button"}"""
        }
        val orchestrator = AgentOrchestrator(
            perceptionEngine = perception,
            safetyGatekeeper = safety,
            deviceControlEngine = control,
            toolRegistry = toolRegistry,
            llmPort = llm,
            approvalPromptPort = ApprovalPromptPort { ApprovalOutcome.Approved() },
            clockMs = { 1000L }
        )

        val result = orchestrator.run(taskId = "t-loop", goal = "点击无响应按钮")

        assertEquals(TaskStatus.WAITING_USER_TAKEOVER, result.state.status)
        assertEquals(6, result.state.stepCount)
        assertEquals(6, requests.size)
        // Steps 0..1 use PLANNER, Steps 2..5 escalate to VISION
        assertEquals(com.phoneuse.agent.contract.ModelRole.PLANNER, requests[0].role)
        assertEquals(com.phoneuse.agent.contract.ModelRole.PLANNER, requests[1].role)
        assertEquals(com.phoneuse.agent.contract.ModelRole.VISION, requests[2].role)
        assertEquals(com.phoneuse.agent.contract.ModelRole.VISION, requests[4].role)
        // Step 4 & 5 receive reflection prompt
        assertTrue(requests[4].messages.any { "反思" in it.content || "未变化" in it.content })
    }

    @Test
    fun `suspends on approval rejection and fails on Abort intent`() = runTest {
        val perception = FakePerception(mutableListOf(makeSnapshot("h1")))
        val control = object : DeviceControlEngine {
            override suspend fun execute(intent: ActionIntent, token: SafetyPermitToken): ActionResult =
                error("unused")
        }
        val toolRegistry = object : ToolRegistry {
            override fun listTools(readOnlyOnly: Boolean): List<ToolSchema> = emptyList()
            override suspend fun invoke(toolName: String, argumentsJson: String, token: SafetyPermitToken): ActionResult =
                error("unused")
        }
        val safety = StubSafetyGatekeeper(
            onEvaluate = { intent, snap, _ ->
                SafetyDecision.RequireApproval(
                    ApprovalRequest("req-rej", intent, "危险操作", snap.screenHash, "点击")
                )
            }
        )
        val orchestratorReject = AgentOrchestrator(
            perceptionEngine = perception,
            safetyGatekeeper = safety,
            deviceControlEngine = control,
            toolRegistry = toolRegistry,
            llmPort = AgentLlmPort { """{"action":"tap","nodeIndex":0,"reason":"dangerous"}""" },
            approvalPromptPort = ApprovalPromptPort { ApprovalOutcome.Rejected("用户取消") },
            clockMs = { 1000L }
        )
        val rejResult = orchestratorReject.run(taskId = "t-rej", goal = "test reject")
        assertEquals(TaskStatus.WAITING_USER_TAKEOVER, rejResult.state.status)

        val orchestratorAbort = AgentOrchestrator(
            perceptionEngine = perception,
            safetyGatekeeper = safety,
            deviceControlEngine = control,
            toolRegistry = toolRegistry,
            llmPort = AgentLlmPort { """{"action":"abort","reason":"目标应用不存在"}""" },
            approvalPromptPort = ApprovalPromptPort { ApprovalOutcome.Approved() },
            clockMs = { 1000L }
        )
        val abortResult = orchestratorAbort.run(taskId = "t-abort", goal = "test abort")
        assertEquals(TaskStatus.FAILED, abortResult.state.status)
    }
}
