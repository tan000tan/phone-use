package com.phoneuse.agent.engine.agent

import com.phoneuse.agent.contract.ScreenSnapshot
import com.phoneuse.agent.contract.SkillManifest
import com.phoneuse.agent.contract.ToolSchema

/**
 * 短期上下文裁剪与结构化提示词构造器。
 * 始终保留原始任务目标、生效技能及工具元数据，并对过往步骤执行滑动裁剪以防长任务上下文超长。
 */
class PromptHistoryWindow(
    private val maxHistorySteps: Int = 8
) {
    init {
        require(maxHistorySteps >= 1) { "maxHistorySteps must be >= 1, got $maxHistorySteps" }
    }

    /**
     * 构造发往 [AgentLlmPort] 的消息序列。
     */
    fun buildMessages(
        goal: String,
        snapshot: ScreenSnapshot,
        availableTools: List<ToolSchema>,
        history: List<AgentHistoryEntry>,
        totalCompletedSteps: Int,
        matchedSkill: SkillManifest? = null,
        reflectionPrompt: String? = null,
        supplementalInstruction: String? = null,
        useVisionContext: Boolean = false
    ): List<AgentLlmMessage> {
        val systemContent = buildSystemPrompt(
            availableTools = availableTools,
            matchedSkill = matchedSkill,
            useVisionContext = useVisionContext
        )
        val userContent = buildUserPrompt(
            goal = goal,
            snapshot = snapshot,
            history = history,
            totalCompletedSteps = totalCompletedSteps,
            reflectionPrompt = reflectionPrompt,
            supplementalInstruction = supplementalInstruction,
            useVisionContext = useVisionContext
        )
        return listOf(
            AgentLlmMessage(role = AgentMessageRole.SYSTEM, content = systemContent),
            AgentLlmMessage(role = AgentMessageRole.USER, content = userContent)
        )
    }

    /**
     * 裁剪历史列表仅保留最近 [maxHistorySteps] 步。
     */
    fun trimHistory(history: List<AgentHistoryEntry>): List<AgentHistoryEntry> =
        if (history.size <= maxHistorySteps) history else history.takeLast(maxHistorySteps)

    private fun buildSystemPrompt(
        availableTools: List<ToolSchema>,
        matchedSkill: SkillManifest?,
        useVisionContext: Boolean
    ): String = buildString {
        if (useVisionContext) {
            appendLine("你是 Phone Use 端侧手机操控智能体的 L3 视觉定位决策器（VISION + SoM）。")
            appendLine("请结合附带的 Set-of-Mark (SoM) 编号标注截图与界面信息，精确定位目标控件或归一化坐标 [0.0, 1.0]。")
        } else {
            appendLine("你是 Phone Use 端侧手机操控智能体的 L2 压缩 UI 树规划器（PLANNER）。")
            appendLine("若页面节点缺失、自绘画布或无法确定位置，请输出 request_vision 升级至视觉模式。")
        }
        appendLine()
        appendLine("【输出格式要求】")
        appendLine("每次仅允许输出一个合法 JSON 对象（不要输出多余解释或数组），必须包含 \"action\" 字段：")
        appendLine("- tap: {\"action\":\"tap\",\"nodeIndex\":0,\"normalizedX\":0.5,\"normalizedY\":0.5,\"reason\":\"...\"}")
        appendLine("- long_press: {\"action\":\"long_press\",\"nodeIndex\":0,\"durationMs\":600,\"reason\":\"...\"}")
        appendLine("- swipe: {\"action\":\"swipe\",\"direction\":\"UP|DOWN|LEFT|RIGHT\",\"durationMs\":350,\"reason\":\"...\"}")
        appendLine("- input_text: {\"action\":\"input_text\",\"nodeIndex\":0,\"text\":\"...\",\"clearBeforeInput\":false,\"submitAfterInput\":false,\"reason\":\"...\"}")
        appendLine("- key_event: {\"action\":\"key_event\",\"keyCode\":4,\"reason\":\"...\"}")
        appendLine("- launch_app: {\"action\":\"launch_app\",\"packageName\":\"com.tencent.mm 或 微信\",\"reason\":\"...\"}")
        appendLine("  说明：launch_app 的 packageName 支持标准包名（如 com.tencent.mm、com.chaoxing.mobile、com.unipus.ucampus），也支持直接填写常用中文 App 名（如“微信”“学习通”“U校园”），由端侧自动解析启动。")
        appendLine("  单步示例：{\"action\":\"launch_app\",\"packageName\":\"微信\",\"reason\":\"打开微信应用\"}")
        appendLine("- wait: {\"action\":\"wait\",\"durationMs\":1000,\"reason\":\"...\"}")
        appendLine("- invoke_tool: {\"action\":\"invoke_tool\",\"toolName\":\"...\",\"argumentsJson\":\"{}\",\"reason\":\"...\"}")
        appendLine("- clipboard_op: {\"action\":\"clipboard_op\",\"actionType\":\"READ|WRITE\",\"text\":\"...\",\"reason\":\"...\"}")
        appendLine("- system_action: {\"action\":\"system_action\",\"systemAction\":\"EXPAND_NOTIFICATIONS|RECENT_APPS|ACQUIRE_WAKELOCK|RELEASE_WAKELOCK\",\"reason\":\"...\"}")
        appendLine("- request_vision: {\"action\":\"request_vision\",\"reason\":\"...\"}")
        appendLine("- ask_user_takeover: {\"action\":\"ask_user_takeover\",\"prompt\":\"...\",\"reason\":\"...\"}")
        appendLine("- finish: {\"action\":\"finish\",\"summary\":\"...\"}")
        appendLine("- abort: {\"action\":\"abort\",\"reason\":\"...\"}")

        if (matchedSkill != null) {
            appendLine()
            appendLine("【当前匹配技能 (${matchedSkill.id} v${matchedSkill.version})】")
            appendLine(matchedSkill.markdownBody)
        }

        if (availableTools.isNotEmpty()) {
            appendLine()
            appendLine("【可用工具列表】")
            availableTools.forEach { tool ->
                appendLine("- ${tool.name} (readOnly=${tool.isReadOnly}, risk=${tool.riskLevel}): ${tool.description} | schema=${tool.inputJsonSchema}")
            }
        }
    }.trim()

    private fun buildUserPrompt(
        goal: String,
        snapshot: ScreenSnapshot,
        history: List<AgentHistoryEntry>,
        totalCompletedSteps: Int,
        reflectionPrompt: String?,
        supplementalInstruction: String?,
        useVisionContext: Boolean
    ): String = buildString {
        appendLine("【任务目标】")
        appendLine(goal)
        appendLine()

        if (!supplementalInstruction.isNullOrBlank()) {
            appendLine("【用户恢复补充纠偏指令（最高优先级）】")
            appendLine(supplementalInstruction)
            appendLine()
        }

        if (!reflectionPrompt.isNullOrBlank()) {
            appendLine(reflectionPrompt)
            appendLine()
        }

        val recent = trimHistory(history)
        if (totalCompletedSteps > 0 || recent.isNotEmpty()) {
            appendLine("【短期执行历史】")
            val foldedCount = (totalCompletedSteps - recent.size).coerceAtLeast(0)
            if (foldedCount > 0) {
                appendLine("（此前已完成 $foldedCount 步操作，已折叠省略）")
            }
            recent.forEach { entry ->
                val denyTag = if (entry.wasDenied) "[安全拒绝] " else ""
                appendLine(
                    "Step ${entry.stepIndex} [${entry.routePhase}] pkg=${entry.packageName} hash=${entry.screenHash}: " +
                        "$denyTag${entry.actionSummary} -> ${entry.outcomeSummary}"
                )
            }
            appendLine()
        }

        appendLine("【当前屏幕快照】")
        appendLine("packageName=${snapshot.packageName}, activity=${snapshot.activityName ?: "unknown"}, screenHash=${snapshot.screenHash}, isSecureFlag=${snapshot.isSecureFlag}")
        if (useVisionContext && snapshot.annotatedScreenshotPath != null) {
            appendLine("annotatedScreenshotPath=${snapshot.annotatedScreenshotPath}")
        }
        if (snapshot.compressedUiTree.isNotBlank()) {
            appendLine("compressedUiTree:")
            appendLine(snapshot.compressedUiTree)
        } else {
            appendLine("compressedUiTree: <空/无可交互文本节点>")
        }
    }.trim()
}
