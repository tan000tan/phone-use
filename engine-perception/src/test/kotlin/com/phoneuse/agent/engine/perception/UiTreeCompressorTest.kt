package com.phoneuse.agent.engine.perception

import com.phoneuse.agent.contract.RectBounds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UiTreeCompressorTest {

    private val compressor = UiTreeCompressor()

    @Test
    fun compress_filtersInvisibleZeroSizeAndOffscreenNodes() {
        val root = RawAccessibilityNode(
            className = "android.widget.FrameLayout",
            bounds = RectBounds(0, 0, 1080, 2400),
            children = listOf(
                RawAccessibilityNode(
                    text = "隐藏按钮",
                    className = "android.widget.Button",
                    bounds = RectBounds(10, 100, 300, 200),
                    visibleToUser = false,
                    clickable = true
                ),
                RawAccessibilityNode(
                    text = "零尺寸节点",
                    className = "android.widget.TextView",
                    bounds = RectBounds(50, 50, 50, 120),
                    clickable = true
                ),
                RawAccessibilityNode(
                    text = "完全滑出顶部",
                    className = "android.widget.Button",
                    bounds = RectBounds(0, -200, 300, -10),
                    clickable = true
                ),
                RawAccessibilityNode(
                    text = "部分露出的按钮",
                    className = "android.widget.Button",
                    bounds = RectBounds(-40, 200, 320, 320),
                    clickable = true
                )
            )
        )

        val result = compressor.compress(
            RawWindowSnapshot(
                packageName = "com.example.shop",
                screenWidth = 1080,
                screenHeight = 2400,
                rootNode = root
            )
        )

        assertEquals(1, result.interactiveNodes.size)
        val node = result.interactiveNodes.single()
        assertEquals(0, node.index)
        assertEquals("部分露出的按钮", node.text)
        assertEquals(RectBounds(0, 200, 320, 320), node.bounds)
        assertTrue(node.clickable)
    }

    @Test
    fun compress_collapsesSingleChildWrappersAndExtractsWebViewChildren() {
        val root = RawAccessibilityNode(
            className = "android.widget.FrameLayout",
            bounds = RectBounds(0, 0, 1080, 2400),
            children = listOf(
                RawAccessibilityNode(
                    className = "android.widget.LinearLayout",
                    bounds = RectBounds(0, 100, 1080, 260),
                    children = listOf(
                        RawAccessibilityNode(
                            className = "android.widget.FrameLayout",
                            bounds = RectBounds(20, 120, 400, 240),
                            clickable = true,
                            children = listOf(
                                RawAccessibilityNode(
                                    text = "立即购买",
                                    className = "android.widget.TextView",
                                    bounds = RectBounds(40, 140, 380, 220)
                                )
                            )
                        )
                    )
                ),
                RawAccessibilityNode(
                    className = "android.webkit.WebView",
                    bounds = RectBounds(0, 300, 1080, 2000),
                    scrollable = true,
                    children = listOf(
                        RawAccessibilityNode(
                            text = "网页确认按钮",
                            contentDesc = "Web Confirm",
                            className = "android.widget.Button",
                            bounds = RectBounds(100, 500, 500, 620),
                            clickable = true
                        )
                    )
                )
            )
        )

        val result = compressor.compress(
            RawWindowSnapshot(
                packageName = "com.example.mall",
                screenWidth = 1080,
                screenHeight = 2400,
                rootNode = root
            )
        )

        assertEquals(3, result.interactiveNodes.size)
        assertEquals(0, result.interactiveNodes[0].index)
        assertEquals("立即购买", result.interactiveNodes[0].text)
        assertTrue(result.interactiveNodes[0].clickable)

        assertEquals(1, result.interactiveNodes[1].index)
        assertTrue(result.interactiveNodes[1].scrollable)
        assertEquals("android.webkit.WebView", result.interactiveNodes[1].className)

        assertEquals(2, result.interactiveNodes[2].index)
        assertEquals("网页确认按钮", result.interactiveNodes[2].text)
        assertEquals("Web Confirm", result.interactiveNodes[2].contentDesc)
        assertTrue(result.compressedUiTree.contains("[0]"))
        assertTrue(result.compressedUiTree.contains("[2]"))
    }

    @Test
    fun compress_enforcesMaxNodesAndMaxTextLength() {
        val limitedCompressor = UiTreeCompressor(
            config = CompressionConfig(maxNodes = 2, maxTextLength = 10)
        )
        val longText = "这是一段非常长的商品详情描述文本超过十个字会被截断"
        val root = RawAccessibilityNode(
            className = "android.widget.LinearLayout",
            bounds = RectBounds(0, 0, 1080, 2400),
            children = listOf(
                RawAccessibilityNode(
                    text = longText,
                    className = "android.widget.TextView",
                    bounds = RectBounds(10, 100, 500, 200),
                    clickable = true
                ),
                RawAccessibilityNode(
                    text = "第二个节点",
                    className = "android.widget.Button",
                    bounds = RectBounds(10, 220, 500, 320),
                    clickable = true
                ),
                RawAccessibilityNode(
                    text = "第三个被截断节点",
                    className = "android.widget.Button",
                    bounds = RectBounds(10, 340, 500, 440),
                    clickable = true
                )
            )
        )

        val result = limitedCompressor.compress(
            RawWindowSnapshot(
                packageName = "com.example.app",
                screenWidth = 1080,
                screenHeight = 2400,
                rootNode = root
            )
        )

        assertEquals(2, result.interactiveNodes.size)
        assertEquals(1, result.truncatedCount)
        assertTrue(result.interactiveNodes[0].text!!.length <= 10)
        assertTrue(result.interactiveNodes[0].text!!.endsWith("..."))
        assertFalse(result.compressedUiTree.contains("第三个被截断节点"))
        assertTrue(result.compressedUiTree.contains("(+1 more nodes truncated)"))
    }

    @Test
    fun compress_returnsEmptyPlaceholderWhenTreeIsNull() {
        val result = compressor.compress(
            RawWindowSnapshot(packageName = "com.example.empty", rootNode = null)
        )
        assertTrue(result.interactiveNodes.isEmpty())
        assertEquals("(empty)", result.compressedUiTree)
    }
}
