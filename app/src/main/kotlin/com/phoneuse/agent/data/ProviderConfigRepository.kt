package com.phoneuse.agent.data

import com.phoneuse.agent.contract.ModelProfile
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

/**
 * 服务商、模型绑定与双机本地互导仓库。
 * 严格遵循零明文密钥落盘原则：仅存 `apiKeyAlias`，密文走 [CredentialVault]。
 */
class ProviderConfigRepository(
    storageFile: File,
    private val credentialVault: CredentialVault,
    private val llmClient: LlmClient,
    private val transferCodec: ConfigTransferCodec = ConfigTransferCodec(credentialVault)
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

    suspend fun saveProvider(config: ProviderConfig, rawApiKey: String? = null) {
        if (!rawApiKey.isNullOrBlank()) {
            credentialVault.putApiKey(config.apiKeyAlias, rawApiKey.trim())
        }
        mutex.withLock {
            val updated = _providersFlow.value.associateBy { it.id }.toMutableMap()
            updated[config.id] = config
            persistLocked(updated.values.toList(), _modelsFlow.value)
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

    private fun persistLocked(providers: List<ProviderConfig>, models: List<ModelProfile>) {
        val data = ProviderStoreData(
            providers = providers.map(StoredProviderConfig::fromContract),
            models = models.map(StoredModelProfile::fromContract)
        )
        store.write(ProviderStoreData.serializer(), data)
        _providersFlow.value = providers
        _modelsFlow.value = models
    }
}
