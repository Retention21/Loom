package com.example.ui.components

import android.os.Build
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
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.example.data.model.SweepRevealStyle
import com.example.ui.theme.LoomTheme
import com.example.ui.theme.MonoCodeStyle
import com.example.util.MarkdownAnnotator
import com.example.util.MarkdownBlock
import com.example.util.MarkdownBlockParser
import kotlin.math.PI
import kotlin.math.sin

internal data class CurtainMaskGeometry(
    val startPx: Float,
    val endPx: Float,
    val shimmerStartPx: Float,
    val shimmerEndPx: Float,
    val shimmerAlpha: Float,
)

internal object SweepMaskMath {
    fun computeCurtainGeometry(
        progress: Float,
        widthPx: Float,
        edgeSoftness: Float,
        shimmerIntensity: Float,
    ): CurtainMaskGeometry {
        val p = progress.coerceIn(0f, 1f)
        val w = widthPx.coerceAtLeast(1f)
        val s = edgeSoftness.coerceIn(0.05f, 0.50f)
        // Travel lead from -s to (1 + s) so xStart = lead - s sweeps from -2s..1 and xEnd = lead + s sweeps from 0..1+2s.
        val lead = -s + p * (1f + 2f * s)
        val startPx = (lead - s) * w
        val endPx = (lead + s) * w

        val bandHalf = (s * 1.4f).coerceIn(0.18f, 0.55f)
        val bandLead = -bandHalf + p * (1f + 2f * bandHalf)
        val shimmerStartPx = (bandLead - bandHalf) * w
        val shimmerEndPx = (bandLead + bandHalf) * w
        val shimmerAlpha = (shimmerIntensity.coerceIn(0.15f, 1f) * sin(p * PI.toFloat())).coerceIn(0f, 1f)

        return CurtainMaskGeometry(
            startPx = startPx,
            endPx = endPx,
            shimmerStartPx = shimmerStartPx,
            shimmerEndPx = shimmerEndPx,
            shimmerAlpha = shimmerAlpha,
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
    sweepRevealStyle: SweepRevealStyle = SweepRevealStyle.SLIDING_CURTAIN,
    sweepDurationMs: Int,
    sweepEdgeSoftness: Float = 0.24f,
    sweepShimmerIntensity: Float = 0.65f,
    sweepBlurRadiusDp: Float,
    sweepInactiveOpacity: Float,
) {
    val blocks = remember(markdown) {
        MarkdownBlockParser.parseBlocks(markdown)
    }

    if (blocks.isEmpty()) {
        LoomText(
            text = "...",
            style = LoomTheme.typography.bodyLarge,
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
                sweepRevealStyle = sweepRevealStyle,
                sweepDurationMs = sweepDurationMs,
                sweepEdgeSoftness = sweepEdgeSoftness,
                sweepShimmerIntensity = sweepShimmerIntensity,
                sweepBlurRadiusDp = sweepBlurRadiusDp,
                sweepInactiveOpacity = sweepInactiveOpacity,
            )
        }
    }
}

@Composable
private fun MarkdownBlockItem(
    block: MarkdownBlock,
    isTrailingActive: Boolean,
    enableSweep: Boolean,
    sweepRevealStyle: SweepRevealStyle,
    sweepDurationMs: Int,
    sweepEdgeSoftness: Float,
    sweepShimmerIntensity: Float,
    sweepBlurRadiusDp: Float,
    sweepInactiveOpacity: Float,
) {
    val inlineCodeBg = LoomTheme.colors.surfaceContainerHighest
    val linkColor = LoomTheme.colors.primary
    val onSurface = LoomTheme.colors.onSurface
    val onSurfaceVariant = LoomTheme.colors.onSurfaceVariant

    when (block) {
        is MarkdownBlock.CodeFence -> {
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
                        style = MonoCodeStyle,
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
            val headingStyle = when (block.level) {
                1 -> LoomTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
                2 -> LoomTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                else -> LoomTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold)
            }
            val annotated = remember(block.rawText, inlineCodeBg, linkColor) {
                MarkdownAnnotator.toAnnotatedString(block.rawText, inlineCodeBg, linkColor)
            }
            SweepRevealText(
                annotated = annotated,
                style = headingStyle,
                color = onSurface,
                enableSweep = isTrailingActive && enableSweep,
                sweepRevealStyle = sweepRevealStyle,
                sweepDurationMs = sweepDurationMs,
                sweepEdgeSoftness = sweepEdgeSoftness,
                sweepShimmerIntensity = sweepShimmerIntensity,
                sweepBlurRadiusDp = sweepBlurRadiusDp,
                sweepInactiveOpacity = sweepInactiveOpacity,
            )
        }

        is MarkdownBlock.Blockquote -> {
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
                    style = LoomTheme.typography.bodyMedium.copy(fontStyle = FontStyle.Italic),
                    color = onSurfaceVariant,
                    enableSweep = isTrailingActive && enableSweep,
                    sweepRevealStyle = sweepRevealStyle,
                    sweepDurationMs = sweepDurationMs,
                    sweepEdgeSoftness = sweepEdgeSoftness,
                    sweepShimmerIntensity = sweepShimmerIntensity,
                    sweepBlurRadiusDp = sweepBlurRadiusDp,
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
                            style = LoomTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold),
                            color = LoomTheme.colors.primary,
                            modifier = Modifier.padding(end = 8.dp),
                        )
                        SweepRevealText(
                            annotated = annotated,
                            style = LoomTheme.typography.bodyLarge,
                            color = onSurface,
                            enableSweep = isTrailingActive && idx == block.items.lastIndex && enableSweep,
                            sweepRevealStyle = sweepRevealStyle,
                            sweepDurationMs = sweepDurationMs,
                            sweepEdgeSoftness = sweepEdgeSoftness,
                            sweepShimmerIntensity = sweepShimmerIntensity,
                            sweepBlurRadiusDp = sweepBlurRadiusDp,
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
                            style = LoomTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = LoomTheme.colors.primary,
                            modifier = Modifier.padding(end = 8.dp),
                        )
                        SweepRevealText(
                            annotated = annotated,
                            style = LoomTheme.typography.bodyLarge,
                            color = onSurface,
                            enableSweep = isTrailingActive && idx == block.items.lastIndex && enableSweep,
                            sweepRevealStyle = sweepRevealStyle,
                            sweepDurationMs = sweepDurationMs,
                            sweepEdgeSoftness = sweepEdgeSoftness,
                            sweepShimmerIntensity = sweepShimmerIntensity,
                            sweepBlurRadiusDp = sweepBlurRadiusDp,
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
                style = LoomTheme.typography.bodyLarge,
                color = onSurface,
                enableSweep = isTrailingActive && enableSweep,
                sweepRevealStyle = sweepRevealStyle,
                sweepDurationMs = sweepDurationMs,
                sweepEdgeSoftness = sweepEdgeSoftness,
                sweepShimmerIntensity = sweepShimmerIntensity,
                sweepBlurRadiusDp = sweepBlurRadiusDp,
                sweepInactiveOpacity = sweepInactiveOpacity,
            )
        }
    }
}

