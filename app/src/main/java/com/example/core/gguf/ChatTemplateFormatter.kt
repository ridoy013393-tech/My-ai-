package com.example.core.gguf

import com.example.core.model.ChatMessageRole
import com.example.core.model.ChatTemplateFamily

data class PromptTurn(
    val role: ChatMessageRole,
    val content: String,
)

/**
 * Automatically detects chat template families from GGUF tokenizer metadata or architecture
 * and formats multi-turn prompts safely for llama.cpp inference.
 */
object ChatTemplateFormatter {

    fun detectTemplateFamily(
        rawChatTemplate: String?,
        architecture: String,
        modelName: String,
    ): ChatTemplateFamily {
        val tmpl = rawChatTemplate.orEmpty()
        if (tmpl.isNotBlank()) {
            return when {
                "<|im_start|>" in tmpl -> ChatTemplateFamily.CHATML
                "<|start_header_id|>" in tmpl || "<|begin_of_text|>" in tmpl -> ChatTemplateFamily.LLAMA3
                "<|user|>" in tmpl && "<|end|>" in tmpl -> ChatTemplateFamily.PHI3
                "<|user|>" in tmpl && "</s>" in tmpl -> ChatTemplateFamily.ZEPHYR
                "<start_of_turn>" in tmpl -> ChatTemplateFamily.GEMMA
                "[INST]" in tmpl -> ChatTemplateFamily.MISTRAL_INSTRUCT
                else -> detectByArch(architecture, modelName)
            }
        }
        return detectByArch(architecture, modelName)
    }

    private fun detectByArch(architecture: String, modelName: String): ChatTemplateFamily {
        val arch = architecture.lowercase()
        val name = modelName.lowercase()
        return when {
            arch.startsWith("qwen") || "smollm" in name || "qwen" in name -> ChatTemplateFamily.CHATML
            "tinyllama" in name || "zephyr" in name || arch == "tinyllama" -> ChatTemplateFamily.ZEPHYR
            arch.startsWith("gemma") || "gemma" in name -> ChatTemplateFamily.GEMMA
            arch.startsWith("phi") || "phi-3" in name || "phi3" in name -> ChatTemplateFamily.PHI3
            arch.startsWith("mistral") || arch.startsWith("mixtral") -> ChatTemplateFamily.MISTRAL_INSTRUCT
            "llama-3" in name || "llama3" in name -> ChatTemplateFamily.LLAMA3
            arch == "llama" -> ChatTemplateFamily.CHATML
            else -> ChatTemplateFamily.ALPACA
        }
    }

    fun toNativePairs(
        systemPrompt: String,
        turns: List<PromptTurn>,
    ): List<Pair<String, String>> {
        val pairs = mutableListOf<Pair<String, String>>()
        if (systemPrompt.isNotBlank()) {
            pairs.add("system" to systemPrompt.trim())
        }
        turns.filter { it.role != ChatMessageRole.SYSTEM_NOTICE && it.content.isNotBlank() }
            .forEach { turn ->
                val role = if (turn.role == ChatMessageRole.USER) "user" else "assistant"
                pairs.add(role to turn.content)
            }
        return pairs
    }

