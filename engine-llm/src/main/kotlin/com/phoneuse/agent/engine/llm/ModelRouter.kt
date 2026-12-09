package com.phoneuse.agent.engine.llm

import com.phoneuse.agent.contract.ModelProfile
import com.phoneuse.agent.contract.ModelRole
import com.phoneuse.agent.contract.ProviderConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * 降级尝试失败记录。
 */
data class FallbackAttempt(
    val modelProfileId: String,
    val modelId: String,
    val providerId: String,
    val error: LlmError
)

/**
 * 路由层非流式对话结果，包含实际选用的模型配置及降级轨迹。
 */
data class RoutedChatResult(
    val response: LlmChatResponse,
    val selectedProfile: ModelProfile,
    val fallbackUsed: Boolean,
    val attempts: List<FallbackAttempt>
)

/**
 * 路由层流式输出事件，显式暴露当前路由选择与是否触发降级。
 */
sealed interface RoutedStreamEvent {
    data class RouteSelected(
        val profile: ModelProfile,
        val isFallback: Boolean,
        val priorFailures: List<FallbackAttempt>
    ) : RoutedStreamEvent

    data class StreamEvent(val event: LlmStreamEvent) : RoutedStreamEvent
}

/**
 * 多模型角色路由与 Smart Fallback 调度器。
 * - 按 [ModelProfile.priority] 降序优先选择高优先级模型；
 * - [ModelRole.FAST] 未配置可用模型时自动回落至 [ModelRole.PLANNER]；
 * - 遇到可恢复网络/超时/408/429/5xx 错误时沿 [ModelProfile.fallbackModelId] 自动切换，并检测环路。
 */
