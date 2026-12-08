package com.example.llm

import com.example.data.model.ArchitectureFamily
import com.example.data.model.FallbackCategory
import com.example.data.model.FallbackNoticeEvent
import com.example.data.model.MessageRole
import com.example.data.model.PromptTemplatePreset

data class FormattedPromptResult(
    val prompt: String,
    val resolvedPreset: PromptTemplatePreset,
    val customStops: List<String>,
    val fallbackNotice: FallbackNoticeEvent? = null,
)

object PromptTemplateFormatter {

    fun format(
        preset: PromptTemplatePreset,
        archFamily: ArchitectureFamily,
        hasExplicitGgufTemplate: Boolean,
        templatedFromGguf: String?,
        history: List<ChatTurn>,
        userPrompt: String,
        systemInstruction: String,
        modelDisplayName: String,
        supportsThinkingTemplate: Boolean,
        enableThinking: Boolean,
    ): FormattedPromptResult {
        var fallbackNotice: FallbackNoticeEvent? = null

        val effectivePreset = when (preset) {
            PromptTemplatePreset.AUTO -> {
                val isRwkv = archFamily == ArchitectureFamily.RWKV ||
                    modelDisplayName.contains("rwkv", ignoreCase = true)
                when {
                    hasExplicitGgufTemplate && !templatedFromGguf.isNullOrBlank() ->
                        PromptTemplatePreset.GGUF_EMBEDDED
                    isRwkv -> {
                        fallbackNotice = FallbackNoticeEvent(
                            category = FallbackCategory.TEMPLATE,
                            title = "Template: RWKV World",
                            detail = "GGUF has no explicit Jinja template; formatted with RWKV World User/Assistant anchors.",
                        )
                        PromptTemplatePreset.RWKV_WORLD
                    }
                    !templatedFromGguf.isNullOrBlank() ->
                        PromptTemplatePreset.GGUF_EMBEDDED
                    else -> {
                        fallbackNotice = FallbackNoticeEvent(
                            category = FallbackCategory.TEMPLATE,
                            title = "Template: ChatML Fallback",
                            detail = "GGUF lacks an embedded chat_template; fell back to ChatML formatting.",
                        )
                        PromptTemplatePreset.CHATML
                    }
                }
            }
            PromptTemplatePreset.GGUF_EMBEDDED -> {
                if (!templatedFromGguf.isNullOrBlank()) {
                    PromptTemplatePreset.GGUF_EMBEDDED
                } else if (archFamily == ArchitectureFamily.RWKV) {
                    fallbackNotice = FallbackNoticeEvent(
                        category = FallbackCategory.TEMPLATE,
                        title = "Template: RWKV World",
                        detail = "Embedded GGUF template unavailable; fell back to RWKV World formatting.",
                    )
                    PromptTemplatePreset.RWKV_WORLD
                } else {
                    fallbackNotice = FallbackNoticeEvent(
                        category = FallbackCategory.TEMPLATE,
                        title = "Template: ChatML Fallback",
                        detail = "Embedded GGUF template unavailable; fell back to ChatML formatting.",
                    )
                    PromptTemplatePreset.CHATML
                }
            }
            else -> preset
        }

        val (rawPrompt, stops) = when (effectivePreset) {
            PromptTemplatePreset.GGUF_EMBEDDED -> {
                templatedFromGguf.orEmpty() to emptyList()
            }
            PromptTemplatePreset.RWKV_WORLD -> {
                formatRwkvWorld(history, userPrompt, systemInstruction) to
                    listOf("\n\nUser:", "\nUser:", "User:", "\n\nSystem:", "<|endoftext|>")
            }
            PromptTemplatePreset.CHATML -> {
                formatChatMl(history, userPrompt, systemInstruction) to
                    listOf("<|im_end|>", "<|endoftext|>", "<|im_start|>user")
            }
            PromptTemplatePreset.LLAMA3 -> {
                formatLlama3(history, userPrompt, systemInstruction) to
                    listOf("<|eot_id|>", "<|end_of_text|>", "<|start_header_id|>user")
            }
            PromptTemplatePreset.RAW -> {
                formatRaw(history, userPrompt, systemInstruction) to
                    listOf("\nUser:", "\n\nUser:")
            }
            PromptTemplatePreset.AUTO -> {
                templatedFromGguf.orEmpty() to emptyList()
            }
        }

        val finalPrompt = NonThinkingPromptEnforcer.enforceNoThinkingPrefill(
            prompt = rawPrompt,
            modelDisplayName = modelDisplayName,
            supportsThinkingTemplate = supportsThinkingTemplate,
            enableThinking = enableThinking,
            isRwkvWorld = effectivePreset == PromptTemplatePreset.RWKV_WORLD,
        )

        return FormattedPromptResult(
            prompt = finalPrompt,
            resolvedPreset = effectivePreset,
            customStops = stops,
            fallbackNotice = fallbackNotice,
        )
    }

