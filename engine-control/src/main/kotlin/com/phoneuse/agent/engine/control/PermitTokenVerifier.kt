package com.phoneuse.agent.engine.control

import com.phoneuse.agent.contract.ActionIntent
import com.phoneuse.agent.contract.ContractErrorCode
import com.phoneuse.agent.contract.SafetyPermitToken

/**
 * 许可令牌核销判定结果，与 `:engine-safety` 解耦。
 */
sealed interface TokenVerificationOutcome {
    data object Valid : TokenVerificationOutcome
    data class Rejected(val errorCode: ContractErrorCode, val reason: String) : TokenVerificationOutcome
}

/**
 * 防绕过许可令牌核销接口：
 * `:engine-control` 严禁直接依赖 `:engine-safety`，由 `:app` 装配层将本接口桥接至 `PermitTokenManager`。
 * 在任何实际屏幕/系统动作执行前，必须先通过本接口完成一次性校验与消费。
 */
fun interface PermitTokenVerifier {
    suspend fun verifyAndConsume(
        token: SafetyPermitToken,
        intent: ActionIntent,
        currentScreenHash: String?
    ): TokenVerificationOutcome
}
