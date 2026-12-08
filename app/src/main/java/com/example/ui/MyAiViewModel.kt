package com.example.ui

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.core.gguf.PromptTurn
import com.example.core.model.AppLanguage
import com.example.core.model.AppStrings
import com.example.core.model.BilingualStrings
import com.example.core.model.ChatMessageRole
import com.example.core.model.DeviceMemorySnapshot
import com.example.core.model.ImportProgressState
import com.example.core.model.ImportedModelInfo
import com.example.core.model.InferenceConfig
import com.example.core.model.InferenceMode
import com.example.core.model.MemoryPressureLevel
import com.example.core.model.ModelRuntimeState
import com.example.core.storage.ModelImportResult
import com.example.data.local.ChatMessageEntity
import com.example.data.local.ConversationEntity
import com.example.data.preferences.UserSettings
import com.example.data.repository.HybridAiRepository
import com.example.engine.CloudStreamEvent
import com.example.engine.LocalLoadResult
import com.example.engine.LocalStreamEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class MyAiUiState(
    val language: AppLanguage = AppLanguage.ENGLISH,
    val strings: AppStrings = BilingualStrings.English,
    val inferenceMode: InferenceMode = InferenceMode.LOCAL,
    val isCloudConfigured: Boolean = false,
    val models: List<ImportedModelInfo> = emptyList(),
    val activeModelId: String? = null,
    val runtimeState: ModelRuntimeState = ModelRuntimeState.Unloaded,
    val importState: ImportProgressState = ImportProgressState.Idle,
    val memorySnapshot: DeviceMemorySnapshot? = null,
    val conversations: List<ConversationEntity> = emptyList(),
    val activeConversationId: String? = null,
    val messages: List<ChatMessageEntity> = emptyList(),
    val streamingText: String = "",
    val streamingTps: Float = 0f,
    val isGenerating: Boolean = false,
    val inferenceConfig: InferenceConfig = InferenceConfig(),
    val diagnosticsLog: List<String> = emptyList(),
    val transientNotice: String? = null,
) {
    val activeModel: ImportedModelInfo?
        get() = models.firstOrNull { it.id == activeModelId }
}

