package com.phoneuse.agent.engine.agent

import com.phoneuse.agent.contract.ActionIntent
import com.phoneuse.agent.contract.SwipeDirection

/**
 * 死循环检测分级响应信号。
 */
enum class LoopBreakerLevel {
    NONE,
    ESCALATE_VISION,
    INJECT_REFLECTION,
    TRIP_TAKEOVER,
    TRIP_ABORT
}

/**
 * 死循环检测结果信号。
 */
data class LoopBreakerSignal(
    val level: LoopBreakerLevel,
    val consecutiveSameHash: Int,
    val oscillationCycles: Int,
    val reflectionPrompt: String? = null,
    val reason: String? = null
)

/**
 * 维护 `(screenHash, actionSignature)` 滑动窗口的死循环哈希熔断器。
 */
class LoopBreaker(
    private val config: LoopBreakerConfig = LoopBreakerConfig(),
    initialRecords: List<LoopWindowRecord> = emptyList()
) {
    private val window = ArrayDeque<LoopWindowRecord>(config.windowSize)

    init {
        initialRecords.takeLast(config.windowSize).forEach { window.addLast(it) }
    }

    /**
     * 在决策前检查当前 [currentScreenHash] 是否处于界面停滞或 A↔B 往复震荡状态。
     */
    fun inspect(currentScreenHash: String): LoopBreakerSignal {
        val sameHashCount = countConsecutiveSameHash(currentScreenHash)
        val oscillationCycles = countOscillationCycles(currentScreenHash)

        // 熔断上限判定
        if (sameHashCount >= config.stagnationTripThreshold ||
            oscillationCycles >= config.oscillationTripCycles
        ) {
            val tripLevel = if (config.abortOnTrip) {
                LoopBreakerLevel.TRIP_ABORT
            } else {
                LoopBreakerLevel.TRIP_TAKEOVER
            }
            val reason = if (oscillationCycles >= config.oscillationTripCycles) {
                "检测到 A↔B 往复震荡循环（连续 $oscillationCycles 个周期），触发死循环熔断"
            } else {
                "界面停滞（连续 $sameHashCount 步 screenHash 未变化），触发死循环熔断"
            }
            return LoopBreakerSignal(
                level = tripLevel,
                consecutiveSameHash = sameHashCount,
                oscillationCycles = oscillationCycles,
                reason = reason
            )
        }

        // 二级阈值：注入结构化反思重规划提示词
        if (sameHashCount >= config.stagnationReflectThreshold ||
            oscillationCycles >= config.oscillationReflectCycles
        ) {
            val reflection = buildReflectionPrompt(sameHashCount, oscillationCycles, currentScreenHash)
            return LoopBreakerSignal(
                level = LoopBreakerLevel.INJECT_REFLECTION,
                consecutiveSameHash = sameHashCount,
                oscillationCycles = oscillationCycles,
                reflectionPrompt = reflection
            )
        }

        // 一级阈值：升级至 L3 VLM + SoM 视觉定位
        if (sameHashCount >= config.stagnationVisionThreshold) {
            return LoopBreakerSignal(
                level = LoopBreakerLevel.ESCALATE_VISION,
                consecutiveSameHash = sameHashCount,
                oscillationCycles = oscillationCycles
            )
        }

        return LoopBreakerSignal(
            level = LoopBreakerLevel.NONE,
            consecutiveSameHash = sameHashCount,
            oscillationCycles = oscillationCycles
        )
    }

    /**
     * 记录一次已执行动作的 `(screenHash, actionSignature)`。
     */
    fun record(screenHash: String, intent: ActionIntent) {
        recordRaw(screenHash, actionSignature(intent))
    }

    /**
     * 直接记录原始动作签名（用于检查点恢复或单元测试）。
     */
    fun recordRaw(screenHash: String, actionSignature: String) {
        if (window.size >= config.windowSize) {
            window.removeFirst()
        }
        window.addLast(LoopWindowRecord(screenHash = screenHash, actionSignature = actionSignature))
    }

    fun snapshotRecords(): List<LoopWindowRecord> = window.toList()

    fun reset() {
        window.clear()
    }

    /**
     * 生成稳定的动作签名，用于识别重复无效操作或 A↔B 往复动作。
     */
    fun actionSignature(intent: ActionIntent): String = when (intent) {
        is ActionIntent.Tap -> "Tap(n=${intent.nodeIndex},x=${intent.normalizedX},y=${intent.normalizedY})"
        is ActionIntent.LongPress -> "LongPress(n=${intent.nodeIndex},x=${intent.normalizedX},y=${intent.normalizedY})"
        is ActionIntent.Swipe -> {
            val dir: SwipeDirection? = intent.direction
            if (dir != null) {
                "Swipe(dir=${dir.name})"
            } else {
                "Swipe(${intent.startX},${intent.startY}->${intent.endX},${intent.endY})"
            }
        }
        is ActionIntent.InputText -> "InputText(n=${intent.nodeIndex},len=${intent.text.length})"
        is ActionIntent.KeyEvent -> "KeyEvent(${intent.keyCode})"
        is ActionIntent.LaunchApp -> "LaunchApp(${intent.packageName})"
        is ActionIntent.Wait -> "Wait(${intent.durationMs})"
        is ActionIntent.InvokeTool -> "InvokeTool(${intent.toolName},${intent.argumentsJson})"
        is ActionIntent.ClipboardOp -> "Clipboard(${intent.action.name})"
        is ActionIntent.SystemAction -> "System(${intent.action.name})"
        is ActionIntent.RequestVision -> "RequestVision"
        is ActionIntent.AskUserTakeover -> "AskUserTakeover"
        is ActionIntent.Finish -> "Finish"
        is ActionIntent.Abort -> "Abort"
    }

    private fun countConsecutiveSameHash(currentScreenHash: String): Int {
        var count = 0
        for (i in window.size - 1 downTo 0) {
            if (window[i].screenHash == currentScreenHash) {
                count++
            } else {
                break
            }
        }
        return count
    }

    private fun countOscillationCycles(currentScreenHash: String): Int {
        if (window.size < 4) return 0
        val tailB = window[window.size - 1]
        val tailA = window[window.size - 2]
        if (tailA.screenHash == tailB.screenHash) return 0
        if (currentScreenHash != tailA.screenHash) return 0

        var cycles = 0
        var idx = window.size - 2
        while (idx >= 0) {
            val a = window[idx]
            val b = window[idx + 1]
            if (a == tailA && b == tailB) {
                cycles++
                idx -= 2
            } else {
                break
            }
        }
        return cycles
    }

    private fun buildReflectionPrompt(
        sameHashCount: Int,
        oscillationCycles: Int,
        currentScreenHash: String
    ): String = buildString {
        appendLine("【反思重规划警告】")
        if (oscillationCycles >= config.oscillationReflectCycles) {
            appendLine("检测到连续 $oscillationCycles 个周期的 A↔B 往复无效切换（当前页面哈希 $currentScreenHash）。")
            appendLine("禁止再次重复刚才的往返动作，必须更换其他控件、尝试滚动、返回上一级或调用工具解决，若确认卡死请输出 ask_user_takeover。")
        } else {
            appendLine("当前界面已连续 $sameHashCount 步未发生变化（screenHash=$currentScreenHash）。")
            appendLine("之前的点击或操作未生效，请仔细检查目标位置、尝试其他候选控件/坐标/滑动或返回，禁止继续重复同一无效动作。")
        }
    }.trim()
}
