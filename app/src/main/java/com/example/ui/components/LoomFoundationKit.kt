package com.example.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.example.ui.theme.LocalContentColor
import com.example.ui.theme.LoomTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.roundToInt

@Composable
fun LoomText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    style: TextStyle = LoomTheme.typography.bodyMedium,
    fontWeight: FontWeight? = null,
    textAlign: TextAlign? = null,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
) {
    val resolvedColor = if (color != Color.Unspecified) color else LocalContentColor.current
    val resolvedStyle = style.copy(
        color = resolvedColor,
        fontWeight = fontWeight ?: style.fontWeight,
        textAlign = textAlign ?: style.textAlign,
    )
    BasicText(
        text = text,
        style = resolvedStyle,
        maxLines = maxLines,
        overflow = overflow,
        modifier = modifier,
    )
}

@Composable
fun LoomText(
    text: AnnotatedString,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    style: TextStyle = LoomTheme.typography.bodyMedium,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
) {
    val resolvedColor = if (color != Color.Unspecified) color else LocalContentColor.current
    BasicText(
        text = text,
        style = style.copy(color = resolvedColor),
        maxLines = maxLines,
        overflow = overflow,
        modifier = modifier,
    )
}

@Composable
fun LoomIcon(
    imageVector: ImageVector,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
) {
    val painter = rememberVectorPainter(image = imageVector)
    val filter = if (tint != Color.Unspecified) ColorFilter.tint(tint) else null
    Image(
        painter = painter,
        contentDescription = contentDescription,
        colorFilter = filter,
        modifier = modifier.size(24.dp),
    )
}

@Composable
fun LoomSurface(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(0.dp),
    color: Color = LoomTheme.colors.surface,
    contentColor: Color = LoomTheme.colors.onSurface,
    border: BorderStroke? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val shapedModifier = modifier
        .clip(shape)
        .background(color, shape)
        .then(if (border != null) Modifier.border(border, shape) else Modifier)
    CompositionLocalProvider(LocalContentColor provides contentColor) {
        Box(modifier = shapedModifier, content = content)
    }
}

@Composable
fun LoomSurface(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = RoundedCornerShape(0.dp),
    color: Color = LoomTheme.colors.surface,
    contentColor: Color = LoomTheme.colors.onSurface,
    border: BorderStroke? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val shapedModifier = modifier
        .clip(shape)
        .background(color, shape)
        .then(if (border != null) Modifier.border(border, shape) else Modifier)
        .clickable(enabled = enabled, onClick = onClick)
    CompositionLocalProvider(LocalContentColor provides contentColor) {
        Box(modifier = shapedModifier, content = content)
    }
}

@Composable
fun LoomHorizontalDivider(
    modifier: Modifier = Modifier,
    thickness: Dp = 1.dp,
    color: Color = LoomTheme.colors.outlineVariant,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(thickness)
            .background(color)
    )
}

@Composable
fun LoomButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    containerColor: Color = LoomTheme.colors.primary,
    contentColor: Color = LoomTheme.colors.onPrimary,
    contentPadding: PaddingValues = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
    content: @Composable RowScope.() -> Unit,
) {
    val bg = if (enabled) containerColor else LoomTheme.colors.surfaceContainerHighest
    val fg = if (enabled) contentColor else LoomTheme.colors.onSurfaceVariant.copy(alpha = 0.6f)
    LoomSurface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(24.dp),
        color = bg,
        contentColor = fg,
        modifier = modifier.defaultMinSize(minWidth = 64.dp, minHeight = 48.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier
                .align(Alignment.Center)
                .padding(contentPadding),
            content = content,
        )
    }
}

@Composable
fun LoomFilledTonalButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    LoomButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        containerColor = LoomTheme.colors.secondaryContainer,
        contentColor = LoomTheme.colors.onSecondaryContainer,
        content = content,
    )
}

@Composable
fun LoomOutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    val borderColor = if (enabled) LoomTheme.colors.outline else LoomTheme.colors.outlineVariant
    val fg = if (enabled) LoomTheme.colors.primary else LoomTheme.colors.onSurfaceVariant.copy(alpha = 0.55f)
    LoomSurface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(24.dp),
        color = Color.Transparent,
        contentColor = fg,
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier.defaultMinSize(minWidth = 64.dp, minHeight = 48.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier
                .align(Alignment.Center)
                .padding(horizontal = 16.dp, vertical = 11.dp),
            content = content,
        )
    }
}

