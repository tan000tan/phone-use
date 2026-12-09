package com.phoneuse.agent.engine.perception

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import com.phoneuse.agent.contract.RectBounds
import com.phoneuse.agent.contract.UiNodeCompact
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Set-of-Mark (SoM) 端侧绘制样式配置。
 */
data class SomStyleConfig(
    val strokeWidthPx: Float = 4f,
    val badgeTextSizePx: Float = 26f,
    val badgePaddingPx: Int = 8,
    val badgeMinWidthPx: Int = 36,
    val badgeHeightPx: Int = 32,
    val paletteColorsArgb: List<Int> = DEFAULT_PALETTE,
    val sensitiveMaskColorArgb: Int = Color.BLACK
) {
    init {
        require(strokeWidthPx > 0f) { "SomStyleConfig.strokeWidthPx must be > 0" }
        require(badgeTextSizePx > 0f) { "SomStyleConfig.badgeTextSizePx must be > 0" }
        require(badgeHeightPx > 0) { "SomStyleConfig.badgeHeightPx must be > 0" }
        require(paletteColorsArgb.isNotEmpty()) { "SomStyleConfig.paletteColorsArgb must not be empty" }
    }

    companion object {
        val DEFAULT_PALETTE: List<Int> = listOf(
            0xFFE53935.toInt(), // 红
            0xFF1E88E5.toInt(), // 蓝
            0xFF43A047.toInt(), // 绿
            0xFFFB8C00.toInt(), // 橙
            0xFF8E24AA.toInt(), // 紫
            0xFF00ACC1.toInt()  // 青
        )
    }
}

/**
 * 单个节点的 SoM 绘制指令。
 */
data class SomBoxSpec(
    val index: Int,
    val label: String,
    val boxBounds: RectBounds,
    val badgeBounds: RectBounds,
    val colorArgb: Int
)

/**
 * 纯 Kotlin 端侧 SoM 绘制计划，脱离 Android Graphics 即可在 JVM 完整验证几何防裁切与敏感遮罩规则。
 */
data class SomDrawPlan(
    val imageWidth: Int,
    val imageHeight: Int,
    val boxes: List<SomBoxSpec>,
    val sensitiveMaskRects: List<RectBounds>
)

/**
 * SoM 几何规划器：计算高对比边框、边缘防裁切编号徽章位置及敏感字段不透明遮罩矩形。
 */
class SomDrawPlanner(
    private val style: SomStyleConfig = SomStyleConfig()
) {

    /**
     * 基于画布尺寸与剪枝脱敏后的交互节点生成绘制计划。
     */
    fun createPlan(
        imageWidth: Int,
        imageHeight: Int,
        nodes: List<UiNodeCompact>
    ): SomDrawPlan {
        if (imageWidth <= 0 || imageHeight <= 0) {
            return SomDrawPlan(
                imageWidth = max(0, imageWidth),
                imageHeight = max(0, imageHeight),
                boxes = emptyList(),
                sensitiveMaskRects = emptyList()
            )
        }

        val boxes = mutableListOf<SomBoxSpec>()
        val sensitiveMasks = mutableListOf<RectBounds>()

        nodes.forEach { node ->
            val clippedBox = clampToCanvas(node.bounds, imageWidth, imageHeight) ?: return@forEach
            val label = "[${node.index}]"
            val badgeBounds = computeEdgeSafeBadgeBounds(
                box = clippedBox,
                label = label,
                imageWidth = imageWidth,
                imageHeight = imageHeight
            )
            val color = style.paletteColorsArgb[node.index % style.paletteColorsArgb.size]

            boxes.add(
                SomBoxSpec(
                    index = node.index,
                    label = label,
                    boxBounds = clippedBox,
                    badgeBounds = badgeBounds,
                    colorArgb = color
                )
            )

            if (node.isSensitiveField) {
                sensitiveMasks.add(clippedBox)
            }
        }

        return SomDrawPlan(
            imageWidth = imageWidth,
            imageHeight = imageHeight,
            boxes = boxes,
            sensitiveMaskRects = sensitiveMasks
        )
    }

    private fun computeEdgeSafeBadgeBounds(
        box: RectBounds,
        label: String,
        imageWidth: Int,
        imageHeight: Int
    ): RectBounds {
        val estimatedTextWidth = (label.length * style.badgeTextSizePx * 0.62f).roundToInt()
        val desiredWidth = max(style.badgeMinWidthPx, estimatedTextWidth + style.badgePaddingPx * 2)
        val badgeWidth = min(desiredWidth, imageWidth)
        val badgeHeight = min(style.badgeHeightPx, imageHeight)

        // 优先置于目标框左上角外侧上方；若贴近屏幕顶部则内缩至目标框顶部内侧，再夹紧到画布范围内
        val preferredTop = if (box.top >= badgeHeight) box.top - badgeHeight else box.top
        val maxLeft = max(0, imageWidth - badgeWidth)
        val maxTop = max(0, imageHeight - badgeHeight)

        val left = box.left.coerceIn(0, maxLeft)
        val top = preferredTop.coerceIn(0, maxTop)
        return RectBounds(
            left = left,
            top = top,
            right = left + badgeWidth,
            bottom = top + badgeHeight
        )
    }

    private fun clampToCanvas(
        bounds: RectBounds,
        imageWidth: Int,
        imageHeight: Int
    ): RectBounds? {
        val left = bounds.left.coerceIn(0, imageWidth)
        val top = bounds.top.coerceIn(0, imageHeight)
        val right = bounds.right.coerceIn(0, imageWidth)
        val bottom = bounds.bottom.coerceIn(0, imageHeight)
        if (right <= left || bottom <= top) return null
        return RectBounds(left, top, right, bottom)
    }
}

