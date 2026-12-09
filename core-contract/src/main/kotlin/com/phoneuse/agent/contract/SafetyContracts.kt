package com.phoneuse.agent.contract

/**
 * 三档安全模式。
 */
enum class SafetyMode {
    READ_ONLY,
    AUTO,
    TURBO
}

/**
 * 风险等级。
 */
enum class RiskLevel {
    LOW,
    MEDIUM,
    HIGH,
    CRITICAL_FORBIDDEN
}

/**
 * 动作安全分类。
 */
enum class ActionCategory {
    READ_SCREEN,
    NAVIGATE_OR_SCROLL,
    TEXT_INPUT,
    SEND_SOCIAL_MESSAGE,
    FILE_MODIFY_OR_DELETE,
    SYSTEM_SETTING_CHANGE,
    FORM_SUBMIT_OR_CONFIRM,
    PERMISSION_OR_AUTH_DIALOG,
    APP_INSTALL_OR_UNINSTALL,
    PAYMENT_OR_TRANSFER,
    PASSWORD_OR_AUTH,
    VERIFICATION_CODE_READ
}

typealias RiskCategory = ActionCategory

/**
 * 安全契约全局不变量常量与校验辅助。
 */
object SafetyInvariants {
    const val MIN_STEPS_LIMIT: Int = 1
    const val MAX_STEPS_LIMIT: Int = 300

    /**
     * 绝对禁区类别集合：任何场景及会话临时免问授权均不得豁免。
     */
    val ABSOLUTE_FORBIDDEN_CATEGORIES: Set<ActionCategory> = setOf(
        ActionCategory.PAYMENT_OR_TRANSFER,
        ActionCategory.PASSWORD_OR_AUTH,
        ActionCategory.VERIFICATION_CODE_READ
    )

    fun isAbsoluteForbidden(category: ActionCategory): Boolean =
        category in ABSOLUTE_FORBIDDEN_CATEGORIES

    fun validateSessionExemptedCategories(categories: Set<RiskCategory>) {
        val forbidden = categories.intersect(ABSOLUTE_FORBIDDEN_CATEGORIES)
        require(forbidden.isEmpty()) {
            "Absolute forbidden categories cannot be exempted in session: $forbidden"
        }
    }
}

/**
 * 安全门禁策略配置契约。
 */
data class SafetyPolicy(
    val mode: SafetyMode = SafetyMode.AUTO,
    val approvalRequiredCategories: Set<ActionCategory> = setOf(
        ActionCategory.SEND_SOCIAL_MESSAGE,
        ActionCategory.FILE_MODIFY_OR_DELETE,
        ActionCategory.SYSTEM_SETTING_CHANGE,
        ActionCategory.FORM_SUBMIT_OR_CONFIRM,
        ActionCategory.PERMISSION_OR_AUTH_DIALOG,
        ActionCategory.APP_INSTALL_OR_UNINSTALL
    ),
    val forbiddenPackages: Set<String> = emptySet(),
    val maxStepsPerTask: Int = 40,
    val requireReReadAfterApproval: Boolean = true
) {
    init {
        require(maxStepsPerTask in SafetyInvariants.MIN_STEPS_LIMIT..SafetyInvariants.MAX_STEPS_LIMIT) {
            "SafetyPolicy.maxStepsPerTask must be within ${SafetyInvariants.MIN_STEPS_LIMIT}..${SafetyInvariants.MAX_STEPS_LIMIT}, got $maxStepsPerTask"
        }
        require(forbiddenPackages.all { it.isNotBlank() }) {
            "SafetyPolicy.forbiddenPackages must not contain blank package names"
        }
    }
}

/**
 * 安全门禁签发的一次性执行许可令牌。
 */
data class SafetyPermitToken(
    val tokenId: String,
    val issuedAtMs: Long,
    val expectedScreenHash: String
) {
    init {
        require(tokenId.isNotBlank()) { "SafetyPermitToken.tokenId must not be blank" }
        require(issuedAtMs >= 0L) { "SafetyPermitToken.issuedAtMs must be >= 0, got $issuedAtMs" }
        require(expectedScreenHash.isNotBlank()) {
            "SafetyPermitToken.expectedScreenHash must not be blank"
        }
    }
}

/**
 * 挂起等待用户审批的请求载荷。
 */
data class ApprovalRequest(
    val requestId: String,
    val intent: ActionIntent,
    val riskReason: String,
    val capturedScreenHash: String,
    val previewText: String
) {
    init {
        require(requestId.isNotBlank()) { "ApprovalRequest.requestId must not be blank" }
        require(riskReason.isNotBlank()) { "ApprovalRequest.riskReason must not be blank" }
        require(capturedScreenHash.isNotBlank()) {
            "ApprovalRequest.capturedScreenHash must not be blank"
        }
        require(previewText.isNotBlank()) { "ApprovalRequest.previewText must not be blank" }
    }
}

/**
 * 安全门禁裁决结果。
 */
sealed interface SafetyDecision {
    data class Allow(val token: SafetyPermitToken) : SafetyDecision
    data class RequireApproval(val request: ApprovalRequest) : SafetyDecision
    data class Deny(val reason: String) : SafetyDecision {
        init {
            require(reason.isNotBlank()) { "SafetyDecision.Deny.reason must not be blank" }
        }
    }
}
