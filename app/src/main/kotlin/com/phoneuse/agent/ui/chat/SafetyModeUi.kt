package com.phoneuse.agent.ui.chat

import com.phoneuse.agent.contract.SafetyMode

data class SafetyModeOptionSpec(
    val mode: SafetyMode,
    val label: String
)

/**
 * 安全模式切换面板极简规格（无长段中文说明、无重复双语括号标签）。
 */
object SafetyModeSheetSpec {
    const val SHEET_TITLE: String = "模式"

    val options: List<SafetyModeOptionSpec> = listOf(
        SafetyModeOptionSpec(SafetyMode.READ_ONLY, "Read-Only"),
        SafetyModeOptionSpec(SafetyMode.AUTO, "Auto"),
        SafetyModeOptionSpec(SafetyMode.TURBO, "Turbo")
    )

    fun labelFor(mode: SafetyMode): String =
        options.first { it.mode == mode }.label
}
