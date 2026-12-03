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

    private val TOOL_CALL_REGEX = Regex(
        pattern = """<(?:tool_call|function|parameter)[^>]*>.*?</(?:tool_call|function|parameter)>|<(?:tool_call|function|parameter)[^>]*/>""",
        options = setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
    )

    private val RAW_TAG_STRIP_REGEX = Regex(
        pattern = """</?(?:tool_call|function|parameter)[^>]*>""",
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

        val sanitized = TOOL_CALL_REGEX.replace(rawContent, "")
            .replace(RAW_TAG_STRIP_REGEX, "")

        val thoughts = mutableListOf<String>()
        var remaining = COMPLETE_BLOCK_REGEX.replace(sanitized) { match ->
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

object NonThinkingPromptEnforcer {

    private val THINKING_MODEL_KEYWORDS = listOf(
        "qwen3",
        "qwq",
        "r1",
        "think",
        "reason",
        "lfm",
        "smollm3",
        "cogito",
        "gpt-oss",
        "deepseek",
        "qad",
    )

    fun looksLikeThinkingModel(modelName: String): Boolean {
        val lower = modelName.lowercase()
        return THINKING_MODEL_KEYWORDS.any { lower.contains(it) }
    }

    /**
     * When Thinking Mode is disabled, ensures the formatted prompt closes any open `<think>`
     * or `<thought>` tag inserted by the model template, and for reasoning-capable models adds
     * an empty closed `<think>\n</think>\n` assistant prefill so decoding starts immediately
     * on the final answer token instead of generating hidden reasoning chains.
     */
    fun enforceNoThinkingPrefill(
        prompt: String,
        modelDisplayName: String,
        supportsThinkingTemplate: Boolean,
        enableThinking: Boolean,
    ): String {
        if (enableThinking || prompt.isEmpty()) return prompt

        val trimmedEnd = prompt.trimEnd()
        if (trimmedEnd.endsWith("<think>", ignoreCase = true)) {
            return "$trimmedEnd\n</think>\n"
        }
        if (trimmedEnd.endsWith("<thought>", ignoreCase = true)) {
            return "$trimmedEnd\n</thought>\n"
        }
        if (trimmedEnd.endsWith("</think>", ignoreCase = true) ||
            trimmedEnd.endsWith("</thought>", ignoreCase = true)
        ) {
            return prompt
        }

        val shouldInjectEmptyThought = supportsThinkingTemplate || looksLikeThinkingModel(modelDisplayName)
        if (!shouldInjectEmptyThought) {
            return prompt
        }

        val normalized = if (prompt.endsWith("\n")) prompt else "$prompt\n"
        return "${normalized}<think>\n</think>\n"
    }
}

/**
 * Incremental streaming filter used when Thinking Mode is disabled. Drops `<think>...</think>`
 * and `<thought>...</thought>` spans as tokens arrive without delaying visible tokens or
 * trimming inter-token spaces prematurely before pacing.
 */
class ThoughtStreamFilter {
    private val tagBuffer = StringBuilder()
    private var inThoughtBlock = false
    private var seenVisible = false

    fun accept(chunk: String): String {
        if (chunk.isEmpty()) return ""
        val out = StringBuilder()
        for (ch in chunk) {
            if (tagBuffer.isNotEmpty()) {
                tagBuffer.append(ch)
                val current = tagBuffer.toString()
                val lower = current.lowercase()
                when {
                    lower == "<think>" || lower == "<thought>" -> {
                        inThoughtBlock = true
                        tagBuffer.clear()
                    }
                    lower == "</think>" || lower == "</thought>" -> {
                        inThoughtBlock = false
                        tagBuffer.clear()
                    }
                    TAG_CANDIDATES.any { it.startsWith(lower) } -> {
                        // Keep buffering partial tag match (max 10 chars)
                    }
                    else -> {
                        if (!inThoughtBlock) {
                            appendVisible(out, current)
                        }
                        tagBuffer.clear()
                    }
                }
            } else if (ch == '<') {
                tagBuffer.append(ch)
            } else if (!inThoughtBlock) {
                if (seenVisible || !ch.isWhitespace()) {
                    seenVisible = true
                    out.append(ch)
                }
            }
        }
        return out.toString()
    }

    fun flush(): String {
        if (tagBuffer.isEmpty() || inThoughtBlock) {
            tagBuffer.clear()
            return ""
        }
        val leftover = tagBuffer.toString()
        tagBuffer.clear()
        return if (!seenVisible && leftover.isBlank()) "" else leftover
    }

    private fun appendVisible(out: StringBuilder, text: String) {
        for (c in text) {
            if (seenVisible || !c.isWhitespace()) {
                seenVisible = true
                out.append(c)
            }
        }
    }

    private companion object {
        val TAG_CANDIDATES = listOf("<think>", "</think>", "<thought>", "</thought>")
    }
}

