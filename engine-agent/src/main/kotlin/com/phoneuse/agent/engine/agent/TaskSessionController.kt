package com.phoneuse.agent.engine.agent

import com.phoneuse.agent.contract.SafetyGatekeeper
import com.phoneuse.agent.contract.SafetyPolicy
import com.phoneuse.agent.contract.ScreenPerceptionEngine
import com.phoneuse.agent.contract.ScreenSnapshot
import com.phoneuse.agent.contract.SkillManifest
import com.phoneuse.agent.contract.TaskRunState
import com.phoneuse.agent.contract.TaskStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicReference

/**
 * 任务会话生命周期控制器：
 * - 暴露只读 [StateFlow<TaskRunState>]；
 * - 支持毫秒级 `pause()` 与 `emergencyStop()` 并即时释放控制权与废弃旧快照；
 * - 支持 `resume(supplementalInstruction)` 强制重读最新屏幕并注入纠偏指令续跑；
 * - 支持 `TaskRunState` 检查点导出与断点恢复。
 */
class TaskSessionController(
    private val orchestrator: AgentOrchestrator,
    private val perceptionEngine: ScreenPerceptionEngine,
    private val safetyGatekeeper: SafetyGatekeeper,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
) {
    private val runMutex = Mutex()
    private val activeJobRef = AtomicReference<Job?>(null)
    private val activeSnapshotRef = AtomicReference<ScreenSnapshot?>(null)

    private val _state = MutableStateFlow(
        TaskRunState(
            taskId = "idle",
            goal = "idle",
            status = TaskStatus.IDLE,
            stepCount = 0
        )
    )
    val state: StateFlow<TaskRunState> = _state.asStateFlow()

    /**
     * 异步启动新任务，返回可监控的 [Job]。
     */
    fun start(
        taskId: String,
        goal: String,
        policy: SafetyPolicy = SafetyPolicy(),
        activeSkills: List<SkillManifest> = emptyList()
    ): Job {
        activeSnapshotRef.set(null)
        activeJobRef.getAndSet(null)?.cancel()
        val initial = TaskRunState(
            taskId = taskId,
            goal = goal,
            status = TaskStatus.RUNNING,
            stepCount = 0
        )
        _state.value = initial

        val job = scope.launch {
            runMutex.withLock {
                val result = orchestrator.run(
                    taskId = taskId,
                    goal = goal,
                    policy = policy,
                    activeSkills = activeSkills,
                    initialState = initial,
                    onSnapshotCaptured = { snap -> activeSnapshotRef.set(snap) },
                    onStateUpdate = { updated -> _state.value = updated }
                )
                _state.value = result.state
            }
        }
        activeJobRef.set(job)
        return job
    }

    /**
     * 挂起并等待新任务执行结束。
     */
    suspend fun startAndAwait(
        taskId: String,
        goal: String,
        policy: SafetyPolicy = SafetyPolicy(),
        activeSkills: List<SkillManifest> = emptyList()
    ): AgentRunResult = runMutex.withLock {
        activeSnapshotRef.set(null)
        val initial = TaskRunState(
            taskId = taskId,
            goal = goal,
            status = TaskStatus.RUNNING,
            stepCount = 0
        )
        _state.value = initial
        val result = orchestrator.run(
            taskId = taskId,
            goal = goal,
            policy = policy,
            activeSkills = activeSkills,
            initialState = initial,
            onSnapshotCaptured = { snap -> activeSnapshotRef.set(snap) },
            onStateUpdate = { updated -> _state.value = updated }
        )
        _state.value = result.state
        result
    }

    /**
     * 外部随时暂停任务：立即取消在途调度协程、丢弃缓存快照并将状态置为 [TaskStatus.WAITING_USER_TAKEOVER]。
     */
    suspend fun pause(reason: String = "用户主动暂停") {
        activeSnapshotRef.set(null)
        activeJobRef.getAndSet(null)?.cancelAndJoin()
        val current = _state.value
        val updatedCheckpoint = updateCheckpointForPause(current, reason)
        _state.value = current.copy(
            status = TaskStatus.WAITING_USER_TAKEOVER,
            checkpointJson = updatedCheckpoint ?: current.checkpointJson
        )
    }

    /**
     * 零延迟急停：立即置位 [SafetyGatekeeper] 急停标志、取消在途任务、丢弃快照并进入 [TaskStatus.STOPPED_BY_EMERGENCY]。
     */
    fun emergencyStop(source: String = "USER_EMERGENCY_STOP") {
        safetyGatekeeper.triggerEmergencyStop(source)
        activeSnapshotRef.set(null)
        activeJobRef.getAndSet(null)?.cancel()
        val current = _state.value
        _state.value = current.copy(status = TaskStatus.STOPPED_BY_EMERGENCY)
    }

    /**
     * 异步恢复任务：强制丢弃暂停前快照并重新读屏，注入可选纠偏指令后继续推理。
     */
    fun resume(
        supplementalInstruction: String? = null,
        policy: SafetyPolicy = SafetyPolicy(),
        activeSkills: List<SkillManifest> = emptyList()
    ): Job {
        activeJobRef.getAndSet(null)?.cancel()
        val job = scope.launch {
            resumeAndAwait(supplementalInstruction, policy, activeSkills)
        }
        activeJobRef.set(job)
        return job
    }

    /**
     * 恢复任务并等待执行结果：强制丢弃旧快照 -> 重新采集最新 [ScreenSnapshot] -> 注入补充纠偏指令续跑。
     */
    suspend fun resumeAndAwait(
        supplementalInstruction: String? = null,
        policy: SafetyPolicy = SafetyPolicy(),
        activeSkills: List<SkillManifest> = emptyList()
    ): AgentRunResult = runMutex.withLock {
        val current = _state.value
        if (safetyGatekeeper.isEmergencyStopped()) {
            val stopped = current.copy(status = TaskStatus.STOPPED_BY_EMERGENCY)
            _state.value = stopped
            return@withLock AgentRunResult(stopped, "急停状态未解除，禁止恢复执行")
        }

        // 强制丢弃暂停前旧快照并重采最新屏幕状态
        activeSnapshotRef.set(null)
        val freshSnapshot = perceptionEngine.captureSnapshot(includeSoMAnnotation = false)
        activeSnapshotRef.set(freshSnapshot)

        val resumedState = current.copy(
            status = TaskStatus.RUNNING,
            lastScreenHash = freshSnapshot.screenHash
        )
        _state.value = resumedState

        val result = orchestrator.run(
            taskId = resumedState.taskId,
            goal = resumedState.goal,
            policy = policy,
            activeSkills = activeSkills,
            initialState = resumedState,
            supplementalInstruction = supplementalInstruction,
            initialFreshSnapshot = freshSnapshot,
            onSnapshotCaptured = { snap -> activeSnapshotRef.set(snap) },
            onStateUpdate = { updated -> _state.value = updated }
        )
        _state.value = result.state
        result
    }

    /**
     * 导出当前内部检查点 JSON 字符串（供 `:engine-memory` 持久化）。
     */
    fun exportCheckpointJson(): String? = _state.value.checkpointJson

    /**
     * 导出完整序列化的 [TaskRunState] JSON。
     */
    fun exportTaskRunStateJson(): String = TaskRunStateSerializer.encode(_state.value)

    /**
     * 从持久化的 [TaskRunState] 恢复会话状态（断点续跑）。
     */
    fun restoreFromState(savedState: TaskRunState) {
        activeSnapshotRef.set(null)
        activeJobRef.getAndSet(null)?.cancel()
        _state.value = savedState
    }

    /**
     * 从序列化的 JSON 字符串恢复 [TaskRunState]。
     */
    fun restoreFromJson(stateJson: String) {
        restoreFromState(TaskRunStateSerializer.decode(stateJson))
    }

    /**
     * 返回当前持有的现场屏幕快照；在暂停或急停后保证返回 `null`。
     */
    fun currentActiveSnapshot(): ScreenSnapshot? = activeSnapshotRef.get()

    private fun updateCheckpointForPause(state: TaskRunState, reason: String): String? {
        val existing = state.checkpointJson ?: return null
        return runCatching {
            val decoded = AgentCheckpointCodec.decode(existing)
            AgentCheckpointCodec.encode(
                decoded.copy(
                    stepCount = state.stepCount,
                    lastScreenHash = state.lastScreenHash,
                    lastStopReason = reason
                )
            )
        }.getOrNull()
    }
}
