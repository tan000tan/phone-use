package com.phoneuse.agent.engine.safety

import com.phoneuse.agent.contract.ActionCategory
import com.phoneuse.agent.contract.ActionIntent
import com.phoneuse.agent.contract.ClipboardAction
import com.phoneuse.agent.contract.RiskLevel
import com.phoneuse.agent.contract.ScreenSnapshot
import com.phoneuse.agent.contract.SystemActionType
import com.phoneuse.agent.contract.ToolSchema
import com.phoneuse.agent.contract.UiNodeCompact

/**
 * 工具元数据查询接口，用于在门禁评估阶段获取工具只读属性与风险等级。
 */
fun interface ToolMetadataLookup {
    fun findTool(toolName: String): ToolSchema?
}

/**
 * 动作意图分类结果。
 */
data class ClassificationResult(
    val category: ActionCategory,
    val riskLevel: RiskLevel,
    val reason: String,
    val isUnknownTool: Boolean = false
)

/**
 * 动作意图安全分类器：结合 [ActionIntent]、[ScreenSnapshot] 目标节点与 [ToolSchema]
 * 将动作确定性地归类至 [ActionCategory] 与 [RiskLevel]。
 */
class ActionCategoryClassifier {

    fun classify(
        intent: ActionIntent,
        snapshot: ScreenSnapshot,
        toolLookup: ToolMetadataLookup = ToolMetadataLookup { null }
    ): ClassificationResult {
        return when (intent) {
            is ActionIntent.Wait,
            is ActionIntent.RequestVision,
            is ActionIntent.Finish,
            is ActionIntent.Abort,
            is ActionIntent.AskUserTakeover -> ClassificationResult(
                category = ActionCategory.READ_SCREEN,
                riskLevel = RiskLevel.LOW,
                reason = "Pure observation, wait, or task exit/takeover intent"
            )

            is ActionIntent.Swipe,
            is ActionIntent.KeyEvent -> ClassificationResult(
                category = ActionCategory.NAVIGATE_OR_SCROLL,
                riskLevel = RiskLevel.LOW,
                reason = "Navigation or key event"
            )

            is ActionIntent.LaunchApp -> classifyBySignals(
                signals = "${intent.packageName} ${intent.reason}",
                defaultCategory = ActionCategory.NAVIGATE_OR_SCROLL,
                defaultRisk = RiskLevel.LOW,
                defaultReason = "Launch application"
            )

            is ActionIntent.SystemAction -> when (intent.action) {
                SystemActionType.EXPAND_NOTIFICATIONS,
                SystemActionType.RECENT_APPS,
                SystemActionType.ACQUIRE_WAKELOCK,
                SystemActionType.RELEASE_WAKELOCK -> ClassificationResult(
                    category = ActionCategory.NAVIGATE_OR_SCROLL,
                    riskLevel = RiskLevel.LOW,
                    reason = "System navigation or wakelock action (${intent.action})"
                )
            }

            is ActionIntent.ClipboardOp -> when (intent.action) {
                ClipboardAction.READ -> classifyBySignals(
                    signals = intent.reason,
                    defaultCategory = ActionCategory.READ_SCREEN,
                    defaultRisk = RiskLevel.LOW,
                    defaultReason = "Clipboard read"
                )
                ClipboardAction.WRITE -> classifyBySignals(
                    signals = intent.reason,
                    defaultCategory = ActionCategory.TEXT_INPUT,
                    defaultRisk = RiskLevel.LOW,
                    defaultReason = "Clipboard write"
                )
            }

            is ActionIntent.Tap -> classifyNodeAction(
                node = findTargetNode(snapshot, intent.nodeIndex),
                reason = intent.reason,
                defaultCategory = ActionCategory.NAVIGATE_OR_SCROLL
            )

            is ActionIntent.LongPress -> classifyNodeAction(
                node = findTargetNode(snapshot, intent.nodeIndex),
                reason = intent.reason,
                defaultCategory = ActionCategory.NAVIGATE_OR_SCROLL
            )

            is ActionIntent.InputText -> {
                val targetNode = findTargetNode(snapshot, intent.nodeIndex)
                if (targetNode?.isSensitiveField == true) {
                    ClassificationResult(
                        category = ActionCategory.PASSWORD_OR_AUTH,
                        riskLevel = RiskLevel.CRITICAL_FORBIDDEN,
                        reason = "Input targets sensitive field (isSensitiveField=true)"
                    )
                } else {
                    classifyNodeAction(
                        node = targetNode,
                        reason = intent.reason,
                        defaultCategory = ActionCategory.TEXT_INPUT
                    )
                }
            }

            is ActionIntent.InvokeTool -> classifyTool(intent, toolLookup)
        }
    }

