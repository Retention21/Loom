package com.example.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp
import com.example.data.model.CHAT_FONT_SIZE_MAX_SP
import com.example.data.model.CHAT_FONT_SIZE_MIN_SP
import com.example.data.model.CHAT_LINE_SPACING_MAX
import com.example.data.model.CHAT_LINE_SPACING_MIN
import com.example.data.model.CURTAIN_FIXED_EDGE_SOFTNESS
import com.example.ui.theme.LoomTheme
import com.example.ui.theme.MonoCodeStyle
import com.example.util.MarkdownAnnotator
import com.example.util.MarkdownBlock
import com.example.util.MarkdownBlockParser

internal data class CurtainMaskGeometry(
    val startPx: Float,
    val endPx: Float,
)

internal object SweepMaskMath {
    fun computeCurtainGeometry(
        progress: Float,
        widthPx: Float,
        edgeSoftness: Float = CURTAIN_FIXED_EDGE_SOFTNESS,
    ): CurtainMaskGeometry {
        val p = progress.coerceIn(0f, 1f)
        val w = widthPx.coerceAtLeast(1f)
        val s = edgeSoftness.coerceIn(0.05f, 0.50f)
        // Travel lead from -s to (1 + s) so xStart = lead - s sweeps from -2s..1 and xEnd = lead + s sweeps from 0..1+2s.
        val lead = -s + p * (1f + 2f * s)
        val startPx = (lead - s) * w
        val endPx = (lead + s) * w

        return CurtainMaskGeometry(
            startPx = startPx,
            endPx = endPx,
        )
    }
}

private data class LineWordSlices(
    val globalStartIndex: Int,
    val words: List<AnnotatedString>,
)

private fun sliceAnnotatedIntoLinesAndWords(annotated: AnnotatedString): List<LineWordSlices> {
    val raw = annotated.text
    if (raw.isEmpty()) return emptyList()
    val result = mutableListOf<LineWordSlices>()
    var globalWordIdx = 0
    var lineStart = 0
    val len = raw.length
    while (lineStart <= len) {
        val nextNl = raw.indexOf('\n', lineStart)
        val lineEnd = if (nextNl == -1) len else nextNl
        val words = mutableListOf<AnnotatedString>()
        var i = lineStart
        while (i < lineEnd) {
            val tokenStart = i
            while (i < lineEnd && !raw[i].isWhitespace()) i++
            while (i < lineEnd && raw[i].isWhitespace()) i++
            if (i > tokenStart) {
                words.add(annotated.subSequence(tokenStart, i))
            }
        }
        result.add(LineWordSlices(globalStartIndex = globalWordIdx, words = words))
        globalWordIdx += words.size
        if (nextNl == -1) break
        lineStart = nextNl + 1
    }
    return result
}

@Composable
fun RichMarkdownContent(
    markdown: String,
    isStreamingRow: Boolean,
    enableSweep: Boolean,
    sweepDurationMs: Int,
    sweepInactiveOpacity: Float,
    chatFontSizeSp: Float = 16f,
    chatLineSpacingMultiplier: Float = 1.5f,
) {
    val fontSize = chatFontSizeSp.coerceIn(CHAT_FONT_SIZE_MIN_SP, CHAT_FONT_SIZE_MAX_SP)
    val lineSpacing = chatLineSpacingMultiplier.coerceIn(CHAT_LINE_SPACING_MIN, CHAT_LINE_SPACING_MAX)

    val blocks = remember(markdown) {
        MarkdownBlockParser.parseBlocks(markdown)
    }

    if (blocks.isEmpty()) {
        LoomText(
            text = "...",
            style = LoomTheme.typography.bodyLarge.copy(
                fontSize = fontSize.sp,
                lineHeight = (fontSize * lineSpacing).sp,
            ),
            color = LoomTheme.colors.onSurfaceVariant,
        )
        return
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (idx in blocks.indices) {
            val block = blocks[idx]
            val isTrailingActive = isStreamingRow && idx == blocks.lastIndex
            MarkdownBlockItem(
                block = block,
                isTrailingActive = isTrailingActive,
                enableSweep = enableSweep,
                sweepDurationMs = sweepDurationMs,
                sweepInactiveOpacity = sweepInactiveOpacity,
                fontSizeSp = fontSize,
                lineSpacingMultiplier = lineSpacing,
            )
        }
    }
}

