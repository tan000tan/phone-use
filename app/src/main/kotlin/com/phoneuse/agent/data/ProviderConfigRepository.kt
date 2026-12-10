package com.phoneuse.agent.data

import com.phoneuse.agent.contract.ModelProfile
import com.phoneuse.agent.contract.ModelRole
import com.phoneuse.agent.contract.ProviderConfig
import com.phoneuse.agent.engine.llm.ApiKeyMasker
import com.phoneuse.agent.engine.llm.ConfigBundle
import com.phoneuse.agent.engine.llm.ConfigTransferCodec
import com.phoneuse.agent.engine.llm.ConnectionTestResult
import com.phoneuse.agent.engine.llm.CredentialVault
import com.phoneuse.agent.engine.llm.ExportMode
import com.phoneuse.agent.engine.llm.ImportConflictPolicy
import com.phoneuse.agent.engine.llm.ImportedConfigState
import com.phoneuse.agent.engine.llm.LlmClient
import com.phoneuse.agent.engine.llm.LlmError
import com.phoneuse.agent.engine.llm.ModelsFetchResult
import com.phoneuse.agent.engine.llm.ProviderPresets
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 服务商、模型绑定与双机本地互导仓库。
 * 严格遵循零明文密钥落盘原则：仅存 `apiKeyAlias`，密文走 [CredentialVault]。
 */
