package com.phoneuse.agent.engine.perception

import com.phoneuse.agent.contract.ScreenPerceptionEngine
import com.phoneuse.agent.contract.ScreenSnapshot

/**
 * `:core-contract` 中 [ScreenPerceptionEngine] 窄腰接口的完整实现。
 *
 * 执行流水线：
 * 1. 通过 [AccessibilityTreeSource] 采集当前窗口原始无障碍树与 `isSecureFlag` 状态；
 * 2. 通过 [UiTreeCompressor] 过滤不可见/零尺寸/冗余容器，识别敏感输入域并脱敏，生成紧凑 UI 树与节点列表；
 * 3. 通过 [ScreenHashCalculator] 计算防抖动、确定性的 SHA-256 `screenHash`；
 * 4. 通过 [SomAnnotator] 按需执行端侧 SoM 标注与敏感区域遮罩（`isSecureFlag == true` 时强制禁止截屏）。
 */
class ScreenPerceptionEngineImpl(
    private val treeSource: AccessibilityTreeSource,
    private val somAnnotator: SomAnnotator,
    private val compressor: UiTreeCompressor = UiTreeCompressor(),
    private val hashCalculator: ScreenHashCalculator = ScreenHashCalculator(),
    private val clock: PerceptionClock = SystemPerceptionClock
) : ScreenPerceptionEngine {

    constructor(
        treeSource: AccessibilityTreeSource,
        captureSource: ScreenCaptureSource,
        somRenderer: SomRenderer,
        compressor: UiTreeCompressor = UiTreeCompressor(),
        hashCalculator: ScreenHashCalculator = ScreenHashCalculator(),
        planner: SomDrawPlanner = SomDrawPlanner(),
        clock: PerceptionClock = SystemPerceptionClock
    ) : this(
        treeSource = treeSource,
        somAnnotator = SomAnnotator(captureSource, somRenderer, planner),
        compressor = compressor,
        hashCalculator = hashCalculator,
        clock = clock
    )

    override suspend fun captureSnapshot(includeSoMAnnotation: Boolean): ScreenSnapshot {
        val rawWindow = treeSource.captureTree()
        val safePackageName = rawWindow.packageName.trim().ifEmpty { UNKNOWN_PACKAGE_NAME }
        val safeActivityName = rawWindow.activityName?.trim()?.ifEmpty { null }

        val compressed = compressor.compress(rawWindow)
        val screenHash = hashCalculator.calculateHash(
            packageName = safePackageName,
            activityName = safeActivityName,
            isSecureFlag = rawWindow.isSecureFlag,
            nodes = compressed.interactiveNodes
        )
        val annotatedScreenshotPath = somAnnotator.annotateIfAllowed(
            includeSoMAnnotation = includeSoMAnnotation,
            isSecureFlag = rawWindow.isSecureFlag,
            nodes = compressed.interactiveNodes
        )

        return ScreenSnapshot(
            timestampMs = clock.nowMs().coerceAtLeast(0L),
            packageName = safePackageName,
            activityName = safeActivityName,
            screenHash = screenHash,
            isSecureFlag = rawWindow.isSecureFlag,
            compressedUiTree = compressed.compressedUiTree,
            interactiveNodes = compressed.interactiveNodes,
            annotatedScreenshotPath = annotatedScreenshotPath
        )
    }

    companion object {
        private const val UNKNOWN_PACKAGE_NAME: String = "unknown"
    }
}