/**
 * SoM 图像渲染与落盘抽象接口。
 */
interface SomRenderer {
    suspend fun render(frame: CapturedFrame, plan: SomDrawPlan): String?
}

/**
 * 基于 Android 原生 `Bitmap` 与 `Canvas` 的端侧零算力 SoM 绘制器。
 *
 * 绘制顺序：
 * 1. 首先对 `plan.sensitiveMaskRects` 覆盖不透明实心遮罩，彻底抹除敏感输入区域原文像素；
 * 2. 再绘制各节点的彩色矩形边框与边缘防裁切 `[i]` 编号徽章，并编码保存为 PNG 文件。
 */
class AndroidCanvasSomRenderer(
    private val outputDir: File,
    private val style: SomStyleConfig = SomStyleConfig(),
    private val clock: PerceptionClock = SystemPerceptionClock
) : SomRenderer {

    override suspend fun render(frame: CapturedFrame, plan: SomDrawPlan): String? {
        val decoded = decodeFrameBitmap(frame) ?: return null
        val mutableBitmap = if (decoded.isMutable && decoded.config == Bitmap.Config.ARGB_8888) {
            decoded
        } else {
            val copy = decoded.copy(Bitmap.Config.ARGB_8888, true)
            decoded.recycle()
            copy ?: return null
        }

        return try {
            val canvas = Canvas(mutableBitmap)
            drawSensitiveMasks(canvas, plan.sensitiveMaskRects)
            drawSoMBoxes(canvas, plan.boxes)

            if (!outputDir.exists()) {
                outputDir.mkdirs()
            }
            val outFile = File(outputDir, "som_${clock.nowMs()}.png")
            FileOutputStream(outFile).use { out ->
                mutableBitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            outFile.absolutePath
        } finally {
            mutableBitmap.recycle()
        }
    }

    private fun decodeFrameBitmap(frame: CapturedFrame): Bitmap? {
        frame.pngBytes?.let { bytes ->
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }
        frame.filePath?.let { path ->
            return BitmapFactory.decodeFile(path)
        }
        return null
    }

    private fun drawSensitiveMasks(canvas: Canvas, maskRects: List<RectBounds>) {
        if (maskRects.isEmpty()) return
        val maskColor = style.sensitiveMaskColorArgb
        val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = maskColor
            alpha = 255
        }
        maskRects.forEach { rect ->
            canvas.drawRect(
                rect.left.toFloat(),
                rect.top.toFloat(),
                rect.right.toFloat(),
                rect.bottom.toFloat(),
                maskPaint
            )
        }
    }

    private fun drawSoMBoxes(canvas: Canvas, boxes: List<SomBoxSpec>) {
        if (boxes.isEmpty()) return
        val strokeWidthPx = style.strokeWidthPx
        val badgeTextSizePx = style.badgeTextSizePx
        val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = strokeWidthPx
        }
        val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = badgeTextSizePx
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
        }
        val textBounds = Rect()

        boxes.forEach { spec ->
            boxPaint.color = spec.colorArgb
            canvas.drawRect(
                spec.boxBounds.left.toFloat(),
                spec.boxBounds.top.toFloat(),
                spec.boxBounds.right.toFloat(),
                spec.boxBounds.bottom.toFloat(),
                boxPaint
            )

            badgeBgPaint.color = spec.colorArgb
            val badge = spec.badgeBounds
            canvas.drawRect(
                badge.left.toFloat(),
                badge.top.toFloat(),
                badge.right.toFloat(),
                badge.bottom.toFloat(),
                badgeBgPaint
            )

            textPaint.getTextBounds(spec.label, 0, spec.label.length, textBounds)
            val centerX = (badge.left + badge.right) / 2f
            val centerY = (badge.top + badge.bottom) / 2f - textBounds.exactCenterY()
            canvas.drawText(spec.label, centerX, centerY, textPaint)
        }
    }
}

/**
 * SoM 标注协调器：负责隐私硬门控、截屏调度、几何规划与渲染输出。
 */
class SomAnnotator(
    private val captureSource: ScreenCaptureSource,
    private val renderer: SomRenderer,
    private val planner: SomDrawPlanner = SomDrawPlanner()
) {

    /**
     * 按需生成带 SoM 编号及敏感框遮罩的标注截图路径。
     *
     * 隐私硬规则：
     * - 当 `includeSoMAnnotation == false` 时不截屏，直接返回 `null`；
     * - 当 `isSecureFlag == true` 时**严禁调用截屏源**，强制返回 `null`。
     */
    suspend fun annotateIfAllowed(
        includeSoMAnnotation: Boolean,
        isSecureFlag: Boolean,
        nodes: List<UiNodeCompact>
    ): String? {
        if (!includeSoMAnnotation || isSecureFlag) {
            return null
        }
        val frame = captureSource.capture() ?: return null
        if (frame.width <= 0 || frame.height <= 0) {
            return null
        }
        val plan = planner.createPlan(
            imageWidth = frame.width,
            imageHeight = frame.height,
            nodes = nodes
        )
        return renderer.render(frame, plan)?.takeIf { it.isNotBlank() }
    }
}
