package com.phoneuse.agent.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isEmpty
import com.phoneuse.agent.contract.SafetyMode
import com.phoneuse.agent.data.PresetSkillEntry
import com.phoneuse.agent.di.PendingApprovalUiModel
import com.phoneuse.agent.ui.safety.ApprovalUiModelMapper
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

internal data class OverlayPalette(
    val bg: Int,
    val surface: Int,
    val hairline: Int,
    val textPrimary: Int,
    val textSecondary: Int,
    val primaryActionBg: Int,
    val primaryActionFg: Int,
    val danger: Int = 0xFFEF4444.toInt(),
    val autoColor: Int = 0xFF10A37F.toInt()
) {
    companion object {
        fun forDark(isDark: Boolean): OverlayPalette = if (isDark) {
            OverlayPalette(
                bg = 0xF0212121.toInt(),
                surface = 0xFF2F2F2F.toInt(),
                hairline = 0xFF383838.toInt(),
                textPrimary = 0xFFECECEC.toInt(),
                textSecondary = 0xFFB4B4B4.toInt(),
                primaryActionBg = 0xFF8F73FF.toInt(),
                primaryActionFg = Color.WHITE
            )
        } else {
            OverlayPalette(
                bg = 0xF5FFFFFF.toInt(),
                surface = 0xFFF4F4F4.toInt(),
                hairline = 0xFFE5E5E5.toInt(),
                textPrimary = 0xFF0D0D0D.toInt(),
                textSecondary = 0xFF676767.toInt(),
                primaryActionBg = 0xFF7C5CFF.toInt(),
                primaryActionFg = Color.WHITE
            )
        }
    }
}

/**
 * 触摸穿透透明视觉叠加层（原生 Canvas 绘制点击波纹圆圈 + 滑动方向箭头，500ms 自动淡出）。
 */
class VisualEffectsOverlayView(context: Context) : View(context) {

    private data class ActiveEffect(
        val effect: VisualTouchEffect,
        val startedAtMs: Long
    )

    private val activeEffects = mutableListOf<ActiveEffect>()
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2.5f)
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = sp(11f)
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(3f)
        strokeCap = Paint.Cap.ROUND
    }
    private val arrowPath = Path()

    fun enqueueEffect(effect: VisualTouchEffect) {
        activeEffects.add(ActiveEffect(effect, SystemClock.uptimeMillis()))
        postInvalidateOnAnimation()
    }

    fun clearAll() {
        activeEffects.clear()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (activeEffects.isEmpty() || width <= 0 || height <= 0) return

        val now = SystemClock.uptimeMillis()
        val iterator = activeEffects.iterator()
        while (iterator.hasNext()) {
            val item = iterator.next()
            val elapsed = (now - item.startedAtMs).coerceAtLeast(0L)
            if (elapsed >= EFFECT_DURATION_MS) {
                iterator.remove()
                continue
            }
            val progress = elapsed.toFloat() / EFFECT_DURATION_MS.toFloat()
            val alpha = ((1f - progress) * 230).roundToInt().coerceIn(0, 255)
            when (val eff = item.effect) {
                is VisualTouchEffect.TapRipple -> drawTapRipple(canvas, eff, progress, alpha)
                is VisualTouchEffect.SwipeTrail -> drawSwipeTrail(canvas, eff, progress, alpha)
            }
        }
        if (activeEffects.isNotEmpty()) {
            postInvalidateOnAnimation()
        }
    }

    private fun drawTapRipple(
        canvas: Canvas,
        eff: VisualTouchEffect.TapRipple,
        progress: Float,
        alpha: Int
    ) {
        val cx = eff.normalizedX * width
        val cy = eff.normalizedY * height
        val baseRadius = dp(if (eff.isLongPress) 18f else 12f)
        val radius = baseRadius + dp(20f) * progress

        ringPaint.color = Color.argb(alpha, 16, 163, 127)
        canvas.drawCircle(cx, cy, radius, ringPaint)

        fillPaint.color = Color.argb((alpha * 0.28f).roundToInt(), 16, 163, 127)
        canvas.drawCircle(cx, cy, baseRadius, fillPaint)

        eff.indexLabel?.let { label ->
            fillPaint.color = Color.argb(alpha, 13, 13, 13)
            canvas.drawCircle(cx + dp(14f), cy - dp(14f), dp(10f), fillPaint)
            textPaint.alpha = alpha
            canvas.drawText(label, cx + dp(14f), cy - dp(10f), textPaint)
        }
    }

    private fun drawSwipeTrail(
        canvas: Canvas,
        eff: VisualTouchEffect.SwipeTrail,
        progress: Float,
        alpha: Int
    ) {
        val sx = eff.startX * width
        val sy = eff.startY * height
        val ex = eff.endX * width
        val ey = eff.endY * height
        val curX = sx + (ex - sx) * progress.coerceAtMost(0.85f) / 0.85f
        val curY = sy + (ey - sy) * progress.coerceAtMost(0.85f) / 0.85f

        arrowPaint.color = Color.argb(alpha, 16, 163, 127)
        canvas.drawLine(sx, sy, curX, curY, arrowPaint)

        val angle = atan2((curY - sy).toDouble(), (curX - sx).toDouble())
        val headLen = dp(12f)
        arrowPath.reset()
        arrowPath.moveTo(curX, curY)
        arrowPath.lineTo(
            (curX - headLen * cos(angle - 0.5)).toFloat(),
            (curY - headLen * sin(angle - 0.5)).toFloat()
        )
        arrowPath.moveTo(curX, curY)
        arrowPath.lineTo(
            (curX - headLen * cos(angle + 0.5)).toFloat(),
            (curY - headLen * sin(angle + 0.5)).toFloat()
        )
        canvas.drawPath(arrowPath, arrowPaint)
    }

    private fun dp(value: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, resources.displayMetrics)

    private fun sp(value: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value, resources.displayMetrics)

    companion object {
        private const val EFFECT_DURATION_MS = 500L
    }
}