    private fun formatRwkvWorld(
        history: List<ChatTurn>,
        userPrompt: String,
        systemInstruction: String,
    ): String = buildString {
        if (systemInstruction.isNotBlank()) {
            append("System: ").append(systemInstruction.trim()).append("\n\n")
        }
        history.forEach { turn ->
            val label = when (turn.role) {
                MessageRole.USER -> "User"
                MessageRole.ASSISTANT -> "Assistant"
                MessageRole.SYSTEM -> "System"
            }
            append(label).append(": ").append(turn.content.trim()).append("\n\n")
        }
        append("User: ").append(userPrompt.trim()).append("\n\n")
        append("Assistant:")
    }

    private fun formatChatMl(
        history: List<ChatTurn>,
        userPrompt: String,
        systemInstruction: String,
    ): String = buildString {
        if (systemInstruction.isNotBlank()) {
            append("<|im_start|>system\n").append(systemInstruction).append("<|im_end|>\n")
        }
        history.forEach { turn ->
            val role = when (turn.role) {
                MessageRole.USER -> "user"
                MessageRole.ASSISTANT -> "assistant"
                MessageRole.SYSTEM -> "system"
            }
            append("<|im_start|>").append(role).append("\n")
                .append(turn.content).append("<|im_end|>\n")
        }
        append("<|im_start|>user\n").append(userPrompt).append("<|im_end|>\n")
        append("<|im_start|>assistant\n")
    }

    private fun formatLlama3(
        history: List<ChatTurn>,
        userPrompt: String,
        systemInstruction: String,
    ): String = buildString {
        append("<|begin_of_text|>")
        if (systemInstruction.isNotBlank()) {
            append("<|start_header_id|>system<|end_header_id|>\n\n")
                .append(systemInstruction).append("<|eot_id|>")
        }
        history.forEach { turn ->
            val role = when (turn.role) {
                MessageRole.USER -> "user"
                MessageRole.ASSISTANT -> "assistant"
                MessageRole.SYSTEM -> "system"
            }
            append("<|start_header_id|>").append(role).append("<|end_header_id|>\n\n")
                .append(turn.content).append("<|eot_id|>")
        }
        append("<|start_header_id|>user<|end_header_id|>\n\n")
            .append(userPrompt).append("<|eot_id|>")
        append("<|start_header_id|>assistant<|end_header_id|>\n\n")
    }

    private fun formatRaw(
        history: List<ChatTurn>,
        userPrompt: String,
        systemInstruction: String,
    ): String = buildString {
        if (systemInstruction.isNotBlank()) {
            append(systemInstruction.trim()).append("\n\n")
        }
        history.forEach { turn ->
            val prefix = when (turn.role) {
                MessageRole.USER -> "User: "
                MessageRole.ASSISTANT -> "Assistant: "
                MessageRole.SYSTEM -> "System: "
            }
            append(prefix).append(turn.content.trim()).append("\n")
        }
        append("User: ").append(userPrompt.trim()).append("\nAssistant:")
    }
}
