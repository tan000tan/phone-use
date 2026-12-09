package com.phoneuse.agent.contract

/**
 * 设备操控通道枚举。
 */
enum class ControlChannel {
    ACCESSIBILITY,
    SHIZUKU,
    IME,
    CDP,
    TOOL
}

/**
 * 滑动方向枚举。
 */
enum class SwipeDirection {
    UP, DOWN, LEFT, RIGHT
}

/**
 * 剪贴板操作类型。
 */
enum class ClipboardAction {
    READ, WRITE
}

/**
 * 系统快捷动作类型。
 */
enum class SystemActionType {
    EXPAND_NOTIFICATIONS,
    RECENT_APPS,
    ACQUIRE_WAKELOCK,
    RELEASE_WAKELOCK
}

/**
 * 标准化跨模块错误码，可与 [ActionResult.errorCode] 配合使用。
 */
enum class ContractErrorCode(val code: String) {
    EMERGENCY_STOPPED("EMERGENCY_STOPPED"),
    INVALID_PERMIT_TOKEN("INVALID_PERMIT_TOKEN"),
    SCREEN_DRIFT("SCREEN_DRIFT"),
    SECURE_FLAG_BLOCKED("SECURE_FLAG_BLOCKED"),
    FORBIDDEN_CATEGORY("FORBIDDEN_CATEGORY"),
    STEP_LIMIT_EXCEEDED("STEP_LIMIT_EXCEEDED"),
    APPROVAL_REQUIRED("APPROVAL_REQUIRED"),
    APPROVAL_DENIED("APPROVAL_DENIED"),
    APPROVAL_TIMEOUT("APPROVAL_TIMEOUT"),
    TIMEOUT("TIMEOUT"),
    CHANNEL_UNAVAILABLE("CHANNEL_UNAVAILABLE"),
    NODE_NOT_FOUND("NODE_NOT_FOUND"),
    TOOL_NOT_FOUND("TOOL_NOT_FOUND"),
    INVALID_ARGUMENTS("INVALID_ARGUMENTS"),
    EXECUTION_FAILED("EXECUTION_FAILED")
}

private fun requireNormalizedCoord(value: Float, name: String) {
    require(value.isFinite() && value in 0.0f..1.0f) {
        "$name must be finite and within [0.0, 1.0], got $value"
    }
}

private fun validatePointTarget(
    actionName: String,
    nodeIndex: Int?,
    normalizedX: Float?,
    normalizedY: Float?
) {
    nodeIndex?.let {
        require(it >= 0) { "$actionName.nodeIndex must be >= 0, got $it" }
    }
    require((normalizedX == null) == (normalizedY == null)) {
        "$actionName.normalizedX and normalizedY must both be provided or both null"
    }
    if (normalizedX != null && normalizedY != null) {
        requireNormalizedCoord(normalizedX, "$actionName.normalizedX")
        requireNormalizedCoord(normalizedY, "$actionName.normalizedY")
    }
    require(nodeIndex != null || (normalizedX != null && normalizedY != null)) {
        "$actionName must specify either nodeIndex or normalized (X, Y) coordinates"
    }
}

/**
 * Agent 输出的密封动作意图原语契约。
 */
sealed interface ActionIntent {
    data class Tap(
        val nodeIndex: Int? = null,
        val normalizedX: Float? = null,
        val normalizedY: Float? = null,
        val reason: String
    ) : ActionIntent {
        init {
            validatePointTarget("Tap", nodeIndex, normalizedX, normalizedY)
            require(reason.isNotBlank()) { "Tap.reason must not be blank" }
        }
    }

    data class LongPress(
        val nodeIndex: Int? = null,
        val normalizedX: Float? = null,
        val normalizedY: Float? = null,
        val durationMs: Long = 600L,
        val reason: String
    ) : ActionIntent {
        init {
            validatePointTarget("LongPress", nodeIndex, normalizedX, normalizedY)
            require(durationMs > 0L) { "LongPress.durationMs must be positive, got $durationMs" }
            require(reason.isNotBlank()) { "LongPress.reason must not be blank" }
        }
    }

