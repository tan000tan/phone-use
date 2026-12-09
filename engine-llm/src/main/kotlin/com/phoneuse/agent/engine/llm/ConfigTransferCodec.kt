package com.phoneuse.agent.engine.llm

import com.phoneuse.agent.contract.ModelProfile
import com.phoneuse.agent.contract.ModelRole
import com.phoneuse.agent.contract.ProviderConfig
import com.google.crypto.tink.subtle.AesGcmJce
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.nio.charset.StandardCharsets
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * 配置互导模式：脱敏结构导出与口令加密导出。
 */
enum class ExportMode {
    REDACTED,
    ENCRYPTED
}

/**
 * 目标机导入冲突解决策略。
 */
enum class ImportConflictPolicy {
    OVERWRITE,
    SKIP_EXISTING
}

/**
 * 双机配置互导数据包。
 */
data class ConfigBundle(
    val providers: List<ProviderConfig>,
    val models: List<ModelProfile>
)

/**
 * 导入统计摘要。
 */
data class ImportResult(
    val importedProviders: Int,
    val skippedProviders: Int,
    val importedModels: Int,
    val skippedModels: Int,
    val restoredKeys: Int,
    val mode: ExportMode
)

/**
 * 导入后的完整配置状态与统计信息。
 */
data class ImportedConfigState(
    val providers: List<ProviderConfig>,
    val models: List<ModelProfile>,
    val result: ImportResult
)

/**
 * 配置导入导出异常（例如口令错误、格式损坏或版本不兼容）。
 */
class ConfigTransferException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/**
 * 双机本地配置互导编解码器（适配荣耀 500 Pro <-> 红米 K90 纯本地无云端迁移）。
 * - 脱敏模式：仅导出服务商结构、模型绑定与 `apiKeyAlias`，绝不含任何密钥；
 * - 加密模式：使用 PBKDF2WithHmacSHA256 派生 256-bit 密钥 + Tink AesGcmJce AEAD 加密含密钥的完整配置。
 */
