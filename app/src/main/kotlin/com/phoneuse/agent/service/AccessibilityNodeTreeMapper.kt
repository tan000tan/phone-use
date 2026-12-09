package com.phoneuse.agent.service

import android.graphics.Rect
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.phoneuse.agent.contract.RectBounds
import com.phoneuse.agent.data.PhysicalStopGesture
import com.phoneuse.agent.engine.perception.RawAccessibilityNode
import com.phoneuse.agent.engine.perception.RawWindowSnapshot
import com.phoneuse.agent.engine.safety.EmergencyStopController

/**
 * 平台无关的原始无障碍节点输入快照，便于在纯 JVM 离线单测中验证树映射逻辑。
 */
data class AccessibilityNodeSnapshotInput(
    val text: String? = null,
    val contentDesc: String? = null,
    val hint: String? = null,
    val resourceId: String? = null,
    val className: String? = null,
    val bounds: RectBounds = RectBounds(0, 0, 0, 0),
    val visibleToUser: Boolean = true,
    val clickable: Boolean = false,
    val editable: Boolean = false,
    val scrollable: Boolean = false,
    val isPassword: Boolean = false,
    val enabled: Boolean = true,
    val children: List<AccessibilityNodeSnapshotInput> = emptyList()
)

/**
 * Android `AccessibilityNodeInfo` 与 `:engine-perception` [RawWindowSnapshot] 转换器。
 */
object AccessibilityNodeTreeMapper {

    fun buildRawWindowSnapshot(
        packageName: String,
        activityName: String? = null,
        isSecureFlag: Boolean = false,
        screenWidth: Int = 0,
        screenHeight: Int = 0,
        rootInput: AccessibilityNodeSnapshotInput?
    ): RawWindowSnapshot = RawWindowSnapshot(
        packageName = packageName,
        activityName = activityName,
        isSecureFlag = isSecureFlag,
        screenWidth = screenWidth,
        screenHeight = screenHeight,
        rootNode = rootInput?.let(::mapNode)
    )

    fun mapNode(input: AccessibilityNodeSnapshotInput): RawAccessibilityNode = RawAccessibilityNode(
        text = input.text,
        contentDesc = input.contentDesc,
        hint = input.hint,
        resourceId = input.resourceId,
        className = input.className,
        bounds = input.bounds,
        visibleToUser = input.visibleToUser,
        clickable = input.clickable,
        editable = input.editable,
        scrollable = input.scrollable,
        isPassword = input.isPassword,
        enabled = input.enabled,
        children = input.children.map(::mapNode)
    )

    fun extractFromAccessibilityNode(
        node: AccessibilityNodeInfo,
        depth: Int = 0,
        maxDepth: Int = MAX_TREE_DEPTH
    ): AccessibilityNodeSnapshotInput {
        val rect = Rect()
        node.getBoundsInScreen(rect)
        val hintText = node.hintText?.toString()
        val children = if (depth < maxDepth) {
            buildList {
                for (i in 0 until node.childCount) {
                    val child = node.getChild(i) ?: continue
                    add(extractFromAccessibilityNode(child, depth + 1, maxDepth))
                }
            }
        } else {
            emptyList()
        }
        return AccessibilityNodeSnapshotInput(
            text = node.text?.toString(),
            contentDesc = node.contentDescription?.toString(),
            hint = hintText,
            resourceId = node.viewIdResourceName,
            className = node.className?.toString(),
            bounds = RectBounds(rect.left, rect.top, rect.right, rect.bottom),
            visibleToUser = node.isVisibleToUser,
            clickable = node.isClickable,
            editable = node.isEditable,
            scrollable = node.isScrollable,
            isPassword = node.isPassword,
            enabled = node.isEnabled,
            children = children
        )
    }

    private const val MAX_TREE_DEPTH = 48
}

/**
 * 物理急停按键处理器：
 * 仅在任务运行期响应配置好的物理连按手势；非运行期或 `DISABLED` 时一律返回 `false` 完全透传系统。
 */
class PhysicalEmergencyKeyHandler(
    private val emergencyStopController: EmergencyStopController,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val doublePressWindowMs: Long = EmergencyStopController.DEFAULT_DOUBLE_PRESS_WINDOW_MS
) {
    private val lock = Any()
    private var lastVolumeUpMs: Long? = null

    fun handleKeyEvent(
        keyCode: Int,
        isActionDown: Boolean,
        isTaskRunning: Boolean,
        gesture: PhysicalStopGesture
    ): Boolean {
        if (!isActionDown || !isTaskRunning || gesture == PhysicalStopGesture.DISABLED) {
            if (!isTaskRunning || gesture == PhysicalStopGesture.DISABLED) {
                synchronized(lock) { lastVolumeUpMs = null }
                emergencyStopController.onVolumeDownEvent(isTaskRunning = false, timestampMs = clockMs())
            }
            return false
        }

        val now = clockMs()
        return when (gesture) {
            PhysicalStopGesture.VOLUME_DOWN_DOUBLE_PRESS -> {
                if (keyCode != KEYCODE_VOLUME_DOWN) return false
                emergencyStopController.onVolumeDownEvent(isTaskRunning = true, timestampMs = now)
            }

            PhysicalStopGesture.VOLUME_UP_DOUBLE_PRESS -> {
                if (keyCode != KEYCODE_VOLUME_UP) return false
                val triggered = synchronized(lock) {
                    if (emergencyStopController.isEmergencyStopped()) {
                        false
                    } else {
                        val prev = lastVolumeUpMs
                        if (prev != null && now >= prev && (now - prev) <= doublePressWindowMs) {
                            lastVolumeUpMs = null
                            true
                        } else {
                            lastVolumeUpMs = now
                            false
                        }
                    }
                }
                if (triggered) {
                    emergencyStopController.triggerEmergencyStop(SOURCE_VOLUME_UP_DOUBLE_PRESS)
                }
                triggered
            }

            PhysicalStopGesture.DISABLED -> false
        }
    }

    companion object {
        const val KEYCODE_VOLUME_UP: Int = KeyEvent.KEYCODE_VOLUME_UP
        const val KEYCODE_VOLUME_DOWN: Int = KeyEvent.KEYCODE_VOLUME_DOWN
        const val SOURCE_VOLUME_UP_DOUBLE_PRESS: String = "volume_up_double_press"
    }
}