    fun formatPrompt(
        family: ChatTemplateFamily,
        systemPrompt: String,
        turns: List<PromptTurn>,
    ): String {
        val cleanTurns = turns.filter { it.role != ChatMessageRole.SYSTEM_NOTICE && it.content.isNotBlank() }
        return when (family) {
            ChatTemplateFamily.CHATML -> buildString {
                if (systemPrompt.isNotBlank()) {
                    append("<|im_start|>system\n").append(systemPrompt.trim()).append("<|im_end|>\n")
                }
                cleanTurns.forEach { turn ->
                    val role = if (turn.role == ChatMessageRole.USER) "user" else "assistant"
                    append("<|im_start|>").append(role).append('\n').append(turn.content).append("<|im_end|>\n")
                }
                append("<|im_start|>assistant\n")
            }

            ChatTemplateFamily.LLAMA3 -> buildString {
                append("<|begin_of_text|>")
                if (systemPrompt.isNotBlank()) {
                    append("<|start_header_id|>system<|end_header_id|>\n\n")
                    append(systemPrompt.trim()).append("<|eot_id|>")
                }
                cleanTurns.forEach { turn ->
                    val role = if (turn.role == ChatMessageRole.USER) "user" else "assistant"
                    append("<|start_header_id|>").append(role).append("<|end_header_id|>\n\n")
                    append(turn.content).append("<|eot_id|>")
                }
                append("<|start_header_id|>assistant<|end_header_id|>\n\n")
            }

            ChatTemplateFamily.ZEPHYR -> buildString {
                if (systemPrompt.isNotBlank()) {
                    append("<|system|>\n").append(systemPrompt.trim()).append("</s>\n")
                }
                cleanTurns.forEach { turn ->
                    val tag = if (turn.role == ChatMessageRole.USER) "<|user|>" else "<|assistant|>"
                    append(tag).append('\n').append(turn.content).append("</s>\n")
                }
                append("<|assistant|>\n")
            }

            ChatTemplateFamily.GEMMA -> buildString {
                var firstUserPrepended = false
                cleanTurns.forEach { turn ->
                    if (turn.role == ChatMessageRole.USER) {
                        append("<start_of_turn>user\n")
                        if (!firstUserPrepended && systemPrompt.isNotBlank()) {
                            append(systemPrompt.trim()).append("\n\n")
                            firstUserPrepended = true
                        }
                        append(turn.content).append("<end_of_turn>\n")
                    } else {
                        append("<start_of_turn>model\n").append(turn.content).append("<end_of_turn>\n")
                    }
                }
                append("<start_of_turn>model\n")
            }

            ChatTemplateFamily.PHI3 -> buildString {
                if (systemPrompt.isNotBlank()) {
                    append("<|system|>\n").append(systemPrompt.trim()).append("<|end|>\n")
                }
                cleanTurns.forEach { turn ->
                    val tag = if (turn.role == ChatMessageRole.USER) "<|user|>" else "<|assistant|>"
                    append(tag).append('\n').append(turn.content).append("<|end|>\n")
                }
                append("<|assistant|>\n")
            }

            ChatTemplateFamily.MISTRAL_INSTRUCT -> buildString {
                var sysIncluded = false
                cleanTurns.forEach { turn ->
                    if (turn.role == ChatMessageRole.USER) {
                        append("<s>[INST] ")
                        if (!sysIncluded && systemPrompt.isNotBlank()) {
                            append(systemPrompt.trim()).append("\n\n")
                            sysIncluded = true
                        }
                        append(turn.content).append(" [/INST]")
                    } else {
                        append(" ").append(turn.content).append("</s>")
                    }
                }
            }

            ChatTemplateFamily.ALPACA, ChatTemplateFamily.GENERIC -> buildString {
                if (systemPrompt.isNotBlank()) {
                    append("### System:\n").append(systemPrompt.trim()).append("\n\n")
                }
                cleanTurns.forEach { turn ->
                    val label = if (turn.role == ChatMessageRole.USER) "### User:" else "### Assistant:"
                    append(label).append('\n').append(turn.content).append("\n\n")
                }
                append("### Assistant:\n")
            }
        }
    }

    fun stripTrailingStopMarkers(text: String): String {
        val stopMarkers = listOf(
            "<|im_end|>",
            "<|eot_id|>",
            "<end_of_turn>",
            "<|end|>",
            "</s>",
            "<|endoftext|>",
            "<|user|>",
            "<|system|>",
            "<|assistant|>",
        )
        var cleaned = text
        for (marker in stopMarkers) {
            val idx = cleaned.indexOf(marker)
            if (idx >= 0) {
                cleaned = cleaned.substring(0, idx)
            }
        }
        return cleaned.trimEnd()
    }
}
