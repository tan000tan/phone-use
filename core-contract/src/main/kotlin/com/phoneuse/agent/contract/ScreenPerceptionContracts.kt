package com.phoneuse.agent.contract

/**
 * 屏幕节点矩形边界（像素坐标）。
 * 允许滑出屏幕边界的负坐标，仅强制保证几何上 right >= left 且 bottom >= top。
 */
data class RectBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    init {
        require(right >= left) { "RectBounds.right ($right) must be >= left ($left)" }
        require(bottom >= top) { "RectBounds.bottom ($bottom) must be >= top ($top)" }
    }

    val width: Int
        get() = right - left

    val height: Int
        get() = bottom - top
}

/**
 * 剪枝脱敏后的可交互 UI 节点紧凑模型。
 */
data class UiNodeCompact(
    val index: Int,
    val text: String? = null,
    val contentDesc: String? = null,
    val resourceId: String? = null,
    val className: String? = null,
    val bounds: RectBounds,
    val clickable: Boolean = false,
    val editable: Boolean = false,
    val scrollable: Boolean = false,
    val isSensitiveField: Boolean = false
) {
    init {
        require(index >= 0) { "UiNodeCompact.index must be >= 0, got $index" }
    }
}

/**
 * 当前屏幕感知快照契约。
 */
data class ScreenSnapshot(
    val timestampMs: Long,
    val packageName: String,
    val activityName: String? = null,
    val screenHash: String,
    val isSecureFlag: Boolean = false,
    val compressedUiTree: String,
    val interactiveNodes: List<UiNodeCompact> = emptyList(),
    val annotatedScreenshotPath: String? = null
) {
    init {
        require(timestampMs >= 0L) { "ScreenSnapshot.timestampMs must be >= 0, got $timestampMs" }
        require(packageName.isNotBlank()) { "ScreenSnapshot.packageName must not be blank" }
        activityName?.let {
            require(it.isNotBlank()) { "ScreenSnapshot.activityName must not be blank when present" }
        }
        require(screenHash.isNotBlank()) { "ScreenSnapshot.screenHash must not be blank" }
        annotatedScreenshotPath?.let {
            require(it.isNotBlank()) {
                "ScreenSnapshot.annotatedScreenshotPath must not be blank when present"
            }
        }
    }
}
