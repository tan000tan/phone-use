package com.phoneuse.agent.engine.safety

import com.phoneuse.agent.contract.ActionIntent
import com.phoneuse.agent.contract.ContractErrorCode
import com.phoneuse.agent.contract.SafetyPermitToken
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PermitTokenManagerTest {

    private class FakeClock(var currentMs: Long = 1_000L) : SafetyClock {
        override fun nowMs(): Long = currentMs
    }

    @Test
    fun issuedToken_verifiesOnce_andRejectsReplay() {
        val clock = FakeClock(10_000L)
        val manager = PermitTokenManager(clock = clock, defaultTtlMs = 15_000L)
        val intent = ActionIntent.Tap(nodeIndex = 2, reason = "点击详情")

        val token = manager.issueToken(intent, expectedScreenHash = "hash-1")
        val first = manager.verifyAndConsume(token, intent, currentScreenHash = "hash-1")
        assertTrue(first is PermitVerificationResult.Valid)

        val replay = manager.verifyAndConsume(token, intent, currentScreenHash = "hash-1")
        assertTrue(replay is PermitVerificationResult.Rejected)
        assertEquals(ContractErrorCode.INVALID_PERMIT_TOKEN, (replay as PermitVerificationResult.Rejected).errorCode)
    }

    @Test
    fun tokenRejectsForgedTemperedExpiredMismatchAndDrift() {
        val clock = FakeClock(10_000L)
        val manager = PermitTokenManager(clock = clock, defaultTtlMs = 15_000L)
        val tapIntent = ActionIntent.Tap(normalizedX = 0.3f, normalizedY = 0.4f, reason = "点击列表")
        val otherIntent = ActionIntent.Tap(normalizedX = 0.9f, normalizedY = 0.9f, reason = "点击删除")

        val validToken = manager.issueToken(tapIntent, expectedScreenHash = "hash-A")

        // 1. 伪造 tokenId
        val forged = manager.verifyAndConsume(
            SafetyPermitToken(tokenId = "forged-id", issuedAtMs = 10_000L, expectedScreenHash = "hash-A"),
            tapIntent,
            currentScreenHash = "hash-A"
        )
        assertEquals(ContractErrorCode.INVALID_PERMIT_TOKEN, (forged as PermitVerificationResult.Rejected).errorCode)

        // 2. 篡改 issuedAtMs
        val tampered = manager.verifyAndConsume(
            validToken.copy(issuedAtMs = validToken.issuedAtMs + 1),
            tapIntent,
            currentScreenHash = "hash-A"
        )
        assertEquals(ContractErrorCode.INVALID_PERMIT_TOKEN, (tampered as PermitVerificationResult.Rejected).errorCode)

        // 3. 动作摘要不匹配（偷梁换柱）
        val actionMismatch = manager.verifyAndConsume(validToken, otherIntent, currentScreenHash = "hash-A")
        assertEquals(ContractErrorCode.INVALID_PERMIT_TOKEN, (actionMismatch as PermitVerificationResult.Rejected).errorCode)

        // 4. 页面哈希漂移
        val drifted = manager.verifyAndConsume(validToken, tapIntent, currentScreenHash = "hash-B")
        assertEquals(ContractErrorCode.SCREEN_DRIFT, (drifted as PermitVerificationResult.Rejected).errorCode)

        // 5. 超过默认 15s 有效期
        clock.currentMs = 25_001L
        val expired = manager.verifyAndConsume(validToken, tapIntent, currentScreenHash = "hash-A")
        assertEquals(ContractErrorCode.INVALID_PERMIT_TOKEN, (expired as PermitVerificationResult.Rejected).errorCode)
    }

    @Test
    fun emergencyStopInvalidatesAllUnconsumedTokens() {
        val clock = FakeClock(5_000L)
        val manager = PermitTokenManager(clock = clock, defaultTtlMs = 15_000L)
        val intent = ActionIntent.Wait(durationMs = 500L, reason = "等待")
        val token = manager.issueToken(intent, expectedScreenHash = "hash-1")

        manager.invalidateAll(byEmergencyStop = true)

        val result = manager.verifyAndConsume(token, intent, currentScreenHash = "hash-1")
        assertTrue(result is PermitVerificationResult.Rejected)
        assertEquals(ContractErrorCode.EMERGENCY_STOPPED, (result as PermitVerificationResult.Rejected).errorCode)
    }
}
