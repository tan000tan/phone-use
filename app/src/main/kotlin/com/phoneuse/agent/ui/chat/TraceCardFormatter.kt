package com.phoneuse.agent.ui.chat

import com.phoneuse.agent.contract.TracePhase
import com.phoneuse.agent.data.ChatTraceRecord

data class TraceExpandedRowModel(
    val stepLabel: String,
    val channelLabel: String,
    val durationLabel: String,
    val summary: String,
    val redactionNote: String?
)

data class TraceSummaryCardModel(
    val collapsedSummary: String,
    val expandedRows: List<TraceExpandedRowModel>
)

/**
 * 对齐 UI_SPEC.md 3.2 的执行轨迹单行折叠与展开格式化器。
 * 折叠态固定显示：`当前步数/上限 · L1/L2/L3 层级 · 当前动作摘要`。
 */
object TraceCardFormatter {

    fun format(
        traces: List<ChatTraceRecord>,
        maxSteps: Int
    ): TraceSummaryCardModel? {
        if (traces.isEmpty()) return null
        val safeMax = maxSteps.coerceAtLeast(1)
        val latest = traces.last()
        val routeLabel = resolveRouteLabel(traces)
        val stepDisplay = (latest.stepIndex + 1).coerceAtLeast(1)
        val collapsed = "$stepDisplay/$safeMax · $routeLabel · ${latest.summary}"

        val rows = traces.map { trace ->
            val channel = extractChannel(trace)
            val redaction = extractRedactionNote(trace)
            TraceExpandedRowModel(
                stepLabel = "#${trace.stepIndex + 1}",
                channelLabel = channel,
                durationLabel = "${trace.durationMs}ms",
                summary = trace.summary,
                redactionNote = redaction
            )
        }
        return TraceSummaryCardModel(
            collapsedSummary = collapsed,
            expandedRows = rows
        )
    }

    private fun resolveRouteLabel(traces: List<ChatTraceRecord>): String {
        val routeTrace = traces.lastOrNull {
            it.phase == TracePhase.ROUTE_L1_SKILL ||
                it.phase == TracePhase.ROUTE_L2_TREE ||
                it.phase == TracePhase.ROUTE_L3_VLM
        }
        return when (routeTrace?.phase) {
            TracePhase.ROUTE_L1_SKILL -> "L1"
            TracePhase.ROUTE_L3_VLM -> "L3"
            else -> "L2"
        }
    }

    private fun extractChannel(trace: ChatTraceRecord): String {
        val marker = "channel="
        val idx = trace.decision.indexOf(marker)
        if (idx >= 0) {
            val raw = trace.decision.substring(idx + marker.length).substringBefore(',').trim()
            if (raw.isNotBlank()) return raw
        }
        return trace.channelUsed.ifBlank { trace.phase.name }
    }

    private fun extractRedactionNote(trace: ChatTraceRecord): String? {
        if (!trace.redactedReason.isNullOrBlank()) return trace.redactedReason
        if (trace.decision.contains("secure=true", ignoreCase = true) ||
            trace.summary.contains("隐私", ignoreCase = true) ||
            trace.summary.contains("脱敏", ignoreCase = true)
        ) {
            return "已脱敏敏感字段/隐私窗口"
        }
        return null
    }
}