/**
 * 原生三态悬浮窗视图控制器：
 * - 状态 1（IDLE_EDGE）：半透明靠边吸附小胶囊，单击展开快捷指令卡；
 * - 状态 2（RUNNING_CAPSULE）：顶部监控胶囊（安全色点 + 步数/上限 + 动作摘要 + L1/L2/L3 + 暂停 + 红色急停），单击文字区展开最近 3 步日志；
 * - 状态 3（PAUSED_TAKEOVER）：暂停/接管态（`[继续执行]` / `[补充指令]` / `[终止]`）。
 */
@SuppressLint("ViewConstructor")
class FloatingCapsuleHostView(
    context: Context,
    private val onDragDelta: (dx: Int, dy: Int) -> Unit,
    private val onDragFinished: (mode: OverlayDisplayMode) -> Unit,
    private val onRequestFocusMode: (needsImeFocus: Boolean) -> Unit,
    private val onSubmitQuickTask: (String) -> Unit,
    private val onSelectSafetyMode: (SafetyMode) -> Unit,
    private val onTriggerSkill: (PresetSkillEntry) -> Unit,
    private val onPauseTask: () -> Unit,
    private val onEmergencyStop: () -> Unit,
    private val onResumeTask: (String?) -> Unit,
    private val onTerminateTask: () -> Unit
) : FrameLayout(context) {

    private var currentState: OverlayUiState = OverlayUiState()
    private var currentSkills: List<PresetSkillEntry> = emptyList()
    private var isDarkTheme: Boolean = false
    private var idleExpanded: Boolean = false
    private var runningLogsExpanded: Boolean = false
    private var takeoverInputExpanded: Boolean = false

    fun render(
        state: OverlayUiState,
        skills: List<PresetSkillEntry>,
        isDark: Boolean
    ) {
        val stateChanged = state != currentState || isDark != isDarkTheme || skills != currentSkills
        currentState = state
        currentSkills = skills
        isDarkTheme = isDark

        if (state.mode != OverlayDisplayMode.IDLE_EDGE) {
            idleExpanded = false
        }
        if (state.mode != OverlayDisplayMode.RUNNING_CAPSULE) {
            runningLogsExpanded = false
        }
        if (state.mode != OverlayDisplayMode.PAUSED_TAKEOVER) {
            takeoverInputExpanded = false
        }

        if (stateChanged || isEmpty()) {
            rebuildUi()
        }
    }

    private fun rebuildUi() {
        removeAllViews()
        val palette = OverlayPalette.forDark(isDarkTheme)
        val model = OverlayRenderModel.fromState(currentState)

        val needsFocus = (currentState.mode == OverlayDisplayMode.IDLE_EDGE && idleExpanded) ||
            (currentState.mode == OverlayDisplayMode.PAUSED_TAKEOVER && takeoverInputExpanded)
        onRequestFocusMode(needsFocus)

        when (currentState.mode) {
            OverlayDisplayMode.IDLE_EDGE -> {
                if (idleExpanded) {
                    addView(buildIdleExpandedCard(palette, model))
                } else {
                    addView(buildIdlePill(palette, model))
                }
            }

            OverlayDisplayMode.RUNNING_CAPSULE -> addView(buildRunningCapsule(palette, model))
            OverlayDisplayMode.PAUSED_TAKEOVER -> addView(buildPausedTakeoverCard(palette, model))
        }
    }

    @SuppressLint("SetTextI18n")
    private fun buildIdlePill(palette: OverlayPalette, model: OverlayRenderModel): View {
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = pillBackground(palette.bg, palette.hairline, dp(999f))
            setPadding(dpInt(12f), dpInt(8f), dpInt(12f), dpInt(8f))
        }
        container.addView(createDotView(model.safetyDotColorArgb.toInt()))
        container.addView(spaceView(6f))
        container.addView(
            TextView(context).apply {
                text = "Phone Use"
                setTextColor(palette.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                paint.isFakeBoldText = true
            }
        )
        attachDragAndTap(container, currentState.mode) {
            idleExpanded = true
            rebuildUi()
        }
        return container
    }

    private fun buildIdleExpandedCard(palette: OverlayPalette, model: OverlayRenderModel): View {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = pillBackground(palette.bg, palette.hairline, dp(14f))
            setPadding(dpInt(14f), dpInt(12f), dpInt(14f), dpInt(12f))
            layoutParams = LayoutParams(dpInt(290f), LayoutParams.WRAP_CONTENT)
        }

        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(createDotView(model.safetyDotColorArgb.toInt()))
        header.addView(spaceView(6f))
        header.addView(
            TextView(context).apply {
                text = "快捷指令"
                setTextColor(palette.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                paint.isFakeBoldText = true
                layoutParams = LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
            }
        )
        header.addView(
            createActionText("收起", palette.textSecondary) {
                idleExpanded = false
                rebuildUi()
            }
        )
        card.addView(header)
        card.addView(verticalSpace(8f))

        val input = EditText(context).apply {
            hint = "输入任务指令…"
            setHintTextColor(palette.textSecondary)
            setTextColor(palette.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            background = pillBackground(palette.surface, palette.hairline, dp(10f))
            setPadding(dpInt(10f), dpInt(8f), dpInt(10f), dpInt(8f))
            maxLines = 3
        }
        card.addView(input)
        card.addView(verticalSpace(8f))

        val modeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        listOf(
            SafetyMode.READ_ONLY to "只读",
            SafetyMode.AUTO to "AUTO",
            SafetyMode.TURBO to "TURBO"
        ).forEachIndexed { idx, (mode, label) ->
            if (idx > 0) modeRow.addView(spaceView(6f))
            val selected = currentState.safetyMode == mode
            modeRow.addView(
                TextView(context).apply {
                    text = label
                    setTextColor(if (selected) palette.primaryActionFg else palette.textPrimary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    background = pillBackground(
                        if (selected) palette.primaryActionBg else palette.surface,
                        palette.hairline,
                        dp(999f)
                    )
                    setPadding(dpInt(10f), dpInt(5f), dpInt(10f), dpInt(5f))
                    setOnClickListener { onSelectSafetyMode(mode) }
                }
            )
        }
        card.addView(modeRow)

        val enabledSkills = currentSkills.filter { it.manifest.enabled }
        if (enabledSkills.isNotEmpty()) {
            card.addView(verticalSpace(8f))
            val skillRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            enabledSkills.take(3).forEachIndexed { idx, skill ->
                if (idx > 0) skillRow.addView(spaceView(6f))
                skillRow.addView(
                    TextView(context).apply {
                        text = skill.displayName
                        setTextColor(palette.textPrimary)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        background = pillBackground(palette.surface, palette.hairline, dp(8f))
                        setPadding(dpInt(8f), dpInt(4f), dpInt(8f), dpInt(4f))
                        setOnClickListener {
                            idleExpanded = false
                            onTriggerSkill(skill)
                        }
                    }
                )
            }
            card.addView(skillRow)
        }

        card.addView(verticalSpace(10f))
        card.addView(
            TextView(context).apply {
                text = "发送执行"
                gravity = Gravity.CENTER
                setTextColor(palette.primaryActionFg)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                paint.isFakeBoldText = true
                background = pillBackground(palette.primaryActionBg, palette.primaryActionBg, dp(10f))
                setPadding(dpInt(12f), dpInt(8f), dpInt(12f), dpInt(8f))
                setOnClickListener {
                    val goal = input.text?.toString()?.trim().orEmpty()
                    if (goal.isNotEmpty()) {
                        idleExpanded = false
                        onSubmitQuickTask(goal)
                    }
                }
            }
        )
        return card
    }

    private fun buildRunningCapsule(palette: OverlayPalette, model: OverlayRenderModel): View {
        val wrapper = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = pillBackground(palette.bg, palette.hairline, dp(16f))
            setPadding(dpInt(12f), dpInt(8f), dpInt(10f), dpInt(8f))
            layoutParams = LayoutParams(dpInt(332f), LayoutParams.WRAP_CONTENT)
        }

        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topRow.addView(createDotView(model.safetyDotColorArgb.toInt()))
        topRow.addView(spaceView(8f))

        val summaryText = TextView(context).apply {
            text = model.capsuleHeadline
            setTextColor(palette.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        }
        attachDragAndTap(summaryText, currentState.mode) {
            runningLogsExpanded = !runningLogsExpanded
            rebuildUi()
        }
        topRow.addView(summaryText)
        topRow.addView(spaceView(6f))

        topRow.addView(
            TextView(context).apply {
                text = "暂停"
                setTextColor(palette.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                background = pillBackground(palette.surface, palette.hairline, dp(999f))
                setPadding(dpInt(9f), dpInt(4f), dpInt(9f), dpInt(4f))
                setOnClickListener { onPauseTask() }
            }
        )
        topRow.addView(spaceView(6f))
        topRow.addView(
            TextView(context).apply {
                text = "急停"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                paint.isFakeBoldText = true
                background = pillBackground(palette.danger, palette.danger, dp(999f))
                setPadding(dpInt(10f), dpInt(4f), dpInt(10f), dpInt(4f))
                setOnClickListener { onEmergencyStop() }
            }
        )
        wrapper.addView(topRow)

        if (runningLogsExpanded && model.recentLogs.isNotEmpty()) {
            wrapper.addView(verticalSpace(6f))
            model.recentLogs.forEach { logLine ->
                wrapper.addView(
                    TextView(context).apply {
                        text = logLine
                        setTextColor(palette.textSecondary)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    }
                )
            }
        }

        return wrapper
    }

    private fun buildPausedTakeoverCard(palette: OverlayPalette, model: OverlayRenderModel): View {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = pillBackground(palette.bg, palette.hairline, dp(14f))
            setPadding(dpInt(14f), dpInt(12f), dpInt(14f), dpInt(12f))
            layoutParams = LayoutParams(dpInt(308f), LayoutParams.WRAP_CONTENT)
        }

        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(createDotView(model.safetyDotColorArgb.toInt()))
        header.addView(spaceView(6f))
        header.addView(
            TextView(context).apply {
                text = "任务已暂停 / 等待人工接管"
                setTextColor(palette.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                paint.isFakeBoldText = true
            }
        )
        attachDragAndTap(header, currentState.mode) {}
        card.addView(header)

        card.addView(verticalSpace(4f))
        card.addView(
            TextView(context).apply {
                text = model.capsuleHeadline
                setTextColor(palette.textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            }
        )

        var supplementalInput: EditText? = null
        if (takeoverInputExpanded) {
            card.addView(verticalSpace(8f))
            supplementalInput = EditText(context).apply {
                hint = "输入补充纠偏指令…"
                setHintTextColor(palette.textSecondary)
                setTextColor(palette.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                background = pillBackground(palette.surface, palette.hairline, dp(10f))
                setPadding(dpInt(10f), dpInt(8f), dpInt(10f), dpInt(8f))
            }
            card.addView(supplementalInput)
        }

        card.addView(verticalSpace(10f))
        val btnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        btnRow.addView(
            TextView(context).apply {
                text = "继续执行"
                gravity = Gravity.CENTER
                setTextColor(palette.primaryActionFg)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                paint.isFakeBoldText = true
                background = pillBackground(palette.primaryActionBg, palette.primaryActionBg, dp(8f))
                setPadding(dpInt(10f), dpInt(7f), dpInt(10f), dpInt(7f))
                layoutParams = LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener {
                    val extra = supplementalInput?.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                    takeoverInputExpanded = false
                    onResumeTask(extra)
                }
            }
        )
        btnRow.addView(spaceView(6f))
        btnRow.addView(
            TextView(context).apply {
                text = if (takeoverInputExpanded) "收起" else "补充指令"
                gravity = Gravity.CENTER
                setTextColor(palette.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                background = pillBackground(palette.surface, palette.hairline, dp(8f))
                setPadding(dpInt(10f), dpInt(7f), dpInt(10f), dpInt(7f))
                setOnClickListener {
                    takeoverInputExpanded = !takeoverInputExpanded
                    rebuildUi()
                }
            }
        )
        btnRow.addView(spaceView(6f))
        btnRow.addView(
            TextView(context).apply {
                text = "终止"
                gravity = Gravity.CENTER
                setTextColor(palette.danger)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                background = pillBackground(palette.surface, palette.danger, dp(8f))
                setPadding(dpInt(10f), dpInt(7f), dpInt(10f), dpInt(7f))
                setOnClickListener { onTerminateTask() }
            }
        )
        card.addView(btnRow)
        return card
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDragAndTap(
        target: View,
        mode: OverlayDisplayMode,
        onTap: () -> Unit
    ) {
        val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        var startRawX = 0f
        var startRawY = 0f
        var lastRawX = 0f
        var lastRawY = 0f
        var dragging = false

        target.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startRawX = event.rawX
                    startRawY = event.rawY
                    lastRawX = event.rawX
                    lastRawY = event.rawY
                    dragging = false
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dxTotal = event.rawX - startRawX
                    val dyTotal = event.rawY - startRawY
                    if (!dragging && (abs(dxTotal) > touchSlop || abs(dyTotal) > touchSlop)) {
                        dragging = true
                    }
                    if (dragging) {
                        val dx = (event.rawX - lastRawX).roundToInt()
                        val dy = (event.rawY - lastRawY).roundToInt()
                        lastRawX = event.rawX
                        lastRawY = event.rawY
                        onDragDelta(dx, dy)
                    }
                    true
                }

                MotionEvent.ACTION_UP -> {
                    if (dragging) {
                        onDragFinished(mode)
                    } else {
                        target.performClick()
                        onTap()
                    }
                    true
                }

                else -> false
            }
        }
    }

    private fun createDotView(colorArgb: Int): View = View(context).apply {
        layoutParams = LinearLayout.LayoutParams(dpInt(7f), dpInt(7f))
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(colorArgb)
        }
    }

    private fun createActionText(label: String, color: Int, onClick: () -> Unit): View =
        TextView(context).apply {
            text = label
            setTextColor(color)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dpInt(4f), dpInt(2f), dpInt(4f), dpInt(2f))
            setOnClickListener { onClick() }
        }

    private fun spaceView(dpWidth: Float): View = View(context).apply {
        layoutParams = LinearLayout.LayoutParams(dpInt(dpWidth), 1)
    }

    private fun verticalSpace(dpHeight: Float): View = View(context).apply {
        layoutParams = LinearLayout.LayoutParams(1, dpInt(dpHeight))
    }

    private fun pillBackground(fillColor: Int, strokeColor: Int, radiusPx: Float): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(fillColor)
            setStroke(dpInt(1f).coerceAtLeast(1), strokeColor)
        }

    private fun dp(v: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)

    private fun dpInt(v: Float): Int = dp(v).roundToInt()
}

/**
 * 悬浮窗系统级高危动作审批卡片（当应用退到后台跨 App 执行任务时自动弹出）。
 */
@SuppressLint("ViewConstructor", "SetTextI18n")
class OverlayApprovalCardView(
    context: Context,
    pending: PendingApprovalUiModel,
    isDark: Boolean,
    private val onApprove: (Boolean) -> Unit,
    private val onDeny: () -> Unit,
    private val onTakeover: () -> Unit
) : FrameLayout(context) {

    init {
        val palette = OverlayPalette.forDark(isDark)
        val presentation = ApprovalUiModelMapper.map(pending)

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(16f)
                setColor(palette.bg)
                setStroke(dpInt(1f), palette.hairline)
            }
            setPadding(dpInt(16f), dpInt(14f), dpInt(16f), dpInt(14f))
            layoutParams = LayoutParams(dpInt(336f), LayoutParams.WRAP_CONTENT)
        }

        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        headerRow.addView(
            View(context).apply {
                layoutParams = LinearLayout.LayoutParams(dpInt(7f), dpInt(7f))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(presentation.riskAccentColorArgb.toInt())
                }
            }
        )
        headerRow.addView(View(context).apply { layoutParams = LinearLayout.LayoutParams(dpInt(8f), 1) })
        headerRow.addView(
            TextView(context).apply {
                text = presentation.riskCategoryLabel
                setTextColor(presentation.riskAccentColorArgb.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                paint.isFakeBoldText = true
            }
        )
        card.addView(headerRow)

        card.addView(
            TextView(context).apply {
                text = "目标应用：${presentation.targetAppPackage}"
                setTextColor(palette.textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setPadding(0, dpInt(4f), 0, dpInt(6f))
            }
        )

        card.addView(
            TextView(context).apply {
                text = presentation.actionSummary
                setTextColor(palette.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(10f)
                    setColor(palette.surface)
                    setStroke(dpInt(1f), palette.hairline)
                }
                setPadding(dpInt(10f), dpInt(8f), dpInt(10f), dpInt(8f))
            }
        )

        presentation.screenshotPath?.let { path ->
            val bmp = runCatching { BitmapFactory.decodeFile(path) }.getOrNull()
            if (bmp != null) {
                card.addView(
                    ImageView(context).apply {
                        setImageBitmap(bmp)
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dpInt(100f)).apply {
                            topMargin = dpInt(8f)
                        }
                    }
                )
            }
        }

        card.addView(
            TextView(context).apply {
                text = presentation.antiDriftWarning
                setTextColor(palette.textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setPadding(0, dpInt(6f), 0, dpInt(6f))
            }
        )

        var exemptCheckBox: CheckBox? = null
        if (presentation.showSessionExemptCheckbox) {
            exemptCheckBox = CheckBox(context).apply {
                text = "本任务内同类动作不再询问"
                setTextColor(palette.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            }
            card.addView(exemptCheckBox)
        }

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dpInt(8f), 0, 0)
        }
        row.addView(
            buildButton("拒绝并暂停", palette.surface, palette.danger, palette.danger) { onDeny() }
                .apply { layoutParams = LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f) }
        )
        row.addView(View(context).apply { layoutParams = LinearLayout.LayoutParams(dpInt(8f), 1) })
        row.addView(
            buildButton("我来手动接管", palette.surface, palette.textPrimary, palette.hairline) { onTakeover() }
                .apply { layoutParams = LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f) }
        )
        card.addView(row)

        if (presentation.showApproveButton) {
            card.addView(
                buildButton("批准执行", palette.primaryActionBg, palette.primaryActionFg, palette.primaryActionBg) {
                    onApprove(exemptCheckBox?.isChecked == true)
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                        topMargin = dpInt(8f)
                    }
                }
            )
        }

        addView(card)
    }

    private fun buildButton(
        label: String,
        bgColor: Int,
        fgColor: Int,
        borderColor: Int,
        onClick: () -> Unit
    ): TextView = TextView(context).apply {
        text = label
        gravity = Gravity.CENTER
        setTextColor(fgColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        paint.isFakeBoldText = true
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(10f)
            setColor(bgColor)
            setStroke(dpInt(1f), borderColor)
        }
        setPadding(dpInt(10f), dpInt(9f), dpInt(10f), dpInt(9f))
        setOnClickListener { onClick() }
    }

    private fun dp(v: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)

    private fun dpInt(v: Float): Int = dp(v).roundToInt()
}
