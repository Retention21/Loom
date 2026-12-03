package com.example.ui.components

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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.model.SweepAnimationMode
import com.example.ui.theme.MonoCodeStyle
import com.example.util.MarkdownAnnotator
import com.example.util.MarkdownBlock
import com.example.util.MarkdownBlockParser

private fun lerpFloat(start: Float, stop: Float, fraction: Float): Float =
    start + (stop - start) * fraction

private data class WordSpanRange(
    val start: Int,
    val end: Int,
)

private fun extractWordSpans(text: String): List<WordSpanRange> {
    if (text.isEmpty()) return emptyList()
    val list = mutableListOf<WordSpanRange>()
    var i = 0
    val len = text.length
    while (i < len) {
        while (i < len && text[i].isWhitespace()) i++
        if (i >= len) break
        val start = i
        while (i < len && !text[i].isWhitespace()) i++
        list.add(WordSpanRange(start, i))
    }
    return list
}

@Composable
fun RichMarkdownContent(
    markdown: String,
    isStreamingRow: Boolean,
    sweepMode: SweepAnimationMode,
    sweepDurationMs: Int,
    sweepGradientSoftness: Float,
    sweepInactiveOpacity: Float,
) {
    val blocks = remember(markdown) {
        MarkdownBlockParser.parseBlocks(markdown)
    }

    if (blocks.isEmpty()) {
        Text(
            text = "...",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }

    val settledCount = if (isStreamingRow) (blocks.size - 1).coerceAtLeast(0) else blocks.size
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (idx in blocks.indices) {
            val block = blocks[idx]
            val isTrailingActive = isStreamingRow && idx == blocks.lastIndex
            MarkdownBlockItem(
                block = block,
                isTrailingActive = isTrailingActive,
                sweepMode = sweepMode,
                sweepDurationMs = sweepDurationMs,
                sweepGradientSoftness = sweepGradientSoftness,
                sweepInactiveOpacity = sweepInactiveOpacity,
            )
        }
        if (settledCount < 0) Unit
    }
}

@Composable
private fun MarkdownBlockItem(
    block: MarkdownBlock,
    isTrailingActive: Boolean,
    sweepMode: SweepAnimationMode,
    sweepDurationMs: Int,
    sweepGradientSoftness: Float,
    sweepInactiveOpacity: Float,
) {
    val inlineCodeBg = MaterialTheme.colorScheme.surfaceContainerHighest
    val linkColor = MaterialTheme.colorScheme.primary
    val onSurface = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant

    when (block) {
        is MarkdownBlock.CodeFence -> {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    if (block.language.isNotBlank() && block.language.length <= 20) {
                        Text(
                            text = block.language,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                    }
                    Text(
                        text = block.code.trimEnd(),
                        style = MonoCodeStyle,
                        color = onSurface,
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                    )
                }
            }
        }

        MarkdownBlock.HorizontalRule -> {
            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant,
                modifier = Modifier.padding(vertical = 4.dp),
            )
        }

        is MarkdownBlock.Heading -> {
            val headingStyle = when (block.level) {
                1 -> MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
                2 -> MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                else -> MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold)
            }
            val annotated = remember(block.rawText, inlineCodeBg, linkColor) {
                MarkdownAnnotator.toAnnotatedString(block.rawText, inlineCodeBg, linkColor)
            }
            SweepRevealText(
                annotated = annotated,
                style = headingStyle,
                color = onSurface,
                enableSweep = isTrailingActive && sweepMode != SweepAnimationMode.OFF,
                sweepMode = sweepMode,
                sweepDurationMs = sweepDurationMs,
                sweepGradientSoftness = sweepGradientSoftness,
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
                    .background(MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.65f))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .height(20.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(MaterialTheme.colorScheme.primary)
                )
                Spacer(modifier = Modifier.width(10.dp))
                SweepRevealText(
                    annotated = annotated,
                    style = MaterialTheme.typography.bodyMedium.copy(fontStyle = FontStyle.Italic),
                    color = onSurfaceVariant,
                    enableSweep = isTrailingActive && sweepMode != SweepAnimationMode.OFF,
                    sweepMode = sweepMode,
                    sweepDurationMs = sweepDurationMs,
                    sweepGradientSoftness = sweepGradientSoftness,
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
                        Text(
                            text = "•",
                            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(end = 8.dp),
                        )
                        SweepRevealText(
                            annotated = annotated,
                            style = MaterialTheme.typography.bodyLarge,
                            color = onSurface,
                            enableSweep = isTrailingActive && idx == block.items.lastIndex && sweepMode != SweepAnimationMode.OFF,
                            sweepMode = sweepMode,
                            sweepDurationMs = sweepDurationMs,
                            sweepGradientSoftness = sweepGradientSoftness,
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
                        Text(
                            text = marker,
                            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(end = 8.dp),
                        )
                        SweepRevealText(
                            annotated = annotated,
                            style = MaterialTheme.typography.bodyLarge,
                            color = onSurface,
                            enableSweep = isTrailingActive && idx == block.items.lastIndex && sweepMode != SweepAnimationMode.OFF,
                            sweepMode = sweepMode,
                            sweepDurationMs = sweepDurationMs,
                            sweepGradientSoftness = sweepGradientSoftness,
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
                style = MaterialTheme.typography.bodyLarge,
                color = onSurface,
                enableSweep = isTrailingActive && sweepMode != SweepAnimationMode.OFF,
                sweepMode = sweepMode,
                sweepDurationMs = sweepDurationMs,
                sweepGradientSoftness = sweepGradientSoftness,
                sweepInactiveOpacity = sweepInactiveOpacity,
            )
        }
    }
}

