package com.phoneuse.agent.contract

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenPerceptionContractsTest {

    @Test
    fun rectBoundsAllowsNegativeOffscreenCoordsAndZeroArea() {
        val offscreen = RectBounds(left = -120, top = -40, right = 80, bottom = 100)
        assertEquals(200, offscreen.width)
        assertEquals(140, offscreen.height)

        val point = RectBounds(left = 10, top = 20, right = 10, bottom = 20)
        assertEquals(0, point.width)
        assertEquals(0, point.height)
    }

    @Test
    fun rectBoundsRejectsInvertedEdges() {
        assertThrows(IllegalArgumentException::class.java) {
            RectBounds(left = 100, top = 0, right = 99, bottom = 50)
        }
        assertThrows(IllegalArgumentException::class.java) {
            RectBounds(left = 0, top = 50, right = 100, bottom = 49)
        }
    }

    @Test
    fun uiNodeCompactValidatesIndexAndDefaults() {
        val node = UiNodeCompact(
            index = 0,
            bounds = RectBounds(0, 0, 100, 40)
        )
        assertNull(node.text)
        assertNull(node.contentDesc)
        assertNull(node.resourceId)
        assertNull(node.className)
        assertFalse(node.clickable)
        assertFalse(node.editable)
        assertFalse(node.scrollable)
        assertFalse(node.isSensitiveField)

        assertThrows(IllegalArgumentException::class.java) {
            UiNodeCompact(index = -1, bounds = RectBounds(0, 0, 10, 10))
        }
    }

    @Test
    fun screenSnapshotValidatesFieldsAndSecureFlag() {
        val snapshot = ScreenSnapshot(
            timestampMs = 0L,
            packageName = "com.eg.android.AlipayGphone",
            screenHash = "sha256:abc123",
            isSecureFlag = true,
            compressedUiTree = ""
        )
        assertTrue(snapshot.isSecureFlag)
        assertTrue(snapshot.interactiveNodes.isEmpty())
        assertNull(snapshot.activityName)
        assertNull(snapshot.annotatedScreenshotPath)

        assertThrows(IllegalArgumentException::class.java) {
            ScreenSnapshot(
                timestampMs = -1L,
                packageName = "com.example.app",
                screenHash = "hash1",
                compressedUiTree = "{}"
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            ScreenSnapshot(
                timestampMs = 1000L,
                packageName = " ",
                screenHash = "hash1",
                compressedUiTree = "{}"
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            ScreenSnapshot(
                timestampMs = 1000L,
                packageName = "com.example.app",
                activityName = "",
                screenHash = "hash1",
                compressedUiTree = "{}"
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            ScreenSnapshot(
                timestampMs = 1000L,
                packageName = "com.example.app",
                screenHash = " ",
                compressedUiTree = "{}"
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            ScreenSnapshot(
                timestampMs = 1000L,
                packageName = "com.example.app",
                screenHash = "hash1",
                compressedUiTree = "{}",
                annotatedScreenshotPath = " "
            )
        }
    }
}