class ModelRouter(
    private val llmClient: LlmClient
) {

    fun resolveCandidates(
        role: ModelRole,
        profiles: List<ModelProfile>,
        providersById: Map<String, ProviderConfig>
    ): List<ModelProfile> {
        fun findEnabledForRole(targetRole: ModelRole): List<ModelProfile> =
            profiles
                .filter { profile ->
                    profile.role == targetRole && providersById[profile.providerId]?.enabled == true
                }
                .sortedByDescending { it.priority }

        val direct = findEnabledForRole(role)
        if (direct.isNotEmpty()) return direct
        if (role == ModelRole.FAST) {
            return findEnabledForRole(ModelRole.PLANNER)
        }
        return emptyList()
    }

    suspend fun chat(
        role: ModelRole,
        request: LlmChatRequest,
        profiles: List<ModelProfile>,
        providers: List<ProviderConfig>
    ): LlmOutcome<RoutedChatResult> {
        val providersById = providers.associateBy { it.id }
        val profilesById = profiles.associateBy { it.id }
        val candidates = resolveCandidates(role, profiles, providersById)
        val initial = candidates.firstOrNull()
            ?: return LlmOutcome.Failure(
                LlmError.NoRouteAvailable(role, "No enabled ModelProfile found for role $role")
            )

        val attempts = mutableListOf<FallbackAttempt>()
        val visitedIds = mutableSetOf<String>()
        var current: ModelProfile? = initial
        var lastError: LlmError? = null

        while (current != null) {
            if (!visitedIds.add(current.id)) {
                break
            }
            val provider = providersById[current.providerId]
            if (provider == null || !provider.enabled) {
                val err = LlmError.InvalidConfig(
                    "Provider '${current.providerId}' missing or disabled for profile '${current.id}'"
                )
                attempts.add(FallbackAttempt(current.id, current.modelId, current.providerId, err))
                lastError = err
                current = nextFallback(current, profilesById, visitedIds)
                continue
            }

            when (val outcome = llmClient.chatCompletion(provider, current.modelId, request)) {
                is LlmOutcome.Success -> {
                    return LlmOutcome.Success(
                        RoutedChatResult(
                            response = outcome.value,
                            selectedProfile = current,
                            fallbackUsed = attempts.isNotEmpty(),
                            attempts = attempts.toList()
                        )
                    )
                }
                is LlmOutcome.Failure -> {
                    val err = outcome.error
                    attempts.add(FallbackAttempt(current.id, current.modelId, current.providerId, err))
                    lastError = err
                    if (!isRetryableForFallback(err)) {
                        return LlmOutcome.Failure(err)
                    }
                    current = nextFallback(current, profilesById, visitedIds)
                }
            }
        }

        return LlmOutcome.Failure(
            lastError ?: LlmError.NoRouteAvailable(role, "All candidate routes exhausted for role $role")
        )
    }

    fun streamChat(
        role: ModelRole,
        request: LlmChatRequest,
        profiles: List<ModelProfile>,
        providers: List<ProviderConfig>
    ): Flow<RoutedStreamEvent> = flow {
        val providersById = providers.associateBy { it.id }
        val profilesById = profiles.associateBy { it.id }
        val candidates = resolveCandidates(role, profiles, providersById)
        val initial = candidates.firstOrNull()
        if (initial == null) {
            emit(
                RoutedStreamEvent.StreamEvent(
                    LlmStreamEvent.Failed(
                        LlmError.NoRouteAvailable(role, "No enabled ModelProfile found for role $role")
                    )
                )
            )
            return@flow
        }

        val attempts = mutableListOf<FallbackAttempt>()
        val visitedIds = mutableSetOf<String>()
        var current: ModelProfile? = initial

        while (current != null) {
            if (!visitedIds.add(current.id)) break
            val provider = providersById[current.providerId]
            if (provider == null || !provider.enabled) {
                val err = LlmError.InvalidConfig(
                    "Provider '${current.providerId}' missing or disabled for profile '${current.id}'"
                )
                attempts.add(FallbackAttempt(current.id, current.modelId, current.providerId, err))
                val next = nextFallback(current, profilesById, visitedIds)
                if (next == null) {
                    emit(RoutedStreamEvent.StreamEvent(LlmStreamEvent.Failed(err)))
                    return@flow
                }
                current = next
                continue
            }

            emit(
                RoutedStreamEvent.RouteSelected(
                    profile = current,
                    isFallback = attempts.isNotEmpty(),
                    priorFailures = attempts.toList()
                )
            )

            var emittedContentDelta = false
            var retryError: LlmError? = null

            try {
                llmClient.streamChatCompletion(provider, current.modelId, request).collect { event ->
                    when (event) {
                        is LlmStreamEvent.ContentDelta -> {
                            emittedContentDelta = true
                            emit(RoutedStreamEvent.StreamEvent(event))
                        }
                        is LlmStreamEvent.Failed -> {
                            val canFallback = !emittedContentDelta &&
                                isRetryableForFallback(event.error) &&
                                nextFallback(current!!, profilesById, visitedIds) != null
                            if (canFallback) {
                                retryError = event.error
                            } else {
                                emit(RoutedStreamEvent.StreamEvent(event))
                            }
                        }
                        else -> emit(RoutedStreamEvent.StreamEvent(event))
                    }
                }
            } catch (ce: CancellationException) {
                // 协程取消绝不触发降级，直接透传
                throw ce
            }

            val err = retryError
            if (err == null) {
                return@flow
            }
            attempts.add(FallbackAttempt(current.id, current.modelId, current.providerId, err))
            current = nextFallback(current, profilesById, visitedIds)
        }
    }

    private fun nextFallback(
        current: ModelProfile,
        profilesById: Map<String, ModelProfile>,
        visitedIds: Set<String>
    ): ModelProfile? {
        val nextId = current.fallbackModelId ?: return null
        if (visitedIds.contains(nextId)) return null
        return profilesById[nextId]
    }

    companion object {
        fun isRetryableForFallback(error: LlmError): Boolean = when (error) {
            is LlmError.NetworkError -> true
            is LlmError.HttpError -> error.statusCode == 408 || error.statusCode == 429 || error.statusCode in 500..599
            is LlmError.InvalidConfig,
            is LlmError.MissingCredential,
            is LlmError.ParseError,
            is LlmError.NoRouteAvailable -> false
        }
    }
}
