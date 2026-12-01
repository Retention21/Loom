package com.example.llm

import com.example.data.local.ChatMessageEntity
import com.example.data.local.LorebookEntryEntity
import com.example.data.model.MessageRole

data class ParsedLoreUpsert(
    val title: String,
    val keywords: String,
    val content: String,
)

object LorebookEngineHelper {

    fun isExplicitLoreUpdateCommand(text: String): Boolean {
        val trimmed = text.trim().lowercase()
        return trimmed == "/lore update" ||
            trimmed == "/lorebook" ||
            trimmed.startsWith("/lore ") ||
            trimmed.contains("update lorebook") ||
            trimmed.contains("update the lorebook") ||
            trimmed.contains("save to lorebook") ||
            trimmed.startsWith("remember this:")
    }

    /**
     * Selects pinned and keyword-triggered Lorebook entries within a strict token budget
     * so small on-device models keep KV-cache memory minimal and prefill fast.
     */
    fun buildMatchingLoreContext(
        entries: List<LorebookEntryEntity>,
        recentMessages: List<ChatMessageEntity>,
        currentUserPrompt: String,
        tokenBudget: Int,
    ): String {
        if (entries.isEmpty() || tokenBudget <= 0) return ""

        val searchCorpus = buildString {
            append(currentUserPrompt.lowercase())
            recentMessages.takeLast(4).forEach { msg ->
                append(' ').append(msg.content.lowercase())
            }
        }

        val pinned = entries.filter { it.isPinned }.sortedByDescending { it.priority }
        val triggered = entries.filter { !it.isPinned }.filter { entry ->
            val keywords = entry.keywords
                .split(',')
                .map { it.trim().lowercase() }
                .filter { it.isNotEmpty() }
            val titleHit = entry.title.isNotBlank() && searchCorpus.contains(entry.title.lowercase())
            titleHit || keywords.any { kw -> searchCorpus.contains(kw) }
        }.sortedByDescending { it.priority }

        val ordered = (pinned + triggered).distinctBy { it.id }
        if (ordered.isEmpty()) return ""

        val charBudget = tokenBudget * 4
        val result = StringBuilder("[Lorebook Context]\n")
        for (entry in ordered) {
            val line = "- ${entry.title}: ${entry.content}\n"
            if (result.length + line.length > charBudget) break
            result.append(line)
        }
        return if (result.length > "[Lorebook Context]\n".length) result.toString().trim() else ""
    }

    /**
     * Builds an ultra-compact prompt for the dedicated small Lorebook updater model
     * using the user's editable concise rule set and only the latest delta turns.
     */
    fun buildLoreExtractionPrompt(
        rulesPrompt: String,
        existingEntries: List<LorebookEntryEntity>,
        recentMessages: List<ChatMessageEntity>,
        turnWindow: Int,
    ): String {
        val sb = StringBuilder()
        sb.append(rulesPrompt.trim()).append("\n\n")

        if (existingEntries.isNotEmpty()) {
            sb.append("EXISTING:\n")
            existingEntries.take(10).forEach { entry ->
                sb.append("- ").append(entry.title).append(": ")
                    .append(entry.content.take(100)).append("\n")
            }
            sb.append("\n")
        }

        sb.append("DIALOGUE:\n")
        val delta = recentMessages
            .filter { it.role != MessageRole.SYSTEM }
            .takeLast((turnWindow * 2).coerceIn(2, 10))
        delta.forEach { msg ->
            val speaker = if (msg.role == MessageRole.USER) "User" else "Assistant"
            sb.append(speaker).append(": ").append(msg.content.take(360)).append("\n")
        }
        sb.append("\nOUTPUT:")
        return sb.toString()
    }

    fun parseLorebookUpdates(rawOutput: String): List<ParsedLoreUpsert> {
        val trimmed = rawOutput.trim()
        if (trimmed.isEmpty() || trimmed.equals("NONE", ignoreCase = true)) {
            return emptyList()
        }

        val results = mutableListOf<ParsedLoreUpsert>()
        for (rawLine in trimmed.lines()) {
            val line = rawLine.trim().removePrefix("- ").removePrefix("* ").trim()
            if (line.isEmpty() || line.equals("NONE", ignoreCase = true)) continue

            val parts = line.split('|').map { it.trim() }
            when {
                parts.size >= 4 && parts[0].uppercase().contains("UPSERT") -> {
                    val title = parts[1].take(60)
                    val keywords = parts[2].take(120)
                    val content = parts.drop(3).joinToString(" | ").take(240)
                    if (title.isNotEmpty() && content.isNotEmpty()) {
                        results.add(ParsedLoreUpsert(title, keywords, content))
                    }
                }
                parts.size == 3 && !parts[0].uppercase().contains("UPSERT") -> {
                    val title = parts[0].take(60)
                    val keywords = parts[1].take(120)
                    val content = parts[2].take(240)
                    if (title.isNotEmpty() && content.isNotEmpty()) {
                        results.add(ParsedLoreUpsert(title, keywords, content))
                    }
                }
            }
        }
        return results.take(6)
    }
}
