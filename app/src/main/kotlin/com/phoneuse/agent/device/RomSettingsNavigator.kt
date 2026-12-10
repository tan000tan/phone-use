package com.phoneuse.agent.device

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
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
    val extras: Map<String, String> = emptyMap(),
    val addNewTaskFlag: Boolean = true,
    val addNoHistoryFlag: Boolean = false
)

/**
 * 荣耀 MagicOS / 红米 HyperOS 系统权限与自启动页面路由器。
 * - 无障碍设置优先直拉系统标准 `Settings.ACTION_ACCESSIBILITY_SETTINGS`，绝不先试非标准私密 Intent；
 * - Activity Context 下不添加 `FLAG_ACTIVITY_NEW_TASK` / `FLAG_ACTIVITY_NO_HISTORY`，绝不触发 `finish()`；
 * - 捕获 `ActivityNotFoundException` / `SecurityException` 并降级至 `Settings.ACTION_SETTINGS` + Toast 提示。
 */
class RomSettingsNavigator(
    private val context: Context
) {
    fun launchSettings(
        target: RomSettingsTarget,
        romBrand: RomBrand,
        callerContext: Context = context
    ): Boolean {
        if (target == RomSettingsTarget.ACCESSIBILITY_SETTINGS) {
            return openAccessibilitySettings(callerContext)
        }
        val useNewTask = callerContext !is Activity
        val specs = buildNavigationSpecs(
            target = target,
            romBrand = romBrand,
            packageName = callerContext.packageName,
            isActivityContext = !useNewTask
        )
        val pm = callerContext.packageManager
        for (spec in specs) {
            val intent = toAndroidIntent(spec)
            val resolved = runCatching { pm.resolveActivity(intent, 0) != null }.getOrDefault(false)
            if (resolved) {
                val started = try {
                    callerContext.startActivity(intent)
                    true
                } catch (_: ActivityNotFoundException) {
                    false
                } catch (_: SecurityException) {
                    false
                } catch (_: Throwable) {
                    false
                }
                if (started) return true
            }
        }
        val fallbackSpecs = specs.filter { it.componentPackage == null }
        for (spec in fallbackSpecs) {
            val started = try {
                callerContext.startActivity(toAndroidIntent(spec))
                true
            } catch (_: Throwable) {
                false
            }
            if (started) return true
        }
        showSafeToast(callerContext, "无法打开对应系统设置页，请手动前往系统设置开启")
        return false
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

        /**
         * 纯标准无障碍跳转规格构造（供运行期与离线单测共同复用）：
         * 1. 主 Intent 固定为 `Settings.ACTION_ACCESSIBILITY_SETTINGS`；
         * 2. 降级 Intent 固定为 `Settings.ACTION_SETTINGS`；
         * 3. 仅非 Activity Context 添加 `FLAG_ACTIVITY_NEW_TASK`，绝不添加 `FLAG_ACTIVITY_NO_HISTORY`。
         */
        fun buildAccessibilityIntentSpecs(isActivityContext: Boolean): List<IntentCandidateSpec> {
            val needsNewTask = !isActivityContext
            return listOf(
                IntentCandidateSpec(
                    action = Settings.ACTION_ACCESSIBILITY_SETTINGS,
                    addNewTaskFlag = needsNewTask,
                    addNoHistoryFlag = false
                ),
                IntentCandidateSpec(
                    action = Settings.ACTION_SETTINGS,
                    addNewTaskFlag = needsNewTask,
                    addNoHistoryFlag = false
                )
            )
        }

        /**
         * 直接、安全拉起系统无障碍设置页（严禁私密 ROM Component、严禁 `finish()`、严禁 `FLAG_ACTIVITY_NO_HISTORY`）。
         */
        fun openAccessibilitySettings(context: Context): Boolean {
            val isActivity = context is Activity
            val specs = buildAccessibilityIntentSpecs(isActivityContext = isActivity)
            val primaryIntent = toAndroidIntent(specs[0])
            try {
                context.startActivity(primaryIntent)
                return true
            } catch (_: ActivityNotFoundException) {
            } catch (_: SecurityException) {
            } catch (_: Throwable) {
            }

            val fallbackIntent = toAndroidIntent(specs[1])
            return try {
                context.startActivity(fallbackIntent)
                showSafeToast(context, "未找到无障碍直达页，已打开系统设置，请搜索「无障碍」开启 Phone Use")
                true
            } catch (_: ActivityNotFoundException) {
                showSafeToast(context, "当前系统不支持自动跳转，请手动进入系统设置 -> 无障碍开启")
                false
            } catch (_: SecurityException) {
                showSafeToast(context, "跳转系统设置权限受限，请手动进入系统设置 -> 无障碍开启")
                false
            } catch (_: Throwable) {
                showSafeToast(context, "打开系统设置失败，请手动前往设置 -> 无障碍开启")
                false
            }
        }

        fun buildNavigationSpecs(
            target: RomSettingsTarget,
            romBrand: RomBrand,
            packageName: String,
            isActivityContext: Boolean = false
        ): List<IntentCandidateSpec> {
            val needsNewTask = !isActivityContext
            val appDetailsFallback = IntentCandidateSpec(
                action = ACTION_APP_DETAILS,
                dataPackageUri = packageName,
                addNewTaskFlag = needsNewTask
            )
            return when (target) {
                RomSettingsTarget.ACCESSIBILITY_SETTINGS -> buildAccessibilityIntentSpecs(isActivityContext)

                RomSettingsTarget.OVERLAY_PERMISSION -> listOf(
                    IntentCandidateSpec(
                        action = Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        dataPackageUri = packageName,
                        addNewTaskFlag = needsNewTask
                    ),
                    appDetailsFallback
                )

                RomSettingsTarget.IME_SETTINGS -> listOf(
                    IntentCandidateSpec(
                        action = Settings.ACTION_INPUT_METHOD_SETTINGS,
                        addNewTaskFlag = needsNewTask
                    ),
                    appDetailsFallback
                )

                RomSettingsTarget.BATTERY_OPTIMIZATION -> listOf(
                    IntentCandidateSpec(
                        action = Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        dataPackageUri = packageName,
                        addNewTaskFlag = needsNewTask
                    ),
                    IntentCandidateSpec(
                        action = Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS,
                        addNewTaskFlag = needsNewTask
                    ),
                    appDetailsFallback
                )

                RomSettingsTarget.AUTO_START_AND_BACKGROUND -> when (romBrand) {
                    RomBrand.HONOR_MAGIC_OS -> listOf(
                        IntentCandidateSpec(
                            componentPackage = "com.hihonor.systemmanager",
                            componentClass = "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
                            addNewTaskFlag = needsNewTask
                        ),
                        IntentCandidateSpec(
                            componentPackage = "com.huawei.systemmanager",
                            componentClass = "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
                            addNewTaskFlag = needsNewTask
                        ),
                        IntentCandidateSpec(
                            componentPackage = "com.huawei.systemmanager",
                            componentClass = "com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity",
                            addNewTaskFlag = needsNewTask
                        ),
                        appDetailsFallback
                    )

                    RomBrand.XIAOMI_REDMI_HYPER_OS -> listOf(
                        IntentCandidateSpec(
                            componentPackage = "com.miui.securitycenter",
                            componentClass = "com.miui.permcenter.autostart.AutoStartManagementActivity",
                            addNewTaskFlag = needsNewTask
                        ),
                        IntentCandidateSpec(
                            componentPackage = "com.miui.securitycenter",
                            componentClass = "com.miui.permcenter.permissions.PermissionsEditorActivity",
                            extras = mapOf("extra_pkgname" to packageName),
                            addNewTaskFlag = needsNewTask
                        ),
                        appDetailsFallback
                    )

                    RomBrand.GENERIC_ANDROID -> listOf(appDetailsFallback)
                }

                RomSettingsTarget.APP_DETAILS -> listOf(appDetailsFallback)
            }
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
            if (spec.addNewTaskFlag) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            return intent
        }

        private fun showSafeToast(context: Context, message: String) {
            runCatching {
                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            }
        }
    }
}
