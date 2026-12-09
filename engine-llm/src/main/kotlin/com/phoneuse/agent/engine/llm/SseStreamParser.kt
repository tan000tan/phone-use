package com.phoneuse.agent.engine.llm

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.BufferedSource

/**
 * 纯 Kotlin SSE（text/event-stream）流式解析器。
 * 支持多行 data 拼接、delta.content、delta.reasoning_content、[DONE] 终止以及流内错误帧识别。
 */
internal class SseStreamParser(
    private val json: Json
) {
    suspend fun parse(
        source: BufferedSource,
        emitEvent: suspend (LlmStreamEvent) -> Unit
    ) {
        val contentBuilder = StringBuilder()
        val reasoningBuilder = StringBuilder()
        var finishReason: String? = null
        var latestUsage: LlmUsage? = null
        var completed = false
        var currentEventName: String? = null
        val dataLines = mutableListOf<String>()

        suspend fun flushEvent(): Boolean {
            if (dataLines.isEmpty()) {
                currentEventName = null
                return false
            }
            val payload = dataLines.joinToString("\n").trim()
            dataLines.clear()
            val eventName = currentEventName
            currentEventName = null

            if (payload.isEmpty()) return false
            if (payload == "[DONE]") {
                completed = true
                emitEvent(
                    LlmStreamEvent.Completed(
                        finishReason = finishReason,
                        fullContent = contentBuilder.toString(),
                        fullReasoningContent = reasoningBuilder.toString(),
                        usage = latestUsage
                    )
                )
                return true
            }

            val root = runCatching { json.parseToJsonElement(payload).jsonObject }.getOrElse { ex ->
                emitEvent(
                    LlmStreamEvent.Failed(
                        LlmError.ParseError(
                            message = "Failed to parse SSE JSON frame: ${ex.message}",
                            rawPayload = payload
                        )
                    )
                )
                completed = true
                return true
            }

            val errorObj = root["error"]?.let { it as? JsonObject }
            if (errorObj != null || eventName == "error") {
                val httpErr = parseInlineStreamError(errorObj ?: root, payload)
                emitEvent(LlmStreamEvent.Failed(httpErr))
                completed = true
                return true
            }

            root["usage"]?.let { it as? JsonObject }?.let { usageObj ->
                val parsedUsage = parseUsageObject(usageObj)
                latestUsage = parsedUsage
                emitEvent(LlmStreamEvent.Usage(parsedUsage))
            }

            val choices = root["choices"]?.jsonArray
            val firstChoice = choices?.firstOrNull()?.let { it as? JsonObject }
            if (firstChoice != null) {
                firstChoice["finish_reason"]?.jsonPrimitive?.contentOrNull?.let { reason ->
                    if (reason.isNotEmpty()) {
                        finishReason = reason
                    }
                }
                val delta = firstChoice["delta"]?.let { it as? JsonObject }
                if (delta != null) {
                    val reasoning = delta["reasoning_content"]?.jsonPrimitive?.contentOrNull
                    if (!reasoning.isNullOrEmpty()) {
                        reasoningBuilder.append(reasoning)
                        emitEvent(LlmStreamEvent.ReasoningDelta(reasoning))
                    }
                    val content = delta["content"]?.jsonPrimitive?.contentOrNull
                    if (!content.isNullOrEmpty()) {
                        contentBuilder.append(content)
                        emitEvent(LlmStreamEvent.ContentDelta(content))
                    }
                }
            }
            return false
        }

        while (true) {
            val line = source.readUtf8Line() ?: break
            when {
                line.isEmpty() -> {
                    if (flushEvent()) break
                }
                line.startsWith(":") -> {
                    // SSE 注释/心跳帧，忽略
                }
                line.startsWith("event:") -> {
                    currentEventName = line.removePrefix("event:").trim()
                }
                line.startsWith("data:") -> {
                    dataLines.add(line.removePrefix("data:").trimStart())
                }
                else -> {
                    // 忽略 id: / retry: 等其他控制行
                }
            }
        }

        if (!completed && dataLines.isNotEmpty()) {
            flushEvent()
        }

        if (!completed) {
            val hasAnyOutput = contentBuilder.isNotEmpty() || reasoningBuilder.isNotEmpty() || finishReason != null
            if (hasAnyOutput) {
                emitEvent(
                    LlmStreamEvent.Completed(
                        finishReason = finishReason,
                        fullContent = contentBuilder.toString(),
                        fullReasoningContent = reasoningBuilder.toString(),
                        usage = latestUsage
                    )
                )
            } else {
                emitEvent(
                    LlmStreamEvent.Failed(
                        LlmError.NetworkError(
                            isTimeout = false,
                            causeName = "EOFException",
                            message = "SSE stream ended unexpectedly before any content or [DONE]"
                        )
                    )
                )
            }
        }
    }

    private fun parseInlineStreamError(errorObj: JsonObject, rawPayload: String): LlmError.HttpError {
        val message = errorObj["message"]?.jsonPrimitive?.contentOrNull ?: "Upstream stream error"
        val type = errorObj["type"]?.jsonPrimitive?.contentOrNull
        val code = errorObj["code"]?.jsonPrimitive?.contentOrNull
        val inferredStatus = errorObj["status"]?.jsonPrimitive?.intOrNull
            ?: if (type?.contains("rate_limit", ignoreCase = true) == true ||
                code?.contains("rate_limit", ignoreCase = true) == true
            ) 429 else 502
        return LlmError.HttpError(
            statusCode = inferredStatus,
            errorType = type,
            errorCode = code,
            message = message,
            rawBody = rawPayload
        )
    }

    companion object {
        fun parseUsageObject(obj: JsonObject): LlmUsage = LlmUsage(
            promptTokens = obj["prompt_tokens"]?.jsonPrimitive?.intOrNull ?: 0,
            completionTokens = obj["completion_tokens"]?.jsonPrimitive?.intOrNull ?: 0,
            totalTokens = obj["total_tokens"]?.jsonPrimitive?.intOrNull ?: 0
        )
    }
}
