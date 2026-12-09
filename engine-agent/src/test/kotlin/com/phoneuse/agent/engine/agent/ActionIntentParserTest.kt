package com.phoneuse.agent.engine.agent

import com.phoneuse.agent.contract.ActionIntent
import com.phoneuse.agent.contract.ClipboardAction
import com.phoneuse.agent.contract.SwipeDirection
import com.phoneuse.agent.contract.SystemActionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionIntentParserTest {

    private val parser = ActionIntentParser()

    @Test
    fun `parses all 14 ActionIntent variants cleanly`() {
        val cases = listOf(
            """{"action":"tap","nodeIndex":3,"reason":"click submit"}""" to
                ActionIntent.Tap(nodeIndex = 3, reason = "click submit"),
            """{"action":"long_press","normalizedX":0.5,"normalizedY":0.25,"durationMs":800,"reason":"open menu"}""" to
                ActionIntent.LongPress(normalizedX = 0.5f, normalizedY = 0.25f, durationMs = 800L, reason = "open menu"),
            """{"action":"swipe","direction":"UP","durationMs":400,"reason":"scroll list"}""" to
                ActionIntent.Swipe(direction = SwipeDirection.UP, durationMs = 400L, reason = "scroll list"),
            """{"action":"input_text","nodeIndex":1,"text":"hello","clearBeforeInput":true,"submitAfterInput":true,"reason":"type query"}""" to
                ActionIntent.InputText(nodeIndex = 1, text = "hello", clearBeforeInput = true, submitAfterInput = true, reason = "type query"),
            """{"action":"key_event","keyCode":4,"reason":"navigate back"}""" to
                ActionIntent.KeyEvent(keyCode = 4, reason = "navigate back"),
            """{"action":"launch_app","packageName":"com.example.app","reason":"open target"}""" to
                ActionIntent.LaunchApp(packageName = "com.example.app", reason = "open target"),
            """{"action":"wait","durationMs":1500,"reason":"wait loading"}""" to
                ActionIntent.Wait(durationMs = 1500L, reason = "wait loading"),
            """{"action":"invoke_tool","toolName":"read_file","argumentsJson":"{\"path\":\"a.txt\"}","reason":"inspect"}""" to
                ActionIntent.InvokeTool(toolName = "read_file", argumentsJson = """{"path":"a.txt"}""", reason = "inspect"),
            """{"action":"clipboard_op","actionType":"WRITE","text":"copied","reason":"copy text"}""" to
                ActionIntent.ClipboardOp(action = ClipboardAction.WRITE, text = "copied", reason = "copy text"),
            """{"action":"system_action","systemAction":"EXPAND_NOTIFICATIONS","reason":"check notification"}""" to
                ActionIntent.SystemAction(action = SystemActionType.EXPAND_NOTIFICATIONS, reason = "check notification"),
            """{"action":"request_vision","reason":"canvas ui"}""" to
                ActionIntent.RequestVision(reason = "canvas ui"),
            """{"action":"ask_user_takeover","prompt":"请输入验证码","reason":"captcha"}""" to
                ActionIntent.AskUserTakeover(prompt = "请输入验证码", reason = "captcha"),
            """{"action":"finish","summary":"done"}""" to
                ActionIntent.Finish(summary = "done"),
            """{"action":"abort","reason":"cannot proceed"}""" to
                ActionIntent.Abort(reason = "cannot proceed")
        )

        cases.forEach { (raw, expected) ->
            val result = parser.parse(raw)
            assertTrue("Expected Success for $raw, got $result", result is ParseResult.Success)
            assertEquals(expected, (result as ParseResult.Success).intent)
        }
    }

    @Test
    fun `extracts json from markdown fence and surrounding prose`() {
        val raw = """
            我先分析当前界面，决定点击确认按钮。
            ```json
            {
              "action": "Tap",
              "nodeIndex": 2,
              "reason": "点击确认"
            }
            ```
            以上是本步操作。
        """.trimIndent()

        val result = parser.parse(raw)
        assertTrue(result is ParseResult.Success)
        assertEquals(
            ActionIntent.Tap(nodeIndex = 2, reason = "点击确认"),
            (result as ParseResult.Success).intent
        )
    }

    @Test
    fun `returns Failure with diagnostics when contract validation fails`() {
        val missingTarget = """{"action":"tap","reason":"missing coords and nodeIndex"}"""
        val res1 = parser.parse(missingTarget)
        assertTrue(res1 is ParseResult.Failure)
        assertTrue((res1 as ParseResult.Failure).errorMessage.isNotBlank())

        val invalidClipboardRead = """{"action":"clipboard_op","actionType":"READ","text":"bad","reason":"read"}"""
        val res2 = parser.parse(invalidClipboardRead)
        assertTrue(res2 is ParseResult.Failure)

        val unknownAction = """{"action":"fly_to_moon","reason":"unknown"}"""
        val res3 = parser.parse(unknownAction)
        assertTrue(res3 is ParseResult.Failure)
    }

    @Test
    fun `round trips ActionIntent through toJson and parse`() {
        val intents = listOf(
            ActionIntent.Tap(normalizedX = 0.25f, normalizedY = 0.75f, reason = "tap center"),
            ActionIntent.Swipe(startX = 0.5f, startY = 0.8f, endX = 0.5f, endY = 0.2f, durationMs = 300L, reason = "scroll"),
            ActionIntent.ClipboardOp(action = ClipboardAction.READ, text = null, reason = "read clipboard"),
            ActionIntent.InvokeTool(toolName = "search", argumentsJson = """{"q":"test"}""", reason = "query")
        )

        intents.forEach { intent ->
            val encoded = parser.toJson(intent)
            val decoded = parser.parse(encoded)
            assertTrue("Failed round-trip for $intent: $decoded", decoded is ParseResult.Success)
            assertEquals(intent, (decoded as ParseResult.Success).intent)
        }
    }
}
