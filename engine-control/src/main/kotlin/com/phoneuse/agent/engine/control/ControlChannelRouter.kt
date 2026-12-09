package com.phoneuse.agent.engine.control

import com.phoneuse.agent.contract.ActionIntent
import com.phoneuse.agent.contract.ActionResult
import com.phoneuse.agent.contract.ContractErrorCode
import com.phoneuse.agent.contract.ControlChannel
import com.phoneuse.agent.contract.UiNodeCompact

/**
 * 双通道操控路由器：
 * 统一调度无障碍主通道、辅助中文 IME 与 Shizuku 可选增强通道，执行三级输入回退与降级。
 */
class ControlChannelRouter(
    private val accessibilityChannel: AccessibilityControlChannel,
    private val imeBridgeChannel: ImeBridgeChannel,
    private val shizukuChannel: ShizukuControlChannel,
    private val config: ControlPolicyConfig = ControlPolicyConfig(),
    private val resolver: CoordinateResolver = CoordinateResolver(config)
) {
    suspend fun execute(
        intent: ActionIntent,
        context: ControlSnapshotContext?
    ): ChannelOutcome = when (intent) {
        is ActionIntent.Tap -> executeTap(intent, context)
        is ActionIntent.LongPress -> executeLongPress(intent, context)
        is ActionIntent.Swipe -> executeSwipe(intent, context)
        is ActionIntent.InputText -> executeInputText(intent, context)
        is ActionIntent.KeyEvent -> executeKeyEvent(intent)
        is ActionIntent.LaunchApp -> executeLaunchApp(intent)
        is ActionIntent.Wait -> accessibilityChannel.wait(intent)
        is ActionIntent.ClipboardOp -> accessibilityChannel.clipboardOp(intent)
        is ActionIntent.SystemAction -> accessibilityChannel.systemAction(intent)
        is ActionIntent.InvokeTool,
        is ActionIntent.RequestVision,
        is ActionIntent.AskUserTakeover,
        is ActionIntent.Finish,
        is ActionIntent.Abort -> ChannelOutcome.fail(
            ControlChannel.ACCESSIBILITY,
            ContractErrorCode.INVALID_ARGUMENTS,
            "Unsupported non-control intent: ${intent::class.simpleName}"
        )
    }

    private suspend fun executeTap(
        intent: ActionIntent.Tap,
        context: ControlSnapshotContext?
    ): ChannelOutcome {
        val primary = accessibilityChannel.tap(intent, context)
        if (primary.success || primary.errorCode == ContractErrorCode.NODE_NOT_FOUND) {
            return primary
        }
        val resolution = resolver.resolvePoint(intent.nodeIndex, intent.normalizedX, intent.normalizedY, context)
        if (resolution is PointResolution.NodeNotFound) {
            return primary
        }
        val point = (resolution as PointResolution.Success).point
        if (shizukuChannel.isAvailable()) {
            val fallback = shizukuChannel.tap(point.xPx, point.yPx)
            if (fallback.success) return fallback
        }
        return primary
    }

    private suspend fun executeLongPress(
        intent: ActionIntent.LongPress,
        context: ControlSnapshotContext?
    ): ChannelOutcome {
        val primary = accessibilityChannel.longPress(intent, context)
        if (primary.success || primary.errorCode == ContractErrorCode.NODE_NOT_FOUND) {
            return primary
        }
        val resolution = resolver.resolvePoint(intent.nodeIndex, intent.normalizedX, intent.normalizedY, context)
        if (resolution is PointResolution.NodeNotFound) {
            return primary
        }
        val point = (resolution as PointResolution.Success).point
        if (shizukuChannel.isAvailable()) {
            val fallback = shizukuChannel.longPress(point.xPx, point.yPx, intent.durationMs)
            if (fallback.success) return fallback
        }
        return primary
    }

    private suspend fun executeSwipe(
        intent: ActionIntent.Swipe,
        context: ControlSnapshotContext?
    ): ChannelOutcome {
        val primary = accessibilityChannel.swipe(intent, context)
        if (primary.success) return primary

        if (shizukuChannel.isAvailable()) {
            val geometry = context?.geometry ?: config.defaultGeometry
            val resolved = resolver.resolveSwipe(intent, geometry)
            val fallback = shizukuChannel.swipe(
                resolved.startXPx,
                resolved.startYPx,
                resolved.endXPx,
                resolved.endYPx,
                intent.durationMs
            )
            if (fallback.success) return fallback
        }
        return primary
    }

    private suspend fun executeInputText(
        intent: ActionIntent.InputText,
        context: ControlSnapshotContext?
    ): ChannelOutcome {
        var targetNode: UiNodeCompact? = null
        if (intent.nodeIndex != null) {
            targetNode = context?.snapshot?.interactiveNodes?.firstOrNull { it.index == intent.nodeIndex }
            if (targetNode == null) {
                return ChannelOutcome.fail(
                    ControlChannel.ACCESSIBILITY,
                    ContractErrorCode.NODE_NOT_FOUND,
                    "InputText target nodeIndex=${intent.nodeIndex} not found"
                )
            }
        }

        // 第 1 级：无障碍 ACTION_SET_TEXT
        val tier1 = accessibilityChannel.setNodeText(intent, targetNode)
        if (tier1.success) return tier1

        // 第 2 级：自研辅助中文 IME commitText
        val tier2 = imeBridgeChannel.inputText(intent)
        if (tier2.success) return tier2

        // 第 3 级：剪贴板粘贴兜底（敏感输入框强制跳过）
        val isSensitive = targetNode?.isSensitiveField == true
        if (config.enableClipboardFallback && !isSensitive) {
            val tier3 = accessibilityChannel.pasteTextViaClipboard(intent, targetNode)
            if (tier3.success) return tier3
        }

        return ChannelOutcome.fail(
            ControlChannel.ACCESSIBILITY,
            ContractErrorCode.CHANNEL_UNAVAILABLE,
            "All input channels failed or unavailable (sensitiveField=$isSensitive)"
        )
    }

    private suspend fun executeKeyEvent(intent: ActionIntent.KeyEvent): ChannelOutcome {
        val primary = accessibilityChannel.keyEvent(intent)
        if (primary.success) return primary

        if (shizukuChannel.isAvailable()) {
            val fallback = shizukuChannel.keyEvent(intent.keyCode)
            if (fallback.success) return fallback
        }
        return primary
    }

    private suspend fun executeLaunchApp(intent: ActionIntent.LaunchApp): ChannelOutcome {
        val primary = accessibilityChannel.launchApp(intent)
        if (primary.success) return primary

        if (shizukuChannel.isAvailable()) {
            val fallback = shizukuChannel.launchApp(intent.packageName)
            if (fallback.success) return fallback
        }
        return primary
    }
}

internal fun ChannelOutcome.toActionResult(durationMs: Long): ActionResult = ActionResult(
    success = success,
    channelUsed = channel,
    errorCode = errorCode?.code,
    message = message,
    durationMs = durationMs.coerceAtLeast(0L)
)