class ProviderConfigRepository(
    storageFile: File,
    private val credentialVault: CredentialVault,
    private val llmClient: LlmClient,
    private val transferCodec: ConfigTransferCodec = ConfigTransferCodec(credentialVault),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val store = AtomicJsonStore(storageFile)
    private val mutex = Mutex()

    private val initialStore: ProviderStoreData = store.readOrDefault(ProviderStoreData.serializer()) {
        ProviderStoreData()
    }

    private val _providersFlow = MutableStateFlow(initialStore.providers.map { it.toContract() })
    val providersFlow: StateFlow<List<ProviderConfig>> = _providersFlow.asStateFlow()

    private val _modelsFlow = MutableStateFlow(initialStore.models.map { it.toContract() })
    val modelsFlow: StateFlow<List<ModelProfile>> = _modelsFlow.asStateFlow()

    private val _maskedKeysFlow = MutableStateFlow<Map<String, String>>(emptyMap())
    val maskedKeysFlow: StateFlow<Map<String, String>> = _maskedKeysFlow.asStateFlow()

    /**
     * 单 API 极简保存：保存主服务商与 API Key，并自动将该模型同步绑定至 PLANNER / VISION / FAST
     * （若未单独在高级配置中添加独立多角色配置，则全角色自动使用该 API）。
     */
    suspend fun saveSingleApiConfig(
        config: ProviderConfig,
        rawApiKey: String?,
        modelId: String
    ) {
        val trimmedModel = modelId.trim().ifEmpty { inferDefaultPlannerModelId(config) }
        if (!rawApiKey.isNullOrBlank()) {
            credentialVault.putApiKey(config.apiKeyAlias, rawApiKey.trim())
        }
        mutex.withLock {
            val updatedProviders = _providersFlow.value.associateBy { it.id }.toMutableMap()
            updatedProviders[config.id] = config.copy(enabled = true)

            val currentModels = _modelsFlow.value.toMutableList()
            val topPriority = (currentModels.maxOfOrNull { it.priority } ?: 90).coerceAtLeast(100) + 10

            fun upsertAutoRole(role: ModelRole, supportsVision: Boolean) {
                val hasCustomRoleBinding = currentModels.any {
                    it.role == role && !it.id.startsWith(SINGLE_AUTO_PREFIX) && !it.id.startsWith("planner_auto_")
                }
                if (role != ModelRole.PLANNER && hasCustomRoleBinding) {
                    return
                }
                val autoId = "$SINGLE_AUTO_PREFIX${role.name.lowercase()}"
                currentModels.removeAll {
                    it.id == autoId || (role == ModelRole.PLANNER && it.id.startsWith("planner_auto_"))
                }
                currentModels.add(
                    ModelProfile(
                        id = autoId,
                        providerId = config.id,
                        modelId = trimmedModel,
                        role = role,
                        supportsVision = supportsVision,
                        priority = topPriority
                    )
                )
            }

            upsertAutoRole(ModelRole.PLANNER, supportsVision = false)
            upsertAutoRole(ModelRole.VISION, supportsVision = true)
            upsertAutoRole(ModelRole.FAST, supportsVision = false)

            persistLocked(updatedProviders.values.toList(), currentModels)
        }
        refreshMaskedKeys()
    }

    suspend fun saveProvider(
        config: ProviderConfig,
        rawApiKey: String? = null,
        autoBindDefaultPlanner: Boolean = true
    ) {
        if (!rawApiKey.isNullOrBlank()) {
            credentialVault.putApiKey(config.apiKeyAlias, rawApiKey.trim())
        }
        mutex.withLock {
            val updated = _providersFlow.value.associateBy { it.id }.toMutableMap()
            updated[config.id] = config
            val currentModels = _modelsFlow.value
            val nextModels = if (
                autoBindDefaultPlanner &&
                config.enabled &&
                currentModels.none { it.role == ModelRole.PLANNER }
            ) {
                val defaultModelId = inferDefaultPlannerModelId(config)
                currentModels + ModelProfile(
                    id = "planner_auto_${config.id}",
                    providerId = config.id,
                    modelId = defaultModelId,
                    role = ModelRole.PLANNER,
                    supportsVision = false,
                    priority = 100
                )
            } else {
                currentModels
            }
            persistLocked(updated.values.toList(), nextModels)
        }
        refreshMaskedKeys()
    }

    suspend fun deleteProvider(providerId: String) {
        var aliasToDelete: String? = null
        mutex.withLock {
            val existing = _providersFlow.value.firstOrNull { it.id == providerId }
            val remainingProviders = _providersFlow.value.filterNot { it.id == providerId }
            val remainingModels = _modelsFlow.value.filterNot { it.providerId == providerId }
            if (existing != null && remainingProviders.none { it.apiKeyAlias == existing.apiKeyAlias }) {
                aliasToDelete = existing.apiKeyAlias
            }
            persistLocked(remainingProviders, remainingModels)
        }
        aliasToDelete?.let { credentialVault.removeApiKey(it) }
        refreshMaskedKeys()
    }

    suspend fun saveModelProfile(profile: ModelProfile) {
        mutex.withLock {
            val updated = _modelsFlow.value.associateBy { it.id }.toMutableMap()
            updated[profile.id] = profile
            persistLocked(_providersFlow.value, updated.values.toList())
        }
    }

    suspend fun deleteModelProfile(profileId: String) {
        mutex.withLock {
            val remaining = _modelsFlow.value.filterNot { it.id == profileId }
            persistLocked(_providersFlow.value, remaining)
        }
    }

    suspend fun fetchModels(providerId: String): ModelsFetchResult {
        val provider = _providersFlow.value.firstOrNull { it.id == providerId }
            ?: return ModelsFetchResult(
                success = false,
                latencyMs = 0L,
                error = LlmError.InvalidConfig("Provider '$providerId' not found")
            )
        return llmClient.listModels(provider)
    }

    suspend fun fetchModelsForPreview(provider: ProviderConfig, rawApiKey: String?): ModelsFetchResult {
        if (!rawApiKey.isNullOrBlank()) {
            credentialVault.putApiKey(provider.apiKeyAlias, rawApiKey.trim())
        }
        return llmClient.listModels(provider)
    }

    suspend fun testConnection(providerId: String, preferredModelId: String? = null): ConnectionTestResult {
        val provider = _providersFlow.value.firstOrNull { it.id == providerId }
            ?: return ConnectionTestResult(
                success = false,
                latencyMs = 0L,
                error = LlmError.InvalidConfig("Provider '$providerId' not found")
            )
        return llmClient.testConnection(provider, preferredModelId)
    }

    suspend fun exportConfig(mode: ExportMode, passphrase: String? = null): String {
        val bundle = ConfigBundle(
            providers = _providersFlow.value,
            models = _modelsFlow.value
        )
        return when (mode) {
            ExportMode.REDACTED -> transferCodec.exportRedacted(bundle)
            ExportMode.ENCRYPTED -> transferCodec.exportEncrypted(
                bundle = bundle,
                passphrase = requireNotNull(passphrase?.takeIf { it.isNotBlank() }) {
                    "Encrypted export requires non-blank passphrase"
                }
            )
        }
    }

    suspend fun importConfig(
        payloadJson: String,
        passphrase: String? = null,
        conflictPolicy: ImportConflictPolicy = ImportConflictPolicy.OVERWRITE
    ): ImportedConfigState {
        val imported = mutex.withLock {
            val state = transferCodec.importBundle(
                payloadJson = payloadJson,
                passphrase = passphrase,
                existingProviders = _providersFlow.value,
                existingModels = _modelsFlow.value,
                conflictPolicy = conflictPolicy
            )
            persistLocked(state.providers, state.models)
            state
        }
        refreshMaskedKeys()
        return imported
    }

    suspend fun refreshMaskedKeys() {
        val aliases = _providersFlow.value.map { it.apiKeyAlias }.distinct()
        val masked = linkedMapOf<String, String>()
        for (alias in aliases) {
            val secret = credentialVault.getApiKey(alias)
            if (!secret.isNullOrBlank()) {
                masked[alias] = ApiKeyMasker.mask(secret)
            }
        }
        _maskedKeysFlow.value = masked
    }

    private suspend fun persistLocked(providers: List<ProviderConfig>, models: List<ModelProfile>) {
        val data = ProviderStoreData(
            providers = providers.map(StoredProviderConfig::fromContract),
            models = models.map(StoredModelProfile::fromContract)
        )
        withContext(ioDispatcher) {
            store.write(ProviderStoreData.serializer(), data)
        }
        _providersFlow.value = providers
        _modelsFlow.value = models
    }

    private fun inferDefaultPlannerModelId(config: ProviderConfig): String {
        val urlLower = config.baseUrl.lowercase()
        val nameLower = config.name.lowercase()
        ProviderPresets.all.firstOrNull { preset ->
            preset.defaultModelId.isNotBlank() && (
                (preset.defaultBaseUrl.isNotBlank() && urlLower.contains(preset.defaultBaseUrl.lowercase().substringAfter("://").substringBefore("/"))) ||
                    nameLower.contains(preset.displayName.lowercase().substringBefore("（"))
                )
        }?.let { return it.defaultModelId }
        return when {
            urlLower.contains("deepseek") || nameLower.contains("deepseek") -> "deepseek-flash"
            urlLower.contains("dashscope") || nameLower.contains("百炼") || nameLower.contains("qwen") -> "qwen-plus"
            urlLower.contains("bigmodel") || nameLower.contains("智谱") || nameLower.contains("zhipu") -> "glm-4-plus"
            urlLower.contains("siliconflow") || nameLower.contains("硅基") -> "Qwen/Qwen2.5-72B-Instruct"
            urlLower.contains("volces") || nameLower.contains("火山") -> "doubao-1-5-pro-32k"
            else -> "gpt-4o-mini"
        }
    }

    companion object {
        const val SINGLE_AUTO_PREFIX = "single_auto_"
    }
}
