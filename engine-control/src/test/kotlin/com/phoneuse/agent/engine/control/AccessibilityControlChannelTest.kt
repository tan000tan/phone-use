package com.phoneuse.agent.engine.control

import com.phoneuse.agent.contract.ActionIntent
import com.phoneuse.agent.contract.ClipboardAction
import com.phoneuse.agent.contract.ContractErrorCode
import com.phoneuse.agent.contract.RectBounds
import com.phoneuse.agent.contract.SwipeDirection
import com.phoneuse.agent.contract.SystemActionType
import com.phoneuse.agent.contract.UiNodeCompact
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessibilityControlChannelTest {

    @Test
    fun tapAndLongPressResolveNodeCenterFallbackAndClipSafeMargins() = runTest {
        val backend = FakeAccessibilityBackend(clickNodeResult = false)
        val channel = AccessibilityControlChannel(backend = backend)
        val context = sampleSnapshotContext(
            nodes = listOf(
                UiNodeCompact(
                    index = 0,
                    text = "顶部边缘按钮",
                    bounds = RectBounds(0, 0, 20, 40),
                    clickable = true
                )
            ),
            geometry = ScreenGeometry(1000, 2000)
        )

        // 1. nodeIndex 命中但坐标靠近左上角，按安全边距 (0.02..0.98, 0.04..0.95) 裁剪
        val tapEdge = channel.tap(
            ActionIntent.Tap(nodeIndex = 0, reason = "点击边缘"),
            context
        )
        assertTrue(tapEdge.success)
        val edgePoint = backend.lastTapPoint!!
        assertEquals(20f, edgePoint.first, 0.01f)
        assertEquals(80f, edgePoint.second, 0.01f)

        // 2. nodeIndex 未命中但提供归一化坐标时回退至归一化坐标（同时裁剪底部手势区）
        val fallbackTap = channel.tap(
            ActionIntent.Tap(nodeIndex = 99, normalizedX = 0.5f, normalizedY = 0.99f, reason = "坐标回退"),
            context
        )
        assertTrue(fallbackTap.success)
        val fallbackPoint = backend.lastTapPoint!!
        assertEquals(500f, fallbackPoint.first, 0.01f)
        assertEquals(1900f, fallbackPoint.second, 0.01f)

        // 3. 仅传 nodeIndex 且未命中返回 NODE_NOT_FOUND
        val missingNode = channel.longPress(
            ActionIntent.LongPress(nodeIndex = 88, durationMs = 700L, reason = "长按缺失节点"),
            context
        )
        assertFalse(missingNode.success)
        assertEquals(ContractErrorCode.NODE_NOT_FOUND, missingNode.errorCode)
    }

    @Test
    fun swipeSupportsDirectionalMarginsAndCustomCoordinates() = runTest {
        val backend = FakeAccessibilityBackend()
        val channel = AccessibilityControlChannel(backend = backend)
        val context = sampleSnapshotContext(geometry = ScreenGeometry(1000, 2000))

        val upResult = channel.swipe(
            ActionIntent.Swipe(direction = SwipeDirection.UP, durationMs = 300L, reason = "上滑"),
            context
        )
        assertTrue(upResult.success)
        assertEquals(listOf(500f, 1560f, 500f, 440f), backend.lastSwipe)

        val customResult = channel.swipe(
            ActionIntent.Swipe(startX = 0.0f, startY = 0.99f, endX = 1.0f, endY = 0.01f, reason = "自定义"),
            context
        )
        assertTrue(customResult.success)
        assertEquals(listOf(20f, 1900f, 980f, 80f), backend.lastSwipe)
    }

    @Test
    fun keyEventLaunchWaitClipboardAndSystemWakeLockBehaveCorrectly() = runTest {
        val backend = FakeAccessibilityBackend()
        var delayedMs = 0L
        val channel = AccessibilityControlChannel(
            backend = backend,
            delayer = { ms -> delayedMs += ms }
        )

        // KeyEvent: 映射 Back -> GLOBAL_ACTION_BACK
        val backRes = channel.keyEvent(ActionIntent.KeyEvent(keyCode = 4, reason = "返回"))
        assertTrue(backRes.success)
        assertTrue(backend.calls.contains("performGlobalAction(BACK)"))

        // LaunchApp
        val launchRes = channel.launchApp(ActionIntent.LaunchApp(packageName = "com.example.target", reason = "启动应用"))
        assertTrue(launchRes.success)
        assertTrue(backend.calls.contains("launchApp(com.example.target)"))

        // Wait
        val waitRes = channel.wait(ActionIntent.Wait(durationMs = 450L, reason = "等待动画"))
        assertTrue(waitRes.success)
        assertEquals(450L, delayedMs)

        // Clipboard WRITE / READ
        val writeClip = channel.clipboardOp(ActionIntent.ClipboardOp(ClipboardAction.WRITE, "你好世界", "写入剪贴板"))
        assertTrue(writeClip.success)
        val readClip = channel.clipboardOp(ActionIntent.ClipboardOp(ClipboardAction.READ, reason = "读取剪贴板"))
        assertTrue(readClip.success)
        assertEquals("你好世界", readClip.message)

        // SystemAction: 通知栏 / 最近任务 / WakeLock 超时防泄漏与幂等释放
        assertTrue(channel.systemAction(ActionIntent.SystemAction(SystemActionType.EXPAND_NOTIFICATIONS, "下拉通知")).success)
        assertTrue(channel.systemAction(ActionIntent.SystemAction(SystemActionType.RECENT_APPS, "最近任务")).success)

        val acquireRes = channel.systemAction(ActionIntent.SystemAction(SystemActionType.ACQUIRE_WAKELOCK, "防熄屏"))
        assertTrue(acquireRes.success)
        assertNotNull(backend.lastWakeLockTimeoutMs)
        assertEquals(ControlPolicyConfig.DEFAULT_WAKELOCK_TIMEOUT_MS, backend.lastWakeLockTimeoutMs)
        assertTrue(backend.wakeLockHeld)

        assertTrue(channel.systemAction(ActionIntent.SystemAction(SystemActionType.RELEASE_WAKELOCK, "释放锁1")).success)
        assertFalse(backend.wakeLockHeld)
        // 幂等二次释放仍成功
        assertTrue(channel.systemAction(ActionIntent.SystemAction(SystemActionType.RELEASE_WAKELOCK, "释放锁2")).success)
    }
}