class ConfigTransferCodec(
    private val credentialVault: CredentialVault,
    private val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }
) {

    @Serializable
    private data class ProviderDto(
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
            fun fromContract(config: ProviderConfig): ProviderDto = ProviderDto(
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
    private data class ModelDto(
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
            fun fromContract(profile: ModelProfile): ModelDto = ModelDto(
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
    private data class RedactedEnvelope(
        val schemaVersion: Int = SCHEMA_VERSION,
        val mode: ExportMode = ExportMode.REDACTED,
        val exportedAtMs: Long,
        val providers: List<ProviderDto>,
        val models: List<ModelDto>
    )

    @Serializable
    private data class SecretPayload(
        val providers: List<ProviderDto>,
        val models: List<ModelDto>,
        val secrets: Map<String, String>
    )

    @Serializable
    private data class EncryptedEnvelope(
        val schemaVersion: Int = SCHEMA_VERSION,
        val mode: ExportMode = ExportMode.ENCRYPTED,
        val exportedAtMs: Long,
        val kdf: String = KDF_ALGORITHM,
        val iterations: Int = KDF_ITERATIONS,
        val saltBase64: String,
        val ciphertextBase64: String,
        val aad: String = AAD_V1
    )

    @Serializable
    private data class EnvelopeHeader(
        val schemaVersion: Int = 0,
        val mode: ExportMode
    )

    suspend fun exportRedacted(
        bundle: ConfigBundle,
        exportedAtMs: Long = System.currentTimeMillis()
    ): String {
        val envelope = RedactedEnvelope(
            exportedAtMs = exportedAtMs,
            providers = bundle.providers.map(ProviderDto::fromContract),
            models = bundle.models.map(ModelDto::fromContract)
        )
        return json.encodeToString(envelope)
    }

    suspend fun exportEncrypted(
        bundle: ConfigBundle,
        passphrase: String,
        exportedAtMs: Long = System.currentTimeMillis()
    ): String {
        require(passphrase.isNotBlank()) { "Export passphrase must not be blank" }
        val secrets = linkedMapOf<String, String>()
        for (provider in bundle.providers) {
            val apiKey = credentialVault.getApiKey(provider.apiKeyAlias)
            if (!apiKey.isNullOrBlank()) {
                secrets[provider.apiKeyAlias] = apiKey
            }
        }

        val payload = SecretPayload(
            providers = bundle.providers.map(ProviderDto::fromContract),
            models = bundle.models.map(ModelDto::fromContract),
            secrets = secrets
        )
        val plaintextBytes = json.encodeToString(payload).toByteArray(StandardCharsets.UTF_8)
        val salt = ByteArray(SALT_LENGTH_BYTES).also { SecureRandom().nextBytes(it) }
        val derivedKey = deriveAesKey(passphrase, salt, KDF_ITERATIONS)
        val ciphertext = try {
            AesGcmJce(derivedKey).encrypt(plaintextBytes, AAD_V1.toByteArray(StandardCharsets.UTF_8))
        } finally {
            derivedKey.fill(0)
        }

        val envelope = EncryptedEnvelope(
            exportedAtMs = exportedAtMs,
            saltBase64 = Base64.getEncoder().encodeToString(salt),
            ciphertextBase64 = Base64.getEncoder().encodeToString(ciphertext)
        )
        return json.encodeToString(envelope)
    }

    suspend fun importBundle(
        payloadJson: String,
        passphrase: String? = null,
        existingProviders: List<ProviderConfig> = emptyList(),
        existingModels: List<ModelProfile> = emptyList(),
        conflictPolicy: ImportConflictPolicy = ImportConflictPolicy.OVERWRITE
    ): ImportedConfigState {
        val header = runCatching {
            json.decodeFromString<EnvelopeHeader>(payloadJson)
        }.getOrElse { ex ->
            throw ConfigTransferException("Invalid config transfer JSON format", ex)
        }
        if (header.schemaVersion != SCHEMA_VERSION) {
            throw ConfigTransferException("Unsupported config schema version: ${header.schemaVersion}")
        }

        return when (header.mode) {
            ExportMode.REDACTED -> importRedacted(
                payloadJson = payloadJson,
                existingProviders = existingProviders,
                existingModels = existingModels,
                conflictPolicy = conflictPolicy
            )
            ExportMode.ENCRYPTED -> importEncrypted(
                payloadJson = payloadJson,
                passphrase = passphrase,
                existingProviders = existingProviders,
                existingModels = existingModels,
                conflictPolicy = conflictPolicy
            )
        }
    }

    private fun importRedacted(
        payloadJson: String,
        existingProviders: List<ProviderConfig>,
        existingModels: List<ModelProfile>,
        conflictPolicy: ImportConflictPolicy
    ): ImportedConfigState {
        val envelope = runCatching {
            json.decodeFromString<RedactedEnvelope>(payloadJson)
        }.getOrElse { ex ->
            throw ConfigTransferException("Failed to decode redacted config envelope", ex)
        }
        val incomingProviders = validateContracts { envelope.providers.map(ProviderDto::toContract) }
        val incomingModels = validateContracts { envelope.models.map(ModelDto::toContract) }
        return mergeConfigs(
            incomingProviders = incomingProviders,
            incomingModels = incomingModels,
            existingProviders = existingProviders,
            existingModels = existingModels,
            conflictPolicy = conflictPolicy,
            restoredKeys = 0,
            mode = ExportMode.REDACTED
        )
    }

    private suspend fun importEncrypted(
        payloadJson: String,
        passphrase: String?,
        existingProviders: List<ProviderConfig>,
        existingModels: List<ModelProfile>,
        conflictPolicy: ImportConflictPolicy
    ): ImportedConfigState {
        if (passphrase.isNullOrBlank()) {
            throw ConfigTransferException("Passphrase is required for encrypted config import")
        }
        val envelope = runCatching {
            json.decodeFromString<EncryptedEnvelope>(payloadJson)
        }.getOrElse { ex ->
            throw ConfigTransferException("Failed to decode encrypted config envelope", ex)
        }
        if (envelope.kdf != KDF_ALGORITHM || envelope.iterations <= 0) {
            throw ConfigTransferException("Unsupported KDF configuration: ${envelope.kdf}")
        }

        val salt = runCatching { Base64.getDecoder().decode(envelope.saltBase64) }.getOrElse { ex ->
            throw ConfigTransferException("Invalid salt encoding", ex)
        }
        val ciphertext = runCatching { Base64.getDecoder().decode(envelope.ciphertextBase64) }.getOrElse { ex ->
            throw ConfigTransferException("Invalid ciphertext encoding", ex)
        }

        val derivedKey = deriveAesKey(passphrase, salt, envelope.iterations)
        val decryptedBytes = try {
            AesGcmJce(derivedKey).decrypt(ciphertext, envelope.aad.toByteArray(StandardCharsets.UTF_8))
        } catch (gse: GeneralSecurityException) {
            throw ConfigTransferException("Passphrase verification failed or ciphertext corrupted", gse)
        } finally {
            derivedKey.fill(0)
        }

        val inner = runCatching {
            json.decodeFromString<SecretPayload>(String(decryptedBytes, StandardCharsets.UTF_8))
        }.getOrElse { ex ->
            throw ConfigTransferException("Decrypted config payload is malformed", ex)
        }

        val incomingProviders = validateContracts { inner.providers.map(ProviderDto::toContract) }
        val incomingModels = validateContracts { inner.models.map(ModelDto::toContract) }

        val existingProviderIds = existingProviders.map { it.id }.toSet()
        val aliasesToRestore = linkedSetOf<String>()
        incomingProviders.forEach { provider ->
            val willSkip = conflictPolicy == ImportConflictPolicy.SKIP_EXISTING &&
                existingProviderIds.contains(provider.id)
            if (!willSkip) {
                aliasesToRestore.add(provider.apiKeyAlias)
            }
        }

        var restoredKeys = 0
        for (alias in aliasesToRestore) {
            val secret = inner.secrets[alias]
            if (!secret.isNullOrBlank()) {
                credentialVault.putApiKey(alias, secret)
                restoredKeys++
            }
        }

        return mergeConfigs(
            incomingProviders = incomingProviders,
            incomingModels = incomingModels,
            existingProviders = existingProviders,
            existingModels = existingModels,
            conflictPolicy = conflictPolicy,
            restoredKeys = restoredKeys,
            mode = ExportMode.ENCRYPTED
        )
    }

    private fun <T> validateContracts(block: () -> T): T =
        try {
            block()
        } catch (iae: IllegalArgumentException) {
            throw ConfigTransferException("Contract validation failed during import: ${iae.message}", iae)
        }

    private fun mergeConfigs(
        incomingProviders: List<ProviderConfig>,
        incomingModels: List<ModelProfile>,
        existingProviders: List<ProviderConfig>,
        existingModels: List<ModelProfile>,
        conflictPolicy: ImportConflictPolicy,
        restoredKeys: Int,
        mode: ExportMode
    ): ImportedConfigState {
        val providerMap = existingProviders.associateBy { it.id }.toMutableMap()
        var importedProviders = 0
        var skippedProviders = 0
        for (provider in incomingProviders) {
            if (providerMap.containsKey(provider.id) && conflictPolicy == ImportConflictPolicy.SKIP_EXISTING) {
                skippedProviders++
            } else {
                providerMap[provider.id] = provider
                importedProviders++
            }
        }

        val modelMap = existingModels.associateBy { it.id }.toMutableMap()
        var importedModels = 0
        var skippedModels = 0
        for (model in incomingModels) {
            if (modelMap.containsKey(model.id) && conflictPolicy == ImportConflictPolicy.SKIP_EXISTING) {
                skippedModels++
            } else {
                modelMap[model.id] = model
                importedModels++
            }
        }

        return ImportedConfigState(
            providers = providerMap.values.toList(),
            models = modelMap.values.toList(),
            result = ImportResult(
                importedProviders = importedProviders,
                skippedProviders = skippedProviders,
                importedModels = importedModels,
                skippedModels = skippedModels,
                restoredKeys = restoredKeys,
                mode = mode
            )
        )
    }

    private fun deriveAesKey(passphrase: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, iterations, KEY_LENGTH_BITS)
        val factory = SecretKeyFactory.getInstance(KDF_ALGORITHM)
        return try {
            factory.generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private companion object {
        const val SCHEMA_VERSION = 1
        const val KDF_ALGORITHM = "PBKDF2WithHmacSHA256"
        const val KDF_ITERATIONS = 120_000
        const val SALT_LENGTH_BYTES = 16
        const val KEY_LENGTH_BITS = 256
        const val AAD_V1 = "phone-use-config-export-v1"
    }
}
