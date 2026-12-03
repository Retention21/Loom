package com.example.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

@Immutable
data class LoomColorScheme(
    val primary: Color,
    val onPrimary: Color,
    val primaryContainer: Color,
    val onPrimaryContainer: Color,
    val secondary: Color,
    val onSecondary: Color,
    val secondaryContainer: Color,
    val onSecondaryContainer: Color,
    val tertiary: Color,
    val onTertiary: Color,
    val tertiaryContainer: Color,
    val onTertiaryContainer: Color,
    val error: Color,
    val onError: Color,
    val errorContainer: Color,
    val onErrorContainer: Color,
    val background: Color,
    val onBackground: Color,
    val surface: Color,
    val onSurface: Color,
    val onSurfaceVariant: Color,
    val surfaceContainerLow: Color,
    val surfaceContainer: Color,
    val surfaceContainerHigh: Color,
    val surfaceContainerHighest: Color,
    val outline: Color,
    val outlineVariant: Color,
)

// Editorial Graphite & Sage-Mint Fallback Palette (used when Dynamic Color is unavailable or disabled)
val SageMint80 = Color(0xFF7EE8C6)
val SageMintOn80 = Color(0xFF00382B)
val SageMintContainer80 = Color(0xFF0A5140)
val SageMintOnContainer80 = Color(0xFFA6F7DC)

val SlateTeal80 = Color(0xFFB1CCC2)
val SlateTealOn80 = Color(0xFF1C352E)
val SlateTealContainer80 = Color(0xFF334B44)
val SlateTealOnContainer80 = Color(0xFFCDE8DE)

val AmberSoft80 = Color(0xFFE5C49F)
val AmberSoftOn80 = Color(0xFF422C14)
val AmberSoftContainer80 = Color(0xFF5B4228)
val AmberSoftOnContainer80 = Color(0xFFFFDDBA)

val ErrorDark80 = Color(0xFFFFB4AB)
val OnErrorDark80 = Color(0xFF690005)
val ErrorContainerDark80 = Color(0xFF93000A)
val OnErrorContainerDark80 = Color(0xFFFFDAD6)

val DarkBackground = Color(0xFF0E1215)
val DarkSurface = Color(0xFF11161A)
val DarkSurfaceContainerLow = Color(0xFF161C21)
val DarkSurfaceContainer = Color(0xFF1B2228)
val DarkSurfaceContainerHigh = Color(0xFF232B33)
val DarkSurfaceContainerHighest = Color(0xFF2B353F)
val DarkOnSurface = Color(0xFFE6ECE9)
val DarkOnSurfaceVariant = Color(0xFFA3B0AA)
val DarkOutline = Color(0xFF3A4641)
val DarkOutlineVariant = Color(0xFF28322E)

val SageMint40 = Color(0xFF1D6B56)
val SageMintOn40 = Color(0xFFFFFFFF)
val SageMintContainer40 = Color(0xFFA8F2DA)
val SageMintOnContainer40 = Color(0xFF002117)

val SlateTeal40 = Color(0xFF4B635B)
val SlateTealOn40 = Color(0xFFFFFFFF)
val SlateTealContainer40 = Color(0xFFCDE8DE)
val SlateTealOnContainer40 = Color(0xFF072019)

val AmberSoft40 = Color(0xFF765836)
val AmberSoftOn40 = Color(0xFFFFFFFF)
val AmberSoftContainer40 = Color(0xFFFFDDBA)
val AmberSoftOnContainer40 = Color(0xFF2B1700)

val ErrorLight40 = Color(0xFFBA1A1A)
val OnErrorLight40 = Color(0xFFFFFFFF)
val ErrorContainerLight40 = Color(0xFFFFDAD6)
val OnErrorContainerLight40 = Color(0xFF410002)

val LightBackground = Color(0xFFF7F9F8)
val LightSurface = Color(0xFFF7F9F8)
val LightSurfaceContainerLow = Color(0xFFF0F4F2)
val LightSurfaceContainer = Color(0xFFE9EFEC)
val LightSurfaceContainerHigh = Color(0xFFE1E8E4)
val LightSurfaceContainerHighest = Color(0xFFD7E0DB)
val LightOnSurface = Color(0xFF171D1B)
val LightOnSurfaceVariant = Color(0xFF4A5651)
val LightOutline = Color(0xFF75827C)
val LightOutlineVariant = Color(0xFFC4CFC9)

