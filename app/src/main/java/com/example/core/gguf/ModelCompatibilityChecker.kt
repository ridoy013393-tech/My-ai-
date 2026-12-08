package com.example.core.gguf

import com.example.core.model.CompatibilityReason
import com.example.core.model.CompatibilityReport
import com.example.core.model.DeviceMemorySnapshot
import com.example.core.model.GgufMetadata
import com.example.core.model.ModelCompatibilityStatus

/**
 * Evaluates GGUF compatibility strictly before allowing model registration or loading.
 * Never reports a model as compatible unless header, architecture, and RAM constraints pass.
 */
object ModelCompatibilityChecker {

    private val SUPPORTED_LLM_ARCHITECTURES = setOf(
        "llama",
        "qwen2",
        "qwen2moe",
        "qwen3",
        "gemma",
        "gemma2",
        "gemma3",
        "phi2",
        "phi3",
        "phimoe",
        "mistral",
        "mixtral",
        "smollm",
        "smollm2",
        "starcoder2",
        "olmo",
        "olmo2",
        "command-r",
        "internlm2",
        "deepseek",
        "deepseek2",
        "baichuan",
        "falcon",
        "mpt",
        "gpt2",
        "gptneox",
        "bloom",
        "orion",
        "chatglm",
        "granite",
        "granitemoe",
        "exaone",
        "nemotron",
        "tinyllama",
    )

    private val EXPLICITLY_UNSUPPORTED_ARCHITECTURES = setOf(
        "clip",
        "whisper",
        "diffusion",
        "stable-diffusion",
        "flux",
        "mamba",
        "rwkv6",
    )

    fun evaluate(
        metadata: GgufMetadata,
        fileSizeBytes: Long,
        memory: DeviceMemorySnapshot,
    ): CompatibilityReport {
        val arch = metadata.architecture.lowercase()
        if (arch == "unknown" || arch in EXPLICITLY_UNSUPPORTED_ARCHITECTURES || arch !in SUPPORTED_LLM_ARCHITECTURES) {
            return CompatibilityReport(
                status = ModelCompatibilityStatus.INCOMPATIBLE_UNSUPPORTED_ARCH,
                estimatedRamMb = 0L,
                recommendedContextSize = 512,
                reasonCode = CompatibilityReason.UNSUPPORTED_ARCHITECTURE,
                detailMessage = "Unsupported GGUF architecture '$arch'. Supported chat architectures include Llama, Qwen2/2.5, Gemma, Phi-3, Mistral, and SmolLM.",
            )
        }

        val fileSizeMb = (fileSizeBytes / (1024L * 1024L)).coerceAtLeast(1L)
        val modelMaxCtx = (metadata.contextLength ?: 2048).coerceAtLeast(256)
        val recommendedCtx = selectSafeContextSize(
            fileSizeMb = fileSizeMb,
            modelContextLimit = modelMaxCtx,
            memory = memory,
        )

        val kvCacheMb = estimateKvCacheMb(
            contextSize = recommendedCtx,
            blockCount = metadata.blockCount ?: 24,
        )
        // mmap keeps weights page-backed, but runtime scratch + compute buffers + mapped pages need headroom.
        val estimatedRamMb = (fileSizeMb * 1.15f).toLong() + kvCacheMb + 180L

        // Android 12 3GB RAM devices typically report ~2700–3072 MB total RAM and kill processes > ~1.9–2.1 GB RSS.
        val hardMaxModelMb = if (memory.isLowRamDevice) {
            (memory.totalRamMb * 0.68f).toLong().coerceAtMost(2150L)
        } else {
            (memory.totalRamMb * 0.72f).toLong()
        }

        val warnModelMb = if (memory.isLowRamDevice) {
            (memory.totalRamMb * 0.45f).toLong().coerceAtMost(1350L)
        } else {
            (memory.totalRamMb * 0.55f).toLong()
        }

        if (fileSizeMb > hardMaxModelMb || estimatedRamMb > (memory.totalRamMb * 0.85f).toLong()) {
            return CompatibilityReport(
                status = ModelCompatibilityStatus.INCOMPATIBLE_TOO_LARGE,
                estimatedRamMb = estimatedRamMb,
                recommendedContextSize = recommendedCtx,
                reasonCode = CompatibilityReason.EXCEEDS_DEVICE_RAM,
                detailMessage = "Model (${fileSizeMb} MB, est. ${estimatedRamMb} MB RAM) exceeds safe memory limit for this ${memory.totalRamMb} MB RAM device. Choose a smaller Q4_K_M or Q4_0 model (under $hardMaxModelMb MB).",
            )
        }

        if (fileSizeMb > warnModelMb || estimatedRamMb > memory.availableRamMb) {
            return CompatibilityReport(
                status = ModelCompatibilityStatus.WARNING_HIGH_RAM,
                estimatedRamMb = estimatedRamMb,
                recommendedContextSize = recommendedCtx,
                reasonCode = CompatibilityReason.HIGH_RAM_FOR_DEVICE,
                detailMessage = "Large model for ${memory.totalRamMb} MB RAM (${fileSizeMb} MB). Safe-mode context ($recommendedCtx tokens) and mmap paging will be enforced.",
            )
        }

        return CompatibilityReport(
            status = ModelCompatibilityStatus.COMPATIBLE,
            estimatedRamMb = estimatedRamMb,
            recommendedContextSize = recommendedCtx,
            reasonCode = CompatibilityReason.OK,
            detailMessage = "Verified ${metadata.architecture} (${metadata.quantizationLabel}) • Est. ${estimatedRamMb} MB RAM • Context $recommendedCtx",
        )
    }

    fun selectSafeContextSize(
        fileSizeMb: Long,
        modelContextLimit: Int,
        memory: DeviceMemorySnapshot,
    ): Int {
        val budgetCap = when {
            memory.isLowRamDevice && fileSizeMb >= 1200L -> 512
            memory.isLowRamDevice && fileSizeMb >= 700L -> 768
            memory.isLowRamDevice -> 1024
            memory.availableRamMb < 1400L -> 768
            memory.availableRamMb < 2200L -> 1024
            else -> 2048
        }
        return minOf(budgetCap, modelContextLimit).coerceAtLeast(256)
    }

    private fun estimateKvCacheMb(contextSize: Int, blockCount: Int): Long {
        // Approximate FP16/Q8 KV cache overhead per 1k tokens on small mobile LLMs
        return ((contextSize / 512.0) * (blockCount.coerceIn(8, 48) * 1.8)).toLong().coerceAtLeast(24L)
    }
}
