package com.example.data.repository

import android.net.Uri
import com.example.core.gguf.PromptTurn
import com.example.core.memory.DeviceMemoryMonitor
import com.example.core.model.AppLanguage
import com.example.core.model.ChatMessageRole
import com.example.core.model.DeviceMemorySnapshot
import com.example.core.model.ImportedModelInfo
import com.example.core.model.InferenceConfig
import com.example.core.model.InferenceMode
import com.example.core.storage.ModelImportResult
import com.example.core.storage.ModelStorageManager
import com.example.data.local.ChatDao
import com.example.data.local.ChatMessageEntity
import com.example.data.local.ConversationEntity
import com.example.data.local.ImportedModelEntity
import com.example.data.local.ModelDao
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.preferences.UserSettings
import com.example.engine.CloudAiEngine
import com.example.engine.CloudStreamEvent
import com.example.engine.LocalLlamaEngine
import com.example.engine.LocalLoadResult
import com.example.engine.LocalStreamEvent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.io.File
import java.util.UUID

class HybridAiRepository(
    private val modelDao: ModelDao,
    private val chatDao: ChatDao,
    private val storageManager: ModelStorageManager,
    private val memoryMonitor: DeviceMemoryMonitor,
    private val localEngine: LocalLlamaEngine,
    private val cloudEngine: CloudAiEngine,
    private val preferences: UserPreferencesRepository,
) {
    val modelsFlow: Flow<List<ImportedModelInfo>> =
        modelDao.observeAllModels().map { list -> list.map { it.toDomain() } }

    val conversationsFlow: Flow<List<ConversationEntity>> = chatDao.observeConversations()

    val settingsFlow: Flow<UserSettings> = preferences.settingsFlow

    val memorySnapshotFlow = memoryMonitor.memorySnapshot

    val criticalMemoryEvents = memoryMonitor.criticalMemoryEvents

    val isCloudConfigured: Boolean
        get() = cloudEngine.isConfigured

    fun observeMessages(conversationId: String): Flow<List<ChatMessageEntity>> =
        chatDao.observeMessages(conversationId)

    fun refreshMemory(): DeviceMemorySnapshot = memoryMonitor.refreshNow()

    suspend fun importModel(
        uri: Uri,
        onStageInspecting: (String) -> Unit,
        onCopyProgress: (fileName: String, percent: Int) -> Unit,
    ): ModelImportResult {
        val snapshot = memoryMonitor.refreshNow()
        val result = storageManager.importModelFromUri(
            uri = uri,
            memorySnapshot = snapshot,
            onStageInspecting = onStageInspecting,
            onCopyProgress = onCopyProgress,
        )
        if (result is ModelImportResult.Success) {
            modelDao.upsertModel(ImportedModelEntity.fromDomain(result.model))
        }
        return result
    }

    suspend fun loadModelIntoEngine(
        model: ImportedModelInfo,
        config: InferenceConfig,
        onStageProgress: (percent: Int, stage: String) -> Unit,
    ): LocalLoadResult {
        val snapshot = memoryMonitor.refreshNow()
        val result = localEngine.loadModel(model, snapshot, config, onStageProgress)
        if (result is LocalLoadResult.Ready) {
            modelDao.touchLastUsed(model.id, System.currentTimeMillis())
            modelDao.updateTemplateFamily(model.id, result.detectedTemplateFamily.name)
            preferences.setActiveModelId(model.id)
        }
        return result
    }

    suspend fun unloadModel() {
        localEngine.unloadModel()
    }

    suspend fun deleteModel(model: ImportedModelInfo, isActive: Boolean) {
        if (isActive) {
            localEngine.unloadModel()
            preferences.setActiveModelId(null)
        }
        storageManager.deleteModelFile(model.filePath)
        modelDao.deleteModelById(model.id)
    }

    suspend fun pruneMissingModels() {
        val existing = modelDao.observeAllModels()
        // Handled lazily during load if file missing; helper kept clean.
        @Suppress("UNUSED_VARIABLE")
        val ignored = existing
    }

    suspend fun updateSamplingConfig(model: ImportedModelInfo?, config: InferenceConfig) {
        preferences.updateInferenceConfig(config)
        if (model != null) {
            localEngine.updateSamplingConfig(model, memoryMonitor.refreshNow(), config)
        }
    }

    suspend fun setLanguage(language: AppLanguage) = preferences.setLanguage(language)

    suspend fun setInferenceMode(mode: InferenceMode) = preferences.setInferenceMode(mode)

    suspend fun setActiveConversationId(id: String?) = preferences.setActiveConversationId(id)

    suspend fun ensureConversation(
        existingId: String?,
        firstUserText: String,
        mode: InferenceMode,
        modelName: String,
    ): String {
        val now = System.currentTimeMillis()
        if (existingId != null && chatDao.getConversationById(existingId) != null) {
            val current = chatDao.getConversationById(existingId)!!
            val updatedTitle = if (current.title == "New Chat" || current.title == "নতুন চ্যাট") {
                firstUserText.trim().take(42).ifBlank { current.title }
            } else {
                current.title
            }
            chatDao.upsertConversation(
                current.copy(
                    title = updatedTitle,
                    mode = mode.name,
                    modelName = modelName,
                    updatedAt = now,
                )
            )
            return existingId
        }
        val newId = UUID.randomUUID().toString()
        val title = firstUserText.trim().take(42).ifBlank { "New Chat" }
        chatDao.upsertConversation(
            ConversationEntity(
                id = newId,
                title = title,
                mode = mode.name,
                modelName = modelName,
                updatedAt = now,
                createdAt = now,
            )
        )
        preferences.setActiveConversationId(newId)
        return newId
    }

    suspend fun createFreshConversation(language: AppLanguage, mode: InferenceMode, modelName: String): String {
        val now = System.currentTimeMillis()
        val id = UUID.randomUUID().toString()
        val title = if (language == AppLanguage.BENGALI) "নতুন চ্যাট" else "New Chat"
        chatDao.upsertConversation(
            ConversationEntity(
                id = id,
                title = title,
                mode = mode.name,
                modelName = modelName,
                updatedAt = now,
                createdAt = now,
            )
        )
        preferences.setActiveConversationId(id)
        return id
    }

    suspend fun appendMessage(
        conversationId: String,
        role: ChatMessageRole,
        content: String,
        mode: InferenceMode,
        modelLabel: String,
        tokensPerSecond: Float = 0f,
        isError: Boolean = false,
    ) {
        chatDao.insertMessage(
            ChatMessageEntity(
                id = UUID.randomUUID().toString(),
                conversationId = conversationId,
                role = role.name,
                content = content,
                mode = mode.name,
                modelLabel = modelLabel,
                tokensPerSecond = tokensPerSecond,
                isError = isError,
                createdAt = System.currentTimeMillis(),
            )
        )
    }

    suspend fun getRecentTurns(conversationId: String, maxTurns: Int = 8): List<PromptTurn> {
        val messages = chatDao.getMessagesOnce(conversationId)
            .filter { !it.isError && it.roleEnum != ChatMessageRole.SYSTEM_NOTICE }
        return messages.takeLast(maxTurns).map {
            PromptTurn(role = it.roleEnum, content = it.content)
        }
    }

    suspend fun clearConversation(conversationId: String) {
        chatDao.clearConversationMessages(conversationId)
    }

    suspend fun deleteConversation(conversationId: String) {
        chatDao.deleteConversation(conversationId)
    }

    suspend fun deleteAllConversations() {
        chatDao.deleteAllConversations()
        preferences.setActiveConversationId(null)
    }

    fun streamLocalReply(
        model: ImportedModelInfo,
        turns: List<PromptTurn>,
        config: InferenceConfig,
    ): Flow<LocalStreamEvent> = localEngine.streamChatCompletion(model, turns, config)

    fun stopLocalGeneration() = localEngine.stopGeneration()

    fun streamCloudReply(
        prompt: String,
        language: AppLanguage,
    ): Flow<CloudStreamEvent> = cloudEngine.streamResponse(prompt, language)

    fun modelFileExists(model: ImportedModelInfo): Boolean = File(model.filePath).exists()
}
