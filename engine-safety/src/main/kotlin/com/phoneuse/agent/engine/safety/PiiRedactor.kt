package com.phoneuse.agent.engine.safety

import com.phoneuse.agent.contract.ScreenSnapshot

/**
 * PII 与敏感隐私脱敏器：
 * 1. 将 [ScreenSnapshot.interactiveNodes] 中 `isSensitiveField == true` 的节点文本掩码为 `"***"`；
 * 2. 对日志与 UI 树文本中的密钥前缀、密码键值对、验证码、手机号、身份证号、银行卡号做边界安全脱敏，
 *    避免破坏 JSON 结构与正常 13 位毫秒级时间戳。
 */
class PiiRedactor {

    /**
     * 对屏幕感知快照执行隐私脱敏，返回脱敏后的副本。
     */
    fun redactSnapshot(snapshot: ScreenSnapshot): ScreenSnapshot {
        val redactedNodes = snapshot.interactiveNodes.map { node ->
            if (node.isSensitiveField && node.text != null) {
                node.copy(text = MASK)
            } else {
                node
            }
        }
        return snapshot.copy(
            compressedUiTree = redactText(snapshot.compressedUiTree),
            interactiveNodes = redactedNodes
        )
    }

    /**
     * 对日志文本或序列化 UI 树字符串执行 PII 与凭据脱敏。
     */
    fun redactText(input: String): String {
        if (input.isEmpty()) return input
        var result = input

        // 1. 常见 API 密钥前缀（sk- / rk- / pk- / AIza）
        result = API_KEY_REGEX.replace(result, MASK)

        // 2. JSON 键值对形式密码与凭据字段，保留外层引号与 JSON 结构
        result = JSON_SECRET_KV_REGEX.replace(result) { match ->
            "${match.groupValues[1]}$MASK${match.groupValues[3]}"
        }

        // 3. 普通 key=value / key: value 形式密码字段
        result = PLAIN_SECRET_KV_REGEX.replace(result) { match ->
            "${match.groupValues[1]}${match.groupValues[2]}$MASK"
        }

        // 4. 语境关联的 4-8 位验证码 / OTP
        result = OTP_CONTEXT_REGEX.replace(result) { match ->
            "${match.groupValues[1]}$MASK"
        }

        // 5. 18 位中国居民身份证号（严格校验出生年份与月日，防止误伤长数字串）
        result = ID_CARD_REGEX.replace(result) { match ->
            val raw = match.groupValues[1]
            "${raw.take(6)}********${raw.takeLast(4)}"
        }

        // 6. 16-19 位银行卡号（支持 4 位空格或短横线分隔；避开 13 位毫秒时间戳）
        result = BANK_CARD_16_19_REGEX.replace(result) { match ->
            val digits = match.value.filter { it.isDigit() }
            "${digits.take(4)}********${digits.takeLast(4)}"
        }

        // 7. 13-15 位非 1 开头的卡号（避开 16xx/17xx/18xx/19xx 13 位时间戳）
        result = BANK_CARD_13_15_REGEX.replace(result) { match ->
            "${match.groupValues[1]}****${match.groupValues[2]}"
        }

        // 8. 11 位中国大陆手机号（严格要求前后均非数字）
        result = MOBILE_PHONE_REGEX.replace(result) { match ->
            "${match.groupValues[1]}****${match.groupValues[2]}"
        }

        return result
    }

    companion object {
        const val MASK: String = "***"

        private val API_KEY_REGEX = Regex("""(?i)\b(?:sk|rk|pk)-[A-Za-z0-9._-]{6,}|\bAIza[A-Za-z0-9_-]{8,}""")

        private val JSON_SECRET_KV_REGEX = Regex(
            """("(?i)(?:password|passwd|pwd|passcode|secret|pin|密码|口令)"\s*:\s*")([^"]*)(")"""
        )

        private val PLAIN_SECRET_KV_REGEX = Regex(
            """((?i)\b(?:password|passwd|pwd|passcode|secret|pin)|密码|口令)\s*([=：:])\s*([^\s,;}"'\]]+)"""
        )

        private val OTP_CONTEXT_REGEX = Regex(
            """((?i)(?:验证码|动态码|校验码|otp|verify[_-]?code|verification[_-]?code|sms[_-]?code|auth[_-]?code)["']?\s*(?:[:=：是为]|is)?\s*["']?)(\d{4,8})(?!\d)"""
        )

        private val ID_CARD_REGEX = Regex(
            """(?<![0-9A-Za-z])([1-9]\d{5}(?:19|20)\d{2}(?:0[1-9]|1[0-2])(?:0[1-9]|[12]\d|3[01])\d{3}[0-9Xx])(?![0-9A-Za-z])"""
        )

        private val BANK_CARD_16_19_REGEX = Regex(
            """(?<!\d)\d{4}[\s-]?\d{4}[\s-]?\d{4}[\s-]?\d{4,7}(?!\d)"""
        )

        private val BANK_CARD_13_15_REGEX = Regex(
            """(?<!\d)([3-6]\d{3})\d{5,7}(\d{4})(?!\d)"""
        )

        private val MOBILE_PHONE_REGEX = Regex(
            """(?<!\d)(1[3-9]\d)\d{4}(\d{4})(?!\d)"""
        )
    }
}