    data class Swipe(
        val direction: SwipeDirection? = null,
        val startX: Float? = null,
        val startY: Float? = null,
        val endX: Float? = null,
        val endY: Float? = null,
        val durationMs: Long = 350L,
        val reason: String
    ) : ActionIntent {
        init {
            val coords = listOf(startX, startY, endX, endY)
            val hasAnyCoord = coords.any { it != null }
            val hasAllCoords = coords.all { it != null }
            require(!hasAnyCoord || hasAllCoords) {
                "Swipe coordinates must provide all 4 values (startX, startY, endX, endY) or none"
            }
            if (hasAllCoords) {
                requireNormalizedCoord(startX!!, "Swipe.startX")
                requireNormalizedCoord(startY!!, "Swipe.startY")
                requireNormalizedCoord(endX!!, "Swipe.endX")
                requireNormalizedCoord(endY!!, "Swipe.endY")
            }
            require(direction != null || hasAllCoords) {
                "Swipe must specify direction or full normalized coordinates"
            }
            require(durationMs > 0L) { "Swipe.durationMs must be positive, got $durationMs" }
            require(reason.isNotBlank()) { "Swipe.reason must not be blank" }
        }
    }

    data class InputText(
        val nodeIndex: Int? = null,
        val text: String,
        val clearBeforeInput: Boolean = false,
        val submitAfterInput: Boolean = false,
        val reason: String
    ) : ActionIntent {
        init {
            nodeIndex?.let { require(it >= 0) { "InputText.nodeIndex must be >= 0, got $it" } }
            require(reason.isNotBlank()) { "InputText.reason must not be blank" }
        }
    }

    data class KeyEvent(
        val keyCode: Int,
        val reason: String
    ) : ActionIntent {
        init {
            require(keyCode >= 0) { "KeyEvent.keyCode must be >= 0, got $keyCode" }
            require(reason.isNotBlank()) { "KeyEvent.reason must not be blank" }
        }
    }

    data class LaunchApp(
        val packageName: String,
        val reason: String
    ) : ActionIntent {
        init {
            require(packageName.isNotBlank()) { "LaunchApp.packageName must not be blank" }
            require(reason.isNotBlank()) { "LaunchApp.reason must not be blank" }
        }
    }

    data class Wait(
        val durationMs: Long,
        val reason: String
    ) : ActionIntent {
        init {
            require(durationMs > 0L) { "Wait.durationMs must be positive, got $durationMs" }
            require(reason.isNotBlank()) { "Wait.reason must not be blank" }
        }
    }

    data class InvokeTool(
        val toolName: String,
        val argumentsJson: String,
        val reason: String
    ) : ActionIntent {
        init {
            require(toolName.isNotBlank()) { "InvokeTool.toolName must not be blank" }
            require(argumentsJson.isNotBlank()) { "InvokeTool.argumentsJson must not be blank" }
            require(reason.isNotBlank()) { "InvokeTool.reason must not be blank" }
        }
    }

    data class ClipboardOp(
        val action: ClipboardAction,
        val text: String? = null,
        val reason: String
    ) : ActionIntent {
        init {
            when (action) {
                ClipboardAction.READ -> require(text == null) {
                    "ClipboardOp.text must be null when action is READ"
                }
                ClipboardAction.WRITE -> require(text != null) {
                    "ClipboardOp.text must not be null when action is WRITE"
                }
            }
            require(reason.isNotBlank()) { "ClipboardOp.reason must not be blank" }
        }
    }

    data class SystemAction(
        val action: SystemActionType,
        val reason: String
    ) : ActionIntent {
        init {
            require(reason.isNotBlank()) { "SystemAction.reason must not be blank" }
        }
    }

    data class RequestVision(
        val reason: String
    ) : ActionIntent {
        init {
            require(reason.isNotBlank()) { "RequestVision.reason must not be blank" }
        }
    }

    data class AskUserTakeover(
        val prompt: String,
        val reason: String
    ) : ActionIntent {
        init {
            require(prompt.isNotBlank()) { "AskUserTakeover.prompt must not be blank" }
            require(reason.isNotBlank()) { "AskUserTakeover.reason must not be blank" }
        }
    }

    data class Finish(
        val summary: String
    ) : ActionIntent {
        init {
            require(summary.isNotBlank()) { "Finish.summary must not be blank" }
        }
    }

    data class Abort(
        val reason: String
    ) : ActionIntent {
        init {
            require(reason.isNotBlank()) { "Abort.reason must not be blank" }
        }
    }
}

/**
 * 动作或工具执行结果契约。
 */
data class ActionResult(
    val success: Boolean,
    val channelUsed: ControlChannel,
    val errorCode: String? = null,
    val message: String? = null,
    val durationMs: Long
) {
    init {
        errorCode?.let { require(it.isNotBlank()) { "ActionResult.errorCode must not be blank when present" } }
        message?.let { require(it.isNotBlank()) { "ActionResult.message must not be blank when present" } }
        require(durationMs >= 0L) { "ActionResult.durationMs must be >= 0, got $durationMs" }
    }
}
