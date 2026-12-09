package com.phoneuse.agent.device

import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import com.phoneuse.agent.engine.control.PhoneUseImeService
import com.phoneuse.agent.engine.control.ShizukuAvailability
import com.phoneuse.agent.engine.control.ShizukuBridge
import com.phoneuse.agent.service.InProcessAccessibilityBridge
import com.phoneuse.agent.service.PhoneUseAccessibilityService

enum class PermissionItemId {
    ACCESSIBILITY_SERVICE,
    FLOATING_OVERLAY,
    HELPER_IME,
    SHIZUKU,
    BATTERY_OPTIMIZATION
}

enum class PermissionStatus {
    GRANTED,
    DENIED,
    NOT_INSTALLED,
    NEEDS_ACTION
}

data class PermissionCheckItem(
    val id: PermissionItemId,
    val title: String,
    val description: String,
    val status: PermissionStatus,
    val isRequiredCore: Boolean,
    val canAutoRestoreWithShizuku: Boolean = false
)

data class DevicePermissionReport(
    val romBrand: RomBrand,
    val items: List<PermissionCheckItem>,
    val allCoreReady: Boolean,
    val canAutoRestoreAccessibility: Boolean
)

data class PermissionCheckResult(
    val romBrand: RomBrand,
    val accessibilityEnabled: Boolean,
    val overlayGranted: Boolean,
    val imeEnabled: Boolean,
    val shizukuAvailability: ShizukuAvailability,
    val ignoringBatteryOptimizations: Boolean
)

/**
 * 荣耀 MagicOS / 红米 HyperOS 权限与保活体检器。
 */
class DevicePermissionInspector(
    private val context: Context,
    private val shizukuBridge: ShizukuBridge
) {
    fun inspect(): DevicePermissionReport {
        val raw = PermissionCheckResult(
            romBrand = RomSettingsNavigator.detectRomBrand(Build.MANUFACTURER, Build.BRAND),
            accessibilityEnabled = isAccessibilityEnabled(),
            overlayGranted = Settings.canDrawOverlays(context),
            imeEnabled = isHelperImeEnabled(),
            shizukuAvailability = shizukuBridge.availability(),
            ignoringBatteryOptimizations = isIgnoringBatteryOptimizations()
        )
        return buildPermissionReport(raw)
    }

    private fun isAccessibilityEnabled(): Boolean {
        if (InProcessAccessibilityBridge.isConnected()) return true
        val expected = "${context.packageName}/${PhoneUseAccessibilityService::class.java.name}"
        val shortExpected = "${context.packageName}/.service.${PhoneUseAccessibilityService::class.java.simpleName}"
        val enabledServices = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ).orEmpty()
        return enabledServices.split(':').any { it == expected || it == shortExpected }
    }

    private fun isHelperImeEnabled(): Boolean {
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        val expectedCls = PhoneUseImeService::class.java.name
        if (imm != null) {
            val matched = imm.enabledInputMethodList.any {
                it.packageName == context.packageName && it.serviceName == expectedCls
            }
            if (matched) return true
        }
        val enabledImes = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_INPUT_METHODS
        ).orEmpty()
        return enabledImes.contains(context.packageName)
    }

    private fun isIgnoringBatteryOptimizations(): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    companion object {
        fun buildPermissionReport(result: PermissionCheckResult): DevicePermissionReport =
            buildPermissionReport(
                romBrand = result.romBrand,
                accessibilityEnabled = result.accessibilityEnabled,
                overlayGranted = result.overlayGranted,
                imeEnabled = result.imeEnabled,
                shizukuAvailability = result.shizukuAvailability,
                ignoringBatteryOptimizations = result.ignoringBatteryOptimizations
            )

        fun buildPermissionReport(
            romBrand: RomBrand,
            accessibilityEnabled: Boolean,
            overlayGranted: Boolean,
            imeEnabled: Boolean,
            shizukuAvailability: ShizukuAvailability,
            ignoringBatteryOptimizations: Boolean
        ): DevicePermissionReport {
            val canAutoRestore = !accessibilityEnabled && shizukuAvailability == ShizukuAvailability.READY
            val items = listOf(
                PermissionCheckItem(
                    id = PermissionItemId.ACCESSIBILITY_SERVICE,
                    title = "无障碍服务",
                    description = "主操控通道与屏幕结构感知",
                    status = if (accessibilityEnabled) PermissionStatus.GRANTED else PermissionStatus.DENIED,
                    isRequiredCore = true,
                    canAutoRestoreWithShizuku = canAutoRestore
                ),
                PermissionCheckItem(
                    id = PermissionItemId.FLOATING_OVERLAY,
                    title = "悬浮窗权限",
                    description = "跨 App 监控胶囊与一键急停",
                    status = if (overlayGranted) PermissionStatus.GRANTED else PermissionStatus.DENIED,
                    isRequiredCore = true
                ),
                PermissionCheckItem(
                    id = PermissionItemId.HELPER_IME,
                    title = "辅助中文输入法",
                    description = "节点设值受限时的中文输入兜底",
                    status = if (imeEnabled) PermissionStatus.GRANTED else PermissionStatus.DENIED,
                    isRequiredCore = true
                ),
                PermissionCheckItem(
                    id = PermissionItemId.SHIZUKU,
                    title = "Shizuku 增强通道",
                    description = "可选高稳定点击与无障碍自恢复",
                    status = when (shizukuAvailability) {
                        ShizukuAvailability.READY -> PermissionStatus.GRANTED
                        ShizukuAvailability.NOT_INSTALLED -> PermissionStatus.NOT_INSTALLED
                        ShizukuAvailability.NOT_RUNNING,
                        ShizukuAvailability.PERMISSION_DENIED -> PermissionStatus.NEEDS_ACTION
                    },
                    isRequiredCore = false
                ),
                PermissionCheckItem(
                    id = PermissionItemId.BATTERY_OPTIMIZATION,
                    title = "电池优化白名单",
                    description = "防止 MagicOS / HyperOS 后台冻结",
                    status = if (ignoringBatteryOptimizations) PermissionStatus.GRANTED else PermissionStatus.NEEDS_ACTION,
                    isRequiredCore = false
                )
            )
            return DevicePermissionReport(
                romBrand = romBrand,
                items = items,
                allCoreReady = accessibilityEnabled && overlayGranted && imeEnabled,
                canAutoRestoreAccessibility = canAutoRestore
            )
        }
    }
}
