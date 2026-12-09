package com.phoneuse.agent.engine.control

import com.phoneuse.agent.contract.ActionIntent
import com.phoneuse.agent.contract.ContractErrorCode
import com.phoneuse.agent.contract.ControlChannel
import com.phoneuse.agent.contract.SafetyPermitToken
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PermitTokenGuardTest {

    @Test
    fun forgedExpiredReplayedAndMismatchedTokensAreBlockedBeforeAnyChannelCall() = runTest {
        var nowMs = 10_000L
        val verifier = StatefulTestPermitVerifier(clock = { nowMs }, ttlMs = 15_000L)
        val backend = FakeAccessibilityBackend()
        val ime = FakeImeTarget()
        val shizuku = FakeShizukuBridge()
        var currentHash = "hash-1"

        val engine = DeviceControlEngineImpl(
            permitTokenVerifier = verifier,
            snapshotProvider = { sampleSnapshotContext(screenHash = currentHash) },
            router = ControlChannelRouter(
                accessibilityChannel = AccessibilityControlChannel(backend),
                imeBridgeChannel = ImeBridgeChannel(ime),
                shizukuChannel = ShizukuControlChannel(shizuku)
            ),
            clock = { nowMs }
        )

        val tapIntent = ActionIntent.Tap(nodeIndex = 0, reason = "点击登录")
        val otherIntent = ActionIntent.Tap(normalizedX = 0.5f, normalizedY = 0.5f, reason = "篡改动作")

        // 1. 伪造令牌
        val forgedResult = engine.execute(
            tapIntent,
            SafetyPermitToken(tokenId = "forged", issuedAtMs = nowMs, expectedScreenHash = "hash-1")
        )
        assertFalse(forgedResult.success)
        assertEquals(ContractErrorCode.INVALID_PERMIT_TOKEN.code, forgedResult.errorCode)

        // 2. 动作不匹配
        val validForTap = verifier.issue(tapIntent, screenHash = "hash-1")
        val mismatchResult = engine.execute(otherIntent, validForTap)
        assertFalse(mismatchResult.success)
        assertEquals(ContractErrorCode.INVALID_PERMIT_TOKEN.code, mismatchResult.errorCode)

        // 3. 屏幕哈希漂移
        currentHash = "hash-drifted"
        val driftResult = engine.execute(tapIntent, validForTap)
        assertFalse(driftResult.success)
        assertEquals(ContractErrorCode.SCREEN_DRIFT.code, driftResult.errorCode)
        currentHash = "hash-1"

        // 4. 首次消费成功，重放被拒
        val firstPass = engine.execute(tapIntent, validForTap)
        assertTrue(firstPass.success)
        assertEquals(ControlChannel.ACCESSIBILITY, firstPass.channelUsed)
        assertEquals(1, backend.calls.size)

        val replayResult = engine.execute(tapIntent, validForTap)
        assertFalse(replayResult.success)
        assertEquals(ContractErrorCode.INVALID_PERMIT_TOKEN.code, replayResult.errorCode)

        // 5. 过期令牌被拒
        val expiringToken = verifier.issue(tapIntent, screenHash = "hash-1")
        nowMs = 30_000L
        val expiredResult = engine.execute(tapIntent, expiringToken)
        assertFalse(expiredResult.success)
        assertEquals(ContractErrorCode.INVALID_PERMIT_TOKEN.code, expiredResult.errorCode)

        // 仅成功的那 1 次触发了底层后端
        assertEquals(1, backend.calls.size)
        assertTrue(shizuku.executedCommands.isEmpty())
        assertTrue(ime.committedCalls.isEmpty())
    }

    @Test
    fun emergencyStopBlocksExecutionImmediately() = runTest {
        val verifier = StatefulTestPermitVerifier()
        val backend = FakeAccessibilityBackend()
        val engine = DeviceControlEngineImpl(
            permitTokenVerifier = verifier,
            snapshotProvider = { sampleSnapshotContext() },
            router = ControlChannelRouter(
                accessibilityChannel = AccessibilityControlChannel(backend),
                imeBridgeChannel = ImeBridgeChannel(FakeImeTarget()),
                shizukuChannel = ShizukuControlChannel(NoOpShizukuBridge)
            )
        )

        val intent = ActionIntent.Wait(durationMs = 200L, reason = "等待加载")
        val token = verifier.issue(intent)
        verifier.emergencyStopped = true

        val result = engine.execute(intent, token)
        assertFalse(result.success)
        assertEquals(ContractErrorCode.EMERGENCY_STOPPED.code, result.errorCode)
        assertTrue(backend.calls.isEmpty())
    }
}
