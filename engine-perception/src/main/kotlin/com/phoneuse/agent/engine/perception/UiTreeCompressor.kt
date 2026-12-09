package com.phoneuse.agent.engine.perception

import com.phoneuse.agent.contract.RectBounds
import com.phoneuse.agent.contract.UiNodeCompact
import kotlin.math.max
import kotlin.math.min

/**
 * UI 树剪枝与文本压缩参数配置。
 */
data class CompressionConfig(
    val maxNodes: Int = 120,
    val maxTextLength: Int = 80
) {
    init {
        require(maxNodes > 0) { "CompressionConfig.maxNodes must be > 0, got $maxNodes" }
        require(maxTextLength >= 4) { "CompressionConfig.maxTextLength must be >= 4, got $maxTextLength" }
    }
}

/**
 * UI 树剪枝压缩结果。
 */
data class CompressedUiResult(
    val interactiveNodes: List<UiNodeCompact>,
    val compressedUiTree: String,
    val truncatedCount: Int = 0
)

/**
 * 无障碍 UI 树剪枝与 Token 压缩器。
 *
 * 规则：
 * 1. 过滤 `visibleToUser == false` 节点及其子树；
 * 2. 若提供了屏幕宽高，将节点矩形裁剪至 `[0, 0, screenWidth, screenHeight]`，丢弃完全滑出屏幕或零尺寸节点；
 * 3. 折叠纯装饰性无语义容器与冗余单子代包装层（如 `LinearLayout(clickable) -> TextView("登录")` 合并为一个高密度节点）；
 * 4. 遇到 `WebView` 时不截断其子代遍历，完整提取网页可交互与文本节点；
 * 5. 对敏感字段置位 `isSensitiveField = true` 并将文本统一脱敏为 `"***"`；
 * 6. 按前序 DFS 稳定顺序分配连续 `index (0..N-1)`，并执行节点上限与文本长度截断防止 Token 爆炸。
 */
