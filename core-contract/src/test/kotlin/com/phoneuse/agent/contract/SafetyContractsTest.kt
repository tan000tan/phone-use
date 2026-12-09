package com.phoneuse.agent.contract

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SafetyContractsTest {

    @Test
    fun safetyPolicyDefaultsMatchSchemaAndKeepAbsoluteForbiddenOutOfApprovalList() {
        val policy = SafetyPolicy()
        assertEquals(SafetyMode.AUTO, policy.mode)
        assertEquals(40, policy.maxStepsPerTask)
        assertTrue(policy.requireReReadAfterApproval)
        assertTrue(policy.forbiddenPackages.isEmpty())
        assertEquals(
            setOf(
                ActionCategory.SEND_SOCIAL_MESSAGE,
                ActionCategory.FILE_MODIFY_OR_DELETE,
                ActionCategory.SYSTEM_SETTING_CHANGE,
                ActionCategory.FORM_SUBMIT_OR_CONFIRM,
                ActionCategory.PERMISSION_OR_AUTH_DIALOG,
                ActionCategory.APP_INSTALL_OR_UNINSTALL
            ),
            policy.approvalRequiredCategories
        )
        assertTrue(ActionCategory.VERIFICATION_CODE_READ in ActionCategory.entries)
        assertEquals(
            setOf(
                ActionCategory.PAYMENT_OR_TRANSFER,
                ActionCategory.PASSWORD_OR_AUTH,
                ActionCategory.VERIFICATION_CODE_READ
            ),
            SafetyInvariants.ABSOLUTE_FORBIDDEN_CATEGORIES
        )
        SafetyInvariants.ABSOLUTE_FORBIDDEN_CATEGORIES.forEach {
            assertTrue(SafetyInvariants.isAbsoluteForbidden(it))
        }
        assertFalse(SafetyInvariants.isAbsoluteForbidden(ActionCategory.NAVIGATE_OR_SCROLL))
    }

    @Test
    fun safetyPolicyValidatesStepLimitsAndForbiddenPackages() {
        val minSteps = SafetyPolicy(maxStepsPerTask = 1)
        val maxSteps = SafetyPolicy(maxStepsPerTask = 300)
        assertEquals(1, minSteps.maxStepsPerTask)
        assertEquals(300, maxSteps.maxStepsPerTask)

        assertThrows(IllegalArgumentException::class.java) {
            SafetyPolicy(maxStepsPerTask = 0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            SafetyPolicy(maxStepsPerTask = -5)
        }
        assertThrows(IllegalArgumentException::class.java) {
            SafetyPolicy(maxStepsPerTask = 301)
        }
        assertThrows(IllegalArgumentException::class.java) {
            SafetyPolicy(forbiddenPackages = setOf("com.bank.app", " "))
        }
    }

    @Test
    fun permitTokenApprovalRequestAndDecisionValidateFields() {
        val token = SafetyPermitToken(
            tokenId = "tok-001",
            issuedAtMs = 1_700_000_000_000L,
            expectedScreenHash = "hash-1"
        )
        val intent = ActionIntent.Tap(nodeIndex = 3, reason = "confirm form")
        val request = ApprovalRequest(
            requestId = "req-001",
            intent = intent,
            riskReason = "FORM_SUBMIT_OR_CONFIRM",
            capturedScreenHash = "hash-1",
            previewText = "点击【提交】按钮"
        )

        val allow: SafetyDecision = SafetyDecision.Allow(token)
        val requireApproval: SafetyDecision = SafetyDecision.RequireApproval(request)
        val deny: SafetyDecision = SafetyDecision.Deny("FLAG_SECURE active")

        assertTrue(allow is SafetyDecision.Allow)
        assertTrue(requireApproval is SafetyDecision.RequireApproval)
        assertTrue(deny is SafetyDecision.Deny)

        assertThrows(IllegalArgumentException::class.java) {
            SafetyPermitToken(tokenId = "", issuedAtMs = 1L, expectedScreenHash = "h")
        }
        assertThrows(IllegalArgumentException::class.java) {
            SafetyPermitToken(tokenId = "t", issuedAtMs = -1L, expectedScreenHash = "h")
        }
        assertThrows(IllegalArgumentException::class.java) {
            SafetyPermitToken(tokenId = "t", issuedAtMs = 1L, expectedScreenHash = " ")
        }
        assertThrows(IllegalArgumentException::class.java) {
            ApprovalRequest(
                requestId = " ",
                intent = intent,
                riskReason = "r",
                capturedScreenHash = "h",
                previewText = "p"
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            ApprovalRequest(
                requestId = "req",
                intent = intent,
                riskReason = "",
                capturedScreenHash = "h",
                previewText = "p"
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            ApprovalRequest(
                requestId = "req",
                intent = intent,
                riskReason = "r",
                capturedScreenHash = "",
                previewText = "p"
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            ApprovalRequest(
                requestId = "req",
                intent = intent,
                riskReason = "r",
                capturedScreenHash = "h",
                previewText = " "
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            SafetyDecision.Deny(" ")
        }
    }
}
