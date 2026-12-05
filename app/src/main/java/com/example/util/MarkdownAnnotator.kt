package com.example.util

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import com.example.ui.theme.JetBrainsMonoFontFamily

sealed interface MarkdownBlock {
    data class Heading(val level: Int, val rawText: String) : MarkdownBlock
    data class BulletList(val items: List<String>) : MarkdownBlock
    data class NumberedList(val items: List<Pair<String, String>>) : MarkdownBlock
    data class Blockquote(val rawText: String) : MarkdownBlock
    data object HorizontalRule : MarkdownBlock
    data class CodeFence(val language: String, val code: String, val isClosed: Boolean) : MarkdownBlock
    data class Paragraph(val rawText: String) : MarkdownBlock
}

object MarkdownBlockParser {

    private val HEADING_REGEX = Regex("""^(#{1,3})\s+(.+)$""")
    private val BULLET_REGEX = Regex("""^\s*[-*+]\s+(.+)$""")
    private val NUMBERED_REGEX = Regex("""^\s*(\d+[.)])\s+(.+)$""")
    private val HR_REGEX = Regex("""^\s*(?:---+|\*\*\*+|___+)\s*$""")
    private val FENCE_OPEN_REGEX = Regex("""^\s*```([A-Za-z0-9_+#.-]*)\s*$""")

    fun parseBlocks(raw: String): List<MarkdownBlock> {
        if (raw.isBlank()) return emptyList()
        val blocks = mutableListOf<MarkdownBlock>()
        val lines = raw.replace("\r\n", "\n").split('\n')

        val paragraphBuf = mutableListOf<String>()
        val bulletBuf = mutableListOf<String>()
        val numberedBuf = mutableListOf<Pair<String, String>>()
        val quoteBuf = mutableListOf<String>()

        var inCodeFence = false
        var codeLang = ""
        val codeBuf = mutableListOf<String>()

        fun flushParagraph() {
            if (paragraphBuf.isNotEmpty()) {
                blocks.add(MarkdownBlock.Paragraph(paragraphBuf.joinToString("\n")))
                paragraphBuf.clear()
            }
        }

        fun flushBullets() {
            if (bulletBuf.isNotEmpty()) {
                blocks.add(MarkdownBlock.BulletList(bulletBuf.toList()))
                bulletBuf.clear()
            }
        }

        fun flushNumbered() {
            if (numberedBuf.isNotEmpty()) {
                blocks.add(MarkdownBlock.NumberedList(numberedBuf.toList()))
                numberedBuf.clear()
            }
        }

        fun flushQuotes() {
            if (quoteBuf.isNotEmpty()) {
                blocks.add(MarkdownBlock.Blockquote(quoteBuf.joinToString("\n")))
                quoteBuf.clear()
            }
        }

        fun flushNonCodeBuffers() {
            flushParagraph()
            flushBullets()
            flushNumbered()
            flushQuotes()
        }

        for (line in lines) {
            if (inCodeFence) {
                if (line.trim() == "```") {
                    blocks.add(
                        MarkdownBlock.CodeFence(
                            language = codeLang,
                            code = codeBuf.joinToString("\n"),
                            isClosed = true,
                        )
                    )
                    inCodeFence = false
                    codeLang = ""
                    codeBuf.clear()
                } else {
                    codeBuf.add(line)
                }
                continue
            }

            val fenceMatch = FENCE_OPEN_REGEX.matchEntire(line)
            if (fenceMatch != null) {
                flushNonCodeBuffers()
                inCodeFence = true
                codeLang = fenceMatch.groupValues[1].trim()
                continue
            }

            if (line.isBlank()) {
                flushNonCodeBuffers()
                continue
            }

            if (HR_REGEX.matches(line)) {
                flushNonCodeBuffers()
                blocks.add(MarkdownBlock.HorizontalRule)
                continue
            }

            val headingMatch = HEADING_REGEX.matchEntire(line.trimStart())
            if (headingMatch != null) {
                flushNonCodeBuffers()
                blocks.add(
                    MarkdownBlock.Heading(
                        level = headingMatch.groupValues[1].length.coerceIn(1, 3),
                        rawText = headingMatch.groupValues[2].trim(),
                    )
                )
                continue
            }

            val bulletMatch = BULLET_REGEX.matchEntire(line)
            if (bulletMatch != null) {
                flushParagraph()
                flushNumbered()
                flushQuotes()
                bulletBuf.add(bulletMatch.groupValues[1].trim())
                continue
            }

            val numberedMatch = NUMBERED_REGEX.matchEntire(line)
            if (numberedMatch != null) {
                flushParagraph()
                flushBullets()
                flushQuotes()
                numberedBuf.add(numberedMatch.groupValues[1] to numberedMatch.groupValues[2].trim())
                continue
            }

            val trimmed = line.trimStart()
            if (trimmed.startsWith(">")) {
                flushParagraph()
                flushBullets()
                flushNumbered()
                quoteBuf.add(trimmed.removePrefix(">").trimStart())
                continue
            }

            flushBullets()
            flushNumbered()
            flushQuotes()
            paragraphBuf.add(line)
        }

        if (inCodeFence) {
            blocks.add(
                MarkdownBlock.CodeFence(
                    language = codeLang,
                    code = codeBuf.joinToString("\n"),
                    isClosed = false,
                )
            )
        }
        flushNonCodeBuffers()
        return blocks
    }
}

