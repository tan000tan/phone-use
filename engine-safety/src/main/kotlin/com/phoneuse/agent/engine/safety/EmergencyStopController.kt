package com.phoneuse.agent.engine.safety

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 急停状态快照，供上层状态机与 UI 只读订阅。
 */
data class EmergencyStopState(
    val isStopped: Boolean = false,
    val source: String? = null,
    val triggeredAtMs: Long? = null
)

/**
 * 双通道急停控制器：
 * 1. 主动触控/指令通道：`triggerEmergencyStop(source)`；
 * 2. 物理音量减键连按通道：`onVolumeDownEvent(isTaskRunning, timestampMs)`，
 *    仅在任务运行期间且时间窗口（默认 500ms）内连续两次按键时触发，非运行期完全忽略。
 */
class EmergencyStopController(
    private val clock: SafetyClock = SystemSafetyClock,
    private val doublePressWindowMs: Long = DEFAULT_DOUBLE_PRESS_WINDOW_MS,
    private var controlLock: ScreenControlLock? = null,
    private var approvalCoordinator: ApprovalCoordinator? = null,
    private var permitTokenManager: PermitTokenManager? = null
) {
    init {
        require(doublePressWindowMs > 0L) {
            "doublePressWindowMs must be positive, got $doublePressWindowMs"
        }
    }

    private val lock = Any()
    private val _state = MutableStateFlow(EmergencyStopState())
    private var lastVolumeDownMs: Long? = null

    /**
     * 只读急停状态流。
     */
    val state: StateFlow<EmergencyStopState> = _state.asStateFlow()

    internal fun bindDependencies(
        controlLock: ScreenControlLock,
        approvalCoordinator: ApprovalCoordinator,
        permitTokenManager: PermitTokenManager
    ) {
        this.controlLock = controlLock
        this.approvalCoordinator = approvalCoordinator
        this.permitTokenManager = permitTokenManager
    }

    fun isEmergencyStopped(): Boolean = _state.value.isStopped

    /**
     * 立即触发急停，置位状态并同步释放控制锁、作废未消费令牌及中断所有挂起审批。
     */
    fun triggerEmergencyStop(source: String) {
        val normalizedSource = source.ifBlank { "unknown" }
        synchronized(lock) {
            _state.value = EmergencyStopState(
                isStopped = true,
                source = normalizedSource,
                triggeredAtMs = clock.nowMs()
            )
            lastVolumeDownMs = null
        }
        controlLock?.forceReleaseAll()
        permitTokenManager?.invalidateAll(byEmergencyStop = true)
        approvalCoordinator?.cancelAllForEmergencyStop(normalizedSource)
    }

    /**
     * 处理物理音量减键事件。
     * 非运行期间直接忽略并清空计数；运行期间在 [doublePressWindowMs] 窗口内连按两次则触发急停。
     * @return 本次事件是否触发了急停
     */
    fun onVolumeDownEvent(
        isTaskRunning: Boolean,
        timestampMs: Long = clock.nowMs()
    ): Boolean {
        val shouldTrigger = synchronized(lock) {
            if (!isTaskRunning) {
                lastVolumeDownMs = null
                return@synchronized false
            }
            if (_state.value.isStopped) {
                return@synchronized false
            }
            val prev = lastVolumeDownMs
            if (prev != null && timestampMs >= prev && (timestampMs - prev) <= doublePressWindowMs) {
                lastVolumeDownMs = null
                true
            } else {
                lastVolumeDownMs = timestampMs
                false
            }
        }
        if (shouldTrigger) {
            triggerEmergencyStop(SOURCE_VOLUME_DOWN_DOUBLE_PRESS)
        }
        return shouldTrigger
    }

    /**
     * 复位急停标志，供用户人工确认终止或重启任务后恢复门禁。
     */
    fun resetEmergencyStop() {
        synchronized(lock) {
            _state.value = EmergencyStopState()
            lastVolumeDownMs = null
        }
    }

    companion object {
        const val DEFAULT_DOUBLE_PRESS_WINDOW_MS: Long = 500L
        const val SOURCE_VOLUME_DOWN_DOUBLE_PRESS: String = "volume_down_double_press"
    }
}
