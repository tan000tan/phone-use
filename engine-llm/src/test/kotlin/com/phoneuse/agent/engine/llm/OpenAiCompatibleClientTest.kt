package com.phoneuse.agent.engine.llm

import com.phoneuse.agent.contract.ProviderConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CountDownLatch

class OpenAiCompatibleClientTest {

    private lateinit var server: LocalMockHttpServer
    private lateinit var vault: TinkCredentialVault
    private lateinit var client: OpenAiCompatibleClient

    @Before
    fun setUp() {
        server = LocalMockHttpServer()
        vault = TinkCredentialVault(InMemoryKeysetStorageBackend())
        client = OpenAiCompatibleClient(vault)
    }

    @After
    fun tearDown() {
        server.close()
    }

    private suspend fun createProvider(
        baseUrl: String = server.url(),
        alias: String = "mock_key",
        customHeaders: Map<String, String> = mapOf("X-Custom-Client" to "phone-use-test"),
        timeoutMs: Long = 5_000L
    ): ProviderConfig {
        vault.putApiKey(alias, "sk-mock-secret-123456")
        return ProviderConfig(
            id = "p-mock",
            name = "Mock Provider",
            baseUrl = baseUrl,
            apiKeyAlias = alias,
            customHeaders = customHeaders,
            timeoutMs = timeoutMs
        )
    }

    @Test
    fun listModelsAndTestConnectionSuccessAndStructuredErrors() = runTest {
        val provider = createProvider()
        server.enqueueJson(
            statusCode = 200,
            body = """
                {
                  "object": "list",
                  "data": [
                    {"id": "deepseek-chat", "owned_by": "deepseek", "created": 1700000001},
                    {"id": "deepseek-reasoner", "owned_by": "deepseek", "created": 1700000002}
                  ]
                }
            """.trimIndent(),
            delayMs = 15L
        )

        val modelsResult = client.listModels(provider)
        assertTrue(modelsResult.success)
        assertEquals(200, modelsResult.httpStatus)
        assertEquals(2, modelsResult.models.size)
        assertEquals("deepseek-chat", modelsResult.models[0].id)
        assertTrue(modelsResult.latencyMs >= 0L)

        val req = server.recordedRequests.last()
        assertEquals("/v1/models", req.path)
        assertEquals("Bearer sk-mock-secret-123456", req.headers["Authorization"]?.firstOrNull())
        assertEquals("phone-use-test", req.headers["X-Custom-Client"]?.firstOrNull())

        // 连通性测试：401 返回结构化 HttpError 且不泄漏明文 Key
        server.enqueueJson(
            statusCode = 401,
            body = """{"error":{"message":"Invalid API key","type":"auth_error","code":"invalid_api_key"}}"""
        )
        val connError = client.testConnection(provider)
        assertFalse(connError.success)
        assertEquals(401, connError.httpStatus)
        val err = connError.error as LlmError.HttpError
        assertEquals(401, err.statusCode)
        assertEquals("invalid_api_key", err.errorCode)
        assertFalse(err.toString().contains("sk-mock-secret-123456"))
    }

    @Test
    fun chatCompletionSupportsMultimodalVisionBase64Payload() = runTest {
        val provider = createProvider(baseUrl = server.url("/api/v3#"))
        server.enqueueJson(
            statusCode = 200,
            body = """
                {
                  "id": "chatcmpl-1",
                  "model": "qwen-vl-max",
                  "choices": [
                    {
                      "index": 0,
                      "message": {
                        "role": "assistant",
                        "content": "{\"action\":\"tap\",\"nodeIndex\":3}",
                        "reasoning_content": "先观察按钮编号 3"
                      },
                      "finish_reason": "stop"
                    }
                  ],
                  "usage": {
                    "prompt_tokens": 120,
                    "completion_tokens": 18,
                    "total_tokens": 138
                  }
                }
            """.trimIndent()
        )

        val request = LlmChatRequest(
            messages = listOf(
                ChatMessage.text(ChatRole.SYSTEM, "你是手机操控助手"),
                ChatMessage.visionUser(
                    text = "点击提交按钮",
                    imageBase64 = "iVBORw0KGgoAAAANSUhEUg==",
                    mimeType = "image/png",
                    detail = "high"
                )
            ),
            temperature = 0.2,
            maxTokens = 512,
            responseFormatJson = true
        )

        val outcome = client.chatCompletion(provider, "qwen-vl-max", request)
        assertTrue(outcome is LlmOutcome.Success)
        val response = (outcome as LlmOutcome.Success).value
        assertEquals("""{"action":"tap","nodeIndex":3}""", response.content)
        assertEquals("先观察按钮编号 3", response.reasoningContent)
        assertEquals("stop", response.finishReason)
        assertEquals(138, response.usage?.totalTokens)

        // 核验请求路径与多模态 JSON 结构
        val recorded = server.recordedRequests.last()
        assertEquals("/api/v3/chat/completions", recorded.path)
        val jsonBody = Json.parseToJsonElement(recorded.body).jsonObject
        assertEquals("qwen-vl-max", jsonBody["model"]?.jsonPrimitive?.content)
        assertEquals(false, jsonBody["stream"]?.jsonPrimitive?.content?.toBoolean())
        val userMsg = jsonBody["messages"]!!.jsonArray[1].jsonObject
        val parts = userMsg["content"]!!.jsonArray
        assertEquals("text", parts[0].jsonObject["type"]?.jsonPrimitive?.content)
        val imagePart = parts[1].jsonObject
        assertEquals("image_url", imagePart["type"]?.jsonPrimitive?.content)
        assertEquals(
            "data:image/png;base64,iVBORw0KGgoAAAANSUhEUg==",
            imagePart["image_url"]?.jsonObject?.get("url")?.jsonPrimitive?.content
        )
        assertEquals("high", imagePart["image_url"]?.jsonObject?.get("detail")?.jsonPrimitive?.content)
    }

