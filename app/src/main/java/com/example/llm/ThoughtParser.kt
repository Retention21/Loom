package com.example.llm

data class ParsedAssistantReply(
    val thoughtProcess: String?,
    val visibleContent: String,
    val isThinkingInProgress: Boolean,
)

object ThoughtParser {

    private val COMPLETE_BLOCK_REGEX = Regex(
        pattern = """<(think|thought)>\s*(.*?)\s*</\1>""",
        options = setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
    )

    private val OPEN_TAG_REGEX = Regex(
        pattern = """<(think|thought)>""",
        options = setOf(RegexOption.IGNORE_CASE),
    )

    fun parse(rawContent: String): ParsedAssistantReply {
        if (rawContent.isEmpty()) {
            return ParsedAssistantReply(
                thoughtProcess = null,
                visibleContent = "",
                isThinkingInProgress = false,
            )
        }

        val thoughts = mutableListOf<String>()
        var remaining = COMPLETE_BLOCK_REGEX.replace(rawContent) { match ->
            val inner = match.groupValues[2].trim()
            if (inner.isNotEmpty()) {
                thoughts.add(inner)
            }
            ""
        }

        var inProgress = false
        val openMatch = OPEN_TAG_REGEX.find(remaining)
        if (openMatch != null) {
            inProgress = true
            val trailingThought = remaining.substring(openMatch.range.last + 1).trim()
            if (trailingThought.isNotEmpty()) {
                thoughts.add(trailingThought)
            }
            remaining = remaining.substring(0, openMatch.range.first)
        }

        val combinedThought = thoughts.joinToString("\n\n").trim().takeIf { it.isNotEmpty() }
        val cleanVisible = remaining
            .replace(Regex("</?(?:think|thought)>", RegexOption.IGNORE_CASE), "")
            .trim()

        return ParsedAssistantReply(
            thoughtProcess = combinedThought,
            visibleContent = cleanVisible,
            isThinkingInProgress = inProgress,
        )
    }

    /**
     * Used when Thinking Mode is disabled to guarantee zero <think> tags or accidental
     * scratchpad blocks leak into saved chat history or displayed bubbles.
     */
    fun stripThinkingTags(rawContent: String): String {
        val parsed = parse(rawContent)
        return parsed.visibleContent
    }
}
