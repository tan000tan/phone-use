package com.phoneuse.agent.engine.llm

import com.phoneuse.agent.contract.ModelProfile
import com.phoneuse.agent.contract.ModelRole
import com.phoneuse.agent.contract.ProviderConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CountDownLatch

class ModelRouterFallbackTest {

    private lateinit var primaryServer: LocalMockHttpServer
    private lateinit var backupServer: LocalMockHttpServer
    private lateinit var vault: TinkCredentialVault
    private lateinit var router: ModelRouter

    @Before
    fun setUp() {
        primaryServer = LocalMockHttpServer()
        backupServer = LocalMockHttpServer()
        vault = TinkCredentialVault(InMemoryKeysetStorageBackend())
        router = ModelRouter(OpenAiCompatibleClient(vault))
    }

    @After
    fun tearDown() {
        primaryServer.close()
        backupServer.close()
    }

    private suspend fun setupProviders(): List<ProviderConfig> {
        vault.putApiKey("k_primary", "sk-primary-1111")
        vault.putApiKey("k_backup", "sk-backup-2222")
        return listOf(
            ProviderConfig(
                id = "p-primary",
                name = "Primary",
                baseUrl = primaryServer.url(),
                apiKeyAlias = "k_primary",
                timeoutMs = 1_500L
            ),
            ProviderConfig(
                id = "p-backup",
                name = "Backup",
                baseUrl = backupServer.url(),
                apiKeyAlias = "k_backup",
                timeoutMs = 3_000L
            )
        )
    }

    @Test
    fun routesByRolePriorityAndFallsBackFastToPlanner() = runTest {
        val providers = setupProviders()
        val profiles = listOf(
            ModelProfile(
                id = "planner-low",
                providerId = "p-backup",
                modelId = "backup-chat",
                role = ModelRole.PLANNER,
                priority = 1
            ),
            ModelProfile(
                id = "planner-high",
                providerId = "p-primary",
                modelId = "primary-chat",
                role = ModelRole.PLANNER,
                priority = 10
            )
        )

        primaryServer.enqueueJson(
            statusCode = 200,
            body = """{"choices":[{"message":{"content":"来自高优先级规划模型"},"finish_reason":"stop"}]}"""
        )

        // FAST 未配置时自动回落到 PLANNER（且选 priority 更高的 planner-high）
        val outcome = router.chat(
            role = ModelRole.FAST,
            request = LlmChatRequest(messages = listOf(ChatMessage.text(ChatRole.USER, "摘要"))),
            profiles = profiles,
            providers = providers
        )
        assertTrue(outcome is LlmOutcome.Success)
        val result = (outcome as LlmOutcome.Success).value
        assertEquals("planner-high", result.selectedProfile.id)
        assertFalse(result.fallbackUsed)
        assertEquals("来自高优先级规划模型", result.response.content)
    }

    @Test
    fun fallsBackOn429And503AndTimeoutButNotOn401() = runTest {
        val providers = setupProviders()
        val profiles = listOf(
            ModelProfile(
                id = "planner-main",
                providerId = "p-primary",
                modelId = "primary-chat",
                role = ModelRole.PLANNER,
                priority = 10,
                fallbackModelId = "planner-backup"
            ),
            ModelProfile(
                id = "planner-backup",
                providerId = "p-backup",
                modelId = "backup-chat",
                role = ModelRole.PLANNER,
                priority = 1
            )
        )

        // 场景 1：429 限流 -> 自动降级到 backup
        primaryServer.enqueueJson(429, """{"error":{"message":"Rate limit exceeded"}}""")
        backupServer.enqueueJson(
            200,
            """{"choices":[{"message":{"content":"备用模型接管成功"},"finish_reason":"stop"}]}"""
        )

        val rateLimitOutcome = router.chat(
            role = ModelRole.PLANNER,
            request = LlmChatRequest(messages = listOf(ChatMessage.text(ChatRole.USER, "hello"))),
            profiles = profiles,
            providers = providers
        )
        assertTrue(rateLimitOutcome is LlmOutcome.Success)
        val routed = (rateLimitOutcome as LlmOutcome.Success).value
        assertTrue(routed.fallbackUsed)
        assertEquals("planner-backup", routed.selectedProfile.id)
        assertEquals(1, routed.attempts.size)
        assertEquals(429, (routed.attempts[0].error as LlmError.HttpError).statusCode)

        // 场景 2：主模型超时（delayMs > timeoutMs）-> 自动降级到 backup
        val shortTimeoutProviders = providers.map {
            if (it.id == "p-primary") it.copy(timeoutMs = 150L) else it
        }
        primaryServer.enqueueJson(
            statusCode = 200,
            body = """{"choices":[{"message":{"content":"太慢了"},"finish_reason":"stop"}]}""",
            delayMs = 600L
        )
        backupServer.enqueueJson(
            statusCode = 200,
            body = """{"choices":[{"message":{"content":"超时降级成功"},"finish_reason":"stop"}]}"""
        )
        val timeoutOutcome = router.chat(
            role = ModelRole.PLANNER,
            request = LlmChatRequest(messages = listOf(ChatMessage.text(ChatRole.USER, "timeout"))),
            profiles = profiles,
            providers = shortTimeoutProviders
        )
        assertTrue(timeoutOutcome is LlmOutcome.Success)
        val timeoutRouted = (timeoutOutcome as LlmOutcome.Success).value
        assertTrue(timeoutRouted.fallbackUsed)
        assertEquals("planner-backup", timeoutRouted.selectedProfile.id)
        assertTrue((timeoutRouted.attempts[0].error as LlmError.NetworkError).isTimeout)

        // 场景 3：401 未授权 -> 严禁降级，直接返回错误
        primaryServer.enqueueJson(401, """{"error":{"message":"Unauthorized"}}""")
        val authOutcome = router.chat(
            role = ModelRole.PLANNER,
            request = LlmChatRequest(messages = listOf(ChatMessage.text(ChatRole.USER, "hello"))),
            profiles = profiles,
            providers = providers
        )
        assertTrue(authOutcome is LlmOutcome.Failure)
        val failure = (authOutcome as LlmOutcome.Failure).error as LlmError.HttpError
        assertEquals(401, failure.statusCode)
        assertEquals(2, backupServer.recordedRequests.size) // backup 未因 401 再次被调用
    }

