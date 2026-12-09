package com.phoneuse.agent.engine.safety

import com.phoneuse.agent.contract.RectBounds
import com.phoneuse.agent.contract.ScreenSnapshot
import com.phoneuse.agent.contract.UiNodeCompact
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PiiRedactorTest {

    private val redactor = PiiRedactor()

    @Test
    fun redactSnapshot_masksSensitiveNodesAndPreservesNormalNodes() {
        val snapshot = ScreenSnapshot(
            timestampMs = 1_700_000_123_456L,
            packageName = "com.example.login",
            screenHash = "hash-login",
            compressedUiTree = """[{"index":0,"text":"secretPass99","sensitive":true},{"index":1,"ts":1700000123456,"text":"登录"}]""",
            interactiveNodes = listOf(
                UiNodeCompact(
                    index = 0,
                    text = "mySecretPassword!",
                    contentDesc = "密码输入框",
                    resourceId = "et_password",
                    bounds = RectBounds(10, 10, 200, 80),
                    editable = true,
                    isSensitiveField = true
                ),
                UiNodeCompact(
                    index = 1,
                    text = null,
                    bounds = RectBounds(10, 90, 200, 160),
                    editable = true,
                    isSensitiveField = true
                ),
                UiNodeCompact(
                    index = 2,
                    text = "下一步",
                    bounds = RectBounds(10, 170, 200, 240),
                    clickable = true,
                    isSensitiveField = false
                )
            )
        )

        val redacted = redactor.redactSnapshot(snapshot)

        assertEquals("***", redacted.interactiveNodes[0].text)
        assertEquals("密码输入框", redacted.interactiveNodes[0].contentDesc)
        assertNull(redacted.interactiveNodes[1].text)
        assertEquals("下一步", redacted.interactiveNodes[2].text)
        // 验证时间戳 1700000123456 与 JSON 结构未被破坏
        assertTrue(redacted.compressedUiTree.contains("1700000123456"))
        assertTrue(redacted.compressedUiTree.contains(""""index":0"""))
    }

    @Test
    fun redactText_masksApiKeysOtpPasswordsPhonesIdCardsAndBankCardsWithoutCorruptingJsonOrTimestamps() {
        val rawLog = """{"timestampMs":1700000123456,"apiKey":"sk-proj-abc123456789xyz","google":"AIzaSyD1234567890abcd","password":"MyPwd!99","msg":"您的验证码是 849201，手机 13812345678，身份证 11010119900101123X，银行卡 6222021234567890"}"""

        val masked = redactor.redactText(rawLog)

        assertFalse(masked.contains("sk-proj-abc123456789xyz"))
        assertFalse(masked.contains("AIzaSyD1234567890abcd"))
        assertFalse(masked.contains("MyPwd!99"))
        assertFalse(masked.contains("849201"))
        assertFalse(masked.contains("13812345678"))
        assertFalse(masked.contains("11010119900101123X"))
        assertFalse(masked.contains("6222021234567890"))

        assertTrue(masked.contains("1700000123456"))
        assertTrue(masked.contains("138****5678"))
        assertTrue(masked.contains(""""password":"***""""))
        assertTrue(masked.contains(""""timestampMs":1700000123456"""))
    }
}
