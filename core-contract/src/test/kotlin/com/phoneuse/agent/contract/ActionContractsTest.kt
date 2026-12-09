package com.phoneuse.agent.contract

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionContractsTest {

    @Test
    fun allActionIntentVariantsConstructOnValidInputs() {
        val intents: List<ActionIntent> = listOf(
            ActionIntent.Tap(nodeIndex = 0, reason = "click login"),
            ActionIntent.Tap(normalizedX = 0.0f, normalizedY = 1.0f, reason = "tap corner"),
            ActionIntent.LongPress(nodeIndex = 1, durationMs = 800L, reason = "open menu"),
            ActionIntent.LongPress(normalizedX = 0.5f, normalizedY = 0.5f, reason = "center press"),
            ActionIntent.Swipe(direction = SwipeDirection.UP, reason = "scroll feed"),
            ActionIntent.Swipe(
                startX = 0.2f,
                startY = 0.8f,
                endX = 0.2f,
                endY = 0.1f,
                durationMs = 450L,
                reason = "custom swipe"
            ),
            ActionIntent.InputText(
                nodeIndex = 2,
                text = "你好世界",
                clearBeforeInput = true,
                submitAfterInput = true,
                reason = "search keyword"
            ),
            ActionIntent.InputText(text = "", clearBeforeInput = true, reason = "clear focused input"),
            ActionIntent.KeyEvent(keyCode = 4, reason = "press back"),
            ActionIntent.LaunchApp(packageName = "com.chaoxing.mobile", reason = "open xuexitong"),
            ActionIntent.Wait(durationMs = 1500L, reason = "wait video buffering"),
            ActionIntent.InvokeTool(
                toolName = "list_notifications",
                argumentsJson = """{"limit":10}""",
                reason = "collect notifications"
            ),
            ActionIntent.ClipboardOp(action = ClipboardAction.READ, reason = "read copied link"),
            ActionIntent.ClipboardOp(
                action = ClipboardAction.WRITE,
                text = "https://example.com",
                reason = "write url"
            ),
            ActionIntent.SystemAction(
                action = SystemActionType.EXPAND_NOTIFICATIONS,
                reason = "inspect status bar"
            ),
            ActionIntent.RequestVision(reason = "canvas player controls missing in tree"),
            ActionIntent.AskUserTakeover(
                prompt = "请完成滑块验证后点击继续",
                reason = "captcha detected"
            ),
            ActionIntent.Finish(summary = "已完成今日课程播放"),
            ActionIntent.Abort(reason = "target app not installed")
        )

        assertEquals(19, intents.size)
    }

    @Test
    fun tapAndLongPressRejectInvalidTargetsNanAndOutOfRangeCoords() {
        // Missing target completely
        assertThrows(IllegalArgumentException::class.java) {
            ActionIntent.Tap(reason = "no target")
        }
        assertThrows(IllegalArgumentException::class.java) {
            ActionIntent.LongPress(reason = "no target")
        }

        // Negative nodeIndex
        assertThrows(IllegalArgumentException::class.java) {
            ActionIntent.Tap(nodeIndex = -1, reason = "negative index")
        }
        assertThrows(IllegalArgumentException::class.java) {
            ActionIntent.LongPress(nodeIndex = -1, reason = "negative index")
        }

        // Half-specified coordinate pair
        assertThrows(IllegalArgumentException::class.java) {
            ActionIntent.Tap(normalizedX = 0.5f, reason = "missing Y")
        }
        assertThrows(IllegalArgumentException::class.java) {
            ActionIntent.LongPress(normalizedY = 0.5f, reason = "missing X")
        }

        // NaN, Infinity, and out-of-range coordinates
        val invalidFloats = listOf(
            Float.NaN,
            Float.POSITIVE_INFINITY,
            Float.NEGATIVE_INFINITY,
            -0.01f,
            1.01f
        )
        invalidFloats.forEach { bad ->
            assertThrows(IllegalArgumentException::class.java) {
                ActionIntent.Tap(normalizedX = bad, normalizedY = 0.5f, reason = "bad X")
            }
            assertThrows(IllegalArgumentException::class.java) {
                ActionIntent.Tap(normalizedX = 0.5f, normalizedY = bad, reason = "bad Y")
            }
            assertThrows(IllegalArgumentException::class.java) {
                ActionIntent.LongPress(normalizedX = bad, normalizedY = 0.5f, reason = "bad X")
            }
            assertThrows(IllegalArgumentException::class.java) {
                ActionIntent.LongPress(normalizedX = 0.5f, normalizedY = bad, reason = "bad Y")
            }
        }

        // Non-positive duration / blank reason
        assertThrows(IllegalArgumentException::class.java) {
            ActionIntent.LongPress(nodeIndex = 0, durationMs = 0L, reason = "zero duration")
        }
        assertThrows(IllegalArgumentException::class.java) {
            ActionIntent.Tap(nodeIndex = 0, reason = " ")
        }
    }

    @Test
    fun swipeRejectsIncompleteNanOutOfRangeCoordsAndNonPositiveDuration() {
        assertThrows(IllegalArgumentException::class.java) {
            ActionIntent.Swipe(reason = "no direction or coords")
        }
        assertThrows(IllegalArgumentException::class.java) {
            ActionIntent.Swipe(
                direction = SwipeDirection.DOWN,
                startX = 0.1f,
                startY = 0.2f,
                reason = "partial coords"
            )
        }

        val invalidFloats = listOf(
            Float.NaN,
            Float.POSITIVE_INFINITY,
            Float.NEGATIVE_INFINITY,
            -0.001f,
            1.001f
        )
        invalidFloats.forEach { bad ->
            assertThrows(IllegalArgumentException::class.java) {
                ActionIntent.Swipe(startX = bad, startY = 0.5f, endX = 0.5f, endY = 0.2f, reason = "bad startX")
            }
            assertThrows(IllegalArgumentException::class.java) {
                ActionIntent.Swipe(startX = 0.5f, startY = bad, endX = 0.5f, endY = 0.2f, reason = "bad startY")
            }
            assertThrows(IllegalArgumentException::class.java) {
                ActionIntent.Swipe(startX = 0.5f, startY = 0.5f, endX = bad, endY = 0.2f, reason = "bad endX")
            }
            assertThrows(IllegalArgumentException::class.java) {
                ActionIntent.Swipe(startX = 0.5f, startY = 0.5f, endX = 0.5f, endY = bad, reason = "bad endY")
            }
        }

        assertThrows(IllegalArgumentException::class.java) {
            ActionIntent.Swipe(direction = SwipeDirection.LEFT, durationMs = 0L, reason = "zero duration")
        }
        assertThrows(IllegalArgumentException::class.java) {
            ActionIntent.Swipe(direction = SwipeDirection.RIGHT, reason = "")
        }
    }

    @Test
    fun remainingIntentVariantsRejectIllegalParameters() {
        assertThrows(IllegalArgumentException::class.java) {
            ActionIntent.InputText(nodeIndex = -1, text = "hi", reason = "bad index")
        }
        assertThrows(IllegalArgumentException::class.java) {
            ActionIntent.InputText(text = "hi", reason = " ")
        }
        assertThrows(IllegalArgumentException::class.java) {
            ActionIntent.KeyEvent(keyCode = -1, reason = "invalid keycode")
        }
        assertThrows(IllegalArgumentException::class.java) {
            ActionIntent.LaunchApp(packageName = " ", reason = "blank package")
        }
        assertThrows(IllegalArgumentException::class.java) {
            ActionIntent.Wait(durationMs = 0L, reason = "zero wait")
        }
        assertThrows(IllegalArgumentException::class.java) {
            ActionIntent.InvokeTool(toolName = "", argumentsJson = "{}", reason = "blank tool")
        }
        assertThrows(IllegalArgumentException::class.java) {
            ActionIntent.InvokeTool(toolName = "t", argumentsJson = " ", reason = "blank args")
        }
        assertThrows(IllegalArgumentException::class.java) {
            ActionIntent.ClipboardOp(action = ClipboardAction.READ, text = "unexpected", reason = "read with text")
        }
        assertThrows(IllegalArgumentException::class.java) {
            ActionIntent.ClipboardOp(action = ClipboardAction.WRITE, text = null, reason = "write null")
        }
        assertThrows(IllegalArgumentException::class.java) {
            ActionIntent.SystemAction(action = SystemActionType.RECENT_APPS, reason = "")
        }
        assertThrows(IllegalArgumentException::class.java) {
            ActionIntent.RequestVision(reason = " ")
        }
        assertThrows(IllegalArgumentException::class.java) {
            ActionIntent.AskUserTakeover(prompt = "", reason = "need takeover")
        }
        assertThrows(IllegalArgumentException::class.java) {
            ActionIntent.Finish(summary = " ")
        }
        assertThrows(IllegalArgumentException::class.java) {
            ActionIntent.Abort(reason = "")
        }
    }

    @Test
    fun actionResultAndContractErrorCodesCoverAllChannelsAndApprovalErrors() {
        val ok = ActionResult(
            success = true,
            channelUsed = ControlChannel.ACCESSIBILITY,
            durationMs = 0L
        )
        assertTrue(ok.success)
        assertNull(ok.errorCode)
        assertNull(ok.message)

        val denied = ActionResult(
            success = false,
            channelUsed = ControlChannel.TOOL,
            errorCode = ContractErrorCode.APPROVAL_DENIED.code,
            message = "user rejected",
            durationMs = 42L
        )
        assertFalse(denied.success)
        assertEquals("APPROVAL_DENIED", denied.errorCode)
        assertTrue(ContractErrorCode.entries.contains(ContractErrorCode.APPROVAL_DENIED))
        assertTrue(ContractErrorCode.entries.contains(ContractErrorCode.APPROVAL_TIMEOUT))
        assertEquals(
            setOf(
                ControlChannel.ACCESSIBILITY,
                ControlChannel.SHIZUKU,
                ControlChannel.IME,
                ControlChannel.CDP,
                ControlChannel.TOOL
            ),
            ControlChannel.entries.toSet()
        )

        assertThrows(IllegalArgumentException::class.java) {
            ActionResult(success = false, channelUsed = ControlChannel.SHIZUKU, errorCode = " ", durationMs = 10L)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ActionResult(success = true, channelUsed = ControlChannel.IME, message = "", durationMs = 10L)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ActionResult(success = true, channelUsed = ControlChannel.CDP, durationMs = -1L)
        }
    }
}
