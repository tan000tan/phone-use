package com.phoneuse.agent.engine.control

import com.phoneuse.agent.contract.ContractErrorCode
import com.phoneuse.agent.contract.ControlChannel
import kotlin.math.roundToInt

/**
 * Shizuku 运行时可用状态。
 */
enum class ShizukuAvailability {
    NOT_INSTALLED,
    NOT_RUNNING,
    PERMISSION_DENIED,
    READY
}

/**
 * Shizuku Shell 命令执行输出。
 */
data class ShizukuCommandResult(
    val exitCode: Int,
    val stdout: String = "",
    val stderr: String = ""
)

/**
 * Shizuku 外部能力隔离接口，避免在 M5 阶段强绑特定 AAR 版本并支持 100% 离线单测。
 */
interface ShizukuBridge {
    fun availability(): ShizukuAvailability
    suspend fun executeShell(command: List<String>): ShizukuCommandResult
}

/**
 * 默认降级桩：未接入真实 Shizuku 桥接时安全返回不可用状态，不抛异常。
 */
object NoOpShizukuBridge : ShizukuBridge {
    override fun availability(): ShizukuAvailability = ShizukuAvailability.NOT_INSTALLED

    override suspend fun executeShell(command: List<String>): ShizukuCommandResult =
        ShizukuCommandResult(exitCode = -1, stderr = "Shizuku bridge not configured")
}

/**
 * 可选 Shizuku 增强控制通道：
 * 未安装或未授权时优雅降级返回 [ContractErrorCode.CHANNEL_UNAVAILABLE]；
 * 已授权时提供高权限 `tap` / `swipe` / `keyevent` / `am start` 兜底，及无障碍服务自恢复能力。
 */
class ShizukuControlChannel(
    private val bridge: ShizukuBridge = NoOpShizukuBridge
) {
    fun isAvailable(): Boolean = bridge.availability() == ShizukuAvailability.READY

    suspend fun tap(xPx: Float, yPx: Float): ChannelOutcome =
        runShellAction(listOf("input", "tap", xPx.roundToInt().toString(), yPx.roundToInt().toString()))

    suspend fun longPress(xPx: Float, yPx: Float, durationMs: Long): ChannelOutcome {
        val x = xPx.roundToInt().toString()
        val y = yPx.roundToInt().toString()
        return runShellAction(listOf("input", "swipe", x, y, x, y, durationMs.coerceAtLeast(1L).toString()))
    }

    suspend fun swipe(
        startXPx: Float,
        startYPx: Float,
        endXPx: Float,
        endYPx: Float,
        durationMs: Long
    ): ChannelOutcome = runShellAction(
        listOf(
            "input",
            "swipe",
            startXPx.roundToInt().toString(),
            startYPx.roundToInt().toString(),
            endXPx.roundToInt().toString(),
            endYPx.roundToInt().toString(),
            durationMs.coerceAtLeast(1L).toString()
        )
    )

    suspend fun keyEvent(keyCode: Int): ChannelOutcome =
        runShellAction(listOf("input", "keyevent", keyCode.toString()))

    suspend fun launchApp(packageName: String): ChannelOutcome {
        if (!PACKAGE_NAME_REGEX.matches(packageName)) {
            return ChannelOutcome.fail(
                ControlChannel.SHIZUKU,
                ContractErrorCode.INVALID_ARGUMENTS,
                "Invalid packageName: $packageName"
            )
        }
        return runShellAction(
            listOf(
                "am",
                "start",
                "-a",
                "android.intent.action.MAIN",
                "-c",
                "android.intent.category.LAUNCHER",
                "-p",
                packageName
            )
        )
    }

    /**
     * 预留 M15 `WRITE_SECURE_SETTINGS` 无障碍服务自恢复能力：
     * 读取当前 `enabled_accessibility_services` 并幂等追加目标服务组件，随后开启总开关。
     */
    suspend fun restoreAccessibilityService(serviceComponent: String): ChannelOutcome {
        if (!SERVICE_COMPONENT_REGEX.matches(serviceComponent)) {
            return ChannelOutcome.fail(
                ControlChannel.SHIZUKU,
                ContractErrorCode.INVALID_ARGUMENTS,
                "Invalid serviceComponent: $serviceComponent"
            )
        }
        if (!isAvailable()) {
            return ChannelOutcome.fail(
                ControlChannel.SHIZUKU,
                ContractErrorCode.CHANNEL_UNAVAILABLE,
                "Shizuku unavailable: ${bridge.availability()}"
            )
        }
        val currentResult = bridge.executeShell(
            listOf("settings", "get", "secure", "enabled_accessibility_services")
        )
        if (currentResult.exitCode != 0) {
            return ChannelOutcome.fail(
                ControlChannel.SHIZUKU,
                ContractErrorCode.EXECUTION_FAILED,
                "Failed to query enabled_accessibility_services: ${currentResult.stderr}"
            )
        }

        val existing = currentResult.stdout
            .trim()
            .takeIf { it.isNotBlank() && it != "null" }
            ?.split(':')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            .orEmpty()

        val updatedValue = (existing + serviceComponent).distinct().joinToString(":")
        val putServices = bridge.executeShell(
            listOf("settings", "put", "secure", "enabled_accessibility_services", updatedValue)
        )
        if (putServices.exitCode != 0) {
            return ChannelOutcome.fail(
                ControlChannel.SHIZUKU,
                ContractErrorCode.EXECUTION_FAILED,
                "Failed to update enabled_accessibility_services: ${putServices.stderr}"
            )
        }
        val enableMaster = bridge.executeShell(
            listOf("settings", "put", "secure", "accessibility_enabled", "1")
        )
        return if (enableMaster.exitCode == 0) {
            ChannelOutcome.ok(ControlChannel.SHIZUKU, "Accessibility service restored")
        } else {
            ChannelOutcome.fail(
                ControlChannel.SHIZUKU,
                ContractErrorCode.EXECUTION_FAILED,
                "Failed to enable accessibility_enabled: ${enableMaster.stderr}"
            )
        }
    }

    private suspend fun runShellAction(command: List<String>): ChannelOutcome {
        val state = bridge.availability()
        if (state != ShizukuAvailability.READY) {
            return ChannelOutcome.fail(
                ControlChannel.SHIZUKU,
                ContractErrorCode.CHANNEL_UNAVAILABLE,
                "Shizuku unavailable: $state"
            )
        }
        val result = runCatching { bridge.executeShell(command) }.getOrElse { ex ->
            return ChannelOutcome.fail(
                ControlChannel.SHIZUKU,
                ContractErrorCode.EXECUTION_FAILED,
                "Shizuku command failed: ${ex.message}"
            )
        }
        return if (result.exitCode == 0) {
            ChannelOutcome.ok(ControlChannel.SHIZUKU)
        } else {
            ChannelOutcome.fail(
                ControlChannel.SHIZUKU,
                ContractErrorCode.EXECUTION_FAILED,
                result.stderr.ifBlank { "Shizuku command exited with ${result.exitCode}" }
            )
        }
    }

    companion object {
        private val PACKAGE_NAME_REGEX = Regex("^[a-zA-Z0-9_.]+$")
        private val SERVICE_COMPONENT_REGEX = Regex("^[a-zA-Z0-9_.]+/[a-zA-Z0-9_.$]+$")
    }
}