    @Test
    fun streamChatCompletionParsesContentReasoningUsageAndDone() = runTest {
        val provider = createProvider()
        server.enqueueSseChunks(
            chunks = listOf(
                ": keep-alive\n\n",
                "data: {\"choices\":[{\"delta\":{\"reasoning_content\":\"思考中\"},\"finish_reason\":null}]}\n\n",
                "data: {\"choices\":[{\"delta\":{\"content\":\"你好\"},\"finish_reason\":null}]}\n",
                "\n",
                "data: {\"choices\":[{\"delta\":{\"content\":\"，世界\"},\"finish_reason\":\"stop\"}],\"usage\":{\"prompt_tokens\":10,\"completion_tokens\":5,\"total_tokens\":15}}\n\n",
                "data: [DONE]\n\n"
            ),
            chunkDelayMs = 5L
        )

        val events = client.streamChatCompletion(
            provider = provider,
            modelId = "deepseek-reasoner",
            request = LlmChatRequest(messages = listOf(ChatMessage.text(ChatRole.USER, "打招呼")))
        ).toList()

        assertTrue(events.any { it == LlmStreamEvent.ReasoningDelta("思考中") })
        assertTrue(events.any { it == LlmStreamEvent.ContentDelta("你好") })
        assertTrue(events.any { it == LlmStreamEvent.ContentDelta("，世界") })
        assertTrue(events.any { it == LlmStreamEvent.Usage(LlmUsage(10, 5, 15)) })
        val completed = events.last() as LlmStreamEvent.Completed
        assertEquals("你好，世界", completed.fullContent)
        assertEquals("思考中", completed.fullReasoningContent)
        assertEquals("stop", completed.finishReason)
        assertEquals(15, completed.usage?.totalTokens)
    }

    @Test
    fun coroutineCancellationAbortsUnderlyingSseCallImmediately() = runBlocking {
        val provider = createProvider(timeoutMs = 15_000L)
        val disconnected = CompletableDeferred<Unit>()
        val blockSecondChunkLatch = CountDownLatch(1)

        server.enqueueSseChunks(
            chunks = listOf(
                "data: {\"choices\":[{\"delta\":{\"content\":\"第一段\"},\"finish_reason\":null}]}\n\n",
                "data: {\"choices\":[{\"delta\":{\"content\":\"第二段\"},\"finish_reason\":\"stop\"}]}\n\n",
                "data: [DONE]\n\n"
            ),
            beforeChunkLatch = blockSecondChunkLatch,
            onClientDisconnected = { disconnected.complete(Unit) }
        )

        val collected = mutableListOf<LlmStreamEvent>()
        val firstChunkReceived = CompletableDeferred<Unit>()
        val job = launch(Dispatchers.Default) {
            client.streamChatCompletion(
                provider = provider,
                modelId = "deepseek-chat",
                request = LlmChatRequest(messages = listOf(ChatMessage.text(ChatRole.USER, "stream")))
            ).collect { event ->
                collected.add(event)
                if (event is LlmStreamEvent.ContentDelta) {
                    firstChunkReceived.complete(Unit)
                }
            }
        }

        withTimeout(3_000L) {
            firstChunkReceived.await()
        }
        job.cancelAndJoin()
        blockSecondChunkLatch.countDown()

        withTimeout(3_000L) {
            disconnected.await()
        }
        assertEquals(listOf(LlmStreamEvent.ContentDelta("第一段")), collected)
    }

    @Test
    fun pureTextPlannerRequestUsesStringContentForDeepSeekCompatibility() = runTest {
        val provider = createProvider()
        server.enqueueJson(
            statusCode = 200,
            body = """
                {
                  "id": "chatcmpl-ds-1",
                  "model": "deepseek-chat",
                  "choices": [
                    {
                      "index": 0,
                      "message": {
                        "role": "assistant",
                        "content": "{\"action\":\"launch_app\",\"packageName\":\"微信\",\"reason\":\"打开微信\"}"
                      },
                      "finish_reason": "stop"
                    }
                  ]
                }
            """.trimIndent()
        )

        val request = LlmChatRequest(
            messages = listOf(
                ChatMessage.text(ChatRole.SYSTEM, "输出合法 JSON 动作"),
                ChatMessage(
                    role = ChatRole.USER,
                    parts = listOf(
                        ChatContentPart.Text("任务目标：打开微信"),
                        ChatContentPart.Text("当前界面：桌面")
                    )
                )
            ),
            responseFormatJson = true
        )
        val outcome = client.chatCompletion(provider, "deepseek-chat", request)
        assertTrue(outcome is LlmOutcome.Success)

        val sentJson = Json.parseToJsonElement(server.recordedRequests.last().body).jsonObject
        assertEquals("deepseek-chat", sentJson["model"]?.jsonPrimitive?.content)
        val messages = sentJson["messages"]!!.jsonArray
        // 纯文本消息必须序列化为标准字符串 content，严禁发数组导致部分纯文本模型返回 400
        assertTrue(messages[0].jsonObject["content"] is kotlinx.serialization.json.JsonPrimitive)
        assertTrue(messages[1].jsonObject["content"] is kotlinx.serialization.json.JsonPrimitive)
        assertTrue(messages[1].jsonObject["content"]!!.jsonPrimitive.content.contains("打开微信"))
    }
}
