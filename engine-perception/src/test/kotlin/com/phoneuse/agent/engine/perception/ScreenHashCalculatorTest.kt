package com.phoneuse.agent.engine.perception

import com.phoneuse.agent.contract.RectBounds
import com.phoneuse.agent.contract.UiNodeCompact
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class ScreenHashCalculatorTest {

    private val calculator = ScreenHashCalculator()

    @Test
    fun calculateHash_isDeterministicAcrossSmallPixelJitterAndIgnoresExternalTimestamp() {
        val baseNodes = listOf(
            UiNodeCompact(
                index = 0,
                text = "登录",
                resourceId = "btn_login",
                className = "android.widget.Button",
                bounds = RectBounds(100, 200, 400, 280),
                clickable = true
            )
        )
        val jitteredNodes = listOf(
            UiNodeCompact(
                index = 0,
                text = "登录",
                resourceId = "btn_login",
                className = "android.widget.Button",
                bounds = RectBounds(102, 203, 401, 282),
                clickable = true
            )
        )

        val hash1 = calculator.calculateHash("com.example.app", "LoginActivity", false, baseNodes)
        val hash2 = calculator.calculateHash("com.example.app", "LoginActivity", false, jitteredNodes)

        assertEquals(64, hash1.length)
        assertEquals(hash1, hash2)
    }

    @Test
    fun calculateHash_changesOnPageTextActivityOrSecureFlagDrift() {
        val nodes = listOf(
            UiNodeCompact(
                index = 0,
                text = "提交订单",
                resourceId = "btn_submit",
                className = "android.widget.Button",
                bounds = RectBounds(100, 1800, 980, 1940),
                clickable = true
            )
        )
        val changedTextNodes = listOf(
            nodes[0].copy(text = "确认付款")
        )

        val baseHash = calculator.calculateHash("com.example.pay", "OrderActivity", false, nodes)
        val diffTextHash = calculator.calculateHash("com.example.pay", "OrderActivity", false, changedTextNodes)
        val diffActivityHash = calculator.calculateHash("com.example.pay", "PayConfirmActivity", false, nodes)
        val diffSecureHash = calculator.calculateHash("com.example.pay", "OrderActivity", true, nodes)

        assertNotEquals(baseHash, diffTextHash)
        assertNotEquals(baseHash, diffActivityHash)
        assertNotEquals(baseHash, diffSecureHash)
    }

    @Test
    fun calculateHash_doesNotLeakSensitivePlaintextEvenIfUnmaskedNodePassed() {
        val sensitiveA = listOf(
            UiNodeCompact(
                index = 0,
                text = "secret-1",
                className = "android.widget.EditText",
                bounds = RectBounds(80, 400, 900, 500),
                editable = true,
                isSensitiveField = true
            )
        )
        val sensitiveB = listOf(
            sensitiveA[0].copy(text = "secret-2")
        )

        val hashA = calculator.calculateHash("com.example.auth", "AuthActivity", true, sensitiveA)
        val hashB = calculator.calculateHash("com.example.auth", "AuthActivity", true, sensitiveB)

        assertEquals(hashA, hashB)
    }
}
