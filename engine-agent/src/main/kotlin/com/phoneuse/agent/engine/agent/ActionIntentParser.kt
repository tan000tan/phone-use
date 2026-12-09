package com.phoneuse.agent.engine.agent

import com.phoneuse.agent.contract.ActionIntent
import com.phoneuse.agent.contract.ClipboardAction
import com.phoneuse.agent.contract.SwipeDirection
import com.phoneuse.agent.contract.SystemActionType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * [ActionIntentParser] 解析结果。
 */
sealed interface ParseResult {
    data class Success(val intent: ActionIntent, val normalizedJson: String) : ParseResult
    data class Failure(val errorMessage: String, val rawResponse: String) : ParseResult
}

/**
 * 将模型文本输出解析为严格校验后的 [ActionIntent]。
 */
class ActionIntentParser(
    private val json: Json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }
) {
    /**
     * 容错提取 Markdown 代码块或自然语言包裹的首个 JSON 对象并校验构造 [ActionIntent]。
     */
    fun parse(rawResponse: String): ParseResult {
        val extracted = extractJsonObject(rawResponse)
            ?: return ParseResult.Failure("未在响应中找到合法 JSON 对象", rawResponse)

        val obj = try {
            val element = json.parseToJsonElement(extracted)
            element as? JsonObject
                ?: return ParseResult.Failure("根节点必须是 JSON 对象", rawResponse)
        } catch (e: Exception) {
            return ParseResult.Failure("JSON 语法解析失败：${e.message}", rawResponse)
        }

        return try {
            val intent = decodeIntent(obj)
            ParseResult.Success(intent = intent, normalizedJson = extracted)
        } catch (e: IllegalArgumentException) {
            ParseResult.Failure("动作契约校验失败：${e.message}", rawResponse)
        }
    }

    /**
     * 将 [ActionIntent] 序列化为标准单动作 JSON 字符串。
     */
    fun toJson(intent: ActionIntent): String {
        val obj = buildJsonObject {
            when (intent) {
                is ActionIntent.Tap -> {
                    put("action", "tap")
                    intent.nodeIndex?.let { put("nodeIndex", it) }
                    intent.normalizedX?.let { put("normalizedX", it) }
                    intent.normalizedY?.let { put("normalizedY", it) }
                    put("reason", intent.reason)
                }
                is ActionIntent.LongPress -> {
                    put("action", "long_press")
                    intent.nodeIndex?.let { put("nodeIndex", it) }
                    intent.normalizedX?.let { put("normalizedX", it) }
                    intent.normalizedY?.let { put("normalizedY", it) }
                    put("durationMs", intent.durationMs)
                    put("reason", intent.reason)
                }
                is ActionIntent.Swipe -> {
                    put("action", "swipe")
                    intent.direction?.let { put("direction", it.name) }
                    intent.startX?.let { put("startX", it) }
                    intent.startY?.let { put("startY", it) }
                    intent.endX?.let { put("endX", it) }
                    intent.endY?.let { put("endY", it) }
                    put("durationMs", intent.durationMs)
                    put("reason", intent.reason)
                }
                is ActionIntent.InputText -> {
                    put("action", "input_text")
                    intent.nodeIndex?.let { put("nodeIndex", it) }
                    put("text", intent.text)
                    put("clearBeforeInput", intent.clearBeforeInput)
                    put("submitAfterInput", intent.submitAfterInput)
                    put("reason", intent.reason)
                }
                is ActionIntent.KeyEvent -> {
                    put("action", "key_event")
                    put("keyCode", intent.keyCode)
                    put("reason", intent.reason)
                }
                is ActionIntent.LaunchApp -> {
                    put("action", "launch_app")
                    put("packageName", intent.packageName)
                    put("reason", intent.reason)
                }
                is ActionIntent.Wait -> {
                    put("action", "wait")
                    put("durationMs", intent.durationMs)
                    put("reason", intent.reason)
                }
                is ActionIntent.InvokeTool -> {
                    put("action", "invoke_tool")
                    put("toolName", intent.toolName)
                    put("argumentsJson", intent.argumentsJson)
                    put("reason", intent.reason)
                }
                is ActionIntent.ClipboardOp -> {
                    put("action", "clipboard_op")
                    put("actionType", intent.action.name)
                    intent.text?.let { put("text", it) }
                    put("reason", intent.reason)
                }
                is ActionIntent.SystemAction -> {
                    put("action", "system_action")
                    put("systemAction", intent.action.name)
                    put("reason", intent.reason)
                }
                is ActionIntent.RequestVision -> {
                    put("action", "request_vision")
                    put("reason", intent.reason)
                }
                is ActionIntent.AskUserTakeover -> {
                    put("action", "ask_user_takeover")
                    put("prompt", intent.prompt)
                    put("reason", intent.reason)
                }
                is ActionIntent.Finish -> {
                    put("action", "finish")
                    put("summary", intent.summary)
                }
                is ActionIntent.Abort -> {
                    put("action", "abort")
                    put("reason", intent.reason)
                }
            }
        }
        return obj.toString()
    }

    private fun decodeIntent(obj: JsonObject): ActionIntent {
        val rawAction = obj.requireString("action")
        val normalizedAction = rawAction.trim().lowercase().replace("_", "").replace("-", "")

        return when (normalizedAction) {
            "tap" -> ActionIntent.Tap(
                nodeIndex = obj.optionalInt("nodeIndex"),
                normalizedX = obj.optionalFloat("normalizedX"),
                normalizedY = obj.optionalFloat("normalizedY"),
                reason = obj.requireString("reason")
            )
            "longpress" -> ActionIntent.LongPress(
                nodeIndex = obj.optionalInt("nodeIndex"),
                normalizedX = obj.optionalFloat("normalizedX"),
                normalizedY = obj.optionalFloat("normalizedY"),
                durationMs = obj.optionalLong("durationMs") ?: 600L,
                reason = obj.requireString("reason")
            )
            "swipe" -> ActionIntent.Swipe(
                direction = obj.optionalString("direction")?.let { parseEnum<SwipeDirection>(it, "direction") },
                startX = obj.optionalFloat("startX"),
                startY = obj.optionalFloat("startY"),
                endX = obj.optionalFloat("endX"),
                endY = obj.optionalFloat("endY"),
                durationMs = obj.optionalLong("durationMs") ?: 350L,
                reason = obj.requireString("reason")
            )
            "inputtext" -> ActionIntent.InputText(
                nodeIndex = obj.optionalInt("nodeIndex"),
                text = obj.requireStringAllowEmpty("text"),
                clearBeforeInput = obj.optionalBoolean("clearBeforeInput") ?: false,
                submitAfterInput = obj.optionalBoolean("submitAfterInput") ?: false,
                reason = obj.requireString("reason")
            )
            "keyevent" -> ActionIntent.KeyEvent(
                keyCode = obj.requireInt("keyCode"),
                reason = obj.requireString("reason")
            )
            "launchapp" -> ActionIntent.LaunchApp(
                packageName = obj.requireString("packageName"),
                reason = obj.requireString("reason")
            )
            "wait" -> ActionIntent.Wait(
                durationMs = obj.requireLong("durationMs"),
                reason = obj.requireString("reason")
            )
            "invoketool" -> ActionIntent.InvokeTool(
                toolName = obj.requireString("toolName"),
                argumentsJson = obj.optionalRawOrString("argumentsJson") ?: "{}",
                reason = obj.requireString("reason")
            )
            "clipboardop" -> {
                val actionRaw = obj.optionalString("actionType")
                    ?: obj.optionalString("op")
                    ?: throw IllegalArgumentException("clipboard_op 缺少 actionType 字段")
                ActionIntent.ClipboardOp(
                    action = parseEnum(actionRaw, "actionType"),
                    text = obj.optionalStringAllowEmpty("text"),
                    reason = obj.requireString("reason")
                )
            }
            "systemaction" -> {
                val actionRaw = obj.optionalString("systemAction")
                    ?: obj.optionalString("type")
                    ?: throw IllegalArgumentException("system_action 缺少 systemAction 字段")
                ActionIntent.SystemAction(
                    action = parseEnum(actionRaw, "systemAction"),
                    reason = obj.requireString("reason")
                )
            }
            "requestvision" -> ActionIntent.RequestVision(
                reason = obj.requireString("reason")
            )
            "askusertakeover" -> ActionIntent.AskUserTakeover(
                prompt = obj.requireString("prompt"),
                reason = obj.requireString("reason")
            )
            "finish" -> ActionIntent.Finish(
                summary = obj.requireString("summary")
            )
            "abort" -> ActionIntent.Abort(
                reason = obj.requireString("reason")
            )
            else -> throw IllegalArgumentException("不支持的 action 类型：$rawAction")
        }
    }

    private fun extractJsonObject(raw: String): String? {
        val trimmed = raw.trim()
        val fenceRegex = Regex("```(?:json)?\\s*([\\s\\S]*?)```", RegexOption.IGNORE_CASE)
        val candidateText = fenceRegex.find(trimmed)?.groupValues?.getOrNull(1)?.trim() ?: trimmed

        val start = candidateText.indexOf('{')
        if (start < 0) return null

        var depth = 0
        var inString = false
        var escaped = false

        for (i in start until candidateText.length) {
            val ch = candidateText[i]
            if (escaped) {
                escaped = false
                continue
            }
            if (ch == '\\' && inString) {
                escaped = true
                continue
            }
            if (ch == '"') {
                inString = !inString
                continue
            }
            if (!inString) {
                if (ch == '{') {
                    depth++
                } else if (ch == '}') {
                    depth--
                    if (depth == 0) {
                        return candidateText.substring(start, i + 1)
                    }
                }
            }
        }
        return null
    }

    private inline fun <reified T : Enum<T>> parseEnum(value: String, field: String): T {
        val normalized = value.trim().uppercase()
        return enumValues<T>().firstOrNull { it.name == normalized }
            ?: throw IllegalArgumentException("字段 $field 枚举值非法：$value")
    }

    private fun JsonObject.primitive(key: String): JsonPrimitive? {
        val el: JsonElement = this[key] ?: return null
        return el as? JsonPrimitive
    }

    private fun JsonObject.requireString(key: String): String {
        val p = primitive(key) ?: throw IllegalArgumentException("缺少字符串字段 $key")
        if (!p.isString) throw IllegalArgumentException("字段 $key 必须是字符串")
        return p.content
    }

    private fun JsonObject.requireStringAllowEmpty(key: String): String = requireString(key)

    private fun JsonObject.optionalString(key: String): String? {
        val p = primitive(key) ?: return null
        if (p.content == "null" && !p.isString) return null
        return p.content
    }

    private fun JsonObject.optionalStringAllowEmpty(key: String): String? = optionalString(key)

    private fun JsonObject.optionalRawOrString(key: String): String? {
        val el = this[key] ?: return null
        return when (el) {
            is JsonPrimitive -> if (el.content == "null" && !el.isString) null else el.content
            else -> el.toString()
        }
    }

    private fun JsonObject.requireInt(key: String): Int =
        optionalInt(key) ?: throw IllegalArgumentException("缺少整数字段 $key")

    private fun JsonObject.optionalInt(key: String): Int? {
        val p = primitive(key) ?: return null
        if (p.content == "null" && !p.isString) return null
        return p.intOrNull ?: throw IllegalArgumentException("字段 $key 必须是整数")
    }

    private fun JsonObject.requireLong(key: String): Long =
        optionalLong(key) ?: throw IllegalArgumentException("缺少长整数字段 $key")

    private fun JsonObject.optionalLong(key: String): Long? {
        val p = primitive(key) ?: return null
        if (p.content == "null" && !p.isString) return null
        return p.longOrNull ?: throw IllegalArgumentException("字段 $key 必须是长整数")
    }

    private fun JsonObject.optionalFloat(key: String): Float? {
        val p = primitive(key) ?: return null
        if (p.content == "null" && !p.isString) return null
        return p.floatOrNull ?: throw IllegalArgumentException("字段 $key 必须是浮点数")
    }

    private fun JsonObject.optionalBoolean(key: String): Boolean? {
        val p = primitive(key) ?: return null
        if (p.content == "null" && !p.isString) return null
        return p.booleanOrNull ?: throw IllegalArgumentException("字段 $key 必须是布尔值")
    }
}