/**
 * Dual-mode word reveal animation:
 * - OFF: static text render
 * - PERFORMANCE: fast word-alpha stepping strictly on active trailing block, zero Brush shaders
 * - QUALITY: true left-to-right horizontal gradient opacity sweep per word using TextLayoutResult geometry
 */
@Composable
fun SweepRevealText(
    annotated: AnnotatedString,
    style: TextStyle,
    color: Color,
    enableSweep: Boolean,
    sweepMode: SweepAnimationMode,
    sweepDurationMs: Int,
    sweepGradientSoftness: Float,
    sweepInactiveOpacity: Float,
    modifier: Modifier = Modifier,
) {
    if (!enableSweep || sweepMode == SweepAnimationMode.OFF || annotated.text.isBlank()) {
        Text(
            text = annotated,
            style = style,
            color = color,
            modifier = modifier,
        )
        return
    }

    val wordSpans = remember(annotated.text) { extractWordSpans(annotated.text) }
    val wordStartTimes = remember { mutableStateListOf<Long>() }
    var frameNowMs by remember { mutableLongStateOf(0L) }
    var textLayout by remember { mutableStateOf<TextLayoutResult?>(null) }

    val effectiveDuration = if (sweepMode == SweepAnimationMode.PERFORMANCE) {
        110L
    } else {
        sweepDurationMs.coerceIn(80, 800).toLong()
    }
    val staggerMs = (effectiveDuration * 0.48f).toLong().coerceIn(25L, 140L)

    // Assign sequential start timestamps whenever new words arrive so left-to-right order holds cleanly
    LaunchedEffect(wordSpans.size) {
        val now = withFrameMillis { it }
        frameNowMs = now
        if (wordSpans.size < wordStartTimes.size) {
            wordStartTimes.clear()
        }
        val prevCount = wordStartTimes.size
        if (wordSpans.size > prevCount) {
            var nextAllowedStart = if (prevCount == 0) {
                now
            } else {
                maxOf(now, wordStartTimes.last() + staggerMs)
            }
            for (idx in prevCount until wordSpans.size) {
                wordStartTimes.add(nextAllowedStart)
                nextAllowedStart += staggerMs
            }
        }
    }

    // Drive frame clock only while any word is still sweeping (< 1.0f); exits immediately at idle
    val needsAnimation = wordSpans.isNotEmpty() && (
        wordStartTimes.size < wordSpans.size ||
            (wordStartTimes.isNotEmpty() && frameNowMs < wordStartTimes.last() + effectiveDuration)
        )

    LaunchedEffect(needsAnimation, effectiveDuration, wordSpans.size) {
        if (!needsAnimation) return@LaunchedEffect
        while (true) {
            val now = withFrameMillis { it }
            frameNowMs = now
            val lastStart = wordStartTimes.lastOrNull() ?: break
            if (now >= lastStart + effectiveDuration && wordStartTimes.size >= wordSpans.size) {
                break
            }
        }
    }

    val baseInactive = if (sweepMode == SweepAnimationMode.PERFORMANCE) {
        0.18f
    } else {
        sweepInactiveOpacity.coerceIn(0f, 0.6f)
    }

    val sweptAnnotated = if (wordSpans.isEmpty()) {
        annotated
    } else {
        buildAnnotatedString {
            append(annotated)
            for (i in wordSpans.indices) {
                val span = wordSpans[i]
                val startTime = wordStartTimes.getOrNull(i)
                val frac = when {
                    startTime == null -> 0f
                    frameNowMs <= startTime -> 0f
                    else -> ((frameNowMs - startTime).toFloat() / effectiveDuration.toFloat()).coerceIn(0f, 1f)
                }

                if (frac >= 1f) continue

                if (frac <= 0f) {
                    addStyle(
                        style = SpanStyle(color = color.copy(alpha = baseInactive)),
                        start = span.start,
                        end = span.end,
                    )
                } else if (sweepMode == SweepAnimationMode.QUALITY && textLayout != null) {
                    val layout = textLayout!!
                    val endIdx = (span.end - 1).coerceAtLeast(span.start)
                    if (endIdx < layout.layoutInput.text.length) {
                        val startBox = layout.getBoundingBox(span.start)
                        val endBox = layout.getBoundingBox(endIdx)
                        if (kotlin.math.abs(startBox.top - endBox.top) < 2f && endBox.right > startBox.left) {
                            val wordWidth = (endBox.right - startBox.left).coerceAtLeast(8f)
                            val halfFeather = sweepGradientSoftness.coerceIn(0.1f, 0.95f) * 0.55f
                            val sweepCenter = lerpFloat(-halfFeather, 1f + halfFeather, frac)
                            val x0 = startBox.left + (sweepCenter - halfFeather) * wordWidth
                            val x1 = (startBox.left + (sweepCenter + halfFeather) * wordWidth).coerceAtLeast(x0 + 2f)
                            addStyle(
                                style = SpanStyle(
                                    brush = Brush.horizontalGradient(
                                        colors = listOf(color, color.copy(alpha = baseInactive)),
                                        startX = x0,
                                        endX = x1,
                                        tileMode = TileMode.Clamp,
                                    )
                                ),
                                start = span.start,
                                end = span.end,
                            )
                        } else {
                            addStyle(
                                style = SpanStyle(color = color.copy(alpha = lerpFloat(baseInactive, 1f, frac))),
                                start = span.start,
                                end = span.end,
                            )
                        }
                    } else {
                        addStyle(
                            style = SpanStyle(color = color.copy(alpha = lerpFloat(baseInactive, 1f, frac))),
                            start = span.start,
                            end = span.end,
                        )
                    }
                } else {
                    // Performance mode: pure color-alpha step per word, zero shaders
                    addStyle(
                        style = SpanStyle(color = color.copy(alpha = lerpFloat(baseInactive, 1f, frac))),
                        start = span.start,
                        end = span.end,
                    )
                }
            }
        }
    }

    Text(
        text = sweptAnnotated,
        style = style,
        color = color,
        onTextLayout = { textLayout = it },
        modifier = modifier,
    )
}