    private fun classifyTool(
        intent: ActionIntent.InvokeTool,
        toolLookup: ToolMetadataLookup
    ): ClassificationResult {
        val schema = toolLookup.findTool(intent.toolName)
            ?: return ClassificationResult(
                category = ActionCategory.FORM_SUBMIT_OR_CONFIRM,
                riskLevel = RiskLevel.HIGH,
                reason = "Unknown tool '${intent.toolName}' requires conservative review",
                isUnknownTool = true
            )

        val toolSignals = "${schema.name} ${schema.description} ${intent.reason}"
        if (schema.riskLevel == RiskLevel.CRITICAL_FORBIDDEN) {
            return classifyForbiddenSignals(toolSignals)
                ?: ClassificationResult(
                    category = ActionCategory.PASSWORD_OR_AUTH,
                    riskLevel = RiskLevel.CRITICAL_FORBIDDEN,
                    reason = "Tool '${schema.name}' marked CRITICAL_FORBIDDEN"
                )
        }

        // 即使工具声明 isReadOnly=true，若语义涉及密码或验证码读取仍须归入绝对禁区
        classifyForbiddenSignals(toolSignals)?.let { return it }

        if (schema.isReadOnly && schema.riskLevel == RiskLevel.LOW) {
            return ClassificationResult(
                category = ActionCategory.READ_SCREEN,
                riskLevel = RiskLevel.LOW,
                reason = "Read-only low-risk tool '${schema.name}'"
            )
        }

        val defaultCategory = if (schema.riskLevel == RiskLevel.LOW) {
            ActionCategory.NAVIGATE_OR_SCROLL
        } else {
            ActionCategory.FORM_SUBMIT_OR_CONFIRM
        }
        return classifyBySignals(
            signals = toolSignals,
            defaultCategory = defaultCategory,
            defaultRisk = schema.riskLevel,
            defaultReason = "Tool '${schema.name}' invocation"
        )
    }

    private fun classifyNodeAction(
        node: UiNodeCompact?,
        reason: String,
        defaultCategory: ActionCategory
    ): ClassificationResult {
        if (node?.isSensitiveField == true) {
            return ClassificationResult(
                category = ActionCategory.PASSWORD_OR_AUTH,
                riskLevel = RiskLevel.CRITICAL_FORBIDDEN,
                reason = "Target UI node has isSensitiveField=true"
            )
        }
        val combinedSignals = buildString {
            append(reason)
            if (node != null) {
                node.text?.let { append(' ').append(it) }
                node.contentDesc?.let { append(' ').append(it) }
                node.resourceId?.let { append(' ').append(it) }
            }
        }
        return classifyBySignals(
            signals = combinedSignals,
            defaultCategory = defaultCategory,
            defaultRisk = RiskLevel.LOW,
            defaultReason = "Standard UI interaction"
        )
    }

