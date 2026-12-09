package com.phoneuse.agent.contract

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskMemoryTraceContractsTest {

    @Test
    fun taskRunStateAllowsNonForbiddenSessionExemptionsAndRejectsAbsoluteForbidden() {
        val allowedExemptions: Set<RiskCategory> = setOf(
            ActionCategory.SEND_SOCIAL_MESSAGE,
            ActionCategory.FORM_SUBMIT_OR_CONFIRM
        )
        val state = TaskRunState(
            taskId = "task-001",
            goal = "完成学习通今日课程",
            status = TaskStatus.RUNNING,
            stepCount = 0,
            lastScreenHash = "hash-0",
            checkpointJson = """{"step":0}""",
            sessionExemptedCategories = allowedExemptions
        )
        assertEquals(allowedExemptions, state.sessionExemptedCategories)

        // Absolute forbidden categories must NEVER be exempted
        listOf(
            ActionCategory.PAYMENT_OR_TRANSFER,
            ActionCategory.PASSWORD_OR_AUTH,
            ActionCategory.VERIFICATION_CODE_READ
        ).forEach { forbidden ->
            assertThrows(IllegalArgumentException::class.java) {
                TaskRunState(
                    taskId = "task-bad",
                    goal = "attempt bypass",
                    status = TaskStatus.RUNNING,
                    stepCount = 1,
                    sessionExemptedCategories = setOf(forbidden)
                )
            }
        }

        // Mixed set containing one forbidden category must also fail
        assertThrows(IllegalArgumentException::class.java) {
            TaskRunState(
                taskId = "task-mixed",
                goal = "attempt mixed bypass",
                status = TaskStatus.RUNNING,
                stepCount = 1,
                sessionExemptedCategories = setOf(
                    ActionCategory.SEND_SOCIAL_MESSAGE,
                    ActionCategory.VERIFICATION_CODE_READ
                )
            )
        }
    }

    @Test
    fun taskRunStateRejectsInvalidIdentityAndStepCount() {
        assertThrows(IllegalArgumentException::class.java) {
            TaskRunState(taskId = " ", goal = "g", status = TaskStatus.IDLE, stepCount = 0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            TaskRunState(taskId = "t1", goal = "", status = TaskStatus.IDLE, stepCount = 0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            TaskRunState(taskId = "t1", goal = "g", status = TaskStatus.IDLE, stepCount = -1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            TaskRunState(
                taskId = "t1",
                goal = "g",
                status = TaskStatus.RUNNING,
                stepCount = 1,
                lastScreenHash = " "
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            TaskRunState(
                taskId = "t1",
                goal = "g",
                status = TaskStatus.RUNNING,
                stepCount = 1,
                checkpointJson = ""
            )
        }
    }

    @Test
    fun memoryRecordAndExecutionTraceEventValidateFields() {
        val record = MemoryRecord(
            id = "mem-1",
            tier = MemoryTier.CORE,
            content = "常用学习软件为学习通与U校园",
            tags = listOf("edu", "preference"),
            updatedAt = 0L,
            markdownPath = "memory/core.md"
        )
        assertEquals(MemoryTier.CORE, record.tier)
        assertTrue(record.tags.size == 2)

        assertThrows(IllegalArgumentException::class.java) {
            record.copy(id = " ")
        }
        assertThrows(IllegalArgumentException::class.java) {
            record.copy(content = "")
        }
        assertThrows(IllegalArgumentException::class.java) {
            record.copy(tags = listOf("valid", " "))
        }
        assertThrows(IllegalArgumentException::class.java) {
            record.copy(updatedAt = -1L)
        }
        assertThrows(IllegalArgumentException::class.java) {
            record.copy(markdownPath = " ")
        }

        val trace = ExecutionTraceEvent(
            traceId = "tr-1",
            taskId = "task-001",
            stepIndex = 0,
            phase = TracePhase.ROUTE_L1_SKILL,
            summary = "Matched xuexitong skill",
            decision = "Tap(nodeIndex=4)",
            durationMs = 15L,
            timestampMs = 1_700_000_000_000L
        )
        assertEquals(TracePhase.ROUTE_L1_SKILL, trace.phase)

        assertThrows(IllegalArgumentException::class.java) {
            trace.copy(traceId = "")
        }
        assertThrows(IllegalArgumentException::class.java) {
            trace.copy(taskId = " ")
        }
        assertThrows(IllegalArgumentException::class.java) {
            trace.copy(stepIndex = -1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            trace.copy(summary = " ")
        }
        assertThrows(IllegalArgumentException::class.java) {
            trace.copy(decision = "")
        }
        assertThrows(IllegalArgumentException::class.java) {
            trace.copy(durationMs = -1L)
        }
        assertThrows(IllegalArgumentException::class.java) {
            trace.copy(timestampMs = -1L)
        }
    }
}