@OptIn(ExperimentalCoroutinesApi::class)
class MyAiViewModel(
    private val repository: HybridAiRepository,
) : ViewModel() {

    private val runtimeState = MutableStateFlow<ModelRuntimeState>(ModelRuntimeState.Unloaded)
    private val importState = MutableStateFlow<ImportProgressState>(ImportProgressState.Idle)
    private val streamingText = MutableStateFlow("")
    private val streamingTps = MutableStateFlow(0f)
    private val isGenerating = MutableStateFlow(false)
    private val diagnosticsLog = MutableStateFlow<List<String>>(emptyList())
    private val transientNotice = MutableStateFlow<String?>(null)

    private var generationJob: Job? = null
    private var loadJob: Job? = null
    private var autoInitAttempted = false

    private val activeMessagesFlow = repository.settingsFlow
        .map { it.activeConversationId }
        .distinctUntilChanged()
        .flatMapLatest { convId ->
            if (convId == null) flowOf(emptyList()) else repository.observeMessages(convId)
        }

    private val coreDataFlow = combine(
        repository.settingsFlow,
        repository.modelsFlow,
        repository.conversationsFlow,
        activeMessagesFlow,
        repository.memorySnapshotFlow,
    ) { settings, models, conversations, messages, memory ->
        CoreBundle(settings, models, conversations, messages, memory)
    }

    private val runtimeBundleFlow = combine(
        runtimeState,
        importState,
        streamingText,
        streamingTps,
        isGenerating,
    ) { runtime, importProg, streamTxt, tps, generating ->
        RuntimeBundle(runtime, importProg, streamTxt, tps, generating)
    }

    val uiState: StateFlow<MyAiUiState> = combine(
        coreDataFlow,
        runtimeBundleFlow,
        diagnosticsLog,
        transientNotice,
    ) { core, runtime, logs, notice ->
        MyAiUiState(
            language = core.settings.language,
            strings = BilingualStrings.forLanguage(core.settings.language),
            inferenceMode = core.settings.inferenceMode,
            isCloudConfigured = repository.isCloudConfigured,
            models = core.models,
            activeModelId = core.settings.activeModelId,
            runtimeState = runtime.runtimeState,
            importState = runtime.importState,
            memorySnapshot = core.memory,
            conversations = core.conversations,
            activeConversationId = core.settings.activeConversationId,
            messages = core.messages,
            streamingText = runtime.streamingText,
            streamingTps = runtime.streamingTps,
            isGenerating = runtime.isGenerating,
            inferenceConfig = core.settings.inferenceConfig,
            diagnosticsLog = logs,
            transientNotice = notice,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = MyAiUiState(isCloudConfigured = repository.isCloudConfigured),
    )

    init {
        appendLog("MY AI runtime initialized (llama.cpp native engine ready).")
        observeCriticalMemory()
        attemptAutoInitializeLastModel()
    }

    private fun observeCriticalMemory() {
        viewModelScope.launch {
            repository.criticalMemoryEvents.collect { warning ->
                appendLog("MEMORY ALERT: $warning")
                stopGeneration()
                repository.unloadModel()
                runtimeState.value = ModelRuntimeState.Error(
                    message = warning,
                    isOutOfMemory = true,
                    modelId = uiState.value.activeModelId,
                )
                transientNotice.value = warning
            }
        }
    }

    private fun attemptAutoInitializeLastModel() {
        if (autoInitAttempted) return
        autoInitAttempted = true
        viewModelScope.launch {
            val settings = repository.settingsFlow.first()
            val models = repository.modelsFlow.first()
            val mem = repository.refreshMemory()
            appendLog(
                "Device RAM: ${mem.totalRamMb} MB total, ${mem.availableRamMb} MB free, lowRam=${mem.isLowRamDevice}, recCtx=${mem.recommendedContextSize}"
            )
            val targetId = settings.activeModelId ?: return@launch
            val model = models.firstOrNull { it.id == targetId } ?: return@launch
            if (settings.inferenceMode == InferenceMode.LOCAL &&
                model.compatibilityStatus.isLoadable &&
                mem.pressureLevel != MemoryPressureLevel.CRITICAL &&
                repository.modelFileExists(model)
            ) {
                loadModel(model, settings.inferenceConfig)
            }
        }
    }

    fun importGgufModel(uri: Uri) {
        viewModelScope.launch {
            importState.value = ImportProgressState.Inspecting("GGUF")
            appendLog("Inspecting SAF URI: $uri")
            val result = repository.importModel(
                uri = uri,
                onStageInspecting = { name ->
                    importState.value = ImportProgressState.Inspecting(name)
                    appendLog("Validating GGUF header for '$name'...")
                },
                onCopyProgress = { name, pct ->
                    importState.value = ImportProgressState.Copying(name, pct)
                },
            )
            when (result) {
                is ModelImportResult.Failure -> {
                    appendLog("IMPORT REJECTED: ${result.message}")
                    importState.value = ImportProgressState.Failed(result.message)
                    transientNotice.value = result.message
                }
                is ModelImportResult.Success -> {
                    val model = result.model
                    appendLog(
                        "Imported '${model.displayName}' (${model.architecture}, ${model.quantization}, ${model.fileSizeMb} MB, status=${model.compatibilityStatus})."
                    )
                    importState.value = ImportProgressState.Completed(model)
                    repository.setInferenceMode(InferenceMode.LOCAL)
                    loadModel(model, uiState.value.inferenceConfig)
                }
            }
        }
    }

    fun dismissImportStatus() {
        if (importState.value is ImportProgressState.Completed || importState.value is ImportProgressState.Failed) {
            importState.value = ImportProgressState.Idle
        }
    }

    fun loadModel(
        model: ImportedModelInfo,
        config: InferenceConfig = uiState.value.inferenceConfig,
    ) {
        if (isGenerating.value) {
            stopGeneration()
        }
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            runtimeState.value = ModelRuntimeState.Validating(model.displayName)
            appendLog("Initializing '${model.displayName}' (${model.quantization})...")
            val result = repository.loadModelIntoEngine(
                model = model,
                config = config,
                onStageProgress = { pct, stage ->
                    runtimeState.value = ModelRuntimeState.Loading(
                        modelName = model.displayName,
                        progressPercent = pct,
                        stage = stage,
                    )
                },
            )
            when (result) {
                is LocalLoadResult.Ready -> {
                    appendLog(
                        "READY: '${model.displayName}' ctx=${result.activeContextSize}, threads=${result.activeThreads}, template=${result.activeTemplateLabel}"
                    )
                    runtimeState.value = ModelRuntimeState.Ready(
                        model = model.copy(chatTemplateFamily = result.detectedTemplateFamily),
                        activeContextSize = result.activeContextSize,
                        activeThreads = result.activeThreads,
                        activeTemplate = result.activeTemplateLabel,
                    )
                }
                is LocalLoadResult.Failure -> {
                    appendLog("LOAD ERROR: ${result.message}")
                    runtimeState.value = ModelRuntimeState.Error(
                        message = result.message,
                        isOutOfMemory = result.isOutOfMemory,
                        modelId = model.id,
                    )
                }
            }
        }
    }

    fun retryActiveModelSafeMode() {
        val model = uiState.value.activeModel ?: uiState.value.models.firstOrNull() ?: return
        val safeConfig = uiState.value.inferenceConfig.copy(contextSizeOverride = 512)
        viewModelScope.launch {
            repository.updateSamplingConfig(null, safeConfig)
            loadModel(model, safeConfig)
        }
    }

    fun unloadCurrentModel() {
        viewModelScope.launch {
            stopGeneration()
            repository.unloadModel()
            runtimeState.value = ModelRuntimeState.Unloaded
            appendLog("Model unloaded from native memory.")
        }
    }

    fun deleteModel(model: ImportedModelInfo) {
        viewModelScope.launch {
            val isActive = uiState.value.activeModelId == model.id
            if (isActive) {
                stopGeneration()
                runtimeState.value = ModelRuntimeState.Unloaded
            }
            repository.deleteModel(model, isActive)
            appendLog("Removed model '${model.displayName}'.")
        }
    }

    fun sendMessage(rawText: String) {
        val prompt = rawText.trim()
        if (prompt.isEmpty() || isGenerating.value) return

        val state = uiState.value
        if (state.inferenceMode == InferenceMode.LOCAL) {
            val readyModel = when (val rt = state.runtimeState) {
                is ModelRuntimeState.Ready -> rt.model
                else -> {
                    val msg = if (state.models.isEmpty()) {
                        "Import a compatible GGUF model first, or switch to Cloud Mode."
                    } else {
                        "Please load a compatible model from the Models tab before sending."
                    }
                    transientNotice.value = msg
                    return
                }
            }
            sendLocalMessage(prompt, readyModel, state)
        } else {
            sendCloudMessage(prompt, state)
        }
    }

    private fun sendLocalMessage(
        prompt: String,
        model: ImportedModelInfo,
        state: MyAiUiState,
    ) {
        generationJob?.cancel()
        generationJob = viewModelScope.launch {
            val convId = repository.ensureConversation(
                existingId = state.activeConversationId,
                firstUserText = prompt,
                mode = InferenceMode.LOCAL,
                modelName = model.displayName,
            )
            repository.appendMessage(
                conversationId = convId,
                role = ChatMessageRole.USER,
                content = prompt,
                mode = InferenceMode.LOCAL,
                modelLabel = model.displayName,
            )

            val recentTurns = repository.getRecentTurns(convId, maxTurns = 8)
            val prevReady = runtimeState.value as? ModelRuntimeState.Ready

            isGenerating.value = true
            streamingText.value = ""
            streamingTps.value = 0f
            runtimeState.value = ModelRuntimeState.Generating(model, 0f)

            var finalContent = ""
            var finalTps = 0f
            var errorMsg: String? = null
            var isOom = false

            try {
                repository.streamLocalReply(model, recentTurns, state.inferenceConfig).collect { event ->
                    when (event) {
                        is LocalStreamEvent.Token -> {
                            streamingText.value = event.accumulatedText
                            streamingTps.value = event.tokensPerSecond
                            runtimeState.value = ModelRuntimeState.Generating(model, event.tokensPerSecond)
                        }
                        is LocalStreamEvent.Completed -> {
                            finalContent = event.finalText
                            finalTps = event.tokensPerSecond
                        }
                        is LocalStreamEvent.Error -> {
                            errorMsg = event.message
                            isOom = event.isOutOfMemory
                        }
                    }
                }
            } catch (ce: CancellationException) {
                val partial = streamingText.value.trim()
                withContext(NonCancellable) {
                    if (partial.isNotEmpty()) {
                        repository.appendMessage(
                            conversationId = convId,
                            role = ChatMessageRole.ASSISTANT,
                            content = "$partial\n\n[Stopped]",
                            mode = InferenceMode.LOCAL,
                            modelLabel = model.displayName,
                            tokensPerSecond = streamingTps.value,
                        )
                    }
                    isGenerating.value = false
                    streamingText.value = ""
                    if (prevReady != null) runtimeState.value = prevReady
                }
                throw ce
            }

            isGenerating.value = false
            streamingText.value = ""

            if (errorMsg != null) {
                appendLog("INFERENCE ERROR: $errorMsg")
                repository.appendMessage(
                    conversationId = convId,
                    role = ChatMessageRole.ASSISTANT,
                    content = errorMsg!!,
                    mode = InferenceMode.LOCAL,
                    modelLabel = model.displayName,
                    isError = true,
                )
                if (isOom) {
                    runtimeState.value = ModelRuntimeState.Error(
                        message = errorMsg!!,
                        isOutOfMemory = true,
                        modelId = model.id,
                    )
                } else if (prevReady != null) {
                    runtimeState.value = prevReady
                }
            } else {
                val reply = finalContent.ifBlank { "(Empty model output)" }
                repository.appendMessage(
                    conversationId = convId,
                    role = ChatMessageRole.ASSISTANT,
                    content = reply,
                    mode = InferenceMode.LOCAL,
                    modelLabel = model.displayName,
                    tokensPerSecond = finalTps,
                )
                if (prevReady != null) {
                    runtimeState.value = prevReady
                }
            }
        }
    }

    private fun sendCloudMessage(prompt: String, state: MyAiUiState) {
        generationJob?.cancel()
        generationJob = viewModelScope.launch {
            val convId = repository.ensureConversation(
                existingId = state.activeConversationId,
                firstUserText = prompt,
                mode = InferenceMode.CLOUD,
                modelName = "Cloud AI",
            )
            repository.appendMessage(
                conversationId = convId,
                role = ChatMessageRole.USER,
                content = prompt,
                mode = InferenceMode.CLOUD,
                modelLabel = "Cloud AI",
            )

            isGenerating.value = true
            streamingText.value = ""
            streamingTps.value = 0f

            var finalContent = ""
            try {
                repository.streamCloudReply(prompt, state.language).collect { event ->
                    when (event) {
                        is CloudStreamEvent.Token -> streamingText.value = event.accumulatedText
                        is CloudStreamEvent.Completed -> finalContent = event.finalText
                        is CloudStreamEvent.Error -> finalContent = event.message
                    }
                }
            } finally {
                isGenerating.value = false
                streamingText.value = ""
            }

            if (finalContent.isNotBlank()) {
                repository.appendMessage(
                    conversationId = convId,
                    role = ChatMessageRole.ASSISTANT,
                    content = finalContent,
                    mode = InferenceMode.CLOUD,
                    modelLabel = if (repository.isCloudConfigured) "Gemini Cloud" else "Cloud Placeholder",
                )
            }
        }
    }

    fun stopGeneration() {
        repository.stopLocalGeneration()
        generationJob?.cancel()
        generationJob = null
    }

    fun clearActiveChat() {
        val convId = uiState.value.activeConversationId ?: return
        viewModelScope.launch {
            stopGeneration()
            repository.clearConversation(convId)
        }
    }

    fun startNewChat() {
        viewModelScope.launch {
            stopGeneration()
            val state = uiState.value
            val label = if (state.inferenceMode == InferenceMode.LOCAL) {
                state.activeModel?.displayName ?: "Local AI"
            } else {
                "Cloud AI"
            }
            repository.createFreshConversation(state.language, state.inferenceMode, label)
        }
    }

    fun selectConversation(conversationId: String) {
        viewModelScope.launch {
            stopGeneration()
            repository.setActiveConversationId(conversationId)
        }
    }

    fun deleteConversation(conversationId: String) {
        viewModelScope.launch {
            if (uiState.value.activeConversationId == conversationId) {
                repository.setActiveConversationId(null)
            }
            repository.deleteConversation(conversationId)
        }
    }

    fun deleteAllConversations() {
        viewModelScope.launch {
            stopGeneration()
            repository.deleteAllConversations()
        }
    }

    fun setLanguage(language: AppLanguage) {
        viewModelScope.launch {
            repository.setLanguage(language)
        }
    }

    fun setInferenceMode(mode: InferenceMode) {
        viewModelScope.launch {
            stopGeneration()
            repository.setInferenceMode(mode)
        }
    }

    fun updateInferenceConfig(config: InferenceConfig) {
        viewModelScope.launch {
            val activeModel = uiState.value.activeModel
            val ctxChanged = config.contextSizeOverride != uiState.value.inferenceConfig.contextSizeOverride
            repository.updateSamplingConfig(activeModel, config)
            if (ctxChanged && activeModel != null && runtimeState.value is ModelRuntimeState.Ready) {
                loadModel(activeModel, config)
            }
        }
    }

    fun clearNotice() {
        transientNotice.value = null
    }

    private fun appendLog(entry: String) {
        val updated = (diagnosticsLog.value + entry).takeLast(40)
        diagnosticsLog.value = updated
    }

    private data class CoreBundle(
        val settings: UserSettings,
        val models: List<ImportedModelInfo>,
        val conversations: List<ConversationEntity>,
        val messages: List<ChatMessageEntity>,
        val memory: DeviceMemorySnapshot,
    )

    private data class RuntimeBundle(
        val runtimeState: ModelRuntimeState,
        val importState: ImportProgressState,
        val streamingText: String,
        val streamingTps: Float,
        val isGenerating: Boolean,
    )

    override fun onCleared() {
        super.onCleared()
        repository.stopLocalGeneration()
    }

    class Factory(private val repository: HybridAiRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return MyAiViewModel(repository) as T
        }
    }
}
