package com.phoneuse.agent.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import com.phoneuse.agent.MainActivity
import com.phoneuse.agent.PhoneUseApplication
import com.phoneuse.agent.R
import com.phoneuse.agent.data.AppThemeMode
import com.phoneuse.agent.di.PendingApprovalUiModel
import com.phoneuse.agent.di.PhoneUseAppContainer
import com.phoneuse.agent.engine.safety.UserApprovalDecision
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * 全局悬浮窗与透明视觉叠加层宿主服务：
 * - 前台通知保活（Android 14+ 声明 `specialUse` 前台服务类型）；
 * - 纯原生 Android `View` + `Canvas` 渲染三态悬浮窗与触摸穿透视觉叠加层（`FLAG_NOT_TOUCHABLE | FLAG_NOT_FOCUSABLE`）；
 * - 后台跨 App 运行命中高危动作时，同步弹出系统级审批卡片。
 */
class FloatingOverlayService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var windowManager: WindowManager? = null
    private var capsuleHostView: FloatingCapsuleHostView? = null
    private var capsuleLayoutParams: WindowManager.LayoutParams? = null
    private var visualEffectsView: VisualEffectsOverlayView? = null
    private var approvalCardView: OverlayApprovalCardView? = null
    private var lastRenderedMode: OverlayDisplayMode? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as? WindowManager
        startForegroundSafely()

        val app = application as? PhoneUseApplication ?: return
        val container = app.container
        val store = container.overlayStateStore
        store.setOverlayEnabled(true)

        ensureOverlayWindowsAttached(container)

        serviceScope.launch {
            combine(
                store.state,
                container.appSettingsRepository.skillsFlow,
                container.appSettingsRepository.uiPreferencesFlow
            ) { overlayState, skills, prefs ->
                Triple(overlayState, skills, prefs)
            }.collectLatest { (overlayState, skills, prefs) ->
                val isDark = resolveIsDarkTheme(prefs.themeMode)
                updateNotificationSummary(overlayState)
                if (!overlayState.visualOverlayEnabled) {
                    visualEffectsView?.clearAll()
                }
                if (lastRenderedMode != overlayState.mode) {
                    applyDefaultPositionForMode(overlayState.mode)
                    lastRenderedMode = overlayState.mode
                }
                capsuleHostView?.render(overlayState, skills, isDark)
            }
        }

        serviceScope.launch {
            store.visualEffects.collect { effect ->
                if (store.state.value.visualOverlayEnabled) {
                    visualEffectsView?.enqueueEffect(effect)
                }
            }
        }

        serviceScope.launch {
            combine(
                container.pendingApprovalFlow,
                container.isMainActivityForeground,
                container.appSettingsRepository.uiPreferencesFlow
            ) { pending, isForeground, prefs ->
                Triple(pending, isForeground, prefs)
            }.collectLatest { (pending, isForeground, prefs) ->
                if (pending != null && !isForeground) {
                    showBackgroundApprovalCard(container, pending, prefs.approvalPopupPosition, resolveIsDarkTheme(prefs.themeMode))
                } else {
                    dismissBackgroundApprovalCard()
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onDestroy() {
        val app = application as? PhoneUseApplication
        app?.container?.overlayStateStore?.setOverlayEnabled(false)
        detachAllOverlayWindows()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startForegroundSafely() {
        createNotificationChannelIfNeeded()
        val notification = buildNotification("悬浮窗待命中 · 随时可一键急停")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotificationSummary(state: OverlayUiState) {
        val text = when (state.mode) {
            OverlayDisplayMode.IDLE_EDGE -> "悬浮窗待命中 · 安全模式 ${state.safetyMode.name}"
            OverlayDisplayMode.RUNNING_CAPSULE ->
                "运行中 ${state.currentStep}/${state.maxSteps} · ${state.routeLabel} · ${state.currentActionSummary.ifBlank { "执行中" }}"
            OverlayDisplayMode.PAUSED_TAKEOVER -> "已暂停/待接管 · 已释放屏幕控制锁"
        }
        val manager = getSystemService(NOTIFICATION_SERVICE) as? NotificationManager ?: return
        manager.notify(NOTIFICATION_ID, buildNotification(text))
    }

    private fun createNotificationChannelIfNeeded() {
        val manager = getSystemService(NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Phone Use 悬浮窗保活",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "维持全局悬浮窗监控与一键急停响应"
                setShowBadge(false)
            }
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(contentText: String): Notification {
        val launchIntent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(contentText)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()
    }

    private fun ensureOverlayWindowsAttached(container: PhoneUseAppContainer) {
        if (!Settings.canDrawOverlays(this)) return
        val wm = windowManager ?: return

        if (visualEffectsView == null) {
            val passThrough = VisualEffectsOverlayView(this)
            val overlayParams = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                // 严格对齐 UI_SPEC.md 4.2：绝对不可触摸且不可聚焦，禁止拦截任何触摸事件
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            )
            runCatching {
                wm.addView(passThrough, overlayParams)
                visualEffectsView = passThrough
            }
        }

        if (capsuleHostView == null) {
            val metrics = resources.displayMetrics
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = 16
                y = (metrics.heightPixels * 0.25f).toInt()
            }
            val host = FloatingCapsuleHostView(
                context = this,
                onDragDelta = { dx, dy ->
                    val currentParams = capsuleLayoutParams ?: return@FloatingCapsuleHostView
                    currentParams.x += dx
                    currentParams.y += dy
                    runCatching { wm.updateViewLayout(capsuleHostView, currentParams) }
                },
                onDragFinished = { mode ->
                    if (mode == OverlayDisplayMode.IDLE_EDGE) {
                        snapIdleCapsuleToNearestEdge()
                    }
                },
                onRequestFocusMode = { needsImeFocus ->
                    val currentParams = capsuleLayoutParams ?: return@FloatingCapsuleHostView
                    val targetFlags = if (needsImeFocus) {
                        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                    } else {
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    }
                    if (currentParams.flags != targetFlags) {
                        currentParams.flags = targetFlags
                        runCatching { wm.updateViewLayout(capsuleHostView, currentParams) }
                    }
                },
                onSubmitQuickTask = { goal ->
                    container.taskSessionController.start(
                        taskId = UUID.randomUUID().toString(),
                        goal = goal,
                        policy = container.appSettingsRepository.safetyPolicyFlow.value,
                        activeSkills = container.appSettingsRepository.skillsFlow.value
                            .map { it.manifest }
                            .filter { it.enabled }
                    )
                },
                onSelectSafetyMode = { mode ->
                    serviceScope.launch {
                        container.appSettingsRepository.updateSafetyMode(mode)
                    }
                },
                onTriggerSkill = { skill ->
                    container.taskSessionController.start(
                        taskId = UUID.randomUUID().toString(),
                        goal = skill.defaultGoalTemplate,
                        policy = container.appSettingsRepository.safetyPolicyFlow.value,
                        activeSkills = container.appSettingsRepository.skillsFlow.value
                            .map { it.manifest }
                            .filter { it.enabled }
                    )
                },
                onPauseTask = {
                    serviceScope.launch {
                        container.taskSessionController.pause("悬浮窗暂停")
                    }
                },
                onEmergencyStop = {
                    container.taskSessionController.emergencyStop("overlay_emergency_stop")
                },
                onResumeTask = { extraInstruction ->
                    container.taskSessionController.resume(
                        supplementalInstruction = extraInstruction,
                        policy = container.appSettingsRepository.safetyPolicyFlow.value,
                        activeSkills = container.appSettingsRepository.skillsFlow.value
                            .map { it.manifest }
                            .filter { it.enabled }
                    )
                },
                onTerminateTask = {
                    container.taskSessionController.emergencyStop("overlay_terminate")
                    container.overlayStateStore.resetToIdle()
                }
            )
            runCatching {
                wm.addView(host, params)
                capsuleHostView = host
                capsuleLayoutParams = params
            }
        }
    }

    private fun snapIdleCapsuleToNearestEdge() {
        val wm = windowManager ?: return
        val host = capsuleHostView ?: return
        val params = capsuleLayoutParams ?: return
        val screenWidth = resources.displayMetrics.widthPixels
        val centerX = params.x + host.width / 2
        params.x = if (centerX < screenWidth / 2) {
            12
        } else {
            (screenWidth - host.width - 12).coerceAtLeast(12)
        }
        runCatching { wm.updateViewLayout(host, params) }
    }

    private fun applyDefaultPositionForMode(mode: OverlayDisplayMode) {
        val wm = windowManager ?: return
        val host = capsuleHostView ?: return
        val params = capsuleLayoutParams ?: return
        val metrics = resources.displayMetrics
        when (mode) {
            OverlayDisplayMode.IDLE_EDGE -> {
                params.x = 12
                params.y = (metrics.heightPixels * 0.28f).toInt()
            }
            OverlayDisplayMode.RUNNING_CAPSULE -> {
                params.x = ((metrics.widthPixels - (332 * metrics.density).toInt()) / 2).coerceAtLeast(12)
                params.y = (36 * metrics.density).toInt()
            }
            OverlayDisplayMode.PAUSED_TAKEOVER -> {
                params.x = ((metrics.widthPixels - (308 * metrics.density).toInt()) / 2).coerceAtLeast(12)
                params.y = (48 * metrics.density).toInt()
            }
        }
        runCatching { wm.updateViewLayout(host, params) }
    }

    private fun showBackgroundApprovalCard(
        container: PhoneUseAppContainer,
        pending: PendingApprovalUiModel,
        position: com.phoneuse.agent.data.ApprovalPopupPosition,
        isDark: Boolean
    ) {
        if (!Settings.canDrawOverlays(this)) return
        val wm = windowManager ?: return
        dismissBackgroundApprovalCard()

        val card = OverlayApprovalCardView(
            context = this,
            pending = pending,
            isDark = isDark,
            onApprove = { exempt ->
                container.submitApprovalDecision(
                    pending.request.requestId,
                    UserApprovalDecision.Approve(exemptCategoryForSession = exempt)
                )
            },
            onDeny = {
                container.submitApprovalDecision(
                    pending.request.requestId,
                    UserApprovalDecision.Deny("悬浮窗审批弹窗拒绝并暂停")
                )
            },
            onTakeover = {
                container.submitApprovalDecision(
                    pending.request.requestId,
                    UserApprovalDecision.Takeover("用户选择手动接管")
                )
            }
        )
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = if (position == com.phoneuse.agent.data.ApprovalPopupPosition.BOTTOM_SHEET) {
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            } else {
                Gravity.CENTER
            }
            y = 48
        }
        runCatching {
            wm.addView(card, params)
            approvalCardView = card
        }
    }

    private fun dismissBackgroundApprovalCard() {
        val wm = windowManager ?: return
        approvalCardView?.let { view ->
            runCatching { wm.removeView(view) }
        }
        approvalCardView = null
    }

    private fun detachAllOverlayWindows() {
        val wm = windowManager ?: return
        dismissBackgroundApprovalCard()
        capsuleHostView?.let { view -> runCatching { wm.removeView(view) } }
        capsuleHostView = null
        capsuleLayoutParams = null
        visualEffectsView?.let { view -> runCatching { wm.removeView(view) } }
        visualEffectsView = null
    }

    private fun resolveIsDarkTheme(mode: AppThemeMode): Boolean = when (mode) {
        AppThemeMode.DARK -> true
        AppThemeMode.LIGHT -> false
        AppThemeMode.SYSTEM -> {
            val nightMask = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
            nightMask == Configuration.UI_MODE_NIGHT_YES
        }
    }

    companion object {
        private const val CHANNEL_ID = "phone_use_overlay_channel"
        private const val NOTIFICATION_ID = 1001
        private const val ACTION_STOP = "com.phoneuse.agent.action.STOP_OVERLAY"

        fun start(context: Context) {
            val intent = Intent(context, FloatingOverlayService::class.java)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, FloatingOverlayService::class.java))
        }
    }
}
