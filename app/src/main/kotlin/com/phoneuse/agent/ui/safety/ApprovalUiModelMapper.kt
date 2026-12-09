package com.phoneuse.agent.ui.safety

import com.phoneuse.agent.contract.ActionCategory
import com.phoneuse.agent.contract.ActionIntent
import com.phoneuse.agent.contract.SafetyInvariants
import com.phoneuse.agent.di.PendingApprovalUiModel

/**
 * 对齐 UI_SPEC.md 第 4 页的高危动作审批弹窗纯逻辑展示模型。
 */
data class ApprovalDialogPresentation(
    val requestId: String,
    val riskCategoryLabel: String,
    val riskAccentColorArgb: Long,
    val targetAppPackage: String,
    val actionSummary: String,
    val antiDriftWarning: String,
    val screenshotPath: String?,
    val timeoutSeconds: Int,
    val showApproveButton: Boolean,
    val showSessionExemptCheckbox: Boolean,
    val isAbsoluteForbiddenOrSecure: Boolean
)

/**
 * 审批弹窗展示规则映射器：
 * - 普通高危动作：展示 `[批准执行]`、`[拒绝并暂停]`、`[我来手动接管]` 与“本任务内同类动作不再询问”；
 * - 命中绝对禁区（支付/密码/验证码）或 `FLAG_SECURE` 页面：强制隐藏免问勾选框与 `[批准执行]`，仅允许拒绝或手动接管。
 */
object ApprovalUiModelMapper {
    const val ANTI_DRIFT_WARNING = "批准后若界面变化将自动取消"
    private const val COLOR_HIGH_RISK = 0xFFF59E0BL
    private const val COLOR_CRITICAL = 0xFFEF4444L

    fun map(pending: PendingApprovalUiModel): ApprovalDialogPresentation {
        val request = pending.request
        val category = parseCategory(request.riskReason)
        val isAbsoluteForbidden = category != null && SafetyInvariants.isAbsoluteForbidden(category)
        val isSecureHit = pending.isSecureWindow ||
            request.riskReason.contains("SECURE_FLAG", ignoreCase = true) ||
            request.riskReason.contains("FLAG_SECURE", ignoreCase = true)
        val hardBlocked = isAbsoluteForbidden || isSecureHit

        val label = when {
            isSecureHit -> "FLAG_SECURE 隐私保护页面"
            category != null -> categoryDisplayName(category)
            else -> request.riskReason.substringBefore(':').ifBlank { "高危敏感动作" }
        }

        val targetPkg = pending.targetPackageName.ifBlank {
            when (val intent = request.intent) {
                is ActionIntent.LaunchApp -> intent.packageName
                else -> "当前前台应用"
            }
        }

        val actionSummary = buildActionSummary(request.intent, request.previewText)

        return ApprovalDialogPresentation(
            requestId = request.requestId,
            riskCategoryLabel = label,
            riskAccentColorArgb = if (hardBlocked) COLOR_CRITICAL else COLOR_HIGH_RISK,
            targetAppPackage = targetPkg,
            actionSummary = actionSummary,
            antiDriftWarning = ANTI_DRIFT_WARNING,
            screenshotPath = if (isSecureHit) null else pending.screenshotPath,
            timeoutSeconds = pending.timeoutSeconds,
            showApproveButton = !hardBlocked,
            showSessionExemptCheckbox = !hardBlocked && pending.canExemptCategoryForSession,
            isAbsoluteForbiddenOrSecure = hardBlocked
        )
    }

    fun categoryDisplayName(category: ActionCategory): String = when (category) {
        ActionCategory.READ_SCREEN -> "读屏采集"
        ActionCategory.NAVIGATE_OR_SCROLL -> "页面导航/滚动"
        ActionCategory.TEXT_INPUT -> "文本输入"
        ActionCategory.SEND_SOCIAL_MESSAGE -> "发送社交消息"
        ActionCategory.FILE_MODIFY_OR_DELETE -> "文件修改/删除"
        ActionCategory.SYSTEM_SETTING_CHANGE -> "系统设置变更"
        ActionCategory.FORM_SUBMIT_OR_CONFIRM -> "表单提交/确认"
        ActionCategory.PERMISSION_OR_AUTH_DIALOG -> "权限/授权弹窗"
        ActionCategory.APP_INSTALL_OR_UNINSTALL -> "应用安装/卸载"
        ActionCategory.PAYMENT_OR_TRANSFER -> "支付/转账（绝对禁区）"
        ActionCategory.PASSWORD_OR_AUTH -> "密码/认证输入（绝对禁区）"
        ActionCategory.VERIFICATION_CODE_READ -> "验证码读取（绝对禁区）"
    }

    private fun parseCategory(riskReason: String): ActionCategory? {
        val prefix = riskReason.substringBefore(':').trim()
        return runCatching { ActionCategory.valueOf(prefix) }.getOrNull()
    }

    private fun buildActionSummary(intent: ActionIntent, previewText: String): String = when (intent) {
        is ActionIntent.Tap -> "点击控件 ${intent.nodeIndex?.let { "#$it" } ?: "坐标"} · ${intent.reason}"
        is ActionIntent.LongPress -> "长按控件 ${intent.nodeIndex?.let { "#$it" } ?: "坐标"} · ${intent.reason}"
        is ActionIntent.InputText -> "输入文本「${intent.text}」· ${intent.reason}"
        is ActionIntent.Swipe -> "滑动操作（${intent.direction ?: "自定义轨迹"}）· ${intent.reason}"
        is ActionIntent.LaunchApp -> "启动应用 ${intent.packageName} · ${intent.reason}"
        is ActionIntent.InvokeTool -> "调用工具 ${intent.toolName} · ${intent.reason}"
        is ActionIntent.ClipboardOp -> "剪贴板 ${intent.action} · ${intent.reason}"
        is ActionIntent.SystemAction -> "系统操作 ${intent.action} · ${intent.reason}"
        else -> previewText
    }
}
