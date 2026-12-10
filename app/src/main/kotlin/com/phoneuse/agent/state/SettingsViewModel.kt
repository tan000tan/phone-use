package com.phoneuse.agent.state

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.phoneuse.agent.contract.ActionCategory
import com.phoneuse.agent.contract.ModelProfile
import com.phoneuse.agent.contract.ModelRole
import com.phoneuse.agent.contract.ProviderConfig
import com.phoneuse.agent.contract.SafetyPolicy
import com.phoneuse.agent.data.UiPreferences
import com.phoneuse.agent.di.PhoneUseAppContainer
import com.phoneuse.agent.engine.llm.ConnectionTestResult
import com.phoneuse.agent.engine.llm.ExportMode
import com.phoneuse.agent.engine.llm.ImportConflictPolicy
import com.phoneuse.agent.engine.llm.ImportResult
import com.phoneuse.agent.engine.llm.LlmError
import com.phoneuse.agent.engine.llm.ProviderPresetId
import com.phoneuse.agent.engine.llm.ProviderPresetTemplate
import com.phoneuse.agent.engine.llm.ProviderPresets
import com.phoneuse.agent.engine.llm.RemoteModelInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.util.UUID

data class SettingsUiState(
    val presets: List<ProviderPresetTemplate> = ProviderPresets.all,
    val providers: List<ProviderConfig> = emptyList(),
    val models: List<ModelProfile> = emptyList(),
    val maskedKeys: Map<String, String> = emptyMap(),
    val safetyPolicy: SafetyPolicy = SafetyPolicy(),
    val uiPreferences: UiPreferences = UiPreferences(),
    val fetchedModels: List<RemoteModelInfo> = emptyList(),
    val lastFetchedProviderId: String? = null,
    val lastConnectionTest: ConnectionTestResult? = null,
    val lastExportPayload: String? = null,
    val lastImportResult: ImportResult? = null,
    val isBusy: Boolean = false,
    val errorMessage: String? = null
)

/**
 * 服务商、单 API 一键全绑定、模型路由、双机本地配置互导、安全门禁与自定义交互偏好 ViewModel。
 */
