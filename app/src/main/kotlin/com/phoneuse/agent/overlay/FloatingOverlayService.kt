package com.phoneuse.agent.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import com.phoneuse.agent.MainActivity
import com.phoneuse.agent.PhoneUseApplication
import com.phoneuse.agent.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * 全局悬浮窗与透明视觉叠加层宿主服务骨架：
 * - 负责前台通知保活（Android 14+ 声明 `specialUse` 前台服务类型）；
 * - 管理悬浮窗控制窗口与全屏触摸穿透视觉叠加层窗口（`FLAG_NOT_TOUCHABLE | FLAG_NOT_FOCUSABLE`）；
 * - 正式 Compose 视觉视图渲染留待 M8b 按 `UI_SPEC.md` 接入。
 */
class FloatingOverlayService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var windowManager: WindowManager? = null
    private var capsuleHostView: View? = null
    private var touchPassThroughOverlayView: View? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as? WindowManager
        startForegroundSafely()

        val app = application as? PhoneUseApplication ?: return
        val store = app.container.overlayStateStore
        store.setOverlayEnabled(true)

        ensureOverlayWindowsAttached()

        serviceScope.launch {
            store.state.collectLatest { state ->
                updateNotificationSummary(state)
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
        detachOverlayWindows()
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

    private fun ensureOverlayWindowsAttached() {
        if (!Settings.canDrawOverlays(this)) return
        val wm = windowManager ?: return

        if (touchPassThroughOverlayView == null) {
            val passThrough = View(this)
            val overlayParams = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                // 严格对齐 UI_SPEC.md 4.2：绝对不可触摸且不可聚焦，禁止拦截任何屏幕触摸
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            )
            runCatching {
                wm.addView(passThrough, overlayParams)
                touchPassThroughOverlayView = passThrough
            }
        }

        if (capsuleHostView == null) {
            val capsule = View(this)
            val capsuleParams = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = 48
            }
            runCatching {
                wm.addView(capsule, capsuleParams)
                capsuleHostView = capsule
            }
        }
    }

    private fun detachOverlayWindows() {
        val wm = windowManager ?: return
        capsuleHostView?.let { view ->
            runCatching { wm.removeView(view) }
        }
        capsuleHostView = null

        touchPassThroughOverlayView?.let { view ->
            runCatching { wm.removeView(view) }
        }
        touchPassThroughOverlayView = null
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
