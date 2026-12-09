package com.phoneuse.agent.di

import android.content.Context
import com.phoneuse.agent.contract.ActionCategory
import com.phoneuse.agent.contract.ActionIntent
import com.phoneuse.agent.contract.ActionResult
import com.phoneuse.agent.contract.ApprovalRequest
import com.phoneuse.agent.contract.ContractErrorCode
import com.phoneuse.agent.contract.ControlChannel
import com.phoneuse.agent.contract.DeviceControlEngine
import com.phoneuse.agent.contract.ExecutionTraceEvent
import com.phoneuse.agent.contract.SafetyInvariants
import com.phoneuse.agent.contract.SafetyPermitToken
import com.phoneuse.agent.contract.ScreenPerceptionEngine
import com.phoneuse.agent.contract.ScreenSnapshot
import com.phoneuse.agent.contract.TaskRunState
import com.phoneuse.agent.contract.ToolRegistry
import com.phoneuse.agent.contract.ToolSchema
import com.phoneuse.agent.data.AppSettingsRepository
import com.phoneuse.agent.data.ChatSessionRepository
import com.phoneuse.agent.data.ProviderConfigRepository
import com.phoneuse.agent.device.DevicePermissionInspector
import com.phoneuse.agent.device.RomSettingsNavigator
import com.phoneuse.agent.engine.agent.AgentEventSink
import com.phoneuse.agent.engine.agent.AgentLlmPort
import com.phoneuse.agent.engine.agent.AgentLlmRequest
import com.phoneuse.agent.engine.agent.AgentMessageRole
import com.phoneuse.agent.engine.agent.AgentOrchestrator
import com.phoneuse.agent.engine.agent.ApprovalOutcome as AgentApprovalOutcome
import com.phoneuse.agent.engine.agent.ApprovalPromptPort
import com.phoneuse.agent.engine.agent.InMemoryToolPermitGuard
import com.phoneuse.agent.engine.agent.PackageSkillMatcher
import com.phoneuse.agent.engine.agent.PermitCheckResult
import com.phoneuse.agent.engine.agent.TaskSessionController
import com.phoneuse.agent.engine.agent.ToolPermitGuardPort
import com.phoneuse.agent.engine.control.AccessibilityBackend
import com.phoneuse.agent.engine.control.AccessibilityControlChannel
import com.phoneuse.agent.engine.control.AndroidAccessibilityBackend
import com.phoneuse.agent.engine.control.ControlChannelRouter
import com.phoneuse.agent.engine.control.ControlSnapshotContext
import com.phoneuse.agent.engine.control.ControlSnapshotProvider
import com.phoneuse.agent.engine.control.DeviceControlEngineImpl
import com.phoneuse.agent.engine.control.ImeBridgeChannel
import com.phoneuse.agent.engine.control.ImeInputTarget
import com.phoneuse.agent.engine.control.InProcessImeRegistry
import com.phoneuse.agent.engine.control.NoOpShizukuBridge
import com.phoneuse.agent.engine.control.PermitTokenVerifier
import com.phoneuse.agent.engine.control.ScreenGeometry
import com.phoneuse.agent.engine.control.ShizukuBridge
import com.phoneuse.agent.engine.control.ShizukuControlChannel
import com.phoneuse.agent.engine.control.TokenVerificationOutcome
import com.phoneuse.agent.engine.llm.AndroidKeystoreStorageBackend
import com.phoneuse.agent.engine.llm.ChatContentPart
import com.phoneuse.agent.engine.llm.ChatMessage
import com.phoneuse.agent.engine.llm.ChatRole
import com.phoneuse.agent.engine.llm.CredentialVault
import com.phoneuse.agent.engine.llm.LlmChatRequest
import com.phoneuse.agent.engine.llm.LlmClient
import com.phoneuse.agent.engine.llm.LlmError
import com.phoneuse.agent.engine.llm.LlmOutcome
import com.phoneuse.agent.engine.llm.ModelRouter
import com.phoneuse.agent.engine.llm.OpenAiCompatibleClient
import com.phoneuse.agent.engine.llm.TinkCredentialVault
import com.phoneuse.agent.engine.perception.AccessibilityTreeSource
import com.phoneuse.agent.engine.perception.AndroidCanvasSomRenderer
import com.phoneuse.agent.engine.perception.RawWindowSnapshot
import com.phoneuse.agent.engine.perception.ScreenCaptureSource
import com.phoneuse.agent.engine.perception.ScreenPerceptionEngineImpl
import com.phoneuse.agent.engine.perception.SomRenderer
import com.phoneuse.agent.engine.safety.ApprovalOutcome as SafetyApprovalOutcome
import com.phoneuse.agent.engine.safety.PermitVerificationResult
import com.phoneuse.agent.engine.safety.SafetyGatekeeperImpl
import com.phoneuse.agent.engine.safety.ToolMetadataLookup
import com.phoneuse.agent.engine.safety.UserApprovalDecision
import com.phoneuse.agent.overlay.OverlayStateStore
import com.phoneuse.agent.overlay.VisualTouchEffect
import com.phoneuse.agent.service.InProcessAccessibilityBridge
import com.phoneuse.agent.service.PhysicalEmergencyKeyHandler
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlin.coroutines.ContinuationInterceptor
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.Base64
import java.util.concurrent.atomic.AtomicLong

