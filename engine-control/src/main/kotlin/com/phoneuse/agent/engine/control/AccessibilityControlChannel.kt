package com.phoneuse.agent.engine.control

import com.phoneuse.agent.contract.ActionIntent
import com.phoneuse.agent.contract.ClipboardAction
import com.phoneuse.agent.contract.ContractErrorCode
import com.phoneuse.agent.contract.ControlChannel
import com.phoneuse.agent.contract.RectBounds
import com.phoneuse.agent.contract.SystemActionType
import com.phoneuse.agent.contract.UiNodeCompact

/**
 * 无障碍全局动作抽象。
 */
enum class AccessibilityGlobalAction {
    BACK,
    HOME,
    RECENTS,
    NOTIFICATIONS
}

/**
 * 平台无关的无障碍底层执行适配器，便于离线 JVM 单测与 Android 真机实现解耦。
 */
interface AccessibilityBackend {
    fun isReady(): Boolean
    suspend fun clickNode(nodeIndex: Int, bounds: RectBounds): Boolean
    suspend fun dispatchTap(xPx: Float, yPx: Float): Boolean
    suspend fun dispatchLongPress(xPx: Float, yPx: Float, durationMs: Long): Boolean
    suspend fun dispatchSwipe(
        startXPx: Float,
        startYPx: Float,
        endXPx: Float,
        endYPx: Float,
        durationMs: Long
    ): Boolean
    suspend fun setNodeText(
        nodeIndex: Int?,
        bounds: RectBounds?,
        text: String,
        clearBeforeInput: Boolean,
        submitAfterInput: Boolean
    ): Boolean
    suspend fun performPasteOnNode(
        nodeIndex: Int?,
        bounds: RectBounds?,
        clearBeforeInput: Boolean,
        submitAfterInput: Boolean
    ): Boolean
    suspend fun performGlobalAction(action: AccessibilityGlobalAction): Boolean
    suspend fun pressKeyCode(keyCode: Int): Boolean
    suspend fun launchApp(packageName: String): Boolean
    suspend fun readClipboard(): String?
    suspend fun writeClipboard(text: String): Boolean
    suspend fun acquireWakeLock(timeoutMs: Long): Boolean
    suspend fun releaseWakeLock(): Boolean
}

/**
 * 主操控通道：基于 Android 无障碍服务能力执行点击、长按、滑动、设值、按键、启动应用、剪贴板与系统动作。
 */
