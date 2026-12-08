package com.example.core.gguf

import com.example.core.model.ChatTemplateFamily
import com.example.core.model.GgufMetadata
import java.io.BufferedInputStream
import java.io.EOFException
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pure-Kotlin little-endian GGUF v2/v3 header & metadata parser.
 * Parses model architecture, quantization type, context length, and tokenizer chat template
 * directly from a stream without loading weights into memory.
 */
object GgufHeaderParser {

    private const val GGUF_MAGIC = 0x46554747 // "GGUF" in little-endian ("G","G","U","F")
    private const val MAX_SUPPORTED_VERSION = 3
    private const val MIN_SUPPORTED_VERSION = 2
    private const val MAX_KV_TO_SCAN = 4096
    private const val MAX_STRING_BYTES = 256 * 1024

    private enum class GgufValueType(val code: Int) {
        UINT8(0),
        INT8(1),
        UINT16(2),
        INT16(3),
        UINT32(4),
        INT32(5),
        FLOAT32(6),
        BOOL(7),
        STRING(8),
        ARRAY(9),
        UINT64(10),
        INT64(11),
        FLOAT64(12),
        ;

        companion object {
            fun fromCode(code: Int): GgufValueType? = entries.firstOrNull { it.code == code }
        }
    }

    fun parse(file: File): Result<GgufMetadata> =
        file.inputStream().use { parse(it, file.name) }

    fun parse(inputStream: InputStream, fallbackFileName: String = "model.gguf"): Result<GgufMetadata> {
        return runCatching {
            val stream = if (inputStream is BufferedInputStream) {
                inputStream
            } else {
                BufferedInputStream(inputStream, 64 * 1024)
            }
            val reader = LittleEndianReader(stream)

            val magic = reader.readInt32()
            require(magic == GGUF_MAGIC) {
                "Invalid file format: missing GGUF magic header."
            }

            val version = reader.readInt32()
            require(version in MIN_SUPPORTED_VERSION..MAX_SUPPORTED_VERSION) {
                "Unsupported GGUF version: v$version (supported: v2–v3)."
            }

            val tensorCount = reader.readInt64()
            val kvCount = reader.readInt64()
            require(tensorCount > 0L) {
                "GGUF file contains zero tensors."
            }
            require(kvCount in 0L..1_000_000L) {
                "Corrupt GGUF metadata count: $kvCount"
            }

            var architecture = ""
            var modelName = ""
            var fileTypeCode: Int? = null
            var contextLength: Int? = null
            var embeddingLength: Int? = null
            var blockCount: Int? = null
            var chatTemplate: String? = null

            val keysToRead = kvCount.coerceAtMost(MAX_KV_TO_SCAN.toLong()).toInt()
            for (i in 0 until keysToRead) {
                val key = reader.readString()
                val typeCode = reader.readInt32()
                val valueType = GgufValueType.fromCode(typeCode)
                    ?: throw IllegalArgumentException("Unknown GGUF metadata type code: $typeCode")

                when (key) {
                    "general.architecture" -> {
                        if (valueType == GgufValueType.STRING) {
                            architecture = reader.readString().trim().lowercase()
                        } else {
                            skipValue(reader, valueType)
                        }
                    }
                    "general.name" -> {
                        if (valueType == GgufValueType.STRING) {
                            modelName = reader.readString().trim()
                        } else {
                            skipValue(reader, valueType)
                        }
                    }
                    "general.file_type" -> {
                        fileTypeCode = readAsInt(reader, valueType)
                    }
                    "tokenizer.chat_template" -> {
                        if (valueType == GgufValueType.STRING) {
                            chatTemplate = reader.readString()
                        } else {
                            skipValue(reader, valueType)
                        }
                    }
                    else -> {
                        when {
                            key.endsWith(".context_length") -> {
                                contextLength = readAsInt(reader, valueType)
                            }
                            key.endsWith(".embedding_length") -> {
                                embeddingLength = readAsInt(reader, valueType)
                            }
                            key.endsWith(".block_count") -> {
                                blockCount = readAsInt(reader, valueType)
                            }
                            else -> skipValue(reader, valueType)
                        }
                    }
                }
            }

            val resolvedArch = architecture.ifBlank { "unknown" }
            val resolvedName = modelName.ifBlank {
                fallbackFileName.removeSuffix(".gguf").removeSuffix(".GGUF")
            }
            val quant = mapQuantizationLabel(fileTypeCode, fallbackFileName)
            val templateFamily = ChatTemplateFormatter.detectTemplateFamily(
                rawChatTemplate = chatTemplate,
                architecture = resolvedArch,
                modelName = resolvedName,
            )

            GgufMetadata(
                formatVersion = version,
                tensorCount = tensorCount,
                kvCount = kvCount,
                architecture = resolvedArch,
                modelName = resolvedName,
                quantizationLabel = quant,
                fileTypeCode = fileTypeCode,
                contextLength = contextLength,
                embeddingLength = embeddingLength,
                blockCount = blockCount,
                chatTemplate = chatTemplate,
                detectedTemplateFamily = templateFamily,
            )
        }
    }

    private fun readAsInt(reader: LittleEndianReader, type: GgufValueType): Int? = when (type) {
        GgufValueType.UINT8, GgufValueType.INT8 -> reader.readByte().toInt()
        GgufValueType.UINT16, GgufValueType.INT16 -> reader.readInt16().toInt()
        GgufValueType.UINT32, GgufValueType.INT32 -> reader.readInt32()
        GgufValueType.UINT64, GgufValueType.INT64 -> reader.readInt64().toInt()
        else -> {
            skipValue(reader, type)
            null
        }
    }

