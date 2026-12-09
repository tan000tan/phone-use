package com.phoneuse.agent.data

import com.phoneuse.agent.contract.TaskStatus
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * 聊天会话与执行轨迹持久化仓库。
 */
class ChatSessionRepository(
    storageFile: File,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val store = AtomicJsonStore(storageFile)
    private val mutex = Mutex()

    private val initialSessions: List<ChatSessionRecord> = store
        .readOrDefault(ChatSessionStoreData.serializer()) { ChatSessionStoreData() }
        .sessions
        .sortedByDescending { it.updatedAtMs }

    private val _sessionsFlow = MutableStateFlow(initialSessions)
    val sessionsFlow: StateFlow<List<ChatSessionRecord>> = _sessionsFlow.asStateFlow()

    suspend fun createSession(
        title: String = "新对话",
        nowMs: Long = System.currentTimeMillis(),
        sessionId: String = UUID.randomUUID().toString()
    ): ChatSessionRecord = mutex.withLock {
        val created = ChatSessionRecord(
            sessionId = sessionId,
            title = title.ifBlank { "新对话" },
            createdAtMs = nowMs,
            updatedAtMs = nowMs,
            lastStatus = TaskStatus.IDLE,
            messages = emptyList()
        )
        val updated = (listOf(created) + _sessionsFlow.value.filterNot { it.sessionId == sessionId })
            .sortedByDescending { it.updatedAtMs }
        persistLocked(updated)
        created
    }

    suspend fun appendMessage(sessionId: String, message: ChatMessageRecord) {
        mutex.withLock {
            val updated = _sessionsFlow.value.map { session ->
                if (session.sessionId != sessionId) {
                    session
                } else {
                    val nextTitle = if (session.messages.isEmpty() && message.sender == ChatSender.USER) {
                        message.content.trim().take(24).ifBlank { session.title }
                    } else {
                        session.title
                    }
                    session.copy(
                        title = nextTitle,
                        updatedAtMs = maxOf(session.updatedAtMs, message.timestampMs),
                        messages = session.messages + message
                    )
                }
            }.sortedByDescending { it.updatedAtMs }
            persistLocked(updated)
        }
    }

    suspend fun updateMessage(
        sessionId: String,
        messageId: String,
        nowMs: Long = System.currentTimeMillis(),
        transform: (ChatMessageRecord) -> ChatMessageRecord
    ) {
        mutex.withLock {
            val updated = _sessionsFlow.value.map { session ->
                if (session.sessionId != sessionId) {
                    session
                } else {
                    session.copy(
                        updatedAtMs = maxOf(session.updatedAtMs, nowMs),
                        messages = session.messages.map { msg ->
                            if (msg.id == messageId) transform(msg) else msg
                        }
                    )
                }
            }.sortedByDescending { it.updatedAtMs }
            persistLocked(updated)
        }
    }

    suspend fun appendTraceToMessage(
        sessionId: String,
        messageId: String,
        trace: ChatTraceRecord
    ) {
        updateMessage(sessionId, messageId, trace.timestampMs) { msg ->
            msg.copy(traces = msg.traces + trace)
        }
    }

    suspend fun updateSessionStatus(
        sessionId: String,
        status: TaskStatus,
        nowMs: Long = System.currentTimeMillis()
    ) {
        mutex.withLock {
            val updated = _sessionsFlow.value.map { session ->
                if (session.sessionId == sessionId) {
                    session.copy(lastStatus = status, updatedAtMs = maxOf(session.updatedAtMs, nowMs))
                } else {
                    session
                }
            }.sortedByDescending { it.updatedAtMs }
            persistLocked(updated)
        }
    }

    suspend fun deleteSession(sessionId: String) {
        mutex.withLock {
            val updated = _sessionsFlow.value.filterNot { it.sessionId == sessionId }
            persistLocked(updated)
        }
    }

    private suspend fun persistLocked(sessions: List<ChatSessionRecord>) {
        withContext(ioDispatcher) {
            store.write(ChatSessionStoreData.serializer(), ChatSessionStoreData(sessions))
        }
        _sessionsFlow.value = sessions
    }
}