class AccessibilityControlChannel(
    private val backend: AccessibilityBackend,
    private val config: ControlPolicyConfig = ControlPolicyConfig(),
    private val delayer: ControlDelayer = CoroutineControlDelayer,
    private val resolver: CoordinateResolver = CoordinateResolver(config)
) {
    fun isReady(): Boolean = backend.isReady()

    suspend fun tap(intent: ActionIntent.Tap, context: ControlSnapshotContext?): ChannelOutcome {
        val resolution = resolver.resolvePoint(intent.nodeIndex, intent.normalizedX, intent.normalizedY, context)
        if (resolution is PointResolution.NodeNotFound) {
            return ChannelOutcome.fail(
                ControlChannel.ACCESSIBILITY,
                ContractErrorCode.NODE_NOT_FOUND,
                "Tap target nodeIndex=${resolution.nodeIndex} not found"
            )
        }
        if (!backend.isReady()) {
            return ChannelOutcome.fail(
                ControlChannel.ACCESSIBILITY,
                ContractErrorCode.CHANNEL_UNAVAILABLE,
                "Accessibility backend is not ready"
            )
        }

        val point = (resolution as PointResolution.Success).point
        val nodeClicked = point.matchedNode?.let { backend.clickNode(it.index, it.bounds) } == true
        val gestureSucceeded = nodeClicked || backend.dispatchTap(point.xPx, point.yPx)

        return if (gestureSucceeded) {
            ChannelOutcome.ok(ControlChannel.ACCESSIBILITY)
        } else {
            ChannelOutcome.fail(
                ControlChannel.ACCESSIBILITY,
                ContractErrorCode.EXECUTION_FAILED,
                "Accessibility tap failed at (${point.xPx}, ${point.yPx})"
            )
        }
    }

    suspend fun longPress(intent: ActionIntent.LongPress, context: ControlSnapshotContext?): ChannelOutcome {
        val resolution = resolver.resolvePoint(intent.nodeIndex, intent.normalizedX, intent.normalizedY, context)
        if (resolution is PointResolution.NodeNotFound) {
            return ChannelOutcome.fail(
                ControlChannel.ACCESSIBILITY,
                ContractErrorCode.NODE_NOT_FOUND,
                "LongPress target nodeIndex=${resolution.nodeIndex} not found"
            )
        }
        if (!backend.isReady()) {
            return ChannelOutcome.fail(
                ControlChannel.ACCESSIBILITY,
                ContractErrorCode.CHANNEL_UNAVAILABLE,
                "Accessibility backend is not ready"
            )
        }

        val point = (resolution as PointResolution.Success).point
        return if (backend.dispatchLongPress(point.xPx, point.yPx, intent.durationMs)) {
            ChannelOutcome.ok(ControlChannel.ACCESSIBILITY)
        } else {
            ChannelOutcome.fail(
                ControlChannel.ACCESSIBILITY,
                ContractErrorCode.EXECUTION_FAILED,
                "Accessibility long press failed at (${point.xPx}, ${point.yPx})"
            )
        }
    }

    suspend fun swipe(intent: ActionIntent.Swipe, context: ControlSnapshotContext?): ChannelOutcome {
        if (!backend.isReady()) {
            return ChannelOutcome.fail(
                ControlChannel.ACCESSIBILITY,
                ContractErrorCode.CHANNEL_UNAVAILABLE,
                "Accessibility backend is not ready"
            )
        }
        val geometry = context?.geometry ?: config.defaultGeometry
        val resolved = resolver.resolveSwipe(intent, geometry)
        return if (backend.dispatchSwipe(resolved.startXPx, resolved.startYPx, resolved.endXPx, resolved.endYPx, intent.durationMs)) {
            ChannelOutcome.ok(ControlChannel.ACCESSIBILITY)
        } else {
            ChannelOutcome.fail(
                ControlChannel.ACCESSIBILITY,
                ContractErrorCode.EXECUTION_FAILED,
                "Accessibility swipe failed"
            )
        }
    }

    suspend fun setNodeText(intent: ActionIntent.InputText, targetNode: UiNodeCompact?): ChannelOutcome {
        if (!backend.isReady()) {
            return ChannelOutcome.fail(
                ControlChannel.ACCESSIBILITY,
                ContractErrorCode.CHANNEL_UNAVAILABLE,
                "Accessibility backend is not ready"
            )
        }
        val ok = backend.setNodeText(
            nodeIndex = targetNode?.index ?: intent.nodeIndex,
            bounds = targetNode?.bounds,
            text = intent.text,
            clearBeforeInput = intent.clearBeforeInput,
            submitAfterInput = intent.submitAfterInput
        )
        return if (ok) {
            ChannelOutcome.ok(ControlChannel.ACCESSIBILITY)
        } else {
            ChannelOutcome.fail(
                ControlChannel.ACCESSIBILITY,
                ContractErrorCode.EXECUTION_FAILED,
                "Accessibility ACTION_SET_TEXT failed"
            )
        }
    }

    suspend fun pasteTextViaClipboard(
        intent: ActionIntent.InputText,
        targetNode: UiNodeCompact?
    ): ChannelOutcome {
        if (!backend.isReady()) {
            return ChannelOutcome.fail(
                ControlChannel.ACCESSIBILITY,
                ContractErrorCode.CHANNEL_UNAVAILABLE,
                "Accessibility backend is not ready"
            )
        }
        if (!backend.writeClipboard(intent.text)) {
            return ChannelOutcome.fail(
                ControlChannel.ACCESSIBILITY,
                ContractErrorCode.EXECUTION_FAILED,
                "Failed to write text into clipboard"
            )
        }
        val pasted = backend.performPasteOnNode(
            nodeIndex = targetNode?.index ?: intent.nodeIndex,
            bounds = targetNode?.bounds,
            clearBeforeInput = intent.clearBeforeInput,
            submitAfterInput = intent.submitAfterInput
        )
        return if (pasted) {
            ChannelOutcome.ok(ControlChannel.ACCESSIBILITY, "Input applied via clipboard paste fallback")
        } else {
            ChannelOutcome.fail(
                ControlChannel.ACCESSIBILITY,
                ContractErrorCode.EXECUTION_FAILED,
                "Accessibility clipboard paste failed"
            )
        }
    }

    suspend fun keyEvent(intent: ActionIntent.KeyEvent): ChannelOutcome {
        if (!backend.isReady()) {
            return ChannelOutcome.fail(
                ControlChannel.ACCESSIBILITY,
                ContractErrorCode.CHANNEL_UNAVAILABLE,
                "Accessibility backend is not ready"
            )
        }
        val globalAction = when (intent.keyCode) {
            KEYCODE_BACK -> AccessibilityGlobalAction.BACK
            KEYCODE_HOME -> AccessibilityGlobalAction.HOME
            KEYCODE_APP_SWITCH -> AccessibilityGlobalAction.RECENTS
            else -> null
        }
        val ok = if (globalAction != null) {
            backend.performGlobalAction(globalAction)
        } else {
            backend.pressKeyCode(intent.keyCode)
        }
        return if (ok) {
            ChannelOutcome.ok(ControlChannel.ACCESSIBILITY)
        } else {
            ChannelOutcome.fail(
                ControlChannel.ACCESSIBILITY,
                ContractErrorCode.EXECUTION_FAILED,
                "KeyEvent keyCode=${intent.keyCode} failed via Accessibility"
            )
        }
    }

    suspend fun launchApp(intent: ActionIntent.LaunchApp): ChannelOutcome {
        if (!backend.isReady()) {
            return ChannelOutcome.fail(
                ControlChannel.ACCESSIBILITY,
                ContractErrorCode.CHANNEL_UNAVAILABLE,
                "Accessibility backend is not ready"
            )
        }
        return if (backend.launchApp(intent.packageName)) {
            ChannelOutcome.ok(ControlChannel.ACCESSIBILITY)
        } else {
            ChannelOutcome.fail(
                ControlChannel.ACCESSIBILITY,
                ContractErrorCode.EXECUTION_FAILED,
                "Failed to launch package ${intent.packageName}"
            )
        }
    }

    suspend fun wait(intent: ActionIntent.Wait): ChannelOutcome {
        delayer.delayMs(intent.durationMs)
        return ChannelOutcome.ok(ControlChannel.ACCESSIBILITY)
    }

    suspend fun clipboardOp(intent: ActionIntent.ClipboardOp): ChannelOutcome {
        if (!backend.isReady()) {
            return ChannelOutcome.fail(
                ControlChannel.ACCESSIBILITY,
                ContractErrorCode.CHANNEL_UNAVAILABLE,
                "Accessibility backend is not ready"
            )
        }
        return when (intent.action) {
            ClipboardAction.READ -> {
                val content = backend.readClipboard()
                if (content != null) {
                    ChannelOutcome.ok(ControlChannel.ACCESSIBILITY, message = content)
                } else {
                    ChannelOutcome.fail(
                        ControlChannel.ACCESSIBILITY,
                        ContractErrorCode.EXECUTION_FAILED,
                        "Clipboard is empty or unreadable"
                    )
                }
            }
            ClipboardAction.WRITE -> {
                val ok = backend.writeClipboard(requireNotNull(intent.text))
                if (ok) {
                    ChannelOutcome.ok(ControlChannel.ACCESSIBILITY)
                } else {
                    ChannelOutcome.fail(
                        ControlChannel.ACCESSIBILITY,
                        ContractErrorCode.EXECUTION_FAILED,
                        "Clipboard write failed"
                    )
                }
            }
        }
    }

    suspend fun systemAction(intent: ActionIntent.SystemAction): ChannelOutcome {
        if (!backend.isReady()) {
            return ChannelOutcome.fail(
                ControlChannel.ACCESSIBILITY,
                ContractErrorCode.CHANNEL_UNAVAILABLE,
                "Accessibility backend is not ready"
            )
        }
        val ok = when (intent.action) {
            SystemActionType.EXPAND_NOTIFICATIONS ->
                backend.performGlobalAction(AccessibilityGlobalAction.NOTIFICATIONS)
            SystemActionType.RECENT_APPS ->
                backend.performGlobalAction(AccessibilityGlobalAction.RECENTS)
            SystemActionType.ACQUIRE_WAKELOCK ->
                backend.acquireWakeLock(config.wakeLockTimeoutMs)
            SystemActionType.RELEASE_WAKELOCK ->
                backend.releaseWakeLock()
        }
        return if (ok) {
            ChannelOutcome.ok(ControlChannel.ACCESSIBILITY)
        } else {
            ChannelOutcome.fail(
                ControlChannel.ACCESSIBILITY,
                ContractErrorCode.EXECUTION_FAILED,
                "SystemAction ${intent.action} failed"
            )
        }
    }

    companion object {
        const val KEYCODE_HOME: Int = 3
        const val KEYCODE_BACK: Int = 4
        const val KEYCODE_APP_SWITCH: Int = 187
    }
}
