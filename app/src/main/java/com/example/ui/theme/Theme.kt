package com.example.ui.theme

import android.app.Activity
import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat

private val DarkColorScheme = LoomColorScheme(
    primary = SageMint80,
    onPrimary = SageMintOn80,
    primaryContainer = SageMintContainer80,
    onPrimaryContainer = SageMintOnContainer80,
    secondary = SlateTeal80,
    onSecondary = SlateTealOn80,
    secondaryContainer = SlateTealContainer80,
    onSecondaryContainer = SlateTealOnContainer80,
    tertiary = AmberSoft80,
    onTertiary = AmberSoftOn80,
    tertiaryContainer = AmberSoftContainer80,
    onTertiaryContainer = AmberSoftOnContainer80,
    error = ErrorDark80,
    onError = OnErrorDark80,
    errorContainer = ErrorContainerDark80,
    onErrorContainer = OnErrorContainerDark80,
    background = DarkBackground,
    onBackground = DarkOnSurface,
    surface = DarkSurface,
    onSurface = DarkOnSurface,
    onSurfaceVariant = DarkOnSurfaceVariant,
    surfaceContainerLow = DarkSurfaceContainerLow,
    surfaceContainer = DarkSurfaceContainer,
    surfaceContainerHigh = DarkSurfaceContainerHigh,
    surfaceContainerHighest = DarkSurfaceContainerHighest,
    outline = DarkOutline,
    outlineVariant = DarkOutlineVariant,
)

private val LightColorScheme = LoomColorScheme(
    primary = SageMint40,
    onPrimary = SageMintOn40,
    primaryContainer = SageMintContainer40,
    onPrimaryContainer = SageMintOnContainer40,
    secondary = SlateTeal40,
    onSecondary = SlateTealOn40,
    secondaryContainer = SlateTealContainer40,
    onSecondaryContainer = SlateTealOnContainer40,
    tertiary = AmberSoft40,
    onTertiary = AmberSoftOn40,
    tertiaryContainer = AmberSoftContainer40,
    onTertiaryContainer = AmberSoftOnContainer40,
    error = ErrorLight40,
    onError = OnErrorLight40,
    errorContainer = ErrorContainerLight40,
    onErrorContainer = OnErrorContainerLight40,
    background = LightBackground,
    onBackground = LightOnSurface,
    surface = LightSurface,
    onSurface = LightOnSurface,
    onSurfaceVariant = LightOnSurfaceVariant,
    surfaceContainerLow = LightSurfaceContainerLow,
    surfaceContainer = LightSurfaceContainer,
    surfaceContainerHigh = LightSurfaceContainerHigh,
    surfaceContainerHighest = LightSurfaceContainerHighest,
    outline = LightOutline,
    outlineVariant = LightOutlineVariant,
)

val LocalLoomColors = staticCompositionLocalOf { DarkColorScheme }
val LocalLoomTypography = staticCompositionLocalOf { PocketLmTypography }
val LocalContentColor = compositionLocalOf { DarkOnSurface }

object LoomTheme {
    val colors: LoomColorScheme
        @Composable
        @ReadOnlyComposable
        get() = LocalLoomColors.current

    val typography: LoomTypography
        @Composable
        @ReadOnlyComposable
        get() = LocalLoomTypography.current
}

enum class ThemePreference {
    SYSTEM,
    DARK,
    LIGHT,
}

