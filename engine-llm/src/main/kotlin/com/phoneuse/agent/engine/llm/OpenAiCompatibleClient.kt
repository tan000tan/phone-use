package com.phoneuse.agent.engine.llm

import com.phoneuse.agent.contract.ProviderConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/**
 * 大模型 HTTP 客户端抽象，供路由层与上层调度注入和离线测试桩替换。
 */
interface LlmClient {
    suspend fun listModels(provider: ProviderConfig): ModelsFetchResult
    suspend fun testConnection(provider: ProviderConfig, preferredModelId: String? = null): ConnectionTestResult
    suspend fun chatCompletion(provider: ProviderConfig, modelId: String, request: LlmChatRequest): LlmOutcome<LlmChatResponse>
    fun streamChatCompletion(provider: ProviderConfig, modelId: String, request: LlmChatRequest): Flow<LlmStreamEvent>
}

/**
 * 基于 OkHttp 的 OpenAI-Compatible 客户端实现。
 * 支持自定义 Header、动态超时、/models 拉取、非流式多模态视觉请求及 SSE 流式解析与取消断连。
 */
class OpenAiCompatibleClient(
    private val credentialVault: CredentialVault,
    private val baseHttpClient: OkHttpClient = defaultOkHttpClient(),
    private val json: Json = defaultJson(),
    private val clockMs: () -> Long = System::currentTimeMillis
) : LlmClient {

    private val sseParser = SseStreamParser(json)

    override suspend fun listModels(provider: ProviderConfig): ModelsFetchResult = withContext(Dispatchers.IO) {
        val startMs = clockMs()
        val prepared = prepareContext(provider, endpointResolver = BaseUrlNormalizer::modelsEndpoint)
        if (prepared is LlmOutcome.Failure) {
            return@withContext ModelsFetchResult(
                success = false,
                latencyMs = elapsedSince(startMs),
                error = prepared.error
            )
        }
        val ctx = (prepared as LlmOutcome.Success).value
        val request = buildBaseRequest(ctx.url, ctx.apiKey, provider).get().build()

        when (val exec = executeSimpleCall(ctx.httpClient, request, ctx.apiKey)) {
            is HttpExecutionResult.Failure -> ModelsFetchResult(
                success = false,
                latencyMs = elapsedSince(startMs),
                httpStatus = (exec.error as? LlmError.HttpError)?.statusCode,
                error = exec.error
            )
            is HttpExecutionResult.Success -> {
                val parsed = parseModelsPayload(exec.body, exec.statusCode)
                when (parsed) {
                    is LlmOutcome.Success -> ModelsFetchResult(
                        success = true,
                        models = parsed.value,
                        latencyMs = elapsedSince(startMs),
                        httpStatus = exec.statusCode
                    )
                    is LlmOutcome.Failure -> ModelsFetchResult(
                        success = false,
                        latencyMs = elapsedSince(startMs),
                        httpStatus = exec.statusCode,
                        error = parsed.error
                    )
                }
            }
        }
    }

    override suspend fun testConnection(
        provider: ProviderConfig,
        preferredModelId: String?
    ): ConnectionTestResult = withContext(Dispatchers.IO) {
        val modelsResult = listModels(provider)
        if (!modelsResult.success) {
            return@withContext ConnectionTestResult(
                success = false,
                latencyMs = modelsResult.latencyMs,
                httpStatus = modelsResult.httpStatus,
                error = modelsResult.error
            )
        }
        if (!preferredModelId.isNullOrBlank()) {
            val found = modelsResult.models.any { it.id == preferredModelId }
            if (!found && modelsResult.models.isNotEmpty()) {
                return@withContext ConnectionTestResult(
                    success = false,
                    latencyMs = modelsResult.latencyMs,
                    httpStatus = modelsResult.httpStatus,
                    matchedModelCount = modelsResult.models.size,
                    error = LlmError.InvalidConfig("Model '$preferredModelId' not found in /models list")
                )
            }
        }
        ConnectionTestResult(
            success = true,
            latencyMs = modelsResult.latencyMs,
            httpStatus = modelsResult.httpStatus,
            matchedModelCount = modelsResult.models.size
        )
    }

    override suspend fun chatCompletion(
        provider: ProviderConfig,
        modelId: String,
        request: LlmChatRequest
    ): LlmOutcome<LlmChatResponse> = withContext(Dispatchers.IO) {
        if (modelId.isBlank()) {
            return@withContext LlmOutcome.Failure(LlmError.InvalidConfig("modelId must not be blank"))
        }
        val startMs = clockMs()
        val prepared = prepareContext(provider, endpointResolver = BaseUrlNormalizer::chatCompletionsEndpoint)
        if (prepared is LlmOutcome.Failure) return@withContext prepared
        val ctx = (prepared as LlmOutcome.Success).value

        val bodyJson = buildChatPayload(modelId, request, stream = false)
        val httpRequest = buildBaseRequest(ctx.url, ctx.apiKey, provider)
            .post(bodyJson.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        when (val exec = executeSimpleCall(ctx.httpClient, httpRequest, ctx.apiKey)) {
            is HttpExecutionResult.Failure -> LlmOutcome.Failure(exec.error)
            is HttpExecutionResult.Success -> parseChatCompletionBody(
                rawBody = exec.body,
                fallbackModelId = modelId,
                latencyMs = elapsedSince(startMs)
            )
        }
    }

    override fun streamChatCompletion(
        provider: ProviderConfig,
        modelId: String,
        request: LlmChatRequest
    ): Flow<LlmStreamEvent> = channelFlow {
        if (modelId.isBlank()) {
            send(LlmStreamEvent.Failed(LlmError.InvalidConfig("modelId must not be blank")))
            return@channelFlow
        }
        val prepared = prepareContext(provider, endpointResolver = BaseUrlNormalizer::chatCompletionsEndpoint)
        if (prepared is LlmOutcome.Failure) {
            send(LlmStreamEvent.Failed(prepared.error))
            return@channelFlow
        }
        val ctx = (prepared as LlmOutcome.Success).value
        val bodyJson = buildChatPayload(modelId, request, stream = true)
        val httpRequest = buildBaseRequest(ctx.url, ctx.apiKey, provider)
            .header("Accept", "text/event-stream")
            .post(bodyJson.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        val call = ctx.httpClient.newCall(httpRequest)
        try {
            val response = executeCallAsync(call)
            response.use { resp ->
                if (!resp.isSuccessful) {
                    val rawErrorBody = resp.body?.string().orEmpty()
                    send(LlmStreamEvent.Failed(parseHttpError(resp.code, rawErrorBody, ctx.apiKey)))
                    return@channelFlow
                }
                val body = resp.body
                if (body == null) {
                    send(LlmStreamEvent.Failed(LlmError.ParseError("Empty response body on SSE stream")))
                    return@channelFlow
                }
                sseParser.parse(body.source()) { event ->
                    send(event)
                }
            }
        } catch (ce: CancellationException) {
            call.cancel()
            throw ce
        } catch (ioe: IOException) {
            if (call.isCanceled()) {
                throw CancellationException("SSE request cancelled", ioe)
            }
            send(LlmStreamEvent.Failed(mapNetworkError(ioe, ctx.apiKey)))
        }
    }.flowOn(Dispatchers.IO)

    private data class PreparedContext(
        val url: String,
        val apiKey: String,
        val httpClient: OkHttpClient
    )

    private suspend fun prepareContext(
        provider: ProviderConfig,
        endpointResolver: (String) -> BaseUrlNormalizer.UrlResult
    ): LlmOutcome<PreparedContext> {
        if (!provider.enabled) {
            return LlmOutcome.Failure(LlmError.InvalidConfig("Provider '${provider.id}' is disabled"))
        }
        val endpoint = when (val resolved = endpointResolver(provider.baseUrl)) {
            is BaseUrlNormalizer.UrlResult.Invalid -> return LlmOutcome.Failure(resolved.error)
            is BaseUrlNormalizer.UrlResult.Valid -> resolved.normalizedBaseUrl
        }
        val apiKey = credentialVault.getApiKey(provider.apiKeyAlias)
            ?: return LlmOutcome.Failure(
                LlmError.MissingCredential(
                    alias = provider.apiKeyAlias,
                    message = "Missing API key in CredentialVault for alias '${provider.apiKeyAlias}'"
                )
            )
        val client = baseHttpClient.newBuilder()
            .connectTimeout(provider.timeoutMs, TimeUnit.MILLISECONDS)
            .readTimeout(provider.timeoutMs, TimeUnit.MILLISECONDS)
            .writeTimeout(provider.timeoutMs, TimeUnit.MILLISECONDS)
            .callTimeout(provider.timeoutMs, TimeUnit.MILLISECONDS)
            .build()
        return LlmOutcome.Success(PreparedContext(endpoint, apiKey, client))
    }

    private fun buildBaseRequest(
        url: String,
        apiKey: String,
        provider: ProviderConfig
    ): Request.Builder {
        val builder = Request.Builder().url(url)
        provider.customHeaders.forEach { (k, v) ->
            builder.header(k, v)
        }
        // 确保凭据库密钥注入（若 customHeaders 未显式覆盖 Authorization）
        if (provider.customHeaders.keys.none { it.equals("Authorization", ignoreCase = true) }) {
            builder.header("Authorization", "Bearer $apiKey")
        }
        return builder
    }

    private fun buildChatPayload(
        modelId: String,
        request: LlmChatRequest,
        stream: Boolean
    ): String {
        val obj = buildJsonObject {
            put("model", modelId)
            put("stream", stream)
            put("messages", buildMessagesArray(request.messages))
            request.temperature?.let { put("temperature", it) }
            request.maxTokens?.let { put("max_tokens", it) }
            if (request.responseFormatJson) {
                put("response_format", buildJsonObject { put("type", "json_object") })
            }
            request.extraParams.forEach { (k, v) -> put(k, v) }
        }
        return json.encodeToString(obj)
    }

    private fun buildMessagesArray(messages: List<ChatMessage>): JsonArray = buildJsonArray {
        messages.forEach { msg ->
            add(
                buildJsonObject {
                    put("role", msg.role.wireValue)
                    val allText = msg.parts.isNotEmpty() && msg.parts.all { it is ChatContentPart.Text }
                    if (allText) {
                        val merged = msg.parts.joinToString("\n") { (it as ChatContentPart.Text).text }
                        put("content", merged)
                    } else {
                        put("content", buildContentPartsArray(msg.parts))
                    }
                }
            )
        }
    }

    private fun buildContentPartsArray(parts: List<ChatContentPart>): JsonArray = buildJsonArray {
        parts.forEach { part ->
            when (part) {
                is ChatContentPart.Text -> add(
                    buildJsonObject {
                        put("type", "text")
                        put("text", part.text)
                    }
                )
                is ChatContentPart.ImageBase64 -> add(
                    buildJsonObject {
                        put("type", "image_url")
                        put(
                            "image_url",
                            buildJsonObject {
                                put("url", part.toDataUrl())
                                put("detail", part.detail)
                            }
                        )
                    }
                )
                is ChatContentPart.ImageUrl -> add(
                    buildJsonObject {
                        put("type", "image_url")
                        put(
                            "image_url",
                            buildJsonObject {
                                put("url", part.url)
                                put("detail", part.detail)
                            }
                        )
                    }
                )
            }
        }
    }

    private sealed interface HttpExecutionResult {
        data class Success(val statusCode: Int, val body: String) : HttpExecutionResult
        data class Failure(val error: LlmError) : HttpExecutionResult
    }

    private suspend fun executeSimpleCall(
        httpClient: OkHttpClient,
        request: Request,
        secretToRedact: String
    ): HttpExecutionResult = withContext(Dispatchers.IO) {
        val call = httpClient.newCall(request)
        try {
            val response = executeCallAsync(call)
            response.use { resp ->
                val bodyString = resp.body?.string().orEmpty()
                if (resp.isSuccessful) {
                    HttpExecutionResult.Success(resp.code, bodyString)
                } else {
                    HttpExecutionResult.Failure(parseHttpError(resp.code, bodyString, secretToRedact))
                }
            }
        } catch (ce: CancellationException) {
            call.cancel()
            throw ce
        } catch (ioe: IOException) {
            HttpExecutionResult.Failure(mapNetworkError(ioe, secretToRedact))
        }
    }

    private suspend fun executeCallAsync(call: Call): Response =
        suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation {
                call.cancel()
            }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) {
                        continuation.resumeWith(Result.failure(e))
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    if (continuation.isActive) {
                        continuation.resume(response)
                    } else {
                        response.close()
                    }
                }
            })
        }

    private fun parseModelsPayload(rawBody: String, statusCode: Int): LlmOutcome<List<RemoteModelInfo>> {
        val root = runCatching { json.parseToJsonElement(rawBody).jsonObject }.getOrElse { ex ->
            return LlmOutcome.Failure(
                LlmError.ParseError(
                    message = "Failed to parse /models response (HTTP $statusCode): ${ex.message}",
                    rawPayload = rawBody
                )
            )
        }
        val dataArray = root["data"]?.let { it as? JsonArray } ?: return LlmOutcome.Failure(
            LlmError.ParseError("Missing 'data' array in /models response", rawBody)
        )
        val models = dataArray.mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val id = obj["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            RemoteModelInfo(
                id = id,
                ownedBy = obj["owned_by"]?.jsonPrimitive?.contentOrNull,
                created = obj["created"]?.jsonPrimitive?.longOrNull
            )
        }
        return LlmOutcome.Success(models)
    }

    private fun parseChatCompletionBody(
        rawBody: String,
        fallbackModelId: String,
        latencyMs: Long
    ): LlmOutcome<LlmChatResponse> {
        val root = runCatching { json.parseToJsonElement(rawBody).jsonObject }.getOrElse { ex ->
            return LlmOutcome.Failure(
                LlmError.ParseError("Failed to parse chat completion JSON: ${ex.message}", rawBody)
            )
        }
        val choices = root["choices"]?.let { it as? JsonArray }
        val firstChoice = choices?.firstOrNull()?.let { it as? JsonObject }
            ?: return LlmOutcome.Failure(LlmError.ParseError("Missing choices[0] in response", rawBody))
        val messageObj = firstChoice["message"]?.let { it as? JsonObject }
            ?: return LlmOutcome.Failure(LlmError.ParseError("Missing choices[0].message in response", rawBody))

        val content = extractMessageContent(messageObj["content"])
        val reasoning = messageObj["reasoning_content"]?.jsonPrimitive?.contentOrNull
        val finishReason = firstChoice["finish_reason"]?.jsonPrimitive?.contentOrNull
        val modelUsed = root["model"]?.jsonPrimitive?.contentOrNull ?: fallbackModelId
        val usage = root["usage"]?.let { it as? JsonObject }?.let(SseStreamParser::parseUsageObject)

        return LlmOutcome.Success(
            LlmChatResponse(
                modelUsed = modelUsed,
                content = content,
                reasoningContent = reasoning,
                finishReason = finishReason,
                usage = usage,
                latencyMs = latencyMs
            )
        )
    }

    private fun extractMessageContent(element: kotlinx.serialization.json.JsonElement?): String {
        if (element == null) return ""
        return when (element) {
            is JsonPrimitive -> element.contentOrNull.orEmpty()
            is JsonArray -> element.mapNotNull { part ->
                (part as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNull
            }.joinToString("")
            else -> ""
        }
    }

    private fun parseHttpError(statusCode: Int, rawBody: String, secretToRedact: String): LlmError.HttpError {
        val sanitizedBody = ApiKeyMasker.redactSensitiveText(rawBody, listOf(secretToRedact))
        val parsedError = runCatching {
            json.parseToJsonElement(sanitizedBody).jsonObject["error"] as? JsonObject
        }.getOrNull()

        val message = parsedError?.get("message")?.jsonPrimitive?.contentOrNull
            ?: sanitizedBody.ifBlank { "HTTP $statusCode" }
        val type = parsedError?.get("type")?.jsonPrimitive?.contentOrNull
        val code = parsedError?.get("code")?.jsonPrimitive?.contentOrNull
        return LlmError.HttpError(
            statusCode = statusCode,
            errorType = type,
            errorCode = code,
            message = message,
            rawBody = sanitizedBody
        )
    }

    private fun mapNetworkError(ioe: IOException, secretToRedact: String): LlmError.NetworkError {
        val isTimeout = ioe is SocketTimeoutException || ioe is InterruptedIOException ||
            (ioe.message?.contains("timeout", ignoreCase = true) == true)
        val msg = ApiKeyMasker.redactSensitiveText(
            ioe.message ?: ioe::class.java.simpleName,
            listOf(secretToRedact)
        )
        return LlmError.NetworkError(
            isTimeout = isTimeout,
            causeName = ioe::class.java.simpleName,
            message = msg
        )
    }

    private fun elapsedSince(startMs: Long): Long = (clockMs() - startMs).coerceAtLeast(0L)

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun defaultOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .retryOnConnectionFailure(false)
            .build()

        fun defaultJson(): Json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    }
}
