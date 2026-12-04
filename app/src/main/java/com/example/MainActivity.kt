package com.example

import android.content.ComponentCallbacks2
import android.os.Build
import android.os.Bundle
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.ChatScreen
import com.example.ui.PocketLmViewModel
import com.example.ui.theme.PocketLmTheme

class MainActivity : ComponentActivity() {

    private val viewModel: PocketLmViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val tuning by viewModel.tuningConfig.collectAsStateWithLifecycle()
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            val modelState by viewModel.modelState.collectAsStateWithLifecycle()
            val lifecycleOwner = LocalLifecycleOwner.current

            val isGenerating = uiState.isGenerating

            LaunchedEffect(isGenerating) {
                applyAdaptiveRefreshRate(isGenerating = isGenerating)
            }

            DisposableEffect(lifecycleOwner) {
                val observer = LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_STOP) {
                        viewModel.onAppBackgroundedOrClosing()
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose {
                    lifecycleOwner.lifecycle.removeObserver(observer)
                }
            }

            PocketLmTheme(
                themePreference = tuning.themePreference,
                customSeedHex = tuning.customThemeSeedHex,
                uiFontSizeSp = tuning.uiFontSizeSp,
                uiLineSpacingMultiplier = tuning.uiLineSpacingMultiplier,
            ) {
                ChatScreen(viewModel = viewModel)
            }
        }
    }

    private fun applyAdaptiveRefreshRate(isGenerating: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            val desiredRate = if (isGenerating) 60f else 120f
            if (window.decorView.requestedFrameRate != desiredRate) {
                window.decorView.requestedFrameRate = desiredRate
            }
            return
        }

        val currentDisplay = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            display
        } else {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay
        } ?: return

        val activeMode = currentDisplay.mode
        val sameResolutionModes = currentDisplay.supportedModes.filter {
            it.physicalWidth == activeMode.physicalWidth &&
                it.physicalHeight == activeMode.physicalHeight
        }
        if (sameResolutionModes.size <= 1) return

        val desiredModeId = if (isGenerating) {
            // Adaptive during token inference: scale down to 60Hz mode to prioritize SoC computing
            (sameResolutionModes
                .filter { it.refreshRate <= 61.5f }
                .maxByOrNull { it.refreshRate }
                ?: sameResolutionModes.minByOrNull { it.refreshRate })
                ?.modeId ?: 0
        } else {
            // Strictly force highest available refresh rate (120Hz or panel max) during idle/scrolling
            (sameResolutionModes
                .filter { it.refreshRate <= 121.5f }
                .maxByOrNull { it.refreshRate }
                ?: sameResolutionModes.maxByOrNull { it.refreshRate })
                ?.modeId ?: 0
        }

        val attrs = window.attributes
        if (attrs.preferredDisplayModeId != desiredModeId) {
            attrs.preferredDisplayModeId = desiredModeId
            window.attributes = attrs
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) {
            viewModel.onTrimMemoryWarning()
        }
    }
}
