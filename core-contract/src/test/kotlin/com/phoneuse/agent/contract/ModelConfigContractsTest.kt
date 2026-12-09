package com.phoneuse.agent.contract

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelConfigContractsTest {

    @Test
    fun modelRoleIncludesEmbeddingReservation() {
        assertEquals(
            setOf(
                ModelRole.PLANNER,
                ModelRole.VISION,
                ModelRole.FAST,
                ModelRole.STT,
                ModelRole.EMBEDDING
            ),
            ModelRole.entries.toSet()
        )
    }

    @Test
    fun providerConfigAcceptsValidAliasesAndDefaults() {
        val validAliases = listOf(
            "openai_main",
            "deepseek-prod-key",
            "siliconflow.v1",
            "alias_64_" + "a".repeat(55)
        )
        validAliases.forEachIndexed { idx, alias ->
            val config = ProviderConfig(
                id = "provider-$idx",
                name = "Provider $idx",
                baseUrl = "https://api.example.com/v1",
                apiKeyAlias = alias
            )
            assertEquals(alias, config.apiKeyAlias)
            assertEquals(emptyMap<String, String>(), config.customHeaders)
            assertEquals(30_000L, config.timeoutMs)
            assertTrue(config.enabled)
        }
    }

    @Test
    fun providerConfigRejectsPlaintextKeysAndInvalidAliases() {
        val invalidAliases = listOf(
            "",
            "   ",
            "sk-1234567890abcdef",
            "SK-uppercase-key",
            "rk-secret-token",
            "pk-public-token",
            "AIzaSyDummyKey123",
            "aizaLowerCaseKey",
            "Bearer token",
            "has space",
            "key=value",
            "key/slash",
            "key+plus",
            "a".repeat(65)
        )
        invalidAliases.forEach { badAlias ->
            assertThrows(IllegalArgumentException::class.java) {
                ProviderConfig(
                    id = "p1",
                    name = "Test",
                    baseUrl = "https://api.example.com/v1",
                    apiKeyAlias = badAlias
                )
            }
        }
    }

    @Test
    fun providerConfigRejectsBlankFieldsAndNonPositiveTimeout() {
        assertThrows(IllegalArgumentException::class.java) {
            ProviderConfig(id = " ", name = "n", baseUrl = "https://a.com", apiKeyAlias = "alias_1")
        }
        assertThrows(IllegalArgumentException::class.java) {
            ProviderConfig(id = "p1", name = "", baseUrl = "https://a.com", apiKeyAlias = "alias_1")
        }
        assertThrows(IllegalArgumentException::class.java) {
            ProviderConfig(id = "p1", name = "n", baseUrl = " ", apiKeyAlias = "alias_1")
        }
        assertThrows(IllegalArgumentException::class.java) {
            ProviderConfig(
                id = "p1",
                name = "n",
                baseUrl = "https://a.com",
                apiKeyAlias = "alias_1",
                customHeaders = mapOf(" " to "v")
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            ProviderConfig(
                id = "p1",
                name = "n",
                baseUrl = "https://a.com",
                apiKeyAlias = "alias_1",
                timeoutMs = 0L
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            ProviderConfig(
                id = "p1",
                name = "n",
                baseUrl = "https://a.com",
                apiKeyAlias = "alias_1",
                timeoutMs = -100L
            )
        }
    }

    @Test
    fun modelProfileValidatesDefaultsAndBoundaries() {
        val profile = ModelProfile(
            id = "planner-main",
            providerId = "provider-1",
            modelId = "deepseek-chat",
            role = ModelRole.PLANNER
        )
        assertFalse(profile.supportsVision)
        assertEquals(0, profile.priority)
        assertNull(profile.fallbackModelId)

        val fallback = ModelProfile(
            id = "vision-main",
            providerId = "provider-1",
            modelId = "qwen-vl-max",
            role = ModelRole.VISION,
            supportsVision = true,
            priority = 2,
            fallbackModelId = "vision-backup"
        )
        assertTrue(fallback.supportsVision)
        assertEquals("vision-backup", fallback.fallbackModelId)

        assertThrows(IllegalArgumentException::class.java) {
            ModelProfile(id = "", providerId = "p1", modelId = "m1", role = ModelRole.FAST)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ModelProfile(id = "id1", providerId = " ", modelId = "m1", role = ModelRole.FAST)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ModelProfile(id = "id1", providerId = "p1", modelId = "", role = ModelRole.FAST)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ModelProfile(id = "id1", providerId = "p1", modelId = "m1", role = ModelRole.FAST, priority = -1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ModelProfile(
                id = "id1",
                providerId = "p1",
                modelId = "m1",
                role = ModelRole.FAST,
                fallbackModelId = " "
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            ModelProfile(
                id = "id1",
                providerId = "p1",
                modelId = "m1",
                role = ModelRole.FAST,
                fallbackModelId = "id1"
            )
        }
    }
}