/**
 * 挂起等待用户裁决的高危动作审批 UI 模型。
 */
data class PendingApprovalUiModel(
    val request: ApprovalRequest,
    val canExemptCategoryForSession: Boolean,
    val timeoutSeconds: Int = 60,
    val screenshotPath: String? = null,
    val targetPackageName: String = "",
    val isSecureWindow: Boolean = false
)

/**
 * P0 阶段 `:engine-tools` 空实现占位（M10 接入 `droid-mcp` 后替换）。
 */
object NoOpToolRegistry : ToolRegistry {
    override fun listTools(readOnlyOnly: Boolean): List<ToolSchema> = emptyList()

    override suspend fun invoke(
        toolName: String,
        argumentsJson: String,
        token: SafetyPermitToken
    ): ActionResult = ActionResult(
        success = false,
        channelUsed = ControlChannel.TOOL,
        errorCode = ContractErrorCode.EXECUTION_FAILED.code,
        message = "NoOpToolRegistry: tool '$toolName' is not available in P0",
        durationMs = 0L
    )
}

/**
 * Phone Use 纯手工单例装配容器：
 * 按 `ARCHITECTURE.md` 单向依赖与窄腰接口完成 6 大核心引擎、宿主服务、本地持久化与状态流桥接。
 */
class PhoneUseAppContainer(
    storageDir: File,
    val credentialVault: CredentialVault,
    val llmClient: LlmClient,
    treeSource: AccessibilityTreeSource,
    captureSource: ScreenCaptureSource,
    somRenderer: SomRenderer,
    private val accessibilityBackend: AccessibilityBackend,
    imeTarget: ImeInputTarget = InProcessImeRegistry,
    val shizukuBridge: ShizukuBridge = NoOpShizukuBridge,
    val toolRegistry: ToolRegistry = NoOpToolRegistry,
    private val screenGeometryProvider: () -> ScreenGeometry = { ScreenGeometry() },
    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    val overlayStateStore = OverlayStateStore()
    val isMainActivityForeground = MutableStateFlow(false)

    @Volatile
    var snapshotContextOverride: ControlSnapshotContext? = null

    private lateinit var safetyGatekeeperRef: SafetyGatekeeperImpl

    val appSettingsRepository = AppSettingsRepository(
        storageFile = File(storageDir, "app_settings.json"),
        onPolicyChanged = { updated ->
            if (::safetyGatekeeperRef.isInitialized) {
                safetyGatekeeperRef.updatePolicy(updated)
            }
            overlayStateStore.onSafetyModeChanged(updated.mode)
        },
        ioDispatcher = ioDispatcher
    )

    val providerConfigRepository = ProviderConfigRepository(
        storageFile = File(storageDir, "provider_configs.json"),
        credentialVault = credentialVault,
        llmClient = llmClient,
        ioDispatcher = ioDispatcher
    )

    val chatSessionRepository = ChatSessionRepository(
        storageFile = File(storageDir, "chat_sessions.json"),
        ioDispatcher = ioDispatcher
    )

    val modelRouter = ModelRouter(llmClient)

    val safetyGatekeeper: SafetyGatekeeperImpl = SafetyGatekeeperImpl(
        initialPolicy = appSettingsRepository.safetyPolicyFlow.value,
        toolLookup = ToolMetadataLookup { name ->
            toolRegistry.listTools().firstOrNull { it.name == name }
        }
    ).also {
        safetyGatekeeperRef = it
        overlayStateStore.onSafetyModeChanged(it.currentPolicy().mode)
        overlayStateStore.setVisualOverlayEnabled(
            appSettingsRepository.uiPreferencesFlow.value.visualOverlayEnabled
        )
    }

    val physicalEmergencyKeyHandler = PhysicalEmergencyKeyHandler(
        emergencyStopController = safetyGatekeeper.emergencyStopController
    )

    val perceptionEngine: ScreenPerceptionEngine = ScreenPerceptionEngineImpl(
        treeSource = treeSource,
        captureSource = captureSource,
        somRenderer = somRenderer
    )

    val shizukuControlChannel = ShizukuControlChannel(shizukuBridge)
    private val accessibilityChannel = AccessibilityControlChannel(accessibilityBackend)
    private val imeBridgeChannel = ImeBridgeChannel(imeTarget)
    private val controlChannelRouter = ControlChannelRouter(
        accessibilityChannel = accessibilityChannel,
        imeBridgeChannel = imeBridgeChannel,
        shizukuChannel = shizukuControlChannel
    )

    private val permitTokenVerifier = PermitTokenVerifier { token, intent, currentScreenHash ->
        when (
            val res = safetyGatekeeper.permitTokenManager.verifyAndConsume(
                token = token,
                intent = intent,
                currentScreenHash = currentScreenHash,
                isEmergencyStopped = safetyGatekeeper.isEmergencyStopped()
            )
        ) {
            is PermitVerificationResult.Valid -> TokenVerificationOutcome.Valid
            is PermitVerificationResult.Rejected -> TokenVerificationOutcome.Rejected(
                errorCode = res.errorCode,
                reason = res.reason
            )
        }
    }

    private val memoryPermitGuard = InMemoryToolPermitGuard()

    val toolPermitGuard: ToolPermitGuardPort = object : ToolPermitGuardPort {
        override suspend fun verifyAndConsume(
            token: SafetyPermitToken,
            currentScreenHash: String
        ): PermitCheckResult {
            if (safetyGatekeeper.isEmergencyStopped()) {
                return PermitCheckResult.Invalid(
                    errorCode = ContractErrorCode.EMERGENCY_STOPPED.code,
                    reason = "Emergency stop is active"
                )
            }
            return memoryPermitGuard.verifyAndConsume(token, currentScreenHash)
        }
    }

    private lateinit var taskSessionControllerRef: TaskSessionController

    private val snapshotProvider = ControlSnapshotProvider {
        snapshotContextOverride?.let { return@ControlSnapshotProvider it }
        val activeSnapshot = if (::taskSessionControllerRef.isInitialized) {
            taskSessionControllerRef.currentActiveSnapshot()
        } else {
            null
        }
        activeSnapshot?.let { snap ->
            ControlSnapshotContext(snap, screenGeometryProvider())
        }
    }

    private val rawControlEngine = DeviceControlEngineImpl(
        permitTokenVerifier = permitTokenVerifier,
        snapshotProvider = snapshotProvider,
        router = controlChannelRouter
    )

    private val effectIdSeq = AtomicLong(1L)

    val deviceControlEngine: DeviceControlEngine = object : DeviceControlEngine {
        override suspend fun execute(intent: ActionIntent, token: SafetyPermitToken): ActionResult {
            val snapCtx = snapshotProvider.currentContext()
            val result = rawControlEngine.execute(intent, token)
            if (result.success) {
                emitVisualFeedbackIfApplicable(intent, snapCtx)
            }
            return result
        }
    }

    private val _pendingApprovalFlow = MutableStateFlow<PendingApprovalUiModel?>(null)
    val pendingApprovalFlow: StateFlow<PendingApprovalUiModel?> = _pendingApprovalFlow.asStateFlow()

    val approvalPromptPort = ApprovalPromptPort { request ->
        val canExempt = canExemptCategory(request)
        val latestSnap = if (::taskSessionControllerRef.isInitialized) {
            taskSessionControllerRef.currentActiveSnapshot()
        } else {
            null
        }
        _pendingApprovalFlow.value = PendingApprovalUiModel(
            request = request,
            canExemptCategoryForSession = canExempt && latestSnap?.isSecureFlag != true,
            screenshotPath = latestSnap?.annotatedScreenshotPath,
            targetPackageName = latestSnap?.packageName.orEmpty(),
            isSecureWindow = latestSnap?.isSecureFlag == true
        )
        try {
            when (val outcome = safetyGatekeeper.approvalCoordinator.awaitApproval(request.requestId)) {
                is SafetyApprovalOutcome.Approved -> AgentApprovalOutcome.Approved(outcome.exemptedCategory)
                is SafetyApprovalOutcome.Rejected -> when (outcome.status) {
                    com.phoneuse.agent.engine.safety.ApprovalResolutionStatus.TIMEOUT ->
                        AgentApprovalOutcome.TimedOut
                    com.phoneuse.agent.engine.safety.ApprovalResolutionStatus.TAKEOVER_REQUESTED ->
                        AgentApprovalOutcome.TakeoverRequested(outcome.reason)
                    else -> AgentApprovalOutcome.Rejected(outcome.reason)
                }
            }
        } finally {
            if (_pendingApprovalFlow.value?.request?.requestId == request.requestId) {
                _pendingApprovalFlow.value = null
            }
        }
    }

    val agentLlmPort = AgentLlmPort { request ->
        completeAgentLlmRequest(request)
    }

    private val _traceEventsFlow = MutableSharedFlow<ExecutionTraceEvent>(
        replay = 0,
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val traceEventsFlow: SharedFlow<ExecutionTraceEvent> = _traceEventsFlow.asSharedFlow()

    private val agentEventSink = object : AgentEventSink {
        override suspend fun onTraceEvent(event: ExecutionTraceEvent) {
            _traceEventsFlow.tryEmit(event)
            val routeLabel = when (event.phase) {
                com.phoneuse.agent.contract.TracePhase.ROUTE_L1_SKILL -> "L1"
                com.phoneuse.agent.contract.TracePhase.ROUTE_L3_VLM -> "L3"
                else -> "L2"
            }
            overlayStateStore.onStepProgress(
                step = event.stepIndex + 1,
                maxSteps = appSettingsRepository.safetyPolicyFlow.value.maxStepsPerTask,
                routeLabel = routeLabel,
                summary = event.summary
            )
        }

        override suspend fun onStateChanged(state: TaskRunState) {
            overlayStateStore.onTaskStateChanged(
                taskState = state,
                maxSteps = appSettingsRepository.safetyPolicyFlow.value.maxStepsPerTask
            )
        }
    }

    val agentOrchestrator = AgentOrchestrator(
        perceptionEngine = perceptionEngine,
        safetyGatekeeper = safetyGatekeeper,
        deviceControlEngine = deviceControlEngine,
        toolRegistry = toolRegistry,
        llmPort = agentLlmPort,
        approvalPromptPort = approvalPromptPort,
        toolPermitGuard = toolPermitGuard,
        skillMatcher = PackageSkillMatcher(),
        eventSink = agentEventSink
    )

    val taskSessionController: TaskSessionController = TaskSessionController(
        orchestrator = agentOrchestrator,
        perceptionEngine = perceptionEngine,
        safetyGatekeeper = safetyGatekeeper,
        scope = scope
    ).also {
        taskSessionControllerRef = it
    }

    init {
        runBlocking {
            providerConfigRepository.refreshMaskedKeys()
        }
    }

    fun isAccessibilityReady(): Boolean = accessibilityBackend.isReady()

    fun submitApprovalDecision(requestId: String, decision: UserApprovalDecision): Boolean {
        val accepted = safetyGatekeeper.approvalCoordinator.submitDecision(requestId, decision)
        if (accepted && _pendingApprovalFlow.value?.request?.requestId == requestId) {
            _pendingApprovalFlow.value = null
        }
        return accepted
    }

    private suspend fun completeAgentLlmRequest(request: AgentLlmRequest): String {
        val providers = providerConfigRepository.providersFlow.value
        val models = providerConfigRepository.modelsFlow.value
        val chatMessages = request.messages.mapIndexed { idx, msg ->
            val isLastUser = idx == request.messages.lastIndex && msg.role == AgentMessageRole.USER
            val imagePath = request.annotatedScreenshotPath
            if (isLastUser && !imagePath.isNullOrBlank()) {
                val imageFile = File(imagePath)
                if (imageFile.exists()) {
                    val b64 = Base64.getEncoder().encodeToString(imageFile.readBytes())
                    ChatMessage.visionUser(text = msg.content, imageBase64 = b64)
                } else {
                    ChatMessage.text(ChatRole.USER, msg.content)
                }
            } else {
                ChatMessage.text(msg.role.toLlmRole(), msg.content)
            }
        }
        val chatRequest = LlmChatRequest(
            messages = chatMessages,
            responseFormatJson = request.expectJsonObject
        )
        return when (val outcome = modelRouter.chat(request.role, chatRequest, models, providers)) {
            is LlmOutcome.Success -> outcome.value.response.content
            is LlmOutcome.Failure -> throw IllegalStateException(formatLlmError(outcome.error))
        }
    }

    private fun canExemptCategory(request: ApprovalRequest): Boolean {
        val prefix = request.riskReason.substringBefore(':').trim()
        val parsed = runCatching { ActionCategory.valueOf(prefix) }.getOrNull() ?: return true
        return !SafetyInvariants.isAbsoluteForbidden(parsed)
    }

    private fun emitVisualFeedbackIfApplicable(
        intent: ActionIntent,
        snapCtx: ControlSnapshotContext?
    ) {
        val snapshot = snapCtx?.snapshot
        val geometry = snapCtx?.geometry ?: ScreenGeometry()
        when (intent) {
            is ActionIntent.Tap -> {
                val norm = resolveNormalizedCenter(intent.nodeIndex, intent.normalizedX, intent.normalizedY, snapshot, geometry)
                if (norm != null) {
                    overlayStateStore.emitVisualEffect(
                        VisualTouchEffect.TapRipple(
                            id = effectIdSeq.getAndIncrement(),
                            normalizedX = norm.first,
                            normalizedY = norm.second,
                            indexLabel = intent.nodeIndex?.toString(),
                            isLongPress = false
                        )
                    )
                }
            }

            is ActionIntent.LongPress -> {
                val norm = resolveNormalizedCenter(intent.nodeIndex, intent.normalizedX, intent.normalizedY, snapshot, geometry)
                if (norm != null) {
                    overlayStateStore.emitVisualEffect(
                        VisualTouchEffect.TapRipple(
                            id = effectIdSeq.getAndIncrement(),
                            normalizedX = norm.first,
                            normalizedY = norm.second,
                            indexLabel = intent.nodeIndex?.toString(),
                            isLongPress = true
                        )
                    )
                }
            }

            is ActionIntent.Swipe -> {
                if (intent.startX != null && intent.startY != null && intent.endX != null && intent.endY != null) {
                    overlayStateStore.emitVisualEffect(
                        VisualTouchEffect.SwipeTrail(
                            id = effectIdSeq.getAndIncrement(),
                            startX = intent.startX!!,
                            startY = intent.startY!!,
                            endX = intent.endX!!,
                            endY = intent.endY!!
                        )
                    )
                }
            }

            else -> Unit
        }
    }

    private fun resolveNormalizedCenter(
        nodeIndex: Int?,
        normalizedX: Float?,
        normalizedY: Float?,
        snapshot: ScreenSnapshot?,
        geometry: ScreenGeometry
    ): Pair<Float, Float>? {
        if (nodeIndex != null && snapshot != null) {
            val node = snapshot.interactiveNodes.firstOrNull { it.index == nodeIndex }
            if (node != null) {
                val cx = (node.bounds.left + node.bounds.right) / 2f / geometry.widthPx.coerceAtLeast(1)
                val cy = (node.bounds.top + node.bounds.bottom) / 2f / geometry.heightPx.coerceAtLeast(1)
                return cx.coerceIn(0f, 1f) to cy.coerceIn(0f, 1f)
            }
        }
        if (normalizedX != null && normalizedY != null) {
            return normalizedX.coerceIn(0f, 1f) to normalizedY.coerceIn(0f, 1f)
        }
        return null
    }

    private fun AgentMessageRole.toLlmRole(): ChatRole = when (this) {
        AgentMessageRole.SYSTEM -> ChatRole.SYSTEM
        AgentMessageRole.USER -> ChatRole.USER
        AgentMessageRole.ASSISTANT -> ChatRole.ASSISTANT
    }

    private fun formatLlmError(error: LlmError): String = when (error) {
        is LlmError.HttpError -> "HTTP ${error.statusCode}: ${error.message}"
        is LlmError.NetworkError -> "Network(${error.causeName}): ${error.message}"
        is LlmError.InvalidConfig -> error.message
        is LlmError.MissingCredential -> error.message
        is LlmError.ParseError -> error.message
        is LlmError.NoRouteAvailable -> error.message
    }

    companion object {
        fun createAndroid(context: Context): PhoneUseAppContainer {
            val appContext = context.applicationContext
            val storageDir = File(appContext.filesDir, "phone_use_store")
            val somOutputDir = File(appContext.cacheDir, "som_frames")
            val vault = TinkCredentialVault(AndroidKeystoreStorageBackend(appContext))
            val llmClient = OpenAiCompatibleClient(vault)

            val treeSource = object : AccessibilityTreeSource {
                override suspend fun captureTree(): RawWindowSnapshot {
                    val service = InProcessAccessibilityBridge.currentService()
                    return service?.captureRawWindowSnapshot() ?: RawWindowSnapshot(packageName = "unknown")
                }
            }
            val captureSource = object : ScreenCaptureSource {
                override suspend fun capture() =
                    InProcessAccessibilityBridge.currentService()?.captureScreenFrame()
            }
            val somRenderer = AndroidCanvasSomRenderer(outputDir = somOutputDir)
            val backend = AndroidAccessibilityBackend(
                serviceProvider = { InProcessAccessibilityBridge.currentService() },
                appContext = appContext
            )
            return PhoneUseAppContainer(
                storageDir = storageDir,
                credentialVault = vault,
                llmClient = llmClient,
                treeSource = treeSource,
                captureSource = captureSource,
                somRenderer = somRenderer,
                accessibilityBackend = backend,
                imeTarget = InProcessImeRegistry,
                shizukuBridge = NoOpShizukuBridge,
                toolRegistry = NoOpToolRegistry,
                screenGeometryProvider = {
                    InProcessAccessibilityBridge.currentService()?.currentScreenGeometry()
                        ?: ScreenGeometry(
                            widthPx = appContext.resources.displayMetrics.widthPixels.coerceAtLeast(1),
                            heightPx = appContext.resources.displayMetrics.heightPixels.coerceAtLeast(1)
                        )
                }
            )
        }

        fun createForTesting(
            storageDir: File,
            credentialVault: CredentialVault,
            llmClient: LlmClient,
            treeSource: AccessibilityTreeSource,
            captureSource: ScreenCaptureSource,
            somRenderer: SomRenderer,
            accessibilityBackend: AccessibilityBackend,
            imeTarget: ImeInputTarget = InProcessImeRegistry,
            shizukuBridge: ShizukuBridge = NoOpShizukuBridge,
            toolRegistry: ToolRegistry = NoOpToolRegistry,
            scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        ): PhoneUseAppContainer = PhoneUseAppContainer(
            storageDir = storageDir,
            credentialVault = credentialVault,
            llmClient = llmClient,
            treeSource = treeSource,
            captureSource = captureSource,
            somRenderer = somRenderer,
            accessibilityBackend = accessibilityBackend,
            imeTarget = imeTarget,
            shizukuBridge = shizukuBridge,
            toolRegistry = toolRegistry,
            scope = scope,
            ioDispatcher = (scope.coroutineContext[ContinuationInterceptor] as? CoroutineDispatcher) ?: Dispatchers.IO
        )
    }
}

fun createDevicePermissionInspector(
    context: Context,
    container: PhoneUseAppContainer
): DevicePermissionInspector = DevicePermissionInspector(context, container.shizukuBridge)

fun createRomSettingsNavigator(context: Context): RomSettingsNavigator = RomSettingsNavigator(context)
