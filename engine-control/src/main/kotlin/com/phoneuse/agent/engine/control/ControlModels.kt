package com.phoneuse.agent.engine.control

import com.phoneuse.agent.contract.ActionIntent
import com.phoneuse.agent.contract.ContractErrorCode
import com.phoneuse.agent.contract.ControlChannel
import com.phoneuse.agent.contract.ScreenSnapshot
import com.phoneuse.agent.contract.SwipeDirection
import com.phoneuse.agent.contract.UiNodeCompact
import kotlinx.coroutines.delay

/**
 * 时钟抽象，便于单元测试注入确定性时间。
 */
fun interface ControlClock {
    fun nowMs(): Long
}

object SystemControlClock : ControlClock {
    override fun nowMs(): Long = System.currentTimeMillis()
}

/**
 * 异步延迟抽象，便于 `Wait` 动作在离线单测中快速验证。
 */
fun interface ControlDelayer {
    suspend fun delayMs(durationMs: Long)
}

object CoroutineControlDelayer : ControlDelayer {
    override suspend fun delayMs(durationMs: Long) {
        delay(durationMs)
    }
}

/**
 * 屏幕物理像素尺寸。
 */
data class ScreenGeometry(
    val widthPx: Int = 1080,
    val heightPx: Int = 2400
) {
    init {
        require(widthPx > 0) { "ScreenGeometry.widthPx must be positive, got $widthPx" }
        require(heightPx > 0) { "ScreenGeometry.heightPx must be positive, got $heightPx" }
    }
}

/**
 * 执行期感知上下文：绑定最新屏幕快照与屏幕物理分辨率。
 */
data class ControlSnapshotContext(
    val snapshot: ScreenSnapshot,
    val geometry: ScreenGeometry = ScreenGeometry()
)

/**
 * 屏幕快照上下文供给器，由装配层对接 `:engine-perception` 最新快照。
 */
fun interface ControlSnapshotProvider {
    suspend fun currentContext(): ControlSnapshotContext?
}

/**
 * `:engine-control` 运行策略配置。
 */
data class ControlPolicyConfig(
    val safeMinX: Float = 0.02f,
    val safeMaxX: Float = 0.98f,
    val safeMinY: Float = 0.04f,
    val safeMaxY: Float = 0.95f,
    val swipeMarginLow: Float = 0.22f,
    val swipeMarginHigh: Float = 0.78f,
    val enableClipboardFallback: Boolean = true,
    val wakeLockTimeoutMs: Long = DEFAULT_WAKELOCK_TIMEOUT_MS,
    val defaultGeometry: ScreenGeometry = ScreenGeometry()
) {
    init {
        require(safeMinX in 0f..1f && safeMaxX in 0f..1f && safeMinX < safeMaxX) {
            "Invalid horizontal safe margin: $safeMinX..$safeMaxX"
        }
        require(safeMinY in 0f..1f && safeMaxY in 0f..1f && safeMinY < safeMaxY) {
            "Invalid vertical safe margin: $safeMinY..$safeMaxY"
        }
        require(swipeMarginLow in 0f..1f && swipeMarginHigh in 0f..1f && swipeMarginLow < swipeMarginHigh) {
            "Invalid swipe margin: $swipeMarginLow..$swipeMarginHigh"
        }
        require(wakeLockTimeoutMs > 0L) {
            "wakeLockTimeoutMs must be positive, got $wakeLockTimeoutMs"
        }
    }

    companion object {
        const val DEFAULT_WAKELOCK_TIMEOUT_MS: Long = 600_000L
    }
}

/**
 * 单通道内部执行结果模型。
 */
data class ChannelOutcome(
    val success: Boolean,
    val channel: ControlChannel,
    val errorCode: ContractErrorCode? = null,
    val message: String? = null
) {
    companion object {
        fun ok(channel: ControlChannel, message: String? = null): ChannelOutcome =
            ChannelOutcome(success = true, channel = channel, message = message)

        fun fail(
            channel: ControlChannel,
            errorCode: ContractErrorCode,
            message: String? = null
        ): ChannelOutcome = ChannelOutcome(
            success = false,
            channel = channel,
            errorCode = errorCode,
            message = message
        )
    }
}

data class ResolvedPoint(
    val xPx: Float,
    val yPx: Float,
    val normalizedX: Float,
    val normalizedY: Float,
    val matchedNode: UiNodeCompact?
)

