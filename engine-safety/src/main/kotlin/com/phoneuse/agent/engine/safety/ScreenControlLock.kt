package com.phoneuse.agent.engine.safety

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 全局唯一屏幕控制锁：
 * 保证同一时刻全局最多只有 1 个活跃任务持有屏幕控制权，并在急停触发时强制释放锁。
 */
class ScreenControlLock(
    emergencyCheck: () -> Boolean = { false }
) {
    private val lock = Any()
    private val _currentHolder = MutableStateFlow<String?>(null)

    @Volatile
    private var isBlockedByEmergency: () -> Boolean = emergencyCheck

    /**
     * 只读控制权持有者状态流，供上层或悬浮窗监控订阅。
     */
    val currentHolderFlow: StateFlow<String?> = _currentHolder.asStateFlow()

    internal fun bindEmergencyCheck(check: () -> Boolean) {
        isBlockedByEmergency = check
    }

    fun currentHolder(): String? = synchronized(lock) { _currentHolder.value }

    /**
     * 尝试为指定 [taskId] 获取全局屏幕控制锁（同一任务可重入）。
     * 若当前处于急停状态或已有其他任务持有锁，则返回 false。
     */
    fun tryAcquire(taskId: String): Boolean {
        require(taskId.isNotBlank()) { "taskId must not be blank" }
        if (isBlockedByEmergency()) return false
        return synchronized(lock) {
            if (isBlockedByEmergency()) {
                false
            } else {
                val holder = _currentHolder.value
                if (holder == null || holder == taskId) {
                    _currentHolder.value = taskId
                    true
                } else {
                    false
                }
            }
        }
    }

    /**
     * 释放指定 [taskId] 持有的屏幕控制锁；仅持有者本人可正常释放。
     */
    fun release(taskId: String): Boolean {
        require(taskId.isNotBlank()) { "taskId must not be blank" }
        return synchronized(lock) {
            if (_currentHolder.value == taskId) {
                _currentHolder.value = null
                true
            } else {
                false
            }
        }
    }

    /**
     * 强制释放当前屏幕控制锁（用于急停或故障恢复），返回原持有者 ID。
     */
    fun forceReleaseAll(): String? = synchronized(lock) {
        val previous = _currentHolder.value
        _currentHolder.value = null
        previous
    }
}
