package com.phoneuse.agent.overlay

import com.phoneuse.agent.contract.SafetyMode
import com.phoneuse.agent.contract.TaskRunState
import com.phoneuse.agent.contract.TaskStatus
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * 对齐 UI_SPEC.md 第 3 页的悬浮窗三态枚举。
 */
enum class OverlayDisplayMode {
    IDLE_EDGE,
    RUNNING_CAPSULE,
    PAUSED_TAKEOVER
}

/**
 * 透明视觉叠加层触摸反馈事件流（仅当开关打开时下发，且渲染窗口严禁拦截触摸）。
 */
sealed interface VisualTouchEffect {
    data class TapRipple(
        val id: Long,
        val normalizedX: Float,
        val normalizedY: Float,
        val indexLabel: String? = null,
        val isLongPress: Boolean = false
    ) : VisualTouchEffect

    data class SwipeTrail(
        val id: Long,
        val startX: Float,
        val startY: Float,
        val endX: Float,
        val endY: Float
    ) : VisualTouchEffect
}

/**
 * 全局悬浮窗与视觉叠加层只读状态快照。
 */
data class OverlayUiState(
    val isOverlayEnabled: Boolean = false,
    val mode: OverlayDisplayMode = OverlayDisplayMode.IDLE_EDGE,
    val taskStatus: TaskStatus = TaskStatus.IDLE,
    val safetyMode: SafetyMode = SafetyMode.AUTO,
    val currentStep: Int = 0,
    val maxSteps: Int = 40,
    val routeLabel: String = "L2",
    val currentActionSummary: String = "",
    val recentLogs: List<String> = emptyList(),
    val visualOverlayEnabled: Boolean = true
)

/**
 * 全局悬浮窗三态状态机与视觉效果事件总线。
 */
class OverlayStateStore {
    private val _state = MutableStateFlow(OverlayUiState())
    val state: StateFlow<OverlayUiState> = _state.asStateFlow()

    private val _visualEffects = MutableSharedFlow<VisualTouchEffect>(
        replay = 0,
        extraBufferCapacity = 32,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val visualEffects: SharedFlow<VisualTouchEffect> = _visualEffects.asSharedFlow()

    fun setOverlayEnabled(enabled: Boolean) {
        _state.update { it.copy(isOverlayEnabled = enabled) }
    }

    fun setVisualOverlayEnabled(enabled: Boolean) {
        _state.update { it.copy(visualOverlayEnabled = enabled) }
    }

    fun onSafetyModeChanged(mode: SafetyMode) {
        _state.update { it.copy(safetyMode = mode) }
    }

    fun onTaskStateChanged(taskState: TaskRunState, maxSteps: Int) {
        val nextMode = when (taskState.status) {
            TaskStatus.RUNNING,
            TaskStatus.WAITING_APPROVAL -> OverlayDisplayMode.RUNNING_CAPSULE
            TaskStatus.WAITING_USER_TAKEOVER,
            TaskStatus.STOPPED_BY_EMERGENCY -> OverlayDisplayMode.PAUSED_TAKEOVER
            TaskStatus.IDLE,
            TaskStatus.COMPLETED,
            TaskStatus.FAILED -> OverlayDisplayMode.IDLE_EDGE
        }
        _state.update { current ->
            current.copy(
                mode = nextMode,
                taskStatus = taskState.status,
                currentStep = taskState.stepCount,
                maxSteps = maxSteps.coerceAtLeast(1)
            )
        }
    }

    fun onStepProgress(step: Int, maxSteps: Int, routeLabel: String, summary: String) {
        _state.update { current ->
            val updatedLogs = (current.recentLogs + "#$step [$routeLabel] $summary").takeLast(MAX_RECENT_LOGS)
            current.copy(
                currentStep = step,
                maxSteps = maxSteps.coerceAtLeast(1),
                routeLabel = routeLabel,
                currentActionSummary = summary,
                recentLogs = updatedLogs
            )
        }
    }

    fun emitVisualEffect(effect: VisualTouchEffect): Boolean {
        if (!_state.value.visualOverlayEnabled) return false
        return _visualEffects.tryEmit(effect)
    }

    fun resetToIdle() {
        _state.update {
            it.copy(
                mode = OverlayDisplayMode.IDLE_EDGE,
                taskStatus = TaskStatus.IDLE,
                currentStep = 0,
                currentActionSummary = ""
            )
        }
    }

    companion object {
        private const val MAX_RECENT_LOGS = 3
    }
}
