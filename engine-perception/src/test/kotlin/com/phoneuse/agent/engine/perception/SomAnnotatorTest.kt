package com.phoneuse.agent.engine.perception

import com.phoneuse.agent.contract.RectBounds
import com.phoneuse.agent.contract.UiNodeCompact
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SomAnnotatorTest {

    private class RecordingCaptureSource(
        private val frame: CapturedFrame?
    ) : ScreenCaptureSource {
        var callCount: Int = 0
            private set

        override suspend fun capture(): CapturedFrame? {
            callCount++
            return frame
        }
    }

    private class RecordingSomRenderer(
        private val outputPath: String? = "cache/som_1000.png"
    ) : SomRenderer {
        var lastPlan: SomDrawPlan? = null
            private set

        override suspend fun render(frame: CapturedFrame, plan: SomDrawPlan): String? {
            lastPlan = plan
            return outputPath
        }
    }

    @Test
    fun annotate_skipsCaptureWhenIncludeSoMIsFalse() = runTest {
        val captureSource = RecordingCaptureSource(CapturedFrame(1080, 2400))
        val renderer = RecordingSomRenderer()
        val annotator = SomAnnotator(captureSource, renderer)

        val result = annotator.annotateIfAllowed(
            includeSoMAnnotation = false,
            isSecureFlag = false,
            nodes = emptyList()
        )

        assertNull(result)
        assertEquals(0, captureSource.callCount)
        assertNull(renderer.lastPlan)
    }

    @Test
    fun annotate_blocksCaptureAndReturnsNullWhenSecureFlagIsTrue() = runTest {
        val captureSource = RecordingCaptureSource(CapturedFrame(1080, 2400))
        val renderer = RecordingSomRenderer()
        val annotator = SomAnnotator(captureSource, renderer)

        val nodes = listOf(
            UiNodeCompact(
                index = 0,
                text = "***",
                bounds = RectBounds(100, 200, 900, 320),
                editable = true,
                isSensitiveField = true
            )
        )

        val result = annotator.annotateIfAllowed(
            includeSoMAnnotation = true,
            isSecureFlag = true,
            nodes = nodes
        )

        assertNull(result)
        assertEquals(0, captureSource.callCount)
        assertNull(renderer.lastPlan)
    }

    @Test
    fun annotate_buildsEdgeSafeBadgesAndOpaqueSensitiveMasks() = runTest {
        val captureSource = RecordingCaptureSource(CapturedFrame(1080, 2400))
        val renderer = RecordingSomRenderer("cache/som_annotated.png")
        val annotator = SomAnnotator(captureSource, renderer)

        val nodes = listOf(
            UiNodeCompact(
                index = 0,
                text = "顶部贴边按钮",
                bounds = RectBounds(0, 0, 200, 60),
                clickable = true
            ),
            UiNodeCompact(
                index = 1,
                text = "***",
                bounds = RectBounds(900, 2350, 1080, 2400),
                editable = true,
                isSensitiveField = true
            )
        )

        val result = annotator.annotateIfAllowed(
            includeSoMAnnotation = true,
            isSecureFlag = false,
            nodes = nodes
        )

        assertEquals("cache/som_annotated.png", result)
        assertEquals(1, captureSource.callCount)

        val plan = renderer.lastPlan!!
        assertEquals(2, plan.boxes.size)
        plan.boxes.forEach { spec ->
            assertTrue(spec.badgeBounds.left >= 0)
            assertTrue(spec.badgeBounds.top >= 0)
            assertTrue(spec.badgeBounds.right <= 1080)
            assertTrue(spec.badgeBounds.bottom <= 2400)
        }
        assertEquals("[0]", plan.boxes[0].label)
        assertEquals("[1]", plan.boxes[1].label)

        assertEquals(1, plan.sensitiveMaskRects.size)
        assertEquals(RectBounds(900, 2350, 1080, 2400), plan.sensitiveMaskRects.single())
    }

    @Test
    fun annotate_returnsNullWhenCaptureSourceReturnsNull() = runTest {
        val captureSource = RecordingCaptureSource(null)
        val renderer = RecordingSomRenderer()
        val annotator = SomAnnotator(captureSource, renderer)

        val result = annotator.annotateIfAllowed(
            includeSoMAnnotation = true,
            isSecureFlag = false,
            nodes = listOf(
                UiNodeCompact(
                    index = 0,
                    text = "确定",
                    bounds = RectBounds(100, 100, 300, 200),
                    clickable = true
                )
            )
        )

        assertNull(result)
        assertEquals(1, captureSource.callCount)
        assertFalse(renderer.lastPlan != null)
    }
}
