package com.phoneuse.agent.contract

/**
 * 窄腰接口 1：屏幕感知与端侧 SoM 标注引擎。
 */
interface ScreenPerceptionEngine {
    suspend fun captureSnapshot(includeSoMAnnotation: Boolean = false): ScreenSnapshot
}

/**
 * 窄腰接口 2：独立安全门禁裁决、防漂移重校验与急停状态机。
 */
interface SafetyGatekeeper {
    suspend fun evaluate(intent: ActionIntent, snapshot: ScreenSnapshot, stepCount: Int): SafetyDecision
    suspend fun verifyPostApproval(request: ApprovalRequest, currentSnapshot: ScreenSnapshot): SafetyDecision
    fun triggerEmergencyStop(source: String)
    fun isEmergencyStopped(): Boolean
    fun resetEmergencyStop()
}

/**
 * 窄腰接口 3：设备操控执行引擎（无障碍 / Shizuku / IME / CDP）。
 */
interface DeviceControlEngine {
    suspend fun execute(intent: ActionIntent, token: SafetyPermitToken): ActionResult
}

/**
 * 窄腰接口 4：统一工具注册与调度中心。
 */
interface ToolRegistry {
    fun listTools(readOnlyOnly: Boolean = false): List<ToolSchema>
    suspend fun invoke(toolName: String, argumentsJson: String, token: SafetyPermitToken): ActionResult
}
