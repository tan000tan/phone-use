package com.phoneuse.agent.contract

/**
 * 任务生命周期状态。
 */
enum class TaskStatus {
    IDLE,
    RUNNING,
    WAITING_APPROVAL,
    WAITING_USER_TAKEOVER,
    COMPLETED,
    STOPPED_BY_EMERGENCY,
    FAILED
}

/**
 * 任务运行与断点快照契约。
 * 仅允许在 [sessionExemptedCategories] 记录非绝对禁区的本任务临时免问授权。
 */
data class TaskRunState(
    val taskId: String,
    val goal: String,
    val status: TaskStatus,
    val stepCount: Int,
    val lastScreenHash: String? = null,
    val checkpointJson: String? = null,
    val sessionExemptedCategories: Set<RiskCategory> = emptySet()
) {
    init {
        require(taskId.isNotBlank()) { "TaskRunState.taskId must not be blank" }
        require(goal.isNotBlank()) { "TaskRunState.goal must not be blank" }
        require(stepCount >= 0) { "TaskRunState.stepCount must be >= 0, got $stepCount" }
        lastScreenHash?.let {
            require(it.isNotBlank()) { "TaskRunState.lastScreenHash must not be blank when present" }
        }
        checkpointJson?.let {
            require(it.isNotBlank()) { "TaskRunState.checkpointJson must not be blank when present" }
        }
        SafetyInvariants.validateSessionExemptedCategories(sessionExemptedCategories)
    }
}

/**
 * 长期记忆分层枚举。
 */
enum class MemoryTier {
    CORE,
    RECALL,
    ARCHIVAL
}

/**
 * 记忆条目契约。
 */
data class MemoryRecord(
    val id: String,
    val tier: MemoryTier,
    val content: String,
    val tags: List<String> = emptyList(),
    val updatedAt: Long,
    val markdownPath: String? = null
) {
    init {
        require(id.isNotBlank()) { "MemoryRecord.id must not be blank" }
        require(content.isNotBlank()) { "MemoryRecord.content must not be blank" }
        require(tags.all { it.isNotBlank() }) {
            "MemoryRecord.tags must not contain blank entries"
        }
        require(updatedAt >= 0L) { "MemoryRecord.updatedAt must be >= 0, got $updatedAt" }
        markdownPath?.let {
            require(it.isNotBlank()) { "MemoryRecord.markdownPath must not be blank when present" }
        }
    }
}

/**
 * 执行轨迹阶段枚举。
 */
enum class TracePhase {
    PERCEIVE,
    ROUTE_L1_SKILL,
    ROUTE_L2_TREE,
    ROUTE_L3_VLM,
    SAFETY_CHECK,
    EXECUTE,
    ERROR
}

/**
 * 单步执行轨迹事件契约。
 */
data class ExecutionTraceEvent(
    val traceId: String,
    val taskId: String,
    val stepIndex: Int,
    val phase: TracePhase,
    val summary: String,
    val decision: String,
    val durationMs: Long,
    val timestampMs: Long
) {
    init {
        require(traceId.isNotBlank()) { "ExecutionTraceEvent.traceId must not be blank" }
        require(taskId.isNotBlank()) { "ExecutionTraceEvent.taskId must not be blank" }
        require(stepIndex >= 0) { "ExecutionTraceEvent.stepIndex must be >= 0, got $stepIndex" }
        require(summary.isNotBlank()) { "ExecutionTraceEvent.summary must not be blank" }
        require(decision.isNotBlank()) { "ExecutionTraceEvent.decision must not be blank" }
        require(durationMs >= 0L) { "ExecutionTraceEvent.durationMs must be >= 0, got $durationMs" }
        require(timestampMs >= 0L) { "ExecutionTraceEvent.timestampMs must be >= 0, got $timestampMs" }
    }
}
