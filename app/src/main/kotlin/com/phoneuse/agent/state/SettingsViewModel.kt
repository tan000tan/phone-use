package com.phoneuse.agent.state

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.phoneuse.agent.contract.ActionCategory
import com.phoneuse.agent.contract.ModelProfile
import com.phoneuse.agent.contract.ProviderConfig
import com.phoneuse.agent.contract.SafetyPolicy
import com.phoneuse.agent.data.UiPreferences
import com.phoneuse.agent.di.PhoneUseAppContainer
import com.phoneuse.agent.engine.llm.ConnectionTestResult
import com.phoneuse.agent.engine.llm.ExportMode
import com.phoneuse.agent.engine.llm.ImportConflictPolicy
import com.phoneuse.agent.engine.llm.ImportResult
import com.phoneuse.agent.engine.llm.ProviderPresetId
import com.phoneuse.agent.engine.llm.ProviderPresetTemplate
import com.phoneuse.agent.engine.llm.ProviderPresets
import com.phoneuse.agent.engine.llm.RemoteModelInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

data class SettingsUiState(
    val presets: List<ProviderPresetTemplate> = ProviderPresets.all,
    val providers: List<ProviderConfig> = emptyList(),
    val models: List<ModelProfile> = emptyList(),
    val maskedKeys: Map<String, String> = emptyMap(),
    val safetyPolicy: SafetyPolicy = SafetyPolicy(),
    val uiPreferences: UiPreferences = UiPreferences(),
    val fetchedModels: List<RemoteModelInfo> = emptyList(),
    val lastConnectionTest: ConnectionTestResult? = null,
    val lastExportPayload: String? = null,
    val lastImportResult: ImportResult? = null,
    val isBusy: Boolean = false,
    val errorMessage: String? = null
)

/**
 * 服务商、模型绑定、双机本地配置互导、安全门禁与自定义交互偏好 ViewModel。
 */
class SettingsViewModel(
    private val container: PhoneUseAppContainer
) : ViewModel() {

    private val fetchedModelsFlow = MutableStateFlow<List<RemoteModelInfo>>(emptyList())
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
                lastConnectionTestFlow,
                lastExportPayloadFlow,
                lastImportResultFlow,
                isBusyFlow
            ) { fetched, connTest, exportPayload, importRes, busy ->
                OpSlice(fetched, connTest, exportPayload, importRes, busy)
            }

            combine(dataSlice, opSlice, errorMessageFlow) { data, op, err ->
                SettingsUiState(
                    presets = ProviderPresets.all,
                    providers = data.providers,
                    models = data.models,
                    maskedKeys = data.maskedKeys,
                    safetyPolicy = data.policy,
                    uiPreferences = data.prefs,
                    fetchedModels = op.fetched,
                    lastConnectionTest = op.connTest,
                    lastExportPayload = op.exportPayload,
                    lastImportResult = op.importRes,
                    isBusy = op.busy,
                    errorMessage = err
                )
            }.collect { next ->
                _uiState.value = next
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
                } else {
                    errorMessageFlow.value = result.error?.toString() ?: "拉取 /models 失败"
                }
            } finally {
                isBusyFlow.value = false
            }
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
                    errorMessageFlow.value = result.error?.toString() ?: "连通性测试失败"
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

    private data class OpSlice(
        val fetched: List<RemoteModelInfo>,
        val connTest: ConnectionTestResult?,
        val exportPayload: String?,
        val importRes: ImportResult?,
        val busy: Boolean
    )
}
