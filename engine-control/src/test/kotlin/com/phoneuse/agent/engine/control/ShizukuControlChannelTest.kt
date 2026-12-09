package com.phoneuse.agent.engine.control

import com.phoneuse.agent.contract.ContractErrorCode
import com.phoneuse.agent.contract.ControlChannel
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShizukuControlChannelTest {

    @Test
    fun unavailableOrUnauthorizedShizukuDegradesGracefullyWithoutThrowing() = runTest {
        for (state in listOf(
            ShizukuAvailability.NOT_INSTALLED,
            ShizukuAvailability.NOT_RUNNING,
            ShizukuAvailability.PERMISSION_DENIED
        )) {
            val bridge = FakeShizukuBridge(currentAvailability = state)
            val channel = ShizukuControlChannel(bridge)
            assertFalse(channel.isAvailable())

            val outcome = channel.tap(300f, 600f)
            assertFalse(outcome.success)
            assertEquals(ControlChannel.SHIZUKU, outcome.channel)
            assertEquals(ContractErrorCode.CHANNEL_UNAVAILABLE, outcome.errorCode)
            assertTrue(bridge.executedCommands.isEmpty())
        }
    }

    @Test
    fun authorizedShizukuExecutesShellActionsAndAccessibilityRecovery() = runTest {
        val bridge = FakeShizukuBridge(
            currentAvailability = ShizukuAvailability.READY,
            handler = { cmd ->
                if (cmd == listOf("settings", "get", "secure", "enabled_accessibility_services")) {
                    ShizukuCommandResult(exitCode = 0, stdout = "com.other/.Service\n")
                } else {
                    ShizukuCommandResult(exitCode = 0)
                }
            }
        )
        val channel = ShizukuControlChannel(bridge)
        assertTrue(channel.isAvailable())

        assertTrue(channel.tap(123.4f, 456.6f).success)
        assertTrue(channel.swipe(100f, 1500f, 100f, 400f, 350L).success)
        assertTrue(channel.keyEvent(66).success)
        assertTrue(channel.launchApp("com.example.demo").success)
        assertTrue(channel.restoreAccessibilityService("com.phoneuse.agent/.MainAccessibilityService").success)

        assertEquals(listOf("input", "tap", "123", "457"), bridge.executedCommands[0])
        assertEquals(listOf("input", "swipe", "100", "1500", "100", "400", "350"), bridge.executedCommands[1])
        assertEquals(listOf("input", "keyevent", "66"), bridge.executedCommands[2])
        assertEquals(
            listOf("am", "start", "-a", "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER", "-p", "com.example.demo"),
            bridge.executedCommands[3]
        )
        assertEquals(
            listOf(
                "settings", "put", "secure", "enabled_accessibility_services",
                "com.other/.Service:com.phoneuse.agent/.MainAccessibilityService"
            ),
            bridge.executedCommands[5]
        )
        assertEquals(listOf("settings", "put", "secure", "accessibility_enabled", "1"), bridge.executedCommands[6])
    }
}
