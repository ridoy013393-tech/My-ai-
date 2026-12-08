package com.example

import com.example.core.gguf.ChatTemplateFormatter
import com.example.core.gguf.GgufHeaderParser
import com.example.core.gguf.ModelCompatibilityChecker
import com.example.core.gguf.PromptTurn
import com.example.core.model.ChatMessageRole
import com.example.core.model.ChatTemplateFamily
import com.example.core.model.DeviceMemorySnapshot
import com.example.core.model.MemoryPressureLevel
import com.example.core.model.ModelCompatibilityStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class GgufEngineUnitTest {

    private val lowRamDevice3Gb = DeviceMemorySnapshot(
        totalRamMb = 2950L,
        availableRamMb = 1350L,
        lowMemoryThresholdMb = 280L,
        isLowMemoryFlag = false,
        isLowRamDevice = true,
        recommendedContextSize = 512,
        recommendedThreads = 4,
        recommendedBatchSize = 128,
        pressureLevel = MemoryPressureLevel.NORMAL,
    )

    @Test
    fun `parses valid GGUF v3 binary header and detects Qwen2 ChatML metadata`() {
        val ggufBytes = buildTestGgufBytes(
            version = 3,
            tensorCount = 290L,
            entries = listOf(
                "general.architecture" to GgufEntry.Str("qwen2"),
                "general.name" to GgufEntry.Str("Qwen2.5-0.5B-Instruct"),
                "general.file_type" to GgufEntry.UInt32(15), // Q4_K_M
                "tokenizer.ggml.tokens" to GgufEntry.StrArray(listOf("<s>", "hello", "world")),
                "qwen2.context_length" to GgufEntry.UInt32(32768),
                "qwen2.block_count" to GgufEntry.UInt32(24),
                "tokenizer.chat_template" to GgufEntry.Str("{% for m in messages %}<|im_start|>{{m.role}}{% endfor %}"),
            ),
        )

        val result = GgufHeaderParser.parse(ByteArrayInputStream(ggufBytes), "qwen2.5-0.5b-q4_k_m.gguf")
        assertTrue(result.isSuccess)
        val meta = result.getOrThrow()
        assertEquals(3, meta.formatVersion)
        assertEquals(290L, meta.tensorCount)
        assertEquals("qwen2", meta.architecture)
        assertEquals("Qwen2.5-0.5B-Instruct", meta.modelName)
        assertEquals("Q4_K_M", meta.quantizationLabel)
        assertEquals(32768, meta.contextLength)
        assertEquals(24, meta.blockCount)
        assertEquals(ChatTemplateFamily.CHATML, meta.detectedTemplateFamily)

        val compat = ModelCompatibilityChecker.evaluate(
            metadata = meta,
            fileSizeBytes = 420L * 1024L * 1024L,
            memory = lowRamDevice3Gb,
        )
        assertEquals(ModelCompatibilityStatus.COMPATIBLE, compat.status)
        assertTrue(compat.status.isLoadable)
        assertEquals(1024, compat.recommendedContextSize)
    }

    @Test
    fun `rejects non-GGUF corrupt files safely`() {
        val badBytes = "NOT_A_GGUF_MODEL_FILE".toByteArray()
        val result = GgufHeaderParser.parse(ByteArrayInputStream(badBytes), "broken.gguf")
        assertTrue(result.isFailure)
    }

    @Test
    fun `blocks unsupported architecture and oversized model on 3GB RAM device`() {
        val clipBytes = buildTestGgufBytes(
            version = 3,
            tensorCount = 120L,
            entries = listOf(
                "general.architecture" to GgufEntry.Str("clip"),
                "general.name" to GgufEntry.Str("mmproj-clip"),
            ),
        )
        val clipMeta = GgufHeaderParser.parse(ByteArrayInputStream(clipBytes), "mmproj.gguf").getOrThrow()
        val clipReport = ModelCompatibilityChecker.evaluate(
            metadata = clipMeta,
            fileSizeBytes = 300L * 1024L * 1024L,
            memory = lowRamDevice3Gb,
        )
        assertEquals(ModelCompatibilityStatus.INCOMPATIBLE_UNSUPPORTED_ARCH, clipReport.status)
        assertFalse(clipReport.status.isLoadable)

        val hugeLlamaBytes = buildTestGgufBytes(
            version = 3,
            tensorCount = 320L,
            entries = listOf(
                "general.architecture" to GgufEntry.Str("llama"),
                "general.name" to GgufEntry.Str("Llama-3-8B-Q4_K_M"),
                "general.file_type" to GgufEntry.UInt32(15),
                "llama.context_length" to GgufEntry.UInt32(8192),
                "llama.block_count" to GgufEntry.UInt32(32),
            ),
        )
        val hugeMeta = GgufHeaderParser.parse(ByteArrayInputStream(hugeLlamaBytes), "llama8b.gguf").getOrThrow()
        val hugeReport = ModelCompatibilityChecker.evaluate(
            metadata = hugeMeta,
            fileSizeBytes = 4700L * 1024L * 1024L,
            memory = lowRamDevice3Gb,
        )
        assertEquals(ModelCompatibilityStatus.INCOMPATIBLE_TOO_LARGE, hugeReport.status)
        assertFalse(hugeReport.status.isLoadable)
    }

    @Test
    fun `formats multi-turn prompts across ChatML and Llama3 and strips stop tokens`() {
        val turns = listOf(
            PromptTurn(ChatMessageRole.USER, "হ্যালো!"),
            PromptTurn(ChatMessageRole.ASSISTANT, "নমস্কার!"),
            PromptTurn(ChatMessageRole.USER, "Explain GGUF."),
        )

        val chatMl = ChatTemplateFormatter.formatPrompt(
            family = ChatTemplateFamily.CHATML,
            systemPrompt = "Be concise.",
            turns = turns,
        )
        assertTrue(chatMl.contains("<|im_start|>system\nBe concise.<|im_end|>"))
        assertTrue(chatMl.contains("<|im_start|>user\nহ্যালো!<|im_end|>"))
        assertTrue(chatMl.endsWith("<|im_start|>assistant\n"))

        val llama3 = ChatTemplateFormatter.formatPrompt(
            family = ChatTemplateFamily.LLAMA3,
            systemPrompt = "Be concise.",
            turns = turns,
        )
        assertTrue(llama3.startsWith("<|begin_of_text|>"))
        assertTrue(llama3.contains("<|start_header_id|>user<|end_header_id|>"))
        assertTrue(llama3.endsWith("<|start_header_id|>assistant<|end_header_id|>\n\n"))

        val zephyrDetected = ChatTemplateFormatter.detectTemplateFamily(
            rawChatTemplate = "{% for message in messages %}<|{{ message['role'] }}|>\n{{ message['content'] }}</s>\n{% endfor %}",
            architecture = "llama",
            modelName = "Tinyllama 1.1b",
        )
        assertEquals(ChatTemplateFamily.ZEPHYR, zephyrDetected)

        val zephyrByName = ChatTemplateFormatter.detectTemplateFamily(
            rawChatTemplate = null,
            architecture = "llama",
            modelName = "TinyLlama-1.1B-Chat-v1.0-Q4_K_M",
        )
        assertEquals(ChatTemplateFamily.ZEPHYR, zephyrByName)

        val zephyr = ChatTemplateFormatter.formatPrompt(
            family = ChatTemplateFamily.ZEPHYR,
            systemPrompt = "Be concise.",
            turns = turns,
        )
        assertTrue(zephyr.startsWith("<|system|>\nBe concise.</s>\n"))
        assertTrue(zephyr.contains("<|user|>\nহ্যালো!</s>\n"))
        assertTrue(zephyr.endsWith("<|assistant|>\n"))

        val stripped = ChatTemplateFormatter.stripTrailingStopMarkers("Hello world!<|im_end|> extra")
        assertEquals("Hello world!", stripped)
        assertEquals("Hi there!", ChatTemplateFormatter.stripTrailingStopMarkers("Hi there!</s><|user|>"))
    }

    private sealed interface GgufEntry {
        data class Str(val value: String) : GgufEntry
        data class UInt32(val value: Int) : GgufEntry
        data class StrArray(val values: List<String>) : GgufEntry
    }

    private fun buildTestGgufBytes(
        version: Int,
        tensorCount: Long,
        entries: List<Pair<String, GgufEntry>>,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        fun writeInt32(v: Int) {
            out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array())
        }
        fun writeInt64(v: Long) {
            out.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(v).array())
        }
        fun writeStr(s: String) {
            val bytes = s.toByteArray(Charsets.UTF_8)
            writeInt64(bytes.size.toLong())
            out.write(bytes)
        }

        // Magic "GGUF"
        out.write(byteArrayOf('G'.code.toByte(), 'G'.code.toByte(), 'U'.code.toByte(), 'F'.code.toByte()))
        writeInt32(version)
        writeInt64(tensorCount)
        writeInt64(entries.size.toLong())

        for ((key, entry) in entries) {
            writeStr(key)
            when (entry) {
                is GgufEntry.Str -> {
                    writeInt32(8) // STRING
                    writeStr(entry.value)
                }
                is GgufEntry.UInt32 -> {
                    writeInt32(4) // UINT32
                    writeInt32(entry.value)
                }
                is GgufEntry.StrArray -> {
                    writeInt32(9) // ARRAY
                    writeInt32(8) // element type STRING
                    writeInt64(entry.values.size.toLong())
                    entry.values.forEach { writeStr(it) }
                }
            }
        }
        return out.toByteArray()
    }
}
