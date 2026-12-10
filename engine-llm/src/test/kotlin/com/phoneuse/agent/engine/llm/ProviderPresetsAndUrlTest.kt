package com.phoneuse.agent.engine.llm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderPresetsAndUrlTest {

    @Test
    fun presetsMatchUiSpecDomesticEndpoints() {
        val allIds = ProviderPresets.all.map { it.presetId }.toSet()
        assertEquals(
            setOf(
                ProviderPresetId.DEEPSEEK,
                ProviderPresetId.ALIYUN_BAILIAN,
                ProviderPresetId.ZHIPU,
                ProviderPresetId.SILICONFLOW,
                ProviderPresetId.VOLCANO_ARK,
                ProviderPresetId.CUSTOM
            ),
            allIds
        )

        assertEquals("https://api.deepseek.com/v1", ProviderPresets.find(ProviderPresetId.DEEPSEEK).defaultBaseUrl)
        assertEquals("deepseek-flash", ProviderPresets.find(ProviderPresetId.DEEPSEEK).defaultModelId)
        assertNotEquals("deepseek", ProviderPresets.find(ProviderPresetId.DEEPSEEK).defaultModelId)
        assertEquals(
            "https://dashscope.aliyuncs.com/compatible-mode/v1",
            ProviderPresets.find(ProviderPresetId.ALIYUN_BAILIAN).defaultBaseUrl
        )
        assertEquals("https://open.bigmodel.cn/api/paas/v4", ProviderPresets.find(ProviderPresetId.ZHIPU).defaultBaseUrl)
        assertEquals("https://api.siliconflow.cn/v1", ProviderPresets.find(ProviderPresetId.SILICONFLOW).defaultBaseUrl)
        assertEquals(
            "https://ark.cn-beijing.volces.com/api/v3",
            ProviderPresets.find(ProviderPresetId.VOLCANO_ARK).defaultBaseUrl
        )
        assertTrue(ProviderPresets.find(ProviderPresetId.CUSTOM).requiresCustomBaseUrl)

        val deepseek = ProviderPresets.createProviderConfig(
            presetId = ProviderPresetId.DEEPSEEK,
            id = "p-deepseek",
            apiKeyAlias = "deepseek_key"
        )
        assertEquals("https://api.deepseek.com/v1", deepseek.baseUrl)
        assertEquals("deepseek_key", deepseek.apiKeyAlias)
        assertTrue(deepseek.enabled)
    }

    @Test
    fun baseUrlNormalizerHandlesVersionsTrailingSlashesAndHashLiteral() {
        val cases = listOf(
            "https://api.deepseek.com" to "https://api.deepseek.com/v1",
            "  https://api.deepseek.com/  " to "https://api.deepseek.com/v1",
            "https://api.deepseek.com/v1/" to "https://api.deepseek.com/v1",
            "https://dashscope.aliyuncs.com/compatible-mode" to "https://dashscope.aliyuncs.com/compatible-mode/v1",
            "https://open.bigmodel.cn/api/paas/v4" to "https://open.bigmodel.cn/api/paas/v4",
            "https://ark.cn-beijing.volces.com/api/v3/" to "https://ark.cn-beijing.volces.com/api/v3",
            "https://example.com/V2.1" to "https://example.com/V2.1",
            "https://custom.local/openai#" to "https://custom.local/openai",
            "https://custom.local/openai/#" to "https://custom.local/openai"
        )

        cases.forEach { (raw, expectedBase) ->
            val result = BaseUrlNormalizer.normalize(raw)
            assertTrue("Expected Valid for $raw, got $result", result is BaseUrlNormalizer.UrlResult.Valid)
            val valid = result as BaseUrlNormalizer.UrlResult.Valid
            assertEquals(expectedBase, valid.normalizedBaseUrl)

            val modelsUrl = BaseUrlNormalizer.modelsEndpoint(raw) as BaseUrlNormalizer.UrlResult.Valid
            assertEquals("$expectedBase/models", modelsUrl.normalizedBaseUrl)

            val chatUrl = BaseUrlNormalizer.chatCompletionsEndpoint(raw) as BaseUrlNormalizer.UrlResult.Valid
            assertEquals("$expectedBase/chat/completions", chatUrl.normalizedBaseUrl)
        }
    }

    @Test
    fun baseUrlNormalizerRejectsInvalidOrNonHttpUrls() {
        val invalidUrls = listOf("", "   ", "ftp://api.example.com/v1", "not-a-url", "https://", "#")
        invalidUrls.forEach { bad ->
            val result = BaseUrlNormalizer.normalize(bad)
            assertFalse("Expected Invalid for '$bad'", result is BaseUrlNormalizer.UrlResult.Valid)
            assertTrue(result is BaseUrlNormalizer.UrlResult.Invalid)
        }
    }
}
