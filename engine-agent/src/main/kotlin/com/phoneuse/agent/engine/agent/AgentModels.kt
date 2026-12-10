package com.phoneuse.agent.engine.agent

import com.phoneuse.agent.contract.ActionIntent
import com.phoneuse.agent.contract.ActionResult
import com.phoneuse.agent.contract.RiskCategory
import com.phoneuse.agent.contract.SafetyInvariants
import com.phoneuse.agent.contract.TaskRunState
import com.phoneuse.agent.contract.TaskStatus
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 死循环熔断器阈值配置。
 */
data class LoopBreakerConfig(
    val windowSize: Int = 10,
    val stagnationVisionThreshold: Int = 2,
    val stagnationReflectThreshold: Int = 4,
    val stagnationTripThreshold: Int = 6,
    val oscillationReflectCycles: Int = 2,
    val oscillationTripCycles: Int = 3,
    val abortOnTrip: Boolean = false
) {
    init {
        require(windowSize >= 4) { "LoopBreakerConfig.windowSize must be >= 4, got $windowSize" }
        require(stagnationVisionThreshold >= 1) {
            "LoopBreakerConfig.stagnationVisionThreshold must be >= 1"
        }
        require(stagnationReflectThreshold >= stagnationVisionThreshold) {
            "stagnationReflectThreshold must be >= stagnationVisionThreshold"
        }
        require(stagnationTripThreshold >= stagnationReflectThreshold) {
            "stagnationTripThreshold must be >= stagnationReflectThreshold"
        }
        require(oscillationReflectCycles >= 2) {
            "oscillationReflectCycles must be >= 2"
        }
        require(oscillationTripCycles >= oscillationReflectCycles) {
            "oscillationTripCycles must be >= oscillationReflectCycles"
        }
    }
}

/**
 * Agent 调度引擎运行参数配置。
 */
data class AgentEngineConfig(
    val maxHistorySteps: Int = 8,
    val maxJsonRepairAttempts: Int = 2,
    val maxConsecutiveSafetyDenials: Int = 3,
    val postLaunchAppDelayMs: Long = 800L,
    val loopBreakerConfig: LoopBreakerConfig = LoopBreakerConfig()
) {
    init {
        require(maxHistorySteps >= 1) { "maxHistorySteps must be >= 1, got $maxHistorySteps" }
        require(maxJsonRepairAttempts >= 0) {
            "maxJsonRepairAttempts must be >= 0, got $maxJsonRepairAttempts"
        }
        require(maxConsecutiveSafetyDenials >= 1) {
            "maxConsecutiveSafetyDenials must be >= 1, got $maxConsecutiveSafetyDenials"
        }
        require(postLaunchAppDelayMs >= 0L) {
            "postLaunchAppDelayMs must be >= 0, got $postLaunchAppDelayMs"
        }
    }
}

/**
 * 裁剪后的短期执行历史条目。
 */
@Serializable
data class AgentHistoryEntry(
    val stepIndex: Int,
    val routePhase: String,
    val screenHash: String,
    val packageName: String,
    val actionSummary: String,
    val outcomeSummary: String,
    val wasDenied: Boolean = false
)

/**
 * 死循环检测滑动窗口条目。
 */
@Serializable
data class LoopWindowRecord(
    val screenHash: String,
    val actionSignature: String
)

/**
 * 可序列化的 Agent 检查点载荷，对应 [TaskRunState.checkpointJson]。
 */
@Serializable
data class AgentCheckpoint(
    val version: Int = 1,
    val taskId: String,
    val goal: String,
    val stepCount: Int,
    val effectiveMaxSteps: Int,
    val matchedSkillId: String? = null,
    val lastScreenHash: String? = null,
    val consecutiveSafetyDenials: Int = 0,
    val historyEntries: List<AgentHistoryEntry> = emptyList(),
    val totalCompletedSteps: Int = 0,
    val loopWindow: List<LoopWindowRecord> = emptyList(),
    val pendingSupplementalInstruction: String? = null,
    val pendingReflectionPrompt: String? = null,
    val lastStopReason: String? = null
)

/**
 * Agent 任务单次运行结束结果。
 */
data class AgentRunResult(
    val state: TaskRunState,
    val stopReason: String? = null,
    val lastIntent: ActionIntent? = null,
    val lastActionResult: ActionResult? = null
)

/**
 * [AgentCheckpoint] JSON 编解码工具。
 */
object AgentCheckpointCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encode(checkpoint: AgentCheckpoint): String =
        json.encodeToString(AgentCheckpoint.serializer(), checkpoint)

    fun decode(rawJson: String): AgentCheckpoint =
        json.decodeFromString(AgentCheckpoint.serializer(), rawJson)
}

@Serializable
private data class TaskRunStateSurrogate(
    val taskId: String,
    val goal: String,
    val status: String,
    val stepCount: Int,
    val lastScreenHash: String? = null,
    val checkpointJson: String? = null,
    val sessionExemptedCategories: List<String> = emptyList()
)

/**
 * [TaskRunState] 序列化与断点恢复编解码器。
 */
object TaskRunStateSerializer {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encode(state: TaskRunState): String {
        val surrogate = TaskRunStateSurrogate(
            taskId = state.taskId,
            goal = state.goal,
            status = state.status.name,
            stepCount = state.stepCount,
            lastScreenHash = state.lastScreenHash,
            checkpointJson = state.checkpointJson,
            sessionExemptedCategories = state.sessionExemptedCategories.map { it.name }.sorted()
        )
        return json.encodeToString(TaskRunStateSurrogate.serializer(), surrogate)
    }

    fun decode(rawJson: String): TaskRunState {
        val surrogate = json.decodeFromString(TaskRunStateSurrogate.serializer(), rawJson)
        val categories = surrogate.sessionExemptedCategories
            .map { RiskCategory.valueOf(it) }
            .toSet()
        SafetyInvariants.validateSessionExemptedCategories(categories)
        return TaskRunState(
            taskId = surrogate.taskId,
            goal = surrogate.goal,
            status = TaskStatus.valueOf(surrogate.status),
            stepCount = surrogate.stepCount,
            lastScreenHash = surrogate.lastScreenHash,
            checkpointJson = surrogate.checkpointJson,
            sessionExemptedCategories = categories
        )
    }
}
