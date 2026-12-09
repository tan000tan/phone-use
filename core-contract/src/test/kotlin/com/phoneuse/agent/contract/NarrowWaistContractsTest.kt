package com.phoneuse.agent.contract

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine

class NarrowWaistContractsTest {

    private fun <T> runSuspend(block: suspend () -> T): T {
        var result: Result<T>? = null
        block.startCoroutine(
            object : Continuation<T> {
                override val context = EmptyCoroutineContext
                override fun resumeWith(outcome: Result<T>) {
                    result = outcome
                }
            }
        )
        return result!!.getOrThrow()
    }

    @Test
    fun allFourNarrowWaistInterfacesWorkWithDefaultArgsAndSuspendCalls() {
        val perception: ScreenPerceptionEngine = object : ScreenPerceptionEngine {
            override suspend fun captureSnapshot(includeSoMAnnotation: Boolean): ScreenSnapshot {
                return ScreenSnapshot(
                    timestampMs = 100L,
                    packageName = "com.example.demo",
                    screenHash = if (includeSoMAnnotation) "hash-som" else "hash-plain",
                    compressedUiTree = "[0] Button(Confirm)",
                    annotatedScreenshotPath = if (includeSoMAnnotation) "/cache/som.png" else null
                )
            }
        }

        val gatekeeper: SafetyGatekeeper = object : SafetyGatekeeper {
            private var emergencyStopped = false

            override suspend fun evaluate(
                intent: ActionIntent,
                snapshot: ScreenSnapshot,
                stepCount: Int
            ): SafetyDecision {
                if (emergencyStopped) {
                    return SafetyDecision.Deny(ContractErrorCode.EMERGENCY_STOPPED.code)
                }
                return SafetyDecision.Allow(
                    SafetyPermitToken(
                        tokenId = "tok-$stepCount",
                        issuedAtMs = snapshot.timestampMs,
                        expectedScreenHash = snapshot.screenHash
                    )
                )
            }

            override suspend fun verifyPostApproval(
                request: ApprovalRequest,
                currentSnapshot: ScreenSnapshot
            ): SafetyDecision {
                return if (request.capturedScreenHash == currentSnapshot.screenHash) {
                    SafetyDecision.Allow(
                        SafetyPermitToken(
                            tokenId = "tok-approved-${request.requestId}",
                            issuedAtMs = currentSnapshot.timestampMs,
                            expectedScreenHash = currentSnapshot.screenHash
                        )
                    )
                } else {
                    SafetyDecision.Deny(ContractErrorCode.SCREEN_DRIFT.code)
                }
            }

            override fun triggerEmergencyStop(source: String) {
                emergencyStopped = true
            }

            override fun isEmergencyStopped(): Boolean = emergencyStopped

            override fun resetEmergencyStop() {
                emergencyStopped = false
            }
        }

        val controlEngine: DeviceControlEngine = object : DeviceControlEngine {
            override suspend fun execute(intent: ActionIntent, token: SafetyPermitToken): ActionResult {
                return ActionResult(
                    success = true,
                    channelUsed = ControlChannel.ACCESSIBILITY,
                    message = "executed ${intent::class.simpleName} with ${token.tokenId}",
                    durationMs = 12L
                )
            }
        }

        val toolRegistry: ToolRegistry = object : ToolRegistry {
            private val tools = listOf(
                ToolSchema(
                    name = "list_files",
                    description = "List workspace files",
                    inputJsonSchema = "{}",
                    isReadOnly = true,
                    riskLevel = RiskLevel.LOW
                ),
                ToolSchema(
                    name = "delete_file",
                    description = "Delete a file",
                    inputJsonSchema = """{"type":"object"}""",
                    isReadOnly = false,
                    riskLevel = RiskLevel.HIGH
                )
            )

            override fun listTools(readOnlyOnly: Boolean): List<ToolSchema> =
                if (readOnlyOnly) tools.filter { it.isReadOnly } else tools

            override suspend fun invoke(
                toolName: String,
                argumentsJson: String,
                token: SafetyPermitToken
            ): ActionResult {
                return ActionResult(
                    success = true,
                    channelUsed = ControlChannel.TOOL,
                    message = "invoked $toolName (${token.tokenId})",
                    durationMs = 5L
                )
            }
        }

        val plainSnapshot = runSuspend { perception.captureSnapshot() }
        val somSnapshot = runSuspend { perception.captureSnapshot(includeSoMAnnotation = true) }
        assertEquals("hash-plain", plainSnapshot.screenHash)
        assertEquals("/cache/som.png", somSnapshot.annotatedScreenshotPath)

        val tapIntent = ActionIntent.Tap(nodeIndex = 0, reason = "click confirm")
        val decision = runSuspend { gatekeeper.evaluate(tapIntent, plainSnapshot, stepCount = 1) }
        assertTrue(decision is SafetyDecision.Allow)
        val token = (decision as SafetyDecision.Allow).token

        val execResult = runSuspend { controlEngine.execute(tapIntent, token) }
        assertTrue(execResult.success)
        assertEquals(ControlChannel.ACCESSIBILITY, execResult.channelUsed)

        val request = ApprovalRequest(
            requestId = "req-1",
            intent = tapIntent,
            riskReason = "FORM_SUBMIT_OR_CONFIRM",
            capturedScreenHash = plainSnapshot.screenHash,
            previewText = "点击确认"
        )
        val sameScreenDecision = runSuspend { gatekeeper.verifyPostApproval(request, plainSnapshot) }
        val driftedDecision = runSuspend { gatekeeper.verifyPostApproval(request, somSnapshot) }
        assertTrue(sameScreenDecision is SafetyDecision.Allow)
        assertEquals(SafetyDecision.Deny(ContractErrorCode.SCREEN_DRIFT.code), driftedDecision)

        assertFalse(gatekeeper.isEmergencyStopped())
        gatekeeper.triggerEmergencyStop("volume_key")
        assertTrue(gatekeeper.isEmergencyStopped())
        val stoppedDecision = runSuspend { gatekeeper.evaluate(tapIntent, plainSnapshot, stepCount = 2) }
        assertEquals(SafetyDecision.Deny(ContractErrorCode.EMERGENCY_STOPPED.code), stoppedDecision)
        gatekeeper.resetEmergencyStop()
        assertFalse(gatekeeper.isEmergencyStopped())

        assertEquals(2, toolRegistry.listTools().size)
        assertEquals(1, toolRegistry.listTools(readOnlyOnly = true).size)
        val toolResult = runSuspend { toolRegistry.invoke("list_files", "{}", token) }
        assertTrue(toolResult.success)
        assertEquals(ControlChannel.TOOL, toolResult.channelUsed)
    }
}
