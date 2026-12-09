package com.phoneuse.agent.engine.perception

import com.phoneuse.agent.contract.UiNodeCompact

/**
 * 敏感输入框检测与隐私脱敏器。
 *
 * 职责：
 * 1. 结合原生 `isPassword`、敏感 `resourceId`/提示语/输入类名识别密码与验证码框；
 * 2. 避免将“获取验证码/发送验证码”等非输入交互按钮误判为敏感输入域；
 * 3. 对敏感节点执行出口文本掩码（统一置为 `"***"`），防止密码与验证码明文泄露给 Agent 与云端模型。
 */
class SensitiveNodeDetector {

    /**
     * 判断原始无障碍节点是否属于敏感隐私字段（密码、PIN、支付口令、短信验证码等）。
     */
    fun isSensitive(node: RawAccessibilityNode): Boolean {
        if (node.isPassword) return true

        val isInputLike = node.editable || isInputClassName(node.className)
        if (isInputLike) {
            val metadataMatches = listOfNotNull(node.resourceId, node.hint, node.contentDesc)
                .any { SENSITIVE_FIELD_METADATA_REGEX.containsMatchIn(it) }
            if (metadataMatches) return true
        }

        // 对明确在界面上展示动态验证码数字的文本节点同样触发敏感保护
        val textOrDesc = listOfNotNull(node.text, node.contentDesc)
        if (textOrDesc.any { OTP_VALUE_CONTEXT_REGEX.containsMatchIn(it) }) {
            return true
        }

        return false
    }

    /**
     * 当节点为敏感字段且存在文本时，返回掩码 `"***"`；否则原样返回。
     */
    fun redactTextIfSensitive(text: String?, isSensitive: Boolean): String? {
        if (isSensitive && text != null) return MASK
        return text
    }

    /**
     * 对已压缩的紧凑节点执行兜底脱敏，确保出口对象绝不携带敏感字段明文。
     */
    fun redactNode(node: UiNodeCompact): UiNodeCompact {
        val maskedText = redactTextIfSensitive(node.text, node.isSensitiveField)
        val maskedDesc = node.contentDesc?.let { desc ->
            if (OTP_VALUE_CONTEXT_REGEX.containsMatchIn(desc)) {
                OTP_VALUE_CONTEXT_REGEX.replace(desc) { match ->
                    "${match.groupValues[1]}$MASK"
                }
            } else {
                desc
            }
        }
        return if (maskedText != node.text || maskedDesc != node.contentDesc) {
            node.copy(text = maskedText, contentDesc = maskedDesc)
        } else {
            node
        }
    }

    private fun isInputClassName(className: String?): Boolean {
        if (className.isNullOrBlank()) return false
        val shortName = className.substringAfterLast('.')
        return shortName.contains("EditText", ignoreCase = true) ||
            shortName.contains("Password", ignoreCase = true) ||
            shortName.contains("PinEntry", ignoreCase = true)
    }

    companion object {
        const val MASK: String = "***"

        private val SENSITIVE_FIELD_METADATA_REGEX = Regex(
            """(?i)(?:password|passwd|pwd|passcode|pin|secret|cvv|cvc|otp|verify[_-]?code|verification[_-]?code|sms[_-]?code|auth[_-]?code|captcha|pay[_-]?pwd|trade[_-]?pwd|密码|口令|验证码|动态码|校验码)"""
        )

        private val OTP_VALUE_CONTEXT_REGEX = Regex(
            """((?i)(?:验证码|动态码|校验码|otp|verify[_-]?code|verification[_-]?code|sms[_-]?code|auth[_-]?code)["']?\s*(?:[:=：是为]|is)?\s*["']?)(\d{4,8})(?!\d)"""
        )
    }
}
