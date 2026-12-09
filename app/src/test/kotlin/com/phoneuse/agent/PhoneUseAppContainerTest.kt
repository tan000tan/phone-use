package com.phoneuse.agent

import com.phoneuse.agent.contract.ActionIntent
import com.phoneuse.agent.contract.ActionResult
import com.phoneuse.agent.contract.ContractErrorCode
import com.phoneuse.agent.contract.ControlChannel
import com.phoneuse.agent.contract.ModelProfile
import com.phoneuse.agent.contract.ModelRole
import com.phoneuse.agent.contract.ProviderConfig
import com.phoneuse.agent.contract.RectBounds
import com.phoneuse.agent.contract.SafetyDecision
import com.phoneuse.agent.contract.SafetyMode
import com.phoneuse.agent.contract.SafetyPermitToken
import com.phoneuse.agent.contract.ScreenSnapshot
import com.phoneuse.agent.contract.TaskStatus
import com.phoneuse.agent.contract.UiNodeCompact
import com.phoneuse.agent.di.PhoneUseAppContainer
import com.phoneuse.agent.engine.agent.AgentLlmMessage
import com.phoneuse.agent.engine.agent.AgentLlmRequest
import com.phoneuse.agent.engine.agent.AgentMessageRole
import com.phoneuse.agent.engine.control.AccessibilityBackend
import com.phoneuse.agent.engine.control.AccessibilityGlobalAction
import com.phoneuse.agent.engine.control.ControlSnapshotContext
import com.phoneuse.agent.engine.control.ImeInputTarget
import com.phoneuse.agent.engine.control.ScreenGeometry
import com.phoneuse.agent.engine.control.ShizukuAvailability
import com.phoneuse.agent.engine.control.ShizukuBridge
import com.phoneuse.agent.engine.control.ShizukuCommandResult
import com.phoneuse.agent.engine.llm.InMemoryKeysetStorageBackend
import com.phoneuse.agent.engine.llm.OpenAiCompatibleClient
import com.phoneuse.agent.engine.llm.TinkCredentialVault
import com.phoneuse.agent.engine.perception.AccessibilityTreeSource
import com.phoneuse.agent.engine.perception.CapturedFrame
import com.phoneuse.agent.engine.perception.RawAccessibilityNode
import com.phoneuse.agent.engine.perception.RawWindowSnapshot
import com.phoneuse.agent.engine.perception.ScreenCaptureSource
import com.phoneuse.agent.engine.perception.SomDrawPlan
import com.phoneuse.agent.engine.perception.SomRenderer
import com.phoneuse.agent.overlay.OverlayDisplayMode
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class PhoneUseAppContainerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `permit token issued by safety gatekeeper is consumed once by control engine and rejects replay`() = runTest {
        val container = createTestContainer()
        val snapshot = container.perceptionEngine.captureSnapshot(includeSoMAnnotation = false)
        container.snapshotContextOverride = ControlSnapshotContext(snapshot, ScreenGeometry(1080, 2400))

        val tapIntent = ActionIntent.Tap(nodeIndex = 0, reason = "查看详情")
        val decision = container.safetyGatekeeper.evaluate(tapIntent, snapshot, stepCount = 0)
        assertTrue(decision is SafetyDecision.Allow)
        val token = (decision as SafetyDecision.Allow).token

        val firstExec = container.deviceControlEngine.execute(tapIntent, token)
        assertTrue(firstExec.success)
        assertEquals(ControlChannel.ACCESSIBILITY, firstExec.channelUsed)

        val replayExec = container.deviceControlEngine.execute(tapIntent, token)
        assertFalse(replayExec.success)
        assertEquals(ContractErrorCode.INVALID_PERMIT_TOKEN.code, replayExec.errorCode)
    }

    @Test
    fun `tool permit guard rejects replay and emergency stop`() = runTest {
        val container = createTestContainer()
        val snapshot = container.perceptionEngine.captureSnapshot(includeSoMAnnotation = false)
        val token = container.safetyGatekeeper.permitTokenManager.issueToken(
            intent = ActionIntent.InvokeTool("noop", "{}", "test"),
            expectedScreenHash = snapshot.screenHash
        )

        val first = container.toolPermitGuard.verifyAndConsume(token, snapshot.screenHash)
        assertTrue(first is com.phoneuse.agent.engine.agent.PermitCheckResult.Valid)

        val second = container.toolPermitGuard.verifyAndConsume(token, snapshot.screenHash)
        assertTrue(second is com.phoneuse.agent.engine.agent.PermitCheckResult.Invalid)

        val token2 = SafetyPermitToken("tok-2", System.currentTimeMillis(), snapshot.screenHash)
        container.safetyGatekeeper.triggerEmergencyStop("test_stop")
        val blocked = container.toolPermitGuard.verifyAndConsume(token2, snapshot.screenHash)
        assertTrue(blocked is com.phoneuse.agent.engine.agent.PermitCheckResult.Invalid)
        assertEquals(
            ContractErrorCode.EMERGENCY_STOPPED.code,
            (blocked as com.phoneuse.agent.engine.agent.PermitCheckResult.Invalid).errorCode
        )
    }

    @Test
    fun `agent llm port bridges to loopback openai server and tool registry fails safely`() = runTest {
        val server = LoopbackHttpStub(
            """{"id":"chatcmpl-1","model":"deepseek-chat","choices":[{"index":0,"message":{"role":"assistant","content":"{\"action\":\"FINISH\",\"summary\":\"ok\"}"},"finish_reason":"stop"}]}"""
        )
        server.start()
        try {
            val container = createTestContainer()
            val provider = ProviderConfig(
                id = "p1",
                name = "Loopback",
                baseUrl = server.baseUrl,
                apiKeyAlias = "alias_p1"
            )
            val model = ModelProfile(
                id = "m1",
                providerId = "p1",
                modelId = "deepseek-chat",
                role = ModelRole.PLANNER
            )
            container.providerConfigRepository.saveProvider(provider, "sk-test-loopback-123456")
            container.providerConfigRepository.saveModelProfile(model)

            val reply = container.agentLlmPort.complete(
                AgentLlmRequest(
                    role = ModelRole.PLANNER,
                    messages = listOf(AgentLlmMessage(AgentMessageRole.USER, "完成打卡"))
                )
            )
            assertTrue(reply.contains("FINISH"))
            assertEquals(1, server.requestCount.get())

            assertTrue(container.toolRegistry.listTools().isEmpty())
            val toolRes = container.toolRegistry.invoke(
                "missing_tool",
                "{}",
                SafetyPermitToken("t-1", 100L, "hash")
            )
            assertFalse(toolRes.success)
            assertEquals(ContractErrorCode.EXECUTION_FAILED.code, toolRes.errorCode)
        } finally {
            server.close()
        }
    }

    @Test
    fun `emergency stop updates overlay state and clears control lock`() = runTest {
        val container = createTestContainer()
        assertTrue(container.safetyGatekeeper.controlLock.tryAcquire("task-1"))
        container.overlayStateStore.onTaskStateChanged(
            com.phoneuse.agent.contract.TaskRunState("task-1", "test", TaskStatus.RUNNING, 1),
            maxSteps = 40
        )
        assertEquals(OverlayDisplayMode.RUNNING_CAPSULE, container.overlayStateStore.state.value.mode)

        container.taskSessionController.emergencyStop("unit_test")
        assertTrue(container.safetyGatekeeper.isEmergencyStopped())
        assertEquals(null, container.safetyGatekeeper.controlLock.currentHolder())
        assertEquals(TaskStatus.STOPPED_BY_EMERGENCY, container.taskSessionController.state.value.status)
    }

    private fun createTestContainer(): PhoneUseAppContainer {
        val vault = TinkCredentialVault(InMemoryKeysetStorageBackend())
        val llmClient = OpenAiCompatibleClient(vault)
        return PhoneUseAppContainer.createForTesting(
            storageDir = tempFolder.newFolder("app_store"),
            credentialVault = vault,
            llmClient = llmClient,
            treeSource = object : AccessibilityTreeSource {
                override suspend fun captureTree(): RawWindowSnapshot = RawWindowSnapshot(
                    packageName = "com.example.demo",
                    activityName = "MainActivity",
                    isSecureFlag = false,
                    screenWidth = 1080,
                    screenHeight = 2400,
                    rootNode = RawAccessibilityNode(
                        text = "详情",
                        className = "android.widget.Button",
                        bounds = RectBounds(100, 200, 300, 300),
                        clickable = true
                    )
                )
            },
            captureSource = object : ScreenCaptureSource {
                override suspend fun capture(): CapturedFrame = CapturedFrame(1080, 2400)
            },
            somRenderer = object : SomRenderer {
                override suspend fun render(frame: CapturedFrame, plan: SomDrawPlan): String? = null
            },
            accessibilityBackend = FakeAccessibilityBackend(),
            imeTarget = object : ImeInputTarget {
                override fun isImeActive(): Boolean = false
                override fun commitText(text: String, clearBeforeInput: Boolean, submitAfterInput: Boolean): Boolean = false
            },
            shizukuBridge = object : ShizukuBridge {
                override fun availability(): ShizukuAvailability = ShizukuAvailability.NOT_INSTALLED
                override suspend fun executeShell(command: List<String>): ShizukuCommandResult =
                    ShizukuCommandResult(-1, stderr = "not installed")
            }
        )
    }

    private class FakeAccessibilityBackend : AccessibilityBackend {
        override fun isReady(): Boolean = true
        override suspend fun clickNode(nodeIndex: Int, bounds: RectBounds): Boolean = true
        override suspend fun dispatchTap(xPx: Float, yPx: Float): Boolean = true
        override suspend fun dispatchLongPress(xPx: Float, yPx: Float, durationMs: Long): Boolean = true
        override suspend fun dispatchSwipe(startXPx: Float, startYPx: Float, endXPx: Float, endYPx: Float, durationMs: Long): Boolean = true
        override suspend fun setNodeText(nodeIndex: Int?, bounds: RectBounds?, text: String, clearBeforeInput: Boolean, submitAfterInput: Boolean): Boolean = true
        override suspend fun performPasteOnNode(nodeIndex: Int?, bounds: RectBounds?, clearBeforeInput: Boolean, submitAfterInput: Boolean): Boolean = true
        override suspend fun performGlobalAction(action: AccessibilityGlobalAction): Boolean = true
        override suspend fun pressKeyCode(keyCode: Int): Boolean = true
        override suspend fun launchApp(packageName: String): Boolean = true
        override suspend fun readClipboard(): String? = null
        override suspend fun writeClipboard(text: String): Boolean = true
        override suspend fun acquireWakeLock(timeoutMs: Long): Boolean = true
        override suspend fun releaseWakeLock(): Boolean = true
    }

    private class LoopbackHttpStub(private val jsonBody: String) : AutoCloseable {
        private val socket = ServerSocket(0)
        val requestCount = AtomicInteger(0)
        @Volatile private var running = true
        private var worker: Thread? = null

        val baseUrl: String get() = "http://127.0.0.1:${socket.localPort}/v1"

        fun start() {
            worker = thread(isDaemon = true) {
                while (running && !socket.isClosed) {
                    val client = runCatching { socket.accept() }.getOrNull() ?: break
                    client.use { conn ->
                        requestCount.incrementAndGet()
                        val input = conn.getInputStream()
                        val headerBuf = ByteArrayOutputStream()
                        var prev4 = 0
                        while (true) {
                            val b = input.read()
                            if (b == -1) break
                            headerBuf.write(b)
                            prev4 = (prev4 shl 8) or (b and 0xFF)
                            if (prev4 == 0x0D0A0D0A) break
                        }
                        val headerText = headerBuf.toString(StandardCharsets.US_ASCII.name())
                        val contentLength = headerText
                            .lineSequence()
                            .firstOrNull { it.startsWith("Content-Length:", ignoreCase = true) }
                            ?.substringAfter(":")
                            ?.trim()
                            ?.toIntOrNull() ?: 0
                        if (contentLength > 0) {
                            val bodyBuf = ByteArray(contentLength)
                            var readTotal = 0
                            while (readTotal < contentLength) {
                                val r = input.read(bodyBuf, readTotal, contentLength - readTotal)
                                if (r <= 0) break
                                readTotal += r
                            }
                        }
                        val bodyBytes = jsonBody.toByteArray(StandardCharsets.UTF_8)
                        val header = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${bodyBytes.size}\r\nConnection: close\r\n\r\n"
                        conn.getOutputStream().write(header.toByteArray(StandardCharsets.US_ASCII))
                        conn.getOutputStream().write(bodyBytes)
                        conn.getOutputStream().flush()
                    }
                }
            }
        }

        override fun close() {
            running = false
            runCatching { socket.close() }
        }
    }
}
