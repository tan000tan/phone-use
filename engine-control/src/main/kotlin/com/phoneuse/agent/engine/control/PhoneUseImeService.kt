package com.phoneuse.agent.engine.control

import android.inputmethodservice.InputMethodService
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import java.lang.ref.WeakReference

/**
 * 同进程受控 IME 注册表，避免暴露无鉴权外部广播导致任意文本注入。
 */
object InProcessImeRegistry : ImeInputTarget {
    private val lock = Any()
    private var serviceRef: WeakReference<PhoneUseImeService>? = null

    internal fun attach(service: PhoneUseImeService) {
        synchronized(lock) {
            serviceRef = WeakReference(service)
        }
    }

    internal fun detach(service: PhoneUseImeService) {
        synchronized(lock) {
            if (serviceRef?.get() === service) {
                serviceRef = null
            }
        }
    }

    override fun isImeActive(): Boolean = synchronized(lock) {
        serviceRef?.get()?.hasActiveInputConnection() == true
    }

    override fun commitText(
        text: String,
        clearBeforeInput: Boolean,
        submitAfterInput: Boolean
    ): Boolean {
        val service = synchronized(lock) { serviceRef?.get() } ?: return false
        return service.commitUnicodeText(text, clearBeforeInput, submitAfterInput)
    }
}

/**
 * 干净自研的轻量辅助中文输入法服务：
 * 仅在需要中文/特殊字符输入且无障碍设值失败时作为第二级通道，通过 `InputConnection.commitText` 落字。
 */
class PhoneUseImeService : InputMethodService() {

    override fun onCreate() {
        super.onCreate()
        InProcessImeRegistry.attach(this)
    }

    override fun onBindInput() {
        super.onBindInput()
        InProcessImeRegistry.attach(this)
    }

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        InProcessImeRegistry.attach(this)
    }

    override fun onCreateInputView(): View {
        // 无障碍自动化场景下无需占据大面积软键盘视图，仅提供最小透明占位视图
        return View(this)
    }

    override fun onDestroy() {
        InProcessImeRegistry.detach(this)
        super.onDestroy()
    }

    internal fun hasActiveInputConnection(): Boolean = currentInputConnection != null

    internal fun commitUnicodeText(
        text: String,
        clearBeforeInput: Boolean,
        submitAfterInput: Boolean
    ): Boolean {
        val ic = currentInputConnection ?: return false
        ic.beginBatchEdit()
        return try {
            if (clearBeforeInput) {
                val selectedAll = ic.performContextMenuAction(android.R.id.selectAll)
                if (selectedAll) {
                    ic.commitText("", 1)
                } else {
                    ic.deleteSurroundingText(CLEAR_SURROUNDING_LIMIT, CLEAR_SURROUNDING_LIMIT)
                }
            }

            val committed = ic.commitText(text, 1)
            if (committed && submitAfterInput) {
                val action = (currentInputEditorInfo?.imeOptions ?: 0) and EditorInfo.IME_MASK_ACTION
                val hasEditorAction = action != EditorInfo.IME_ACTION_NONE &&
                    action != EditorInfo.IME_ACTION_UNSPECIFIED
                if (!hasEditorAction || !ic.performEditorAction(action)) {
                    ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
                    ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
                }
            }
            committed
        } finally {
            ic.endBatchEdit()
        }
    }

    companion object {
        private const val CLEAR_SURROUNDING_LIMIT = 10_000
    }
}
