package com.phoneuse.agent.engine.control

import com.phoneuse.agent.contract.ActionIntent
import com.phoneuse.agent.contract.ContractErrorCode
import com.phoneuse.agent.contract.ControlChannel

/**
 * 辅助中文输入法目标抽象，隔离 Android `InputMethodService` 与离线单元测试。
 */
interface ImeInputTarget {
    fun isImeActive(): Boolean
    fun commitText(text: String, clearBeforeInput: Boolean, submitAfterInput: Boolean): Boolean
}

/**
 * 辅助中文 IME 通道桥接器：
 * 仅通过同进程受控实例向当前激活的输入框提交 Unicode 文本。
 */
class ImeBridgeChannel(
    private val imeTarget: ImeInputTarget = InProcessImeRegistry
) {
    fun isAvailable(): Boolean = imeTarget.isImeActive()

    fun inputText(intent: ActionIntent.InputText): ChannelOutcome {
        if (!imeTarget.isImeActive()) {
            return ChannelOutcome.fail(
                ControlChannel.IME,
                ContractErrorCode.CHANNEL_UNAVAILABLE,
                "PhoneUseImeService is not active"
            )
        }
        val ok = imeTarget.commitText(
            text = intent.text,
            clearBeforeInput = intent.clearBeforeInput,
            submitAfterInput = intent.submitAfterInput
        )
        return if (ok) {
            ChannelOutcome.ok(ControlChannel.IME)
        } else {
            ChannelOutcome.fail(
                ControlChannel.IME,
                ContractErrorCode.EXECUTION_FAILED,
                "PhoneUseImeService failed to commit text"
            )
        }
    }
}