object MarkdownAnnotator {

    private val INLINE_REGEX = Regex(
        pattern = """(`([^`\n]+)`|\*\*\*([^\*\n]+?)\*\*\*|~~([^~\n]+?)~~|\*\*([^\*\n]+?)\*\*|(?<!\w)__([^_\n]+?)__(?!\w)|\*([^\*\n]+?)\*|(?<!\w)_([^_\n]+?)_(?!\w)|\[([^\]]+)\]\(([^\)]+)\))"""
    )

    fun toAnnotatedString(
        raw: String,
        inlineCodeBg: Color = Color.Unspecified,
        linkColor: Color = Color.Unspecified,
    ): AnnotatedString {
        if (raw.isEmpty()) return AnnotatedString("")
        return buildAnnotatedString {
            var currentIndex = 0
            val matches = INLINE_REGEX.findAll(raw)

            for (match in matches) {
                if (match.range.first > currentIndex) {
                    append(raw.substring(currentIndex, match.range.first))
                }
                val whole = match.groupValues[1]
                when {
                    whole.startsWith("`") -> {
                        val codeText = match.groupValues[2]
                        withStyle(
                            SpanStyle(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontWeight = FontWeight.Medium,
                                background = inlineCodeBg,
                            )
                        ) {
                            append(codeText)
                        }
                    }
                    whole.startsWith("***") -> {
                        val text = match.groupValues[3]
                        withStyle(
                            SpanStyle(
                                fontWeight = FontWeight.Bold,
                                fontStyle = FontStyle.Italic,
                            )
                        ) {
                            append(text)
                        }
                    }
                    whole.startsWith("~~") -> {
                        val text = match.groupValues[4]
                        withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) {
                            append(text)
                        }
                    }
                    whole.startsWith("**") || whole.startsWith("__") -> {
                        val text = match.groupValues[5].ifEmpty { match.groupValues[6] }
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                            append(text)
                        }
                    }
                    whole.startsWith("*") || whole.startsWith("_") -> {
                        val text = match.groupValues[7].ifEmpty { match.groupValues[8] }
                        withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                            append(text)
                        }
                    }
                    whole.startsWith("[") -> {
                        val label = match.groupValues[9]
                        withStyle(
                            SpanStyle(
                                color = linkColor,
                                textDecoration = TextDecoration.Underline,
                                fontWeight = FontWeight.Medium,
                            )
                        ) {
                            append(label)
                        }
                    }
                }
                currentIndex = match.range.last + 1
            }
            if (currentIndex < raw.length) {
                append(raw.substring(currentIndex))
            }
        }
    }
}

/**
 * Buffers incoming streaming tokens while markdown line prefixes (`# `, `- `, `> `, fences) or
 * inline spans (`**bold**`, `` `code` ``, `*italic*`, `~~strike~~`, `[text](url)`) are incomplete,
 * releasing only formatting-complete text so styled prose never snaps or flickers mid-stream.
 */
class MarkdownStreamHoldBuffer {
    private val pending = StringBuilder()

    fun accept(chunk: String): String {
        if (chunk.isEmpty()) return ""
        pending.append(chunk)
        val raw = pending.toString()
        val safeEnd = findSafeReleaseEnd(raw)
        if (safeEnd <= 0) return ""
        val ready = raw.substring(0, safeEnd)
        pending.delete(0, safeEnd)
        return ready
    }

    fun flush(): String {
        if (pending.isEmpty()) return ""
        val tail = pending.toString()
        pending.clear()
        return tail
    }

