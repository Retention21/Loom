package com.example.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

private val DarkColorScheme = darkColorScheme(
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
    background = DarkBackground,
    onBackground = DarkOnSurface,
    surface = DarkSurface,
    onSurface = DarkOnSurface,
    onSurfaceVariant = DarkOnSurfaceVariant,
    surfaceContainerLow = DarkSurfaceContainerLow,
    surfaceContainer = DarkSurfaceContainer,
    surfaceContainerHigh = DarkSurfaceContainerHigh,
    outline = DarkOutline,
    outlineVariant = DarkOutlineVariant,
)

private val LightColorScheme = lightColorScheme(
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
    background = LightBackground,
    onBackground = LightOnSurface,
    surface = LightSurface,
    onSurface = LightOnSurface,
    onSurfaceVariant = LightOnSurfaceVariant,
    surfaceContainerLow = LightSurfaceContainerLow,
    surfaceContainer = LightSurfaceContainer,
    surfaceContainerHigh = LightSurfaceContainerHigh,
    outline = LightOutline,
    outlineVariant = LightOutlineVariant,
)

enum class ThemePreference {
    SYSTEM,
    DARK,
    LIGHT,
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

    val customSeed = if (!dynamicColor) {
        CustomSeedColorPalette.parseHexColorOrNull(customSeedHex)
    } else {
        null
    }

    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        customSeed != null && darkTheme -> CustomSeedColorPalette.buildDarkScheme(customSeed)
        customSeed != null && !darkTheme -> CustomSeedColorPalette.buildLightScheme(customSeed)
        darkTheme -> DarkColorScheme
        else -> LightColorScheme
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

    MaterialTheme(
        colorScheme = colorScheme,
        typography = PocketLmTypography,
        content = content,
    )
}
