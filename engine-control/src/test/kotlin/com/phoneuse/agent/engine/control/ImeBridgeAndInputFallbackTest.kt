package com.phoneuse.agent.engine.control

import com.phoneuse.agent.contract.ActionIntent
import com.phoneuse.agent.contract.ContractErrorCode
import com.phoneuse.agent.contract.ControlChannel
import com.phoneuse.agent.contract.RectBounds
import com.phoneuse.agent.contract.UiNodeCompact
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImeBridgeAndInputFallbackTest {

    @Test
    fun inputTextFallsBackFromAccessibilityToImeUnicodeAndClipboard() = runTest {
        // 1. 第一级成功：无障碍 ACTION_SET_TEXT
        val backendTier1 = FakeAccessibilityBackend(setNodeTextResult = true)
        val imeTier1 = FakeImeTarget(active = true)
        val routerTier1 = ControlChannelRouter(
            accessibilityChannel = AccessibilityControlChannel(backendTier1),
            imeBridgeChannel = ImeBridgeChannel(imeTier1),
            shizukuChannel = ShizukuControlChannel(NoOpShizukuBridge)
        )
        val res1 = routerTier1.execute(
            ActionIntent.InputText(nodeIndex = 0, text = "中文测试", reason = "输入标题"),
            sampleSnapshotContext()
        )
        assertTrue(res1.success)
        assertEquals(ControlChannel.ACCESSIBILITY, res1.channel)
        assertTrue(imeTier1.committedCalls.isEmpty())

        // 2. 第一级失败 -> 第二级辅助 IME commitText 接管中文 Unicode
        val backendTier2 = FakeAccessibilityBackend(setNodeTextResult = false)
        val imeTier2 = FakeImeTarget(active = true, commitResult = true)
        val routerTier2 = ControlChannelRouter(
            accessibilityChannel = AccessibilityControlChannel(backendTier2),
            imeBridgeChannel = ImeBridgeChannel(imeTier2),
            shizukuChannel = ShizukuControlChannel(NoOpShizukuBridge)
        )
        val res2 = routerTier2.execute(
            ActionIntent.InputText(nodeIndex = 0, text = "你好，PhoneUse！🚀", clearBeforeInput = true, submitAfterInput = true, reason = "中文输入"),
            sampleSnapshotContext()
        )
        assertTrue(res2.success)
        assertEquals(ControlChannel.IME, res2.channel)
        assertEquals(listOf(Triple("你好，PhoneUse！🚀", true, true)), imeTier2.committedCalls)

        // 3. 前两级均不可用 -> 第三级剪贴板粘贴兜底
        val backendTier3 = FakeAccessibilityBackend(setNodeTextResult = false, pasteResult = true)
        val imeTier3 = FakeImeTarget(active = false)
        val routerTier3 = ControlChannelRouter(
            accessibilityChannel = AccessibilityControlChannel(backendTier3),
            imeBridgeChannel = ImeBridgeChannel(imeTier3),
            shizukuChannel = ShizukuControlChannel(NoOpShizukuBridge)
        )
        val res3 = routerTier3.execute(
            ActionIntent.InputText(nodeIndex = 0, text = "剪贴板中文输入", reason = "兜底输入"),
            sampleSnapshotContext()
        )
        assertTrue(res3.success)
        assertEquals(ControlChannel.ACCESSIBILITY, res3.channel)
        assertEquals("剪贴板中文输入", backendTier3.clipboardContent)
        assertTrue(backendTier3.calls.any { it.startsWith("performPasteOnNode") })
    }

    @Test
    fun sensitiveFieldBlocksClipboardFallbackAndAllUnavailableReturnsChannelUnavailable() = runTest {
        val backend = FakeAccessibilityBackend(
            setNodeTextResult = false,
            pasteResult = true,
            clipboardContent = "original"
        )
        val ime = FakeImeTarget(active = false)
        val router = ControlChannelRouter(
            accessibilityChannel = AccessibilityControlChannel(backend),
            imeBridgeChannel = ImeBridgeChannel(ime),
            shizukuChannel = ShizukuControlChannel(NoOpShizukuBridge)
        )
        val sensitiveContext = sampleSnapshotContext(
            nodes = listOf(
                UiNodeCompact(
                    index = 1,
                    text = "***",
                    bounds = RectBounds(100, 200, 900, 320),
                    editable = true,
                    isSensitiveField = true
                )
            )
        )

        val result = router.execute(
            ActionIntent.InputText(nodeIndex = 1, text = "secret-password", reason = "输入密码"),
            sensitiveContext
        )

        assertFalse(result.success)
        assertEquals(ContractErrorCode.CHANNEL_UNAVAILABLE, result.errorCode)
        // 严禁把敏感字段明文写入剪贴板
        assertEquals("original", backend.clipboardContent)
        assertFalse(backend.calls.any { it.startsWith("writeClipboard") })
        assertFalse(backend.calls.any { it.startsWith("performPasteOnNode") })
    }
}
