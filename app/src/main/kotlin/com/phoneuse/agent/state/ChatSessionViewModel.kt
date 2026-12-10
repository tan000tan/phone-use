package com.phoneuse.agent.state

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.phoneuse.agent.contract.ModelProfile
import com.phoneuse.agent.contract.ModelRole
import com.phoneuse.agent.contract.SafetyMode
import com.phoneuse.agent.contract.TaskRunState
import com.phoneuse.agent.contract.TaskStatus
import com.phoneuse.agent.data.ChatMessageRecord
import com.phoneuse.agent.data.ChatSender
import com.phoneuse.agent.data.ChatSessionRecord
import com.phoneuse.agent.data.ChatTraceRecord
import com.phoneuse.agent.data.PresetSkillEntry
import com.phoneuse.agent.data.UiPreferences
import com.phoneuse.agent.di.PendingApprovalUiModel
import com.phoneuse.agent.di.PhoneUseAppContainer
import com.phoneuse.agent.engine.agent.AgentCheckpointCodec
import com.phoneuse.agent.engine.llm.ChatContentPart
import com.phoneuse.agent.engine.llm.ChatMessage
import com.phoneuse.agent.engine.llm.ChatRole
import com.phoneuse.agent.engine.llm.LlmChatRequest
import com.phoneuse.agent.engine.llm.LlmError
import com.phoneuse.agent.engine.llm.LlmStreamEvent
import com.phoneuse.agent.engine.llm.RoutedStreamEvent
import com.phoneuse.agent.engine.safety.UserApprovalDecision
import com.phoneuse.agent.service.InProcessAccessibilityBridge
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

data class ChatUiState(
    val sessions: List<ChatSessionRecord> = emptyList(),
    val activeSessionId: String? = null,
    val messages: List<ChatMessageRecord> = emptyList(),
    val plannerCandidates: List<ModelProfile> = emptyList(),
    val activePlannerModel: ModelProfile? = null,
    val safetyMode: SafetyMode = SafetyMode.AUTO,
    val pendingTurboConfirmation: Boolean = false,
    val taskRunState: TaskRunState = TaskRunState("idle", "idle", TaskStatus.IDLE, 0),
    val pendingApproval: PendingApprovalUiModel? = null,
    val isOverlayEnabled: Boolean = false,
    val streamingMessageId: String? = null,
    val errorMessage: String? = null,
    val enabledSkills: List<PresetSkillEntry> = emptyList(),
    val allSkills: List<PresetSkillEntry> = emptyList(),
    val uiPreferences: UiPreferences = UiPreferences(),
    val hasConfiguredStt: Boolean = false,
    val sttNoticeMessage: String? = null,
    val isAccessibilityConnected: Boolean = false
)

/**
 * 独立流式聊天与任务调度状态层 ViewModel：
 * 严格遵循 UI 隔离红线，仅向 M8b Compose 层暴露只读 [StateFlow] 与用例方法。
 */
