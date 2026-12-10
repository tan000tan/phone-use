package com.phoneuse.agent.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * 极简纯黑白矢量图标集（零额外扩展图标依赖、无多余外框）。
 */
object AppIcons {
    val Menu: ImageVector by lazy {
        strokeIcon("Menu") {
            moveTo(4f, 8.5f); lineTo(20f, 8.5f)
            moveTo(4f, 15.5f); lineTo(14.5f, 15.5f)
        }
    }

    val Settings: ImageVector by lazy {
        strokeIcon("Settings") {
            moveTo(12f, 9f)
            quadTo(15f, 9f, 15f, 12f)
            quadTo(15f, 15f, 12f, 15f)
            quadTo(9f, 15f, 9f, 12f)
            quadTo(9f, 9f, 12f, 9f)
            moveTo(12f, 3.5f); lineTo(12f, 5.5f)
            moveTo(12f, 18.5f); lineTo(12f, 20.5f)
            moveTo(3.5f, 12f); lineTo(5.5f, 12f)
            moveTo(18.5f, 12f); lineTo(20.5f, 12f)
            moveTo(6f, 6f); lineTo(7.4f, 7.4f)
            moveTo(16.6f, 16.6f); lineTo(18f, 18f)
            moveTo(18f, 6f); lineTo(16.6f, 7.4f)
            moveTo(7.4f, 16.6f); lineTo(6f, 18f)
        }
    }

    val ChevronRight: ImageVector by lazy {
        strokeIcon("ChevronRight") {
            moveTo(9f, 6f); lineTo(15f, 12f); lineTo(9f, 18f)
        }
    }

    val ArrowBack: ImageVector by lazy {
        strokeIcon("ArrowBack") {
            moveTo(19f, 12f); lineTo(5f, 12f)
            moveTo(12f, 19f); lineTo(5f, 12f); lineTo(12f, 5f)
        }
    }

    val Add: ImageVector by lazy {
        strokeIcon("Add") {
            moveTo(12f, 5f); lineTo(12f, 19f)
            moveTo(5f, 12f); lineTo(19f, 12f)
        }
    }

    val Close: ImageVector by lazy {
        strokeIcon("Close") {
            moveTo(6f, 6f); lineTo(18f, 18f)
            moveTo(18f, 6f); lineTo(6f, 18f)
        }
    }

    val Check: ImageVector by lazy {
        strokeIcon("Check") {
            moveTo(5f, 13f); lineTo(9f, 17f); lineTo(19f, 7f)
        }
    }

    val Send: ImageVector by lazy {
        strokeIcon("Send") {
            moveTo(12f, 19f); lineTo(12f, 5f)
            moveTo(6f, 11f); lineTo(12f, 5f); lineTo(18f, 11f)
        }
    }

    val Stop: ImageVector by lazy {
        ImageVector.Builder(
            name = "Stop",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                fill = SolidColor(Color.Black),
                pathFillType = PathFillType.NonZero
            ) {
                moveTo(7f, 7f)
                lineTo(17f, 7f)
                lineTo(17f, 17f)
                lineTo(7f, 17f)
                close()
            }
        }.build()
    }

    val Mic: ImageVector by lazy {
        strokeIcon("Mic") {
            moveTo(12f, 3f); lineTo(12f, 3f)
            moveTo(9f, 6f); lineTo(9f, 11f); quadTo(9f, 14f, 12f, 14f); quadTo(15f, 14f, 15f, 11f); lineTo(15f, 6f); quadTo(15f, 3f, 12f, 3f); quadTo(9f, 3f, 9f, 6f)
            moveTo(5f, 11f); quadTo(5f, 17f, 12f, 17f); quadTo(19f, 17f, 19f, 11f)
            moveTo(12f, 17f); lineTo(12f, 21f)
            moveTo(8f, 21f); lineTo(16f, 21f)
        }
    }

    val OverlayWindow: ImageVector by lazy {
        strokeIcon("OverlayWindow") {
            moveTo(4f, 5f); lineTo(20f, 5f); lineTo(20f, 19f); lineTo(4f, 19f); close()
            moveTo(12f, 10f); lineTo(18f, 10f); lineTo(18f, 15f); lineTo(12f, 15f); close()
        }
    }

    val ChevronDown: ImageVector by lazy {
        strokeIcon("ChevronDown") {
            moveTo(6f, 9f); lineTo(12f, 15f); lineTo(18f, 9f)
        }
    }

    val ChevronUp: ImageVector by lazy {
        strokeIcon("ChevronUp") {
            moveTo(6f, 15f); lineTo(12f, 9f); lineTo(18f, 15f)
        }
    }

    val Delete: ImageVector by lazy {
        strokeIcon("Delete") {
            moveTo(4f, 7f); lineTo(20f, 7f)
            moveTo(9f, 7f); lineTo(9f, 4f); lineTo(15f, 4f); lineTo(15f, 7f)
            moveTo(6f, 7f); lineTo(7f, 20f); lineTo(17f, 20f); lineTo(18f, 7f)
        }
    }

    val Shield: ImageVector by lazy {
        strokeIcon("Shield") {
            moveTo(12f, 3f); lineTo(19f, 6f); lineTo(19f, 12f); quadTo(19f, 17.5f, 12f, 21f); quadTo(5f, 17.5f, 5f, 12f); lineTo(5f, 6f); close()
        }
    }

    val Tune: ImageVector by lazy {
        strokeIcon("Tune") {
            moveTo(4f, 7f); lineTo(20f, 7f)
            moveTo(8f, 4f); lineTo(8f, 10f)
            moveTo(4f, 17f); lineTo(20f, 17f)
            moveTo(16f, 14f); lineTo(16f, 20f)
        }
    }

    val Bolt: ImageVector by lazy {
        strokeIcon("Bolt") {
            moveTo(13f, 2f); lineTo(5f, 14f); lineTo(12f, 14f); lineTo(11f, 22f); lineTo(19f, 10f); lineTo(12f, 10f); close()
        }
    }

    private fun strokeIcon(
        name: String,
        block: androidx.compose.ui.graphics.vector.PathBuilder.() -> Unit
    ): ImageVector = ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.8f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            pathBuilder = block
        )
    }.build()
}
