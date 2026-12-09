package com.phoneuse.agent.data

import com.phoneuse.agent.contract.ActionCategory
import com.phoneuse.agent.contract.ModelProfile
import com.phoneuse.agent.contract.ModelRole
import com.phoneuse.agent.contract.ProviderConfig
import com.phoneuse.agent.contract.SafetyInvariants
import com.phoneuse.agent.contract.SafetyMode
import com.phoneuse.agent.contract.SafetyPolicy
import com.phoneuse.agent.contract.TaskStatus
import com.phoneuse.agent.contract.TracePhase
import kotlinx.serialization.Serializable

/**
 * 审批弹窗出现位置（对齐 UI_SPEC.md 第 4 页）。
 */
@Serializable
enum class ApprovalPopupPosition {
    BOTTOM_SHEET,
    CENTER_DIALOG
}

/**
 * 语音转文字（STT）触发方式（对齐 UI_SPEC.md 第 2/6 页）。
 */
@Serializable
enum class SttTriggerMode {
    HOLD_TO_TALK,
    TAP_WITH_VAD
}

/**
 * 物理急停按键手势配置（对齐 UI_SPEC.md 第 3/6 页）。
 */
@Serializable
enum class PhysicalStopGesture {
    VOLUME_DOWN_DOUBLE_PRESS,
    VOLUME_UP_DOUBLE_PRESS,
    DISABLED
}

/**
 * 应用主题模式（对齐 UI_SPEC.md Light/Dark OLED 规范）。
 */
@Serializable
enum class AppThemeMode {
    SYSTEM,
    LIGHT,
    DARK
}

/**
 * UI 与交互自定义偏好。
 */
@Serializable
data class UiPreferences(
    val approvalPopupPosition: ApprovalPopupPosition = ApprovalPopupPosition.BOTTOM_SHEET,
    val sttTriggerMode: SttTriggerMode = SttTriggerMode.HOLD_TO_TALK,
    val autoSendSttResult: Boolean = false,
    val physicalStopGesture: PhysicalStopGesture = PhysicalStopGesture.VOLUME_DOWN_DOUBLE_PRESS,
    val visualOverlayEnabled: Boolean = true,
    val autoSwitchOverlayOnTaskStart: Boolean = true,
    val autoCollapseOverlayOnTaskComplete: Boolean = true,
    val themeMode: AppThemeMode = AppThemeMode.SYSTEM
)

@Serializable
data class PersistedSafetyPolicy(
    val mode: SafetyMode = SafetyMode.AUTO,
    val approvalRequiredCategories: Set<ActionCategory> = SafetyPolicy().approvalRequiredCategories,
    val forbiddenPackages: Set<String> = emptySet(),
    val maxStepsPerTask: Int = 40,
    val requireReReadAfterApproval: Boolean = true
) {
    fun toContract(): SafetyPolicy = SafetyPolicy(
        mode = mode,
        approvalRequiredCategories = approvalRequiredCategories,
        forbiddenPackages = forbiddenPackages.filter { it.isNotBlank() }.toSet(),
        maxStepsPerTask = maxStepsPerTask.coerceIn(
            SafetyInvariants.MIN_STEPS_LIMIT,
            SafetyInvariants.MAX_STEPS_LIMIT
        ),
        requireReReadAfterApproval = requireReReadAfterApproval
    )

    companion object {
        fun fromContract(policy: SafetyPolicy): PersistedSafetyPolicy = PersistedSafetyPolicy(
            mode = policy.mode,
            approvalRequiredCategories = policy.approvalRequiredCategories,
            forbiddenPackages = policy.forbiddenPackages,
            maxStepsPerTask = policy.maxStepsPerTask,
            requireReReadAfterApproval = policy.requireReReadAfterApproval
        )
    }
}

@Serializable
data class AppSettingsData(
    val safetyPolicy: PersistedSafetyPolicy = PersistedSafetyPolicy(),
    val uiPreferences: UiPreferences = UiPreferences(),
    val disabledSkillIds: Set<String> = emptySet(),
    val customSkillBodies: Map<String, String> = emptyMap()
)

/**
 * 本地存储的 Provider DTO：严格仅存 `apiKeyAlias`，严禁落盘明文密钥。
 */
@Serializable
data class StoredProviderConfig(
    val id: String,
    val name: String,
    val baseUrl: String,
    val apiKeyAlias: String,
    val customHeaders: Map<String, String> = emptyMap(),
    val timeoutMs: Long = 30_000L,
    val enabled: Boolean = true
) {
    fun toContract(): ProviderConfig = ProviderConfig(
        id = id,
        name = name,
        baseUrl = baseUrl,
        apiKeyAlias = apiKeyAlias,
        customHeaders = customHeaders,
        timeoutMs = timeoutMs,
        enabled = enabled
    )

    companion object {
        fun fromContract(config: ProviderConfig): StoredProviderConfig = StoredProviderConfig(
            id = config.id,
            name = config.name,
            baseUrl = config.baseUrl,
            apiKeyAlias = config.apiKeyAlias,
            customHeaders = config.customHeaders,
            timeoutMs = config.timeoutMs,
            enabled = config.enabled
        )
    }
}

@Serializable
data class StoredModelProfile(
    val id: String,
    val providerId: String,
    val modelId: String,
    val role: ModelRole,
    val supportsVision: Boolean = false,
    val priority: Int = 0,
    val fallbackModelId: String? = null
) {
    fun toContract(): ModelProfile = ModelProfile(
        id = id,
        providerId = providerId,
        modelId = modelId,
        role = role,
        supportsVision = supportsVision,
        priority = priority,
        fallbackModelId = fallbackModelId
    )

    companion object {
        fun fromContract(profile: ModelProfile): StoredModelProfile = StoredModelProfile(
            id = profile.id,
            providerId = profile.providerId,
            modelId = profile.modelId,
            role = profile.role,
            supportsVision = profile.supportsVision,
            priority = profile.priority,
            fallbackModelId = profile.fallbackModelId
        )
    }
}

@Serializable
data class ProviderStoreData(
    val providers: List<StoredProviderConfig> = emptyList(),
    val models: List<StoredModelProfile> = emptyList()
)

@Serializable
data class ChatTraceRecord(
    val stepIndex: Int,
    val phase: TracePhase,
    val summary: String,
    val decision: String,
    val channelUsed: String = "AGENT",
    val durationMs: Long = 0L,
    val redactedReason: String? = null,
    val timestampMs: Long
)

@Serializable
enum class ChatSender {
    USER,
    ASSISTANT,
    SYSTEM
}

@Serializable
data class ChatMessageRecord(
    val id: String,
    val sender: ChatSender,
    val content: String,
    val timestampMs: Long,
    val isStreaming: Boolean = false,
    val traces: List<ChatTraceRecord> = emptyList()
)

@Serializable
data class ChatSessionRecord(
    val sessionId: String,
    val title: String,
    val createdAtMs: Long,
    val updatedAtMs: Long,
    val lastStatus: TaskStatus = TaskStatus.IDLE,
    val messages: List<ChatMessageRecord> = emptyList()
)

@Serializable
data class ChatSessionStoreData(
    val sessions: List<ChatSessionRecord> = emptyList()
)
