package com.phoneuse.agent.engine.control

import com.phoneuse.agent.contract.ActionIntent
import com.phoneuse.agent.contract.ContractErrorCode
import com.phoneuse.agent.contract.RectBounds
import com.phoneuse.agent.contract.SafetyPermitToken
import com.phoneuse.agent.contract.ScreenSnapshot
import com.phoneuse.agent.contract.UiNodeCompact

internal class FakeAccessibilityBackend(
    var ready: Boolean = true,
    var clickNodeResult: Boolean = true,
    var tapResult: Boolean = true,
    var longPressResult: Boolean = true,
    var swipeResult: Boolean = true,
    var setNodeTextResult: Boolean = true,
    var pasteResult: Boolean = true,
    var globalActionResult: Boolean = true,
    var pressKeyCodeResult: Boolean = true,
    var launchAppResult: Boolean = true,
    var clipboardContent: String? = "initial-clip",
    var writeClipboardResult: Boolean = true,
    var acquireWakeLockResult: Boolean = true,
    var releaseWakeLockResult: Boolean = true
) : AccessibilityBackend {

    val calls = mutableListOf<String>()
    var lastTapPoint: Pair<Float, Float>? = null
    var lastLongPress: Triple<Float, Float, Long>? = null
    var lastSwipe: List<Float>? = null
    var lastWakeLockTimeoutMs: Long? = null
    var wakeLockHeld: Boolean = false

    override fun isReady(): Boolean = ready

    override suspend fun clickNode(nodeIndex: Int, bounds: RectBounds): Boolean {
        calls += "clickNode($nodeIndex)"
        return clickNodeResult
    }

    override suspend fun dispatchTap(xPx: Float, yPx: Float): Boolean {
        calls += "dispatchTap($xPx,$yPx)"
        lastTapPoint = xPx to yPx
        return tapResult
    }

    override suspend fun dispatchLongPress(xPx: Float, yPx: Float, durationMs: Long): Boolean {
        calls += "dispatchLongPress($xPx,$yPx,$durationMs)"
        lastLongPress = Triple(xPx, yPx, durationMs)
        return longPressResult
    }

    override suspend fun dispatchSwipe(
        startXPx: Float,
        startYPx: Float,
        endXPx: Float,
        endYPx: Float,
        durationMs: Long
    ): Boolean {
        calls += "dispatchSwipe($startXPx,$startYPx,$endXPx,$endYPx,$durationMs)"
        lastSwipe = listOf(startXPx, startYPx, endXPx, endYPx)
        return swipeResult
    }

    override suspend fun setNodeText(
        nodeIndex: Int?,
        bounds: RectBounds?,
        text: String,
        clearBeforeInput: Boolean,
        submitAfterInput: Boolean
    ): Boolean {
        calls += "setNodeText($nodeIndex,$text,$clearBeforeInput,$submitAfterInput)"
        return setNodeTextResult
    }

    override suspend fun performPasteOnNode(
        nodeIndex: Int?,
        bounds: RectBounds?,
        clearBeforeInput: Boolean,
        submitAfterInput: Boolean
    ): Boolean {
        calls += "performPasteOnNode($nodeIndex,$clearBeforeInput,$submitAfterInput)"
        return pasteResult
    }

    override suspend fun performGlobalAction(action: AccessibilityGlobalAction): Boolean {
        calls += "performGlobalAction($action)"
        return globalActionResult
    }

    override suspend fun pressKeyCode(keyCode: Int): Boolean {
        calls += "pressKeyCode($keyCode)"
        return pressKeyCodeResult
    }

    override suspend fun launchApp(packageName: String): Boolean {
        calls += "launchApp($packageName)"
        return launchAppResult
    }

    override suspend fun readClipboard(): String? {
        calls += "readClipboard()"
        return clipboardContent
    }

    override suspend fun writeClipboard(text: String): Boolean {
        calls += "writeClipboard($text)"
        if (writeClipboardResult) {
            clipboardContent = text
        }
        return writeClipboardResult
    }

    override suspend fun acquireWakeLock(timeoutMs: Long): Boolean {
        calls += "acquireWakeLock($timeoutMs)"
        lastWakeLockTimeoutMs = timeoutMs
        if (acquireWakeLockResult) {
            wakeLockHeld = true
        }
        return acquireWakeLockResult
    }

    override suspend fun releaseWakeLock(): Boolean {
        calls += "releaseWakeLock()"
        if (releaseWakeLockResult) {
            wakeLockHeld = false
        }
        return releaseWakeLockResult
    }
}

