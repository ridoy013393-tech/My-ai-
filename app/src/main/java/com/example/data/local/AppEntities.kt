package com.example.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.core.model.ChatMessageRole
import com.example.core.model.ChatTemplateFamily
import com.example.core.model.ImportedModelInfo
import com.example.core.model.InferenceMode
import com.example.core.model.ModelCompatibilityStatus

@Entity(tableName = "imported_models")
data class ImportedModelEntity(
    @PrimaryKey val id: String,
    val displayName: String,
    val filePath: String,
    val fileSizeBytes: Long,
    val architecture: String,
    val quantization: String,
    val contextLengthLimit: Int,
    val blockCount: Int,
    val chatTemplateFamily: String,
    val rawChatTemplate: String?,
    val compatibilityStatus: String,
    val compatibilityNote: String,
    val importedAt: Long,
    val lastUsedAt: Long,
) {
    fun toDomain(): ImportedModelInfo = ImportedModelInfo(
        id = id,
        displayName = displayName,
        filePath = filePath,
        fileSizeBytes = fileSizeBytes,
        architecture = architecture,
        quantization = quantization,
        contextLengthLimit = contextLengthLimit,
        blockCount = blockCount,
        chatTemplateFamily = runCatching { ChatTemplateFamily.valueOf(chatTemplateFamily) }
            .getOrDefault(ChatTemplateFamily.GENERIC),
        rawChatTemplate = rawChatTemplate,
        compatibilityStatus = runCatching { ModelCompatibilityStatus.valueOf(compatibilityStatus) }
            .getOrDefault(ModelCompatibilityStatus.INCOMPATIBLE_CORRUPT),
        compatibilityNote = compatibilityNote,
        importedAt = importedAt,
        lastUsedAt = lastUsedAt,
    )

    companion object {
        fun fromDomain(model: ImportedModelInfo): ImportedModelEntity = ImportedModelEntity(
            id = model.id,
            displayName = model.displayName,
            filePath = model.filePath,
            fileSizeBytes = model.fileSizeBytes,
            architecture = model.architecture,
            quantization = model.quantization,
            contextLengthLimit = model.contextLengthLimit,
            blockCount = model.blockCount,
            chatTemplateFamily = model.chatTemplateFamily.name,
            rawChatTemplate = model.rawChatTemplate,
            compatibilityStatus = model.compatibilityStatus.name,
            compatibilityNote = model.compatibilityNote,
            importedAt = model.importedAt,
            lastUsedAt = model.lastUsedAt,
        )
    }
}

@Entity(tableName = "conversations")
data class ConversationEntity(
    @PrimaryKey val id: String,
    val title: String,
    val mode: String,
    val modelName: String,
    val updatedAt: Long,
    val createdAt: Long,
)

@Entity(
    tableName = "chat_messages",
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["id"],
            childColumns = ["conversationId"],
            onDelete = ForeignKey.CASCADE,
        )
    ],
    indices = [Index(value = ["conversationId"])],
)
data class ChatMessageEntity(
    @PrimaryKey val id: String,
    val conversationId: String,
    val role: String,
    val content: String,
    val mode: String,
    val modelLabel: String,
    val tokensPerSecond: Float,
    val isError: Boolean,
    val createdAt: Long,
) {
    val roleEnum: ChatMessageRole
        get() = runCatching { ChatMessageRole.valueOf(role) }.getOrDefault(ChatMessageRole.ASSISTANT)

    val modeEnum: InferenceMode
        get() = runCatching { InferenceMode.valueOf(mode) }.getOrDefault(InferenceMode.LOCAL)
}
