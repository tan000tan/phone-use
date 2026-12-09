package com.phoneuse.agent.data

import com.phoneuse.agent.contract.SafetyMode
import com.phoneuse.agent.contract.SkillManifest

/**
 * P0 预置技能卡片展示模型（无缝衔接 P1 M9 完整 `SKILL.md` 引擎）。
 */
data class PresetSkillEntry(
    val manifest: SkillManifest,
    val displayName: String,
    val summary: String,
    val defaultSafetyMode: SafetyMode,
    val defaultGoalTemplate: String
)

/**
 * 内置 P0 预置技能目录：学习通、U校园、每日打卡。
 */
object PresetSkillsCatalog {
    val entries: List<PresetSkillEntry> = listOf(
        PresetSkillEntry(
            manifest = SkillManifest(
                id = "skill_chaoxing_course",
                targetPackages = listOf("com.chaoxing.mobile"),
                triggerKeywords = listOf("学习通", "网课", "章节视频", "超星"),
                markdownBody = """
                    # 学习通网课辅助技能
                    - 目标包名：`com.chaoxing.mobile`
                    - 步数上限覆盖：`200`
                    - 规则：
                      1. 优先识别课程列表中的未完成章节视频与测验节点；
                      2. 遇播放按钮优先点击，保持页面唤醒并监听章节完成状态；
                      3. 如出现滑块验证码、人脸核验或登录墙，立即请求人工接管（`AskUserTakeover`）。
                """.trimIndent(),
                version = "0.1.0-p0",
                maxStepsOverride = 200,
                enabled = true
            ),
            displayName = "学习通网课",
            summary = "自动进入未完成课程章节播放与翻页（遇验证码/人脸立即交还人工）",
            defaultSafetyMode = SafetyMode.AUTO,
            defaultGoalTemplate = "打开学习通，继续学习当前未完成的课程章节"
        ),
        PresetSkillEntry(
            manifest = SkillManifest(
                id = "skill_unipus_ucampus",
                targetPackages = listOf("com.unipus.ucampus"),
                triggerKeywords = listOf("U校园", "外研社", "ucampus", "英语网课"),
                markdownBody = """
                    # U校园网课辅助技能
                    - 目标包名：`com.unipus.ucampus`
                    - 步数上限覆盖：`200`
                    - 规则：
                      1. 优先采用压缩 UI 树定位单元与小节；
                      2. 若遇自绘 WebView 播放器控件，自动升级 L3 视觉 SoM 编号识别；
                      3. 涉及提交测试前，在 `AUTO` 模式下由安全门禁二次确认。
                """.trimIndent(),
                version = "0.1.0-p0",
                maxStepsOverride = 200,
                enabled = true
            ),
            displayName = "U校园网课",
            summary = "适配 WebView 课程页面与单元切换，含 L3 视觉标注兜底",
            defaultSafetyMode = SafetyMode.AUTO,
            defaultGoalTemplate = "打开 U校园，完成当前待学习单元任务"
        ),
        PresetSkillEntry(
            manifest = SkillManifest(
                id = "skill_daily_checkin",
                targetPackages = listOf("com.alibaba.android.rimet", "com.tencent.wework"),
                triggerKeywords = listOf("打卡", "签到", "考勤", "每日打卡"),
                markdownBody = """
                    # 每日打卡辅助技能
                    - 目标包名：`com.alibaba.android.rimet`, `com.tencent.wework`
                    - 步数上限覆盖：`60`
                    - 规则：
                      1. 打开目标考勤应用并进入工作台/考勤打卡页面；
                      2. 在点击最终确认打卡或提交表单前，经由 `SafetyGatekeeper` 门禁审核；
                      3. 绝不读取或绕过定位校验与身份认证弹窗。
                """.trimIndent(),
                version = "0.1.0-p0",
                maxStepsOverride = 60,
                enabled = true
            ),
            displayName = "每日打卡",
            summary = "定位考勤入口并在关键提交前触发安全确认",
            defaultSafetyMode = SafetyMode.AUTO,
            defaultGoalTemplate = "打开考勤应用并前往每日打卡页面"
        )
    )

    fun resolveAll(
        disabledIds: Set<String>,
        customBodies: Map<String, String>
    ): List<PresetSkillEntry> = entries.map { entry ->
        val customBody = customBodies[entry.manifest.id]?.takeIf { it.isNotBlank() }
        entry.copy(
            manifest = entry.manifest.copy(
                enabled = entry.manifest.id !in disabledIds,
                markdownBody = customBody ?: entry.manifest.markdownBody
            )
        )
    }
}
