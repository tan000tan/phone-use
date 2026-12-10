package com.phoneuse.agent.engine.agent

import com.phoneuse.agent.contract.ActionIntent
import com.phoneuse.agent.contract.ActionResult
import com.phoneuse.agent.contract.ContractErrorCode
import com.phoneuse.agent.contract.DeviceControlEngine
import com.phoneuse.agent.contract.ExecutionTraceEvent
import com.phoneuse.agent.contract.RiskCategory
import com.phoneuse.agent.contract.SafetyDecision
import com.phoneuse.agent.contract.SafetyGatekeeper
import com.phoneuse.agent.contract.SafetyInvariants
import com.phoneuse.agent.contract.SafetyMode
import com.phoneuse.agent.contract.SafetyPermitToken
import com.phoneuse.agent.contract.SafetyPolicy
import com.phoneuse.agent.contract.ScreenPerceptionEngine
import com.phoneuse.agent.contract.ScreenSnapshot
import com.phoneuse.agent.contract.SkillManifest
import com.phoneuse.agent.contract.TaskRunState
import com.phoneuse.agent.contract.TaskStatus
import com.phoneuse.agent.contract.ToolRegistry
import com.phoneuse.agent.contract.TracePhase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import java.util.UUID

/**
 * 端侧 ReAct 智能体主循环调度引擎。
 * 严格遵循单向依赖与安全门禁前置原则：仅生成 [ActionIntent] 并经 [SafetyGatekeeper] 签发令牌后才执行动作或调用工具。
 */
