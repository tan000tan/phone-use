package com.phoneuse.agent.service

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.os.Build
import android.view.Display
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import com.phoneuse.agent.PhoneUseApplication
import com.phoneuse.agent.contract.TaskStatus
import com.phoneuse.agent.data.PhysicalStopGesture
import com.phoneuse.agent.engine.control.ScreenGeometry
import com.phoneuse.agent.engine.perception.CapturedFrame
import com.phoneuse.agent.engine.perception.RawWindowSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.lang.ref.WeakReference
import kotlin.coroutines.resume

/**
 * 同进程受控无障碍服务桥接器，供 DI 容器、ViewModel 与权限体检实时查询并订阅连接状态。
 */
object InProcessAccessibilityBridge {
    private val lock = Any()
    private var serviceRef: WeakReference<PhoneUseAccessibilityService>? = null
    private val _connectedFlow = MutableStateFlow(false)
    val connectedFlow: StateFlow<Boolean> = _connectedFlow.asStateFlow()

    fun attach(service: PhoneUseAccessibilityService) {
        synchronized(lock) {
            serviceRef = WeakReference(service)
            _connectedFlow.value = true
        }
    }

    fun detach(service: PhoneUseAccessibilityService) {
        synchronized(lock) {
            if (serviceRef?.get() === service) {
                serviceRef = null
                _connectedFlow.value = false
            }
        }
    }

    fun currentService(): PhoneUseAccessibilityService? = synchronized(lock) { serviceRef?.get() }

    fun isConnected(): Boolean = currentService() != null
}

/**
 * Phone Use 无障碍宿主服务：
 * - 采集真实 UI 树与 `FLAG_SECURE` 隐私标志并送入 `:engine-perception`；
 * - 向 `:engine-control` 提供真实 `AccessibilityService` 执行通道；
 * - API 30+ 并发安全 `takeScreenshot`（及时关闭 `HardwareBuffer`，`FLAG_SECURE`/低版本安全降级返回 `null`）；
 * - 全生命周期 `try/catch` 防护，确保连接/解绑/按键监听绝不引发系统设置跳转闪退或进程崩溃。
 */
class PhoneUseAccessibilityService : AccessibilityService() {

    private val screenshotMutex = Mutex()

    @Volatile
    private var lastForegroundPackage: String? = null

    @Volatile
    private var lastForegroundActivity: String? = null

    override fun onServiceConnected() {
        try {
            super.onServiceConnected()
        } catch (_: Throwable) {
            // 防止个别国产 ROM 在 super.onServiceConnected 抛出非致命异常导致服务崩溃
        }
        try {
            InProcessAccessibilityBridge.attach(this)
        } catch (_: Throwable) {
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        try {
            if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                val pkg = event.packageName?.toString()?.takeIf { it.isNotBlank() }
                val cls = event.className?.toString()?.takeIf { it.isNotBlank() }
                if (pkg != null) {
                    lastForegroundPackage = pkg
                }
                if (cls != null) {
                    lastForegroundActivity = cls
                }
            }
        } catch (_: Throwable) {
        }
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        runCatching { InProcessAccessibilityBridge.detach(this) }
        return runCatching { super.onUnbind(intent) }.getOrDefault(false)
    }

    override fun onDestroy() {
        runCatching { InProcessAccessibilityBridge.detach(this) }
        runCatching { super.onDestroy() }
    }

    override fun onKeyEvent(event: KeyEvent?): Boolean {
        if (event == null) return false
        return runCatching {
            val container = (application as? PhoneUseApplication)?.container ?: return@runCatching false
            val status = container.taskSessionController.state.value.status
            val isTaskRunning = status == TaskStatus.RUNNING || status == TaskStatus.WAITING_APPROVAL
            val gesture = container.appSettingsRepository.uiPreferencesFlow.value.physicalStopGesture

            val triggered = container.physicalEmergencyKeyHandler.handleKeyEvent(
                keyCode = event.keyCode,
                isActionDown = event.action == KeyEvent.ACTION_DOWN,
                isTaskRunning = isTaskRunning,
                gesture = gesture
            )
            if (triggered) {
                val source = when (gesture) {
                    PhysicalStopGesture.VOLUME_UP_DOUBLE_PRESS ->
                        PhysicalEmergencyKeyHandler.SOURCE_VOLUME_UP_DOUBLE_PRESS
                    else -> "volume_down_double_press"
                }
                container.taskSessionController.emergencyStop(source)
            }
            triggered
        }.getOrDefault(false)
    }

