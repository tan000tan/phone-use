package com.phoneuse.agent.engine.safety

import com.phoneuse.agent.contract.ActionCategory
import com.phoneuse.agent.contract.ActionIntent
import com.phoneuse.agent.contract.ClipboardAction
import com.phoneuse.agent.contract.ContractErrorCode
import com.phoneuse.agent.contract.RectBounds
import com.phoneuse.agent.contract.RiskLevel
import com.phoneuse.agent.contract.SafetyDecision
import com.phoneuse.agent.contract.SafetyInvariants
import com.phoneuse.agent.contract.SafetyMode
import com.phoneuse.agent.contract.SafetyPolicy
import com.phoneuse.agent.contract.ScreenSnapshot
import com.phoneuse.agent.contract.SwipeDirection
import com.phoneuse.agent.contract.SystemActionType
import com.phoneuse.agent.contract.ToolSchema
import com.phoneuse.agent.contract.UiNodeCompact
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SafetyGatekeeperModeTest {

    private fun snapshot(
        packageName: String = "com.example.demo",
        screenHash: String = "hash-1",
        isSecureFlag: Boolean = false,
        nodes: List<UiNodeCompact> = emptyList()
    ): ScreenSnapshot = ScreenSnapshot(
        timestampMs = 1_700_000_000_000L,
        packageName = packageName,
        screenHash = screenHash,
        isSecureFlag = isSecureFlag,
        compressedUiTree = "[]",
        interactiveNodes = nodes
    )

    private val defaultTools = mapOf(
        "get_battery" to ToolSchema(
            name = "get_battery",
            description = "Read battery level",
            inputJsonSchema = "{}",
            isReadOnly = true,
            riskLevel = RiskLevel.LOW
        ),
        "delete_file" to ToolSchema(
            name = "delete_file",
            description = "Delete a local file",
            inputJsonSchema = "{\"path\":\"string\"}",
            isReadOnly = false,
            riskLevel = RiskLevel.HIGH
        ),
        "read_sms_otp" to ToolSchema(
            name = "read_sms_otp",
            description = "Read SMS verification code",
            inputJsonSchema = "{}",
            isReadOnly = true,
            riskLevel = RiskLevel.CRITICAL_FORBIDDEN
        )
    )

    private fun createGatekeeper(policy: SafetyPolicy): SafetyGatekeeperImpl =
        SafetyGatekeeperImpl(
            initialPolicy = policy,
            toolLookup = ToolMetadataLookup { name -> defaultTools[name] }
        )

    @Test
    fun readOnlyMode_allowsPureObservationExitAndReadOnlyTools() = runTest {
        val gatekeeper = createGatekeeper(SafetyPolicy(mode = SafetyMode.READ_ONLY))
        val snap = snapshot()

        val allowedIntents = listOf(
            ActionIntent.Wait(durationMs = 500L, reason = "等待加载"),
            ActionIntent.RequestVision(reason = "识别页面"),
            ActionIntent.Finish(summary = "完成查询"),
            ActionIntent.Abort(reason = "用户中止"),
            ActionIntent.AskUserTakeover(prompt = "请接管", reason = "需要人工处理"),
            ActionIntent.InvokeTool(toolName = "get_battery", argumentsJson = "{}", reason = "查看电量")
        )

        allowedIntents.forEachIndexed { idx, intent ->
            val decision = gatekeeper.evaluate(intent, snap, stepCount = idx)
            assertTrue("Expected Allow for $intent, got $decision", decision is SafetyDecision.Allow)
        }
    }

    @Test
    fun readOnlyMode_deniesAllMutatingActionsAndUnknownOrNonReadOnlyTools() = runTest {
        val gatekeeper = createGatekeeper(SafetyPolicy(mode = SafetyMode.READ_ONLY))
        val snap = snapshot()

        val deniedIntents = listOf(
            ActionIntent.Tap(normalizedX = 0.5f, normalizedY = 0.5f, reason = "点击按钮"),
            ActionIntent.LongPress(normalizedX = 0.5f, normalizedY = 0.5f, reason = "长按列表"),
            ActionIntent.Swipe(direction = SwipeDirection.UP, reason = "上滑列表"),
            ActionIntent.InputText(text = "hello", reason = "输入内容"),
            ActionIntent.KeyEvent(keyCode = 4, reason = "返回键"),
            ActionIntent.LaunchApp(packageName = "com.example.other", reason = "打开应用"),
            ActionIntent.ClipboardOp(action = ClipboardAction.WRITE, text = "abc", reason = "写入剪贴板"),
            ActionIntent.SystemAction(action = SystemActionType.ACQUIRE_WAKELOCK, reason = "保持常亮"),
            ActionIntent.InvokeTool(toolName = "delete_file", argumentsJson = "{\"path\":\"a.txt\"}", reason = "删除文件"),
            ActionIntent.InvokeTool(toolName = "unknown_tool", argumentsJson = "{}", reason = "未知工具")
        )

        deniedIntents.forEach { intent ->
            val decision = gatekeeper.evaluate(intent, snap, stepCount = 0)
            assertTrue("Expected Deny for $intent, got $decision", decision is SafetyDecision.Deny)
        }
    }

    @Test
    fun autoMode_allowsLowRiskAndWakelock_requiresApprovalForHighRiskUnlessExempted() = runTest {
        val gatekeeper = createGatekeeper(SafetyPolicy(mode = SafetyMode.AUTO))
        val snap = snapshot()

        val tapDecision = gatekeeper.evaluate(
            ActionIntent.Tap(normalizedX = 0.2f, normalizedY = 0.3f, reason = "点击下一页"),
            snap,
            stepCount = 0
        )
        assertTrue(tapDecision is SafetyDecision.Allow)

        val wakelockDecision = gatekeeper.evaluate(
            ActionIntent.SystemAction(action = SystemActionType.ACQUIRE_WAKELOCK, reason = "网课防息屏"),
            snap,
            stepCount = 1
        )
        assertTrue("WakeLock should auto-allow in AUTO mode", wakelockDecision is SafetyDecision.Allow)

        val socialSend = ActionIntent.Tap(normalizedX = 0.8f, normalizedY = 0.9f, reason = "发送消息给好友")
        val requireApproval = gatekeeper.evaluate(socialSend, snap, stepCount = 2)
        assertTrue(requireApproval is SafetyDecision.RequireApproval)

        // 添加非绝对禁区会话豁免后，同类动作直接放行
        gatekeeper.addSessionExemption(ActionCategory.SEND_SOCIAL_MESSAGE)
        val afterExempt = gatekeeper.evaluate(socialSend, snap, stepCount = 3)
        assertTrue(afterExempt is SafetyDecision.Allow)
    }

    @Test
    fun sessionExemption_neverAllowsAbsoluteForbiddenCategories() {
        val gatekeeper = createGatekeeper(SafetyPolicy(mode = SafetyMode.AUTO))

        SafetyInvariants.ABSOLUTE_FORBIDDEN_CATEGORIES.forEach { forbidden ->
            var threw = false
            try {
                gatekeeper.addSessionExemption(forbidden)
            } catch (_: IllegalArgumentException) {
                threw = true
            }
            assertTrue("Expected IllegalArgumentException for $forbidden", threw)
        }
    }

    @Test
    fun turboMode_skipsNormalApproval_butStillHardBlocksForbiddenCategoriesSecureFlagAndBlacklist() = runTest {
        val gatekeeper = createGatekeeper(
            SafetyPolicy(
                mode = SafetyMode.TURBO,
                forbiddenPackages = setOf("com.bank.secure")
            )
        )

        val normalSnap = snapshot()
        // TURBO 模式跳过普通高危审批
        val sendDecision = gatekeeper.evaluate(
            ActionIntent.Tap(normalizedX = 0.8f, normalizedY = 0.9f, reason = "发送群消息"),
            normalSnap,
            stepCount = 0
        )
        assertTrue(sendDecision is SafetyDecision.Allow)

        // 1. 支付/转账绝对禁区拦截
        val payDecision = gatekeeper.evaluate(
            ActionIntent.Tap(normalizedX = 0.5f, normalizedY = 0.8f, reason = "确认付款支付订单"),
            normalSnap,
            stepCount = 1
        )
        assertTrue(payDecision is SafetyDecision.Deny)
        assertTrue((payDecision as SafetyDecision.Deny).reason.contains(ContractErrorCode.FORBIDDEN_CATEGORY.code))

        // 2. 敏感字段输入自动归类 PASSWORD_OR_AUTH 并拦截
        val passwordSnap = snapshot(
            nodes = listOf(
                UiNodeCompact(
                    index = 0,
                    text = "",
                    resourceId = "et_pwd",
                    bounds = RectBounds(0, 0, 100, 50),
                    editable = true,
                    isSensitiveField = true
                )
            )
        )
        val pwdDecision = gatekeeper.evaluate(
            ActionIntent.InputText(nodeIndex = 0, text = "mySecret123", reason = "填写输入内容"),
            passwordSnap,
            stepCount = 2
        )
        assertTrue(pwdDecision is SafetyDecision.Deny)
        assertTrue((pwdDecision as SafetyDecision.Deny).reason.contains(ContractErrorCode.FORBIDDEN_CATEGORY.code))

        // 3. 验证码读取绝对禁区拦截（即便工具标记 isReadOnly=true）
        val otpDecision = gatekeeper.evaluate(
            ActionIntent.InvokeTool(toolName = "read_sms_otp", argumentsJson = "{}", reason = "读取短信验证码"),
            normalSnap,
            stepCount = 3
        )
        assertTrue(otpDecision is SafetyDecision.Deny)
        assertTrue((otpDecision as SafetyDecision.Deny).reason.contains(ContractErrorCode.FORBIDDEN_CATEGORY.code))

        // 4. FLAG_SECURE 硬拦截，但允许退出/接管意图
        val secureSnap = snapshot(isSecureFlag = true)
        val secureTap = gatekeeper.evaluate(
            ActionIntent.Tap(normalizedX = 0.5f, normalizedY = 0.5f, reason = "点击控件"),
            secureSnap,
            stepCount = 4
        )
        assertTrue(secureTap is SafetyDecision.Deny)
        assertTrue((secureTap as SafetyDecision.Deny).reason.contains(ContractErrorCode.SECURE_FLAG_BLOCKED.code))
        assertTrue(
            gatekeeper.evaluate(
                ActionIntent.AskUserTakeover(prompt = "隐私页面请手动完成", reason = "FLAG_SECURE"),
                secureSnap,
                stepCount = 4
            ) is SafetyDecision.Allow
        )

        // 5. 黑名单包名同时检查当前包名与 LaunchApp 目标包名
        val currentForbiddenDecision = gatekeeper.evaluate(
            ActionIntent.Tap(normalizedX = 0.5f, normalizedY = 0.5f, reason = "点击"),
            snapshot(packageName = "com.bank.secure"),
            stepCount = 5
        )
        assertTrue(currentForbiddenDecision is SafetyDecision.Deny)

        val launchForbiddenDecision = gatekeeper.evaluate(
            ActionIntent.LaunchApp(packageName = "com.bank.secure", reason = "启动银行应用"),
            normalSnap,
            stepCount = 5
        )
        assertTrue(launchForbiddenDecision is SafetyDecision.Deny)
        assertTrue(
            gatekeeper.evaluate(
                ActionIntent.Abort(reason = "遇到黑名单应用中止"),
                snapshot(packageName = "com.bank.secure"),
                stepCount = 5
            ) is SafetyDecision.Allow
        )
    }

    @Test
    fun stepLimit_rejectsNegativeOrOverLimitStepCount() = runTest {
        val gatekeeper = createGatekeeper(SafetyPolicy(mode = SafetyMode.AUTO, maxStepsPerTask = 3))
        val snap = snapshot()
        val intent = ActionIntent.Wait(durationMs = 100L, reason = "等待")

        assertTrue(gatekeeper.evaluate(intent, snap, stepCount = 2) is SafetyDecision.Allow)

        val atLimit = gatekeeper.evaluate(intent, snap, stepCount = 3)
        assertTrue(atLimit is SafetyDecision.Deny)
        assertTrue((atLimit as SafetyDecision.Deny).reason.contains(ContractErrorCode.STEP_LIMIT_EXCEEDED.code))

        val negative = gatekeeper.evaluate(intent, snap, stepCount = -1)
        assertTrue(negative is SafetyDecision.Deny)
        assertTrue((negative as SafetyDecision.Deny).reason.contains(ContractErrorCode.STEP_LIMIT_EXCEEDED.code))

        // 支持技能覆盖步数上限
        gatekeeper.setMaxStepsOverride(150)
        assertEquals(SafetyDecision.Allow::class, gatekeeper.evaluate(intent, snap, stepCount = 100)::class)
    }
}