/**
 * Lightweight GPU-accelerated word sweep renderer:
 * - Settled blocks and unthrottled mode render a single static [BasicText] (zero allocation).
 * - [SweepRevealStyle.SLIDING_CURTAIN]: Uses an offscreen GPU layer + horizontal [BlendMode.DstIn]
 *   alpha wipe with configurable smooth gradient edge softness.
 * - [SweepRevealStyle.SHIMMER_GRADIENT]: Pairs the left-to-right curtain wipe with a directional
 *   [BlendMode.SrcAtop] luminous shimmer band locked cleanly to glyph strokes.
 * - [SweepRevealStyle.GPU_BLUR]: Animates strictly inside [Modifier.graphicsLayer] via alpha
 *   and API 31+ GPU [BlurEffect] with zero CPU relayouts per frame.
 */
@Composable
fun SweepRevealText(
    annotated: AnnotatedString,
    style: TextStyle,
    color: Color,
    enableSweep: Boolean,
    sweepRevealStyle: SweepRevealStyle = SweepRevealStyle.SLIDING_CURTAIN,
    sweepDurationMs: Int,
    sweepEdgeSoftness: Float = 0.24f,
    sweepShimmerIntensity: Float = 0.65f,
    sweepBlurRadiusDp: Float,
    sweepInactiveOpacity: Float,
    modifier: Modifier = Modifier,
) {
    val mergedStyle = remember(style, color) { style.copy(color = color) }
    val shimmerAccent = LoomTheme.colors.primary
    if (!enableSweep || annotated.text.isBlank()) {
        BasicText(
            text = annotated,
            style = mergedStyle,
            modifier = modifier,
        )
        return
    }

    val lines = remember(annotated) { sliceAnnotatedIntoLinesAndWords(annotated) }
    val totalWords = remember(lines) { lines.sumOf { it.words.size } }
    // If sweep attaches mid-stream on an existing multi-word block, only animate words appended onward.
    val initialCutoff by remember {
        mutableIntStateOf(if (totalWords > 3) totalWords else 0)
    }
    val durationMs = sweepDurationMs.coerceIn(80, 600)
    val edgeSoftness = sweepEdgeSoftness.coerceIn(0.05f, 0.50f)
    val shimmerIntensity = sweepShimmerIntensity.coerceIn(0.15f, 1.0f)
    val blurPx = with(LocalDensity.current) { sweepBlurRadiusDp.coerceIn(0f, 8f).dp.toPx() }
    val baseOpacity = sweepInactiveOpacity.coerceIn(0f, 0.6f)

    Column(
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = modifier,
    ) {
        lines.forEachIndexed { lineIdx, line ->
            if (line.words.isEmpty()) {
                if (lineIdx < lines.lastIndex) {
                    Spacer(modifier = Modifier.height(6.dp))
                }
            } else {
                WrapWordsLayout(modifier = Modifier.fillMaxWidth()) {
                    line.words.forEachIndexed { localIdx, slice ->
                        val globalIdx = line.globalStartIndex + localIdx
                        key(globalIdx) {
                            SweepWordLeaf(
                                slice = slice,
                                style = mergedStyle,
                                shouldAnimate = globalIdx >= initialCutoff,
                                revealStyle = sweepRevealStyle,
                                durationMs = durationMs,
                                edgeSoftness = edgeSoftness,
                                shimmerIntensity = shimmerIntensity,
                                shimmerAccentColor = shimmerAccent,
                                blurRadiusPx = blurPx,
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
                currentY += lineHeight
                lineHeight = 0
            }
            positionsX[i] = currentX
            positionsY[i] = currentY
            currentX += placeable.width
            lineHeight = maxOf(lineHeight, placeable.height)
        }
        layoutWidth = maxOf(layoutWidth, currentX)
        val totalWidth = layoutWidth.coerceIn(constraints.minWidth, maxWidth)
        val totalHeight = (currentY + lineHeight).coerceIn(constraints.minHeight, constraints.maxHeight)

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
    revealStyle: SweepRevealStyle,
    durationMs: Int,
    edgeSoftness: Float,
    shimmerIntensity: Float,
    shimmerAccentColor: Color,
    blurRadiusPx: Float,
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

    when (revealStyle) {
        SweepRevealStyle.GPU_BLUR -> {
            BasicText(
                text = slice,
                style = style,
                modifier = Modifier.graphicsLayer {
                    val p = progress.value
                    alpha = inactiveOpacity + (1f - inactiveOpacity) * p
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && blurRadiusPx > 0.25f) {
                        val radius = (1f - p) * blurRadiusPx
                        renderEffect = if (radius > 0.25f) {
                            BlurEffect(radius, radius, TileMode.Decal)
                        } else {
                            null
                        }
                    }
                },
            )
        }

        SweepRevealStyle.SLIDING_CURTAIN,
        SweepRevealStyle.SHIMMER_GRADIENT,
        -> {
            val shimmerPeakColor = remember(shimmerAccentColor) {
                lerp(Color.White, shimmerAccentColor, 0.35f)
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
                            edgeSoftness = edgeSoftness,
                            shimmerIntensity = shimmerIntensity,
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

                        if (revealStyle == SweepRevealStyle.SHIMMER_GRADIENT && geom.shimmerAlpha > 0.01f) {
                            val shimmerBrush = Brush.horizontalGradient(
                                colors = listOf(
                                    Color.Transparent,
                                    shimmerPeakColor.copy(alpha = geom.shimmerAlpha),
                                    Color.Transparent,
                                ),
                                startX = geom.shimmerStartPx,
                                endX = geom.shimmerEndPx,
                            )
                            drawRect(
                                brush = shimmerBrush,
                                blendMode = BlendMode.SrcAtop,
                            )
                        }
                    },
            )
        }
    }
}
