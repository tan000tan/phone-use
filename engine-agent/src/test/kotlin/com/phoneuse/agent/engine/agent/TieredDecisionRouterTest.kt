package com.phoneuse.agent.engine.agent

import com.phoneuse.agent.contract.ActionIntent
import com.phoneuse.agent.contract.ModelRole
import com.phoneuse.agent.contract.RectBounds
import com.phoneuse.agent.contract.ScreenPerceptionEngine
import com.phoneuse.agent.contract.ScreenSnapshot
import com.phoneuse.agent.contract.SkillManifest
import com.phoneuse.agent.contract.TracePhase
import com.phoneuse.agent.contract.UiNodeCompact
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TieredDecisionRouterTest {

    private fun snapshot(
        hash: String = "hash_1",
        pkg: String = "com.example.app",
        nodes: List<UiNodeCompact> = listOf(
            UiNodeCompact(
                index = 0,
                text = "确认",
                bounds = RectBounds(0, 0, 100, 50),
                clickable = true
            )
        ),
        isSecureFlag: Boolean = false,
        somPath: String? = null
    ) = ScreenSnapshot(
        timestampMs = 1000L,
        packageName = pkg,
        screenHash = hash,
        isSecureFlag = isSecureFlag,
        compressedUiTree = if (nodes.isEmpty()) "" else "[0] 确认",
        interactiveNodes = nodes,
        annotatedScreenshotPath = somPath
    )

    @Test
    fun `L1 skill fast path executes with zero LLM calls and preserves maxStepsOverride`() = runTest {
        var llmCalls = 0
        val llmPort = AgentLlmPort {
            llmCalls++
            """{"action":"finish","summary":"should not be called"}"""
        }
        val perception = object : ScreenPerceptionEngine {
            override suspend fun captureSnapshot(includeSoMAnnotation: Boolean): ScreenSnapshot =
                snapshot()
        }
        val skill = SkillManifest(
            id = "chaoxing-course",
            targetPackages = listOf("com.chaoxing.mobile"),
            triggerKeywords = listOf("网课"),
            markdownBody = "自动下一集",
            version = "1.0.0",
            maxStepsOverride = 200,
            enabled = true
        )
        val matcher = SkillMatcherPort { snap, _, skills, _ ->
            val hit = skills.firstOrNull { it.enabled && snap.packageName in it.targetPackages }
            if (hit != null) {
                SkillMatchResult.FastPathAction(
                    skill = hit,
                    intent = ActionIntent.Tap(nodeIndex = 0, reason = "L1 技能点击下一集")
                )
            } else {
                SkillMatchResult.NoMatch
            }
        }
        val router = TieredDecisionRouter(perception, llmPort, matcher)

        val decision = router.route(
            RouteContext(
                goal = "刷网课",
                snapshot = snapshot(pkg = "com.chaoxing.mobile"),
                activeSkills = listOf(skill),
                availableTools = emptyList(),
                history = emptyList(),
                totalCompletedSteps = 0,
                stepCount = 0
            )
        )

        assertEquals(0, llmCalls)
        assertEquals(TracePhase.ROUTE_L1_SKILL, decision.routePhase)
        assertEquals(200, decision.matchedSkill?.maxStepsOverride)
        assertEquals(ActionIntent.Tap(nodeIndex = 0, reason = "L1 技能点击下一集"), decision.intent)
    }

    @Test
    fun `L2 repairs invalid JSON within retry budget`() = runTest {
        val requests = mutableListOf<AgentLlmRequest>()
        val responses = ArrayDeque(
            listOf(
                "not a json at all",
                """{"action":"tap","reason":"missing nodeIndex"}""",
                """{"action":"tap","nodeIndex":0,"reason":"repaired"}"""
            )
        )
        val llmPort = AgentLlmPort { req ->
            requests.add(req)
            responses.removeFirst()
        }
        val perception = object : ScreenPerceptionEngine {
            override suspend fun captureSnapshot(includeSoMAnnotation: Boolean): ScreenSnapshot =
                snapshot()
        }
        val router = TieredDecisionRouter(perception, llmPort, maxJsonRepairAttempts = 2)

        val decision = router.route(
            RouteContext(
                goal = "点击确认",
                snapshot = snapshot(),
                activeSkills = emptyList(),
                availableTools = emptyList(),
                history = emptyList(),
                totalCompletedSteps = 0,
                stepCount = 0
            )
        )

        assertEquals(3, requests.size)
        assertTrue(requests.all { it.role == ModelRole.PLANNER })
        assertEquals(TracePhase.ROUTE_L2_TREE, decision.routePhase)
        assertEquals(ActionIntent.Tap(nodeIndex = 0, reason = "repaired"), decision.intent)
        assertEquals(3, decision.llmAttempts)
    }

    @Test
    fun `L3 escalates on RequestVision, empty interactive nodes, or forceVision`() = runTest {
        var somCaptured = 0
        val perception = object : ScreenPerceptionEngine {
            override suspend fun captureSnapshot(includeSoMAnnotation: Boolean): ScreenSnapshot {
                if (includeSoMAnnotation) somCaptured++
                return snapshot(
                    nodes = emptyList(),
                    somPath = if (includeSoMAnnotation) "/tmp/som_1.png" else null
                )
            }
        }
        val rolesSeen = mutableListOf<ModelRole>()
        val pathsSeen = mutableListOf<String?>()
        val llmPort = AgentLlmPort { req ->
            rolesSeen.add(req.role)
            pathsSeen.add(req.annotatedScreenshotPath)
            if (req.role == ModelRole.PLANNER) {
                """{"action":"request_vision","reason":"need visual grounding"}"""
            } else {
                """{"action":"tap","normalizedX":0.4,"normalizedY":0.6,"reason":"vision tap"}"""
            }
        }
        val router = TieredDecisionRouter(perception, llmPort)

        // Case 1: L2 returns RequestVision
        val d1 = router.route(
            RouteContext(
                goal = "点击画布按钮",
                snapshot = snapshot(),
                activeSkills = emptyList(),
                availableTools = emptyList(),
                history = emptyList(),
                totalCompletedSteps = 0,
                stepCount = 0
            )
        )
        assertEquals(TracePhase.ROUTE_L3_VLM, d1.routePhase)
        assertTrue(d1.escalatedToVision)
        assertEquals(listOf(ModelRole.PLANNER, ModelRole.VISION), rolesSeen)
        assertEquals(listOf(null, "/tmp/som_1.png"), pathsSeen)

        // Case 2: empty interactiveNodes and not isSecureFlag -> direct L3
        rolesSeen.clear()
        val d2 = router.route(
            RouteContext(
                goal = "点击自绘按钮",
                snapshot = snapshot(nodes = emptyList(), isSecureFlag = false),
                activeSkills = emptyList(),
                availableTools = emptyList(),
                history = emptyList(),
                totalCompletedSteps = 1,
                stepCount = 1
            )
        )
        assertEquals(TracePhase.ROUTE_L3_VLM, d2.routePhase)
        assertEquals(listOf(ModelRole.VISION), rolesSeen)

        // Case 3: forceVision (e.g., 2 unchanged hashes) -> direct L3
        rolesSeen.clear()
        val d3 = router.route(
            RouteContext(
                goal = "重试点击",
                snapshot = snapshot(),
                activeSkills = emptyList(),
                availableTools = emptyList(),
                history = emptyList(),
                totalCompletedSteps = 2,
                stepCount = 2,
                forceVision = true
            )
        )
        assertEquals(TracePhase.ROUTE_L3_VLM, d3.routePhase)
        assertEquals(listOf(ModelRole.VISION), rolesSeen)
        assertEquals(3, somCaptured)
    }

    @Test
    fun `does not capture SoM screenshot for L3 when isSecureFlag is true`() = runTest {
        var somCaptured = 0
        val perception = object : ScreenPerceptionEngine {
            override suspend fun captureSnapshot(includeSoMAnnotation: Boolean): ScreenSnapshot {
                if (includeSoMAnnotation) somCaptured++
                return snapshot(nodes = emptyList(), isSecureFlag = true)
            }
        }
        val rolesSeen = mutableListOf<ModelRole>()
        val llmPort = AgentLlmPort { req ->
            rolesSeen.add(req.role)
            """{"action":"ask_user_takeover","prompt":"安全页面请手动操作","reason":"FLAG_SECURE"}"""
        }
        val router = TieredDecisionRouter(perception, llmPort)

        val decision = router.route(
            RouteContext(
                goal = "登录",
                snapshot = snapshot(nodes = emptyList(), isSecureFlag = true),
                activeSkills = emptyList(),
                availableTools = emptyList(),
                history = emptyList(),
                totalCompletedSteps = 0,
                stepCount = 0
            )
        )

        assertEquals(0, somCaptured)
        assertFalse(decision.escalatedToVision)
        assertEquals(listOf(ModelRole.PLANNER), rolesSeen)
        assertTrue(decision.intent is ActionIntent.AskUserTakeover)
    }
}