@Composable
fun LoomTextButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentColor: Color = LoomTheme.colors.primary,
    content: @Composable RowScope.() -> Unit,
) {
    val fg = if (enabled) contentColor else LoomTheme.colors.onSurfaceVariant.copy(alpha = 0.5f)
    LoomSurface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(20.dp),
        color = Color.Transparent,
        contentColor = fg,
        modifier = modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier
                .align(Alignment.Center)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            content = content,
        )
    }
}

@Composable
fun LoomIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val fg = if (enabled) LocalContentColor.current else LoomTheme.colors.onSurfaceVariant.copy(alpha = 0.45f)
    CompositionLocalProvider(LocalContentColor provides fg) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .clip(CircleShape)
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        ) {
            content()
        }
    }
}

@Composable
fun LoomFilterChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: (@Composable () -> Unit)? = null,
    selectedContainerColor: Color = LoomTheme.colors.primaryContainer,
    selectedContentColor: Color = LoomTheme.colors.onPrimaryContainer,
    border: BorderStroke? = null,
) {
    val bg = when {
        !enabled -> LoomTheme.colors.surfaceContainerLow
        selected -> selectedContainerColor
        else -> LoomTheme.colors.surfaceContainer
    }
    val fg = when {
        !enabled -> LoomTheme.colors.onSurfaceVariant.copy(alpha = 0.45f)
        selected -> selectedContentColor
        else -> LoomTheme.colors.onSurfaceVariant
    }
    val chipBorder = border ?: BorderStroke(
        width = 1.dp,
        color = if (selected) LoomTheme.colors.primary.copy(alpha = 0.55f) else LoomTheme.colors.outlineVariant,
    )
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .clickable(enabled = enabled, role = Role.Checkbox, onClick = onClick),
    ) {
        LoomSurface(
            shape = RoundedCornerShape(10.dp),
            color = bg,
            contentColor = fg,
            border = chipBorder,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            ) {
                if (leadingIcon != null) {
                    leadingIcon()
                }
                CompositionLocalProvider(LocalContentColor provides fg) {
                    label()
                }
            }
        }
    }
}

@Composable
fun LoomAssistChip(
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    LoomFilterChip(
        selected = false,
        onClick = onClick,
        label = label,
        modifier = modifier,
    )
}

