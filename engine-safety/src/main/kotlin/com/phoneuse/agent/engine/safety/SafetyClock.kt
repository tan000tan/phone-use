package com.phoneuse.agent.engine.safety

/**
 * 安全门禁模块统一时间源抽象，支持在单元测试中注入确定性虚拟时钟。
 */
fun interface SafetyClock {
    fun nowMs(): Long
}

/**
 * 默认基于系统毫秒时钟的时间源实现。
 */
object SystemSafetyClock : SafetyClock {
    override fun nowMs(): Long = System.currentTimeMillis()
}
