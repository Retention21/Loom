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