data class ResolvedSwipe(
    val startXPx: Float,
    val startYPx: Float,
    val endXPx: Float,
    val endYPx: Float
)

sealed interface PointResolution {
    data class Success(val point: ResolvedPoint) : PointResolution
    data class NodeNotFound(val nodeIndex: Int) : PointResolution
}

/**
 * 坐标解析与安全内边距裁剪器：
 * - 优先按 `nodeIndex` 查当前 [ScreenSnapshot.interactiveNodes] 中心坐标；
 * - 若 `nodeIndex` 未命中且同时传入归一化坐标，则回退至归一化坐标；
 * - 全部点击/滑动坐标统一裁剪至安全内边距区间，避开状态栏与手势导航条。
 */
class CoordinateResolver(
    private val config: ControlPolicyConfig = ControlPolicyConfig()
) {
    fun resolvePoint(
        nodeIndex: Int?,
        normalizedX: Float?,
        normalizedY: Float?,
        context: ControlSnapshotContext?
    ): PointResolution {
        val geometry = context?.geometry ?: config.defaultGeometry

        if (nodeIndex != null) {
            val node = context?.snapshot?.interactiveNodes?.firstOrNull { it.index == nodeIndex }
            if (node != null) {
                val centerXPx = (node.bounds.left + node.bounds.right) / 2f
                val centerYPx = (node.bounds.top + node.bounds.bottom) / 2f
                val normX = (centerXPx / geometry.widthPx).coerceIn(config.safeMinX, config.safeMaxX)
                val normY = (centerYPx / geometry.heightPx).coerceIn(config.safeMinY, config.safeMaxY)
                return PointResolution.Success(
                    ResolvedPoint(
                        xPx = normX * geometry.widthPx,
                        yPx = normY * geometry.heightPx,
                        normalizedX = normX,
                        normalizedY = normY,
                        matchedNode = node
                    )
                )
            }
            if (normalizedX == null || normalizedY == null) {
                return PointResolution.NodeNotFound(nodeIndex)
            }
        }

        val normX = requireNotNull(normalizedX).coerceIn(config.safeMinX, config.safeMaxX)
        val normY = requireNotNull(normalizedY).coerceIn(config.safeMinY, config.safeMaxY)
        return PointResolution.Success(
            ResolvedPoint(
                xPx = normX * geometry.widthPx,
                yPx = normY * geometry.heightPx,
                normalizedX = normX,
                normalizedY = normY,
                matchedNode = null
            )
        )
    }

    fun resolveSwipe(
        intent: ActionIntent.Swipe,
        geometry: ScreenGeometry
    ): ResolvedSwipe {
        val (rawStartX, rawStartY, rawEndX, rawEndY) = if (
            intent.startX != null &&
            intent.startY != null &&
            intent.endX != null &&
            intent.endY != null
        ) {
            listOf(intent.startX!!, intent.startY!!, intent.endX!!, intent.endY!!)
        } else {
            val low = config.swipeMarginLow
            val high = config.swipeMarginHigh
            when (requireNotNull(intent.direction)) {
                SwipeDirection.UP -> listOf(0.5f, high, 0.5f, low)
                SwipeDirection.DOWN -> listOf(0.5f, low, 0.5f, high)
                SwipeDirection.LEFT -> listOf(high, 0.5f, low, 0.5f)
                SwipeDirection.RIGHT -> listOf(low, 0.5f, high, 0.5f)
            }
        }

        val startNormX = rawStartX.coerceIn(config.safeMinX, config.safeMaxX)
        val startNormY = rawStartY.coerceIn(config.safeMinY, config.safeMaxY)
        val endNormX = rawEndX.coerceIn(config.safeMinX, config.safeMaxX)
        val endNormY = rawEndY.coerceIn(config.safeMinY, config.safeMaxY)

        return ResolvedSwipe(
            startXPx = startNormX * geometry.widthPx,
            startYPx = startNormY * geometry.heightPx,
            endXPx = endNormX * geometry.widthPx,
            endYPx = endNormY * geometry.heightPx
        )
    }
}

internal fun isNonControlIntent(intent: ActionIntent): Boolean = when (intent) {
    is ActionIntent.InvokeTool,
    is ActionIntent.RequestVision,
    is ActionIntent.AskUserTakeover,
    is ActionIntent.Finish,
    is ActionIntent.Abort -> true
    else -> false
}
