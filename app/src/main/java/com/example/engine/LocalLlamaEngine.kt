package com.example.engine

import android.util.Log
import com.example.core.gguf.ChatTemplateFormatter
import com.example.core.gguf.ModelCompatibilityChecker
import com.example.core.gguf.PromptTurn
import com.example.core.model.ChatTemplateFamily
import com.example.core.model.DeviceMemorySnapshot
import com.example.core.model.ImportedModelInfo
import com.example.core.model.InferenceConfig
import com.llamatik.library.platform.GenStream
import com.llamatik.library.platform.LlamaBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

sealed interface LocalLoadResult {
    data class Ready(
        val activeContextSize: Int,
        val activeThreads: Int,
        val activeTemplateLabel: String,
        val detectedTemplateFamily: ChatTemplateFamily,
    ) : LocalLoadResult

    data class Failure(
        val message: String,
        val isOutOfMemory: Boolean = false,
    ) : LocalLoadResult
}

sealed interface LocalStreamEvent {
    data class Token(val accumulatedText: String, val tokensPerSecond: Float) : LocalStreamEvent
    data class Completed(val finalText: String, val tokensPerSecond: Float) : LocalStreamEvent
    data class Error(val message: String, val isOutOfMemory: Boolean = false) : LocalStreamEvent
}

/**
 * Real on-device llama.cpp inference engine backed by Llamatik LlamaBridge (JNI + libllama.so).
 * Enforces single-model lifecycle, memory-aware params, automatic chat templates, streaming, and OOM recovery.
 */
class LocalLlamaEngine {

    private val engineMutex = Mutex()
    private val isGenerating = AtomicBoolean(false)

    @Volatile
    private var loadedModelId: String? = null

    @Volatile
    private var loadedContextSize: Int = 512

    @Volatile
    private var loadedThreads: Int = 2

    @Volatile
    private var loadedBatchSize: Int = 128

    @Volatile
    private var nativeChatTemplateAvailable: Boolean = false

    suspend fun loadModel(
        model: ImportedModelInfo,
        memory: DeviceMemorySnapshot,
        config: InferenceConfig,
        onStageProgress: (percent: Int, stage: String) -> Unit,
    ): LocalLoadResult = withContext(Dispatchers.IO) {
        engineMutex.withLock {
            val modelFile = File(model.filePath)
            if (!modelFile.exists() || !modelFile.canRead()) {
                return@withContext LocalLoadResult.Failure(
                    "Model file not found on device. Please re-import '${model.displayName}'."
                )
            }

            if (!model.compatibilityStatus.isLoadable) {
                return@withContext LocalLoadResult.Failure(model.compatibilityNote)
            }

            // Unload any previously active model first to reclaim RAM on 3GB devices
            onStageProgress(15, "Releasing previous native weights...")
            runCatching { LlamaBridge.shutdown() }
            loadedModelId = null
            nativeChatTemplateAvailable = false

            val safeCtx = if (config.contextSizeOverride > 0) {
                minOf(config.contextSizeOverride, model.contextLengthLimit).coerceAtLeast(256)
            } else {
                ModelCompatibilityChecker.selectSafeContextSize(
                    fileSizeMb = model.fileSizeMb,
                    modelContextLimit = model.contextLengthLimit,
                    memory = memory,
                )
            }

            val threads = memory.recommendedThreads
            val batchSize = memory.recommendedBatchSize
            val safeMaxTokens = minOf(config.maxTokens, (safeCtx - 64).coerceAtLeast(96))

            onStageProgress(35, "Configuring llama.cpp (ctx=$safeCtx, threads=$threads, mmap=true)...")

            try {
                LlamaBridge.updateGenerateParams(
                    temperature = config.temperature,
                    maxTokens = safeMaxTokens,
                    topP = config.topP,
                    topK = config.topK,
                    repeatPenalty = config.repeatPenalty,
                    contextLength = safeCtx,
                    numThreads = threads,
                    useMmap = true,
                    flashAttention = false,
                    batchSize = batchSize,
                    gpuLayers = 0,
                )

                onStageProgress(60, "Mapping GGUF tensors into llama.cpp...")
                val initialized = LlamaBridge.initGenerateModel(model.filePath)
                if (!initialized) {
                    runCatching { LlamaBridge.shutdown() }
                    return@withContext LocalLoadResult.Failure(
                        message = "llama.cpp failed to initialize '${model.displayName}'. Memory may be too tight for ctx=$safeCtx.",
                        isOutOfMemory = memory.isLowRamDevice || memory.availableRamMb < 1100L,
                    )
                }

                onStageProgress(85, "Inspecting native chat template...")
                val nativeTemplate = runCatching { LlamaBridge.getModelChatTemplate() }.getOrNull().orEmpty()
                nativeChatTemplateAvailable = nativeTemplate.isNotBlank()

                val refinedFamily = ChatTemplateFormatter.detectTemplateFamily(
                    rawChatTemplate = nativeTemplate.ifBlank { model.rawChatTemplate },
                    architecture = model.architecture,
                    modelName = model.displayName,
                )

                loadedModelId = model.id
                loadedContextSize = safeCtx
                loadedThreads = threads
                loadedBatchSize = batchSize

                onStageProgress(100, "Model ready")
                LocalLoadResult.Ready(
                    activeContextSize = safeCtx,
                    activeThreads = threads,
                    activeTemplateLabel = if (nativeChatTemplateAvailable) {
                        "${refinedFamily.label} (GGUF Native)"
                    } else {
                        "${refinedFamily.label} (Auto)"
                    },
                    detectedTemplateFamily = refinedFamily,
                )
            } catch (oom: OutOfMemoryError) {
                Log.e(TAG, "OOM while loading model ${model.displayName}", oom)
                runCatching { LlamaBridge.shutdown() }
                loadedModelId = null
                LocalLoadResult.Failure(
                    message = "Out of memory while loading '${model.displayName}'. Try 512 context or a smaller Q4_K_M model.",
                    isOutOfMemory = true,
                )
            } catch (t: Throwable) {
                Log.e(TAG, "Failed loading model ${model.displayName}", t)
                runCatching { LlamaBridge.shutdown() }
                loadedModelId = null
                LocalLoadResult.Failure(
                    message = t.localizedMessage ?: "Failed to initialize native llama.cpp model.",
                    isOutOfMemory = false,
                )
            }
        }
    }

