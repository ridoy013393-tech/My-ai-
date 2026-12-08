package com.example.core.model

enum class AppLanguage(val code: String, val displayLabel: String) {
    ENGLISH("en", "EN"),
    BENGALI("bn", "বাংলা"),
}

enum class InferenceMode {
    LOCAL,
    CLOUD,
}

enum class ChatTemplateFamily(val label: String) {
    CHATML("ChatML"),
    LLAMA3("Llama-3"),
    ZEPHYR("Zephyr"),
    GEMMA("Gemma"),
    PHI3("Phi-3"),
    MISTRAL_INSTRUCT("Mistral"),
    ALPACA("Alpaca"),
    GENERIC("Generic"),
}

enum class ModelCompatibilityStatus {
    COMPATIBLE,
    WARNING_HIGH_RAM,
    INCOMPATIBLE_TOO_LARGE,
    INCOMPATIBLE_UNSUPPORTED_ARCH,
    INCOMPATIBLE_CORRUPT,
    ;

    val isLoadable: Boolean
        get() = this == COMPATIBLE || this == WARNING_HIGH_RAM
}

data class GgufMetadata(
    val formatVersion: Int,
    val tensorCount: Long,
    val kvCount: Long,
    val architecture: String,
    val modelName: String,
    val quantizationLabel: String,
    val fileTypeCode: Int?,
    val contextLength: Int?,
    val embeddingLength: Int?,
    val blockCount: Int?,
    val chatTemplate: String?,
    val detectedTemplateFamily: ChatTemplateFamily,
)

data class CompatibilityReport(
    val status: ModelCompatibilityStatus,
    val estimatedRamMb: Long,
    val recommendedContextSize: Int,
    val reasonCode: CompatibilityReason,
    val detailMessage: String,
)

enum class CompatibilityReason {
    OK,
    HIGH_RAM_FOR_DEVICE,
    EXCEEDS_DEVICE_RAM,
    UNSUPPORTED_ARCHITECTURE,
    INVALID_GGUF_HEADER,
}

enum class MemoryPressureLevel {
    NORMAL,
    MODERATE,
    CRITICAL,
}

data class DeviceMemorySnapshot(
    val totalRamMb: Long,
    val availableRamMb: Long,
    val lowMemoryThresholdMb: Long,
    val isLowMemoryFlag: Boolean,
    val isLowRamDevice: Boolean,
    val recommendedContextSize: Int,
    val recommendedThreads: Int,
    val recommendedBatchSize: Int,
    val pressureLevel: MemoryPressureLevel,
) {
    val usedRamMb: Long
        get() = (totalRamMb - availableRamMb).coerceAtLeast(0L)

    val usedFraction: Float
        get() = if (totalRamMb > 0L) (usedRamMb.toFloat() / totalRamMb.toFloat()).coerceIn(0f, 1f) else 0f
}

data class InferenceConfig(
    val contextSizeOverride: Int = 0, // 0 = Auto (memory-aware)
    val temperature: Float = 0.65f,
    val maxTokens: Int = 512,
    val topP: Float = 0.9f,
    val topK: Int = 40,
    val repeatPenalty: Float = 1.12f,
    val systemPrompt: String = "You are My AI, a helpful, concise, and accurate assistant supporting English and Bengali.",
)

data class ImportedModelInfo(
    val id: String,
    val displayName: String,
    val filePath: String,
    val fileSizeBytes: Long,
    val architecture: String,
    val quantization: String,
    val contextLengthLimit: Int,
    val blockCount: Int,
    val chatTemplateFamily: ChatTemplateFamily,
    val rawChatTemplate: String?,
    val compatibilityStatus: ModelCompatibilityStatus,
    val compatibilityNote: String,
    val importedAt: Long,
    val lastUsedAt: Long,
) {
    val fileSizeMb: Long
        get() = (fileSizeBytes / (1024L * 1024L)).coerceAtLeast(1L)
}

sealed interface ModelRuntimeState {
    data object Unloaded : ModelRuntimeState
    data class Validating(val modelName: String) : ModelRuntimeState
    data class Loading(
        val modelName: String,
        val progressPercent: Int,
        val stage: String,
    ) : ModelRuntimeState

    data class Ready(
        val model: ImportedModelInfo,
        val activeContextSize: Int,
        val activeThreads: Int,
        val activeTemplate: String,
    ) : ModelRuntimeState

    data class Generating(
        val model: ImportedModelInfo,
        val tokensPerSecond: Float,
    ) : ModelRuntimeState

    data class Error(
        val message: String,
        val isOutOfMemory: Boolean = false,
        val modelId: String? = null,
    ) : ModelRuntimeState
}

sealed interface ImportProgressState {
    data object Idle : ImportProgressState
    data class Inspecting(val fileName: String) : ImportProgressState
    data class Copying(val fileName: String, val progressPercent: Int) : ImportProgressState
    data class Completed(val model: ImportedModelInfo) : ImportProgressState
    data class Failed(val message: String) : ImportProgressState
}

enum class ChatMessageRole {
    USER,
    ASSISTANT,
    SYSTEM_NOTICE,
}
