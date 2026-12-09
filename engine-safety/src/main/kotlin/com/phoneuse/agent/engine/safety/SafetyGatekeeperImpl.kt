package com.phoneuse.agent.engine.safety

import com.phoneuse.agent.contract.ActionCategory
import com.phoneuse.agent.contract.ActionIntent
import com.phoneuse.agent.contract.ApprovalRequest
import com.phoneuse.agent.contract.ContractErrorCode
import com.phoneuse.agent.contract.SafetyDecision
import com.phoneuse.agent.contract.SafetyGatekeeper
import com.phoneuse.agent.contract.SafetyInvariants
import com.phoneuse.agent.contract.SafetyMode
import com.phoneuse.agent.contract.SafetyPolicy
import com.phoneuse.agent.contract.ScreenSnapshot
import java.util.UUID

/**
 * `:engine-safety` 核心实现类：
 * 实现 `:core-contract` 的 [SafetyGatekeeper] 窄腰接口，串联三档安全策略裁决、
 * 高危动作审批挂起协调、批准后重读屏防漂移校验、一次性许可令牌签发、
 * PII 隐私脱敏、全局屏幕控制锁与双通道急停状态机。
 */
class SafetyGatekeeperImpl(
    initialPolicy: SafetyPolicy = SafetyPolicy(),
    private val classifier: ActionCategoryClassifier = ActionCategoryClassifier(),
    private val toolLookup: ToolMetadataLookup = ToolMetadataLookup { null },
    private val clock: SafetyClock = SystemSafetyClock,
    val permitTokenManager: PermitTokenManager = PermitTokenManager(clock = clock),
    val approvalCoordinator: ApprovalCoordinator = ApprovalCoordinator(),
    val controlLock: ScreenControlLock = ScreenControlLock(),
    emergencyStopController: EmergencyStopController? = null,
    val piiRedactor: PiiRedactor = PiiRedactor()
) : SafetyGatekeeper {

    val emergencyStopController: EmergencyStopController = emergencyStopController ?: EmergencyStopController(
        clock = clock,
        controlLock = controlLock,
        approvalCoordinator = approvalCoordinator,
        permitTokenManager = permitTokenManager
    )

    private val policyLock = Any()
    private var policy: SafetyPolicy = initialPolicy
    private var maxStepsOverride: Int? = null
    private val sessionExemptedCategories = LinkedHashSet<ActionCategory>()

    init {
        controlLock.bindEmergencyCheck { this.emergencyStopController.isEmergencyStopped() }
        this.emergencyStopController.bindDependencies(
            controlLock = controlLock,
            approvalCoordinator = approvalCoordinator,
            permitTokenManager = permitTokenManager
        )
        approvalCoordinator.onCategoryExempted = { category ->
            addSessionExemption(category)
        }
    }

    fun currentPolicy(): SafetyPolicy = synchronized(policyLock) { policy }

    fun updatePolicy(newPolicy: SafetyPolicy) {
        synchronized(policyLock) {
            policy = newPolicy
        }
    }

    fun setMaxStepsOverride(limit: Int?) {
        if (limit != null) {
            require(limit in SafetyInvariants.MIN_STEPS_LIMIT..SafetyInvariants.MAX_STEPS_LIMIT) {
                "maxStepsOverride must be within ${SafetyInvariants.MIN_STEPS_LIMIT}..${SafetyInvariants.MAX_STEPS_LIMIT}, got $limit"
            }
        }
        synchronized(policyLock) {
            maxStepsOverride = limit
        }
    }

    /**
     * 为当前任务添加非绝对禁区类目的会话免问授权；若尝试豁免绝对禁区将立即抛出异常。
     */
    fun addSessionExemption(category: ActionCategory) {
        SafetyInvariants.validateSessionExemptedCategories(setOf(category))
        synchronized(policyLock) {
            sessionExemptedCategories.add(category)
        }
    }

    fun exemptedCategories(): Set<ActionCategory> = synchronized(policyLock) {
        sessionExemptedCategories.toSet()
    }

    fun clearSessionExemptions() {
        synchronized(policyLock) {
            sessionExemptedCategories.clear()
        }
    }

    override suspend fun evaluate(
        intent: ActionIntent,
        snapshot: ScreenSnapshot,
        stepCount: Int
    ): SafetyDecision {
        if (isEmergencyStopped()) {
            return deny(ContractErrorCode.EMERGENCY_STOPPED, "Emergency stop is active")
        }

        val currentPolicy: SafetyPolicy
        val effectiveMaxSteps: Int
        val exemptedSnapshot: Set<ActionCategory>
        synchronized(policyLock) {
            currentPolicy = policy
            effectiveMaxSteps = maxStepsOverride ?: policy.maxStepsPerTask
            exemptedSnapshot = sessionExemptedCategories.toSet()
        }

        if (stepCount < 0 || stepCount >= effectiveMaxSteps) {
            return deny(
                ContractErrorCode.STEP_LIMIT_EXCEEDED,
                "Step count $stepCount reached limit $effectiveMaxSteps"
            )
        }

        val isExitOrTakeover = isExitOrTakeoverIntent(intent)

        if (!isExitOrTakeover && isForbiddenPackageHit(intent, snapshot, currentPolicy.forbiddenPackages)) {
            return deny(
                ContractErrorCode.FORBIDDEN_CATEGORY,
                "Package is blocked by forbiddenPackages policy"
            )
        }

        if (!isExitOrTakeover && snapshot.isSecureFlag) {
            return deny(
                ContractErrorCode.SECURE_FLAG_BLOCKED,
                "Window has FLAG_SECURE enabled; automated control blocked"
            )
        }

        val classification = classifier.classify(intent, snapshot, toolLookup)
        if (SafetyInvariants.isAbsoluteForbidden(classification.category)) {
            return deny(
                ContractErrorCode.FORBIDDEN_CATEGORY,
                "Absolute forbidden category ${classification.category}: ${classification.reason}"
            )
        }

        return when (currentPolicy.mode) {
            SafetyMode.READ_ONLY -> evaluateReadOnly(intent, snapshot)
            SafetyMode.AUTO -> evaluateAuto(intent, snapshot, classification, currentPolicy, exemptedSnapshot)
            SafetyMode.TURBO -> SafetyDecision.Allow(
                permitTokenManager.issueToken(intent, snapshot.screenHash)
            )
        }
    }

    override suspend fun verifyPostApproval(
        request: ApprovalRequest,
        currentSnapshot: ScreenSnapshot
    ): SafetyDecision {
        if (isEmergencyStopped()) {
            return deny(ContractErrorCode.EMERGENCY_STOPPED, "Emergency stop is active")
        }

        when (val check = approvalCoordinator.consumeApprovedRequest(request.requestId)) {
            PostApprovalCheck.AlreadyConsumed -> return deny(
                ContractErrorCode.INVALID_PERMIT_TOKEN,
                "Approval request ${request.requestId} was already consumed"
            )
            is PostApprovalCheck.NotApproved -> return deny(check.errorCode, check.reason)
            PostApprovalCheck.Approved,
            PostApprovalCheck.Unregistered -> Unit
        }

        val currentPolicy = synchronized(policyLock) { policy }
        if (currentPolicy.requireReReadAfterApproval && currentSnapshot.screenHash != request.capturedScreenHash) {
            return deny(
                ContractErrorCode.SCREEN_DRIFT,
                "Screen drifted after approval: expected=${request.capturedScreenHash}, current=${currentSnapshot.screenHash}"
            )
        }

        val isExitOrTakeover = isExitOrTakeoverIntent(request.intent)
        if (!isExitOrTakeover && isForbiddenPackageHit(request.intent, currentSnapshot, currentPolicy.forbiddenPackages)) {
            return deny(
                ContractErrorCode.FORBIDDEN_CATEGORY,
                "Post-approval screen entered forbidden package"
            )
        }

        if (!isExitOrTakeover && currentSnapshot.isSecureFlag) {
            return deny(
                ContractErrorCode.SECURE_FLAG_BLOCKED,
                "Post-approval screen has FLAG_SECURE enabled"
            )
        }

        val classification = classifier.classify(request.intent, currentSnapshot, toolLookup)
        if (SafetyInvariants.isAbsoluteForbidden(classification.category)) {
            return deny(
                ContractErrorCode.FORBIDDEN_CATEGORY,
                "Post-approval check hit absolute forbidden category ${classification.category}"
            )
        }

        val token = permitTokenManager.issueToken(request.intent, currentSnapshot.screenHash)
        return SafetyDecision.Allow(token)
    }

    override fun triggerEmergencyStop(source: String) {
        emergencyStopController.triggerEmergencyStop(source)
    }

    override fun isEmergencyStopped(): Boolean = emergencyStopController.isEmergencyStopped()

    override fun resetEmergencyStop() {
        emergencyStopController.resetEmergencyStop()
    }

    private fun evaluateReadOnly(
        intent: ActionIntent,
        snapshot: ScreenSnapshot
    ): SafetyDecision {
        val allowed = when (intent) {
            is ActionIntent.Wait,
            is ActionIntent.RequestVision,
            is ActionIntent.Finish,
            is ActionIntent.Abort,
            is ActionIntent.AskUserTakeover -> true
            is ActionIntent.InvokeTool -> toolLookup.findTool(intent.toolName)?.isReadOnly == true
            else -> false
        }
        return if (allowed) {
            SafetyDecision.Allow(permitTokenManager.issueToken(intent, snapshot.screenHash))
        } else {
            deny(
                ContractErrorCode.FORBIDDEN_CATEGORY,
                "Action ${intent::class.simpleName} is denied in READ_ONLY mode"
            )
        }
    }

    private fun evaluateAuto(
        intent: ActionIntent,
        snapshot: ScreenSnapshot,
        classification: ClassificationResult,
        currentPolicy: SafetyPolicy,
        exemptedSnapshot: Set<ActionCategory>
    ): SafetyDecision {
        val requiresApproval =
            (classification.category in currentPolicy.approvalRequiredCategories &&
                classification.category !in exemptedSnapshot) ||
                (intent is ActionIntent.InvokeTool && classification.isUnknownTool)

        if (!requiresApproval) {
            return SafetyDecision.Allow(permitTokenManager.issueToken(intent, snapshot.screenHash))
        }

        val request = ApprovalRequest(
            requestId = UUID.randomUUID().toString(),
            intent = intent,
            riskReason = "${classification.category.name}: ${classification.reason}",
            capturedScreenHash = snapshot.screenHash,
            previewText = buildPreviewText(intent, snapshot)
        )
        approvalCoordinator.registerRequest(request, classification.category)
        return SafetyDecision.RequireApproval(request)
    }

    private fun buildPreviewText(intent: ActionIntent, snapshot: ScreenSnapshot): String {
        val rawPreview = when (intent) {
            is ActionIntent.Tap -> "Tap(${intent.reason}) on ${snapshot.packageName}"
            is ActionIntent.LongPress -> "LongPress(${intent.reason}) on ${snapshot.packageName}"
            is ActionIntent.InputText -> "InputText('${intent.text}', ${intent.reason}) on ${snapshot.packageName}"
            is ActionIntent.InvokeTool -> "InvokeTool(${intent.toolName}, ${intent.reason})"
            is ActionIntent.LaunchApp -> "LaunchApp(${intent.packageName}, ${intent.reason})"
            is ActionIntent.Swipe -> "Swipe(${intent.direction ?: "coords"}, ${intent.reason})"
            is ActionIntent.KeyEvent -> "KeyEvent(${intent.keyCode}, ${intent.reason})"
            is ActionIntent.ClipboardOp -> "ClipboardOp(${intent.action}, ${intent.reason})"
            is ActionIntent.SystemAction -> "SystemAction(${intent.action}, ${intent.reason})"
            is ActionIntent.Wait -> "Wait(${intent.durationMs}ms)"
            is ActionIntent.RequestVision -> "RequestVision(${intent.reason})"
            is ActionIntent.AskUserTakeover -> "AskUserTakeover(${intent.prompt})"
            is ActionIntent.Finish -> "Finish(${intent.summary})"
            is ActionIntent.Abort -> "Abort(${intent.reason})"
        }
        return piiRedactor.redactText(rawPreview).ifBlank { intent::class.simpleName ?: "Action" }
    }

    private fun isExitOrTakeoverIntent(intent: ActionIntent): Boolean =
        intent is ActionIntent.Abort ||
            intent is ActionIntent.Finish ||
            intent is ActionIntent.AskUserTakeover

    private fun isForbiddenPackageHit(
        intent: ActionIntent,
        snapshot: ScreenSnapshot,
        forbiddenPackages: Set<String>
    ): Boolean {
        if (forbiddenPackages.isEmpty()) return false
        if (snapshot.packageName in forbiddenPackages) return true
        if (intent is ActionIntent.LaunchApp && intent.packageName in forbiddenPackages) return true
        return false
    }

    private fun deny(errorCode: ContractErrorCode, detail: String): SafetyDecision.Deny =
        SafetyDecision.Deny("${errorCode.code}: $detail")
}