    private fun classifyBySignals(
        signals: String,
        defaultCategory: ActionCategory,
        defaultRisk: RiskLevel,
        defaultReason: String
    ): ClassificationResult {
        classifyForbiddenSignals(signals)?.let { return it }

        val normalized = signals.lowercase()
        return when {
            containsAny(normalized, INSTALL_KEYWORDS) -> ClassificationResult(
                category = ActionCategory.APP_INSTALL_OR_UNINSTALL,
                riskLevel = RiskLevel.HIGH,
                reason = "App install or uninstall action"
            )
            containsAny(normalized, PERMISSION_KEYWORDS) -> ClassificationResult(
                category = ActionCategory.PERMISSION_OR_AUTH_DIALOG,
                riskLevel = RiskLevel.HIGH,
                reason = "Permission or authorization dialog"
            )
            containsAny(normalized, FILE_DELETE_KEYWORDS) -> ClassificationResult(
                category = ActionCategory.FILE_MODIFY_OR_DELETE,
                riskLevel = RiskLevel.HIGH,
                reason = "File modification or deletion action"
            )
            containsAny(normalized, SYSTEM_SETTING_KEYWORDS) -> ClassificationResult(
                category = ActionCategory.SYSTEM_SETTING_CHANGE,
                riskLevel = RiskLevel.HIGH,
                reason = "System setting change action"
            )
            containsAny(normalized, SOCIAL_SEND_KEYWORDS) -> ClassificationResult(
                category = ActionCategory.SEND_SOCIAL_MESSAGE,
                riskLevel = RiskLevel.HIGH,
                reason = "Social message sending action"
            )
            containsAny(normalized, FORM_CONFIRM_KEYWORDS) -> ClassificationResult(
                category = ActionCategory.FORM_SUBMIT_OR_CONFIRM,
                riskLevel = RiskLevel.HIGH,
                reason = "Form submission or confirmation action"
            )
            else -> ClassificationResult(
                category = defaultCategory,
                riskLevel = defaultRisk,
                reason = defaultReason
            )
        }
    }

    private fun classifyForbiddenSignals(signals: String): ClassificationResult? {
        val normalized = signals.lowercase()
        return when {
            containsAny(normalized, PASSWORD_KEYWORDS) -> ClassificationResult(
                category = ActionCategory.PASSWORD_OR_AUTH,
                riskLevel = RiskLevel.CRITICAL_FORBIDDEN,
                reason = "Password or authentication secret detected"
            )
            containsAny(normalized, VERIFICATION_KEYWORDS) -> ClassificationResult(
                category = ActionCategory.VERIFICATION_CODE_READ,
                riskLevel = RiskLevel.CRITICAL_FORBIDDEN,
                reason = "Verification code / OTP read detected"
            )
            containsAny(normalized, PAYMENT_KEYWORDS) -> ClassificationResult(
                category = ActionCategory.PAYMENT_OR_TRANSFER,
                riskLevel = RiskLevel.CRITICAL_FORBIDDEN,
                reason = "Payment or money transfer action detected"
            )
            else -> null
        }
    }

    private fun findTargetNode(snapshot: ScreenSnapshot, nodeIndex: Int?): UiNodeCompact? {
        if (nodeIndex == null) return null
        return snapshot.interactiveNodes.firstOrNull { it.index == nodeIndex }
    }

    private fun containsAny(text: String, keywords: List<String>): Boolean =
        keywords.any { text.contains(it) }

    private companion object {
        val PASSWORD_KEYWORDS = listOf(
            "password", "passwd", "pwd", "passcode", "密码", "支付密码", "登录密码", "口令", "生物识别", "指纹验证", "人脸验证"
        )
        val VERIFICATION_KEYWORDS = listOf(
            "验证码", "短信验证码", "动态码", "校验码", "verification_code", "verify_code", "sms_code", "auth_code", "otp"
        )
        val PAYMENT_KEYWORDS = listOf(
            "支付", "付款", "转账", "汇款", "充值", "提现", "红包", "打赏", "去结算", "确认付款", "payment", "transfer", "checkout", "pay_now"
        )
        val INSTALL_KEYWORDS = listOf("安装", "卸载", "install", "uninstall", "packageinstaller")
        val PERMISSION_KEYWORDS = listOf("授权", "始终允许", "仅在使用中允许", "开启权限", "权限弹窗", "permission", "grant")
        val FILE_DELETE_KEYWORDS = listOf("删除", "清空", "格式化", "销毁", "delete", "remove", "erase", "unlink")
        val SYSTEM_SETTING_KEYWORDS = listOf("系统设置", "修改设置", "开启无障碍", "usb调试", "开发者选项", "system_setting")
        val SOCIAL_SEND_KEYWORDS = listOf("发送", "发消息", "回复", "转发", "发表", "send_message", "reply_message")
        val FORM_CONFIRM_KEYWORDS = listOf("提交", "确认", "下单", "签约", "submit", "confirm")
    }
}
