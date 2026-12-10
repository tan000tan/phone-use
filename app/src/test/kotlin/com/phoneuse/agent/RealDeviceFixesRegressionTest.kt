package com.phoneuse.agent

import com.phoneuse.agent.contract.ModelProfile
import com.phoneuse.agent.contract.ModelRole
import com.phoneuse.agent.contract.ProviderConfig
import com.phoneuse.agent.contract.RectBounds
import com.phoneuse.agent.contract.SafetyMode
import com.phoneuse.agent.contract.TaskStatus
import com.phoneuse.agent.di.PhoneUseAppContainer
import com.phoneuse.agent.engine.control.AccessibilityBackend
import com.phoneuse.agent.engine.control.AccessibilityGlobalAction
import com.phoneuse.agent.engine.llm.ConnectionTestResult
import com.phoneuse.agent.engine.llm.InMemoryKeysetStorageBackend
import com.phoneuse.agent.engine.llm.LlmChatRequest
import com.phoneuse.agent.engine.llm.LlmChatResponse
import com.phoneuse.agent.engine.llm.LlmClient
import com.phoneuse.agent.engine.llm.LlmError
import com.phoneuse.agent.engine.llm.LlmOutcome
import com.phoneuse.agent.engine.llm.LlmStreamEvent
import com.phoneuse.agent.engine.llm.ModelsFetchResult
import com.phoneuse.agent.engine.llm.ProviderPresetId
import com.phoneuse.agent.engine.llm.ProviderPresets
import com.phoneuse.agent.engine.llm.RemoteModelInfo
import com.phoneuse.agent.engine.llm.TinkCredentialVault
import com.phoneuse.agent.engine.perception.AccessibilityTreeSource
import com.phoneuse.agent.engine.perception.CapturedFrame
import com.phoneuse.agent.engine.perception.RawAccessibilityNode
import com.phoneuse.agent.engine.perception.RawWindowSnapshot
import com.phoneuse.agent.engine.perception.ScreenCaptureSource
import com.phoneuse.agent.engine.perception.SomDrawPlan
import com.phoneuse.agent.engine.perception.SomRenderer
import com.phoneuse.agent.state.ChatSessionViewModel
import com.phoneuse.agent.state.SettingsViewModel
import com.phoneuse.agent.ui.AppBackNavigator
import com.phoneuse.agent.ui.AppDestination
import com.phoneuse.agent.ui.BackAction
import com.phoneuse.agent.ui.DrawerMenuSpec
import com.phoneuse.agent.ui.chat.SafetyModeSheetSpec
import com.phoneuse.agent.ui.settings.SingleApiModelHelper
import com.phoneuse.agent.ui.theme.MChatDarkPalette
import com.phoneuse.agent.ui.theme.MChatLightPalette
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class RealDeviceFixesRegressionTest {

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
    fun `back navigator returns from secondary pages to chat and respects overlay and drawer priority`() {
        val nav = AppBackNavigator(AppDestination.CHAT)

        // 1. 聊天页无弹窗无抽屉时交还系统
        assertFalse(nav.shouldInterceptSystemBack(hasOpenOverlay = false, isDrawerOpen = false))
        assertEquals(BackAction.PassToSystem, nav.resolveSystemBack(hasOpenOverlay = false, isDrawerOpen = false))

        // 2. 弹窗优先级 > 抽屉 > 页面回退
        nav.navigateTo(AppDestination.SETTINGS_HOME)
        nav.navigateTo(AppDestination.PROVIDER_SETTINGS)
        nav.navigateTo(AppDestination.SAFETY_AND_TRIGGERS)
        assertEquals(BackAction.DismissOverlay, nav.resolveSystemBack(hasOpenOverlay = true, isDrawerOpen = true))
        assertEquals(BackAction.CloseDrawer, nav.resolveSystemBack(hasOpenOverlay = false, isDrawerOpen = true))

        // 3. 二级页面逐级返回上一页（子页 -> 设置主页 -> 聊天主页），绝不直接退出应用
        assertEquals(
            BackAction.NavigateTo(AppDestination.PROVIDER_SETTINGS),
            nav.resolveSystemBack(hasOpenOverlay = false, isDrawerOpen = false)
        )
        assertEquals(
            BackAction.NavigateTo(AppDestination.SETTINGS_HOME),
            nav.resolveSystemBack(hasOpenOverlay = false, isDrawerOpen = false)
        )
        assertEquals(
            BackAction.NavigateTo(AppDestination.CHAT),
            nav.resolveSystemBack(hasOpenOverlay = false, isDrawerOpen = false)
        )
        assertEquals(AppDestination.CHAT, nav.currentDestination)
        assertEquals(BackAction.PassToSystem, nav.resolveSystemBack(hasOpenOverlay = false, isDrawerOpen = false))

        // 4. 技能页 / 权限体检页从设置主页进入后，先退回设置主页，再退回聊天页
        nav.navigateTo(AppDestination.SETTINGS_HOME)
        nav.navigateTo(AppDestination.SKILLS)
        assertEquals(BackAction.NavigateTo(AppDestination.SETTINGS_HOME), nav.resolveSystemBack(false, false))
        assertEquals(BackAction.NavigateTo(AppDestination.CHAT), nav.resolveSystemBack(false, false))

        nav.navigateTo(AppDestination.SETTINGS_HOME)
        nav.navigateTo(AppDestination.PERMISSIONS)
        assertEquals(BackAction.NavigateTo(AppDestination.SETTINGS_HOME), nav.resolveSystemBack(false, false))
        assertEquals(BackAction.NavigateTo(AppDestination.CHAT), nav.resolveSystemBack(false, false))
    }

    @Test
    fun `drawer exposes only single settings entry and safety sheet uses minimalist labels without long descriptions`() {
        assertEquals(listOf("设置" to AppDestination.SETTINGS_HOME), DrawerMenuSpec.bottomEntries)

        assertEquals("模式", SafetyModeSheetSpec.SHEET_TITLE)
        assertEquals(
            listOf(
                SafetyMode.READ_ONLY to "Read-Only",
                SafetyMode.AUTO to "Auto",
                SafetyMode.TURBO to "Turbo"
            ),
            SafetyModeSheetSpec.options.map { it.mode to it.label }
        )
        SafetyModeSheetSpec.options.forEach { opt ->
            assertFalse(opt.label.contains("（"))
            assertFalse(opt.label.contains("拦截"))
            assertFalse(opt.label.contains("审批"))
        }

        // MChat 紫色主题色板校验（严禁回退黑色按钮）
        assertEquals(Color(0xFF7C5CFF), MChatLightPalette.primaryAction)
        assertEquals(Color(0xFF8F73FF), MChatDarkPalette.primaryAction)
        assertEquals(Color(0xFFEDE9F8), MChatLightPalette.userBubble)
        assertEquals(Color(0xFF2C283B), MChatDarkPalette.userBubble)
    }

    @Test
    fun `saving single api automatically binds PLANNER VISION FAST and deepseek preset defaults to deepseek-flash`() = runTest(testDispatcher) {
        val dsPreset = ProviderPresets.find(ProviderPresetId.DEEPSEEK)
        assertEquals("deepseek-flash", dsPreset.defaultModelId)

        val container = createContainer(accessibilityReady = true)
        val settingsVm = SettingsViewModel(container)

        settingsVm.saveSingleApiAndTest(
            providerId = "prov_primary",
            providerName = "DeepSeek",
            baseUrl = "https://api.deepseek.com/v1",
            rawApiKey = "sk-deepseek-test-key",
            modelId = "deepseek-flash"
        )

        val models = container.providerConfigRepository.modelsFlow.value
        assertEquals("deepseek-flash", models.first { it.role == ModelRole.PLANNER }.modelId)
        assertEquals("deepseek-flash", models.first { it.role == ModelRole.VISION }.modelId)
        assertTrue(models.first { it.role == ModelRole.VISION }.supportsVision)
        assertEquals("deepseek-flash", models.first { it.role == ModelRole.FAST }.modelId)
        assertTrue(settingsVm.uiState.value.lastConnectionTest?.success == true)

        // 若用户在高级配置独立绑定了 VISION，再保存单 API 时保留自定义 VISION
        settingsVm.saveModelProfile(
            ModelProfile(
                id = "custom_vision_1",
                providerId = "prov_primary",
                modelId = "deepseek-v4-pro",
                role = ModelRole.VISION,
                supportsVision = true,
                priority = 200
            )
        )
        settingsVm.saveSingleApiAndTest(
            providerId = "prov_primary",
            providerName = "DeepSeek",
            baseUrl = "https://api.deepseek.com/v1",
            rawApiKey = null,
            modelId = "deepseek-v4-pro"
        )
        val updatedModels = container.providerConfigRepository.modelsFlow.value
        assertEquals("deepseek-v4-pro", updatedModels.first { it.role == ModelRole.PLANNER }.modelId)
        assertTrue(updatedModels.any { it.id == "custom_vision_1" && it.role == ModelRole.VISION })

        // 拉取模型列表不匹配时给出替换建议
        assertEquals(
            "deepseek-flash",
            SingleApiModelHelper.findSuggestedReplacement("deepseek", listOf("deepseek-flash", "deepseek-v4-pro"))
        )
        assertEquals(
            null,
            SingleApiModelHelper.findSuggestedReplacement("deepseek-flash", listOf("deepseek-flash", "deepseek-v4-pro"))
        )
    }

    @Test
    fun `saving first provider automatically binds default PLANNER model and supports quick bind`() = runTest(testDispatcher) {
        val container = createContainer(accessibilityReady = true)
        val settingsVm = SettingsViewModel(container)

        settingsVm.saveProvider(
            config = ProviderConfig(
                id = "prov_ds",
                name = "DeepSeek",
                baseUrl = "https://api.deepseek.com/v1",
                apiKeyAlias = "alias_prov_ds"
            ),
            rawApiKey = "sk-deepseek-test-key"
        )

        val modelsAfterFirst = container.providerConfigRepository.modelsFlow.value
        val planners = modelsAfterFirst.filter { it.role == ModelRole.PLANNER }
        assertEquals(1, planners.size)
        assertEquals("deepseek-flash", planners.first().modelId)
        assertEquals("prov_ds", planners.first().providerId)

        // 再添加第二家服务商时，不重复覆盖已有 PLANNER
        settingsVm.saveProvider(
            config = ProviderConfig(
                id = "prov_qwen",
                name = "阿里云百炼",
                baseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1",
                apiKeyAlias = "alias_prov_qwen"
            ),
            rawApiKey = "sk-qwen-test-key"
        )
        assertEquals(1, container.providerConfigRepository.modelsFlow.value.count { it.role == ModelRole.PLANNER })

        // 一键绑定 VISION 模型
        settingsVm.quickBindModel("prov_qwen", "qwen-vl-max", ModelRole.VISION)
        val vision = container.providerConfigRepository.modelsFlow.value.firstOrNull { it.role == ModelRole.VISION }
        assertEquals("qwen-vl-max", vision?.modelId)
        assertTrue(vision?.supportsVision == true)
    }

    @Test
    fun `startAgentTask blocks with explicit guidance when PLANNER unbound or accessibility disconnected`() = runTest(testDispatcher) {
        // 场景 A：未绑定 PLANNER 模型
        val noModelContainer = createContainer(accessibilityReady = true)
        val chatVmA = ChatSessionViewModel(noModelContainer)
        chatVmA.startAgentTask("打开微信")

        val msgsA = chatVmA.uiState.value.messages
        assertEquals(2, msgsA.size)
        assertTrue(msgsA[1].content.contains("尚未绑定主规划模型 PLANNER"))
        assertEquals(TaskStatus.IDLE, chatVmA.uiState.value.taskRunState.status)

        // 场景 B：已绑定 PLANNER 但无障碍未连接
        val noA11yContainer = createContainer(accessibilityReady = false)
        noA11yContainer.providerConfigRepository.saveProvider(
            ProviderConfig("p1", "DeepSeek", "https://api.deepseek.com/v1", "alias_p1"),
            "sk-test-123456"
        )
        val chatVmB = ChatSessionViewModel(noA11yContainer)
        chatVmB.startAgentTask("打开微信")

        val msgsB = chatVmB.uiState.value.messages
        assertEquals(2, msgsB.size)
        assertTrue(msgsB[1].content.contains("无障碍服务未开启或已断开"))
        assertEquals(TaskStatus.IDLE, chatVmB.uiState.value.taskRunState.status)
    }

    @Test
    fun `agent failure surfaces real HTTP 401 reason instead of generic unexpected exception`() = runTest(testDispatcher) {
        val unauthorizedClient = object : LlmClient {
            override suspend fun listModels(provider: ProviderConfig) = ModelsFetchResult(false, emptyList(), 5L)
            override suspend fun testConnection(provider: ProviderConfig, preferredModelId: String?) = ConnectionTestResult(false, 5L)
            override suspend fun chatCompletion(provider: ProviderConfig, modelId: String, request: LlmChatRequest): LlmOutcome<LlmChatResponse> =
                LlmOutcome.Failure(LlmError.HttpError(401, "auth_error", "invalid_api_key", "Incorrect API key"))
            override fun streamChatCompletion(provider: ProviderConfig, modelId: String, request: LlmChatRequest): Flow<LlmStreamEvent> = flow {
                emit(LlmStreamEvent.Failed(LlmError.HttpError(401, "auth_error", "invalid_api_key", "Incorrect API key")))
            }
        }
        val container = createContainer(accessibilityReady = true, llmClient = unauthorizedClient)
        container.providerConfigRepository.saveProvider(
            ProviderConfig("p1", "DeepSeek", "https://api.deepseek.com/v1", "alias_p1"),
            "sk-invalid-key"
        )

        val chatVm = ChatSessionViewModel(container)
        chatVm.startAgentTask("打开学习通")

        val assistantMsg = chatVm.uiState.value.messages.last()
        assertFalse(assistantMsg.content.contains("未预期运行异常"))
        assertTrue("Expected real HTTP 401 message, got: ${assistantMsg.content}", assistantMsg.content.contains("HTTP 401"))
        val errorTrace = assistantMsg.traces.lastOrNull()
        assertTrue("Expected real error trace summary, got: ${errorTrace?.summary}", errorTrace?.summary?.contains("HTTP 401") == true)
    }

    private fun createContainer(
        accessibilityReady: Boolean,
        llmClient: LlmClient = StubSuccessLlmClient()
    ): PhoneUseAppContainer {
        val vault = TinkCredentialVault(InMemoryKeysetStorageBackend(), ioDispatcher = testDispatcher)
        val container = PhoneUseAppContainer.createForTesting(
            storageDir = tempFolder.newFolder(),
            credentialVault = vault,
            llmClient = llmClient,
            treeSource = object : AccessibilityTreeSource {
                override suspend fun captureTree(): RawWindowSnapshot = RawWindowSnapshot(
                    packageName = "com.phoneuse.agent",
                    screenWidth = 1080,
                    screenHeight = 2400,
                    rootNode = RawAccessibilityNode(
                        text = "桌面",
                        bounds = RectBounds(10, 10, 200, 100),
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
            accessibilityBackend = StubBackend(accessibilityReady),
            scope = CoroutineScope(SupervisorJob() + testDispatcher)
        )
        containersToClose += container
        return container
    }

    private class StubSuccessLlmClient : LlmClient {
        override suspend fun listModels(provider: ProviderConfig) = ModelsFetchResult(true, emptyList(), 10L, 200)
        override suspend fun testConnection(provider: ProviderConfig, preferredModelId: String?) = ConnectionTestResult(true, 10L, 200, 1)
        override suspend fun chatCompletion(provider: ProviderConfig, modelId: String, request: LlmChatRequest): LlmOutcome<LlmChatResponse> =
            LlmOutcome.Success(LlmChatResponse(modelUsed = modelId, content = """{"action":"finish","summary":"done"}""", latencyMs = 10L))
        override fun streamChatCompletion(provider: ProviderConfig, modelId: String, request: LlmChatRequest): Flow<LlmStreamEvent> = flow {
            emit(LlmStreamEvent.Completed(finishReason = "stop", fullContent = "ok", fullReasoningContent = ""))
        }
    }

    private class StubBackend(private val ready: Boolean) : AccessibilityBackend {
        override fun isReady(): Boolean = ready
        override suspend fun clickNode(nodeIndex: Int, bounds: RectBounds): Boolean = ready
        override suspend fun dispatchTap(xPx: Float, yPx: Float): Boolean = ready
        override suspend fun dispatchLongPress(xPx: Float, yPx: Float, durationMs: Long): Boolean = ready
        override suspend fun dispatchSwipe(startXPx: Float, startYPx: Float, endXPx: Float, endYPx: Float, durationMs: Long): Boolean = ready
        override suspend fun setNodeText(nodeIndex: Int?, bounds: RectBounds?, text: String, clearBeforeInput: Boolean, submitAfterInput: Boolean): Boolean = ready
        override suspend fun performPasteOnNode(nodeIndex: Int?, bounds: RectBounds?, clearBeforeInput: Boolean, submitAfterInput: Boolean): Boolean = ready
        override suspend fun performGlobalAction(action: AccessibilityGlobalAction): Boolean = ready
        override suspend fun pressKeyCode(keyCode: Int): Boolean = ready
        override suspend fun launchApp(packageName: String): Boolean = ready
        override suspend fun readClipboard(): String? = null
        override suspend fun writeClipboard(text: String): Boolean = true
        override suspend fun acquireWakeLock(timeoutMs: Long): Boolean = true
        override suspend fun releaseWakeLock(): Boolean = true
    }
}
