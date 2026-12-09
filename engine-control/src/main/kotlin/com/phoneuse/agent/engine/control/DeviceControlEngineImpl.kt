package com.phoneuse.agent.engine.control

import com.phoneuse.agent.contract.ActionIntent
import com.phoneuse.agent.contract.ActionResult
import com.phoneuse.agent.contract.ContractErrorCode
import com.phoneuse.agent.contract.ControlChannel
import com.phoneuse.agent.contract.DeviceControlEngine
import com.phoneuse.agent.contract.SafetyPermitToken

/**
 * `:core-contract` 中 [DeviceControlEngine] 窄腰接口的完整实现：
 * 1. 拦截非物理操控类意图，直接返回 `INVALID_ARGUMENTS`；
 * 2. 强制通过 [PermitTokenVerifier] 校验并单次核销许可令牌（防伪造、防重放、防篡改、防漂移、防急停绕过）；
 * 3. 通过 [ControlChannelRouter] 编排无障碍主通道、辅助中文 IME 与可选 Shizuku 增强通道并统计耗时。
 */
class DeviceControlEngineImpl(
    private val permitTokenVerifier: PermitTokenVerifier,
    private val snapshotProvider: ControlSnapshotProvider,
    private val router: ControlChannelRouter,
    private val clock: ControlClock = SystemControlClock
) : DeviceControlEngine {

    override suspend fun execute(
        intent: ActionIntent,
        token: SafetyPermitToken
    ): ActionResult {
        val startedAtMs = clock.nowMs()

        if (isNonControlIntent(intent)) {
            return ActionResult(
                success = false,
                channelUsed = ControlChannel.ACCESSIBILITY,
                errorCode = ContractErrorCode.INVALID_ARGUMENTS.code,
                message = "Intent ${intent::class.simpleName} is not a device control action",
                durationMs = elapsedSince(startedAtMs)
            )
        }

        val snapshotContext = snapshotProvider.currentContext()
        val verification = permitTokenVerifier.verifyAndConsume(
            token = token,
            intent = intent,
            currentScreenHash = snapshotContext?.snapshot?.screenHash
        )
        if (verification is TokenVerificationOutcome.Rejected) {
            return ActionResult(
                success = false,
                channelUsed = ControlChannel.ACCESSIBILITY,
                errorCode = verification.errorCode.code,
                message = verification.reason,
                durationMs = elapsedSince(startedAtMs)
            )
        }

        val outcome = router.execute(intent, snapshotContext)
        return outcome.toActionResult(elapsedSince(startedAtMs))
    }

    private fun elapsedSince(startedAtMs: Long): Long =
        (clock.nowMs() - startedAtMs).coerceAtLeast(0L)
}
