package com.example.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

object LoomIcons {

    private fun icon(name: String, block: PathBuilder.() -> Unit): ImageVector {
        return ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(fill = SolidColor(Color.Black), pathBuilder = block)
        }.build()
    }

    private fun strokedIcon(name: String, strokeWidth: Float = 2f, block: PathBuilder.() -> Unit): ImageVector {
        return ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = strokeWidth,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                pathBuilder = block,
            )
        }.build()
    }

    val Menu: ImageVector by lazy {
        icon("Menu") {
            moveTo(3f, 6f); horizontalLineToRelative(18f); verticalLineToRelative(2f); horizontalLineTo(3f); close()
            moveTo(3f, 11f); horizontalLineToRelative(18f); verticalLineToRelative(2f); horizontalLineTo(3f); close()
            moveTo(3f, 16f); horizontalLineToRelative(18f); verticalLineToRelative(2f); horizontalLineTo(3f); close()
        }
    }

    val Add: ImageVector by lazy {
        icon("Add") {
            moveTo(19f, 13f); horizontalLineToRelative(-6f); verticalLineToRelative(6f); horizontalLineToRelative(-2f)
            verticalLineToRelative(-6f); horizontalLineTo(5f); verticalLineToRelative(-2f); horizontalLineToRelative(6f)
            verticalLineTo(5f); horizontalLineToRelative(2f); verticalLineToRelative(6f); horizontalLineToRelative(6f); close()
        }
    }

    val Close: ImageVector by lazy {
        icon("Close") {
            moveTo(19f, 6.41f); lineTo(17.59f, 5f); lineTo(12f, 10.59f); lineTo(6.41f, 5f)
            lineTo(5f, 6.41f); lineTo(10.59f, 12f); lineTo(5f, 17.59f); lineTo(6.41f, 19f)
            lineTo(12f, 13.41f); lineTo(17.59f, 19f); lineTo(19f, 17.59f); lineTo(13.41f, 12f); close()
        }
    }

    val Check: ImageVector by lazy {
        icon("Check") {
            moveTo(9f, 16.17f); lineTo(4.83f, 12f); lineTo(3.41f, 13.41f)
            lineTo(9f, 19f); lineTo(21f, 7f); lineTo(19.59f, 5.59f); close()
        }
    }

    val ExpandMore: ImageVector by lazy {
        icon("ExpandMore") {
            moveTo(16.59f, 8.59f); lineTo(12f, 13.17f); lineTo(7.41f, 8.59f)
            lineTo(6f, 10f); lineToRelative(6f, 6f); lineToRelative(6f, -6f); close()
        }
    }

    val ExpandLess: ImageVector by lazy {
        icon("ExpandLess") {
            moveTo(12f, 8f); lineToRelative(-6f, 6f); lineToRelative(1.41f, 1.41f)
            lineTo(12f, 10.83f); lineToRelative(4.59f, 4.58f); lineTo(18f, 14f); close()
        }
    }

    val PlayArrow: ImageVector by lazy {
        icon("PlayArrow") {
            moveTo(8f, 5f); verticalLineToRelative(14f); lineToRelative(11f, -7f); close()
        }
    }

    val Stop: ImageVector by lazy {
        icon("Stop") {
            moveTo(6f, 6f); horizontalLineToRelative(12f); verticalLineToRelative(12f); horizontalLineTo(6f); close()
        }
    }

    val Send: ImageVector by lazy {
        icon("Send") {
            moveTo(2.01f, 21f); lineTo(23f, 12f); lineTo(2.01f, 3f); lineTo(2f, 10f)
            lineToRelative(15f, 2f); lineToRelative(-15f, 2f); close()
        }
    }

    val Delete: ImageVector by lazy {
        icon("Delete") {
            moveTo(6f, 19f); curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f); horizontalLineToRelative(8f)
            curveToRelative(1.1f, 0f, 2f, -0.9f, 2f, -2f); verticalLineTo(7f); horizontalLineTo(6f); verticalLineToRelative(12f); close()
            moveTo(19f, 4f); horizontalLineToRelative(-3.5f); lineToRelative(-1f, -1f); horizontalLineToRelative(-5f)
            lineToRelative(-1f, 1f); horizontalLineTo(5f); verticalLineToRelative(2f); horizontalLineToRelative(14f); verticalLineTo(4f); close()
        }
    }

    val DeleteOutline: ImageVector by lazy {
        icon("DeleteOutline") {
            moveTo(6f, 19f); curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f); horizontalLineToRelative(8f)
            curveToRelative(1.1f, 0f, 2f, -0.9f, 2f, -2f); verticalLineTo(7f); horizontalLineTo(6f); verticalLineToRelative(12f); close()
            moveTo(8f, 9f); horizontalLineToRelative(8f); verticalLineToRelative(10f); horizontalLineTo(8f); verticalLineTo(9f); close()
            moveTo(15.5f, 4f); lineToRelative(-1f, -1f); horizontalLineToRelative(-5f); lineToRelative(-1f, 1f)
            horizontalLineTo(5f); verticalLineToRelative(2f); horizontalLineToRelative(14f); verticalLineTo(4f); close()
        }
    }

    val Edit: ImageVector by lazy {
        icon("Edit") {
            moveTo(3f, 17.25f); verticalLineTo(21f); horizontalLineToRelative(3.75f)
            lineTo(17.81f, 9.94f); lineToRelative(-3.75f, -3.75f); lineTo(3f, 17.25f); close()
            moveTo(20.71f, 7.04f); curveToRelative(0.39f, -0.39f, 0.39f, -1.02f, 0f, -1.41f)
            lineToRelative(-2.34f, -2.34f); curveToRelative(-0.39f, -0.39f, -1.02f, -0.39f, -1.41f, 0f)
            lineToRelative(-1.83f, 1.83f); lineToRelative(3.75f, 3.75f); lineToRelative(1.83f, -1.83f); close()
        }
    }

    val EditNote: ImageVector by lazy {
        strokedIcon("EditNote", 1.9f) {
            moveTo(12f, 20f); horizontalLineToRelative(9f)
            moveTo(16.5f, 3.5f); lineToRelative(3f, 3f); lineTo(7f, 19f); horizontalLineTo(4f); verticalLineToRelative(-3f); close()
        }
    }

    val ContentCopy: ImageVector by lazy {
        icon("ContentCopy") {
            moveTo(16f, 1f); horizontalLineTo(4f); curveToRelative(-1.1f, 0f, -2f, 0.9f, -2f, 2f)
            verticalLineToRelative(14f); horizontalLineToRelative(2f); verticalLineTo(3f); horizontalLineToRelative(12f); verticalLineTo(1f); close()
            moveTo(19f, 5f); horizontalLineTo(8f); curveToRelative(-1.1f, 0f, -2f, 0.9f, -2f, 2f)
            verticalLineToRelative(14f); curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f); horizontalLineToRelative(11f)
            curveToRelative(1.1f, 0f, 2f, -0.9f, 2f, -2f); verticalLineTo(7f); curveToRelative(0f, -1.1f, -0.9f, -2f, -2f, -2f); close()
            moveTo(19f, 21f); horizontalLineTo(8f); verticalLineTo(7f); horizontalLineToRelative(11f); verticalLineToRelative(14f); close()
        }
    }

    val Search: ImageVector by lazy {
        icon("Search") {
            moveTo(15.5f, 14f); horizontalLineToRelative(-0.79f); lineToRelative(-0.28f, -0.27f)
            curveToRelative(1.2f, -1.4f, 1.82f, -3.31f, 1.48f, -5.34f)
            curveToRelative(-0.47f, -2.78f, -2.79f, -5f, -5.59f, -5.34f)
            curveToRelative(-4.23f, -0.52f, -7.79f, 3.04f, -7.27f, 7.27f)
            curveToRelative(0.34f, 2.8f, 2.56f, 5.12f, 5.34f, 5.59f)
            curveToRelative(2.03f, 0.34f, 3.94f, -0.28f, 5.34f, -1.48f)
            lineToRelative(0.27f, 0.28f); verticalLineToRelative(0.79f); lineToRelative(4.25f, 4.25f)
            curveToRelative(0.41f, 0.41f, 1.08f, 0.41f, 1.49f, 0f)
            curveToRelative(0.41f, -0.41f, 0.41f, -1.08f, 0f, -1.49f); lineTo(15.5f, 14f); close()
            moveTo(9.5f, 14f); curveTo(7.01f, 14f, 5f, 11.99f, 5f, 9.5f)
            reflectiveCurveTo(7.01f, 5f, 9.5f, 5f); reflectiveCurveTo(14f, 7.01f, 14f, 9.5f)
            reflectiveCurveTo(11.99f, 14f, 9.5f, 14f); close()
        }
    }

    val Refresh: ImageVector by lazy {
        icon("Refresh") {
            moveTo(17.65f, 6.35f); curveTo(16.2f, 4.9f, 14.21f, 4f, 12f, 4f)
            curveToRelative(-4.42f, 0f, -7.99f, 3.58f, -7.99f, 8f); reflectiveCurveToRelative(3.57f, 8f, 7.99f, 8f)
            curveToRelative(3.73f, 0f, 6.84f, -2.55f, 7.73f, -6f); horizontalLineToRelative(-2.08f)
            curveToRelative(-0.82f, 2.33f, -3.04f, 4f, -5.65f, 4f); curveToRelative(-3.31f, 0f, -6f, -2.69f, -6f, -6f)
            reflectiveCurveToRelative(2.69f, -6f, 6f, -6f); curveToRelative(1.66f, 0f, 3.14f, 0.69f, 4.22f, 1.78f)
            lineTo(13f, 11f); horizontalLineToRelative(7f); verticalLineTo(4f); lineToRelative(-2.35f, 2.35f); close()
        }
    }

    val AutoAwesome: ImageVector by lazy {
        icon("AutoAwesome") {
            moveTo(19f, 9f); lineToRelative(1.25f, -2.75f); lineTo(23f, 5f); lineToRelative(-2.75f, -1.25f)
            lineTo(19f, 1f); lineToRelative(-1.25f, 2.75f); lineTo(15f, 5f); lineToRelative(2.75f, 1.25f); close()
            moveTo(11.5f, 9.5f); lineTo(9f, 4f); lineTo(6.5f, 9.5f); lineTo(1f, 12f); lineToRelative(5.5f, 2.5f)
            lineTo(9f, 20f); lineToRelative(2.5f, -5.5f); lineTo(17f, 12f); close()
            moveTo(19f, 15f); lineToRelative(-1.25f, 2.75f); lineTo(15f, 19f); lineToRelative(2.75f, 1.25f)
            lineTo(19f, 23f); lineToRelative(1.25f, -2.75f); lineTo(23f, 19f); lineToRelative(-2.75f, -1.25f); close()
        }
    }

    val Memory: ImageVector by lazy {
        icon("Memory") {
            moveTo(15f, 9f); horizontalLineTo(9f); verticalLineToRelative(6f); horizontalLineToRelative(6f); verticalLineTo(9f); close()
            moveTo(13f, 13f); horizontalLineToRelative(-2f); verticalLineToRelative(-2f); horizontalLineToRelative(2f); verticalLineToRelative(2f); close()
            moveTo(21f, 11f); verticalLineTo(9f); horizontalLineToRelative(-2f); verticalLineTo(7f)
            curveToRelative(0f, -1.1f, -0.9f, -2f, -2f, -2f); horizontalLineToRelative(-2f); verticalLineTo(3f); horizontalLineToRelative(-2f)
            verticalLineToRelative(2f); horizontalLineToRelative(-2f); verticalLineTo(3f); horizontalLineTo(9f); verticalLineToRelative(2f)
            horizontalLineTo(7f); curveToRelative(-1.1f, 0f, -2f, 0.9f, -2f, 2f); verticalLineToRelative(2f); horizontalLineTo(3f)
            verticalLineToRelative(2f); horizontalLineToRelative(2f); verticalLineToRelative(2f); horizontalLineTo(3f); verticalLineToRelative(2f)
            horizontalLineToRelative(2f); verticalLineToRelative(2f); curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f); horizontalLineToRelative(2f)
            verticalLineToRelative(2f); horizontalLineToRelative(2f); verticalLineToRelative(-2f); horizontalLineToRelative(2f); verticalLineToRelative(2f)
            horizontalLineToRelative(2f); verticalLineToRelative(-2f); horizontalLineToRelative(2f); curveToRelative(1.1f, 0f, 2f, -0.9f, 2f, -2f)
            verticalLineToRelative(-2f); horizontalLineToRelative(2f); verticalLineToRelative(-2f); horizontalLineToRelative(-2f); verticalLineToRelative(-2f)
            horizontalLineToRelative(2f); close()
            moveTo(17f, 17f); horizontalLineTo(7f); verticalLineTo(7f); horizontalLineToRelative(10f); verticalLineToRelative(10f); close()
        }
    }

    val Tune: ImageVector by lazy {
        icon("Tune") {
            moveTo(3f, 17f); verticalLineToRelative(2f); horizontalLineToRelative(6f); verticalLineToRelative(-2f); horizontalLineTo(3f); close()
            moveTo(3f, 5f); verticalLineToRelative(2f); horizontalLineToRelative(10f); verticalLineTo(5f); horizontalLineTo(3f); close()
            moveTo(13f, 21f); verticalLineToRelative(-2f); horizontalLineToRelative(8f); verticalLineToRelative(-2f); horizontalLineToRelative(-8f)
            verticalLineToRelative(-2f); horizontalLineToRelative(-2f); verticalLineToRelative(6f); horizontalLineToRelative(2f); close()
            moveTo(7f, 9f); verticalLineToRelative(2f); horizontalLineTo(3f); verticalLineToRelative(2f); horizontalLineToRelative(4f)
            verticalLineToRelative(2f); horizontalLineToRelative(2f); verticalLineTo(9f); horizontalLineTo(7f); close()
            moveTo(21f, 13f); verticalLineToRelative(-2f); horizontalLineTo(11f); verticalLineToRelative(2f); horizontalLineToRelative(10f); close()
            moveTo(15f, 9f); horizontalLineToRelative(2f); verticalLineTo(7f); horizontalLineToRelative(4f); verticalLineTo(5f)
            horizontalLineToRelative(-4f); verticalLineTo(3f); horizontalLineToRelative(-2f); verticalLineToRelative(6f); close()
        }
    }

    val Speed: ImageVector by lazy {
        strokedIcon("Speed", 1.9f) {
            moveTo(12f, 4f); curveToRelative(-4.97f, 0f, -9f, 4.03f, -9f, 9f)
            curveToRelative(0f, 2.1f, 0.72f, 4.03f, 1.93f, 5.56f)
            moveTo(12f, 4f); curveToRelative(4.97f, 0f, 9f, 4.03f, 9f, 9f)
            curveToRelative(0f, 2.1f, -0.72f, 4.03f, -1.93f, 5.56f)
            moveTo(12f, 14f); lineToRelative(4.2f, -4.2f)
        }
    }

    val Terminal: ImageVector by lazy {
        strokedIcon("Terminal", 2f) {
            moveTo(4f, 6f); horizontalLineToRelative(16f); verticalLineToRelative(12f); horizontalLineTo(4f); close()
            moveTo(7.5f, 10f); lineToRelative(3f, 2.5f); lineToRelative(-3f, 2.5f)
            moveTo(12.5f, 15f); horizontalLineToRelative(4f)
        }
    }

    val Info: ImageVector by lazy {
        strokedIcon("Info", 1.9f) {
            moveTo(12f, 3f); curveToRelative(4.97f, 0f, 9f, 4.03f, 9f, 9f)
            reflectiveCurveToRelative(-4.03f, 9f, -9f, 9f); reflectiveCurveToRelative(-9f, -4.03f, -9f, -9f)
            reflectiveCurveToRelative(4.03f, -9f, 9f, -9f); close()
            moveTo(12f, 11f); verticalLineToRelative(5f)
            moveTo(12f, 7.8f); verticalLineToRelative(0.4f)
        }
    }

    val Bolt: ImageVector by lazy {
        icon("Bolt") {
            moveTo(11f, 21f); horizontalLineToRelative(-1f); lineToRelative(1f, -7f); horizontalLineTo(7.5f)
            curveToRelative(-0.88f, 0f, -0.33f, -0.75f, -0.31f, -0.78f); lineTo(12.92f, 3f)
            horizontalLineToRelative(1f); lineToRelative(-1f, 7f); horizontalLineToRelative(3.51f)
            curveToRelative(0.4f, 0f, 0.62f, 0.19f, 0.4f, 0.66f); lineTo(11f, 21f); close()
        }
    }

    val PowerSettingsNew: ImageVector by lazy {
        strokedIcon("PowerSettingsNew", 2.1f) {
            moveTo(12f, 3f); verticalLineToRelative(8f)
            moveTo(16.95f, 6.05f); curveToRelative(2.73f, 2.73f, 2.73f, 7.17f, 0f, 9.9f)
            curveToRelative(-2.73f, 2.73f, -7.17f, 2.73f, -9.9f, 0f)
            curveToRelative(-2.73f, -2.73f, -2.73f, -7.17f, 0f, -9.9f)
        }
    }

    val Book: ImageVector by lazy {
        icon("Book") {
            moveTo(18f, 2f); horizontalLineTo(6f); curveToRelative(-1.1f, 0f, -2f, 0.9f, -2f, 2f)
            verticalLineToRelative(16f); curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f); horizontalLineToRelative(12f)
            curveToRelative(1.1f, 0f, 2f, -0.9f, 2f, -2f); verticalLineTo(4f); curveToRelative(0f, -1.1f, -0.9f, -2f, -2f, -2f); close()
            moveTo(6f, 4f); horizontalLineToRelative(5f); verticalLineToRelative(8f); lineToRelative(-2.5f, -1.5f)
            lineTo(6f, 12f); verticalLineTo(4f); close()
        }
    }

    val AutoStories: ImageVector by lazy {
        strokedIcon("AutoStories", 1.85f) {
            moveTo(12f, 6f); curveToRelative(-2f, -1.5f, -5.5f, -1.5f, -8f, -0.5f); verticalLineToRelative(13f)
            curveToRelative(2.5f, -1f, 6f, -1f, 8f, 0.5f)
            moveTo(12f, 6f); curveToRelative(2f, -1.5f, 5.5f, -1.5f, 8f, -0.5f); verticalLineToRelative(13f)
            curveToRelative(-2.5f, -1f, -6f, -1f, -8f, 0.5f)
            moveTo(12f, 6f); verticalLineToRelative(13f)
        }
    }

    val ChatBubbleOutline: ImageVector by lazy {
        strokedIcon("ChatBubbleOutline", 1.9f) {
            moveTo(4f, 4f); horizontalLineToRelative(16f); verticalLineToRelative(12f); horizontalLineTo(7f)
            lineToRelative(-3f, 3f); close()
        }
    }

    val Psychology: ImageVector by lazy {
        strokedIcon("Psychology", 1.85f) {
            moveTo(9.5f, 4.5f); curveToRelative(-2.8f, 0f, -5f, 2.2f, -5f, 5f)
            curveToRelative(0f, 1.9f, 1f, 3.6f, 2.5f, 4.5f); verticalLineTo(18f); horizontalLineToRelative(5f)
            verticalLineToRelative(-4f); curveToRelative(1.5f, -0.9f, 2.5f, -2.6f, 2.5f, -4.5f)
            curveToRelative(0f, -2.8f, -2.2f, -5f, -5f, -5f); close()
            moveTo(8f, 20.5f); horizontalLineToRelative(3f)
        }
    }

    val PushPin: ImageVector by lazy {
        icon("PushPin") {
            moveTo(16f, 9f); verticalLineTo(4f); horizontalLineToRelative(1f); verticalLineTo(2f); horizontalLineTo(7f)
            verticalLineToRelative(2f); horizontalLineToRelative(1f); verticalLineToRelative(5f)
            curveToRelative(0f, 1.66f, -1.34f, 3f, -3f, 3f); verticalLineToRelative(2f); horizontalLineToRelative(5.97f)
            verticalLineToRelative(7f); lineToRelative(1f, 1f); lineToRelative(1f, -1f); verticalLineToRelative(-7f)
            horizontalLineTo(19f); verticalLineToRelative(-2f); curveToRelative(-1.66f, 0f, -3f, -1.34f, -3f, -3f); close()
        }
    }

    val PushPinOutlined: ImageVector by lazy {
        strokedIcon("PushPinOutlined", 1.85f) {
            moveTo(9f, 4f); horizontalLineToRelative(6f); verticalLineToRelative(5f); lineToRelative(2f, 3f)
            horizontalLineTo(7f); lineToRelative(2f, -3f); close()
            moveTo(12f, 12f); verticalLineToRelative(9f)
        }
    }

    val Mic: ImageVector by lazy {
        icon("Mic") {
            moveTo(12f, 14f)
            curveToRelative(1.66f, 0f, 3f, -1.34f, 3f, -3f)
            verticalLineTo(5f)
            curveToRelative(0f, -1.66f, -1.34f, -3f, -3f, -3f)
            reflectiveCurveToRelative(-3f, 1.34f, -3f, 3f)
            verticalLineToRelative(6f)
            curveToRelative(0f, 1.66f, 1.34f, 3f, 3f, 3f)
            close()
            moveTo(17f, 11f)
            curveToRelative(0f, 2.76f, -2.24f, 5f, -5f, 5f)
            reflectiveCurveToRelative(-5f, -2.24f, -5f, -5f)
            horizontalLineTo(5f)
            curveToRelative(0f, 3.53f, 2.61f, 6.43f, 6f, 6.92f)
            verticalLineTo(21f)
            horizontalLineToRelative(2f)
            verticalLineToRelative(-3.08f)
            curveToRelative(3.39f, -0.49f, 6f, -3.39f, 6f, -6.92f)
            horizontalLineToRelative(-2f)
            close()
        }
    }

    val MicOff: ImageVector by lazy {
        strokedIcon("MicOff", 1.9f) {
            moveTo(9f, 9f); verticalLineTo(5f)
            curveToRelative(0f, -1.66f, 1.34f, -3f, 3f, -3f)
            reflectiveCurveToRelative(3f, 1.34f, 3f, 3f)
            verticalLineToRelative(5f)
            moveTo(12f, 16f)
            curveToRelative(-2.76f, 0f, -5f, -2.24f, -5f, -5f)
            moveTo(17f, 11f)
            curveToRelative(0f, 0.96f, -0.27f, 1.86f, -0.74f, 2.62f)
            moveTo(12f, 16f); verticalLineTo(20f)
            moveTo(8f, 20f); horizontalLineToRelative(8f)
            moveTo(3f, 3f); lineTo(21f, 21f)
        }
    }

    val Pause: ImageVector by lazy {
        icon("Pause") {
            moveTo(6f, 19f); horizontalLineToRelative(4f); verticalLineTo(5f); horizontalLineTo(6f); verticalLineToRelative(14f); close()
            moveTo(14f, 5f); verticalLineToRelative(14f); horizontalLineToRelative(4f); verticalLineTo(5f); horizontalLineToRelative(-4f); close()
        }
    }

    val VolumeUp: ImageVector by lazy {
        icon("VolumeUp") {
            moveTo(3f, 9f); verticalLineToRelative(6f); horizontalLineToRelative(4f); lineToRelative(5f, 5f)
            verticalLineTo(4f); lineTo(7f, 9f); horizontalLineTo(3f); close()
            moveTo(16.5f, 12f)
            curveToRelative(0f, -1.77f, -1.02f, -3.29f, -2.5f, -4.03f)
            verticalLineToRelative(8.05f)
            curveToRelative(1.48f, -0.73f, 2.5f, -2.25f, 2.5f, -4.02f)
            close()
            moveTo(14f, 3.23f); verticalLineToRelative(2.06f)
            curveToRelative(2.89f, 0.86f, 5f, 3.54f, 5f, 6.71f)
            reflectiveCurveToRelative(-2.11f, 5.85f, -5f, 6.71f)
            verticalLineToRelative(2.06f)
            curveToRelative(4.01f, -0.91f, 7f, -4.49f, 7f, -8.77f)
            reflectiveCurveToRelative(-2.99f, -7.86f, -7f, -8.77f)
            close()
        }
    }

    val VolumeOff: ImageVector by lazy {
        strokedIcon("VolumeOff", 1.9f) {
            moveTo(11f, 5f); lineTo(6f, 9f); horizontalLineTo(2f); verticalLineToRelative(6f); horizontalLineToRelative(4f); lineToRelative(5f, 4f); close()
            moveTo(22f, 9f); lineTo(16f, 15f)
            moveTo(16f, 9f); lineTo(22f, 15f)
        }
    }

    val GraphicEq: ImageVector by lazy {
        icon("GraphicEq") {
            moveTo(7f, 18f); horizontalLineToRelative(2f); verticalLineTo(6f); horizontalLineTo(7f); verticalLineToRelative(12f); close()
            moveTo(11f, 22f); horizontalLineToRelative(2f); verticalLineTo(2f); horizontalLineToRelative(-2f); verticalLineToRelative(20f); close()
            moveTo(3f, 14f); horizontalLineToRelative(2f); verticalLineToRelative(-4f); horizontalLineTo(3f); verticalLineToRelative(4f); close()
            moveTo(15f, 18f); horizontalLineToRelative(2f); verticalLineTo(6f); horizontalLineToRelative(-2f); verticalLineToRelative(12f); close()
            moveTo(19f, 10f); verticalLineToRelative(4f); horizontalLineToRelative(2f); verticalLineToRelative(-4f); horizontalLineToRelative(-2f); close()
        }
    }

    val RecordVoiceOver: ImageVector by lazy {
        icon("RecordVoiceOver") {
            moveTo(9f, 9f); curveToRelative(1.66f, 0f, 3f, -1.34f, 3f, -3f)
            reflectiveCurveToRelative(-1.34f, -3f, -3f, -3f); reflectiveCurveToRelative(-3f, 1.34f, -3f, 3f)
            reflectiveCurveToRelative(1.34f, 3f, 3f, 3f); close()
            moveTo(9f, 15f); curveToRelative(-2.67f, 0f, -8f, 1.34f, -8f, 4f); verticalLineToRelative(2f)
            horizontalLineToRelative(16f); verticalLineToRelative(-2f); curveToRelative(0f, -2.66f, -5.33f, -4f, -8f, -4f); close()
            moveTo(16.76f, 5.36f); lineToRelative(-1.68f, 1.69f)
            curveToRelative(0.84f, 1.18f, 0.84f, 2.71f, 0f, 3.89f); lineToRelative(1.68f, 1.69f)
            curveToRelative(2.02f, -2.02f, 2.02f, -5.07f, 0f, -7.27f); close()
            moveTo(20.07f, 2f); lineToRelative(-1.63f, 1.63f)
            curveToRelative(2.77f, 3.02f, 2.77f, 7.56f, 0f, 10.74f); lineTo(20.07f, 16f)
            curveToRelative(3.9f, -3.89f, 3.91f, -9.95f, 0f, -14f); close()
        }
    }

    val AttachFile: ImageVector by lazy {
        strokedIcon("AttachFile", 1.9f) {
            moveTo(21.44f, 11.05f); lineToRelative(-9.19f, 9.19f)
            curveToRelative(-2.34f, 2.34f, -6.14f, 2.34f, -8.49f, 0f)
            curveToRelative(-2.34f, -2.34f, -2.34f, -6.14f, 0f, -8.49f)
            lineToRelative(9.19f, -9.19f)
            curveToRelative(1.56f, -1.56f, 4.09f, -1.56f, 5.66f, 0f)
            curveToRelative(1.56f, 1.56f, 1.56f, 4.09f, 0f, 5.66f)
            lineToRelative(-9.2f, 9.19f)
            curveToRelative(-0.78f, 0.78f, -2.05f, 0.78f, -2.83f, 0f)
            curveToRelative(-0.78f, -0.78f, -0.78f, -2.05f, 0f, -2.83f)
            lineToRelative(8.49f, -8.48f)
        }
    }
}