// Context RAM Predictor indicator colors (accessible contrast on dark & light surfaces)
val RamLightGreen = Color(0xFF2E9E63)
val RamMidOrange = Color(0xFFE07A22)
val RamHeavyRed = Color(0xFFD94343)

object CustomSeedColorPalette {

    fun parseHexColorOrNull(raw: String): Color? {
        val cleaned = raw.trim().removePrefix("#")
        if (cleaned.length != 6) return null
        val rgb = cleaned.toIntOrNull(16) ?: return null
        val r = ((rgb shr 16) and 0xFF) / 255f
        val g = ((rgb shr 8) and 0xFF) / 255f
        val b = (rgb and 0xFF) / 255f
        return Color(red = r, green = g, blue = b, alpha = 1f)
    }

    fun formatHex(color: Color): String {
        val argb = color.toArgb()
        return String.format("#%06X", argb and 0xFFFFFF)
    }

    fun rgbToHsv(color: Color): FloatArray {
        val r = color.red
        val g = color.green
        val b = color.blue
        val cMax = max(r, max(g, b))
        val cMin = min(r, min(g, b))
        val delta = cMax - cMin

        val hue = when {
            delta < 1e-5f -> 0f
            cMax == r -> 60f * (((g - b) / delta) % 6f)
            cMax == g -> 60f * (((b - r) / delta) + 2f)
            else -> 60f * (((r - g) / delta) + 4f)
        }.let { if (it < 0f) it + 360f else it }

        val sat = if (cMax <= 1e-5f) 0f else delta / cMax
        return floatArrayOf(hue, sat.coerceIn(0f, 1f), cMax.coerceIn(0f, 1f))
    }

