package com.phoneuse.agent.contract

/**
 * 大模型与语音接口角色枚举。
 */
enum class ModelRole {
    PLANNER,
    VISION,
    FAST,
    STT,
    EMBEDDING // P2 向量检索预留，P0/P1 保持可选
}

/**
 * 模型服务商配置契约。
 * 凭据安全铁律：禁止存储明文 API Key，仅允许传入凭据别名 [apiKeyAlias]。
 */
data class ProviderConfig(
    val id: String,
    val name: String,
    val baseUrl: String,
    val apiKeyAlias: String,
    val customHeaders: Map<String, String> = emptyMap(),
    val timeoutMs: Long = 30_000L,
    val enabled: Boolean = true
) {
    init {
        require(id.isNotBlank()) { "ProviderConfig.id must not be blank" }
        require(name.isNotBlank()) { "ProviderConfig.name must not be blank" }
        require(baseUrl.isNotBlank()) { "ProviderConfig.baseUrl must not be blank" }
        validateApiKeyAlias(apiKeyAlias)
        require(customHeaders.keys.all { it.isNotBlank() }) {
            "ProviderConfig.customHeaders keys must not be blank"
        }
        require(timeoutMs > 0L) { "ProviderConfig.timeoutMs must be positive, got $timeoutMs" }
    }

    private companion object {
        private val ALIAS_PATTERN = Regex("^[A-Za-z0-9._-]{1,64}$")
        private val FORBIDDEN_PLAINTEXT_PREFIXES = listOf("sk-", "rk-", "pk-", "aiza")

        fun validateApiKeyAlias(alias: String) {
            require(ALIAS_PATTERN.matches(alias)) {
                "ProviderConfig.apiKeyAlias must match ^[A-Za-z0-9._-]{1,64}$ and must not contain plaintext token characters"
            }
            val lower = alias.lowercase()
            require(FORBIDDEN_PLAINTEXT_PREFIXES.none { lower.startsWith(it) }) {
                "ProviderConfig.apiKeyAlias must be a key alias, not a plaintext API key"
            }
        }
    }
}

/**
 * 具体模型实例配置契约。
 */
data class ModelProfile(
    val id: String,
    val providerId: String,
    val modelId: String,
    val role: ModelRole,
    val supportsVision: Boolean = false,
    val priority: Int = 0,
    val fallbackModelId: String? = null
) {
    init {
        require(id.isNotBlank()) { "ModelProfile.id must not be blank" }
        require(providerId.isNotBlank()) { "ModelProfile.providerId must not be blank" }
        require(modelId.isNotBlank()) { "ModelProfile.modelId must not be blank" }
        require(priority >= 0) { "ModelProfile.priority must be >= 0, got $priority" }
        fallbackModelId?.let {
            require(it.isNotBlank()) { "ModelProfile.fallbackModelId must not be blank when present" }
            require(it != id) { "ModelProfile.fallbackModelId must not reference itself ($id)" }
        }
    }
}