@Composable
fun LoomSegmentedRow(
    items: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    testTags: List<String>? = null,
) {
    LoomSurface(
        shape = RoundedCornerShape(14.dp),
        color = LoomTheme.colors.surfaceContainer,
        border = BorderStroke(1.dp, LoomTheme.colors.outlineVariant),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            items.forEachIndexed { idx, label ->
                val selected = idx == selectedIndex
                val bg by animateColorAsState(
                    targetValue = if (selected) LoomTheme.colors.primaryContainer else Color.Transparent,
                    animationSpec = tween(160),
                    label = "seg_bg",
                )
                val fg = if (selected) LoomTheme.colors.onPrimaryContainer else LoomTheme.colors.onSurfaceVariant
                val tagMod = testTags?.getOrNull(idx)?.let { Modifier.testTag(it) } ?: Modifier
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = tagMod
                        .weight(1f)
                        .defaultMinSize(minHeight = 40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(bg)
                        .clickable { onSelect(idx) }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    LoomText(
                        text = label,
                        style = LoomTheme.typography.labelLarge,
                        color = fg,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
fun LoomSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val trackColor by animateColorAsState(
        targetValue = when {
            !enabled && checked -> LoomTheme.colors.primary.copy(alpha = 0.35f)
            !enabled -> LoomTheme.colors.surfaceContainerHigh
            checked -> LoomTheme.colors.primary
            else -> LoomTheme.colors.surfaceContainerHighest
        },
        animationSpec = tween(150),
        label = "switch_track",
    )
    val thumbColor by animateColorAsState(
        targetValue = when {
            !enabled -> LoomTheme.colors.onSurfaceVariant.copy(alpha = 0.5f)
            checked -> LoomTheme.colors.onPrimary
            else -> LoomTheme.colors.onSurfaceVariant
        },
        animationSpec = tween(150),
        label = "switch_thumb",
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 20.dp else 0.dp,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "switch_offset",
    )
    val thumbSize by animateDpAsState(
        targetValue = if (checked) 20.dp else 16.dp,
        animationSpec = tween(140),
        label = "switch_size",
    )

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            ),
    ) {
        Box(
            contentAlignment = Alignment.CenterStart,
            modifier = Modifier
                .size(width = 48.dp, height = 28.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(trackColor)
                .border(
                    width = 1.dp,
                    color = if (checked) Color.Transparent else LoomTheme.colors.outline.copy(alpha = 0.5f),
                    shape = RoundedCornerShape(14.dp),
                )
                .padding(horizontal = 4.dp),
        ) {
            Box(
                modifier = Modifier
                    .offset(x = thumbOffset)
                    .size(thumbSize)
                    .clip(CircleShape)
                    .background(thumbColor)
            )
        }
    }
}

@Composable
fun LoomSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    steps: Int = 0,
) {
    var widthPx by remember { mutableIntStateOf(1) }
    val span = (valueRange.endInclusive - valueRange.start).coerceAtLeast(1e-5f)
    val fraction = ((value - valueRange.start) / span).coerceIn(0f, 1f)

    fun mapOffsetToValue(x: Float): Float {
        val rawFrac = (x / widthPx.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
        val steppedFrac = if (steps > 0) {
            val segments = steps + 1
            (rawFrac * segments).roundToInt().toFloat() / segments.toFloat()
        } else {
            rawFrac
        }
        return (valueRange.start + steppedFrac * span).coerceIn(valueRange.start, valueRange.endInclusive)
    }

    val activeColor = if (enabled) LoomTheme.colors.primary else LoomTheme.colors.onSurfaceVariant.copy(alpha = 0.4f)
    val trackColor = LoomTheme.colors.surfaceContainerHighest

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxWidth()
            .height(48.dp)
            .onSizeChanged { widthPx = it.width }
            .pointerInput(enabled, valueRange, steps) {
                if (!enabled) return@pointerInput
                detectTapGestures { offset ->
                    onValueChange(mapOffsetToValue(offset.x))
                }
            }
            .pointerInput(enabled, valueRange, steps) {
                if (!enabled) return@pointerInput
                detectHorizontalDragGestures { change, _ ->
                    change.consume()
                    onValueChange(mapOffsetToValue(change.position.x))
                }
            },
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(24.dp),
        ) {
            val padX = 10.dp.toPx()
            val usableW = (size.width - padX * 2f).coerceAtLeast(1f)
            val cy = size.height / 2f
            val trackH = 6.dp.toPx()
            drawRoundRect(
                color = trackColor,
                topLeft = Offset(padX, cy - trackH / 2f),
                size = Size(usableW, trackH),
                cornerRadius = CornerRadius(trackH / 2f, trackH / 2f),
            )
            val activeW = usableW * fraction
            drawRoundRect(
                color = activeColor,
                topLeft = Offset(padX, cy - trackH / 2f),
                size = Size(activeW, trackH),
                cornerRadius = CornerRadius(trackH / 2f, trackH / 2f),
            )
            drawCircle(
                color = activeColor,
                radius = 9.dp.toPx(),
                center = Offset(padX + activeW, cy),
            )
        }
    }
}

@Composable
fun LoomOutlinedTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    placeholder: String? = null,
    textStyle: TextStyle = LoomTheme.typography.bodyMedium,
    singleLine: Boolean = false,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    isError: Boolean = false,
    supportingText: String? = null,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    shape: Shape = RoundedCornerShape(12.dp),
) {
    val borderColor = if (isError) LoomTheme.colors.error else LoomTheme.colors.outline
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (!label.isNullOrBlank()) {
            LoomText(
                text = label,
                style = LoomTheme.typography.labelMedium,
                color = if (isError) LoomTheme.colors.error else LoomTheme.colors.onSurfaceVariant,
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(LoomTheme.colors.surfaceContainerLow, shape)
                .border(1.dp, borderColor, shape)
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            if (leadingIcon != null) {
                leadingIcon()
                Spacer(modifier = Modifier.width(8.dp))
            }
            Box(
                contentAlignment = Alignment.CenterStart,
                modifier = Modifier.weight(1f),
            ) {
                if (value.isEmpty() && !placeholder.isNullOrBlank()) {
                    LoomText(
                        text = placeholder,
                        style = textStyle,
                        color = LoomTheme.colors.onSurfaceVariant.copy(alpha = 0.7f),
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    textStyle = textStyle.copy(color = LoomTheme.colors.onSurface),
                    cursorBrush = SolidColor(LoomTheme.colors.primary),
                    singleLine = singleLine,
                    minLines = minLines,
                    maxLines = maxLines,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (trailingIcon != null) {
                Spacer(modifier = Modifier.width(6.dp))
                trailingIcon()
            }
        }
        if (!supportingText.isNullOrBlank()) {
            LoomText(
                text = supportingText,
                style = LoomTheme.typography.bodySmall,
                color = if (isError) LoomTheme.colors.error else LoomTheme.colors.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun LoomLinearProgressIndicator(
    progress: Float,
    modifier: Modifier = Modifier,
) {
    val clamped = progress.coerceIn(0f, 1f)
    val track = LoomTheme.colors.surfaceContainerHighest
    val bar = LoomTheme.colors.primary
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(6.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(track),
    ) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .fillMaxWidth(clamped)
                .clip(RoundedCornerShape(3.dp))
                .background(bar),
        )
    }
}

@Composable
fun LoomCircularProgressIndicator(
    modifier: Modifier = Modifier,
    strokeWidth: Dp = 2.dp,
    color: Color = LoomTheme.colors.primary,
) {
    val transition = rememberInfiniteTransition(label = "spinner")
    val angle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = LinearEasing),
        ),
        label = "spinner_angle",
    )
    Canvas(modifier = modifier.size(18.dp)) {
        drawArc(
            color = color,
            startAngle = angle,
            sweepAngle = 250f,
            useCenter = false,
            style = Stroke(width = strokeWidth.toPx(), cap = StrokeCap.Round),
        )
    }
}

@Composable
fun LoomAlertDialog(
    onDismissRequest: () -> Unit,
    title: @Composable () -> Unit,
    text: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null,
) {
    Dialog(onDismissRequest = onDismissRequest) {
        LoomSurface(
            shape = RoundedCornerShape(22.dp),
            color = LoomTheme.colors.surfaceContainer,
            contentColor = LoomTheme.colors.onSurface,
            border = BorderStroke(1.dp, LoomTheme.colors.outlineVariant),
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 440.dp),
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(20.dp),
            ) {
                CompositionLocalProvider(LocalContentColor provides LoomTheme.colors.onSurface) {
                    title()
                }
                CompositionLocalProvider(LocalContentColor provides LoomTheme.colors.onSurfaceVariant) {
                    text()
                }
                Row(
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (dismissButton != null) {
                        dismissButton()
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    confirmButton()
                }
            }
        }
    }
}

@Composable
fun LoomDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (!expanded) return
    Popup(
        alignment = Alignment.TopEnd,
        onDismissRequest = onDismissRequest,
        properties = PopupProperties(focusable = true),
    ) {
        LoomSurface(
            shape = RoundedCornerShape(14.dp),
            color = LoomTheme.colors.surfaceContainerHigh,
            contentColor = LoomTheme.colors.onSurface,
            border = BorderStroke(1.dp, LoomTheme.colors.outlineVariant),
            modifier = Modifier.widthIn(min = 180.dp, max = 260.dp),
        ) {
            Column(
                modifier = Modifier.padding(vertical = 4.dp),
                content = content,
            )
        }
    }
}

