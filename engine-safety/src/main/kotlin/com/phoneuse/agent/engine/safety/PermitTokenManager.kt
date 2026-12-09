package com.phoneuse.agent.engine.safety

import com.phoneuse.agent.contract.ActionIntent
import com.phoneuse.agent.contract.ContractErrorCode
import com.phoneuse.agent.contract.SafetyPermitToken
import java.security.MessageDigest
import java.util.UUID

/**
 * 许可令牌核销结果。
 */
sealed interface PermitVerificationResult {
    data class Valid(val token: SafetyPermitToken) : PermitVerificationResult
    data class Rejected(val errorCode: ContractErrorCode, val reason: String) : PermitVerificationResult
}

/**
 * 一次性安全许可令牌管理器：
 * 绑定动作摘要、有效期限（默认 15,000ms）与单次消费标记，防止伪造、过期、动作替换或重放绕过。
 */
class PermitTokenManager(
    private val clock: SafetyClock = SystemSafetyClock,
    private val defaultTtlMs: Long = DEFAULT_TOKEN_TTL_MS
) {
    init {
        require(defaultTtlMs > 0L) { "defaultTtlMs must be positive, got $defaultTtlMs" }
    }

    private data class TokenRecord(
        val tokenId: String,
        val issuedAtMs: Long,
        val expiresAtMs: Long,
        val expectedScreenHash: String,
        val actionDigest: String,
        var consumed: Boolean = false,
        var invalidatedByEmergencyStop: Boolean = false
    )

    private val lock = Any()
    private val records = LinkedHashMap<String, TokenRecord>()

    /**
     * 为指定动作意图与屏幕状态签发一次性许可令牌。
     */
    fun issueToken(
        intent: ActionIntent,
        expectedScreenHash: String,
        ttlMs: Long = defaultTtlMs
    ): SafetyPermitToken {
        require(expectedScreenHash.isNotBlank()) { "expectedScreenHash must not be blank" }
        require(ttlMs > 0L) { "ttlMs must be positive, got $ttlMs" }

        val issuedAtMs = clock.nowMs()
        val tokenId = UUID.randomUUID().toString()
        val record = TokenRecord(
            tokenId = tokenId,
            issuedAtMs = issuedAtMs,
            expiresAtMs = issuedAtMs + ttlMs,
            expectedScreenHash = expectedScreenHash,
            actionDigest = computeActionDigest(intent)
        )
        synchronized(lock) {
            pruneOldConsumedRecordsIfNeeded()
            records[tokenId] = record
        }
        return SafetyPermitToken(
            tokenId = tokenId,
            issuedAtMs = issuedAtMs,
            expectedScreenHash = expectedScreenHash
        )
    }

    /**
     * 校验并单次核销许可令牌，供 `:engine-control` / `:engine-tools` 执行前调用。
     */
    fun verifyAndConsume(
        token: SafetyPermitToken,
        intent: ActionIntent,
        currentScreenHash: String? = null,
        isEmergencyStopped: Boolean = false
    ): PermitVerificationResult {
        if (isEmergencyStopped) {
            return PermitVerificationResult.Rejected(
                errorCode = ContractErrorCode.EMERGENCY_STOPPED,
                reason = "Emergency stop is active"
            )
        }

        val nowMs = clock.nowMs()
        val requestedDigest = computeActionDigest(intent)

        synchronized(lock) {
            val record = records[token.tokenId]
                ?: return PermitVerificationResult.Rejected(
                    errorCode = ContractErrorCode.INVALID_PERMIT_TOKEN,
                    reason = "Unknown or forged permit token: ${token.tokenId}"
                )

            if (record.invalidatedByEmergencyStop) {
                return PermitVerificationResult.Rejected(
                    errorCode = ContractErrorCode.EMERGENCY_STOPPED,
                    reason = "Permit token invalidated by emergency stop"
                )
            }

            if (record.consumed) {
                return PermitVerificationResult.Rejected(
                    errorCode = ContractErrorCode.INVALID_PERMIT_TOKEN,
                    reason = "Permit token already consumed: ${token.tokenId}"
                )
            }

            if (record.issuedAtMs != token.issuedAtMs || record.expectedScreenHash != token.expectedScreenHash) {
                return PermitVerificationResult.Rejected(
                    errorCode = ContractErrorCode.INVALID_PERMIT_TOKEN,
                    reason = "Permit token metadata mismatch"
                )
            }

            if (nowMs > record.expiresAtMs || nowMs < record.issuedAtMs) {
                return PermitVerificationResult.Rejected(
                    errorCode = ContractErrorCode.INVALID_PERMIT_TOKEN,
                    reason = "Permit token expired at ${record.expiresAtMs}, now=$nowMs"
                )
            }

            if (record.actionDigest != requestedDigest) {
                return PermitVerificationResult.Rejected(
                    errorCode = ContractErrorCode.INVALID_PERMIT_TOKEN,
                    reason = "Permit token action digest mismatch"
                )
            }

            if (currentScreenHash != null && currentScreenHash != record.expectedScreenHash) {
                return PermitVerificationResult.Rejected(
                    errorCode = ContractErrorCode.SCREEN_DRIFT,
                    reason = "Screen hash drifted: expected=${record.expectedScreenHash}, current=$currentScreenHash"
                )
            }

            record.consumed = true
            return PermitVerificationResult.Valid(token)
        }
    }

    /**
     * 作废全部未消费令牌；急停触发时调用。
     */
    fun invalidateAll(byEmergencyStop: Boolean = true) {
        synchronized(lock) {
            records.values.forEach { record ->
                if (!record.consumed) {
                    if (byEmergencyStop) {
                        record.invalidatedByEmergencyStop = true
                    } else {
                        record.consumed = true
                    }
                }
            }
        }
    }

    /**
     * 计算 [ActionIntent] 的确定性 SHA-256 摘要，确保令牌与具体动作参数绑定。
     */
    fun computeActionDigest(intent: ActionIntent): String {
        val canonical = when (intent) {
            is ActionIntent.Tap -> "Tap|${intent.nodeIndex}|${intent.normalizedX}|${intent.normalizedY}|${intent.reason}"
            is ActionIntent.LongPress -> "LongPress|${intent.nodeIndex}|${intent.normalizedX}|${intent.normalizedY}|${intent.durationMs}|${intent.reason}"
            is ActionIntent.Swipe -> "Swipe|${intent.direction}|${intent.startX}|${intent.startY}|${intent.endX}|${intent.endY}|${intent.durationMs}|${intent.reason}"
            is ActionIntent.InputText -> "InputText|${intent.nodeIndex}|${intent.text}|${intent.clearBeforeInput}|${intent.submitAfterInput}|${intent.reason}"
            is ActionIntent.KeyEvent -> "KeyEvent|${intent.keyCode}|${intent.reason}"
            is ActionIntent.LaunchApp -> "LaunchApp|${intent.packageName}|${intent.reason}"
            is ActionIntent.Wait -> "Wait|${intent.durationMs}|${intent.reason}"
            is ActionIntent.InvokeTool -> "InvokeTool|${intent.toolName}|${intent.argumentsJson}|${intent.reason}"
            is ActionIntent.ClipboardOp -> "ClipboardOp|${intent.action}|${intent.text}|${intent.reason}"
            is ActionIntent.SystemAction -> "SystemAction|${intent.action}|${intent.reason}"
            is ActionIntent.RequestVision -> "RequestVision|${intent.reason}"
            is ActionIntent.AskUserTakeover -> "AskUserTakeover|${intent.prompt}|${intent.reason}"
            is ActionIntent.Finish -> "Finish|${intent.summary}"
            is ActionIntent.Abort -> "Abort|${intent.reason}"
        }
        val digestBytes = MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(Charsets.UTF_8))
        return digestBytes.joinToString("") { "%02x".format(it) }
    }

    private fun pruneOldConsumedRecordsIfNeeded() {
        if (records.size < MAX_RETAINED_RECORDS) return
        val iterator = records.entries.iterator()
        while (iterator.hasNext() && records.size >= MAX_RETAINED_RECORDS) {
            val entry = iterator.next().value
            if (entry.consumed) {
                iterator.remove()
            }
        }
    }

    companion object {
        const val DEFAULT_TOKEN_TTL_MS: Long = 15_000L
        private const val MAX_RETAINED_RECORDS: Int = 512
    }
}
