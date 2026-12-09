package com.phoneuse.agent.engine.perception

import com.phoneuse.agent.contract.ScreenSnapshot
import com.phoneuse.agent.contract.UiNodeCompact
import java.security.MessageDigest

/**
 * 屏幕状态哈希计算配置。
 */
data class ScreenHashConfig(
    val coordinateBucketPx: Int = 8,
    val maxHashedNodes: Int = 120
) {
    init {
        require(coordinateBucketPx > 0) {
            "ScreenHashConfig.coordinateBucketPx must be > 0, got $coordinateBucketPx"
        }
        require(maxHashedNodes > 0) {
            "ScreenHashConfig.maxHashedNodes must be > 0, got $maxHashedNodes"
        }
    }
}

/**
 * 确定性界面状态哈希计算器（SHA-256）。
 *
 * 设计权衡：
 * - 纳入前台包名、Activity、安全窗口标记以及剪枝后关键节点的类名、资源 ID、量化坐标、交互状态与脱敏后文本；
 * - 排除 `timestampMs` 与 `coordinateBucketPx` 范围内的像素微抖动，确保批准后重读屏防漂移与死循环熔断稳定可靠；
 * - 对 `isSensitiveField == true` 的节点始终以 `"***"` 参与摘要，绝不将敏感明文写入哈希输入。
 */
class ScreenHashCalculator(
    private val config: ScreenHashConfig = ScreenHashConfig()
) {

    /**
     * 基于屏幕快照核心结构计算 64 位小写十六进制 SHA-256 哈希。
     */
    fun calculateHash(snapshot: ScreenSnapshot): String {
        return calculateHash(
            packageName = snapshot.packageName,
            activityName = snapshot.activityName,
            isSecureFlag = snapshot.isSecureFlag,
            nodes = snapshot.interactiveNodes
        )
    }

    /**
     * 基于窗口元信息与交互节点列表计算确定性 SHA-256 哈希。
     */
    fun calculateHash(
        packageName: String,
        activityName: String?,
        isSecureFlag: Boolean,
        nodes: List<UiNodeCompact>
    ): String {
        val canonicalPayload = buildString(512) {
            append("pkg=").append(packageName.trim())
            append("|act=").append(activityName?.trim().orEmpty())
            append("|sec=").append(isSecureFlag)
            nodes.take(config.maxHashedNodes).forEach { node ->
                val shortClass = node.className?.substringAfterLast('.')?.trim().orEmpty()
                val resId = node.resourceId?.trim().orEmpty()
                val safeText = if (node.isSensitiveField && node.text != null) {
                    SensitiveNodeDetector.MASK
                } else {
                    node.text.orEmpty()
                }
                val b = node.bounds
                append('\n')
                    .append(shortClass).append('|')
                    .append(resId).append('|')
                    .append(quantize(b.left)).append(',')
                    .append(quantize(b.top)).append(',')
                    .append(quantize(b.right)).append(',')
                    .append(quantize(b.bottom)).append('|')
                    .append(if (node.clickable) 'C' else '-')
                    .append(if (node.editable) 'E' else '-')
                    .append(if (node.scrollable) 'S' else '-')
                    .append(if (node.isSensitiveField) 'P' else '-')
                    .append('|').append(safeText)
                    .append('|').append(node.contentDesc.orEmpty())
            }
        }

        val digest = MessageDigest.getInstance("SHA-256")
            .digest(canonicalPayload.toByteArray(Charsets.UTF_8))
        return digest.joinToString(separator = "") { byte ->
            "%02x".format(byte.toInt() and 0xFF)
        }
    }

    private fun quantize(coordinate: Int): Int {
        return Math.floorDiv(coordinate, config.coordinateBucketPx)
    }
}
