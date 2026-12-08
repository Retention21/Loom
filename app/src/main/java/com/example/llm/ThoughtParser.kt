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

    private val UNCLOSED_TOOL_REGEX = Regex(
        pattern = """<(?:tool_call|function|parameter)\b[^>]*>.*$""",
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
            .let { UNCLOSED_TOOL_REGEX.replace(it, "") }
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
     * Used when Thinking Mode is disabled to guarantee zero <think> or <tool_call> tags
     * leak into saved chat history or displayed bubbles.
     */
    fun stripThinkingTags(rawContent: String): String {
        val parsed = parse(rawContent)
        return parsed.visibleContent
    }

    /**
     * If a reasoning model (such as RWKV-7 World G1 or Qwen3) exhausts its token budget inside
     * <think>...</think> without closing the tag, salvage the final concise line so users receive
     * a visible answer plus a clear notice rather than an empty vanish.
     */
    fun recoverVisibleFromExhaustedThinking(rawContent: String): String? {
        if (rawContent.isBlank()) return null
        val parsed = parse(rawContent)
        if (parsed.visibleContent.isNotBlank()) return parsed.visibleContent
        val inner = parsed.thoughtProcess?.trim().orEmpty()
        if (inner.isEmpty()) return null
        val candidate = inner
            .lines()
            .map { it.trim() }
            .lastOrNull { it.length >= 6 }
            ?: inner.takeLast(240)
        return candidate.take(280).trim().takeIf { it.isNotEmpty() }
    }
}

object NonThinkingPromptEnforcer {

    private val THINKING_MODEL_KEYWORDS = listOf(
        "qwen3",
        "qwen3next",
        "qwen3.5",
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
        "rwkv",
        "-g1",
        "_g1",
        "mamba",
        "jamba",
        "deltanet",
        "bamba",
    )

    fun looksLikeThinkingModel(modelName: String): Boolean {
        val lower = modelName.lowercase()
        return THINKING_MODEL_KEYWORDS.any { lower.contains(it) }
    }

    /**
     * When Thinking Mode is disabled, ensures the formatted prompt closes any open `<think>`
     * or `<thought>` tag inserted by the model template, and for reasoning-capable models adds
     * an empty closed `<think>\n</think>\n` assistant prefill so decoding starts immediately
     * on the final answer token instead of generating hidden reasoning chains or tool calls.
     */
    fun enforceNoThinkingPrefill(
        prompt: String,
        modelDisplayName: String,
        supportsThinkingTemplate: Boolean,
        enableThinking: Boolean,
        isRwkvWorld: Boolean = false,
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

        if (isRwkvWorld && trimmedEnd.endsWith("Assistant:", ignoreCase = true)) {
            // RWKV World G1 official non-thinking assistant anchor uses `Assistant: <think>\n</think>`
            return "$trimmedEnd <think>\n</think>\n"
        }

        val normalized = if (prompt.endsWith("\n")) prompt else "$prompt\n"
        return "${normalized}<think>\n</think>\n"
    }
}

/**
 * Incremental streaming filter used when Thinking Mode is disabled. Drops `<think>...</think>`,
 * `<thought>...</thought>`, and `<tool_call>...</tool_call>` / `<function>` / `<parameter>` spans
 * live as tokens arrive without delaying normal visible text or corrupting math inequalities.
 */
class ThoughtStreamFilter {
    private val tagBuffer = StringBuilder()
    private val activeHiddenStack = mutableListOf<String>()
    private var seenVisible = false

    fun accept(chunk: String): String {
        if (chunk.isEmpty()) return ""
        val out = StringBuilder()
        for (ch in chunk) {
            if (tagBuffer.isNotEmpty()) {
                tagBuffer.append(ch)
                val current = tagBuffer.toString()
                if (ch == '>') {
                    val inner = current.substring(1, current.length - 1).trim()
                    val parsedTag = parseRecognizedTag(inner)
                    if (parsedTag != null) {
                        val (isClosing, isSelfClosing, tagName) = parsedTag
                        if (isClosing) {
                            val idx = activeHiddenStack.lastIndexOf(tagName)
                            if (idx >= 0) {
                                while (activeHiddenStack.size > idx) {
                                    activeHiddenStack.removeAt(activeHiddenStack.lastIndex)
                                }
                            }
                        } else if (!isSelfClosing) {
                            activeHiddenStack.add(tagName)
                        }
                        tagBuffer.clear()
                    } else {
                        if (activeHiddenStack.isEmpty()) {
                            appendVisible(out, current)
                        }
                        tagBuffer.clear()
                    }
                } else {
                    val bodyLower = current.substring(1).lowercase()
                    if (ch == '\n' || current.length > MAX_TAG_BUFFER_LEN || !couldStillBeRecognizedTag(bodyLower)) {
                        if (activeHiddenStack.isEmpty()) {
                            appendVisible(out, current)
                        }
                        tagBuffer.clear()
                    }
                }
            } else if (ch == '<') {
                tagBuffer.append(ch)
            } else if (activeHiddenStack.isEmpty()) {
                if (seenVisible || !ch.isWhitespace()) {
                    seenVisible = true
                    out.append(ch)
                }
            }
        }
        return out.toString()
    }

    fun flush(): String {
        if (tagBuffer.isEmpty() || activeHiddenStack.isNotEmpty()) {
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

    private fun couldStillBeRecognizedTag(bodyLower: String): Boolean {
        if (bodyLower.isEmpty()) return true
        val normalized = if (bodyLower.startsWith("/")) bodyLower.drop(1) else bodyLower
        if (normalized.isEmpty() && bodyLower == "/") return true

        val delimIdx = normalized.indexOfFirst { it == '=' || it == ' ' || it == '/' || it == '>' }
        if (delimIdx >= 0) {
            val head = normalized.substring(0, delimIdx)
            return head in HIDDEN_TAG_NAMES
        }
        return HIDDEN_TAG_NAMES.any { it.startsWith(normalized) }
    }

    private data class RecognizedTag(
        val isClosing: Boolean,
        val isSelfClosing: Boolean,
        val tagName: String,
    )

    private fun parseRecognizedTag(inner: String): RecognizedTag? {
        if (inner.isEmpty()) return null
        val isClosing = inner.startsWith("/")
        val trimmed = if (isClosing) inner.drop(1).trim() else inner
        val isSelfClosing = !isClosing && trimmed.endsWith("/")
        val cleanBody = if (isSelfClosing) trimmed.dropLast(1).trim() else trimmed
        val name = cleanBody
            .substringBefore('=')
            .substringBefore(' ')
            .substringBefore('\t')
            .lowercase()
        return if (name in HIDDEN_TAG_NAMES) {
            RecognizedTag(isClosing = isClosing, isSelfClosing = isSelfClosing, tagName = name)
        } else {
            null
        }
    }

    private companion object {
        const val MAX_TAG_BUFFER_LEN = 96
        val HIDDEN_TAG_NAMES = setOf("think", "thought", "tool_call", "function", "parameter")
    }
}