class SettingsViewModel(
    private val container: PhoneUseAppContainer
) : ViewModel() {

    private val fetchedModelsFlow = MutableStateFlow<List<RemoteModelInfo>>(emptyList())
    private val lastFetchedProviderIdFlow = MutableStateFlow<String?>(null)
    private val lastConnectionTestFlow = MutableStateFlow<ConnectionTestResult?>(null)
    private val lastExportPayloadFlow = MutableStateFlow<String?>(null)
    private val lastImportResultFlow = MutableStateFlow<ImportResult?>(null)
    private val isBusyFlow = MutableStateFlow(false)
    private val errorMessageFlow = MutableStateFlow<String?>(null)

    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            val dataSlice = combine(
                container.providerConfigRepository.providersFlow,
                container.providerConfigRepository.modelsFlow,
                container.providerConfigRepository.maskedKeysFlow,
                container.appSettingsRepository.safetyPolicyFlow,
                container.appSettingsRepository.uiPreferencesFlow
            ) { providers, models, maskedKeys, policy, prefs ->
                DataSlice(providers, models, maskedKeys, policy, prefs)
            }

            val opSlice = combine(
                fetchedModelsFlow,
                lastFetchedProviderIdFlow,
                lastConnectionTestFlow,
                lastExportPayloadFlow,
                lastImportResultFlow
            ) { fetched, fetchedProviderId, connTest, exportPayload, importRes ->
                OpSlice(fetched, fetchedProviderId, connTest, exportPayload, importRes)
            }

            combine(dataSlice, opSlice, isBusyFlow, errorMessageFlow) { data, op, busy, err ->
                SettingsUiState(
                    presets = ProviderPresets.all,
                    providers = data.providers,
                    models = data.models,
                    maskedKeys = data.maskedKeys,
                    safetyPolicy = data.policy,
                    uiPreferences = data.prefs,
                    fetchedModels = op.fetched,
                    lastFetchedProviderId = op.fetchedProviderId,
                    lastConnectionTest = op.connTest,
                    lastExportPayload = op.exportPayload,
                    lastImportResult = op.importRes,
                    isBusy = busy,
                    errorMessage = err
                )
            }.collect { next ->
                _uiState.value = next
            }
        }
    }

    /**
     * 极简模式核心动作：保存单一服务商 + API Key + 模型名称，
     * 自动同步绑定 `PLANNER`、`VISION`、`FAST` 并执行连通性测试。
     */
    fun saveSingleApiAndTest(
        providerId: String,
        providerName: String,
        baseUrl: String,
        rawApiKey: String?,
        modelId: String,
        runConnectionTest: Boolean = true
    ) {
        val cleanUrl = baseUrl.trim()
        val cleanModel = modelId.trim()
        if (cleanUrl.isEmpty()) {
            errorMessageFlow.value = "请先填写 Base URL"
            return
        }
        if (cleanModel.isEmpty()) {
            errorMessageFlow.value = "请先填写或拉取模型名称"
            return
        }
        viewModelScope.launch {
            isBusyFlow.value = true
            errorMessageFlow.value = null
            try {
                val existing = container.providerConfigRepository.providersFlow.value
                    .firstOrNull { it.id == providerId }
                val config = ProviderConfig(
                    id = providerId,
                    name = providerName.trim().ifEmpty { "默认 API" },
                    baseUrl = cleanUrl,
                    apiKeyAlias = existing?.apiKeyAlias ?: "alias_$providerId",
                    customHeaders = existing?.customHeaders ?: emptyMap(),
                    timeoutMs = existing?.timeoutMs ?: 30_000L,
                    enabled = true
                )
                container.providerConfigRepository.saveSingleApiConfig(
                    config = config,
                    rawApiKey = rawApiKey,
                    modelId = cleanModel
                )
                if (runConnectionTest) {
                    val result = container.providerConfigRepository.testConnection(providerId, cleanModel)
                    lastConnectionTestFlow.value = result
                    if (!result.success) {
                        errorMessageFlow.value = result.error?.let(::formatLlmError) ?: "连通性测试失败"
                    }
                }
            } catch (t: Throwable) {
                errorMessageFlow.value = t.message ?: "保存配置失败"
            } finally {
                isBusyFlow.value = false
            }
        }
    }

    /**
     * 在主配置卡直接拉取服务商 `/models`（支持草稿未点击“保存并测试”前直接拉取）。
     */
    fun fetchModelsForDraft(
        providerId: String,
        providerName: String,
        baseUrl: String,
        rawApiKey: String?
    ) {
        val cleanUrl = baseUrl.trim()
        if (cleanUrl.isEmpty()) {
            errorMessageFlow.value = "请先填写 Base URL 再拉取模型"
            return
        }
        viewModelScope.launch {
            isBusyFlow.value = true
            errorMessageFlow.value = null
            try {
                val existing = container.providerConfigRepository.providersFlow.value
                    .firstOrNull { it.id == providerId }
                val preview = ProviderConfig(
                    id = providerId,
                    name = providerName.trim().ifEmpty { "默认 API" },
                    baseUrl = cleanUrl,
                    apiKeyAlias = existing?.apiKeyAlias ?: "alias_$providerId",
                    customHeaders = existing?.customHeaders ?: emptyMap(),
                    timeoutMs = existing?.timeoutMs ?: 30_000L,
                    enabled = true
                )
                val result = container.providerConfigRepository.fetchModelsForPreview(preview, rawApiKey)
                if (result.success) {
                    fetchedModelsFlow.value = result.models
                    lastFetchedProviderIdFlow.value = providerId
                    container.providerConfigRepository.refreshMaskedKeys()
                } else {
                    errorMessageFlow.value = result.error?.let(::formatLlmError) ?: "拉取 /models 失败"
                }
            } finally {
                isBusyFlow.value = false
            }
        }
    }

    fun saveProviderFromPreset(
        presetId: ProviderPresetId,
        providerId: String,
        rawApiKey: String?,
        customBaseUrl: String? = null,
        customName: String? = null,
        customHeaders: Map<String, String> = emptyMap(),
        timeoutMs: Long? = null
    ) {
        viewModelScope.launch {
            runCatching {
                val config = ProviderPresets.createProviderConfig(
                    presetId = presetId,
                    id = providerId,
                    apiKeyAlias = "alias_$providerId",
                    customBaseUrl = customBaseUrl,
                    customName = customName,
                    customHeaders = customHeaders,
                    timeoutMs = timeoutMs
                )
                container.providerConfigRepository.saveProvider(config, rawApiKey)
            }.onFailure { ex ->
                errorMessageFlow.value = ex.message ?: "保存服务商配置失败"
            }
        }
    }

    fun saveProvider(config: ProviderConfig, rawApiKey: String? = null) {
        viewModelScope.launch {
            runCatching {
                container.providerConfigRepository.saveProvider(config, rawApiKey)
            }.onFailure { ex ->
                errorMessageFlow.value = ex.message ?: "保存服务商配置失败"
            }
        }
    }

    fun deleteProvider(providerId: String) {
        viewModelScope.launch {
            container.providerConfigRepository.deleteProvider(providerId)
        }
    }

    fun saveModelProfile(profile: ModelProfile) {
        viewModelScope.launch {
            container.providerConfigRepository.saveModelProfile(profile)
        }
    }

    fun deleteModelProfile(profileId: String) {
        viewModelScope.launch {
            container.providerConfigRepository.deleteModelProfile(profileId)
        }
    }

    fun fetchModels(providerId: String) {
        viewModelScope.launch {
            isBusyFlow.value = true
            errorMessageFlow.value = null
            try {
                val result = container.providerConfigRepository.fetchModels(providerId)
                if (result.success) {
                    fetchedModelsFlow.value = result.models
                    lastFetchedProviderIdFlow.value = providerId
                } else {
                    errorMessageFlow.value = result.error?.let(::formatLlmError) ?: "拉取 /models 失败"
                }
            } finally {
                isBusyFlow.value = false
            }
        }
    }

    fun quickBindModel(providerId: String, modelId: String, role: ModelRole) {
        val trimmed = modelId.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            val existing = container.providerConfigRepository.modelsFlow.value
                .firstOrNull { it.role == role && it.providerId == providerId && it.modelId == trimmed }
            val topPriority = (container.providerConfigRepository.modelsFlow.value
                .filter { it.role == role }
                .maxOfOrNull { it.priority } ?: 90) + 10
            val profile = existing?.copy(priority = topPriority) ?: ModelProfile(
                id = "${role.name.lowercase()}_${UUID.randomUUID().toString().take(8)}",
                providerId = providerId,
                modelId = trimmed,
                role = role,
                supportsVision = role == ModelRole.VISION,
                priority = topPriority
            )
            container.providerConfigRepository.saveModelProfile(profile)
        }
    }

    fun testConnection(providerId: String, preferredModelId: String? = null) {
        viewModelScope.launch {
            isBusyFlow.value = true
            errorMessageFlow.value = null
            try {
                val result = container.providerConfigRepository.testConnection(providerId, preferredModelId)
                lastConnectionTestFlow.value = result
                if (!result.success) {
                    errorMessageFlow.value = result.error?.let(::formatLlmError) ?: "连通性测试失败"
                }
            } finally {
                isBusyFlow.value = false
            }
        }
    }

    fun exportConfig(mode: ExportMode, passphrase: String? = null) {
        viewModelScope.launch {
            isBusyFlow.value = true
            errorMessageFlow.value = null
            try {
                lastExportPayloadFlow.value = container.providerConfigRepository.exportConfig(mode, passphrase)
            } catch (t: Throwable) {
                errorMessageFlow.value = t.message ?: "配置导出失败"
            } finally {
                isBusyFlow.value = false
            }
        }
    }

    fun importConfig(
        payloadJson: String,
        passphrase: String? = null,
        conflictPolicy: ImportConflictPolicy = ImportConflictPolicy.OVERWRITE
    ) {
        viewModelScope.launch {
            isBusyFlow.value = true
            errorMessageFlow.value = null
            try {
                val imported = container.providerConfigRepository.importConfig(payloadJson, passphrase, conflictPolicy)
                lastImportResultFlow.value = imported.result
            } catch (t: Throwable) {
                errorMessageFlow.value = t.message ?: "配置导入失败"
            } finally {
                isBusyFlow.value = false
            }
        }
    }

    fun updateApprovalCategories(categories: Set<ActionCategory>) {
        viewModelScope.launch {
            container.appSettingsRepository.updateApprovalCategories(categories)
        }
    }

    fun addForbiddenPackage(packageName: String) {
        viewModelScope.launch {
            container.appSettingsRepository.addForbiddenPackage(packageName)
        }
    }

    fun removeForbiddenPackage(packageName: String) {
        viewModelScope.launch {
            container.appSettingsRepository.removeForbiddenPackage(packageName)
        }
    }

    fun updateUiPreferences(transform: (UiPreferences) -> UiPreferences) {
        viewModelScope.launch {
            container.appSettingsRepository.updateUiPreferences(transform)
            container.overlayStateStore.setVisualOverlayEnabled(
                container.appSettingsRepository.uiPreferencesFlow.value.visualOverlayEnabled
            )
        }
    }

    fun clearError() {
        errorMessageFlow.value = null
    }

    suspend fun generateExportPayload(mode: ExportMode, passphrase: String? = null): String =
        container.providerConfigRepository.exportConfig(mode, passphrase).also {
            lastExportPayloadFlow.value = it
        }

    private data class DataSlice(
        val providers: List<ProviderConfig>,
        val models: List<ModelProfile>,
        val maskedKeys: Map<String, String>,
        val policy: SafetyPolicy,
        val prefs: UiPreferences
    )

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
        is LlmError.ParseError -> "响应解析失败：${error.message}"
        is LlmError.NoRouteAvailable -> "未绑定可用模型：${error.message}"
    }

    private data class OpSlice(
        val fetched: List<RemoteModelInfo>,
        val fetchedProviderId: String?,
        val connTest: ConnectionTestResult?,
        val exportPayload: String?,
        val importRes: ImportResult?
    )
}
