package com.example.util

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import com.example.ui.theme.JetBrainsMonoFontFamily

object MarkdownAnnotator {
    fun toAnnotatedString(raw: String): AnnotatedString {
        return buildAnnotatedString {
            var currentIndex = 0
            val regex = Regex("""(\*\*(.*?)\*\*|\*(.*?)\*|`([^`]+)`|__([^_]+)__|(_([^_]+)_))""")
            val matches = regex.findAll(raw)

            for (match in matches) {
                if (match.range.first > currentIndex) {
                    append(raw.substring(currentIndex, match.range.first))
                }
                when {
                    match.groupValues[1].startsWith("**") || match.groupValues[1].startsWith("__") -> {
                        val text = match.groupValues[2].ifEmpty { match.groupValues[5] }
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                            append(text)
                        }
                    }
                    match.groupValues[1].startsWith("*") || match.groupValues[1].startsWith("_") -> {
                        val text = match.groupValues[3].ifEmpty { match.groupValues[7] }
                        withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                            append(text)
                        }
                    }
                    match.groupValues[1].startsWith("`") -> {
                        val text = match.groupValues[4]
                        withStyle(
                            SpanStyle(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontWeight = FontWeight.Medium,
                            )
                        ) {
                            append(text)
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
