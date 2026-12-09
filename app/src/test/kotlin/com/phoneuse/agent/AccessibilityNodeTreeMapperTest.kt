package com.phoneuse.agent

import com.phoneuse.agent.contract.RectBounds
import com.phoneuse.agent.data.PhysicalStopGesture
import com.phoneuse.agent.engine.safety.EmergencyStopController
import com.phoneuse.agent.service.AccessibilityNodeSnapshotInput
import com.phoneuse.agent.service.AccessibilityNodeTreeMapper
import com.phoneuse.agent.service.PhysicalEmergencyKeyHandler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessibilityNodeTreeMapperTest {

    @Test
    fun `maps nested accessibility tree preserving bounds password flag and secure window metadata`() {
        val rootInput = AccessibilityNodeSnapshotInput(
            className = "android.widget.FrameLayout",
            bounds = RectBounds(0, 0, 1080, 2400),
            visibleToUser = true,
            enabled = true,
            children = listOf(
                AccessibilityNodeSnapshotInput(
                    text = "登录密码",
                    hint = "请输入密码",
                    resourceId = "com.demo:id/et_pwd",
                    className = "android.widget.EditText",
                    bounds = RectBounds(80, 500, 1000, 620),
                    visibleToUser = true,
                    clickable = true,
                    editable = true,
                    isPassword = true
                ),
                AccessibilityNodeSnapshotInput(
                    contentDesc = "隐藏节点",
                    className = "android.view.View",
                    bounds = RectBounds(0, 0, 0, 0),
                    visibleToUser = false
                )
            )
        )

        val snapshot = AccessibilityNodeTreeMapper.buildRawWindowSnapshot(
            packageName = "com.demo.app",
            activityName = "LoginActivity",
            isSecureFlag = true,
            screenWidth = 1080,
            screenHeight = 2400,
            rootInput = rootInput
        )

        assertEquals("com.demo.app", snapshot.packageName)
        assertEquals("LoginActivity", snapshot.activityName)
        assertTrue(snapshot.isSecureFlag)
        assertNotNull(snapshot.rootNode)
        assertEquals(2, snapshot.rootNode!!.children.size)
        val pwdNode = snapshot.rootNode!!.children[0]
        assertTrue(pwdNode.isPassword)
        assertTrue(pwdNode.editable)
        assertEquals("com.demo:id/et_pwd", pwdNode.resourceId)
        assertFalse(snapshot.rootNode!!.children[1].visibleToUser)
    }

    @Test
    fun `physical emergency key handler ignores non-running state disabled mode and single press`() {
        var now = 1_000L
        val controller = EmergencyStopController(clock = { now })
        val handler = PhysicalEmergencyKeyHandler(controller, clockMs = { now })

        // 非运行期透传
        assertFalse(
            handler.handleKeyEvent(
                keyCode = PhysicalEmergencyKeyHandler.KEYCODE_VOLUME_DOWN,
                isActionDown = true,
                isTaskRunning = false,
                gesture = PhysicalStopGesture.VOLUME_DOWN_DOUBLE_PRESS
            )
        )
        assertFalse(controller.isEmergencyStopped())

        // DISABLED 透传
        assertFalse(
            handler.handleKeyEvent(
                keyCode = PhysicalEmergencyKeyHandler.KEYCODE_VOLUME_DOWN,
                isActionDown = true,
                isTaskRunning = true,
                gesture = PhysicalStopGesture.DISABLED
            )
        )

        // 运行期第一次按下透传，500ms 内第二次按下触发急停并返回 true
        assertFalse(
            handler.handleKeyEvent(
                keyCode = PhysicalEmergencyKeyHandler.KEYCODE_VOLUME_DOWN,
                isActionDown = true,
                isTaskRunning = true,
                gesture = PhysicalStopGesture.VOLUME_DOWN_DOUBLE_PRESS
            )
        )
        assertFalse(controller.isEmergencyStopped())

        now += 250L
        assertTrue(
            handler.handleKeyEvent(
                keyCode = PhysicalEmergencyKeyHandler.KEYCODE_VOLUME_DOWN,
                isActionDown = true,
                isTaskRunning = true,
                gesture = PhysicalStopGesture.VOLUME_DOWN_DOUBLE_PRESS
            )
        )
        assertTrue(controller.isEmergencyStopped())
    }

    @Test
    fun `physical emergency key handler supports volume up double press customization`() {
        var now = 5_000L
        val controller = EmergencyStopController(clock = { now })
        val handler = PhysicalEmergencyKeyHandler(controller, clockMs = { now })

        // 音量下键在 VOLUME_UP_DOUBLE_PRESS 配置下不触发
        assertFalse(
            handler.handleKeyEvent(
                keyCode = PhysicalEmergencyKeyHandler.KEYCODE_VOLUME_DOWN,
                isActionDown = true,
                isTaskRunning = true,
                gesture = PhysicalStopGesture.VOLUME_UP_DOUBLE_PRESS
            )
        )

        assertFalse(
            handler.handleKeyEvent(
                keyCode = PhysicalEmergencyKeyHandler.KEYCODE_VOLUME_UP,
                isActionDown = true,
                isTaskRunning = true,
                gesture = PhysicalStopGesture.VOLUME_UP_DOUBLE_PRESS
            )
        )
        now += 300L
        assertTrue(
            handler.handleKeyEvent(
                keyCode = PhysicalEmergencyKeyHandler.KEYCODE_VOLUME_UP,
                isActionDown = true,
                isTaskRunning = true,
                gesture = PhysicalStopGesture.VOLUME_UP_DOUBLE_PRESS
            )
        )
        assertTrue(controller.isEmergencyStopped())
    }
}