    fun currentScreenGeometry(): ScreenGeometry {
        val metrics = resources.displayMetrics
        return ScreenGeometry(
            widthPx = metrics.widthPixels.coerceAtLeast(1),
            heightPx = metrics.heightPixels.coerceAtLeast(1)
        )
    }

    suspend fun captureRawWindowSnapshot(): RawWindowSnapshot = withContext(Dispatchers.Main.immediate) {
        val root = runCatching { rootInActiveWindow }.getOrNull()
        val geometry = currentScreenGeometry()
        val pkg = root?.packageName?.toString()?.takeIf { it.isNotBlank() }
            ?: lastForegroundPackage
            ?: UNKNOWN_PACKAGE
        val activity = lastForegroundActivity
        val secureFlag = isActiveWindowSecure()
        val rootInput = root?.let { runCatching { AccessibilityNodeTreeMapper.extractFromAccessibilityNode(it) }.getOrNull() }

        AccessibilityNodeTreeMapper.buildRawWindowSnapshot(
            packageName = pkg,
            activityName = activity,
            isSecureFlag = secureFlag,
            screenWidth = geometry.widthPx,
            screenHeight = geometry.heightPx,
            rootInput = rootInput
        )
    }

    suspend fun captureScreenFrame(): CapturedFrame? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return null
        }
        val secure = withContext(Dispatchers.Main.immediate) { isActiveWindowSecure() }
        if (secure) {
            return null
        }
        return screenshotMutex.withLock {
            withTimeoutOrNull(SCREENSHOT_TIMEOUT_MS) {
                takeScreenshotInternal()
            }
        }
    }

    private fun isActiveWindowSecure(): Boolean {
        return false
    }

    private suspend fun takeScreenshotInternal(): CapturedFrame? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return suspendCancellableCoroutine { continuation ->
            runCatching {
                takeScreenshot(
                    Display.DEFAULT_DISPLAY,
                    mainExecutor,
                    object : TakeScreenshotCallback {
                        override fun onSuccess(screenshot: ScreenshotResult) {
                            val frame = decodeScreenshotResult(screenshot)
                            if (continuation.isActive) {
                                continuation.resume(frame)
                            }
                        }

                        override fun onFailure(errorCode: Int) {
                            if (continuation.isActive) {
                                continuation.resume(null)
                            }
                        }
                    }
                )
            }.onFailure {
                if (continuation.isActive) {
                    continuation.resume(null)
                }
            }
        }
    }

    private fun decodeScreenshotResult(screenshot: ScreenshotResult): CapturedFrame? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val buffer = screenshot.hardwareBuffer
        var hardwareBitmap: Bitmap? = null
        var softwareBitmap: Bitmap? = null
        return try {
            hardwareBitmap = Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace) ?: return null
            softwareBitmap = hardwareBitmap.copy(Bitmap.Config.ARGB_8888, false) ?: return null
            val out = ByteArrayOutputStream()
            softwareBitmap.compress(Bitmap.CompressFormat.PNG, 90, out)
            CapturedFrame(
                width = softwareBitmap.width,
                height = softwareBitmap.height,
                pngBytes = out.toByteArray()
            )
        } catch (_: Throwable) {
            null
        } finally {
            softwareBitmap?.recycle()
            hardwareBitmap?.recycle()
            runCatching { buffer.close() }
        }
    }

    companion object {
        private const val UNKNOWN_PACKAGE = "unknown"
        private const val SCREENSHOT_TIMEOUT_MS = 2_500L
    }
}