    fun hsvToColor(hue: Float, saturation: Float, value: Float): Color {
        val h = ((hue % 360f) + 360f) % 360f
        val s = saturation.coerceIn(0f, 1f)
        val v = value.coerceIn(0f, 1f)
        val c = v * s
        val x = c * (1f - abs((h / 60f) % 2f - 1f))
        val m = v - c
        val (rp, gp, bp) = when {
            h < 60f -> Triple(c, x, 0f)
            h < 120f -> Triple(x, c, 0f)
            h < 180f -> Triple(0f, c, x)
            h < 240f -> Triple(0f, x, c)
            h < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        return Color(
            red = (rp + m).coerceIn(0f, 1f),
            green = (gp + m).coerceIn(0f, 1f),
            blue = (bp + m).coerceIn(0f, 1f),
            alpha = 1f,
        )
    }

    fun buildDarkScheme(seed: Color): LoomColorScheme {
        val hsv = rgbToHsv(seed)
        val h = hsv[0]
        val s = hsv[1].coerceAtLeast(0.28f)
        val primary = hsvToColor(h, (s * 0.65f).coerceIn(0.25f, 0.72f), 0.92f)
        val onPrimary = hsvToColor(h, s.coerceIn(0.4f, 0.9f), 0.20f)
        val primaryContainer = hsvToColor(h, (s * 0.78f).coerceIn(0.30f, 0.85f), 0.34f)
        val onPrimaryContainer = hsvToColor(h, (s * 0.35f).coerceIn(0.15f, 0.45f), 0.96f)
        val secondary = hsvToColor((h + 24f) % 360f, 0.28f, 0.82f)
        val secondaryContainer = hsvToColor((h + 24f) % 360f, 0.32f, 0.28f)
        val tertiary = hsvToColor((h + 60f) % 360f, 0.38f, 0.88f)
        val tertiaryContainer = hsvToColor((h + 60f) % 360f, 0.42f, 0.30f)

        val bg = hsvToColor(h, 0.14f, 0.08f)
        val surface = hsvToColor(h, 0.14f, 0.10f)
        val surfLow = hsvToColor(h, 0.14f, 0.13f)
        val surfMid = hsvToColor(h, 0.15f, 0.16f)
        val surfHigh = hsvToColor(h, 0.16f, 0.20f)
        val surfHighest = hsvToColor(h, 0.17f, 0.25f)

        return LoomColorScheme(
            primary = primary,
            onPrimary = onPrimary,
            primaryContainer = primaryContainer,
            onPrimaryContainer = onPrimaryContainer,
            secondary = secondary,
            onSecondary = hsvToColor((h + 24f) % 360f, 0.35f, 0.18f),
            secondaryContainer = secondaryContainer,
            onSecondaryContainer = hsvToColor((h + 24f) % 360f, 0.20f, 0.92f),
            tertiary = tertiary,
            onTertiary = hsvToColor((h + 60f) % 360f, 0.40f, 0.18f),
            tertiaryContainer = tertiaryContainer,
            onTertiaryContainer = hsvToColor((h + 60f) % 360f, 0.24f, 0.94f),
            error = ErrorDark80,
            onError = OnErrorDark80,
            errorContainer = ErrorContainerDark80,
            onErrorContainer = OnErrorContainerDark80,
            background = bg,
            onBackground = DarkOnSurface,
            surface = surface,
            onSurface = DarkOnSurface,
            onSurfaceVariant = DarkOnSurfaceVariant,
            surfaceContainerLow = surfLow,
            surfaceContainer = surfMid,
            surfaceContainerHigh = surfHigh,
            surfaceContainerHighest = surfHighest,
            outline = hsvToColor(h, 0.15f, 0.32f),
            outlineVariant = hsvToColor(h, 0.14f, 0.22f),
        )
    }

    fun buildLightScheme(seed: Color): LoomColorScheme {
        val hsv = rgbToHsv(seed)
        val h = hsv[0]
        val s = hsv[1].coerceAtLeast(0.32f)
        val primary = hsvToColor(h, s.coerceIn(0.42f, 0.88f), 0.48f)
        val primaryContainer = hsvToColor(h, (s * 0.42f).coerceIn(0.18f, 0.48f), 0.94f)
        val onPrimaryContainer = hsvToColor(h, s.coerceIn(0.5f, 0.95f), 0.18f)
        val secondary = hsvToColor((h + 24f) % 360f, 0.34f, 0.45f)
        val secondaryContainer = hsvToColor((h + 24f) % 360f, 0.22f, 0.91f)
        val tertiary = hsvToColor((h + 60f) % 360f, 0.44f, 0.48f)
        val tertiaryContainer = hsvToColor((h + 60f) % 360f, 0.28f, 0.92f)

        val bg = hsvToColor(h, 0.04f, 0.98f)
        val surface = hsvToColor(h, 0.04f, 0.98f)
        val surfLow = hsvToColor(h, 0.05f, 0.95f)
        val surfMid = hsvToColor(h, 0.06f, 0.92f)
        val surfHigh = hsvToColor(h, 0.07f, 0.89f)
        val surfHighest = hsvToColor(h, 0.08f, 0.85f)

        return LoomColorScheme(
            primary = primary,
            onPrimary = Color.White,
            primaryContainer = primaryContainer,
            onPrimaryContainer = onPrimaryContainer,
            secondary = secondary,
            onSecondary = Color.White,
            secondaryContainer = secondaryContainer,
            onSecondaryContainer = hsvToColor((h + 24f) % 360f, 0.45f, 0.16f),
            tertiary = tertiary,
            onTertiary = Color.White,
            tertiaryContainer = tertiaryContainer,
            onTertiaryContainer = hsvToColor((h + 60f) % 360f, 0.48f, 0.16f),
            error = ErrorLight40,
            onError = OnErrorLight40,
            errorContainer = ErrorContainerLight40,
            onErrorContainer = OnErrorContainerLight40,
            background = bg,
            onBackground = LightOnSurface,
            surface = surface,
            onSurface = LightOnSurface,
            onSurfaceVariant = LightOnSurfaceVariant,
            surfaceContainerLow = surfLow,
            surfaceContainer = surfMid,
            surfaceContainerHigh = surfHigh,
            surfaceContainerHighest = surfHighest,
            outline = hsvToColor(h, 0.12f, 0.50f),
            outlineVariant = hsvToColor(h, 0.08f, 0.80f),
        )
    }
}