@Composable
fun LoomDropdownMenuItem(
    text: @Composable () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
) {
    val fg = if (enabled) LoomTheme.colors.onSurface else LoomTheme.colors.onSurfaceVariant.copy(alpha = 0.45f)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        if (leadingIcon != null) {
            CompositionLocalProvider(LocalContentColor provides fg) {
                leadingIcon()
            }
            Spacer(modifier = Modifier.width(10.dp))
        }
        CompositionLocalProvider(LocalContentColor provides fg) {
            text()
        }
    }
}

@Composable
fun LoomModalBottomSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    dismissEnabled: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scope = rememberCoroutineScope()
    val offsetY = remember { Animatable(600f) }

    androidx.compose.runtime.LaunchedEffect(Unit) {
        offsetY.animateTo(
            targetValue = 0f,
            animationSpec = tween(durationMillis = 210, easing = FastOutSlowInEasing),
        )
    }

    Dialog(
        onDismissRequest = { if (dismissEnabled) onDismissRequest() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        BackHandler(enabled = true) {
            if (dismissEnabled) onDismissRequest()
        }

        BoxWithConstraints(
            contentAlignment = Alignment.BottomCenter,
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.56f))
                .pointerInput(dismissEnabled) {
                    detectTapGestures {
                        if (dismissEnabled) onDismissRequest()
                    }
                },
        ) {
            val sheetMaxHeight = maxHeight * 0.92f
            val dismissThresholdPx = with(LocalDensity.current) { 96.dp.toPx() }
            LoomSurface(
                shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                color = LoomTheme.colors.surface,
                contentColor = LoomTheme.colors.onSurface,
                modifier = modifier
                    .fillMaxWidth()
                    .widthIn(max = 640.dp)
                    .heightIn(max = sheetMaxHeight)
                    .offset { IntOffset(0, offsetY.value.roundToInt().coerceAtLeast(0)) }
                    .pointerInput(Unit) { detectTapGestures { /* consume */ } },
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .imePadding(),
                ) {
                    // Drag handle
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 10.dp)
                            .pointerInput(dismissEnabled) {
                                if (!dismissEnabled) return@pointerInput
                                detectVerticalDragGestures(
                                    onDragEnd = {
                                        scope.launch {
                                            if (offsetY.value > dismissThresholdPx) {
                                                onDismissRequest()
                                            } else {
                                                offsetY.animateTo(0f, spring())
                                            }
                                        }
                                    },
                                    onDragCancel = {
                                        scope.launch { offsetY.animateTo(0f, spring()) }
                                    },
                                    onVerticalDrag = { _, dragAmount ->
                                        scope.launch {
                                            offsetY.snapTo((offsetY.value + dragAmount).coerceAtLeast(0f))
                                        }
                                    },
                                )
                            },
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = 36.dp, height = 4.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(LoomTheme.colors.outline.copy(alpha = 0.65f))
                        )
                    }
                    content()
                }
            }
        }
    }
}

