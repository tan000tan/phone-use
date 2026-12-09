package com.phoneuse.agent.engine.agent

import com.phoneuse.agent.contract.ActionIntent
import com.phoneuse.agent.contract.ApprovalRequest
import com.phoneuse.agent.contract.ContractErrorCode
import com.phoneuse.agent.contract.ExecutionTraceEvent
import com.phoneuse.agent.contract.ModelRole
import com.phoneuse.agent.contract.RiskCategory
import com.phoneuse.agent.contract.SafetyPermitToken
import com.phoneuse.agent.contract.ScreenSnapshot
import com.phoneuse.agent.contract.SkillManifest
import com.phoneuse.agent.contract.TaskRunState
import com.phoneuse.agent.contract.ToolSchema
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * LLM 对话消息角色。
 */
enum class AgentMessageRole {
    SYSTEM,
    USER,
    ASSISTANT
}

/**
 * 传给 [AgentLlmPort] 的单条对话消息。
 */
data class AgentLlmMessage(
    val role: AgentMessageRole,
    val content: String
)

/**
 * 模型规划或视觉推理请求载荷。
 */
data class AgentLlmRequest(
    val role: ModelRole,
    val messages: List<AgentLlmMessage>,
    val availableTools: List<ToolSchema> = emptyList(),
    val annotatedScreenshotPath: String? = null,
    val expectJsonObject: Boolean = true
)

/**
 * 模型推理抽象端口，由 `:app` 装配层对接 `:engine-llm`。
 */
fun interface AgentLlmPort {
    suspend fun complete(request: AgentLlmRequest): String
}

/**
 * 人工审批弹窗交互结果。
 */
sealed interface ApprovalOutcome {
    /**
     * 用户批准执行；可选附带“本任务内同类动作不再询问”的合法非禁区豁免类别。
     */
    data class Approved(val exemptedCategory: RiskCategory? = null) : ApprovalOutcome

    data class Rejected(val reason: String) : ApprovalOutcome
    data class TakeoverRequested(val reason: String) : ApprovalOutcome
    data object TimedOut : ApprovalOutcome
}

/**
 * 高危动作审批挂起端口，由 `:app` 装配层对接审批 UI。
 */
fun interface ApprovalPromptPort {
    suspend fun requestApproval(request: ApprovalRequest): ApprovalOutcome
}

/**
 * L1 技能匹配结果。
 */
sealed interface SkillMatchResult {
    data object NoMatch : SkillMatchResult
    data class ContextMatched(val skill: SkillManifest) : SkillMatchResult
    data class FastPathAction(val skill: SkillManifest, val intent: ActionIntent) : SkillMatchResult
}

/**
 * L1 技能匹配端口，由 `:app` 装配层对接 `:engine-tools` 的 `SKILL.md` 解析与快路径规则。
 */
fun interface SkillMatcherPort {
    suspend fun match(
        snapshot: ScreenSnapshot,
        goal: String,
        skills: List<SkillManifest>,
        stepCount: Int
    ): SkillMatchResult
}

/**
 * 默认空技能匹配器。
 */
object NoOpSkillMatcher : SkillMatcherPort {
    override suspend fun match(
        snapshot: ScreenSnapshot,
        goal: String,
        skills: List<SkillManifest>,
        stepCount: Int
    ): SkillMatchResult = SkillMatchResult.NoMatch
}

/**
 * 基于包名与关键词的默认纯逻辑技能匹配器（命中时提供技能上下文与步数覆盖）。
 */
class PackageSkillMatcher : SkillMatcherPort {
    override suspend fun match(
        snapshot: ScreenSnapshot,
        goal: String,
        skills: List<SkillManifest>,
        stepCount: Int
    ): SkillMatchResult {
        val packageCandidates = skills.filter { skill ->
            skill.enabled && snapshot.packageName in skill.targetPackages
        }
        if (packageCandidates.isEmpty()) return SkillMatchResult.NoMatch

        val keywordHit = packageCandidates.firstOrNull { skill ->
            skill.triggerKeywords.any { kw -> goal.contains(kw, ignoreCase = true) }
        }
        val matched = keywordHit ?: packageCandidates.first()
        return SkillMatchResult.ContextMatched(matched)
    }
}

/**
 * 工具许可令牌核验结果。
 */
sealed interface PermitCheckResult {
    data object Valid : PermitCheckResult
    data class Invalid(val errorCode: String, val reason: String) : PermitCheckResult
}

/**
 * 工具调用前置许可令牌校验与单次消费端口，防止 `ToolRegistry.invoke` 绕过门禁或重放令牌。
 */
interface ToolPermitGuardPort {
    suspend fun verifyAndConsume(token: SafetyPermitToken, currentScreenHash: String): PermitCheckResult
}

/**
 * 基于内存互斥锁的默认一次性令牌防重放守卫。
 */
class InMemoryToolPermitGuard(
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val maxTokenAgeMs: Long = 60_000L
) : ToolPermitGuardPort {
    private val mutex = Mutex()
    private val consumedTokenIds = HashSet<String>()

    override suspend fun verifyAndConsume(
        token: SafetyPermitToken,
        currentScreenHash: String
    ): PermitCheckResult = mutex.withLock {
        if (token.expectedScreenHash != currentScreenHash) {
            return@withLock PermitCheckResult.Invalid(
                errorCode = ContractErrorCode.SCREEN_DRIFT.code,
                reason = "令牌预期屏幕哈希 ${token.expectedScreenHash} 与当前 $currentScreenHash 不一致"
            )
        }
        val ageMs = clockMs() - token.issuedAtMs
        if (ageMs < 0L || ageMs > maxTokenAgeMs) {
            return@withLock PermitCheckResult.Invalid(
                errorCode = ContractErrorCode.INVALID_PERMIT_TOKEN.code,
                reason = "许可令牌 ${token.tokenId} 已过期或时间异常（ageMs=$ageMs）"
            )
        }
        if (!consumedTokenIds.add(token.tokenId)) {
            return@withLock PermitCheckResult.Invalid(
                errorCode = ContractErrorCode.INVALID_PERMIT_TOKEN.code,
                reason = "许可令牌 ${token.tokenId} 已被消费，禁止重放"
            )
        }
        PermitCheckResult.Valid
    }
}

/**
 * 轨迹与状态变更输出端口，由 `:app` 对接 `:engine-memory` 与界面只读状态流。
 */
interface AgentEventSink {
    suspend fun onTraceEvent(event: ExecutionTraceEvent)
    suspend fun onStateChanged(state: TaskRunState)
}

/**
 * 默认空事件接收器。
 */
object NoOpAgentEventSink : AgentEventSink {
    override suspend fun onTraceEvent(event: ExecutionTraceEvent) = Unit
    override suspend fun onStateChanged(state: TaskRunState) = Unit
}