    suspend fun updateSamplingConfig(
        model: ImportedModelInfo,
        memory: DeviceMemorySnapshot,
        config: InferenceConfig,
    ) = withContext(Dispatchers.IO) {
        engineMutex.withLock {
            if (loadedModelId != model.id) return@withLock
            val activeCtx = if (config.contextSizeOverride > 0) {
                minOf(config.contextSizeOverride, model.contextLengthLimit).coerceAtLeast(256)
            } else {
                loadedContextSize
            }
            val safeMaxTokens = minOf(config.maxTokens, (activeCtx - 64).coerceAtLeast(96))
            runCatching {
                LlamaBridge.updateGenerateParams(
                    temperature = config.temperature,
                    maxTokens = safeMaxTokens,
                    topP = config.topP,
                    topK = config.topK,
                    repeatPenalty = config.repeatPenalty,
                    contextLength = activeCtx,
                    numThreads = memory.recommendedThreads,
                    useMmap = true,
                    flashAttention = false,
                    batchSize = memory.recommendedBatchSize,
                    gpuLayers = 0,
                )
            }
        }
    }

    fun streamChatCompletion(
        model: ImportedModelInfo,
        turns: List<PromptTurn>,
        config: InferenceConfig,
    ): Flow<LocalStreamEvent> = callbackFlow {
        if (loadedModelId != model.id) {
            trySend(LocalStreamEvent.Error("Model is not currently loaded in native memory."))
            close()
            return@callbackFlow
        }

        val formattedPrompt = buildFormattedPrompt(model, turns, config.systemPrompt)
        isGenerating.set(true)
        val startedNs = System.nanoTime()
        val buffer = StringBuilder()
        var tokenCount = 0

        val streamJob = launch(Dispatchers.IO) {
            engineMutex.withLock {
                try {
                    // Estimate prompt tokens conservatively and cap maxTokens so n_tokens + gen stays safely within n_ctx - 16.
                    val approxPromptTokens = (formattedPrompt.length / 2.6f).toInt().coerceAtLeast(16)
                    val safeMaxTokens = minOf(
                        config.maxTokens,
                        (loadedContextSize - approxPromptTokens - 32).coerceIn(64, 512),
                    )
                    LlamaBridge.updateGenerateParams(
                        temperature = config.temperature,
                        maxTokens = safeMaxTokens,
                        topP = config.topP,
                        topK = config.topK,
                        repeatPenalty = config.repeatPenalty,
                        contextLength = loadedContextSize,
                        numThreads = loadedThreads,
                        useMmap = true,
                        flashAttention = false,
                        batchSize = loadedBatchSize,
                        gpuLayers = 0,
                    )
                    // Reset KV cache + session tokens so generateContinueStream executes its live per-token onDelta loop cleanly.
                    runCatching { LlamaBridge.sessionReset() }

                    LlamaBridge.generateContinueStream(
                        prompt = formattedPrompt,
                        callback = object : GenStream {
                            override fun onDelta(text: String) {
                                if (!isGenerating.get()) return
                                tokenCount++
                                buffer.append(text)
                                val elapsedSec = ((System.nanoTime() - startedNs) / 1_000_000_000f).coerceAtLeast(0.05f)
                                val tps = tokenCount / elapsedSec
                                val clean = ChatTemplateFormatter.stripTrailingStopMarkers(buffer.toString())
                                trySend(LocalStreamEvent.Token(clean, tps))
                            }

                            override fun onComplete() {
                                isGenerating.set(false)
                                val elapsedSec = ((System.nanoTime() - startedNs) / 1_000_000_000f).coerceAtLeast(0.05f)
                                val tps = if (tokenCount > 0) tokenCount / elapsedSec else 0f
                                val clean = ChatTemplateFormatter.stripTrailingStopMarkers(buffer.toString())
                                trySend(LocalStreamEvent.Completed(clean, tps))
                                close()
                            }

                            override fun onError(message: String) {
                                isGenerating.set(false)
                                val isOom = message.contains("memory", ignoreCase = true) ||
                                    message.contains("alloc", ignoreCase = true)
                                trySend(LocalStreamEvent.Error(message.ifBlank { "Native generation error." }, isOom))
                                close()
                            }
                        },
                    )
                } catch (oom: OutOfMemoryError) {
                    isGenerating.set(false)
                    runCatching { LlamaBridge.shutdown() }
                    loadedModelId = null
                    trySend(
                        LocalStreamEvent.Error(
                            "Out of memory during generation. Model unloaded safely.",
                            isOutOfMemory = true,
                        )
                    )
                    close()
                } catch (t: Throwable) {
                    isGenerating.set(false)
                    trySend(
                        LocalStreamEvent.Error(
                            t.localizedMessage ?: "Generation failed unexpectedly."
                        )
                    )
                    close()
                }
            }
        }

        awaitClose {
            if (isGenerating.getAndSet(false)) {
                runCatching { LlamaBridge.nativeCancelGenerate() }
            }
            streamJob.cancel()
        }
    }

