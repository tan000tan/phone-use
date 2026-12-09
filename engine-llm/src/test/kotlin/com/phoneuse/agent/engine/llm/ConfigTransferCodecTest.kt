package com.phoneuse.agent.engine.llm

import com.phoneuse.agent.contract.ModelProfile
import com.phoneuse.agent.contract.ModelRole
import com.phoneuse.agent.contract.ProviderConfig
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ConfigTransferCodecTest {

    private fun sampleBundle(): ConfigBundle = ConfigBundle(
        providers = listOf(
            ProviderConfig(
                id = "p-deepseek",
                name = "DeepSeek",
                baseUrl = "https://api.deepseek.com/v1",
                apiKeyAlias = "alias_ds_main",
                customHeaders = mapOf("X-Device" to "Honor-500-Pro"),
                timeoutMs = 25_000L
            ),
            ProviderConfig(
                id = "p-bailian",
                name = "阿里云百炼",
                baseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1",
                apiKeyAlias = "alias_bailian_vl",
                timeoutMs = 45_000L
            )
        ),
        models = listOf(
            ModelProfile(
                id = "m-planner",
                providerId = "p-deepseek",
                modelId = "deepseek-chat",
                role = ModelRole.PLANNER,
                priority = 10,
                fallbackModelId = "m-vision"
            ),
            ModelProfile(
                id = "m-vision",
                providerId = "p-bailian",
                modelId = "qwen-vl-max",
                role = ModelRole.VISION,
                supportsVision = true,
                priority = 5
            )
        )
    )

    @Test
    fun redactedExportContainsZeroSecretsAndRestoresStructure() = runTest {
        val honorVault = TinkCredentialVault(InMemoryKeysetStorageBackend())
        val dsSecret = "sk-deepseek-honor-secret-111"
        val vlSecret = "sk-bailian-honor-secret-222"
        honorVault.putApiKey("alias_ds_main", dsSecret)
        honorVault.putApiKey("alias_bailian_vl", vlSecret)

        val honorCodec = ConfigTransferCodec(honorVault)
        val bundle = sampleBundle()
        val exportedJson = honorCodec.exportRedacted(bundle, exportedAtMs = 1_700_000_000_000L)

        // 脱敏 JSON 绝不能包含任何明文 API Key
        assertFalse(exportedJson.contains(dsSecret))
        assertFalse(exportedJson.contains(vlSecret))
        assertTrue(exportedJson.contains("REDACTED"))
        assertTrue(exportedJson.contains("alias_ds_main"))

        // 导入到红米 K90 设备：还原配置结构，不写入密钥
        val redmiVault = TinkCredentialVault(InMemoryKeysetStorageBackend())
        val redmiCodec = ConfigTransferCodec(redmiVault)
        val imported = redmiCodec.importBundle(exportedJson)

        assertEquals(bundle.providers, imported.providers)
        assertEquals(bundle.models, imported.models)
        assertEquals(ExportMode.REDACTED, imported.result.mode)
        assertEquals(0, imported.result.restoredKeys)
        assertNull(redmiVault.getApiKey("alias_ds_main"))
    }

    @Test
    fun encryptedExportMigratesKeysAcrossDevicesAndRejectsWrongPassphrase() = runTest {
        val honorVault = TinkCredentialVault(InMemoryKeysetStorageBackend())
        val dsSecret = "sk-deepseek-honor-secret-999"
        val vlSecret = "sk-bailian-honor-secret-888"
        honorVault.putApiKey("alias_ds_main", dsSecret)
        honorVault.putApiKey("alias_bailian_vl", vlSecret)

        val honorCodec = ConfigTransferCodec(honorVault)
        val bundle = sampleBundle()
        val passphrase = "HonorToRedmi#2026!"
        val encryptedJson = honorCodec.exportEncrypted(bundle, passphrase)

        // 加密导出的外层 JSON 不含任何明文 API Key 或 provider 名称
        assertFalse(encryptedJson.contains(dsSecret))
        assertFalse(encryptedJson.contains(vlSecret))
        assertFalse(encryptedJson.contains("DeepSeek"))
        assertTrue(encryptedJson.contains("ENCRYPTED"))

        val redmiVault = TinkCredentialVault(InMemoryKeysetStorageBackend())
        redmiVault.putApiKey("existing_local_alias", "sk-keep-me")
        val redmiCodec = ConfigTransferCodec(redmiVault)

        // 错误口令必须失败且不污染现有保险库
        assertThrows(ConfigTransferException::class.java) {
            kotlinx.coroutines.runBlocking {
                redmiCodec.importBundle(encryptedJson, passphrase = "WrongPassword!")
            }
        }
        assertEquals("sk-keep-me", redmiVault.getApiKey("existing_local_alias"))
        assertNull(redmiVault.getApiKey("alias_ds_main"))

        // 正确口令成功还原完整配置与所有 API Key
        val imported = redmiCodec.importBundle(encryptedJson, passphrase = passphrase)
        assertEquals(ExportMode.ENCRYPTED, imported.result.mode)
        assertEquals(2, imported.result.importedProviders)
        assertEquals(2, imported.result.importedModels)
        assertEquals(2, imported.result.restoredKeys)
        assertEquals(dsSecret, redmiVault.getApiKey("alias_ds_main"))
        assertEquals(vlSecret, redmiVault.getApiKey("alias_bailian_vl"))
        assertEquals("sk-keep-me", redmiVault.getApiKey("existing_local_alias"))
    }

    @Test
    fun importConflictPolicySupportsSkipExistingAndOverwrite() = runTest {
        val sourceVault = TinkCredentialVault(InMemoryKeysetStorageBackend())
        sourceVault.putApiKey("alias_ds_main", "sk-new-from-honor")
        val sourceCodec = ConfigTransferCodec(sourceVault)
        val bundle = ConfigBundle(
            providers = listOf(sampleBundle().providers.first()),
            models = listOf(sampleBundle().models.first())
        )
        val encrypted = sourceCodec.exportEncrypted(bundle, "sync-pass-123")

        val targetVault = TinkCredentialVault(InMemoryKeysetStorageBackend())
        targetVault.putApiKey("alias_ds_main", "sk-existing-on-redmi")
        val existingProvider = ProviderConfig(
            id = "p-deepseek",
            name = "Existing Local DeepSeek",
            baseUrl = "https://local.mirror/v1",
            apiKeyAlias = "alias_ds_main"
        )
        val existingModel = ModelProfile(
            id = "m-planner",
            providerId = "p-deepseek",
            modelId = "local-model",
            role = ModelRole.PLANNER
        )
        val targetCodec = ConfigTransferCodec(targetVault)

        // SKIP_EXISTING：保留目标设备原配置与原密钥
        val skipped = targetCodec.importBundle(
            payloadJson = encrypted,
            passphrase = "sync-pass-123",
            existingProviders = listOf(existingProvider),
            existingModels = listOf(existingModel),
            conflictPolicy = ImportConflictPolicy.SKIP_EXISTING
        )
        assertEquals(0, skipped.result.importedProviders)
        assertEquals(1, skipped.result.skippedProviders)
        assertEquals("Existing Local DeepSeek", skipped.providers.first().name)
        assertEquals("sk-existing-on-redmi", targetVault.getApiKey("alias_ds_main"))

        // OVERWRITE：覆盖目标设备配置与密钥
        val overwritten = targetCodec.importBundle(
            payloadJson = encrypted,
            passphrase = "sync-pass-123",
            existingProviders = listOf(existingProvider),
            existingModels = listOf(existingModel),
            conflictPolicy = ImportConflictPolicy.OVERWRITE
        )
        assertEquals(1, overwritten.result.importedProviders)
        assertEquals("DeepSeek", overwritten.providers.first().name)
        assertEquals("sk-new-from-honor", targetVault.getApiKey("alias_ds_main"))
    }
}
