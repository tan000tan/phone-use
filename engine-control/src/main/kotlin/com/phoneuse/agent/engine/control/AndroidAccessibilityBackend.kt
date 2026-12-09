package com.phoneuse.agent.engine.control

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.view.accessibility.AccessibilityNodeInfo
import com.phoneuse.agent.contract.RectBounds
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Android 平台无障碍底层实现：
 * 封装 `AccessibilityService` 节点操作、手势派发、剪贴板读写与带超时上限的 `WakeLock` 控制。
 */
class AndroidAccessibilityBackend(
    private val serviceProvider: () -> AccessibilityService?,
    private val appContext: Context
) : AccessibilityBackend {

    private val wakeLockMutex = Any()
    private var wakeLock: PowerManager.WakeLock? = null

    override fun isReady(): Boolean = serviceProvider() != null

    override suspend fun clickNode(nodeIndex: Int, bounds: RectBounds): Boolean {
        val service = serviceProvider() ?: return false
        val root = service.rootInActiveWindow ?: return false
        val target = findNodeByBounds(root, bounds, requireClickable = true)
            ?: findNodeByBounds(root, bounds, requireClickable = false)
            ?: return false
        return target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    override suspend fun dispatchTap(xPx: Float, yPx: Float): Boolean {
        val service = serviceProvider() ?: return false
        val path = Path().apply { moveTo(xPx, yPx) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, TAP_STROKE_DURATION_MS)
        return dispatchSingleStroke(service, stroke)
    }

    override suspend fun dispatchLongPress(xPx: Float, yPx: Float, durationMs: Long): Boolean {
        val service = serviceProvider() ?: return false
        val path = Path().apply { moveTo(xPx, yPx) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceAtLeast(1L))
        return dispatchSingleStroke(service, stroke)
    }

    override suspend fun dispatchSwipe(
        startXPx: Float,
        startYPx: Float,
        endXPx: Float,
        endYPx: Float,
        durationMs: Long
    ): Boolean {
        val service = serviceProvider() ?: return false
        val path = Path().apply {
            moveTo(startXPx, startYPx)
            lineTo(endXPx, endYPx)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceAtLeast(1L))
        return dispatchSingleStroke(service, stroke)
    }

    override suspend fun setNodeText(
        nodeIndex: Int?,
        bounds: RectBounds?,
        text: String,
        clearBeforeInput: Boolean,
        submitAfterInput: Boolean
    ): Boolean {
        val service = serviceProvider() ?: return false
        val root = service.rootInActiveWindow ?: return false
        val target = resolveEditableTarget(root, bounds) ?: return false

        target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        if (clearBeforeInput) {
            val clearArgs = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "")
            }
            target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, clearArgs)
        }
        val setArgs = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val ok = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, setArgs)
        if (ok && submitAfterInput) {
            performImeEnterIfSupported(target)
        }
        return ok
    }

    override suspend fun performPasteOnNode(
        nodeIndex: Int?,
        bounds: RectBounds?,
        clearBeforeInput: Boolean,
        submitAfterInput: Boolean
    ): Boolean {
        val service = serviceProvider() ?: return false
        val root = service.rootInActiveWindow ?: return false
        val target = resolveEditableTarget(root, bounds) ?: return false

        target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        if (clearBeforeInput) {
            val clearArgs = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "")
            }
            target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, clearArgs)
        }
        val pasted = target.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        if (pasted && submitAfterInput) {
            performImeEnterIfSupported(target)
        }
        return pasted
    }

    override suspend fun performGlobalAction(action: AccessibilityGlobalAction): Boolean {
        val service = serviceProvider() ?: return false
        val globalId = when (action) {
            AccessibilityGlobalAction.BACK -> AccessibilityService.GLOBAL_ACTION_BACK
            AccessibilityGlobalAction.HOME -> AccessibilityService.GLOBAL_ACTION_HOME
            AccessibilityGlobalAction.RECENTS -> AccessibilityService.GLOBAL_ACTION_RECENTS
            AccessibilityGlobalAction.NOTIFICATIONS -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
        }
        return service.performGlobalAction(globalId)
    }

    override suspend fun pressKeyCode(keyCode: Int): Boolean {
        val service = serviceProvider() ?: return false
        if (keyCode == KEYCODE_ENTER || keyCode == KEYCODE_DPAD_CENTER) {
            val root = service.rootInActiveWindow ?: return false
            val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                ?: root.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)
                ?: return false
            return if (keyCode == KEYCODE_ENTER) {
                performImeEnterIfSupported(focused)
            } else {
                focused.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
        }
        return false
    }

    override suspend fun launchApp(packageName: String): Boolean {
        val pm = appContext.packageManager
        val directIntent = pm.getLaunchIntentForPackage(packageName.trim())
        val resolvedIntent = directIntent ?: run {
            val installedEntries = queryLaunchableApps()
            val resolvedPkg = AppPackageResolver.resolve(packageName, installedEntries)
                ?: return false
            pm.getLaunchIntentForPackage(resolvedPkg)
        } ?: return false

        resolvedIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            appContext.startActivity(resolvedIntent)
            true
        }.getOrDefault(false)
    }

    private fun queryLaunchableApps(): List<InstalledAppEntry> {
        val pm = appContext.packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return runCatching {
            pm.queryIntentActivities(mainIntent, 0).mapNotNull { info ->
                val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                val label = info.loadLabel(pm)?.toString().orEmpty()
                InstalledAppEntry(packageName = pkg, label = label)
            }
        }.getOrDefault(emptyList())
    }

    override suspend fun readClipboard(): String? {
        val clipboard = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            ?: return null
        val clip = clipboard.primaryClip ?: return null
        if (clip.itemCount <= 0) return null
        return clip.getItemAt(0).coerceToText(appContext)?.toString()
    }

    override suspend fun writeClipboard(text: String): Boolean {
        val clipboard = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            ?: return false
        clipboard.setPrimaryClip(ClipData.newPlainText(CLIPBOARD_LABEL, text))
        return true
    }

    override suspend fun acquireWakeLock(timeoutMs: Long): Boolean {
        val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
            ?: return false
        synchronized(wakeLockMutex) {
            val current = wakeLock ?: powerManager
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKELOCK_TAG)
                .apply { setReferenceCounted(false) }
                .also { wakeLock = it }
            if (current.isHeld) {
                current.release()
            }
            // 强制带超时上限申请，避免任务异常中断后长期持有唤醒锁
            current.acquire(timeoutMs.coerceAtLeast(1L))
        }
        return true
    }

    override suspend fun releaseWakeLock(): Boolean {
        synchronized(wakeLockMutex) {
            val current = wakeLock ?: return true
            if (current.isHeld) {
                current.release()
            }
        }
        return true
    }

    private suspend fun dispatchSingleStroke(
        service: AccessibilityService,
        stroke: GestureDescription.StrokeDescription
    ): Boolean = suspendCancellableCoroutine { cont ->
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val dispatched = service.dispatchGesture(
            gesture,
            object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    if (cont.isActive) cont.resume(true)
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    if (cont.isActive) cont.resume(false)
                }
            },
            null
        )
        if (!dispatched && cont.isActive) {
            cont.resume(false)
        }
    }

    private fun performImeEnterIfSupported(node: AccessibilityNodeInfo): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        } else {
            false
        }
    }

    private fun resolveEditableTarget(
        root: AccessibilityNodeInfo,
        bounds: RectBounds?
    ): AccessibilityNodeInfo? {
        if (bounds != null) {
            findNodeByBounds(root, bounds, requireClickable = false)?.let { return it }
        }
        return root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
    }

    private fun findNodeByBounds(
        node: AccessibilityNodeInfo,
        target: RectBounds,
        requireClickable: Boolean
    ): AccessibilityNodeInfo? {
        val rect = Rect()
        node.getBoundsInScreen(rect)
        if (rect.left == target.left &&
            rect.top == target.top &&
            rect.right == target.right &&
            rect.bottom == target.bottom &&
            (!requireClickable || node.isClickable)
        ) {
            return node
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val match = findNodeByBounds(child, target, requireClickable)
            if (match != null) return match
        }
        return null
    }

    companion object {
        private const val TAP_STROKE_DURATION_MS = 50L
        private const val KEYCODE_DPAD_CENTER = 23
        private const val KEYCODE_ENTER = 66
        private const val CLIPBOARD_LABEL = "phone_use_control"
        private const val WAKELOCK_TAG = "phoneuse:control_wakelock"
    }
}
