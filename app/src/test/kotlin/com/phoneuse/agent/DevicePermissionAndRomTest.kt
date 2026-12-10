package com.phoneuse.agent

import android.provider.Settings
import com.phoneuse.agent.device.DevicePermissionInspector
import com.phoneuse.agent.device.PermissionItemId
import com.phoneuse.agent.device.PermissionStatus
import com.phoneuse.agent.device.RomBrand
import com.phoneuse.agent.device.RomSettingsNavigator
import com.phoneuse.agent.device.RomSettingsTarget
import com.phoneuse.agent.engine.control.ShizukuAvailability
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DevicePermissionAndRomTest {

    @Test
    fun `detects honor magicos and redmi hyperos brands accurately`() {
        assertEquals(RomBrand.HONOR_MAGIC_OS, RomSettingsNavigator.detectRomBrand("HONOR", "HONOR"))
        assertEquals(RomBrand.XIAOMI_REDMI_HYPER_OS, RomSettingsNavigator.detectRomBrand("Xiaomi", "Redmi"))
        assertEquals(RomBrand.XIAOMI_REDMI_HYPER_OS, RomSettingsNavigator.detectRomBrand("Xiaomi", "POCO"))
        assertEquals(RomBrand.GENERIC_ANDROID, RomSettingsNavigator.detectRomBrand("Google", "Pixel"))
    }

    @Test
    fun `generates rom specific autostart intents with app details fallback`() {
        val honorSpecs = RomSettingsNavigator.buildNavigationSpecs(
            target = RomSettingsTarget.AUTO_START_AND_BACKGROUND,
            romBrand = RomBrand.HONOR_MAGIC_OS,
            packageName = "com.phoneuse.agent"
        )
        assertTrue(honorSpecs.any { it.componentPackage?.contains("hihonor") == true })
        assertEquals(RomSettingsNavigator.ACTION_APP_DETAILS, honorSpecs.last().action)

        val redmiSpecs = RomSettingsNavigator.buildNavigationSpecs(
            target = RomSettingsTarget.AUTO_START_AND_BACKGROUND,
            romBrand = RomBrand.XIAOMI_REDMI_HYPER_OS,
            packageName = "com.phoneuse.agent"
        )
        assertTrue(redmiSpecs.any { it.componentPackage == "com.miui.securitycenter" })
        assertEquals(RomSettingsNavigator.ACTION_APP_DETAILS, redmiSpecs.last().action)
    }

    @Test
    fun `permission report highlights shizuku auto restore when accessibility dropped`() {
        val report = DevicePermissionInspector.buildPermissionReport(
            romBrand = RomBrand.XIAOMI_REDMI_HYPER_OS,
            accessibilityEnabled = false,
            overlayGranted = true,
            imeEnabled = true,
            shizukuAvailability = ShizukuAvailability.READY,
            ignoringBatteryOptimizations = false
        )

        assertFalse(report.allCoreReady)
        assertTrue(report.canAutoRestoreAccessibility)
        val a11yItem = report.items.first { it.id == PermissionItemId.ACCESSIBILITY_SERVICE }
        assertEquals(PermissionStatus.DENIED, a11yItem.status)
        assertTrue(a11yItem.canAutoRestoreWithShizuku)

        val readyReport = DevicePermissionInspector.buildPermissionReport(
            romBrand = RomBrand.HONOR_MAGIC_OS,
            accessibilityEnabled = true,
            overlayGranted = true,
            imeEnabled = true,
            shizukuAvailability = ShizukuAvailability.NOT_INSTALLED,
            ignoringBatteryOptimizations = true
        )
        assertTrue(readyReport.allCoreReady)
        assertFalse(readyReport.canAutoRestoreAccessibility)
    }

    @Test
    fun `accessibility intent specs use standard action without no_history and respect activity context`() {
        val activitySpecs = RomSettingsNavigator.buildAccessibilityIntentSpecs(isActivityContext = true)
        assertEquals(2, activitySpecs.size)
        assertEquals(Settings.ACTION_ACCESSIBILITY_SETTINGS, activitySpecs[0].action)
        assertEquals(Settings.ACTION_SETTINGS, activitySpecs[1].action)
        assertTrue(activitySpecs.all { !it.addNewTaskFlag })
        assertTrue(activitySpecs.all { !it.addNoHistoryFlag })
        assertTrue(activitySpecs.all { it.componentPackage == null && it.componentClass == null })

        val appSpecs = RomSettingsNavigator.buildAccessibilityIntentSpecs(isActivityContext = false)
        assertEquals(Settings.ACTION_ACCESSIBILITY_SETTINGS, appSpecs[0].action)
        assertEquals(Settings.ACTION_SETTINGS, appSpecs[1].action)
        assertTrue(appSpecs.all { it.addNewTaskFlag })
        assertTrue(appSpecs.all { !it.addNoHistoryFlag })
    }
}
