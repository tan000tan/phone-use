package com.phoneuse.agent.contract

/**
 * 统一工具元数据契约（兼容 JSON Schema 与只读/风险分级）。
 */
data class ToolSchema(
    val name: String,
    val description: String,
    val inputJsonSchema: String,
    val isReadOnly: Boolean,
    val riskLevel: RiskLevel
) {
    init {
        require(name.isNotBlank()) { "ToolSchema.name must not be blank" }
        require(description.isNotBlank()) { "ToolSchema.description must not be blank" }
        require(inputJsonSchema.isNotBlank()) { "ToolSchema.inputJsonSchema must not be blank" }
    }
}

/**
 * 按包名/关键词加载的 SKILL.md 技能清单契约。
 */
data class SkillManifest(
    val id: String,
    val targetPackages: List<String>,
    val triggerKeywords: List<String>,
    val markdownBody: String,
    val version: String,
    val maxStepsOverride: Int? = null, // 允许网课类技能配置 150–300 步覆盖全局默认上限
    val enabled: Boolean = true
) {
    init {
        require(id.isNotBlank()) { "SkillManifest.id must not be blank" }
        require(targetPackages.all { it.isNotBlank() }) {
            "SkillManifest.targetPackages must not contain blank package names"
        }
        require(triggerKeywords.all { it.isNotBlank() }) {
            "SkillManifest.triggerKeywords must not contain blank keywords"
        }
        require(markdownBody.isNotBlank()) { "SkillManifest.markdownBody must not be blank" }
        require(version.isNotBlank()) { "SkillManifest.version must not be blank" }
        maxStepsOverride?.let {
            require(it in SafetyInvariants.MIN_STEPS_LIMIT..SafetyInvariants.MAX_STEPS_LIMIT) {
                "SkillManifest.maxStepsOverride must be within ${SafetyInvariants.MIN_STEPS_LIMIT}..${SafetyInvariants.MAX_STEPS_LIMIT}, got $it"
            }
        }
    }
}
