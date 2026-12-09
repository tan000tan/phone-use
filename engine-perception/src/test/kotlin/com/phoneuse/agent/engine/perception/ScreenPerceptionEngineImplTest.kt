package com.phoneuse.agent.engine.perception

import com.phoneuse.agent.contract.RectBounds
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenPerceptionEngineImplTest {

    @Test
    fun captureSnapshot_producesCompleteRedactedSnapshotWithAndWithoutSoM() = runTest {
        val treeSource = object : AccessibilityTreeSource {
            override suspend fun captureTree(): RawWindowSnapshot = RawWindowSnapshot(
                packageName = "com.example.login",
                activityName = "MainLoginActivity",
                isSecureFlag = false,
                screenWidth = 1080,
                screenHeight = 2400,
                rootNode = RawAccessibilityNode(
                    className = "android.widget.FrameLayout",
                    bounds = RectBounds(0, 0, 1080, 2400),
                    children = listOf(
                        RawAccessibilityNode(
                            text = "Pass123456",
                            resourceId = "com.example.login:id/et_password",
                            className = "android.widget.EditText",
                            bounds = RectBounds(80, 400, 1000, 520),
                            editable = true,
                            isPassword = true
                        ),
                        RawAccessibilityNode(
                            text = "登录",
                            resourceId = "com.example.login:id/btn_login",
                            className = "android.widget.Button",
                            bounds = RectBounds(80, 600, 1000, 720),
                            clickable = true
                        )
                    )
                )
            )
        }
        var captureCalled = 0
        val captureSource = object : ScreenCaptureSource {
            override suspend fun capture(): CapturedFrame {
                captureCalled++
                return CapturedFrame(width = 1080, height = 2400)
            }
        }
        var lastMaskedCount = -1
        val somRenderer = object : SomRenderer {
            override suspend fun render(frame: CapturedFrame, plan: SomDrawPlan): String {
                lastMaskedCount = plan.sensitiveMaskRects.size
                return "cache/som_login.png"
            }
        }

        val engine = ScreenPerceptionEngineImpl(
            treeSource = treeSource,
            captureSource = captureSource,
            somRenderer = somRenderer,
            clock = { 1_700_000_000_000L }
        )

        val textOnly = engine.captureSnapshot(includeSoMAnnotation = false)
        assertEquals(1_700_000_000_000L, textOnly.timestampMs)
        assertEquals("com.example.login", textOnly.packageName)
        assertEquals("MainLoginActivity", textOnly.activityName)
        assertFalse(textOnly.isSecureFlag)
        assertEquals(64, textOnly.screenHash.length)
        assertEquals(2, textOnly.interactiveNodes.size)
        assertEquals("***", textOnly.interactiveNodes[0].text)
        assertTrue(textOnly.interactiveNodes[0].isSensitiveField)
        assertEquals("登录", textOnly.interactiveNodes[1].text)
        assertFalse(textOnly.compressedUiTree.contains("Pass123456"))
        assertNull(textOnly.annotatedScreenshotPath)
        assertEquals(0, captureCalled)

        val withSom = engine.captureSnapshot(includeSoMAnnotation = true)
        assertNotNull(withSom.annotatedScreenshotPath)
        assertEquals("cache/som_login.png", withSom.annotatedScreenshotPath)
        assertEquals(textOnly.screenHash, withSom.screenHash)
        assertEquals(1, captureCalled)
        assertEquals(1, lastMaskedCount)
    }

    @Test
    fun captureSnapshot_propagatesSecureFlagAndBlocksScreenshotCapture() = runTest {
        val treeSource = object : AccessibilityTreeSource {
            override suspend fun captureTree(): RawWindowSnapshot = RawWindowSnapshot(
                packageName = "com.bank.secure",
                activityName = "PinVerifyActivity",
                isSecureFlag = true,
                screenWidth = 1080,
                screenHeight = 2400,
                rootNode = RawAccessibilityNode(
                    text = "654321",
                    className = "android.widget.EditText",
                    bounds = RectBounds(100, 300, 900, 420),
                    editable = true,
                    isPassword = true
                )
            )
        }
        var captureCalled = 0
        val captureSource = object : ScreenCaptureSource {
            override suspend fun capture(): CapturedFrame {
                captureCalled++
                return CapturedFrame(1080, 2400)
            }
        }
        val somRenderer = object : SomRenderer {
            override suspend fun render(frame: CapturedFrame, plan: SomDrawPlan): String = "unexpected.png"
        }

        val engine = ScreenPerceptionEngineImpl(
            treeSource = treeSource,
            captureSource = captureSource,
            somRenderer = somRenderer,
            clock = { 1_700_000_000_500L }
        )

        val snapshot = engine.captureSnapshot(includeSoMAnnotation = true)
        assertTrue(snapshot.isSecureFlag)
        assertNull(snapshot.annotatedScreenshotPath)
        assertEquals(0, captureCalled)
        assertEquals("***", snapshot.interactiveNodes.single().text)
    }
}
