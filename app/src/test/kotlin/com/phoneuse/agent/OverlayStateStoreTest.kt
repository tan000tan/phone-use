package com.phoneuse.agent

import com.phoneuse.agent.contract.SafetyMode
import com.phoneuse.agent.contract.TaskRunState
import com.phoneuse.agent.contract.TaskStatus
import com.phoneuse.agent.overlay.OverlayDisplayMode
import com.phoneuse.agent.overlay.OverlayStateStore
import com.phoneuse.agent.overlay.VisualTouchEffect
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayStateStoreTest {

    @Test
    fun `transitions across three overlay modes according to task lifecycle`() {
        val store = OverlayStateStore()
        assertEquals(OverlayDisplayMode.IDLE_EDGE, store.state.value.mode)

        store.setOverlayEnabled(true)
        store.onSafetyModeChanged(SafetyMode.AUTO)
        store.onTaskStateChanged(TaskRunState("t-1", "goal", TaskStatus.RUNNING, stepCount = 1), maxSteps = 40)
        store.onStepProgress(step = 3, maxSteps = 40, routeLabel = "L2", summary = "点击「提交」")

        assertEquals(OverlayDisplayMode.RUNNING_CAPSULE, store.state.value.mode)
        assertEquals(3, store.state.value.currentStep)
        assertEquals("L2", store.state.value.routeLabel)

        store.onTaskStateChanged(TaskRunState("t-1", "goal", TaskStatus.WAITING_USER_TAKEOVER, stepCount = 3), maxSteps = 40)
        assertEquals(OverlayDisplayMode.PAUSED_TAKEOVER, store.state.value.mode)

        store.onTaskStateChanged(TaskRunState("t-1", "goal", TaskStatus.COMPLETED, stepCount = 4), maxSteps = 40)
        assertEquals(OverlayDisplayMode.IDLE_EDGE, store.state.value.mode)
    }

    @Test
    fun `visual touch effects respect visualOverlayEnabled toggle`() = runTest {
        val store = OverlayStateStore()
        store.setVisualOverlayEnabled(false)
        assertFalse(store.emitVisualEffect(VisualTouchEffect.TapRipple(1L, 0.5f, 0.5f)))

        store.setVisualOverlayEnabled(true)
        val received = async(start = CoroutineStart.UNDISPATCHED) { store.visualEffects.first() }
        assertTrue(store.emitVisualEffect(VisualTouchEffect.TapRipple(2L, 0.4f, 0.6f, indexLabel = "1")))
        val effect = received.await()
        assertTrue(effect is VisualTouchEffect.TapRipple)
        assertEquals("1", (effect as VisualTouchEffect.TapRipple).indexLabel)
    }
}
