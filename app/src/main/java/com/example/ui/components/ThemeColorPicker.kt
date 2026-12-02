package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.ui.theme.CustomSeedColorPalette
import com.example.ui.theme.SageMint40
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

private val PRESET_SEED_HEXES = listOf(
    "#1D6B56", // Sage Mint
    "#3B6AE8", // Cobalt
    "#8E4EC6", // Iris Violet
    "#D95C41", // Terracotta
    "#C88A1E", // Amber Gold
    "#1C7C8C", // Ocean Teal
)

@Composable
fun ThemeColorPickerCard(
    currentHex: String,
    onSelectHex: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val initialColor = remember(currentHex) {
        CustomSeedColorPalette.parseHexColorOrNull(currentHex) ?: SageMint40
    }
    val initialHsv = remember(initialColor) { CustomSeedColorPalette.rgbToHsv(initialColor) }

    var hue by remember(currentHex) { mutableFloatStateOf(initialHsv[0]) }
    var saturation by remember(currentHex) { mutableFloatStateOf(initialHsv[1].coerceAtLeast(0.15f)) }
    var brightness by remember(currentHex) { mutableFloatStateOf(initialHsv[2].coerceAtLeast(0.35f)) }
    var hexDraft by remember(currentHex) {
        mutableStateOf(
            if (currentHex.isBlank()) CustomSeedColorPalette.formatHex(SageMint40) else currentHex.uppercase()
        )
    }

    val activeColor = CustomSeedColorPalette.hsvToColor(hue, saturation, brightness)
    val isHexValid = CustomSeedColorPalette.parseHexColorOrNull(hexDraft) != null

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(activeColor)
                            .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (currentHex.isBlank()) "Default Sage" else CustomSeedColorPalette.formatHex(activeColor),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
                if (currentHex.isNotBlank()) {
                    TextButton(onClick = { onSelectHex("") }) {
                        Text("Reset")
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                HsvColorWheel(
                    hue = hue,
                    saturation = saturation,
                    brightness = brightness,
                    onChange = { newH, newS ->
                        hue = newH
                        saturation = newS
                        val updated = CustomSeedColorPalette.hsvToColor(newH, newS, brightness)
                        val hex = CustomSeedColorPalette.formatHex(updated)
                        hexDraft = hex
                        onSelectHex(hex)
                    },
                    modifier = Modifier
                        .size(136.dp)
                        .testTag("theme_color_wheel"),
                )

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    OutlinedTextField(
                        value = hexDraft,
                        onValueChange = { input ->
                            val normalized = input.uppercase().take(7)
                            hexDraft = normalized
                            CustomSeedColorPalette.parseHexColorOrNull(normalized)?.let { parsed ->
                                val parsedHsv = CustomSeedColorPalette.rgbToHsv(parsed)
                                hue = parsedHsv[0]
                                saturation = parsedHsv[1]
                                brightness = parsedHsv[2]
                                onSelectHex(CustomSeedColorPalette.formatHex(parsed))
                            }
                        },
                        label = { Text("Hex") },
                        singleLine = true,
                        isError = hexDraft.isNotBlank() && !isHexValid,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("theme_hex_input"),
                    )

                    Text(
                        text = "Brightness ${(brightness * 100).toInt()}%",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Slider(
                        value = brightness,
                        onValueChange = { v ->
                            brightness = v
                            val updated = CustomSeedColorPalette.hsvToColor(hue, saturation, v)
                            val hex = CustomSeedColorPalette.formatHex(updated)
                            hexDraft = hex
                            onSelectHex(hex)
                        },
                        valueRange = 0.25f..1.0f,
                    )
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                PRESET_SEED_HEXES.forEach { preset ->
                    val swatch = CustomSeedColorPalette.parseHexColorOrNull(preset) ?: Color.Gray
                    val selected = currentHex.equals(preset, ignoreCase = true)
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(swatch)
                            .border(
                                width = if (selected) 2.5.dp else 1.dp,
                                color = if (selected) {
                                    MaterialTheme.colorScheme.onSurface
                                } else {
                                    MaterialTheme.colorScheme.outlineVariant
                                },
                                shape = CircleShape,
                            )
                            .clickable {
                                val hsv = CustomSeedColorPalette.rgbToHsv(swatch)
                                hue = hsv[0]
                                saturation = hsv[1]
                                brightness = hsv[2]
                                hexDraft = preset
                                onSelectHex(preset)
                            }
                    )
                }
            }
        }
    }
}

@Composable
private fun HsvColorWheel(
    hue: Float,
    saturation: Float,
    brightness: Float,
    onChange: (Float, Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val hueColors = remember(brightness) {
        (0..360 step 30).map { deg ->
            CustomSeedColorPalette.hsvToColor(deg.toFloat(), 1f, brightness)
        }
    }

    fun pickAt(pos: Offset, width: Float, height: Float) {
        val cx = width / 2f
        val cy = height / 2f
        val radius = min(cx, cy).coerceAtLeast(1f)
        val dx = pos.x - cx
        val dy = pos.y - cy
        val dist = hypot(dx, dy)
        val newSat = (dist / radius).coerceIn(0f, 1f)
        var angleDeg = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
        if (angleDeg < 0f) angleDeg += 360f
        onChange(angleDeg, newSat)
    }

    Canvas(
        modifier = modifier
            .clip(CircleShape)
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    pickAt(offset, size.width.toFloat(), size.height.toFloat())
                }
            }
            .pointerInput(Unit) {
                detectDragGestures { change, _ ->
                    change.consume()
                    pickAt(change.position, size.width.toFloat(), size.height.toFloat())
                }
            }
    ) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val radius = min(size.width, size.height) / 2f

        drawCircle(
            brush = Brush.sweepGradient(colors = hueColors, center = center),
            radius = radius,
            center = center,
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color.White.copy(alpha = brightness), Color.Transparent),
                center = center,
                radius = radius,
            ),
            radius = radius,
            center = center,
        )

        val rad = (hue * PI / 180.0)
        val indicator = Offset(
            x = center.x + (cos(rad) * saturation * radius).toFloat(),
            y = center.y + (sin(rad) * saturation * radius).toFloat(),
        )
        drawCircle(
            color = CustomSeedColorPalette.hsvToColor(hue, saturation, brightness),
            radius = 8.dp.toPx(),
            center = indicator,
        )
        drawCircle(
            color = Color.White,
            radius = 8.dp.toPx(),
            center = indicator,
            style = Stroke(width = 2.dp.toPx()),
        )
    }
}
