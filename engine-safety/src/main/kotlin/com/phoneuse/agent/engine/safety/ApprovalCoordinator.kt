package com.phoneuse.agent.engine.safety

import com.phoneuse.agent.contract.ActionCategory
import com.phoneuse.agent.contract.ApprovalRequest
import com.phoneuse.agent.contract.ContractErrorCode
import com.phoneuse.agent.contract.SafetyInvariants
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 审批挂起最终状态枚举。
 */
enum class ApprovalResolutionStatus {
    APPROVED,
    DENIED,
    TAKEOVER_REQUESTED,
    TIMEOUT,
    CANCELLED_BY_EMERGENCY_STOP
}

/**
 * 用户对高危动作审批弹窗的交互决策。
 */
sealed interface UserApprovalDecision {
    data class Approve(val exemptCategoryForSession: Boolean = false) : UserApprovalDecision
    data class Deny(val reason: String = "User denied approval") : UserApprovalDecision
    data class Takeover(val reason: String = "User chose manual takeover") : UserApprovalDecision
}

/**
 * 挂起审批等待结果。
 */
sealed interface ApprovalOutcome {
    data class Approved(
        val requestId: String,
        val exemptedCategory: ActionCategory? = null
    ) : ApprovalOutcome

    data class Rejected(
        val requestId: String,
        val errorCode: ContractErrorCode,
        val status: ApprovalResolutionStatus,
        val reason: String
    ) : ApprovalOutcome
}

internal sealed interface PostApprovalCheck {
    data object Approved : PostApprovalCheck
    data object Unregistered : PostApprovalCheck
    data object AlreadyConsumed : PostApprovalCheck
    data class NotApproved(val errorCode: ContractErrorCode, val reason: String) : PostApprovalCheck
}

/**
 * 高危审批挂起协调器：
 * 管理挂起中的审批请求、支持可配置超时自动拒绝（默认 60,000ms）、
 * 非绝对禁区同类目会话豁免，以及急停时毫秒级中断全部挂起请求。
 */
