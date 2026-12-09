package com.phoneuse.agent

import com.phoneuse.agent.contract.ActionCategory
import com.phoneuse.agent.contract.ApprovalRequest
import com.phoneuse.agent.contract.ActionIntent
import com.phoneuse.agent.contract.ModelProfile
import com.phoneuse.agent.contract.ModelRole
import com.phoneuse.agent.contract.ProviderConfig
import com.phoneuse.agent.contract.RectBounds
import com.phoneuse.agent.contract.SafetyMode
import com.phoneuse.agent.contract.TaskStatus
import com.phoneuse.agent.device.DevicePermissionInspector
import com.phoneuse.agent.device.PermissionCheckResult
import com.phoneuse.agent.device.RomBrand
import com.phoneuse.agent.di.PhoneUseAppContainer
import com.phoneuse.agent.engine.control.AccessibilityBackend
import com.phoneuse.agent.engine.control.AccessibilityGlobalAction
import com.phoneuse.agent.engine.control.ImeInputTarget
import com.phoneuse.agent.engine.control.ShizukuAvailability
import com.phoneuse.agent.engine.control.ShizukuBridge
import com.phoneuse.agent.engine.control.ShizukuCommandResult
import com.phoneuse.agent.engine.llm.ChatMessage
import com.phoneuse.agent.engine.llm.ChatRole
import com.phoneuse.agent.engine.llm.ConnectionTestResult
import com.phoneuse.agent.engine.llm.InMemoryKeysetStorageBackend
import com.phoneuse.agent.engine.llm.LlmChatRequest
import com.phoneuse.agent.engine.llm.LlmChatResponse
import com.phoneuse.agent.engine.llm.LlmClient
import com.phoneuse.agent.engine.llm.LlmOutcome
import com.phoneuse.agent.engine.llm.LlmStreamEvent
import com.phoneuse.agent.engine.llm.ModelsFetchResult
import com.phoneuse.agent.engine.llm.ProviderPresetId
import com.phoneuse.agent.engine.llm.RemoteModelInfo
import com.phoneuse.agent.engine.llm.TinkCredentialVault
import com.phoneuse.agent.engine.perception.AccessibilityTreeSource
import com.phoneuse.agent.engine.perception.CapturedFrame
import com.phoneuse.agent.engine.perception.RawAccessibilityNode
import com.phoneuse.agent.engine.perception.RawWindowSnapshot
import com.phoneuse.agent.engine.perception.ScreenCaptureSource
import com.phoneuse.agent.engine.perception.SomDrawPlan
import com.phoneuse.agent.engine.perception.SomRenderer
import com.phoneuse.agent.engine.safety.ApprovalOutcome as SafetyApprovalOutcome
import com.phoneuse.agent.state.ChatSessionViewModel
import com.phoneuse.agent.state.PermissionsViewModel
import com.phoneuse.agent.state.SettingsViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class ViewModelStateFlowTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val testDispatcher = UnconfinedTestDispatcher()
    private val containersToClose = mutableListOf<PhoneUseAppContainer>()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        containersToClose.forEach { it.scope.cancel() }
        containersToClose.clear()
        Dispatchers.resetMain()
    }

    @Test
    fun `chat viewmodel enforces turbo double confirmation streams replies and resolves approval`() = runTest(testDispatcher) {
        val fakeLlm = FakeLlmClient()
        val container = createContainer(fakeLlm)
        container.providerConfigRepository.saveProvider(
            ProviderConfig("p1", "DeepSeek", "https://api.deepseek.com/v1", "alias_p1"),
            "sk-deepseek-123456"
        )
        container.providerConfigRepository.saveModelProfile(
            ModelProfile("m1", "p1", "deepseek-chat", ModelRole.PLANNER)
        )

        val vm = ChatSessionViewModel(container)

        // 切入 TURBO 必须先进入二次确认，确认后才生效
        vm.requestSafetyModeChange(SafetyMode.TURBO)
        assertTrue(vm.uiState.value.pendingTurboConfirmation)
        assertEquals(SafetyMode.AUTO, vm.uiState.value.safetyMode)

        vm.confirmEnableTurbo()
        assertFalse(vm.uiState.value.pendingTurboConfirmation)
        assertEquals(SafetyMode.TURBO, vm.uiState.value.safetyMode)

        vm.requestSafetyModeChange(SafetyMode.READ_ONLY)
        assertEquals(SafetyMode.READ_ONLY, vm.uiState.value.safetyMode)

        // 流式对话
        vm.sendChatMessage("你好，请自我介绍")
        val messages = vm.uiState.value.messages
        assertEquals(2, messages.size)
        assertEquals("我是 Phone Use 助手", messages[1].content)
        assertFalse(messages[1].isStreaming)

        // 高危审批弹窗流转
        val req = ApprovalRequest(
            requestId = "req-1",
            intent = ActionIntent.Tap(nodeIndex = 0, reason = "发送微信消息"),
            riskReason = "SEND_SOCIAL_MESSAGE: 发送动作",
            capturedScreenHash = "hash-1",
            previewText = "Tap(发送)"
        )
        container.safetyGatekeeper.approvalCoordinator.registerRequest(req, ActionCategory.SEND_SOCIAL_MESSAGE)
        val outcomeDeferred = async { container.approvalPromptPort.requestApproval(req) }

        assertNotNull(vm.uiState.value.pendingApproval)
        assertTrue(vm.uiState.value.pendingApproval!!.canExemptCategoryForSession)

        vm.approvePending(exemptCategoryForSession = true)
        val outcome = outcomeDeferred.await()
        assertTrue(outcome is com.phoneuse.agent.engine.agent.ApprovalOutcome.Approved)
        assertNull(vm.uiState.value.pendingApproval)
    }

    @Test
    fun `settings viewmodel manages presets models connection test and masked keys`() = runTest(testDispatcher) {
        val fakeLlm = FakeLlmClient()
        val container = createContainer(fakeLlm)
        val vm = SettingsViewModel(container)

        val preset = vm.uiState.value.presets.first { it.presetId == ProviderPresetId.DEEPSEEK }
        vm.saveProviderFromPreset(
            presetId = preset.presetId,
            providerId = "ds-1",
            rawApiKey = "sk-ds-secret-9988"
        )

        assertEquals(1, vm.uiState.value.providers.size)
        assertEquals("sk-****9988", vm.uiState.value.maskedKeys["alias_ds-1"])

        vm.fetchModels("ds-1")
        assertEquals(listOf("deepseek-chat", "deepseek-reasoner"), vm.uiState.value.fetchedModels.map { it.id })

        vm.testConnection("ds-1", "deepseek-chat")
        assertTrue(vm.uiState.value.lastConnectionTest?.success == true)
        assertEquals(18L, vm.uiState.value.lastConnectionTest?.latencyMs)
    }

    @Test
    fun `permissions viewmodel refreshes status and restores accessibility via shizuku`() = runTest(testDispatcher) {
        val fakeLlm = FakeLlmClient()
        var shizukuExecuted = false
        val container = createContainer(
            fakeLlm,
            shizukuBridge = object : ShizukuBridge {
                override fun availability(): ShizukuAvailability = ShizukuAvailability.READY
                override suspend fun executeShell(command: List<String>): ShizukuCommandResult {
                    shizukuExecuted = true
                    val out = if (command.contains("get")) "null" else ""
                    return ShizukuCommandResult(exitCode = 0, stdout = out)
                }
            }
        )
        val vm = PermissionsViewModel(
            container = container,
            snapshotSupplier = {
                PermissionCheckResult(
                    romBrand = RomBrand.XIAOMI_REDMI_HYPER_OS,
                    accessibilityEnabled = false,
                    overlayGranted = true,
                    imeEnabled = true,
                    shizukuAvailability = ShizukuAvailability.READY,
                    ignoringBatteryOptimizations = true
                )
            }
        )

        vm.refresh()
        assertTrue(vm.uiState.value.report.canAutoRestoreAccessibility)

        vm.restoreAccessibilityViaShizuku()
        assertTrue(shizukuExecuted)
        assertNotNull(vm.uiState.value.lastRestoreMessage)
    }

    private fun createContainer(
        llmClient: LlmClient,
        shizukuBridge: ShizukuBridge = object : ShizukuBridge {
            override fun availability(): ShizukuAvailability = ShizukuAvailability.NOT_INSTALLED
            override suspend fun executeShell(command: List<String>): ShizukuCommandResult =
                ShizukuCommandResult(-1)
        }
    ): PhoneUseAppContainer {
        val vault = TinkCredentialVault(InMemoryKeysetStorageBackend(), ioDispatcher = testDispatcher)
        return PhoneUseAppContainer.createForTesting(
            storageDir = tempFolder.newFolder("vm_store_${System.nanoTime()}"),
            credentialVault = vault,
            llmClient = llmClient,
            treeSource = object : AccessibilityTreeSource {
                override suspend fun captureTree(): RawWindowSnapshot = RawWindowSnapshot(
                    packageName = "com.demo",
                    screenWidth = 1080,
                    screenHeight = 2400,
                    rootNode = RawAccessibilityNode(
                        text = "OK",
                        bounds = RectBounds(10, 10, 100, 100),
                        clickable = true
                    )
                )
            },
            captureSource = object : ScreenCaptureSource {
                override suspend fun capture(): CapturedFrame = CapturedFrame(1080, 2400)
            },
            somRenderer = object : SomRenderer {
                override suspend fun render(frame: CapturedFrame, plan: SomDrawPlan): String? = null
            },
            accessibilityBackend = object : AccessibilityBackend {
                override fun isReady(): Boolean = true
                override suspend fun clickNode(nodeIndex: Int, bounds: RectBounds): Boolean = true
                override suspend fun dispatchTap(xPx: Float, yPx: Float): Boolean = true
                override suspend fun dispatchLongPress(xPx: Float, yPx: Float, durationMs: Long): Boolean = true
                override suspend fun dispatchSwipe(startXPx: Float, startYPx: Float, endXPx: Float, endYPx: Float, durationMs: Long): Boolean = true
                override suspend fun setNodeText(nodeIndex: Int?, bounds: RectBounds?, text: String, clearBeforeInput: Boolean, submitAfterInput: Boolean): Boolean = true
                override suspend fun performPasteOnNode(nodeIndex: Int?, bounds: RectBounds?, clearBeforeInput: Boolean, submitAfterInput: Boolean): Boolean = true
                override suspend fun performGlobalAction(action: AccessibilityGlobalAction): Boolean = true
                override suspend fun pressKeyCode(keyCode: Int): Boolean = true
                override suspend fun launchApp(packageName: String): Boolean = true
                override suspend fun readClipboard(): String? = null
                override suspend fun writeClipboard(text: String): Boolean = true
                override suspend fun acquireWakeLock(timeoutMs: Long): Boolean = true
                override suspend fun releaseWakeLock(): Boolean = true
            },
            imeTarget = object : ImeInputTarget {
                override fun isImeActive(): Boolean = false
                override fun commitText(text: String, clearBeforeInput: Boolean, submitAfterInput: Boolean): Boolean = false
            },
            shizukuBridge = shizukuBridge,
            scope = CoroutineScope(SupervisorJob() + testDispatcher)
        ).also { containersToClose.add(it) }
    }

    private class FakeLlmClient : LlmClient {
        override suspend fun listModels(provider: ProviderConfig): ModelsFetchResult =
            ModelsFetchResult(
                success = true,
                models = listOf(RemoteModelInfo("deepseek-chat"), RemoteModelInfo("deepseek-reasoner")),
                latencyMs = 15L,
                httpStatus = 200
            )

        override suspend fun testConnection(provider: ProviderConfig, preferredModelId: String?): ConnectionTestResult =
            ConnectionTestResult(success = true, latencyMs = 18L, httpStatus = 200, matchedModelCount = 2)

        override suspend fun chatCompletion(provider: ProviderConfig, modelId: String, request: LlmChatRequest): LlmOutcome<LlmChatResponse> =
            LlmOutcome.Success(LlmChatResponse(modelUsed = modelId, content = """{"action":"FINISH","summary":"done"}""", latencyMs = 12L))

        override fun streamChatCompletion(provider: ProviderConfig, modelId: String, request: LlmChatRequest): Flow<LlmStreamEvent> = flow {
            emit(LlmStreamEvent.ContentDelta("我是 "))
            emit(LlmStreamEvent.ContentDelta("Phone Use 助手"))
            emit(
                LlmStreamEvent.Completed(
                    finishReason = "stop",
                    fullContent = "我是 Phone Use 助手",
                    fullReasoningContent = ""
                )
            )
        }
    }
}
