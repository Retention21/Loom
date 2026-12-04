package com.example.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.example.R

val NType82HeadlineFontFamily = FontFamily(
    Font(R.font.ntype82_headline, FontWeight.Normal),
    Font(R.font.ntype82_headline, FontWeight.Bold),
)

val NType82RegularFontFamily = FontFamily(
    Font(R.font.ntype82_regular, FontWeight.Normal),
    Font(R.font.ntype82_regular, FontWeight.Medium),
)

val JetBrainsMonoFontFamily = FontFamily(
    Font(R.font.jetbrains_mono, FontWeight.Normal),
    Font(R.font.jetbrains_mono, FontWeight.Medium),
)

@Immutable
data class LoomTypography(
    val headlineMedium: TextStyle,
    val titleLarge: TextStyle,
    val titleMedium: TextStyle,
    val titleSmall: TextStyle,
    val bodyLarge: TextStyle,
    val bodyMedium: TextStyle,
    val bodySmall: TextStyle,
    val labelLarge: TextStyle,
    val labelMedium: TextStyle,
    val labelSmall: TextStyle,
)

val PocketLmTypography = LoomTypography(
    headlineMedium = TextStyle(
        fontFamily = NType82HeadlineFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 24.sp,
        lineHeight = 32.sp,
        letterSpacing = (-0.3).sp,
    ),
    titleLarge = TextStyle(
        fontFamily = NType82HeadlineFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
        letterSpacing = (-0.2).sp,
    ),
    titleMedium = TextStyle(
        fontFamily = NType82HeadlineFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        letterSpacing = 0.sp,
    ),
    titleSmall = TextStyle(
        fontFamily = NType82RegularFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.1.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = NType82RegularFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.1.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = NType82RegularFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 21.sp,
        letterSpacing = 0.15.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = NType82RegularFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.2.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = NType82RegularFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.1.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = NType82RegularFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.3.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = JetBrainsMonoFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 11.sp,
        lineHeight = 15.sp,
        letterSpacing = 0.2.sp,
    ),
)

val MonoCodeStyle = TextStyle(
    fontFamily = JetBrainsMonoFontFamily,
    fontWeight = FontWeight.Normal,
    fontSize = 13.sp,
    lineHeight = 19.sp,
)

fun scaledLoomTypography(
    uiFontSizeSp: Float = 14f,
): LoomTypography {
    val safeFontSize = uiFontSizeSp.coerceIn(12f, 18f)
    val scale = safeFontSize / 14f

    fun TextStyle.scaled(): TextStyle {
        val scaledSp = (fontSize.value * scale).sp
        return copy(
            fontSize = scaledSp,
            lineHeight = (scaledSp.value * 1.42f).sp,
        )
    }

    return LoomTypography(
        headlineMedium = PocketLmTypography.headlineMedium.scaled(),
        titleLarge = PocketLmTypography.titleLarge.scaled(),
        titleMedium = PocketLmTypography.titleMedium.scaled(),
        titleSmall = PocketLmTypography.titleSmall.scaled(),
        bodyLarge = PocketLmTypography.bodyLarge.scaled(),
        bodyMedium = PocketLmTypography.bodyMedium.scaled(),
        bodySmall = PocketLmTypography.bodySmall.scaled(),
        labelLarge = PocketLmTypography.labelLarge.scaled(),
        labelMedium = PocketLmTypography.labelMedium.scaled(),
        labelSmall = PocketLmTypography.labelSmall.scaled(),
    )
}

fun scaledLoomTypography(
    uiFontSizeSp: Float = 14f,
): LoomTypography {
    val safeFontSize = uiFontSizeSp.coerceIn(12f, 18f)
    val scale = safeFontSize / 14f

    fun TextStyle.scaled(): TextStyle {
        val scaledSp = (fontSize.value * scale).sp
        return copy(
            fontSize = scaledSp,
            lineHeight = (scaledSp.value * 1.42f).sp,
        )
    }

    return LoomTypography(
        headlineMedium = PocketLmTypography.headlineMedium.scaled(),
        titleLarge = PocketLmTypography.titleLarge.scaled(),
        titleMedium = PocketLmTypography.titleMedium.scaled(),
        titleSmall = PocketLmTypography.titleSmall.scaled(),
        bodyLarge = PocketLmTypography.bodyLarge.scaled(),
        bodyMedium = PocketLmTypography.bodyMedium.scaled(),
        bodySmall = PocketLmTypography.bodySmall.scaled(),
        labelLarge = PocketLmTypography.labelLarge.scaled(),
        labelMedium = PocketLmTypography.labelMedium.scaled(),
        labelSmall = PocketLmTypography.labelSmall.scaled(),
    )
}