@Composable
private fun MarkdownBlockItem(
    block: MarkdownBlock,
    isTrailingActive: Boolean,
    enableSweep: Boolean,
    sweepDurationMs: Int,
    sweepInactiveOpacity: Float,
    fontSizeSp: Float,
    lineSpacingMultiplier: Float,
) {
    val inlineCodeBg = LoomTheme.colors.surfaceContainerHighest
    val linkColor = LoomTheme.colors.primary
    val onSurface = LoomTheme.colors.onSurface
    val onSurfaceVariant = LoomTheme.colors.onSurfaceVariant

    val baseBodyStyle = LoomTheme.typography.bodyLarge
    val baseTitleLarge = LoomTheme.typography.titleLarge
    val baseTitleMedium = LoomTheme.typography.titleMedium
    val baseTitleSmall = LoomTheme.typography.titleSmall
    val baseBodyMedium = LoomTheme.typography.bodyMedium

    val unifiedLineHeightStyle = remember {
        LineHeightStyle(
            alignment = LineHeightStyle.Alignment.Center,
            trim = LineHeightStyle.Trim.None,
        )
    }

    val scaledBodyStyle = remember(baseBodyStyle, fontSizeSp, lineSpacingMultiplier, unifiedLineHeightStyle) {
        baseBodyStyle.copy(
            fontSize = fontSizeSp.sp,
            lineHeight = (fontSizeSp * lineSpacingMultiplier).sp,
            lineHeightStyle = unifiedLineHeightStyle,
        )
    }

    when (block) {
        is MarkdownBlock.CodeFence -> {
            val codeStyle = remember(fontSizeSp, lineSpacingMultiplier) {
                val codeSize = (fontSizeSp * 0.82f)
                MonoCodeStyle.copy(
                    fontSize = codeSize.sp,
                    lineHeight = (codeSize * lineSpacingMultiplier.coerceAtLeast(1.2f)).sp,
                )
            }
            LoomSurface(
                shape = RoundedCornerShape(12.dp),
                color = LoomTheme.colors.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    if (block.language.isNotBlank() && block.language.length <= 20) {
                        LoomText(
                            text = block.language,
                            style = LoomTheme.typography.labelSmall,
                            color = LoomTheme.colors.primary,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                    }
                    LoomText(
                        text = block.code.trimEnd(),
                        style = codeStyle,
                        color = onSurface,
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                    )
                }
            }
        }

        MarkdownBlock.HorizontalRule -> {
            LoomHorizontalDivider(
                color = LoomTheme.colors.outlineVariant,
                modifier = Modifier.padding(vertical = 4.dp),
            )
        }

        is MarkdownBlock.Heading -> {
            val headingStyle = remember(
                block.level,
                baseTitleLarge,
                baseTitleMedium,
                baseTitleSmall,
                fontSizeSp,
                lineSpacingMultiplier,
            ) {
                when (block.level) {
                    1 -> {
                        val size = fontSizeSp * 1.25f
                        baseTitleLarge.copy(
                            fontWeight = FontWeight.Bold,
                            fontSize = size.sp,
                            lineHeight = (size * lineSpacingMultiplier.coerceAtLeast(1.2f)).sp,
                        )
                    }
                    2 -> {
                        val size = fontSizeSp * 1.12f
                        baseTitleMedium.copy(
                            fontWeight = FontWeight.Bold,
                            fontSize = size.sp,
                            lineHeight = (size * lineSpacingMultiplier.coerceAtLeast(1.2f)).sp,
                        )
                    }
                    else -> baseTitleSmall.copy(
                        fontWeight = FontWeight.SemiBold,
                        fontSize = fontSizeSp.sp,
                        lineHeight = (fontSizeSp * lineSpacingMultiplier).sp,
                    )
                }
            }
            val annotated = remember(block.rawText, inlineCodeBg, linkColor) {
                MarkdownAnnotator.toAnnotatedString(block.rawText, inlineCodeBg, linkColor)
            }
            SweepRevealText(
                annotated = annotated,
                style = headingStyle,
                color = onSurface,
                enableSweep = isTrailingActive && enableSweep,
                sweepDurationMs = sweepDurationMs,
                sweepInactiveOpacity = sweepInactiveOpacity,
            )
        }

        is MarkdownBlock.Blockquote -> {
            val quoteStyle = remember(baseBodyMedium, fontSizeSp, lineSpacingMultiplier) {
                val size = fontSizeSp * 0.90f
                baseBodyMedium.copy(
                    fontStyle = FontStyle.Italic,
                    fontSize = size.sp,
                    lineHeight = (size * lineSpacingMultiplier).sp,
                )
            }
            val annotated = remember(block.rawText, inlineCodeBg, linkColor) {
                MarkdownAnnotator.toAnnotatedString(block.rawText, inlineCodeBg, linkColor)
            }
            Row(
                verticalAlignment = Alignment.Top,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(LoomTheme.colors.surfaceContainerLow.copy(alpha = 0.65f))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .height(20.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(LoomTheme.colors.primary)
                )
                Spacer(modifier = Modifier.width(10.dp))
                SweepRevealText(
                    annotated = annotated,
                    style = quoteStyle,
                    color = onSurfaceVariant,
                    enableSweep = isTrailingActive && enableSweep,
                    sweepDurationMs = sweepDurationMs,
                    sweepInactiveOpacity = sweepInactiveOpacity,
                )
            }
        }

        is MarkdownBlock.BulletList -> {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                block.items.forEachIndexed { idx, item ->
                    val annotated = remember(item, inlineCodeBg, linkColor) {
                        MarkdownAnnotator.toAnnotatedString(item, inlineCodeBg, linkColor)
                    }
                    Row(verticalAlignment = Alignment.Top) {
                        LoomText(
                            text = "•",
                            style = scaledBodyStyle.copy(fontWeight = FontWeight.Bold),
                            color = LoomTheme.colors.primary,
                            modifier = Modifier.padding(end = 8.dp),
                        )
                        SweepRevealText(
                            annotated = annotated,
                            style = scaledBodyStyle,
                            color = onSurface,
                            enableSweep = isTrailingActive && idx == block.items.lastIndex && enableSweep,
                            sweepDurationMs = sweepDurationMs,
                            sweepInactiveOpacity = sweepInactiveOpacity,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }

        is MarkdownBlock.NumberedList -> {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                block.items.forEachIndexed { idx, (marker, item) ->
                    val annotated = remember(item, inlineCodeBg, linkColor) {
                        MarkdownAnnotator.toAnnotatedString(item, inlineCodeBg, linkColor)
                    }
                    Row(verticalAlignment = Alignment.Top) {
                        LoomText(
                            text = marker,
                            style = scaledBodyStyle.copy(fontWeight = FontWeight.SemiBold),
                            color = LoomTheme.colors.primary,
                            modifier = Modifier.padding(end = 8.dp),
                        )
                        SweepRevealText(
                            annotated = annotated,
                            style = scaledBodyStyle,
                            color = onSurface,
                            enableSweep = isTrailingActive && idx == block.items.lastIndex && enableSweep,
                            sweepDurationMs = sweepDurationMs,
                            sweepInactiveOpacity = sweepInactiveOpacity,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }

        is MarkdownBlock.Paragraph -> {
            val annotated = remember(block.rawText, inlineCodeBg, linkColor) {
                MarkdownAnnotator.toAnnotatedString(block.rawText, inlineCodeBg, linkColor)
            }
            SweepRevealText(
                annotated = annotated,
                style = scaledBodyStyle,
                color = onSurface,
                enableSweep = isTrailingActive && enableSweep,
                sweepDurationMs = sweepDurationMs,
                sweepInactiveOpacity = sweepInactiveOpacity,
            )
        }
    }
}

/**
 * Lightweight GPU-accelerated word sweep renderer using an offscreen GPU layer + horizontal
 * [BlendMode.DstIn] Sliding Curtain wipe with fixed crisp feathering ([CURTAIN_FIXED_EDGE_SOFTNESS]).
 * Settled blocks and unthrottled mode render a single static [BasicText] (zero allocation).
 */
@Composable
fun SweepRevealText(
    annotated: AnnotatedString,
    style: TextStyle,
    color: Color,
    enableSweep: Boolean,
    sweepDurationMs: Int,
    sweepInactiveOpacity: Float,
    modifier: Modifier = Modifier,
) {
    val mergedStyle = remember(style, color) {
        style.copy(
            color = color,
            lineHeightStyle = LineHeightStyle(
                alignment = LineHeightStyle.Alignment.Center,
                trim = LineHeightStyle.Trim.None,
            ),
        )
    }
    if (!enableSweep || annotated.text.isBlank()) {
        BasicText(
            text = annotated,
            style = mergedStyle,
            modifier = modifier,
        )
        return
    }

    val density = LocalDensity.current
    val resolvedLineHeightSp = if (mergedStyle.lineHeight.isSpecified) {
        mergedStyle.lineHeight
    } else if (mergedStyle.fontSize.isSpecified) {
        (mergedStyle.fontSize.value * 1.45f).sp
    } else {
        22.sp
    }
    val minLineHeightPx = with(density) { resolvedLineHeightSp.toPx().toInt().coerceAtLeast(1) }
    val blankLineHeightDp = with(density) { resolvedLineHeightSp.toDp() }

    val lines = remember(annotated) { sliceAnnotatedIntoLinesAndWords(annotated) }
    val totalWords = remember(lines) { lines.sumOf { it.words.size } }
    // If sweep attaches mid-stream on an existing multi-word block, only animate words appended onward.
    val initialCutoff by remember {
        mutableIntStateOf(if (totalWords > 3) totalWords else 0)
    }
    val durationMs = sweepDurationMs.coerceIn(80, 650)
    val baseOpacity = sweepInactiveOpacity.coerceIn(0f, 0.6f)

    Column(modifier = modifier) {
        lines.forEachIndexed { lineIdx, line ->
            if (line.words.isEmpty()) {
                if (lineIdx < lines.lastIndex) {
                    Spacer(modifier = Modifier.height(blankLineHeightDp))
                }
            } else {
                WrapWordsLayout(
                    minLineHeightPx = minLineHeightPx,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    line.words.forEachIndexed { localIdx, slice ->
                        val globalIdx = line.globalStartIndex + localIdx
                        key(globalIdx) {
                            SweepWordLeaf(
                                slice = slice,
                                style = mergedStyle,
                                shouldAnimate = globalIdx >= initialCutoff,
                                durationMs = durationMs,
                                inactiveOpacity = baseOpacity,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WrapWordsLayout(
    minLineHeightPx: Int,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Layout(
        content = content,
        modifier = modifier,
    ) { measurables, constraints ->
        val maxWidth = constraints.maxWidth
        val childConstraints = constraints.copy(minWidth = 0, minHeight = 0)
        val placeables = measurables.map { it.measure(childConstraints) }

        val positionsX = IntArray(placeables.size)
        val positionsY = IntArray(placeables.size)
        var currentX = 0
        var currentY = 0
        var lineHeight = 0
        var layoutWidth = 0

        for (i in placeables.indices) {
            val placeable = placeables[i]
            if (currentX > 0 && maxWidth != Constraints.Infinity && currentX + placeable.width > maxWidth) {
                layoutWidth = maxOf(layoutWidth, currentX)
                currentX = 0
                currentY += maxOf(lineHeight, minLineHeightPx)
                lineHeight = 0
            }
            positionsX[i] = currentX
            positionsY[i] = currentY
            currentX += placeable.width
            lineHeight = maxOf(lineHeight, placeable.height, minLineHeightPx)
        }
        layoutWidth = maxOf(layoutWidth, currentX)
        val totalWidth = layoutWidth.coerceIn(constraints.minWidth, maxWidth)
        val finalRowHeight = if (placeables.isEmpty()) 0 else maxOf(lineHeight, minLineHeightPx)
        val totalHeight = (currentY + finalRowHeight).coerceIn(constraints.minHeight, constraints.maxHeight)

        layout(totalWidth, totalHeight) {
            for (i in placeables.indices) {
                placeables[i].placeRelative(positionsX[i], positionsY[i])
            }
        }
    }
}

@Composable
private fun SweepWordLeaf(
    slice: AnnotatedString,
    style: TextStyle,
    shouldAnimate: Boolean,
    durationMs: Int,
    inactiveOpacity: Float,
) {
    if (!shouldAnimate) {
        BasicText(text = slice, style = style)
        return
    }

    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        progress.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = durationMs, easing = FastOutSlowInEasing),
        )
    }

    BasicText(
        text = slice,
        style = style,
        modifier = Modifier
            .graphicsLayer {
                compositingStrategy = if (progress.value < 0.999f) {
                    CompositingStrategy.Offscreen
                } else {
                    CompositingStrategy.Auto
                }
            }
            .drawWithContent {
                val p = progress.value
                if (p >= 0.999f) {
                    drawContent()
                    return@drawWithContent
                }

                drawContent()

                val geom = SweepMaskMath.computeCurtainGeometry(
                    progress = p,
                    widthPx = size.width,
                    edgeSoftness = CURTAIN_FIXED_EDGE_SOFTNESS,
                )
                val maskBrush = Brush.horizontalGradient(
                    colors = listOf(
                        Color.Black,
                        Color.Black.copy(alpha = inactiveOpacity),
                    ),
                    startX = geom.startPx,
                    endX = geom.endPx,
                )
                drawRect(
                    brush = maskBrush,
                    blendMode = BlendMode.DstIn,
                )
            },
    )
}
