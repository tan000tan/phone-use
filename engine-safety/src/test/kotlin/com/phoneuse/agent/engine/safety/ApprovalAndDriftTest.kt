package com.phoneuse.agent.engine.safety

import com.phoneuse.agent.contract.ActionCategory
import com.phoneuse.agent.contract.ActionIntent
import com.phoneuse.agent.contract.ApprovalRequest
import com.phoneuse.agent.contract.ContractErrorCode
import com.phoneuse.agent.contract.SafetyDecision
import com.phoneuse.agent.contract.SafetyMode
import com.phoneuse.agent.contract.SafetyPolicy
import com.phoneuse.agent.contract.ScreenSnapshot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ApprovalAndDriftTest {

    private fun snapshot(
        packageName: String = "com.example.social",
        screenHash: String = "screen-hash-100",
        isSecureFlag: Boolean = false
    ): ScreenSnapshot = ScreenSnapshot(
        timestampMs = 1_700_000_000_000L,
        packageName = packageName,
        screenHash = screenHash,
        isSecureFlag = isSecureFlag,
        compressedUiTree = "[]"
    )

    @Test
    fun approvalWithinTimeout_approvesWithOptionalExemption_andVerifyPostApprovalSucceedsWhenHashMatches() = runTest {
        val gatekeeper = SafetyGatekeeperImpl(
            initialPolicy = SafetyPolicy(mode = SafetyMode.AUTO)
        )
        val snap = snapshot(screenHash = "hash-A")
        val intent = ActionIntent.Tap(normalizedX = 0.8f, normalizedY = 0.9f, reason = "发送社交消息")

        val initialDecision = gatekeeper.evaluate(intent, snap, stepCount = 0)
        assertTrue(initialDecision is SafetyDecision.RequireApproval)
        val request = (initialDecision as SafetyDecision.RequireApproval).request

        val deferredOutcome = async {
            gatekeeper.approvalCoordinator.awaitApproval(request.requestId)
        }
        runCurrent()

        advanceTimeBy(10_000L)
        assertTrue(
            gatekeeper.approvalCoordinator.submitDecision(
                request.requestId,
                UserApprovalDecision.Approve(exemptCategoryForSession = true)
            )
        )

        val outcome = deferredOutcome.await()
        assertTrue(outcome is ApprovalOutcome.Approved)
        assertEquals(ActionCategory.SEND_SOCIAL_MESSAGE, (outcome as ApprovalOutcome.Approved).exemptedCategory)
        assertTrue(ActionCategory.SEND_SOCIAL_MESSAGE in gatekeeper.exemptedCategories())

        val postDecision = gatekeeper.verifyPostApproval(request, snap)
        assertTrue(postDecision is SafetyDecision.Allow)

        // 防止同一 ApprovalRequest 被重复核销签发多张令牌
        val replayDecision = gatekeeper.verifyPostApproval(request, snap)
        assertTrue(replayDecision is SafetyDecision.Deny)
        assertTrue((replayDecision as SafetyDecision.Deny).reason.contains(ContractErrorCode.INVALID_PERMIT_TOKEN.code))
    }

    @Test
    fun approvalTimeout_after60Seconds_automaticallyRejectsWithApprovalTimeout() = runTest {
        val gatekeeper = SafetyGatekeeperImpl(
            initialPolicy = SafetyPolicy(mode = SafetyMode.AUTO)
        )
        val snap = snapshot(screenHash = "hash-timeout")
        val intent = ActionIntent.Tap(normalizedX = 0.5f, normalizedY = 0.5f, reason = "删除重要文件")

        val decision = gatekeeper.evaluate(intent, snap, stepCount = 0)
        val request = (decision as SafetyDecision.RequireApproval).request

        val deferredOutcome = async {
            gatekeeper.approvalCoordinator.awaitApproval(request.requestId)
        }
        runCurrent()

        advanceTimeBy(60_000L)
        val outcome = deferredOutcome.await()
        assertTrue(outcome is ApprovalOutcome.Rejected)
        val rejected = outcome as ApprovalOutcome.Rejected
        assertEquals(ContractErrorCode.APPROVAL_TIMEOUT, rejected.errorCode)
        assertEquals(ApprovalResolutionStatus.TIMEOUT, rejected.status)

        // 超时后若仍调用 verifyPostApproval，应被拒绝
        val postDecision = gatekeeper.verifyPostApproval(request, snap)
        assertTrue(postDecision is SafetyDecision.Deny)
        assertTrue((postDecision as SafetyDecision.Deny).reason.contains(ContractErrorCode.APPROVAL_TIMEOUT.code))
    }

    @Test
    fun userDenyAndTakeover_rejectsAndBlocksPostApproval() = runTest {
        val gatekeeper = SafetyGatekeeperImpl(initialPolicy = SafetyPolicy(mode = SafetyMode.AUTO))
        val snap = snapshot()

        val req1 = (gatekeeper.evaluate(
            ActionIntent.Tap(normalizedX = 0.4f, normalizedY = 0.5f, reason = "提交表单确认"),
            snap,
            stepCount = 0
        ) as SafetyDecision.RequireApproval).request

        val waitDeny = async { gatekeeper.approvalCoordinator.awaitApproval(req1.requestId) }
        runCurrent()
        assertTrue(
            gatekeeper.approvalCoordinator.submitDecision(
                req1.requestId,
                UserApprovalDecision.Deny("内容有误")
            )
        )
        val denyOutcome = waitDeny.await() as ApprovalOutcome.Rejected
        assertEquals(ContractErrorCode.APPROVAL_DENIED, denyOutcome.errorCode)
        assertEquals(ApprovalResolutionStatus.DENIED, denyOutcome.status)
        assertTrue(gatekeeper.verifyPostApproval(req1, snap) is SafetyDecision.Deny)

        val req2 = (gatekeeper.evaluate(
            ActionIntent.Tap(normalizedX = 0.4f, normalizedY = 0.5f, reason = "授权权限弹窗"),
            snap,
            stepCount = 1
        ) as SafetyDecision.RequireApproval).request

        val waitTakeover = async { gatekeeper.approvalCoordinator.awaitApproval(req2.requestId) }
        runCurrent()
        assertTrue(
            gatekeeper.approvalCoordinator.submitDecision(
                req2.requestId,
                UserApprovalDecision.Takeover("我自己来点")
            )
        )
        val takeoverOutcome = waitTakeover.await() as ApprovalOutcome.Rejected
        assertEquals(ApprovalResolutionStatus.TAKEOVER_REQUESTED, takeoverOutcome.status)
    }

    @Test
    fun verifyPostApproval_detectsScreenDriftAndDriftIntoSecureFlagOrBlacklist() = runTest {
        val gatekeeper = SafetyGatekeeperImpl(
            initialPolicy = SafetyPolicy(
                mode = SafetyMode.AUTO,
                forbiddenPackages = setOf("com.bank.app")
            )
        )
        val initialSnap = snapshot(screenHash = "hash-before")
        val intent = ActionIntent.Tap(normalizedX = 0.5f, normalizedY = 0.5f, reason = "确认提交申请")

        val request = (gatekeeper.evaluate(intent, initialSnap, stepCount = 0) as SafetyDecision.RequireApproval).request
        val waitApprove = async { gatekeeper.approvalCoordinator.awaitApproval(request.requestId) }
        runCurrent()
        gatekeeper.approvalCoordinator.submitDecision(request.requestId, UserApprovalDecision.Approve())
        assertTrue(waitApprove.await() is ApprovalOutcome.Approved)

        // 1. 屏幕哈希漂移拦截
        val driftedSnap = snapshot(screenHash = "hash-after-popup")
        val driftDecision = gatekeeper.verifyPostApproval(request, driftedSnap)
        assertTrue(driftDecision is SafetyDecision.Deny)
        assertTrue((driftDecision as SafetyDecision.Deny).reason.contains(ContractErrorCode.SCREEN_DRIFT.code))

        // 2. 即使关闭 requireReReadAfterApproval，若漂移到 FLAG_SECURE 页面也必须拦截
        val noDriftPolicyGatekeeper = SafetyGatekeeperImpl(
            initialPolicy = SafetyPolicy(
                mode = SafetyMode.AUTO,
                requireReReadAfterApproval = false
            )
        )
        val standaloneReq = ApprovalRequest(
            requestId = "standalone-1",
            intent = intent,
            riskReason = "FORM_SUBMIT_OR_CONFIRM",
            capturedScreenHash = "hash-1",
            previewText = "点击确认提交申请"
        )
        val secureAfterDecision = noDriftPolicyGatekeeper.verifyPostApproval(
            standaloneReq,
            snapshot(screenHash = "hash-2", isSecureFlag = true)
        )
        assertTrue(secureAfterDecision is SafetyDecision.Deny)
        assertTrue(
            (secureAfterDecision as SafetyDecision.Deny).reason.contains(ContractErrorCode.SECURE_FLAG_BLOCKED.code)
        )
    }

    @Test
    fun canAllowSessionExemption_isFalseForAbsoluteForbiddenCategories() {
        val coordinator = ApprovalCoordinator()
        assertFalse(coordinator.canAllowSessionExemption(ActionCategory.PAYMENT_OR_TRANSFER))
        assertFalse(coordinator.canAllowSessionExemption(ActionCategory.PASSWORD_OR_AUTH))
        assertFalse(coordinator.canAllowSessionExemption(ActionCategory.VERIFICATION_CODE_READ))
        assertTrue(coordinator.canAllowSessionExemption(ActionCategory.SEND_SOCIAL_MESSAGE))
    }
}
