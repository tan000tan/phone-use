package com.phoneuse.agent.contract

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolSkillContractsTest {

    @Test
    fun toolSchemaValidatesRequiredMetadata() {
        val tool = ToolSchema(
            name = "read_notifications",
            description = "Read recent status bar notifications",
            inputJsonSchema = """{"type":"object","properties":{"limit":{"type":"integer"}}}""",
            isReadOnly = true,
            riskLevel = RiskLevel.LOW
        )
        assertTrue(tool.isReadOnly)
        assertEquals(RiskLevel.LOW, tool.riskLevel)

        assertThrows(IllegalArgumentException::class.java) {
            ToolSchema(
                name = " ",
                description = "d",
                inputJsonSchema = "{}",
                isReadOnly = true,
                riskLevel = RiskLevel.LOW
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            ToolSchema(
                name = "t",
                description = "",
                inputJsonSchema = "{}",
                isReadOnly = true,
                riskLevel = RiskLevel.LOW
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            ToolSchema(
                name = "t",
                description = "d",
                inputJsonSchema = " ",
                isReadOnly = false,
                riskLevel = RiskLevel.MEDIUM
            )
        }
    }

    @Test
    fun skillManifestSupportsMaxStepsOverrideBoundariesAndRejectsInvalidValues() {
        val defaultSkill = SkillManifest(
            id = "daily-checkin",
            targetPackages = listOf("com.example.checkin"),
            triggerKeywords = listOf("打卡", "签到"),
            markdownBody = "# 每日打卡流程",
            version = "1.0.0"
        )
        assertNull(defaultSkill.maxStepsOverride)
        assertTrue(defaultSkill.enabled)

        val minOverride = defaultSkill.copy(maxStepsOverride = 1)
        val courseOverride = defaultSkill.copy(id = "xuexitong-course", maxStepsOverride = 240)
        val maxOverride = defaultSkill.copy(id = "u-campus-course", maxStepsOverride = 300)
        assertEquals(1, minOverride.maxStepsOverride)
        assertEquals(240, courseOverride.maxStepsOverride)
        assertEquals(300, maxOverride.maxStepsOverride)

        assertThrows(IllegalArgumentException::class.java) {
            defaultSkill.copy(maxStepsOverride = 0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            defaultSkill.copy(maxStepsOverride = -10)
        }
        assertThrows(IllegalArgumentException::class.java) {
            defaultSkill.copy(maxStepsOverride = 301)
        }
        assertThrows(IllegalArgumentException::class.java) {
            defaultSkill.copy(id = " ")
        }
        assertThrows(IllegalArgumentException::class.java) {
            defaultSkill.copy(targetPackages = listOf("com.ok", ""))
        }
        assertThrows(IllegalArgumentException::class.java) {
            defaultSkill.copy(triggerKeywords = listOf(" "))
        }
        assertThrows(IllegalArgumentException::class.java) {
            defaultSkill.copy(markdownBody = "")
        }
        assertThrows(IllegalArgumentException::class.java) {
            defaultSkill.copy(version = " ")
        }
    }
}