internal class FakeImeTarget(
    var active: Boolean = true,
    var commitResult: Boolean = true
) : ImeInputTarget {
    val committedCalls = mutableListOf<Triple<String, Boolean, Boolean>>()

    override fun isImeActive(): Boolean = active

    override fun commitText(
        text: String,
        clearBeforeInput: Boolean,
        submitAfterInput: Boolean
    ): Boolean {
        committedCalls += Triple(text, clearBeforeInput, submitAfterInput)
        return commitResult
    }
}

internal class FakeShizukuBridge(
    var currentAvailability: ShizukuAvailability = ShizukuAvailability.READY,
    var handler: (List<String>) -> ShizukuCommandResult = { ShizukuCommandResult(exitCode = 0) }
) : ShizukuBridge {
    val executedCommands = mutableListOf<List<String>>()

    override fun availability(): ShizukuAvailability = currentAvailability

    override suspend fun executeShell(command: List<String>): ShizukuCommandResult {
        executedCommands += command
        return handler(command)
    }
}

internal class StatefulTestPermitVerifier(
    private val clock: () -> Long = { 10_000L },
    private val ttlMs: Long = 15_000L
) : PermitTokenVerifier {
    private data class Record(
        val token: SafetyPermitToken,
        val intent: ActionIntent,
        val expiresAtMs: Long,
        var consumed: Boolean = false
    )

    private val records = LinkedHashMap<String, Record>()
    var emergencyStopped: Boolean = false

    fun issue(intent: ActionIntent, screenHash: String = "hash-1", tokenId: String = "tok-${records.size + 1}"): SafetyPermitToken {
        val now = clock()
        val token = SafetyPermitToken(tokenId = tokenId, issuedAtMs = now, expectedScreenHash = screenHash)
        records[tokenId] = Record(token = token, intent = intent, expiresAtMs = now + ttlMs)
        return token
    }

    override suspend fun verifyAndConsume(
        token: SafetyPermitToken,
        intent: ActionIntent,
        currentScreenHash: String?
    ): TokenVerificationOutcome {
        if (emergencyStopped) {
            return TokenVerificationOutcome.Rejected(ContractErrorCode.EMERGENCY_STOPPED, "Emergency stop")
        }
        val record = records[token.tokenId]
            ?: return TokenVerificationOutcome.Rejected(ContractErrorCode.INVALID_PERMIT_TOKEN, "Forged token")
        if (record.consumed) {
            return TokenVerificationOutcome.Rejected(ContractErrorCode.INVALID_PERMIT_TOKEN, "Replayed token")
        }
        if (record.token != token) {
            return TokenVerificationOutcome.Rejected(ContractErrorCode.INVALID_PERMIT_TOKEN, "Token tampered")
        }
        if (clock() > record.expiresAtMs) {
            return TokenVerificationOutcome.Rejected(ContractErrorCode.INVALID_PERMIT_TOKEN, "Token expired")
        }
        if (record.intent != intent) {
            return TokenVerificationOutcome.Rejected(ContractErrorCode.INVALID_PERMIT_TOKEN, "Intent mismatch")
        }
        if (currentScreenHash != null && currentScreenHash != token.expectedScreenHash) {
            return TokenVerificationOutcome.Rejected(ContractErrorCode.SCREEN_DRIFT, "Screen drifted")
        }
        record.consumed = true
        return TokenVerificationOutcome.Valid
    }
}

internal fun sampleSnapshotContext(
    screenHash: String = "hash-1",
    nodes: List<UiNodeCompact> = listOf(
        UiNodeCompact(
            index = 0,
            text = "登录",
            className = "android.widget.Button",
            bounds = RectBounds(100, 400, 500, 520),
            clickable = true
        ),
        UiNodeCompact(
            index = 1,
            text = "密码",
            className = "android.widget.EditText",
            bounds = RectBounds(100, 200, 900, 320),
            editable = true,
            isSensitiveField = true
        )
    ),
    geometry: ScreenGeometry = ScreenGeometry(1080, 2400)
): ControlSnapshotContext = ControlSnapshotContext(
    snapshot = ScreenSnapshot(
        timestampMs = 1_000L,
        packageName = "com.example.app",
        screenHash = screenHash,
        compressedUiTree = "[]",
        interactiveNodes = nodes
    ),
    geometry = geometry
)
