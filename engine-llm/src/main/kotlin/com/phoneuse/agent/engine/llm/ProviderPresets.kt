package com.phoneuse.agent.engine.llm

import com.phoneuse.agent.contract.ProviderConfig
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * 对齐 UI_SPEC.md 第 5 页的国内直连服务商与自定义预设标识。
 */
enum class ProviderPresetId {
    DEEPSEEK,
    ALIYUN_BAILIAN,
    ZHIPU,
    SILICONFLOW,
    VOLCANO_ARK,
    CUSTOM
}

/**
 * 服务商预设模板元数据。
 */
data class ProviderPresetTemplate(
    val presetId: ProviderPresetId,
    val displayName: String,
    val defaultBaseUrl: String,
    val defaultModelId: String,
    val defaultTimeoutMs: Long = 30_000L,
    val requiresCustomBaseUrl: Boolean = false
)

/**
 * 内置国内直连服务商预设模板库。
 */
object ProviderPresets {
    val all: List<ProviderPresetTemplate> = listOf(
        ProviderPresetTemplate(
            presetId = ProviderPresetId.DEEPSEEK,
            displayName = "DeepSeek",
            defaultBaseUrl = "https://api.deepseek.com/v1",
            defaultModelId = "deepseek-flash"
        ),
        ProviderPresetTemplate(
            presetId = ProviderPresetId.ALIYUN_BAILIAN,
            displayName = "阿里云百炼",
            defaultBaseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1",
            defaultModelId = "qwen-plus"
        ),
        ProviderPresetTemplate(
            presetId = ProviderPresetId.ZHIPU,
            displayName = "智谱（Zhipu）",
            defaultBaseUrl = "https://open.bigmodel.cn/api/paas/v4",
            defaultModelId = "glm-4-plus"
        ),
        ProviderPresetTemplate(
            presetId = ProviderPresetId.SILICONFLOW,
            displayName = "硅基流动（SiliconFlow）",
            defaultBaseUrl = "https://api.siliconflow.cn/v1",
            defaultModelId = "Qwen/Qwen2.5-72B-Instruct"
        ),
        ProviderPresetTemplate(
            presetId = ProviderPresetId.VOLCANO_ARK,
            displayName = "火山方舟（Volcano Engine）",
            defaultBaseUrl = "https://ark.cn-beijing.volces.com/api/v3",
            defaultModelId = "doubao-1-5-pro-32k"
        ),
        ProviderPresetTemplate(
            presetId = ProviderPresetId.CUSTOM,
            displayName = "自定义（Custom）",
            defaultBaseUrl = "",
            defaultModelId = "",
            requiresCustomBaseUrl = true
        )
    )

    private val byId = all.associateBy { it.presetId }

    fun find(presetId: ProviderPresetId): ProviderPresetTemplate = byId.getValue(presetId)

    fun createProviderConfig(
        presetId: ProviderPresetId,
        id: String,
        apiKeyAlias: String,
        customBaseUrl: String? = null,
        customName: String? = null,
        customHeaders: Map<String, String> = emptyMap(),
        timeoutMs: Long? = null,
        enabled: Boolean = true
    ): ProviderConfig {
        val template = find(presetId)
        val resolvedBaseUrl = (customBaseUrl ?: template.defaultBaseUrl).trim()
        require(resolvedBaseUrl.isNotBlank()) {
            "Base URL must be provided for preset ${presetId.name}"
        }
        return ProviderConfig(
            id = id,
            name = customName?.takeIf { it.isNotBlank() } ?: template.displayName,
            baseUrl = resolvedBaseUrl,
            apiKeyAlias = apiKeyAlias,
            customHeaders = customHeaders,
            timeoutMs = timeoutMs ?: template.defaultTimeoutMs,
            enabled = enabled
        )
    }
}

/**
 * Base URL 智能规范化工具，负责兼容根域名、版本段路径及 `#` 强制原样前缀约定。
 */
object BaseUrlNormalizer {

    sealed interface UrlResult {
        data class Valid(val normalizedBaseUrl: String) : UrlResult
        data class Invalid(val error: LlmError) : UrlResult
    }

    private val VERSION_SUFFIX_REGEX = Regex("/(?:api/)?(?:paas/)?v\\d+(?:\\.\\d+)?$", RegexOption.IGNORE_CASE)

    fun normalize(rawBaseUrl: String): UrlResult {
        val trimmed = rawBaseUrl.trim()
        if (trimmed.isEmpty()) {
            return UrlResult.Invalid(LlmError.InvalidConfig("Base URL must not be blank"))
        }

        val forceLiteral = trimmed.endsWith("#")
        val withoutHash = if (forceLiteral) trimmed.dropLast(1).trimEnd() else trimmed
        if (withoutHash.isEmpty()) {
            return UrlResult.Invalid(LlmError.InvalidConfig("Base URL must not be blank"))
        }

        val parsed = withoutHash.toHttpUrlOrNull()
            ?: return UrlResult.Invalid(LlmError.InvalidConfig("Invalid HTTP/HTTPS base URL: $rawBaseUrl"))
        if (parsed.scheme != "http" && parsed.scheme != "https") {
            return UrlResult.Invalid(LlmError.InvalidConfig("Unsupported URL scheme: ${parsed.scheme}"))
        }
        if (parsed.host.isBlank()) {
            return UrlResult.Invalid(LlmError.InvalidConfig("URL host must not be blank"))
        }

        // 剥离尾部斜杠，保留有效路径段
        val cleanBase = withoutHash.trimEnd('/')
        val cleanParsed = cleanBase.toHttpUrlOrNull()
            ?: return UrlResult.Invalid(LlmError.InvalidConfig("Invalid HTTP/HTTPS base URL: $rawBaseUrl"))
        val encodedPath = cleanParsed.encodedPath.trimEnd('/')

        val resolved = if (forceLiteral || VERSION_SUFFIX_REGEX.containsMatchIn(encodedPath)) {
            cleanBase
        } else {
            "$cleanBase/v1"
        }
        return UrlResult.Valid(resolved)
    }

    fun modelsEndpoint(rawBaseUrl: String): UrlResult = appendPath(rawBaseUrl, "/models")

    fun chatCompletionsEndpoint(rawBaseUrl: String): UrlResult = appendPath(rawBaseUrl, "/chat/completions")

    private fun appendPath(rawBaseUrl: String, suffix: String): UrlResult =
        when (val normalized = normalize(rawBaseUrl)) {
            is UrlResult.Invalid -> normalized
            is UrlResult.Valid -> UrlResult.Valid("${normalized.normalizedBaseUrl}$suffix")
        }
}
