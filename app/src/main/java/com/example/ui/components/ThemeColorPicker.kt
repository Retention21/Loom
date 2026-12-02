package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.ui.theme.CustomSeedColorPalette
import com.example.ui.theme.SageMint40

@Composable
fun ThemeColorPickerCard(
    currentHex: String,
    onSelectHex: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val activeColor = remember(currentHex) {
        CustomSeedColorPalette.parseHexColorOrNull(currentHex) ?: SageMint40
    }
    var hexDraft by remember(currentHex) {
        mutableStateOf(
            if (currentHex.isBlank()) CustomSeedColorPalette.formatHex(SageMint40) else currentHex.uppercase()
        )
    }
    val parsedDraft = CustomSeedColorPalette.parseHexColorOrNull(hexDraft)
    val isHexValid = parsedDraft != null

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
                            .size(26.dp)
                            .clip(CircleShape)
                            .background(parsedDraft ?: activeColor)
                            .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                            .testTag("theme_hex_preview")
                    )
                    Spacer(modifier = Modifier.width(10.dp))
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

            OutlinedTextField(
                value = hexDraft,
                onValueChange = { input ->
                    val normalized = input.uppercase().take(7)
                    hexDraft = normalized
                    CustomSeedColorPalette.parseHexColorOrNull(normalized)?.let { parsed ->
                        onSelectHex(CustomSeedColorPalette.formatHex(parsed))
                    }
                },
                label = { Text("Theme Seed Hex (#RRGGBB)") },
                placeholder = { Text("#1D6B56") },
                singleLine = true,
                isError = hexDraft.isNotBlank() && !isHexValid,
                supportingText = if (hexDraft.isNotBlank() && !isHexValid) {
                    { Text("Enter a 6-digit hex color like #3B6AE8") }
                } else {
                    null
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("theme_hex_input"),
            )
        }
    }
}
