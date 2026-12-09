package com.phoneuse.agent.overlay

import com.phoneuse.agent.contract.SafetyMode

/**
 * 原生悬浮窗渲染纯数据快照，便于离线单测三态展示、日志裁剪与视觉轨迹开关。
 */
data class OverlayRenderModel(
    val mode: OverlayDisplayMode,
    val safetyDotColorArgb: Long,
    val capsuleHeadline: String,
    val recentLogs: List<String>,
    val showPauseAndStopButtons: Boolean,
    val showTakeoverActionBar: Boolean,
    val allowVisualTrailDrawing: Boolean
) {
    companion object {
        private const val COLOR_READ_ONLY = 0xFF607D8BL
        private const val COLOR_AUTO = 0xFF10A37FL
        private const val COLOR_TURBO = 0xFFF59E0BL

        fun fromState(state: OverlayUiState): OverlayRenderModel {
            val dotColor = when (state.safetyMode) {
                SafetyMode.READ_ONLY -> COLOR_READ_ONLY
                SafetyMode.AUTO -> COLOR_AUTO
                SafetyMode.TURBO -> COLOR_TURBO
            }
            val headline = when (state.mode) {
                OverlayDisplayMode.IDLE_EDGE -> "待命"
                OverlayDisplayMode.RUNNING_CAPSULE -> {
                    val actionText = state.currentActionSummary.ifBlank { "执行中" }
                    "${state.currentStep}/${state.maxSteps} · ${state.routeLabel} · $actionText"
                }
                OverlayDisplayMode.PAUSED_TAKEOVER ->
                    state.currentActionSummary.ifBlank { "任务已暂停 · 已释放控制锁" }
            }
            return OverlayRenderModel(
                mode = state.mode,
                safetyDotColorArgb = dotColor,
                capsuleHeadline = headline,
                recentLogs = state.recentLogs.takeLast(3),
                showPauseAndStopButtons = state.mode == OverlayDisplayMode.RUNNING_CAPSULE,
                showTakeoverActionBar = state.mode == OverlayDisplayMode.PAUSED_TAKEOVER,
                allowVisualTrailDrawing = state.visualOverlayEnabled
            )
        }
    }
}
