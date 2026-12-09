package com.phoneuse.agent.engine.safety

import com.phoneuse.agent.contract.ActionIntent
import com.phoneuse.agent.contract.ContractErrorCode
import com.phoneuse.agent.contract.SafetyDecision
import com.phoneuse.agent.contract.SafetyMode
import com.phoneuse.agent.contract.SafetyPolicy
import com.phoneuse.agent.contract.ScreenSnapshot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ControlLockAndEmergencyStopTest {

    private class FakeClock(var currentMs: Long = 1_000L) : SafetyClock {
        override fun nowMs(): Long = currentMs
    }

    private fun snapshot(hash: String = "hash-1") = ScreenSnapshot(
        timestampMs = 1_700_000_000_000L,
        packageName = "com.example.app",
        screenHash = hash,
        compressedUiTree = "[]"
    )

    @Test
    fun screenControlLock_enforcesSingleHolderAtATime() {
        val lock = ScreenControlLock()

        assertNull(lock.currentHolder())
        assertTrue(lock.tryAcquire("task-1"))
        assertEquals("task-1", lock.currentHolder())
        // 同一任务可重入持有
        assertTrue(lock.tryAcquire("task-1"))
        // 其他任务在持有期间无法抢占
        assertFalse(lock.tryAcquire("task-2"))
        // 非持有者不能释放
        assertFalse(lock.release("task-2"))

        assertTrue(lock.release("task-1"))
        assertNull(lock.currentHolder())
        assertTrue(lock.tryAcquire("task-2"))
        assertEquals("task-2", lock.currentHolder())
    }

    @Test
    fun emergencyStop_cancelsPendingApprovalsReleasesLockAndBlocksSubsequentEvaluationsUnder200ms() = runTest {
        val clock = FakeClock(1_000L)
        val gatekeeper = SafetyGatekeeperImpl(
            initialPolicy = SafetyPolicy(mode = SafetyMode.AUTO),
            clock = clock
        )
        assertTrue(gatekeeper.controlLock.tryAcquire("task-active"))

        val snap = snapshot()
        val req = (gatekeeper.evaluate(
            ActionIntent.Tap(normalizedX = 0.5f, normalizedY = 0.5f, reason = "发送消息"),
            snap,
            stepCount = 0
        ) as SafetyDecision.RequireApproval).request

        val pendingApproval = async {
            gatekeeper.approvalCoordinator.awaitApproval(req.requestId)
        }
        runCurrent()

        val startNs = System.nanoTime()
        gatekeeper.triggerEmergencyStop("floating_button")
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L

        assertTrue("Emergency stop switch took ${elapsedMs}ms, expected < 200ms", elapsedMs < 200L)
        assertTrue(gatekeeper.isEmergencyStopped())
        assertNull(gatekeeper.controlLock.currentHolder())
        assertFalse(gatekeeper.controlLock.tryAcquire("task-new"))

        val approvalOutcome = pendingApproval.await()
        assertTrue(approvalOutcome is ApprovalOutcome.Rejected)
        val rejected = approvalOutcome as ApprovalOutcome.Rejected
        assertEquals(ContractErrorCode.EMERGENCY_STOPPED, rejected.errorCode)
        assertEquals(ApprovalResolutionStatus.CANCELLED_BY_EMERGENCY_STOP, rejected.status)

        val blockedEval = gatekeeper.evaluate(
            ActionIntent.Wait(durationMs = 100L, reason = "等待"),
            snap,
            stepCount = 1
        )
        assertTrue(blockedEval is SafetyDecision.Deny)
        assertTrue((blockedEval as SafetyDecision.Deny).reason.contains(ContractErrorCode.EMERGENCY_STOPPED.code))

        val blockedPost = gatekeeper.verifyPostApproval(req, snap)
        assertTrue(blockedPost is SafetyDecision.Deny)
        assertTrue((blockedPost as SafetyDecision.Deny).reason.contains(ContractErrorCode.EMERGENCY_STOPPED.code))

        // 重置急停后恢复控制锁与评估能力
        gatekeeper.resetEmergencyStop()
        assertFalse(gatekeeper.isEmergencyStopped())
        assertTrue(gatekeeper.controlLock.tryAcquire("task-resumed"))
        assertTrue(
            gatekeeper.evaluate(ActionIntent.Wait(durationMs = 100L, reason = "恢复等待"), snap, stepCount = 1)
                is SafetyDecision.Allow
        )
    }

    @Test
    fun volumeDownDoublePress_triggersOnlyWhileRunningWithin500msWindow() {
        val clock = FakeClock(10_000L)
        val lock = ScreenControlLock()
        val controller = EmergencyStopController(
            clock = clock,
            doublePressWindowMs = 500L,
            controlLock = lock
        )

        // 1. 非运行期间快速双击：完全忽略
        assertFalse(controller.onVolumeDownEvent(isTaskRunning = false, timestampMs = 10_000L))
        assertFalse(controller.onVolumeDownEvent(isTaskRunning = false, timestampMs = 10_150L))
        assertFalse(controller.isEmergencyStopped())

        // 2. 运行期间间隔超过 500ms：不触发
        assertFalse(controller.onVolumeDownEvent(isTaskRunning = true, timestampMs = 11_000L))
        assertFalse(controller.onVolumeDownEvent(isTaskRunning = true, timestampMs = 11_501L))
        assertFalse(controller.isEmergencyStopped())

        // 3. 运行期间在 500ms 窗口内连按两下（11_501 -> 11_900）：立即触发急停
        assertTrue(lock.tryAcquire("task-running"))
        assertTrue(controller.onVolumeDownEvent(isTaskRunning = true, timestampMs = 11_900L))
        assertTrue(controller.isEmergencyStopped())
        assertEquals("volume_down_double_press", controller.state.value.source)
        assertNull(lock.currentHolder())
    }
}
