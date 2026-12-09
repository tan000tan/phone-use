package com.phoneuse.agent.engine.perception

import com.phoneuse.agent.contract.RectBounds

/**
 * 屏幕感知模块统一时间源接口，便于在单测中注入确定性时钟。
 */
fun interface PerceptionClock {
    fun nowMs(): Long
}

/**
 * 基于系统毫秒时钟的默认时间源实现。
 */
object SystemPerceptionClock : PerceptionClock {
    override fun nowMs(): Long = System.currentTimeMillis()
}

/**
 * 平台无关的原始无障碍树节点模型。
 *
 * 用于隔离 Android `AccessibilityNodeInfo` 框架依赖，使 M4 感知算法可在纯 JVM 环境下 100% 离线测试，
 * 并供后续 M5 `:engine-control` 无障碍服务直接映射注入。
 */
data class RawAccessibilityNode(
    val text: String? = null,
    val contentDesc: String? = null,
    val hint: String? = null,
    val resourceId: String? = null,
    val className: String? = null,
    val bounds: RectBounds,
    val visibleToUser: Boolean = true,
    val clickable: Boolean = false,
    val editable: Boolean = false,
    val scrollable: Boolean = false,
    val isPassword: Boolean = false,
    val enabled: Boolean = true,
    val children: List<RawAccessibilityNode> = emptyList()
)

/**
 * 原始窗口快照模型，包含窗口元数据与无障碍根节点。
 */
data class RawWindowSnapshot(
    val packageName: String,
    val activityName: String? = null,
    val isSecureFlag: Boolean = false,
    val screenWidth: Int = 0,
    val screenHeight: Int = 0,
    val rootNode: RawAccessibilityNode? = null
)

/**
 * 无障碍 UI 树采集源抽象，由端侧无障碍服务或测试桩实现。
 */
interface AccessibilityTreeSource {
    suspend fun captureTree(): RawWindowSnapshot
}

/**
 * 原始截屏帧载体。
 *
 * 端侧可通过 [pngBytes] 或 [filePath] 向 Canvas 渲染器提供底图；纯 JVM 离线测试可仅提供尺寸。
 */
data class CapturedFrame(
    val width: Int,
    val height: Int,
    val pngBytes: ByteArray? = null,
    val filePath: String? = null
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CapturedFrame) return false
        if (width != other.width || height != other.height) return false
        if (pngBytes != null) {
            if (other.pngBytes == null || !pngBytes.contentEquals(other.pngBytes)) return false
        } else if (other.pngBytes != null) {
            return false
        }
        return filePath == other.filePath
    }

    override fun hashCode(): Int {
        var result = width
        result = 31 * result + height
        result = 31 * result + (pngBytes?.contentHashCode() ?: 0)
        result = 31 * result + (filePath?.hashCode() ?: 0)
        return result
    }
}

/**
 * 屏幕截图输入源抽象。
 */
interface ScreenCaptureSource {
    suspend fun capture(): CapturedFrame?
}