@Composable
fun LoomModalDrawer(
    isOpen: Boolean,
    onClose: () -> Unit,
    drawerContent: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val drawerWidthPx = with(density) { 300.dp.toPx() }
    val slideOffset = remember { Animatable(-drawerWidthPx) }

    androidx.compose.runtime.LaunchedEffect(isOpen) {
        slideOffset.animateTo(
            targetValue = if (isOpen) 0f else -drawerWidthPx,
            animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
        )
    }

    val openFraction = (1f + (slideOffset.value / drawerWidthPx)).coerceIn(0f, 1f)

    Box(modifier = Modifier.fillMaxSize()) {
        content()

        if (isOpen || openFraction > 0.01f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.52f * openFraction))
                    .pointerInput(Unit) {
                        detectTapGestures { onClose() }
                    },
            )
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .width(300.dp)
                    .offset { IntOffset(slideOffset.value.roundToInt(), 0) }
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.Start)),
            ) {
                drawerContent()
            }
        }
    }
}

@Stable
class LoomSnackbarHostState {
    private val mutex = Mutex()
    var currentMessage by mutableStateOf<String?>(null)
        private set

    suspend fun showSnackbar(message: String) {
        mutex.withLock {
            currentMessage = message
            delay(2800L)
            currentMessage = null
        }
    }
}

@Composable
fun LoomSnackbarHost(
    hostState: LoomSnackbarHostState,
    modifier: Modifier = Modifier,
) {
    val msg = hostState.currentMessage
    AnimatedVisibility(
        visible = msg != null,
        enter = fadeIn(tween(150)) + slideInVertically { it / 2 },
        exit = fadeOut(tween(150)) + slideOutVertically { it / 2 },
        modifier = modifier,
    ) {
        if (msg != null) {
            LoomSurface(
                shape = RoundedCornerShape(14.dp),
                color = LoomTheme.colors.surfaceContainerHighest,
                contentColor = LoomTheme.colors.onSurface,
                border = BorderStroke(1.dp, LoomTheme.colors.outline),
                modifier = Modifier
                    .padding(horizontal = 16.dp, vertical = 10.dp)
                    .widthIn(max = 560.dp),
            ) {
                LoomText(
                    text = msg,
                    style = LoomTheme.typography.bodyMedium,
                    color = LoomTheme.colors.onSurface,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }
        }
    }
}

@Composable
fun LoomScaffold(
    topBar: @Composable () -> Unit,
    bottomBar: @Composable () -> Unit,
    snackbarHost: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    containerColor: Color = LoomTheme.colors.background,
    content: @Composable (Modifier) -> Unit,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(containerColor)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            topBar()
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                content(Modifier.fillMaxSize())
                Box(
                    contentAlignment = Alignment.BottomCenter,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth(),
                ) {
                    snackbarHost()
                }
            }
            bottomBar()
        }
    }
}
