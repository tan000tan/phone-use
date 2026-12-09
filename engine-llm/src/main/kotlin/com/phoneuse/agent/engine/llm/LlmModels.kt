package com.phoneuse.agent.engine.llm

import com.phoneuse.agent.contract.ModelRole
import kotlinx.serialization.json.JsonElement

/**
 * 对话消息角色。
 */
enum class ChatRole(val wireValue: String) {
    SYSTEM("system"),
    USER("user"),
    ASSISTANT("assistant"),
    TOOL("tool")
}

/**
 * 多模态消息内容片段：支持纯文本、Base64 本地截图/SoM 标注图及外部图片 URL。
 */
sealed interface ChatContentPart {
    data class Text(val text: String) : ChatContentPart

    data class ImageBase64(
        val base64Data: String,
        val mimeType: String = "image/png",
        val detail: String = "auto"
    ) : ChatContentPart {
        fun toDataUrl(): String {
            val trimmed = base64Data.trim()
            return if (trimmed.startsWith("data:", ignoreCase = true)) {
                trimmed
            } else {
                "data:$mimeType;base64,$trimmed"
            }
        }
    }

    data class ImageUrl(
        val url: String,
        val detail: String = "auto"
    ) : ChatContentPart
}

/**
 * 标准多模态对话消息。
 */
data class ChatMessage(
    val role: ChatRole,
    val parts: List<ChatContentPart>
) {
    init {
        require(parts.isNotEmpty()) { "ChatMessage.parts must not be empty" }
    }

    companion object {
        fun text(role: ChatRole, content: String): ChatMessage =
            ChatMessage(role = role, parts = listOf(ChatContentPart.Text(content)))

        fun visionUser(
            text: String,
            imageBase64: String,
            mimeType: String = "image/png",
            detail: String = "auto"
        ): ChatMessage = ChatMessage(
            role = ChatRole.USER,
            parts = listOf(
                ChatContentPart.Text(text),
                ChatContentPart.ImageBase64(
                    base64Data = imageBase64,
                    mimeType = mimeType,
                    detail = detail
                )
            )
        )
    }
}

/**
 * OpenAI-Compatible `/chat/completions` 请求参数。
 */
data class LlmChatRequest(
    val messages: List<ChatMessage>,
    val temperature: Double? = null,
    val maxTokens: Int? = null,
    val responseFormatJson: Boolean = false,
    val extraParams: Map<String, JsonElement> = emptyMap()
) {
    init {
        require(messages.isNotEmpty()) { "LlmChatRequest.messages must not be empty" }
    }
}

/**
 * Token 用量统计。
 */
data class LlmUsage(
    val promptTokens: Int = 0,
    val completionTokens: Int = 0,
    val totalTokens: Int = 0
)

/**
 * 结构化模型调用错误模型，绝不携带明文 API Key。
 */
sealed interface LlmError {
    data class InvalidConfig(val message: String) : LlmError
    data class MissingCredential(val alias: String, val message: String) : LlmError
    data class HttpError(
        val statusCode: Int,
        val errorType: String? = null,
        val errorCode: String? = null,
        val message: String,
        val rawBody: String? = null
    ) : LlmError

    data class NetworkError(
        val isTimeout: Boolean,
        val causeName: String,
        val message: String
    ) : LlmError

    data class ParseError(
        val message: String,
        val rawPayload: String? = null
    ) : LlmError

    data class NoRouteAvailable(
        val role: ModelRole,
        val message: String
    ) : LlmError
}

/**
 * 强类型调用结果包装。
 */
sealed interface LlmOutcome<out T> {
    data class Success<T>(val value: T) : LlmOutcome<T>
    data class Failure(val error: LlmError) : LlmOutcome<Nothing>
}

/**
 * 非流式完整对话响应。
 */
data class LlmChatResponse(
    val modelUsed: String,
    val content: String,
    val reasoningContent: String? = null,
    val finishReason: String? = null,
    val usage: LlmUsage? = null,
    val latencyMs: Long
)

/**
 * SSE 流式响应事件。
 */
sealed interface LlmStreamEvent {
    data class ContentDelta(val text: String) : LlmStreamEvent
    data class ReasoningDelta(val text: String) : LlmStreamEvent
    data class Usage(val usage: LlmUsage) : LlmStreamEvent
    data class Completed(
        val finishReason: String? = null,
        val fullContent: String,
        val fullReasoningContent: String,
        val usage: LlmUsage? = null
    ) : LlmStreamEvent

    data class Failed(val error: LlmError) : LlmStreamEvent
}

/**
 * 远端 `/models` 返回的模型元数据。
 */
data class RemoteModelInfo(
    val id: String,
    val ownedBy: String? = null,
    val created: Long? = null
)

/**
 * `/models` 列表拉取结果。
 */
data class ModelsFetchResult(
    val success: Boolean,
    val models: List<RemoteModelInfo> = emptyList(),
    val latencyMs: Long,
    val httpStatus: Int? = null,
    val error: LlmError? = null
)

/**
 * 服务商连通性测试结果。
 */
data class ConnectionTestResult(
    val success: Boolean,
    val latencyMs: Long,
    val httpStatus: Int? = null,
    val matchedModelCount: Int = 0,
    val error: LlmError? = null
)
