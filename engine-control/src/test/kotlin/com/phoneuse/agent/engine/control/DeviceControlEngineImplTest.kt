package com.phoneuse.agent.engine.control

import com.phoneuse.agent.contract.ActionIntent
import com.phoneuse.agent.contract.ContractErrorCode
import com.phoneuse.agent.contract.ControlChannel
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceControlEngineImplTest {

    @Test
    fun accessibilityFailureFallsBackToShizukuWhenAuthorized() = runTest {
        var nowMs = 5_000L
        val verifier = StatefulTestPermitVerifier(clock = { nowMs })
        val backend = FakeAccessibilityBackend(
            ready = false,
            tapResult = false,
            pressKeyCodeResult = false,
            launchAppResult = false
        )
        val shizukuBridge = FakeShizukuBridge(currentAvailability = ShizukuAvailability.READY)

        val engine = DeviceControlEngineImpl(
            permitTokenVerifier = verifier,
            snapshotProvider = { sampleSnapshotContext() },
            router = ControlChannelRouter(
                accessibilityChannel = AccessibilityControlChannel(backend),
                imeBridgeChannel = ImeBridgeChannel(FakeImeTarget(active = false)),
                shizukuChannel = ShizukuControlChannel(shizukuBridge)
            ),
            clock = {
                nowMs += 12L
                nowMs
            }
        )

        val tap = ActionIntent.Tap(normalizedX = 0.5f, normalizedY = 0.5f, reason = "兜底点击")
        val token = verifier.issue(tap)
        val result = engine.execute(tap, token)

        assertTrue(result.success)
        assertEquals(ControlChannel.SHIZUKU, result.channelUsed)
        assertTrue(result.durationMs >= 0L)
        assertEquals(1, shizukuBridge.executedCommands.size)
        assertEquals(listOf("input", "tap", "540", "1200"), shizukuBridge.executedCommands.first())
    }

    @Test
    fun nonControlIntentsAreRejectedWithInvalidArgumentsWithoutChannelExecution() = runTest {
        val verifier = StatefulTestPermitVerifier()
        val backend = FakeAccessibilityBackend()
        val shizukuBridge = FakeShizukuBridge(currentAvailability = ShizukuAvailability.READY)

        val engine = DeviceControlEngineImpl(
            permitTokenVerifier = verifier,
            snapshotProvider = { sampleSnapshotContext() },
            router = ControlChannelRouter(
                accessibilityChannel = AccessibilityControlChannel(backend),
                imeBridgeChannel = ImeBridgeChannel(FakeImeTarget()),
                shizukuChannel = ShizukuControlChannel(shizukuBridge)
            )
        )

        val nonControlIntents = listOf(
            ActionIntent.InvokeTool(toolName = "read_file", argumentsJson = "{}", reason = "工具调用"),
            ActionIntent.RequestVision(reason = "升级视觉"),
            ActionIntent.AskUserTakeover(prompt = "请接管", reason = "验证码"),
            ActionIntent.Finish(summary = "已完成"),
            ActionIntent.Abort(reason = "终止")
        )

        for (intent in nonControlIntents) {
            val token = verifier.issue(intent)
            val result = engine.execute(intent, token)
            assertFalse(result.success)
            assertEquals(ControlChannel.ACCESSIBILITY, result.channelUsed)
            assertEquals(ContractErrorCode.INVALID_ARGUMENTS.code, result.errorCode)
        }

        assertTrue(backend.calls.isEmpty())
        assertTrue(shizukuBridge.executedCommands.isEmpty())
    }
}
