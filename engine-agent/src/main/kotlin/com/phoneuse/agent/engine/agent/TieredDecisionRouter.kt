package com.phoneuse.agent.engine.agent

import com.phoneuse.agent.contract.ActionIntent
import com.phoneuse.agent.contract.ModelRole
import com.phoneuse.agent.contract.ScreenPerceptionEngine
import com.phoneuse.agent.contract.ScreenSnapshot
import com.phoneuse.agent.contract.SkillManifest
import com.phoneuse.agent.contract.ToolSchema
import com.phoneuse.agent.contract.TracePhase

/**
 * 单步路由上下文。
 */
data class RouteContext(
    val goal: String,
    val snapshot: ScreenSnapshot,
    val activeSkills: List<SkillManifest>,
    val availableTools: List<ToolSchema>,
    val history: List<AgentHistoryEntry>,
    val totalCompletedSteps: Int,
    val stepCount: Int,
    val forceVision: Boolean = false,
    val reflectionPrompt: String? = null,
    val supplementalInstruction: String? = null
)

/**
 * L1 / L2 / L3 三层路由最终决策。
 */
data class RouteDecision(
    val intent: ActionIntent,
    val routePhase: TracePhase,
    val usedSnapshot: ScreenSnapshot,
    val matchedSkill: SkillManifest? = null,
    val llmAttempts: Int = 0,
    val escalatedToVision: Boolean = false
)

/**
 * L1（技能快路径）/ L2（压缩 UI 树规划）/ L3（云端 VLM + SoM 视觉升级）三层决策路由器。
 */
