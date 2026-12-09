package com.phoneuse.agent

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
}
