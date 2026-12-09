package com.phoneuse.agent.engine.perception

import com.phoneuse.agent.contract.RectBounds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SensitiveNodeDetectorTest {

    private val detector = SensitiveNodeDetector()
    private val compressor = UiTreeCompressor(sensitiveNodeDetector = detector)

    @Test
    fun detectAndRedact_masksPasswordAndOtpInputsButDoesNotFalsePositiveOnGetCodeButton() {
        val root = RawAccessibilityNode(
            className = "android.widget.LinearLayout",
            bounds = RectBounds(0, 0, 1080, 2400),
            children = listOf(
                RawAccessibilityNode(
                    text = "MySecretPass!88",
                    resourceId = "com.app:id/et_account",
                    className = "android.widget.EditText",
                    bounds = RectBounds(50, 200, 1000, 320),
                    editable = true,
                    isPassword = true
                ),
                RawAccessibilityNode(
                    text = "482910",
                    hint = "请输入短信验证码",
                    resourceId = "com.app:id/input_verify_code",
                    className = "android.widget.EditText",
                    bounds = RectBounds(50, 360, 680, 480),
                    editable = true
                ),
                RawAccessibilityNode(
                    text = "获取验证码",
                    resourceId = "com.app:id/btn_get_code",
                    className = "android.widget.Button",
                    bounds = RectBounds(700, 360, 1000, 480),
                    clickable = true,
                    editable = false
                )
            )
        )

        val result = compressor.compress(
            RawWindowSnapshot(
                packageName = "com.example.auth",
                isSecureFlag = true,
                screenWidth = 1080,
                screenHeight = 2400,
                rootNode = root
            )
        )

        assertEquals(3, result.interactiveNodes.size)

        val pwdNode = result.interactiveNodes[0]
        assertTrue(pwdNode.isSensitiveField)
        assertEquals("***", pwdNode.text)

        val otpNode = result.interactiveNodes[1]
        assertTrue(otpNode.isSensitiveField)
        assertEquals("***", otpNode.text)

        val btnNode = result.interactiveNodes[2]
        assertFalse(btnNode.isSensitiveField)
        assertEquals("获取验证码", btnNode.text)

        assertFalse(result.compressedUiTree.contains("MySecretPass!88"))
        assertFalse(result.compressedUiTree.contains("482910"))
        assertTrue(result.compressedUiTree.contains("text=\"***\""))
        assertTrue(result.compressedUiTree.contains("sensitive"))
    }

    @Test
    fun detect_masksInlineOtpTextViewWhileKeepingNormalTextIntact() {
        val otpBanner = RawAccessibilityNode(
            text = "您的登录验证码为 918273，5分钟内有效",
            className = "android.widget.TextView",
            bounds = RectBounds(40, 100, 900, 200)
        )
        val normalLabel = RawAccessibilityNode(
            text = "欢迎使用 Phone Use",
            className = "android.widget.TextView",
            bounds = RectBounds(40, 220, 900, 300)
        )

        assertTrue(detector.isSensitive(otpBanner))
        assertFalse(detector.isSensitive(normalLabel))
    }
}
