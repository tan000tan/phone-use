package com.phoneuse.agent.engine.agent

import com.phoneuse.agent.contract.ActionIntent
import com.phoneuse.agent.contract.SwipeDirection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class LoopBreakerTest {

    @Test
    fun `escalates vision at 2 unchanged steps, injects reflection at 4, trips at 6`() {
        val breaker = LoopBreaker(
            LoopBreakerConfig(
                windowSize = 10,
                stagnationVisionThreshold = 2,
                stagnationReflectThreshold = 4,
                stagnationTripThreshold = 6,
                abortOnTrip = false
            )
        )
        val tap = ActionIntent.Tap(nodeIndex = 1, reason = "tap button")

        assertEquals(LoopBreakerLevel.NONE, breaker.inspect("hashA").level)
        breaker.record("hashA", tap)

        // 1 unchanged step
        assertEquals(LoopBreakerLevel.NONE, breaker.inspect("hashA").level)
        breaker.record("hashA", tap)

        // 2 unchanged steps -> L3 vision escalation
        val sig2 = breaker.inspect("hashA")
        assertEquals(LoopBreakerLevel.ESCALATE_VISION, sig2.level)
        assertEquals(2, sig2.consecutiveSameHash)
        breaker.record("hashA", tap)

        // 3 unchanged steps -> still vision escalation
        assertEquals(LoopBreakerLevel.ESCALATE_VISION, breaker.inspect("hashA").level)
        breaker.record("hashA", tap)

        // 4 unchanged steps -> reflection prompt
        val sig4 = breaker.inspect("hashA")
        assertEquals(LoopBreakerLevel.INJECT_REFLECTION, sig4.level)
        assertNotNull(sig4.reflectionPrompt)
        breaker.record("hashA", tap)

        // 5 unchanged steps -> reflection prompt
        assertEquals(LoopBreakerLevel.INJECT_REFLECTION, breaker.inspect("hashA").level)
        breaker.record("hashA", tap)

        // 6 unchanged steps -> trip takeover
        val sig6 = breaker.inspect("hashA")
        assertEquals(LoopBreakerLevel.TRIP_TAKEOVER, sig6.level)
        assertNotNull(sig6.reason)
    }

    @Test
    fun `resets stagnation counter when screenHash changes`() {
        val breaker = LoopBreaker()
        val tap = ActionIntent.Tap(nodeIndex = 1, reason = "next")

        breaker.record("hashA", tap)
        breaker.record("hashA", tap)
        assertEquals(LoopBreakerLevel.ESCALATE_VISION, breaker.inspect("hashA").level)

        val changed = breaker.inspect("hashB")
        assertEquals(LoopBreakerLevel.NONE, changed.level)
        assertEquals(0, changed.consecutiveSameHash)
    }

    @Test
    fun `detects A-B oscillation and triggers reflection then circuit trip`() {
        val breaker = LoopBreaker(
            LoopBreakerConfig(
                windowSize = 10,
                oscillationReflectCycles = 2,
                oscillationTripCycles = 3,
                abortOnTrip = true
            )
        )
        val actA = ActionIntent.Tap(nodeIndex = 1, reason = "enter detail")
        val actB = ActionIntent.Swipe(direction = SwipeDirection.RIGHT, reason = "back")

        // Cycle 1: A -> B
        breaker.record("hashA", actA)
        breaker.record("hashB", actB)
        assertEquals(LoopBreakerLevel.NONE, breaker.inspect("hashA").level)

        // Cycle 2: A -> B
        breaker.record("hashA", actA)
        breaker.record("hashB", actB)

        val reflectSignal = breaker.inspect("hashA")
        assertEquals(LoopBreakerLevel.INJECT_REFLECTION, reflectSignal.level)
        assertEquals(2, reflectSignal.oscillationCycles)
        assertNotNull(reflectSignal.reflectionPrompt)

        // Cycle 3: A -> B
        breaker.record("hashA", actA)
        breaker.record("hashB", actB)

        val tripSignal = breaker.inspect("hashA")
        assertEquals(LoopBreakerLevel.TRIP_ABORT, tripSignal.level)
        assertEquals(3, tripSignal.oscillationCycles)
    }
}