    private fun skipValue(reader: LittleEndianReader, type: GgufValueType, depth: Int = 0) {
        require(depth <= 8) { "GGUF metadata nesting depth exceeded." }
        when (type) {
            GgufValueType.UINT8, GgufValueType.INT8, GgufValueType.BOOL -> reader.skipBytes(1)
            GgufValueType.UINT16, GgufValueType.INT16 -> reader.skipBytes(2)
            GgufValueType.UINT32, GgufValueType.INT32, GgufValueType.FLOAT32 -> reader.skipBytes(4)
            GgufValueType.UINT64, GgufValueType.INT64, GgufValueType.FLOAT64 -> reader.skipBytes(8)
            GgufValueType.STRING -> reader.skipString()
            GgufValueType.ARRAY -> {
                val elemTypeCode = reader.readInt32()
                val elemType = GgufValueType.fromCode(elemTypeCode)
                    ?: throw IllegalArgumentException("Unknown array element type: $elemTypeCode")
                val count = reader.readInt64()
                require(count in 0L..5_000_000L) { "Invalid GGUF array length: $count" }
                val fixedSize = fixedByteSize(elemType)
                if (fixedSize != null) {
                    reader.skipBytes(fixedSize * count)
                } else {
                    for (i in 0L until count) {
                        skipValue(reader, elemType, depth + 1)
                    }
                }
            }
        }
    }

    private fun fixedByteSize(type: GgufValueType): Long? = when (type) {
        GgufValueType.UINT8, GgufValueType.INT8, GgufValueType.BOOL -> 1L
        GgufValueType.UINT16, GgufValueType.INT16 -> 2L
        GgufValueType.UINT32, GgufValueType.INT32, GgufValueType.FLOAT32 -> 4L
        GgufValueType.UINT64, GgufValueType.INT64, GgufValueType.FLOAT64 -> 8L
        else -> null
    }

    fun mapQuantizationLabel(fileTypeCode: Int?, fileName: String): String {
        val fromCode = when (fileTypeCode) {
            0 -> "F32"
            1 -> "F16"
            2 -> "Q4_0"
            3 -> "Q4_1"
            7 -> "Q8_0"
            8 -> "Q5_0"
            9 -> "Q5_1"
            10 -> "Q2_K"
            11 -> "Q3_K_S"
            12 -> "Q3_K_M"
            13 -> "Q3_K_L"
            14 -> "Q4_K_S"
            15 -> "Q4_K_M"
            16 -> "Q5_K_S"
            17 -> "Q5_K_M"
            18 -> "Q6_K"
            19 -> "IQ2_XXS"
            20 -> "IQ2_XS"
            21 -> "Q2_K_S"
            22 -> "IQ3_XS"
            23 -> "IQ3_XXS"
            24 -> "IQ1_S"
            25 -> "IQ4_NL"
            26 -> "IQ3_S"
            27 -> "IQ3_M"
            28 -> "IQ2_S"
            29 -> "IQ2_M"
            30 -> "IQ4_XS"
            31 -> "IQ1_M"
            32 -> "BF16"
            36 -> "TQ1_0"
            37 -> "TQ2_0"
            else -> null
        }
        if (fromCode != null) return fromCode

        val upper = fileName.uppercase()
        val knownPatterns = listOf(
            "Q4_K_M", "Q4_K_S", "Q5_K_M", "Q5_K_S", "Q3_K_M", "Q3_K_S", "Q3_K_L",
            "Q2_K", "Q6_K", "Q8_0", "Q4_0", "Q4_1", "Q5_0", "Q5_1",
            "IQ4_XS", "IQ4_NL", "IQ3_XS", "IQ2_XS", "BF16", "F16", "F32",
        )
        return knownPatterns.firstOrNull { it in upper } ?: "GGUF"
    }

    private class LittleEndianReader(private val input: InputStream) {
        private val buf8 = ByteArray(8)

        fun readByte(): Byte {
            val b = input.read()
            if (b < 0) throw EOFException("Unexpected end of GGUF stream")
            return b.toByte()
        }

        fun readInt16(): Short {
            readFully(buf8, 2)
            return ByteBuffer.wrap(buf8, 0, 2).order(ByteOrder.LITTLE_ENDIAN).short
        }

        fun readInt32(): Int {
            readFully(buf8, 4)
            return ByteBuffer.wrap(buf8, 0, 4).order(ByteOrder.LITTLE_ENDIAN).int
        }

        fun readInt64(): Long {
            readFully(buf8, 8)
            return ByteBuffer.wrap(buf8, 0, 8).order(ByteOrder.LITTLE_ENDIAN).long
        }

        fun readString(): String {
            val len = readInt64()
            require(len in 0L..MAX_STRING_BYTES.toLong()) {
                "GGUF string length out of safe bounds: $len"
            }
            if (len == 0L) return ""
            val bytes = ByteArray(len.toInt())
            readFully(bytes, bytes.size)
            return String(bytes, Charsets.UTF_8)
        }

        fun skipString() {
            val len = readInt64()
            require(len in 0L..16_000_000L) {
                "GGUF string length out of safe bounds: $len"
            }
            skipBytes(len)
        }

        fun skipBytes(count: Long) {
            var remaining = count
            val discard = ByteArray(4096)
            while (remaining > 0L) {
                val toRead = minOf(remaining, discard.size.toLong()).toInt()
                val read = input.read(discard, 0, toRead)
                if (read < 0) throw EOFException("Unexpected end of GGUF stream while skipping $count bytes")
                remaining -= read.toLong()
            }
        }

        private fun readFully(target: ByteArray, length: Int) {
            var offset = 0
            while (offset < length) {
                val read = input.read(target, offset, length - offset)
                if (read < 0) throw EOFException("Unexpected end of GGUF stream")
                offset += read
            }
        }
    }
}