class AgentOrchestrator(
    private val perceptionEngine: ScreenPerceptionEngine,
    private val safetyGatekeeper: SafetyGatekeeper,
    private val deviceControlEngine: DeviceControlEngine,
    private val toolRegistry: ToolRegistry,
    private val llmPort: AgentLlmPort,
    private val approvalPromptPort: ApprovalPromptPort,
    private val toolPermitGuard: ToolPermitGuardPort = InMemoryToolPermitGuard(),
    private val skillMatcher: SkillMatcherPort = NoOpSkillMatcher,
    private val eventSink: AgentEventSink = NoOpAgentEventSink,
    private val config: AgentEngineConfig = AgentEngineConfig(),
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val idGenerator: () -> String = { UUID.randomUUID().toString() }
) {
    private val parser = ActionIntentParser()
    private val promptWindow = PromptHistoryWindow(config.maxHistorySteps)
    private val router = TieredDecisionRouter(
        perceptionEngine = perceptionEngine,
        llmPort = llmPort,
        skillMatcher = skillMatcher,
        parser = parser,
        promptWindow = promptWindow,
        maxJsonRepairAttempts = config.maxJsonRepairAttempts
    )

    /**
     * 启动或从断点恢复执行一个完整的 ReAct 任务循环。
     */
    suspend fun run(
        taskId: String,
        goal: String,
        policy: SafetyPolicy = SafetyPolicy(),
        activeSkills: List<SkillManifest> = emptyList(),
        initialState: TaskRunState? = null,
        supplementalInstruction: String? = null,
        initialFreshSnapshot: ScreenSnapshot? = null,
        onSnapshotCaptured: ((ScreenSnapshot?) -> Unit)? = null,
        onStateUpdate: (suspend (TaskRunState) -> Unit)? = null
    ): AgentRunResult {
        val restoredCheckpoint = initialState?.checkpointJson?.let {
            runCatching { AgentCheckpointCodec.decode(it) }.getOrNull()
        }

        var stepCount = initialState?.stepCount ?: 0
        var totalCompletedSteps = restoredCheckpoint?.totalCompletedSteps ?: stepCount
        var effectiveMaxSteps = restoredCheckpoint?.effectiveMaxSteps ?: policy.maxStepsPerTask
        var matchedSkillId = restoredCheckpoint?.matchedSkillId
        var lastScreenHash = initialState?.lastScreenHash ?: restoredCheckpoint?.lastScreenHash
        var consecutiveSafetyDenials = restoredCheckpoint?.consecutiveSafetyDenials ?: 0
        var pendingSupplemental = supplementalInstruction?.takeIf { it.isNotBlank() }
            ?: restoredCheckpoint?.pendingSupplementalInstruction
        val sessionExemptedCategories = initialState?.sessionExemptedCategories
            ?.toMutableSet() ?: mutableSetOf()
        val history = restoredCheckpoint?.historyEntries?.toMutableList() ?: mutableListOf()
        val loopBreaker = LoopBreaker(
            config = config.loopBreakerConfig,
            initialRecords = restoredCheckpoint?.loopWindow ?: emptyList()
        )

        var lastIntent: ActionIntent? = null
        var lastActionResult: ActionResult? = null
        var pendingFirstSnapshot = initialFreshSnapshot

        suspend fun emitState(
            status: TaskStatus,
            stopReason: String? = null
        ): TaskRunState {
            val checkpoint = AgentCheckpoint(
                taskId = taskId,
                goal = goal,
                stepCount = stepCount,
                effectiveMaxSteps = effectiveMaxSteps,
                matchedSkillId = matchedSkillId,
                lastScreenHash = lastScreenHash,
                consecutiveSafetyDenials = consecutiveSafetyDenials,
                historyEntries = promptWindow.trimHistory(history),
                totalCompletedSteps = totalCompletedSteps,
                loopWindow = loopBreaker.snapshotRecords(),
                pendingSupplementalInstruction = pendingSupplemental,
                lastStopReason = stopReason
            )
            val state = TaskRunState(
                taskId = taskId,
                goal = goal,
                status = status,
                stepCount = stepCount,
                lastScreenHash = lastScreenHash,
                checkpointJson = AgentCheckpointCodec.encode(checkpoint),
                sessionExemptedCategories = sessionExemptedCategories.toSet()
            )
            eventSink.onStateChanged(state)
            onStateUpdate?.invoke(state)
            return state
        }

        suspend fun emitTrace(
            stepIndex: Int,
            phase: TracePhase,
            summary: String,
            decision: String,
            durationMs: Long
        ) {
            eventSink.onTraceEvent(
                ExecutionTraceEvent(
                    traceId = idGenerator(),
                    taskId = taskId,
                    stepIndex = stepIndex,
                    phase = phase,
                    summary = summary,
                    decision = decision,
                    durationMs = durationMs.coerceAtLeast(0L),
                    timestampMs = clockMs()
                )
            )
        }

        if (safetyGatekeeper.isEmergencyStopped()) {
            val state = emitState(TaskStatus.STOPPED_BY_EMERGENCY, "任务启动前已处于急停状态")
            return AgentRunResult(state, "任务启动前已处于急停状态")
        }

        emitState(TaskStatus.RUNNING)

        try {
            while (true) {
                currentCoroutineContext().ensureActive()

                if (safetyGatekeeper.isEmergencyStopped()) {
                    val reason = "检测到全局急停信号，立即终止执行"
                    onSnapshotCaptured?.invoke(null)
                    val state = emitState(TaskStatus.STOPPED_BY_EMERGENCY, reason)
                    return AgentRunResult(state, reason, lastIntent, lastActionResult)
                }

                if (stepCount >= effectiveMaxSteps) {
                    val reason = "${ContractErrorCode.STEP_LIMIT_EXCEEDED.code}: 已达步数上限 $effectiveMaxSteps"
                    emitTrace(stepCount, TracePhase.ERROR, "步数达到上限", reason, 0L)
                    val state = emitState(TaskStatus.FAILED, reason)
                    return AgentRunResult(state, reason, lastIntent, lastActionResult)
                }

                // 1. 感知屏幕（恢复首步使用强制重读屏的新鲜快照）
                val perceiveStart = clockMs()
                val snapshot = pendingFirstSnapshot?.also { pendingFirstSnapshot = null }
                    ?: perceptionEngine.captureSnapshot(includeSoMAnnotation = false)
                onSnapshotCaptured?.invoke(snapshot)
                lastScreenHash = snapshot.screenHash
                emitTrace(
                    stepIndex = stepCount,
                    phase = TracePhase.PERCEIVE,
                    summary = "感知界面 ${snapshot.packageName}",
                    decision = "hash=${snapshot.screenHash}, nodes=${snapshot.interactiveNodes.size}, secure=${snapshot.isSecureFlag}",
                    durationMs = clockMs() - perceiveStart
                )

                // 2. 死循环滑动窗口检查
                val loopSignal = loopBreaker.inspect(snapshot.screenHash)
                if (loopSignal.level == LoopBreakerLevel.TRIP_TAKEOVER ||
                    loopSignal.level == LoopBreakerLevel.TRIP_ABORT
                ) {
                    val reason = loopSignal.reason ?: "触发死循环熔断"
                    emitTrace(stepCount, TracePhase.ERROR, "死循环熔断触发", reason, 0L)
                    val targetStatus = if (loopSignal.level == LoopBreakerLevel.TRIP_ABORT) {
                        TaskStatus.FAILED
                    } else {
                        TaskStatus.WAITING_USER_TAKEOVER
                    }
                    onSnapshotCaptured?.invoke(null)
                    val state = emitState(targetStatus, reason)
                    return AgentRunResult(state, reason, lastIntent, lastActionResult)
                }

                // 3. L1 / L2 / L3 三层路由决策
                val routeStart = clockMs()
                val availableTools = toolRegistry.listTools(
                    readOnlyOnly = policy.mode == SafetyMode.READ_ONLY
                )
                val forceVision = loopSignal.level == LoopBreakerLevel.ESCALATE_VISION ||
                    loopSignal.level == LoopBreakerLevel.INJECT_REFLECTION
                val routeDecision = router.route(
                    RouteContext(
                        goal = goal,
                        snapshot = snapshot,
                        activeSkills = activeSkills,
                        availableTools = availableTools,
                        history = history,
                        totalCompletedSteps = totalCompletedSteps,
                        stepCount = stepCount,
                        forceVision = forceVision,
                        reflectionPrompt = loopSignal.reflectionPrompt,
                        supplementalInstruction = pendingSupplemental
                    )
                )
                // 补充纠偏指令在首轮注入决策后即消费清空
                pendingSupplemental = null

                val activeSnapshot = routeDecision.usedSnapshot
                onSnapshotCaptured?.invoke(activeSnapshot)
                lastScreenHash = activeSnapshot.screenHash

                if (routeDecision.matchedSkill != null) {
                    matchedSkillId = routeDecision.matchedSkill.id
                    effectiveMaxSteps = routeDecision.matchedSkill.maxStepsOverride
                        ?: policy.maxStepsPerTask
                    if (stepCount >= effectiveMaxSteps) {
                        val reason = "${ContractErrorCode.STEP_LIMIT_EXCEEDED.code}: 技能步数上限 $effectiveMaxSteps 已用尽"
                        emitTrace(stepCount, TracePhase.ERROR, "技能步数达到上限", reason, 0L)
                        val state = emitState(TaskStatus.FAILED, reason)
                        return AgentRunResult(state, reason, lastIntent, lastActionResult)
                    }
                }

                val intent = routeDecision.intent
                lastIntent = intent
                emitTrace(
                    stepIndex = stepCount,
                    phase = routeDecision.routePhase,
                    summary = summarizeIntent(intent),
                    decision = "attempts=${routeDecision.llmAttempts}, vision=${routeDecision.escalatedToVision}",
                    durationMs = clockMs() - routeStart
                )

                // 4. 终结与人工接管类意图直接处理
                when (intent) {
                    is ActionIntent.Finish -> {
                        history.add(
                            AgentHistoryEntry(
                                stepIndex = stepCount,
                                routePhase = routeDecision.routePhase.name,
                                screenHash = activeSnapshot.screenHash,
                                packageName = activeSnapshot.packageName,
                                actionSummary = "Finish: ${intent.summary}",
                                outcomeSummary = "任务完成"
                            )
                        )
                        stepCount++
                        totalCompletedSteps++
                        val state = emitState(TaskStatus.COMPLETED, intent.summary)
                        return AgentRunResult(state, intent.summary, intent, lastActionResult)
                    }
                    is ActionIntent.Abort -> {
                        history.add(
                            AgentHistoryEntry(
                                stepIndex = stepCount,
                                routePhase = routeDecision.routePhase.name,
                                screenHash = activeSnapshot.screenHash,
                                packageName = activeSnapshot.packageName,
                                actionSummary = "Abort: ${intent.reason}",
                                outcomeSummary = "任务中止"
                            )
                        )
                        stepCount++
                        totalCompletedSteps++
                        val state = emitState(TaskStatus.FAILED, intent.reason)
                        return AgentRunResult(state, intent.reason, intent, lastActionResult)
                    }
                    is ActionIntent.AskUserTakeover -> {
                        history.add(
                            AgentHistoryEntry(
                                stepIndex = stepCount,
                                routePhase = routeDecision.routePhase.name,
                                screenHash = activeSnapshot.screenHash,
                                packageName = activeSnapshot.packageName,
                                actionSummary = "AskUserTakeover: ${intent.prompt}",
                                outcomeSummary = intent.reason
                            )
                        )
                        stepCount++
                        totalCompletedSteps++
                        onSnapshotCaptured?.invoke(null)
                        val state = emitState(TaskStatus.WAITING_USER_TAKEOVER, intent.prompt)
                        return AgentRunResult(state, intent.prompt, intent, lastActionResult)
                    }
                    else -> Unit
                }

                // 5. 安全门禁裁决 + 审批挂起 + 批准后重读屏防漂移
                val safetyStart = clockMs()
                val gateResolution = resolveSafetyAndApproval(
                    intent = intent,
                    snapshot = activeSnapshot,
                    stepCount = stepCount,
                    policy = policy,
                    sessionExemptedCategories = sessionExemptedCategories,
                    onWaitingApproval = { emitState(TaskStatus.WAITING_APPROVAL) },
                    onResumedRunning = { emitState(TaskStatus.RUNNING) }
                )

                when (gateResolution) {
                    is GateResolution.EmergencyStopped -> {
                        onSnapshotCaptured?.invoke(null)
                        val state = emitState(TaskStatus.STOPPED_BY_EMERGENCY, gateResolution.reason)
                        return AgentRunResult(state, gateResolution.reason, intent, lastActionResult)
                    }
                    is GateResolution.TakeoverSuspended -> {
                        emitTrace(
                            stepIndex = stepCount,
                            phase = TracePhase.SAFETY_CHECK,
                            summary = "审批未通过或要求人工接管",
                            decision = gateResolution.reason,
                            durationMs = clockMs() - safetyStart
                        )
                        onSnapshotCaptured?.invoke(null)
                        val state = emitState(TaskStatus.WAITING_USER_TAKEOVER, gateResolution.reason)
                        return AgentRunResult(state, gateResolution.reason, intent, lastActionResult)
                    }
                    is GateResolution.Denied -> {
                        consecutiveSafetyDenials++
                        emitTrace(
                            stepIndex = stepCount,
                            phase = TracePhase.SAFETY_CHECK,
                            summary = "安全门禁拒绝 ${summarizeIntent(intent)}",
                            decision = "DENY(${consecutiveSafetyDenials}): ${gateResolution.reason}",
                            durationMs = clockMs() - safetyStart
                        )
                        history.add(
                            AgentHistoryEntry(
                                stepIndex = stepCount,
                                routePhase = routeDecision.routePhase.name,
                                screenHash = activeSnapshot.screenHash,
                                packageName = activeSnapshot.packageName,
                                actionSummary = summarizeIntent(intent),
                                outcomeSummary = "安全门禁拒绝：${gateResolution.reason}",
                                wasDenied = true
                            )
                        )
                        stepCount++
                        totalCompletedSteps++

                        if (activeSnapshot.isSecureFlag) {
                            val reason = "隐私受限页面安全拦截：${gateResolution.reason}"
                            onSnapshotCaptured?.invoke(null)
                            val state = emitState(TaskStatus.WAITING_USER_TAKEOVER, reason)
                            return AgentRunResult(state, reason, intent, lastActionResult)
                        }
                        if (consecutiveSafetyDenials >= config.maxConsecutiveSafetyDenials) {
                            val reason = "连续 $consecutiveSafetyDenials 次被安全门禁拒绝：${gateResolution.reason}"
                            val state = emitState(TaskStatus.FAILED, reason)
                            return AgentRunResult(state, reason, intent, lastActionResult)
                        }
                        emitState(TaskStatus.RUNNING)
                        continue
                    }
                    is GateResolution.Allowed -> {
                        emitTrace(
                            stepIndex = stepCount,
                            phase = TracePhase.SAFETY_CHECK,
                            summary = "安全门禁放行 ${summarizeIntent(intent)}",
                            decision = "token=${gateResolution.token.tokenId}",
                            durationMs = clockMs() - safetyStart
                        )
                        // 6. 持有令牌执行设备动作或工具调用
                        val execSnapshot = gateResolution.effectiveSnapshot
                        lastScreenHash = execSnapshot.screenHash
                        onSnapshotCaptured?.invoke(execSnapshot)

                        val execStart = clockMs()
                        val actionResult = executeWithToken(
                            intent = intent,
                            token = gateResolution.token,
                            currentScreenHash = execSnapshot.screenHash
                        )
                        lastActionResult = actionResult
                        consecutiveSafetyDenials = 0

                        emitTrace(
                            stepIndex = stepCount,
                            phase = if (actionResult.success) TracePhase.EXECUTE else TracePhase.ERROR,
                            summary = summarizeIntent(intent),
                            decision = "success=${actionResult.success}, channel=${actionResult.channelUsed}, err=${actionResult.errorCode}",
                            durationMs = clockMs() - execStart
                        )

                        loopBreaker.record(execSnapshot.screenHash, intent)
                        history.add(
                            AgentHistoryEntry(
                                stepIndex = stepCount,
                                routePhase = routeDecision.routePhase.name,
                                screenHash = execSnapshot.screenHash,
                                packageName = execSnapshot.packageName,
                                actionSummary = summarizeIntent(intent),
                                outcomeSummary = if (actionResult.success) {
                                    actionResult.message ?: "成功(${actionResult.channelUsed})"
                                } else {
                                    "失败(${actionResult.errorCode ?: actionResult.message ?: "UNKNOWN"})"
                                }
                            )
                        )
                        stepCount++
                        totalCompletedSteps++
                        emitState(TaskStatus.RUNNING)
                        if (intent is ActionIntent.LaunchApp && actionResult.success && config.postLaunchAppDelayMs > 0L) {
                            // 等待系统完成目标 App 前台窗口切换后再读下一帧，避免连续停留在自身界面
                            delay(config.postLaunchAppDelayMs)
                        }
                    }
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            val concise = formatConciseError(t)
            val reason = concise
            emitTrace(stepCount, TracePhase.ERROR, concise, t.message ?: t::class.simpleName ?: "UnknownError", 0L)
            val state = emitState(TaskStatus.FAILED, reason)
            return AgentRunResult(state, reason, lastIntent, lastActionResult)
        }
    }

    private fun formatConciseError(t: Throwable): String {
        val raw = t.message.orEmpty().trim()
        val lower = raw.lowercase()
        return when {
            lower.contains("no configured model profile for role planner") ||
                lower.contains("未绑定 planner") -> "未绑定 PLANNER 模型"
            lower.contains("http 401") || lower.contains("invalid_api_key") || lower.contains("unauthorized") ->
                "HTTP 401 API Key 无效"
            lower.contains("http 403") -> "HTTP 403 接口拒绝访问"
            lower.contains("http 404") -> "HTTP 404 接口路径或模型不存在"
            lower.contains("http 429") -> "HTTP 429 请求过于频繁或额度不足"
            lower.contains("timeout") || lower.contains("sockettimeout") -> "网络超时：请检查网络或代理"
            lower.contains("unknownhost") || lower.contains("connectexception") -> "网络连接失败：无法连接服务商"
            lower.contains("networkonmainthread") -> "线程异常：网络请求在主线程触发"
            lower.contains("json") || lower.contains("parse") ->
                "JSON 解析失败：${raw.take(80)}"
            raw.isNotBlank() -> raw.take(120)
            else -> "执行异常(${t::class.simpleName ?: "Throwable"})"
        }
    }

    private sealed interface GateResolution {
        data class Allowed(
            val token: SafetyPermitToken,
            val effectiveSnapshot: ScreenSnapshot
        ) : GateResolution

        data class Denied(val reason: String) : GateResolution
        data class TakeoverSuspended(val reason: String) : GateResolution
        data class EmergencyStopped(val reason: String) : GateResolution
    }

    private suspend fun resolveSafetyAndApproval(
        intent: ActionIntent,
        snapshot: ScreenSnapshot,
        stepCount: Int,
        policy: SafetyPolicy,
        sessionExemptedCategories: MutableSet<RiskCategory>,
        onWaitingApproval: suspend () -> Unit,
        onResumedRunning: suspend () -> Unit
    ): GateResolution {
        if (safetyGatekeeper.isEmergencyStopped()) {
            return GateResolution.EmergencyStopped("急停已触发")
        }
        return when (val decision = safetyGatekeeper.evaluate(intent, snapshot, stepCount)) {
            is SafetyDecision.Allow -> GateResolution.Allowed(decision.token, snapshot)
            is SafetyDecision.Deny -> {
                if (safetyGatekeeper.isEmergencyStopped()) {
                    GateResolution.EmergencyStopped(decision.reason)
                } else {
                    GateResolution.Denied(decision.reason)
                }
            }
            is SafetyDecision.RequireApproval -> {
                onWaitingApproval()
                when (val outcome = approvalPromptPort.requestApproval(decision.request)) {
                    is ApprovalOutcome.Approved -> {
                        if (safetyGatekeeper.isEmergencyStopped()) {
                            return GateResolution.EmergencyStopped("审批期间触发急停")
                        }
                        outcome.exemptedCategory?.let { cat ->
                            if (!SafetyInvariants.isAbsoluteForbidden(cat)) {
                                sessionExemptedCategories.add(cat)
                            }
                        }
                        onResumedRunning()
                        val postSnapshot = if (policy.requireReReadAfterApproval) {
                            perceptionEngine.captureSnapshot(includeSoMAnnotation = false)
                        } else {
                            snapshot
                        }
                        when (val postDecision = safetyGatekeeper.verifyPostApproval(decision.request, postSnapshot)) {
                            is SafetyDecision.Allow -> GateResolution.Allowed(postDecision.token, postSnapshot)
                            is SafetyDecision.Deny -> GateResolution.Denied(postDecision.reason)
                            is SafetyDecision.RequireApproval -> GateResolution.Denied("批准后仍需二次审批")
                        }
                    }
                    is ApprovalOutcome.Rejected -> GateResolution.TakeoverSuspended("用户拒绝审批：${outcome.reason}")
                    is ApprovalOutcome.TakeoverRequested -> GateResolution.TakeoverSuspended("用户主动接管：${outcome.reason}")
                    ApprovalOutcome.TimedOut -> GateResolution.TakeoverSuspended("${ContractErrorCode.APPROVAL_TIMEOUT.code}: 审批超时挂起")
                }
            }
        }
    }

    private suspend fun executeWithToken(
        intent: ActionIntent,
        token: SafetyPermitToken,
        currentScreenHash: String
    ): ActionResult {
        if (intent is ActionIntent.InvokeTool) {
            return when (val check = toolPermitGuard.verifyAndConsume(token, currentScreenHash)) {
                PermitCheckResult.Valid ->
                    toolRegistry.invoke(intent.toolName, intent.argumentsJson, token)
                is PermitCheckResult.Invalid -> ActionResult(
                    success = false,
                    channelUsed = com.phoneuse.agent.contract.ControlChannel.TOOL,
                    errorCode = check.errorCode,
                    message = check.reason,
                    durationMs = 0L
                )
            }
        }
        return deviceControlEngine.execute(intent, token)
    }

    private fun summarizeIntent(intent: ActionIntent): String = when (intent) {
        is ActionIntent.Tap -> "Tap(node=${intent.nodeIndex}, x=${intent.normalizedX}, y=${intent.normalizedY})"
        is ActionIntent.LongPress -> "LongPress(node=${intent.nodeIndex}, x=${intent.normalizedX}, y=${intent.normalizedY})"
        is ActionIntent.Swipe -> "Swipe(dir=${intent.direction}, reason=${intent.reason})"
        is ActionIntent.InputText -> "InputText(node=${intent.nodeIndex}, len=${intent.text.length})"
        is ActionIntent.KeyEvent -> "KeyEvent(${intent.keyCode})"
        is ActionIntent.LaunchApp -> "LaunchApp(${intent.packageName})"
        is ActionIntent.Wait -> "Wait(${intent.durationMs}ms)"
        is ActionIntent.InvokeTool -> "InvokeTool(${intent.toolName})"
        is ActionIntent.ClipboardOp -> "ClipboardOp(${intent.action})"
        is ActionIntent.SystemAction -> "SystemAction(${intent.action})"
        is ActionIntent.RequestVision -> "RequestVision(${intent.reason})"
        is ActionIntent.AskUserTakeover -> "AskUserTakeover(${intent.prompt})"
        is ActionIntent.Finish -> "Finish(${intent.summary})"
        is ActionIntent.Abort -> "Abort(${intent.reason})"
    }
}