class UiTreeCompressor(
    private val config: CompressionConfig = CompressionConfig(),
    private val sensitiveNodeDetector: SensitiveNodeDetector = SensitiveNodeDetector()
) {

    /**
     * 对原始窗口快照执行剪枝、脱敏与紧凑序列化。
     */
    fun compress(snapshot: RawWindowSnapshot): CompressedUiResult {
        val root = snapshot.rootNode ?: return CompressedUiResult(
            interactiveNodes = emptyList(),
            compressedUiTree = EMPTY_TREE_TEXT
        )

        val collected = mutableListOf<UiNodeCompact>()
        var truncatedCount = 0

        fun emitNode(candidate: CandidateNode) {
            if (collected.size < config.maxNodes) {
                val compacted = UiNodeCompact(
                    index = collected.size,
                    text = candidate.text,
                    contentDesc = candidate.contentDesc,
                    resourceId = candidate.resourceId,
                    className = candidate.className,
                    bounds = candidate.bounds,
                    clickable = candidate.clickable,
                    editable = candidate.editable,
                    scrollable = candidate.scrollable,
                    isSensitiveField = candidate.isSensitive
                )
                collected.add(sensitiveNodeDetector.redactNode(compacted))
            } else {
                truncatedCount++
            }
        }

        fun traverse(node: RawAccessibilityNode) {
            if (!node.visibleToUser) return

            val clippedBounds = clipBoundsIfNeeded(node.bounds, snapshot.screenWidth, snapshot.screenHeight)
            val isWebView = isWebViewClass(node.className)
            val isSensitive = sensitiveNodeDetector.isSensitive(node)

            // 尝试将“单子代纯展示叶子”折叠进可点击父容器，消除嵌套冗余并降低 Token 消耗
            if (clippedBounds != null && canCollapseSingleChildIntoClickableParent(node, isWebView)) {
                val soleChild = node.children.single()
                val childClipped = clipBoundsIfNeeded(soleChild.bounds, snapshot.screenWidth, snapshot.screenHeight)
                if (childClipped != null) {
                    val mergedSensitive = isSensitive || sensitiveNodeDetector.isSensitive(soleChild)
                    val mergedText = formatNodeText(soleChild.text, mergedSensitive)
                    val mergedDesc = formatOptionalText(soleChild.contentDesc)
                    val mergedResId = node.resourceId?.takeIf { it.isNotBlank() }
                        ?: soleChild.resourceId?.takeIf { it.isNotBlank() }
                    emitNode(
                        CandidateNode(
                            text = mergedText,
                            contentDesc = mergedDesc,
                            resourceId = mergedResId,
                            className = node.className,
                            bounds = clippedBounds,
                            clickable = node.clickable,
                            editable = node.editable,
                            scrollable = node.scrollable,
                            isSensitive = mergedSensitive
                        )
                    )
                    return
                }
            }

            val isInteractive = node.clickable || node.editable || node.scrollable || node.isPassword
            val normalizedText = formatNodeText(node.text, isSensitive)
            val normalizedDesc = formatOptionalText(node.contentDesc)
            val hasSemanticContent = normalizedText != null || normalizedDesc != null

            if (clippedBounds != null && (isInteractive || hasSemanticContent || isSensitive)) {
                emitNode(
                    CandidateNode(
                        text = normalizedText,
                        contentDesc = normalizedDesc,
                        resourceId = node.resourceId?.takeIf { it.isNotBlank() },
                        className = node.className,
                        bounds = clippedBounds,
                        clickable = node.clickable,
                        editable = node.editable,
                        scrollable = node.scrollable,
                        isSensitive = isSensitive
                    )
                )
            }

            // 无论当前节点是否保留（尤其是 WebView 或滚动容器），继续前序遍历可见子节点
            for (child in node.children) {
                traverse(child)
            }
        }

        traverse(root)

        val serialized = formatCompressedTree(collected, truncatedCount)
        return CompressedUiResult(
            interactiveNodes = collected,
            compressedUiTree = serialized,
            truncatedCount = truncatedCount
        )
    }

    private fun canCollapseSingleChildIntoClickableParent(
        node: RawAccessibilityNode,
        isWebView: Boolean
    ): Boolean {
        if (isWebView) return false
        if (!node.clickable || node.editable || node.scrollable || node.isPassword) return false
        if (!node.text.isNullOrBlank() || !node.contentDesc.isNullOrBlank()) return false
        if (node.children.size != 1) return false

        val child = node.children.single()
        if (!child.visibleToUser || child.children.isNotEmpty()) return false
        if (child.clickable || child.editable || child.scrollable || child.isPassword) return false
        return !child.text.isNullOrBlank() || !child.contentDesc.isNullOrBlank()
    }

    private fun clipBoundsIfNeeded(
        bounds: RectBounds,
        screenWidth: Int,
        screenHeight: Int
    ): RectBounds? {
        if (bounds.width <= 0 || bounds.height <= 0) return null
        if (screenWidth <= 0 || screenHeight <= 0) return bounds

        val left = max(0, min(bounds.left, screenWidth))
        val top = max(0, min(bounds.top, screenHeight))
        val right = max(0, min(bounds.right, screenWidth))
        val bottom = max(0, min(bounds.bottom, screenHeight))
        if (right <= left || bottom <= top) return null
        return RectBounds(left, top, right, bottom)
    }

    private fun formatNodeText(rawText: String?, isSensitive: Boolean): String? {
        val cleaned = rawText?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (isSensitive) return SensitiveNodeDetector.MASK
        return truncate(cleaned)
    }

    private fun formatOptionalText(rawText: String?): String? {
        val cleaned = rawText?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return truncate(cleaned)
    }

    private fun truncate(value: String): String {
        val singleLine = value.replace('\n', ' ').replace('\r', ' ')
        if (singleLine.length <= config.maxTextLength) return singleLine
        val keepLength = (config.maxTextLength - ELLIPSIS.length).coerceAtLeast(1)
        return singleLine.take(keepLength) + ELLIPSIS
    }

    private fun formatCompressedTree(nodes: List<UiNodeCompact>, truncatedCount: Int): String {
        if (nodes.isEmpty()) return EMPTY_TREE_TEXT
        val lines = buildList {
            nodes.forEach { node ->
                add(formatNodeLine(node))
            }
            if (truncatedCount > 0) {
                add("... (+$truncatedCount more nodes truncated)")
            }
        }
        return lines.joinToString(separator = "\n")
    }

    private fun formatNodeLine(node: UiNodeCompact): String {
        val shortClass = node.className?.substringAfterLast('.')?.ifBlank { DEFAULT_CLASS_LABEL }
            ?: DEFAULT_CLASS_LABEL
        val sb = StringBuilder(96)
        sb.append('[').append(node.index).append("] ").append(shortClass)

        node.resourceId?.takeIf { it.isNotBlank() }?.let { resId ->
            sb.append(" id=").append(resId.substringAfterLast('/'))
        }

        val displayText = sensitiveNodeDetector.redactTextIfSensitive(node.text, node.isSensitiveField)
        displayText?.let { text ->
            sb.append(" text=\"").append(escapeQuoted(text)).append('"')
        }

        node.contentDesc?.let { desc ->
            sb.append(" desc=\"").append(escapeQuoted(desc)).append('"')
        }

        val b = node.bounds
        sb.append(" (").append(b.left).append(',').append(b.top)
            .append(',').append(b.right).append(',').append(b.bottom).append(')')

        if (node.clickable) sb.append(" clickable")
        if (node.editable) sb.append(" editable")
        if (node.scrollable) sb.append(" scrollable")
        if (node.isSensitiveField) sb.append(" sensitive")

        return sb.toString()
    }

    private fun escapeQuoted(value: String): String {
        return value.replace("\\", "\\\\").replace("\"", "\\\"")
    }

    private fun isWebViewClass(className: String?): Boolean {
        return className?.contains("WebView", ignoreCase = true) == true
    }

    private data class CandidateNode(
        val text: String?,
        val contentDesc: String?,
        val resourceId: String?,
        val className: String?,
        val bounds: RectBounds,
        val clickable: Boolean,
        val editable: Boolean,
        val scrollable: Boolean,
        val isSensitive: Boolean
    )

    companion object {
        const val EMPTY_TREE_TEXT: String = "(empty)"
        private const val DEFAULT_CLASS_LABEL: String = "Node"
        private const val ELLIPSIS: String = "..."
    }
}
