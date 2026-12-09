package com.phoneuse.agent.ui

import com.phoneuse.agent.contract.ActionCategory
import com.phoneuse.agent.contract.ActionIntent
import com.phoneuse.agent.contract.ApprovalRequest
import com.phoneuse.agent.contract.SafetyMode
import com.phoneuse.agent.contract.TaskRunState
import com.phoneuse.agent.contract.TaskStatus
import com.phoneuse.agent.contract.TracePhase
import com.phoneuse.agent.data.ChatTraceRecord
import com.phoneuse.agent.data.PresetSkillsCatalog
import com.phoneuse.agent.di.PendingApprovalUiModel
import com.phoneuse.agent.overlay.OverlayDisplayMode
import com.phoneuse.agent.overlay.OverlayRenderModel
import com.phoneuse.agent.overlay.OverlayUiState
import com.phoneuse.agent.ui.chat.TraceCardFormatter
import com.phoneuse.agent.ui.safety.ApprovalUiModelMapper
import com.phoneuse.agent.ui.skills.SkillTriggerRouter
import com.phoneuse.agent.ui.skills.SkillTriggerSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UiSpecRulesTest {

    @Test
    fun `approval dialog allows checkbox and approve button for normal high risk action`() {
        val pending = PendingApprovalUiModel(
            request = ApprovalRequest(
                requestId = "req-normal",
                intent = ActionIntent.Tap(nodeIndex = 3, reason = "发送微信消息"),
                riskReason = "${ActionCategory.SEND_SOCIAL_MESSAGE.name}: 社交消息发送",
                capturedScreenHash = "hash-1",
                previewText = "Tap(发送)"
            ),
            canExemptCategoryForSession = true,
            screenshotPath = "/tmp/shot.png",
            targetPackageName = "com.tencent.mm",
            isSecureWindow = false
        )

        val model = ApprovalUiModelMapper.map(pending)
        assertTrue(model.showApproveButton)
        assertTrue(model.showSessionExemptCheckbox)
        assertFalse(model.isAbsoluteForbiddenOrSecure)
        assertEquals("com.tencent.mm", model.targetAppPackage)
        assertEquals(ApprovalUiModelMapper.ANTI_DRIFT_WARNING, model.antiDriftWarning)
        assertEquals("/tmp/shot.png", model.screenshotPath)
    }

    @Test
    fun `approval dialog hides exempt checkbox and approve button for absolute forbidden or secure window`() {
        val forbiddenCategories = listOf(
            ActionCategory.PAYMENT_OR_TRANSFER,
            ActionCategory.PASSWORD_OR_AUTH,
            ActionCategory.VERIFICATION_CODE_READ
        )

        forbiddenCategories.forEach { category ->
            val pending = PendingApprovalUiModel(
                request = ApprovalRequest(
                    requestId = "req-${category.name}",
                    intent = ActionIntent.Tap(nodeIndex = 1, reason = "确认付款"),
                    riskReason = "${category.name}: 绝对禁区",
                    capturedScreenHash = "hash-2",
                    previewText = "Tap(支付)"
                ),
                canExemptCategoryForSession = true,
                screenshotPath = "/tmp/secret.png",
                targetPackageName = "com.bank.app",
                isSecureWindow = false
            )
            val model = ApprovalUiModelMapper.map(pending)
            assertFalse("Absolute forbidden $category must hide approve button", model.showApproveButton)
            assertFalse("Absolute forbidden $category must hide exempt checkbox", model.showSessionExemptCheckbox)
            assertTrue(model.isAbsoluteForbiddenOrSecure)
        }

        // 即使类目本身是普通类目，只要命中 FLAG_SECURE 也强制隐藏免问勾选、批准按钮并隐藏截图
        val securePending = PendingApprovalUiModel(
            request = ApprovalRequest(
                requestId = "req-secure",
                intent = ActionIntent.Tap(nodeIndex = 2, reason = "点击下一步"),
                riskReason = "${ActionCategory.FORM_SUBMIT_OR_CONFIRM.name}: 提交",
                capturedScreenHash = "hash-3",
                previewText = "Tap(下一步)"
            ),
            canExemptCategoryForSession = true,
            screenshotPath = "/tmp/should_hide.png",
            targetPackageName = "com.secure.wallet",
            isSecureWindow = true
        )
        val secureModel = ApprovalUiModelMapper.map(securePending)
        assertFalse(secureModel.showApproveButton)
        assertFalse(secureModel.showSessionExemptCheckbox)
        assertTrue(secureModel.isAbsoluteForbiddenOrSecure)
        assertNull(secureModel.screenshotPath)
    }

    @Test
    fun `trace card formatter builds UI_SPEC single line collapsed summary and expanded details`() {
        val traces = listOf(
            ChatTraceRecord(
                stepIndex = 0,
                phase = TracePhase.ROUTE_L2_TREE,
                summary = "打开学习通",
                decision = "attempts=1",
                channelUsed = "AGENT",
                durationMs = 120L,
                timestampMs = 1000L
            ),
            ChatTraceRecord(
                stepIndex = 2,
                phase = TracePhase.EXECUTE,
                summary = "点击「提交」",
                decision = "success=true, channel=ACCESSIBILITY, err=null",
                channelUsed = "ACCESSIBILITY",
                durationMs = 45L,
                redactedReason = "已脱敏密码框",
                timestampMs = 1200L
            )
        )

        val formatted = TraceCardFormatter.format(traces, maxSteps = 40)
        assertNotNull(formatted)
        assertEquals("3/40 · L2 · 点击「提交」", formatted!!.collapsedSummary)
        assertEquals(2, formatted.expandedRows.size)
        assertEquals("ACCESSIBILITY", formatted.expandedRows[1].channelLabel)
        assertEquals("45ms", formatted.expandedRows[1].durationLabel)
        assertEquals("已脱敏密码框", formatted.expandedRows[1].redactionNote)
    }

    @Test
    fun `overlay render model accurately reflects 3 states and visual trail flag`() {
        val runningState = OverlayUiState(
            isOverlayEnabled = true,
            mode = OverlayDisplayMode.RUNNING_CAPSULE,
            taskStatus = TaskStatus.RUNNING,
            safetyMode = SafetyMode.TURBO,
            currentStep = 3,
            maxSteps = 40,
            routeLabel = "L3",
            currentActionSummary = "点击「继续学习」",
            recentLogs = listOf("l1", "l2", "l3", "l4"),
            visualOverlayEnabled = false
        )
        val runningModel = OverlayRenderModel.fromState(runningState)
        assertEquals("3/40 · L3 · 点击「继续学习」", runningModel.capsuleHeadline)
        assertEquals(listOf("l2", "l3", "l4"), runningModel.recentLogs)
        assertTrue(runningModel.showPauseAndStopButtons)
        assertFalse(runningModel.showTakeoverActionBar)
        assertFalse(runningModel.allowVisualTrailDrawing)

        val pausedModel = OverlayRenderModel.fromState(
            runningState.copy(
                mode = OverlayDisplayMode.PAUSED_TAKEOVER,
                taskStatus = TaskStatus.WAITING_USER_TAKEOVER,
                visualOverlayEnabled = true
            )
        )
        assertFalse(pausedModel.showPauseAndStopButtons)
        assertTrue(pausedModel.showTakeoverActionBar)
        assertTrue(pausedModel.allowVisualTrailDrawing)
    }

    @Test
    fun `skill dual entry router filters disabled skills and invokes same trigger pipeline`() {
        val allSkills = PresetSkillsCatalog.resolveAll(
            disabledIds = setOf("skill_unipus_ucampus"),
            customBodies = emptyMap()
        )
        val quickMenuSkills = SkillTriggerRouter.listEnabledForQuickMenu(allSkills)
        assertEquals(2, quickMenuSkills.size)
        assertFalse(quickMenuSkills.any { it.manifest.id == "skill_unipus_ucampus" })

        val triggeredIds = mutableListOf<String>()
        var navigatedBackToChat = false

        val disabledSkill = allSkills.first { !it.manifest.enabled }
        assertFalse(
            SkillTriggerRouter.dispatchTrigger(
                skill = disabledSkill,
                source = SkillTriggerSource.CHAT_PLUS_MENU,
                onExecuteSkill = { triggeredIds += it.manifest.id }
            )
        )

        val enabledSkill = quickMenuSkills.first()
        assertTrue(
            SkillTriggerRouter.dispatchTrigger(
                skill = enabledSkill,
                source = SkillTriggerSource.SKILLS_SCREEN,
                onExecuteSkill = { triggeredIds += it.manifest.id },
                onNavigateToChat = { navigatedBackToChat = true }
            )
        )
        assertTrue(
            SkillTriggerRouter.dispatchTrigger(
                skill = enabledSkill,
                source = SkillTriggerSource.CHAT_PLUS_MENU,
                onExecuteSkill = { triggeredIds += it.manifest.id }
            )
        )
        assertTrue(navigatedBackToChat)
        assertEquals(listOf(enabledSkill.manifest.id, enabledSkill.manifest.id), triggeredIds)
    }
}