class ChatSessionViewModel(
    private val container: PhoneUseAppContainer
) : ViewModel() {

    private val selectedSessionIdFlow = MutableStateFlow<String?>(null)
    private val selectedPlannerIdFlow = MutableStateFlow<String?>(null)
    private val pendingTurboConfirmationFlow = MutableStateFlow(false)
    private val streamingMessageIdFlow = MutableStateFlow<String?>(null)
    private val errorMessageFlow = MutableStateFlow<String?>(null)
    private val sttNoticeMessageFlow = MutableStateFlow<String?>(null)
    private val accessibilityRefreshTickFlow = MutableStateFlow(0)

    private val _uiState = MutableStateFlow(ChatUiState())
    val uiState: StateFlow<ChatUiState> = _uiState.asStateFlow()

    private var activeStreamJob: Job? = null
    private var activeTaskAssistantBinding: Pair<String, String>? = null

    init {
        observeStateSources()
        observeTraceEvents()
    }

    fun selectSession(sessionId: String) {
        selectedSessionIdFlow.value = sessionId
    }

    fun createNewSession(title: String = "新对话") {
        viewModelScope.launch {
            val session = container.chatSessionRepository.createSession(title)
            selectedSessionIdFlow.value = session.sessionId
        }
    }

    fun switchPlannerModel(profileId: String) {
        selectedPlannerIdFlow.value = profileId
    }

    fun requestSafetyModeChange(targetMode: SafetyMode) {
        if (targetMode == SafetyMode.TURBO &&
            container.appSettingsRepository.safetyPolicyFlow.value.mode != SafetyMode.TURBO
        ) {
            pendingTurboConfirmationFlow.value = true
            return
        }
        viewModelScope.launch {
            container.appSettingsRepository.updateSafetyMode(targetMode)
        }
    }

    fun confirmEnableTurbo() {
        pendingTurboConfirmationFlow.value = false
        viewModelScope.launch {
            container.appSettingsRepository.updateSafetyMode(SafetyMode.TURBO)
        }
    }

    fun dismissTurboConfirmation() {
        pendingTurboConfirmationFlow.value = false
    }

    fun sendChatMessage(content: String) {
        val trimmed = content.trim()
        if (trimmed.isEmpty()) return

        activeStreamJob?.cancel()
        errorMessageFlow.value = null

        activeStreamJob = viewModelScope.launch {
            val sessionId = ensureActiveSessionId(trimmed)
            val now = System.currentTimeMillis()
            container.chatSessionRepository.appendMessage(
                sessionId,
                ChatMessageRecord(
                    id = UUID.randomUUID().toString(),
                    sender = ChatSender.USER,
                    content = trimmed,
                    timestampMs = now
                )
            )

            val assistantId = UUID.randomUUID().toString()
            streamingMessageIdFlow.value = assistantId
            container.chatSessionRepository.appendMessage(
                sessionId,
                ChatMessageRecord(
                    id = assistantId,
                    sender = ChatSender.ASSISTANT,
                    content = "",
                    timestampMs = now + 1L,
                    isStreaming = true
                )
            )

            val providers = container.providerConfigRepository.providersFlow.value
            val models = prioritizeSelectedPlanner(container.providerConfigRepository.modelsFlow.value)
            if (!hasUsablePlanner(models, providers)) {
                container.chatSessionRepository.updateMessage(sessionId, assistantId) {
                    it.copy(
                        content = "尚未绑定主规划模型 PLANNER，请先点击下方「去配置模型」添加服务商并绑定 PLANNER。",
                        isStreaming = false
                    )
                }
                streamingMessageIdFlow.value = null
                return@launch
            }
            val historyMessages = buildLlmChatHistory(sessionId)

            val buffer = StringBuilder()
            try {
                container.modelRouter.streamChat(
                    role = ModelRole.PLANNER,
                    request = LlmChatRequest(messages = historyMessages),
                    profiles = models,
                    providers = providers
                ).collect { routed ->
                    if (routed is RoutedStreamEvent.StreamEvent) {
                        when (val event = routed.event) {
                            is LlmStreamEvent.ContentDelta -> {
                                buffer.append(event.text)
                                container.chatSessionRepository.updateMessage(sessionId, assistantId) {
                                    it.copy(content = buffer.toString(), isStreaming = true)
                                }
                            }
                            is LlmStreamEvent.Completed -> {
                                val finalText = event.fullContent.ifBlank { buffer.toString() }
                                container.chatSessionRepository.updateMessage(sessionId, assistantId) {
                                    it.copy(content = finalText, isStreaming = false)
                                }
                            }
                            is LlmStreamEvent.Failed -> {
                                val readableErr = formatLlmError(event.error)
                                errorMessageFlow.value = readableErr
                                container.chatSessionRepository.updateMessage(sessionId, assistantId) {
                                    it.copy(
                                        content = buffer.toString().ifBlank { "请求失败：$readableErr" },
                                        isStreaming = false
                                    )
                                }
                            }
                            is LlmStreamEvent.ReasoningDelta,
                            is LlmStreamEvent.Usage -> Unit
                        }
                    }
                }
            } finally {
                if (streamingMessageIdFlow.value == assistantId) {
                    streamingMessageIdFlow.value = null
                }
            }
        }
    }

    fun startAgentTask(goal: String) {
        val trimmed = goal.trim()
        if (trimmed.isEmpty()) return
        errorMessageFlow.value = null

        viewModelScope.launch {
            val sessionId = ensureActiveSessionId(trimmed)
            val now = System.currentTimeMillis()
            container.chatSessionRepository.appendMessage(
                sessionId,
                ChatMessageRecord(
                    id = UUID.randomUUID().toString(),
                    sender = ChatSender.USER,
                    content = trimmed,
                    timestampMs = now
                )
            )

            // 前置自检 1：必须已绑定可用的 PLANNER 主规划模型
            val providers = container.providerConfigRepository.providersFlow.value
            val models = container.providerConfigRepository.modelsFlow.value
            if (!hasUsablePlanner(models, providers)) {
                container.chatSessionRepository.appendMessage(
                    sessionId,
                    ChatMessageRecord(
                        id = UUID.randomUUID().toString(),
                        sender = ChatSender.ASSISTANT,
                        content = "尚未绑定主规划模型 PLANNER，无法启动端侧任务。请点击下方「去配置模型」添加服务商或绑定 PLANNER。",
                        timestampMs = now + 1L,
                        isStreaming = false
                    )
                )
                return@launch
            }

            // 前置自检 2：必须已开启并连接无障碍服务
            if (!container.isAccessibilityReady()) {
                container.chatSessionRepository.appendMessage(
                    sessionId,
                    ChatMessageRecord(
                        id = UUID.randomUUID().toString(),
                        sender = ChatSender.ASSISTANT,
                        content = "无障碍服务未开启或已断开，当前无法读屏与操控手机。请点击下方「去开启无障碍」完成授权后再试。",
                        timestampMs = now + 1L,
                        isStreaming = false
                    )
                )
                return@launch
            }

            val assistantMsgId = UUID.randomUUID().toString()
            activeTaskAssistantBinding = sessionId to assistantMsgId
            container.chatSessionRepository.appendMessage(
                sessionId,
                ChatMessageRecord(
                    id = assistantMsgId,
                    sender = ChatSender.ASSISTANT,
                    content = "正在执行端侧任务：$trimmed",
                    timestampMs = now + 1L,
                    isStreaming = true
                )
            )
            container.taskSessionController.start(
                taskId = sessionId,
                goal = trimmed,
                policy = container.appSettingsRepository.safetyPolicyFlow.value,
                activeSkills = container.appSettingsRepository.skillsFlow.value
                    .map { it.manifest }
                    .filter { it.enabled }
            )
        }
    }

    fun triggerSkill(skill: PresetSkillEntry) {
        startAgentTask(skill.defaultGoalTemplate)
    }

    fun setSkillEnabled(skillId: String, enabled: Boolean) {
        viewModelScope.launch {
            container.appSettingsRepository.setSkillEnabled(skillId, enabled)
        }
    }

    fun updateSkillMarkdown(skillId: String, markdownBody: String) {
        viewModelScope.launch {
            container.appSettingsRepository.updateSkillMarkdown(skillId, markdownBody)
        }
    }

    fun onSttTriggerReleased(cancelled: Boolean) {
        if (cancelled) {
            sttNoticeMessageFlow.value = null
            return
        }
        sttNoticeMessageFlow.value = if (_uiState.value.hasConfiguredStt) {
            "P0 阶段端侧语音录制将在 P1（M12）接入，请暂用文字或系统输入法语音转写。"
        } else {
            "尚未配置 STT 模型，且录音链路将在 P1（M12）接入，请先在「模型与安全设置」绑定 STT 或使用文本输入。"
        }
    }

    fun clearSttNotice() {
        sttNoticeMessageFlow.value = null
    }

    fun stopStreamingOrTask() {
        activeStreamJob?.cancel()
        streamingMessageIdFlow.value = null
        val status = container.taskSessionController.state.value.status
        if (status == TaskStatus.RUNNING || status == TaskStatus.WAITING_APPROVAL) {
            container.taskSessionController.emergencyStop("chat_stop_button")
        }
    }

    fun pauseTask() {
        viewModelScope.launch {
            container.taskSessionController.pause("用户主动暂停")
        }
    }

    fun resumeTask(supplementalInstruction: String? = null) {
        container.taskSessionController.resume(
            supplementalInstruction = supplementalInstruction,
            policy = container.appSettingsRepository.safetyPolicyFlow.value
        )
    }

    fun emergencyStop(source: String = "USER_EMERGENCY_STOP") {
        activeStreamJob?.cancel()
        streamingMessageIdFlow.value = null
        container.taskSessionController.emergencyStop(source)
    }

    fun resetEmergencyStop() {
        container.safetyGatekeeper.resetEmergencyStop()
    }

    fun approvePending(exemptCategoryForSession: Boolean = false) {
        val reqId = container.pendingApprovalFlow.value?.request?.requestId ?: return
        container.submitApprovalDecision(
            reqId,
            UserApprovalDecision.Approve(exemptCategoryForSession = exemptCategoryForSession)
        )
    }

    fun denyPending(reason: String = "用户在审批弹窗拒绝并暂停") {
        val reqId = container.pendingApprovalFlow.value?.request?.requestId ?: return
        container.submitApprovalDecision(reqId, UserApprovalDecision.Deny(reason))
    }

    fun takeoverPending(reason: String = "用户选择手动接管") {
        val reqId = container.pendingApprovalFlow.value?.request?.requestId ?: return
        container.submitApprovalDecision(reqId, UserApprovalDecision.Takeover(reason))
    }

    fun setOverlayEnabled(enabled: Boolean) {
        container.overlayStateStore.setOverlayEnabled(enabled)
    }

    fun clearError() {
        errorMessageFlow.value = null
    }

    fun refreshAccessibilityStatus() {
        accessibilityRefreshTickFlow.update { it + 1 }
    }

    private fun observeStateSources() {
        viewModelScope.launch {
            val baseFlow = combine(
                container.chatSessionRepository.sessionsFlow,
                selectedSessionIdFlow,
                container.providerConfigRepository.modelsFlow,
                selectedPlannerIdFlow,
                container.appSettingsRepository.safetyPolicyFlow
            ) { sessions, selectedSessionId, models, selectedPlannerId, policy ->
                val resolvedSessionId = selectedSessionId
                    ?.takeIf { id -> sessions.any { it.sessionId == id } }
                    ?: sessions.firstOrNull()?.sessionId
                val activeMessages = sessions.firstOrNull { it.sessionId == resolvedSessionId }?.messages.orEmpty()
                val planners = models.filter { it.role == ModelRole.PLANNER }.sortedByDescending { it.priority }
                val activePlanner = planners.firstOrNull { it.id == selectedPlannerId } ?: planners.firstOrNull()
                val hasStt = models.any { it.role == ModelRole.STT }
                BaseSlice(sessions, resolvedSessionId, activeMessages, planners, activePlanner, policy.mode, hasStt)
            }

            val runtimeFlow = combine(
                pendingTurboConfirmationFlow,
                container.taskSessionController.state,
                container.pendingApprovalFlow,
                container.overlayStateStore.state,
                streamingMessageIdFlow
            ) { pendingTurbo, taskState, pendingApproval, overlayState, streamingId ->
                RuntimeSlice(pendingTurbo, taskState, pendingApproval, overlayState.isOverlayEnabled, streamingId)
            }

            val extrasFlow = combine(
                container.appSettingsRepository.skillsFlow,
                container.appSettingsRepository.uiPreferencesFlow,
                errorMessageFlow,
                sttNoticeMessageFlow,
                combine(InProcessAccessibilityBridge.connectedFlow, accessibilityRefreshTickFlow) { bridged, _ ->
                    bridged || container.isAccessibilityReady()
                }
            ) { skills, prefs, err, sttNotice, a11yReady ->
                ExtrasSlice(skills, prefs, err, sttNotice, a11yReady)
            }

            combine(baseFlow, runtimeFlow, extrasFlow) { base, runtime, extras ->
                ChatUiState(
                    sessions = base.sessions,
                    activeSessionId = base.activeSessionId,
                    messages = base.messages,
                    plannerCandidates = base.planners,
                    activePlannerModel = base.activePlanner,
                    safetyMode = base.safetyMode,
                    pendingTurboConfirmation = runtime.pendingTurbo,
                    taskRunState = runtime.taskState,
                    pendingApproval = runtime.pendingApproval,
                    isOverlayEnabled = runtime.isOverlayEnabled,
                    streamingMessageId = runtime.streamingId,
                    errorMessage = extras.errorMessage,
                    enabledSkills = extras.skills.filter { it.manifest.enabled },
                    allSkills = extras.skills,
                    uiPreferences = extras.uiPreferences,
                    hasConfiguredStt = base.hasStt,
                    sttNoticeMessage = extras.sttNoticeMessage,
                    isAccessibilityConnected = extras.isAccessibilityConnected
                )
            }.collect { next ->
                _uiState.value = next
            }
        }
    }

    private fun observeTraceEvents() {
        viewModelScope.launch {
            container.traceEventsFlow.collect { event ->
                val binding = activeTaskAssistantBinding ?: return@collect
                val (sessionId, messageId) = binding
                if (sessionId == event.taskId) {
                    container.chatSessionRepository.appendTraceToMessage(
                        sessionId = sessionId,
                        messageId = messageId,
                        trace = ChatTraceRecord(
                            stepIndex = event.stepIndex,
                            phase = event.phase,
                            summary = event.summary,
                            decision = event.decision,
                            durationMs = event.durationMs,
                            timestampMs = event.timestampMs
                        )
                    )
                }
            }
        }
        viewModelScope.launch {
            container.taskSessionController.state.collect { taskState ->
                val binding = activeTaskAssistantBinding ?: return@collect
                val (sessionId, messageId) = binding
                if (sessionId == taskState.taskId) {
                    container.chatSessionRepository.updateSessionStatus(sessionId, taskState.status)
                    val finished = taskState.status == TaskStatus.COMPLETED ||
                        taskState.status == TaskStatus.FAILED ||
                        taskState.status == TaskStatus.STOPPED_BY_EMERGENCY
                    if (finished) {
                        val stopReason = taskState.checkpointJson?.let { raw ->
                            runCatching { AgentCheckpointCodec.decode(raw).lastStopReason }.getOrNull()
                        }?.takeIf { it.isNotBlank() }
                        container.chatSessionRepository.updateMessage(sessionId, messageId) { msg ->
                            val finalContent = when (taskState.status) {
                                TaskStatus.COMPLETED -> stopReason?.let { "任务已完成：$it" } ?: "任务已完成。"
                                TaskStatus.FAILED -> "任务执行失败：${stopReason ?: "未知原因，请展开下方轨迹查看详情"}"
                                TaskStatus.STOPPED_BY_EMERGENCY -> "任务已急停：${stopReason ?: "用户触发全局急停"}"
                                else -> msg.content
                            }
                            msg.copy(content = finalContent, isStreaming = false)
                        }
                    }
                }
            }
        }
    }

    private suspend fun ensureActiveSessionId(initialTitle: String): String {
        val current = selectedSessionIdFlow.value
        val existing = container.chatSessionRepository.sessionsFlow.value
        if (current != null && existing.any { it.sessionId == current }) {
            return current
        }
        val created = container.chatSessionRepository.createSession(title = initialTitle.take(24))
        selectedSessionIdFlow.value = created.sessionId
        return created.sessionId
    }

    private fun hasUsablePlanner(
        models: List<ModelProfile>,
        providers: List<com.phoneuse.agent.contract.ProviderConfig>
    ): Boolean {
        val enabledProviderIds = providers.filter { it.enabled }.map { it.id }.toSet()
        return models.any { it.role == ModelRole.PLANNER && it.providerId in enabledProviderIds && it.modelId.isNotBlank() }
    }

    private fun formatLlmError(error: LlmError): String = when (error) {
        is LlmError.HttpError -> when (error.statusCode) {
            401 -> "HTTP 401 API Key 无效（${error.message}）"
            403 -> "HTTP 403 拒绝访问（${error.message}）"
            404 -> "HTTP 404 接口路径或模型不存在"
            429 -> "HTTP 429 请求过于频繁或额度不足"
            else -> "HTTP ${error.statusCode}: ${error.message}"
        }
        is LlmError.NetworkError -> if (error.isTimeout) "网络超时：${error.message}" else "网络错误(${error.causeName})：${error.message}"
        is LlmError.InvalidConfig -> "配置无效：${error.message}"
        is LlmError.MissingCredential -> "缺少 API Key：${error.message}"
        is LlmError.ParseError -> "JSON 解析失败：${error.message}"
        is LlmError.NoRouteAvailable -> "未绑定 PLANNER 模型（${error.message}）"
    }

    private fun prioritizeSelectedPlanner(models: List<ModelProfile>): List<ModelProfile> {
        val selectedId = selectedPlannerIdFlow.value ?: return models
        return models.map { model ->
            if (model.id == selectedId) model.copy(priority = Int.MAX_VALUE) else model
        }
    }

    private fun buildLlmChatHistory(sessionId: String): List<ChatMessage> {
        val session = container.chatSessionRepository.sessionsFlow.value
            .firstOrNull { it.sessionId == sessionId }
        return session?.messages
            .orEmpty()
            .filter { it.content.isNotBlank() && !it.isStreaming }
            .map { msg ->
                val role = when (msg.sender) {
                    ChatSender.USER -> ChatRole.USER
                    ChatSender.ASSISTANT -> ChatRole.ASSISTANT
                    ChatSender.SYSTEM -> ChatRole.SYSTEM
                }
                ChatMessage(role = role, parts = listOf(ChatContentPart.Text(msg.content)))
            }
    }

    private data class BaseSlice(
        val sessions: List<ChatSessionRecord>,
        val activeSessionId: String?,
        val messages: List<ChatMessageRecord>,
        val planners: List<ModelProfile>,
        val activePlanner: ModelProfile?,
        val safetyMode: SafetyMode,
        val hasStt: Boolean
    )

    private data class ExtrasSlice(
        val skills: List<PresetSkillEntry>,
        val uiPreferences: UiPreferences,
        val errorMessage: String?,
        val sttNoticeMessage: String?,
        val isAccessibilityConnected: Boolean
    )

    fun deleteSession(sessionId: String) {
        viewModelScope.launch {
            container.chatSessionRepository.deleteSession(sessionId)
            if (selectedSessionIdFlow.value == sessionId) {
                selectedSessionIdFlow.value = null
            }
        }
    }

    private data class RuntimeSlice(
        val pendingTurbo: Boolean,
        val taskState: TaskRunState,
        val pendingApproval: PendingApprovalUiModel?,
        val isOverlayEnabled: Boolean,
        val streamingId: String?
    )
}
