package com.phoneuse.agent.ui.skills

import com.phoneuse.agent.data.PresetSkillEntry

enum class SkillTriggerSource {
    CHAT_PLUS_MENU,
    SKILLS_SCREEN
}

/**
 * 技能双入口触发路由：确保聊天输入框 `+` 菜单与技能管理页触发同一套技能启动链路。
 */
object SkillTriggerRouter {
    fun listEnabledForQuickMenu(allSkills: List<PresetSkillEntry>): List<PresetSkillEntry> =
        allSkills.filter { it.manifest.enabled }

    fun dispatchTrigger(
        skill: PresetSkillEntry,
        source: SkillTriggerSource,
        onExecuteSkill: (PresetSkillEntry) -> Unit,
        onNavigateToChat: (() -> Unit)? = null
    ): Boolean {
        if (!skill.manifest.enabled) return false
        onExecuteSkill(skill)
        if (source == SkillTriggerSource.SKILLS_SCREEN) {
            onNavigateToChat?.invoke()
        }
        return true
    }
}