class TieredDecisionRouter(
    private val perceptionEngine: ScreenPerceptionEngine,
    private val llmPort: AgentLlmPort,
    private val skillMatcher: SkillMatcherPort = NoOpSkillMatcher,
    private val parser: ActionIntentParser = ActionIntentParser(),
    private val promptWindow: PromptHistoryWindow = PromptHistoryWindow(),
    private val maxJsonRepairAttempts: Int = 2
) {
    /**
     * 按 L1 -> L2 -> L3 优先级完成当前屏幕状态的动作决策。
     */
    suspend fun route(context: RouteContext): RouteDecision {
        // 1. L1：技能快路径（匹配启用中的 SkillManifest）
        val matchResult = skillMatcher.match(
            snapshot = context.snapshot,
            goal = context.goal,
            skills = context.activeSkills,
            stepCount = context.stepCount
        )
        val matchedSkill: SkillManifest? = when (matchResult) {
            is SkillMatchResult.FastPathAction -> {
                if (matchResult.skill.enabled) {
                    return RouteDecision(
                        intent = matchResult.intent,
                        routePhase = TracePhase.ROUTE_L1_SKILL,
                        usedSnapshot = context.snapshot,
                        matchedSkill = matchResult.skill,
                        llmAttempts = 0,
                        escalatedToVision = false
                    )
                }
                null
            }
            is SkillMatchResult.ContextMatched -> matchResult.skill.takeIf { it.enabled }
            SkillMatchResult.NoMatch -> null
        }

        // 2. 判断是否直接满足 L3 视觉升级条件（非 FLAG_SECURE 页面下：强制升级或无可交互文本节点）
        val shouldEscalateDirectly = !context.snapshot.isSecureFlag &&
            (context.forceVision || context.snapshot.interactiveNodes.isEmpty())

        if (shouldEscalateDirectly) {
            return executeVisionRoute(context, matchedSkill, priorAttempts = 0)
        }

        // 3. L2：压缩 UI 树文本规划
        val l2Result = invokeWithJsonRepair(
            role = ModelRole.PLANNER,
            context = context,
            snapshot = context.snapshot,
            matchedSkill = matchedSkill,
            useVisionContext = false
        )

        val l2Intent = l2Result.intent
        if (l2Intent is ActionIntent.RequestVision) {
            // FLAG_SECURE 页面严禁截屏视觉升级，直接转交人工接管
            if (context.snapshot.isSecureFlag) {
                return RouteDecision(
                    intent = ActionIntent.AskUserTakeover(
                        prompt = "当前页面受隐私保护（FLAG_SECURE），禁止截屏识别，请手动完成操作。",
                        reason = l2Intent.reason
                    ),
                    routePhase = TracePhase.ROUTE_L2_TREE,
                    usedSnapshot = context.snapshot,
                    matchedSkill = matchedSkill,
                    llmAttempts = l2Result.attempts,
                    escalatedToVision = false
                )
            }
            return executeVisionRoute(context, matchedSkill, priorAttempts = l2Result.attempts)
        }

        return RouteDecision(
            intent = l2Intent,
            routePhase = TracePhase.ROUTE_L2_TREE,
            usedSnapshot = context.snapshot,
            matchedSkill = matchedSkill,
            llmAttempts = l2Result.attempts,
            escalatedToVision = false
        )
    }

    private suspend fun executeVisionRoute(
        context: RouteContext,
        matchedSkill: SkillManifest?,
        priorAttempts: Int
    ): RouteDecision {
        val somSnapshot = perceptionEngine.captureSnapshot(includeSoMAnnotation = true)
        if (somSnapshot.isSecureFlag) {
            return RouteDecision(
                intent = ActionIntent.AskUserTakeover(
                    prompt = "当前页面受隐私保护（FLAG_SECURE），无法采集视觉截图，请手动接管。",
                    reason = "FLAG_SECURE blocks L3 vision capture"
                ),
                routePhase = TracePhase.ROUTE_L2_TREE,
                usedSnapshot = somSnapshot,
                matchedSkill = matchedSkill,
                llmAttempts = priorAttempts,
                escalatedToVision = false
            )
        }

        val l3Result = invokeWithJsonRepair(
            role = ModelRole.VISION,
            context = context,
            snapshot = somSnapshot,
            matchedSkill = matchedSkill,
            useVisionContext = true
        )
        // 防止 L3 再次自指 RequestVision 导致死递归
        val finalIntent = if (l3Result.intent is ActionIntent.RequestVision) {
            ActionIntent.AskUserTakeover(
                prompt = "视觉模型仍无法定位目标控件，请人工协助操作。",
                reason = l3Result.intent.reason
            )
        } else {
            l3Result.intent
        }

        return RouteDecision(
            intent = finalIntent,
            routePhase = TracePhase.ROUTE_L3_VLM,
            usedSnapshot = somSnapshot,
            matchedSkill = matchedSkill,
            llmAttempts = priorAttempts + l3Result.attempts,
            escalatedToVision = true
        )
    }

    private data class LlmInvocationResult(
        val intent: ActionIntent,
        val attempts: Int
    )

    private suspend fun invokeWithJsonRepair(
        role: ModelRole,
        context: RouteContext,
        snapshot: ScreenSnapshot,
        matchedSkill: SkillManifest?,
        useVisionContext: Boolean
    ): LlmInvocationResult {
        val baseMessages = promptWindow.buildMessages(
            goal = context.goal,
            snapshot = snapshot,
            availableTools = context.availableTools,
            history = context.history,
            totalCompletedSteps = context.totalCompletedSteps,
            matchedSkill = matchedSkill,
            reflectionPrompt = context.reflectionPrompt,
            supplementalInstruction = context.supplementalInstruction,
            useVisionContext = useVisionContext
        ).toMutableList()

        val screenshotPath = if (useVisionContext) snapshot.annotatedScreenshotPath else null
        var attempts = 0
        var lastError = "未知解析错误"

        while (attempts <= maxJsonRepairAttempts) {
            attempts++
            val rawResponse = llmPort.complete(
                AgentLlmRequest(
                    role = role,
                    messages = baseMessages.toList(),
                    availableTools = context.availableTools,
                    annotatedScreenshotPath = screenshotPath,
                    expectJsonObject = true
                )
            )
            when (val parsed = parser.parse(rawResponse)) {
                is ParseResult.Success -> return LlmInvocationResult(parsed.intent, attempts)
                is ParseResult.Failure -> {
                    lastError = parsed.errorMessage
                    if (attempts <= maxJsonRepairAttempts) {
                        baseMessages.add(AgentLlmMessage(AgentMessageRole.ASSISTANT, rawResponse))
                        baseMessages.add(
                            AgentLlmMessage(
                                AgentMessageRole.USER,
                                "上一次输出未能通过 JSON 动作契约校验：$lastError。请严格只输出一个合法 JSON 动作对象。"
                            )
                        )
                    }
                }
            }
        }

        return LlmInvocationResult(
            intent = ActionIntent.Abort("模型输出连续 $attempts 次非法 JSON，无法修复：$lastError"),
            attempts = attempts
        )
    }
}