    @Test
    fun streamFallbackWorksBeforeFirstContentDeltaAndStopsOnCancellation() = runBlocking {
        val providers = setupProviders()
        val profiles = listOf(
            ModelProfile(
                id = "vision-main",
                providerId = "p-primary",
                modelId = "vl-main",
                role = ModelRole.VISION,
                supportsVision = true,
                priority = 10,
                fallbackModelId = "vision-backup"
            ),
            ModelProfile(
                id = "vision-backup",
                providerId = "p-backup",
                modelId = "vl-backup",
                role = ModelRole.VISION,
                supportsVision = true,
                priority = 1
            )
        )

        // 主模型直接返回 503，备用模型正常流式输出
        primaryServer.enqueueJson(503, """{"error":{"message":"Service unavailable"}}""")
        backupServer.enqueueSseChunks(
            chunks = listOf(
                "data: {\"choices\":[{\"delta\":{\"content\":\"备用流\"},\"finish_reason\":\"stop\"}]}\n\n",
                "data: [DONE]\n\n"
            )
        )

        val streamEvents = router.streamChat(
            role = ModelRole.VISION,
            request = LlmChatRequest(messages = listOf(ChatMessage.text(ChatRole.USER, "看图"))),
            profiles = profiles,
            providers = providers
        ).toList()

        val routeEvents = streamEvents.filterIsInstance<RoutedStreamEvent.RouteSelected>()
        assertEquals(2, routeEvents.size)
        assertFalse(routeEvents[0].isFallback)
        assertTrue(routeEvents[1].isFallback)
        assertEquals("vision-backup", routeEvents[1].profile.id)
        assertTrue(
            streamEvents.any {
                it is RoutedStreamEvent.StreamEvent && it.event == LlmStreamEvent.ContentDelta("备用流")
            }
        )

        // 协程取消时绝不触发 fallback
        val gate = CountDownLatch(1)
        val enteredStream = CompletableDeferred<Unit>()
        primaryServer.enqueueSseChunks(
            chunks = listOf(
                "data: {\"choices\":[{\"delta\":{\"reasoning_content\":\"正在思考\"},\"finish_reason\":null}]}\n\n",
                "data: {\"choices\":[{\"delta\":{\"content\":\"不应到达\"},\"finish_reason\":\"stop\"}]}\n\n"
            ),
            beforeChunkLatch = gate
        )
        var cancellationCaught = false
        val job = launch(Dispatchers.Default) {
            try {
                router.streamChat(
                    role = ModelRole.VISION,
                    request = LlmChatRequest(messages = listOf(ChatMessage.text(ChatRole.USER, "cancel"))),
                    profiles = profiles,
                    providers = providers
                ).collect { ev ->
                    if (ev is RoutedStreamEvent.StreamEvent && ev.event is LlmStreamEvent.ReasoningDelta) {
                        enteredStream.complete(Unit)
                    }
                }
            } catch (_: CancellationException) {
                cancellationCaught = true
            }
        }
        withTimeout(3_000L) {
            enteredStream.await()
        }
        job.cancelAndJoin()
        gate.countDown()
        assertTrue(cancellationCaught)
        // backupServer 仍只有之前那 1 次请求，取消未触发降级
        assertEquals(1, backupServer.recordedRequests.size)
    }

    @Test
    fun fallbackCycleDetectionPreventsInfiniteLoops() = runTest {
        val providers = setupProviders()
        val profiles = listOf(
            ModelProfile(
                id = "m-a",
                providerId = "p-primary",
                modelId = "model-a",
                role = ModelRole.PLANNER,
                priority = 10,
                fallbackModelId = "m-b"
            ),
            ModelProfile(
                id = "m-b",
                providerId = "p-backup",
                modelId = "model-b",
                role = ModelRole.PLANNER,
                priority = 5,
                fallbackModelId = "m-a"
            )
        )
        primaryServer.enqueueJson(502, """{"error":{"message":"Bad gateway A"}}""")
        backupServer.enqueueJson(502, """{"error":{"message":"Bad gateway B"}}""")

        val outcome = router.chat(
            role = ModelRole.PLANNER,
            request = LlmChatRequest(messages = listOf(ChatMessage.text(ChatRole.USER, "loop"))),
            profiles = profiles,
            providers = providers
        )
        assertTrue(outcome is LlmOutcome.Failure)
        assertEquals(1, primaryServer.recordedRequests.size)
        assertEquals(1, backupServer.recordedRequests.size)
    }
}