@RequiresApi(Build.VERSION_CODES.S)
private fun buildPlatformDynamicScheme(context: Context, darkTheme: Boolean): LoomColorScheme {
    fun c(resId: Int): Color = Color(ContextCompat.getColor(context, resId))
    return if (darkTheme) {
        LoomColorScheme(
            primary = c(android.R.color.system_accent1_200),
            onPrimary = c(android.R.color.system_accent1_800),
            primaryContainer = c(android.R.color.system_accent1_700),
            onPrimaryContainer = c(android.R.color.system_accent1_100),
            secondary = c(android.R.color.system_accent2_200),
            onSecondary = c(android.R.color.system_accent2_800),
            secondaryContainer = c(android.R.color.system_accent2_700),
            onSecondaryContainer = c(android.R.color.system_accent2_100),
            tertiary = c(android.R.color.system_accent3_200),
            onTertiary = c(android.R.color.system_accent3_800),
            tertiaryContainer = c(android.R.color.system_accent3_700),
            onTertiaryContainer = c(android.R.color.system_accent3_100),
            error = ErrorDark80,
            onError = OnErrorDark80,
            errorContainer = ErrorContainerDark80,
            onErrorContainer = OnErrorContainerDark80,
            background = Color(0xFF0E1215),
            onBackground = c(android.R.color.system_neutral1_100),
            surface = c(android.R.color.system_neutral1_900),
            onSurface = c(android.R.color.system_neutral1_100),
            onSurfaceVariant = c(android.R.color.system_neutral2_200),
            surfaceContainerLow = Color(0xFF161A1E),
            surfaceContainer = c(android.R.color.system_neutral1_800),
            surfaceContainerHigh = Color(0xFF282E34),
            surfaceContainerHighest = c(android.R.color.system_neutral1_700),
            outline = c(android.R.color.system_neutral2_500),
            outlineVariant = c(android.R.color.system_neutral2_700),
        )
    } else {
        LoomColorScheme(
            primary = c(android.R.color.system_accent1_600),
            onPrimary = c(android.R.color.system_neutral1_0),
            primaryContainer = c(android.R.color.system_accent1_100),
            onPrimaryContainer = c(android.R.color.system_accent1_900),
            secondary = c(android.R.color.system_accent2_600),
            onSecondary = c(android.R.color.system_neutral1_0),
            secondaryContainer = c(android.R.color.system_accent2_100),
            onSecondaryContainer = c(android.R.color.system_accent2_900),
            tertiary = c(android.R.color.system_accent3_600),
            onTertiary = c(android.R.color.system_neutral1_0),
            tertiaryContainer = c(android.R.color.system_accent3_100),
            onTertiaryContainer = c(android.R.color.system_accent3_900),
            error = ErrorLight40,
            onError = OnErrorLight40,
            errorContainer = ErrorContainerLight40,
            onErrorContainer = OnErrorContainerLight40,
            background = c(android.R.color.system_neutral1_10),
            onBackground = c(android.R.color.system_neutral1_900),
            surface = c(android.R.color.system_neutral1_10),
            onSurface = c(android.R.color.system_neutral1_900),
            onSurfaceVariant = c(android.R.color.system_neutral2_700),
            surfaceContainerLow = c(android.R.color.system_neutral1_50),
            surfaceContainer = c(android.R.color.system_neutral1_100),
            surfaceContainerHigh = c(android.R.color.system_neutral2_100),
            surfaceContainerHighest = c(android.R.color.system_neutral1_200),
            outline = c(android.R.color.system_neutral2_500),
            outlineVariant = c(android.R.color.system_neutral2_200),
        )
    }
}

@Composable
fun PocketLmTheme(
    themePreference: ThemePreference = ThemePreference.SYSTEM,
    dynamicColor: Boolean = true,
    customSeedHex: String = "",
    content: @Composable () -> Unit,
) {
    val darkTheme = when (themePreference) {
        ThemePreference.SYSTEM -> isSystemInDarkTheme()
        ThemePreference.DARK -> true
        ThemePreference.LIGHT -> false
    }

    val customSeed = remember(dynamicColor, customSeedHex) {
        if (!dynamicColor) {
            CustomSeedColorPalette.parseHexColorOrNull(customSeedHex)
        } else {
            null
        }
    }

    val context = LocalContext.current
    val colorScheme = remember(darkTheme, dynamicColor, customSeed, context) {
        when {
            dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                runCatching { buildPlatformDynamicScheme(context, darkTheme) }
                    .getOrElse { if (darkTheme) DarkColorScheme else LightColorScheme }
            }
            customSeed != null && darkTheme -> CustomSeedColorPalette.buildDarkScheme(customSeed)
            customSeed != null && !darkTheme -> CustomSeedColorPalette.buildLightScheme(customSeed)
            darkTheme -> DarkColorScheme
            else -> LightColorScheme
        }
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                WindowCompat.getInsetsController(window, view).apply {
                    isAppearanceLightStatusBars = !darkTheme
                    isAppearanceLightNavigationBars = !darkTheme
                }
            }
        }
    }

    val selectionColors = remember(colorScheme.primary) {
        TextSelectionColors(
            handleColor = colorScheme.primary,
            backgroundColor = colorScheme.primary.copy(alpha = 0.28f),
        )
    }

    CompositionLocalProvider(
        LocalLoomColors provides colorScheme,
        LocalLoomTypography provides PocketLmTypography,
        LocalContentColor provides colorScheme.onSurface,
        LocalTextSelectionColors provides selectionColors,
    ) {
        content()
    }
}