    companion object {
        private val INLINE_SPAN_PATTERNS = listOf(
            "```",
            "***",
            "**",
            "__",
            "~~",
        )

        fun hasOpenInlineSpan(text: String): Boolean {
            return findSafeReleaseEnd(text) < text.length
        }

        fun findSafeReleaseEnd(raw: String): Int {
            if (raw.isEmpty()) return 0
            var i = 0
            val len = raw.length
            var atLineStart = true

            while (i < len) {
                val ch = raw[i]
                if (ch == '\n') {
                    atLineStart = true
                    i++
                    continue
                }

                if (atLineStart) {
                    val lineStart = i
                    var p = i
                    while (p < len && (raw[p] == ' ' || raw[p] == '\t')) p++
                    if (p == len) return lineStart

                    // Code fence header line: hold until newline arrives (bounded)
                    if (raw.startsWith("```", p)) {
                        val nl = raw.indexOf('\n', p)
                        if (nl == -1 && len - lineStart < 48) {
                            return lineStart
                        }
                    }

                    // Heading (#, ##, ###), blockquote (>), or list (- , * , + , 1. ) prefix without body yet
                    if (raw[p] == '#') {
                        var hashes = p
                        while (hashes < len && hashes - p < 3 && raw[hashes] == '#') hashes++
                        if (hashes == len || (hashes < len && raw[hashes].isWhitespace())) {
                            var body = hashes
                            while (body < len && (raw[body] == ' ' || raw[body] == '\t')) body++
                            if (body == len && len - lineStart < 16) return lineStart
                        }
                    } else if (raw[p] == '>') {
                        var body = p + 1
                        while (body < len && (raw[body] == ' ' || raw[body] == '\t')) body++
                        if (body == len && len - lineStart < 16) return lineStart
                    } else if ((raw[p] == '-' || raw[p] == '+' || raw[p] == '*') &&
                        (p + 1 == len || raw[p + 1] == ' ' || raw[p + 1] == '\t')
                    ) {
                        var body = p + 1
                        while (body < len && (raw[body] == ' ' || raw[body] == '\t')) body++
                        if (body == len && len - lineStart < 16) return lineStart
                    } else if (raw[p].isDigit()) {
                        var d = p
                        while (d < len && raw[d].isDigit() && d - p < 4) d++
                        if (d < len && (raw[d] == '.' || raw[d] == ')')) {
                            var body = d + 1
                            while (body < len && (raw[body] == ' ' || raw[body] == '\t')) body++
                            if (body == len && len - lineStart < 16) return lineStart
                        }
                    }

                    atLineStart = false
                }

                // Inline code span: `...`
                if (ch == '`') {
                    // Skip triple fence markers if part of a fence line
                    if (raw.startsWith("```", i)) {
                        i += 3
                        continue
                    }
                    val closeIdx = raw.indexOf('`', i + 1)
                    val nlIdx = raw.indexOf('\n', i + 1)
                    if (closeIdx == -1 || (nlIdx != -1 && nlIdx < closeIdx)) {
                        if ((nlIdx == -1) && (len - i < MAX_INLINE_CODE_HOLD_CHARS)) return i
                        i++
                        continue
                    }
                    i = closeIdx + 1
                    continue
                }

                // Triple/Double inline emphasis & strikethrough
                val matchedDouble = INLINE_SPAN_PATTERNS.firstOrNull { it != "```" && raw.startsWith(it, i) }
                if (matchedDouble != null) {
                    if (matchedDouble == "__" && i > 0 && raw[i - 1].isLetterOrDigit()) {
                        i += 2
                        continue
                    }
                    val closeIdx = raw.indexOf(matchedDouble, i + matchedDouble.length)
                    val paraBreak = raw.indexOf("\n\n", i + matchedDouble.length)
                    val nlIdx = raw.indexOf('\n', i + matchedDouble.length)
                    if (closeIdx == -1 || (paraBreak != -1 && paraBreak < closeIdx)) {
                        if (paraBreak == -1 && nlIdx == -1 && (len - i < MAX_DOUBLE_SPAN_HOLD_CHARS)) return i
                        i += matchedDouble.length
                        continue
                    }
                    i = closeIdx + matchedDouble.length
                    continue
                }

                // Single *italic* or _italic_ (only when attached to non-whitespace content, not math operators / snake_case)
                if (ch == '*' || ch == '_') {
                    if (ch == '_' && i > 0 && raw[i - 1].isLetterOrDigit()) {
                        i++
                        continue
                    }
                    val hasOpeningContent = (i + 1 == len) || !raw[i + 1].isWhitespace()
                    if (hasOpeningContent) {
                        var closeIdx = raw.indexOf(ch, i + 1)
                        while (closeIdx != -1 && ch == '_' && closeIdx + 1 < len && raw[closeIdx + 1].isLetterOrDigit()) {
                            closeIdx = raw.indexOf(ch, closeIdx + 1)
                        }
                        val nlIdx = raw.indexOf('\n', i + 1)
                        if (closeIdx == -1 || (nlIdx != -1 && nlIdx < closeIdx)) {
                            if (nlIdx == -1 && (len - i < MAX_SINGLE_SPAN_HOLD_CHARS)) return i
                            i++
                            continue
                        }
                        i = closeIdx + 1
                        continue
                    }
                }

                // Markdown link: [label](url)
                if (ch == '[') {
                    val closeBracket = raw.indexOf("](", i + 1)
                    val closeParen = if (closeBracket != -1) raw.indexOf(')', closeBracket + 2) else -1
                    val nlIdx = raw.indexOf('\n', i + 1)
                    if (closeParen == -1 || (nlIdx != -1 && nlIdx < closeParen)) {
                        if (nlIdx == -1 && (len - i < MAX_LINK_HOLD_CHARS)) return i
                        i++
                        continue
                    }
                    i = closeParen + 1
                    continue
                }

                i++
            }
            return len
        }

        private const val MAX_SINGLE_SPAN_HOLD_CHARS = 22
        private const val MAX_DOUBLE_SPAN_HOLD_CHARS = 28
        private const val MAX_INLINE_CODE_HOLD_CHARS = 28
        private const val MAX_LINK_HOLD_CHARS = 48
    }
}