class ApprovalCoordinator(
    private val defaultTimeoutMs: Long = DEFAULT_APPROVAL_TIMEOUT_MS
) {
    init {
        require(defaultTimeoutMs > 0L) { "defaultTimeoutMs must be positive, got $defaultTimeoutMs" }
    }

    private data class PendingApprovalRecord(
        val request: ApprovalRequest,
        val category: ActionCategory,
        val deferred: CompletableDeferred<ApprovalOutcome>,
        var status: ApprovalResolutionStatus? = null,
        var postApprovalConsumed: Boolean = false
    )

    private val stateLock = Any()
    private val records = LinkedHashMap<String, PendingApprovalRecord>()
    private val standaloneConsumedRequestIds = HashSet<String>()

    @Volatile
    internal var onCategoryExempted: ((ActionCategory) -> Unit)? = null

    /**
     * 登记高危动作审批请求，供后续挂起等待或用户提交决策。
     */
    fun registerRequest(request: ApprovalRequest, category: ActionCategory) {
        synchronized(stateLock) {
            if (!records.containsKey(request.requestId)) {
                records[request.requestId] = PendingApprovalRecord(
                    request = request,
                    category = category,
                    deferred = CompletableDeferred()
                )
            }
        }
    }

    /**
     * 判定某动作类目是否允许在审批弹窗展示“本任务内同类动作不再询问”勾选框。
     * 绝对禁区类目永远返回 false。
     */
    fun canAllowSessionExemption(category: ActionCategory): Boolean =
        !SafetyInvariants.isAbsoluteForbidden(category)

    /**
     * 挂起等待指定 [requestId] 的审批结果，超时未响应自动拒绝并返回 [ContractErrorCode.APPROVAL_TIMEOUT]。
     */
    suspend fun awaitApproval(
        requestId: String,
        timeoutMs: Long = defaultTimeoutMs
    ): ApprovalOutcome {
        require(timeoutMs > 0L) { "timeoutMs must be positive, got $timeoutMs" }

        val deferred = synchronized(stateLock) {
            records[requestId]?.deferred
        } ?: return ApprovalOutcome.Rejected(
            requestId = requestId,
            errorCode = ContractErrorCode.APPROVAL_DENIED,
            status = ApprovalResolutionStatus.DENIED,
            reason = "${ContractErrorCode.APPROVAL_DENIED.code}: Unknown approval request $requestId"
        )

        val result = withTimeoutOrNull(timeoutMs) {
            deferred.await()
        }
        if (result != null) {
            return result
        }

        val timeoutOutcome = ApprovalOutcome.Rejected(
            requestId = requestId,
            errorCode = ContractErrorCode.APPROVAL_TIMEOUT,
            status = ApprovalResolutionStatus.TIMEOUT,
            reason = "${ContractErrorCode.APPROVAL_TIMEOUT.code}: Approval timed out after ${timeoutMs}ms"
        )
        synchronized(stateLock) {
            val record = records[requestId]
            if (record != null && record.status == null) {
                record.status = ApprovalResolutionStatus.TIMEOUT
                record.deferred.complete(timeoutOutcome)
            }
        }
        return timeoutOutcome
    }

    /**
     * 提交用户对挂起审批的交互决策。
     * 若请求已结束（超时、重复提交或已被急停中断），返回 false。
     */
    fun submitDecision(requestId: String, decision: UserApprovalDecision): Boolean {
        var exemptedToNotify: ActionCategory? = null
        val outcome: ApprovalOutcome
        val deferredToComplete: CompletableDeferred<ApprovalOutcome>

        synchronized(stateLock) {
            val record = records[requestId] ?: return false
            if (record.status != null) return false

            when (decision) {
                is UserApprovalDecision.Approve -> {
                    if (SafetyInvariants.isAbsoluteForbidden(record.category)) {
                        record.status = ApprovalResolutionStatus.DENIED
                        outcome = ApprovalOutcome.Rejected(
                            requestId = requestId,
                            errorCode = ContractErrorCode.FORBIDDEN_CATEGORY,
                            status = ApprovalResolutionStatus.DENIED,
                            reason = "${ContractErrorCode.FORBIDDEN_CATEGORY.code}: Absolute forbidden category ${record.category} cannot be approved"
                        )
                    } else {
                        val exempted = if (decision.exemptCategoryForSession && canAllowSessionExemption(record.category)) {
                            record.category
                        } else {
                            null
                        }
                        exemptedToNotify = exempted
                        record.status = ApprovalResolutionStatus.APPROVED
                        outcome = ApprovalOutcome.Approved(
                            requestId = requestId,
                            exemptedCategory = exempted
                        )
                    }
                }

                is UserApprovalDecision.Deny -> {
                    record.status = ApprovalResolutionStatus.DENIED
                    outcome = ApprovalOutcome.Rejected(
                        requestId = requestId,
                        errorCode = ContractErrorCode.APPROVAL_DENIED,
                        status = ApprovalResolutionStatus.DENIED,
                        reason = "${ContractErrorCode.APPROVAL_DENIED.code}: ${decision.reason}"
                    )
                }

                is UserApprovalDecision.Takeover -> {
                    record.status = ApprovalResolutionStatus.TAKEOVER_REQUESTED
                    outcome = ApprovalOutcome.Rejected(
                        requestId = requestId,
                        errorCode = ContractErrorCode.APPROVAL_DENIED,
                        status = ApprovalResolutionStatus.TAKEOVER_REQUESTED,
                        reason = "${ContractErrorCode.APPROVAL_DENIED.code}: ${decision.reason}"
                    )
                }
            }
            deferredToComplete = record.deferred
        }

        exemptedToNotify?.let { category ->
            onCategoryExempted?.invoke(category)
        }
        deferredToComplete.complete(outcome)
        return true
    }

    /**
     * 急停触发时立刻中断所有尚在挂起等待的审批请求。
     */
    fun cancelAllForEmergencyStop(source: String) {
        val toComplete = ArrayList<Pair<CompletableDeferred<ApprovalOutcome>, ApprovalOutcome>>()
        synchronized(stateLock) {
            records.values.forEach { record ->
                if (record.status == null) {
                    record.status = ApprovalResolutionStatus.CANCELLED_BY_EMERGENCY_STOP
                    val outcome = ApprovalOutcome.Rejected(
                        requestId = record.request.requestId,
                        errorCode = ContractErrorCode.EMERGENCY_STOPPED,
                        status = ApprovalResolutionStatus.CANCELLED_BY_EMERGENCY_STOP,
                        reason = "${ContractErrorCode.EMERGENCY_STOPPED.code}: Cancelled by emergency stop ($source)"
                    )
                    toComplete += record.deferred to outcome
                }
            }
        }
        toComplete.forEach { (deferred, outcome) ->
            deferred.complete(outcome)
        }
    }

    internal fun consumeApprovedRequest(requestId: String): PostApprovalCheck {
        synchronized(stateLock) {
            val record = records[requestId]
            if (record == null) {
                return if (standaloneConsumedRequestIds.add(requestId)) {
                    PostApprovalCheck.Unregistered
                } else {
                    PostApprovalCheck.AlreadyConsumed
                }
            }
            if (record.postApprovalConsumed) {
                return PostApprovalCheck.AlreadyConsumed
            }
            return when (record.status) {
                ApprovalResolutionStatus.APPROVED -> {
                    record.postApprovalConsumed = true
                    PostApprovalCheck.Approved
                }
                null -> PostApprovalCheck.NotApproved(
                    errorCode = ContractErrorCode.APPROVAL_REQUIRED,
                    reason = "Approval request $requestId is still pending"
                )
                ApprovalResolutionStatus.TIMEOUT -> PostApprovalCheck.NotApproved(
                    errorCode = ContractErrorCode.APPROVAL_TIMEOUT,
                    reason = "Approval request $requestId timed out"
                )
                ApprovalResolutionStatus.CANCELLED_BY_EMERGENCY_STOP -> PostApprovalCheck.NotApproved(
                    errorCode = ContractErrorCode.EMERGENCY_STOPPED,
                    reason = "Approval request $requestId cancelled by emergency stop"
                )
                ApprovalResolutionStatus.DENIED,
                ApprovalResolutionStatus.TAKEOVER_REQUESTED -> PostApprovalCheck.NotApproved(
                    errorCode = ContractErrorCode.APPROVAL_DENIED,
                    reason = "Approval request $requestId was not approved (${record.status})"
                )
            }
        }
    }

    companion object {
        const val DEFAULT_APPROVAL_TIMEOUT_MS: Long = 60_000L
    }
}