    fun stopGeneration() {
        if (isGenerating.getAndSet(false)) {
            runCatching { LlamaBridge.nativeCancelGenerate() }
        }
    }

    suspend fun unloadModel() = withContext(Dispatchers.IO) {
        stopGeneration()
        engineMutex.withLock {
            runCatching { LlamaBridge.shutdown() }
            loadedModelId = null
            nativeChatTemplateAvailable = false
        }
    }

    private fun buildFormattedPrompt(
        model: ImportedModelInfo,
        turns: List<PromptTurn>,
        systemPrompt: String,
    ): String {
        val boundedTurns = fitTurnsToContextBudget(
            turns = turns,
            systemPrompt = systemPrompt,
            contextTokens = loadedContextSize,
        )
        if (nativeChatTemplateAvailable) {
            val nativeFormatted = runCatching {
                LlamaBridge.applyChatTemplate(
                    messages = ChatTemplateFormatter.toNativePairs(systemPrompt, boundedTurns),
                    addAssistantPrefix = true,
                )
            }.getOrNull()
            if (!nativeFormatted.isNullOrBlank()) {
                return nativeFormatted
            }
        }
        return ChatTemplateFormatter.formatPrompt(
            family = model.chatTemplateFamily,
            systemPrompt = systemPrompt,
            turns = boundedTurns,
        )
    }

    private fun fitTurnsToContextBudget(
        turns: List<PromptTurn>,
        systemPrompt: String,
        contextTokens: Int,
    ): List<PromptTurn> {
        if (turns.isEmpty()) return emptyList()
        // Reserve ~25% of context for output tokens; ~2.8 chars per token conservatively covers English + Bengali UTF-8.
        val maxPromptChars = ((contextTokens * 0.75f) * 2.8f).toInt().coerceAtLeast(400)
        val remainingAfterSystem = (maxPromptChars - systemPrompt.length).coerceAtLeast(250)

        val selected = mutableListOf<PromptTurn>()
        var usedChars = 0
        for (turn in turns.asReversed()) {
            val len = turn.content.length + 24
            if (selected.isNotEmpty() && usedChars + len > remainingAfterSystem) {
                break
            }
            selected.add(turn)
            usedChars += len
        }
        return selected.asReversed()
    }

    companion object {
        private const val TAG = "LocalLlamaEngine"
    }
}
