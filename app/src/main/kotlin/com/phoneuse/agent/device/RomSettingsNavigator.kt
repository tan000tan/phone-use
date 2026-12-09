package com.phoneuse.agent.device

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.core.net.toUri

enum class RomBrand {
    HONOR_MAGIC_OS,
    XIAOMI_REDMI_HYPER_OS,
    GENERIC_ANDROID
}

enum class RomSettingsTarget {
    ACCESSIBILITY_SETTINGS,
    OVERLAY_PERMISSION,
    IME_SETTINGS,
    BATTERY_OPTIMIZATION,
    AUTO_START_AND_BACKGROUND,
    APP_DETAILS
}

/**
 * 平台无关的系统设置页跳转候选规格，支持纯 JVM 离线单测校验。
 */
data class IntentCandidateSpec(
    val action: String? = null,
    val componentPackage: String? = null,
    val componentClass: String? = null,
    val dataPackageUri: String? = null,
    val extras: Map<String, String> = emptyMap()
)

/**
 * 荣耀 MagicOS / 红米 HyperOS 系统权限与自启动页面路由器。
 * 所有候选 Intent 均经过 `resolveActivity` 校验并带应用详情兜底，确保绝不崩溃。
 */
class RomSettingsNavigator(
    private val context: Context
) {
    fun launchSettings(target: RomSettingsTarget, romBrand: RomBrand): Boolean {
        val specs = buildNavigationSpecs(target, romBrand, context.packageName)
        val pm = context.packageManager
        for (spec in specs) {
            val intent = toAndroidIntent(spec)
            val resolved = runCatching { pm.resolveActivity(intent, 0) != null }.getOrDefault(false)
            if (resolved) {
                val started = runCatching {
                    context.startActivity(intent)
                    true
                }.getOrDefault(false)
                if (started) return true
            }
        }
        return false
    }

    private fun toAndroidIntent(spec: IntentCandidateSpec): Intent {
        val intent = Intent()
        spec.action?.let { intent.action = it }
        if (spec.componentPackage != null && spec.componentClass != null) {
            intent.component = ComponentName(spec.componentPackage, spec.componentClass)
        }
        spec.dataPackageUri?.let { pkg ->
            intent.data = "package:$pkg".toUri()
        }
        spec.extras.forEach { (k, v) ->
            intent.putExtra(k, v)
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return intent
    }

    companion object {
        const val ACTION_APP_DETAILS = Settings.ACTION_APPLICATION_DETAILS_SETTINGS

        fun detectRomBrand(manufacturer: String, brand: String): RomBrand {
            val m = manufacturer.trim().uppercase()
            val b = brand.trim().uppercase()
            return when {
                m.contains("HONOR") || b.contains("HONOR") -> RomBrand.HONOR_MAGIC_OS
                m.contains("XIAOMI") || b.contains("XIAOMI") || b.contains("REDMI") || b.contains("POCO") ->
                    RomBrand.XIAOMI_REDMI_HYPER_OS
                else -> RomBrand.GENERIC_ANDROID
            }
        }

        fun buildNavigationSpecs(
            target: RomSettingsTarget,
            romBrand: RomBrand,
            packageName: String
        ): List<IntentCandidateSpec> {
            val appDetailsFallback = IntentCandidateSpec(
                action = ACTION_APP_DETAILS,
                dataPackageUri = packageName
            )
            return when (target) {
                RomSettingsTarget.ACCESSIBILITY_SETTINGS -> listOf(
                    IntentCandidateSpec(action = Settings.ACTION_ACCESSIBILITY_SETTINGS),
                    appDetailsFallback
                )

                RomSettingsTarget.OVERLAY_PERMISSION -> listOf(
                    IntentCandidateSpec(
                        action = Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        dataPackageUri = packageName
                    ),
                    appDetailsFallback
                )

                RomSettingsTarget.IME_SETTINGS -> listOf(
                    IntentCandidateSpec(action = Settings.ACTION_INPUT_METHOD_SETTINGS),
                    appDetailsFallback
                )

                RomSettingsTarget.BATTERY_OPTIMIZATION -> listOf(
                    IntentCandidateSpec(
                        action = Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        dataPackageUri = packageName
                    ),
                    IntentCandidateSpec(action = Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
                    appDetailsFallback
                )

                RomSettingsTarget.AUTO_START_AND_BACKGROUND -> when (romBrand) {
                    RomBrand.HONOR_MAGIC_OS -> listOf(
                        IntentCandidateSpec(
                            componentPackage = "com.hihonor.systemmanager",
                            componentClass = "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity"
                        ),
                        IntentCandidateSpec(
                            componentPackage = "com.huawei.systemmanager",
                            componentClass = "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"
                        ),
                        IntentCandidateSpec(
                            componentPackage = "com.huawei.systemmanager",
                            componentClass = "com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity"
                        ),
                        appDetailsFallback
                    )

                    RomBrand.XIAOMI_REDMI_HYPER_OS -> listOf(
                        IntentCandidateSpec(
                            componentPackage = "com.miui.securitycenter",
                            componentClass = "com.miui.permcenter.autostart.AutoStartManagementActivity"
                        ),
                        IntentCandidateSpec(
                            componentPackage = "com.miui.securitycenter",
                            componentClass = "com.miui.permcenter.permissions.PermissionsEditorActivity",
                            extras = mapOf("extra_pkgname" to packageName)
                        ),
                        appDetailsFallback
                    )

                    RomBrand.GENERIC_ANDROID -> listOf(appDetailsFallback)
                }

                RomSettingsTarget.APP_DETAILS -> listOf(appDetailsFallback)
            }
        }
    }
}
