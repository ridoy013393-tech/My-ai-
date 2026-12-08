package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ModelDao {
    @Query("SELECT * FROM imported_models ORDER BY lastUsedAt DESC, importedAt DESC")
    fun observeAllModels(): Flow<List<ImportedModelEntity>>

    @Query("SELECT * FROM imported_models WHERE id = :id LIMIT 1")
    suspend fun getModelById(id: String): ImportedModelEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertModel(model: ImportedModelEntity)

    @Query("UPDATE imported_models SET lastUsedAt = :timestamp WHERE id = :id")
    suspend fun touchLastUsed(id: String, timestamp: Long)

    @Query("UPDATE imported_models SET chatTemplateFamily = :family WHERE id = :id")
    suspend fun updateTemplateFamily(id: String, family: String)

    @Query("DELETE FROM imported_models WHERE id = :id")
    suspend fun deleteModelById(id: String)
}

@Dao
interface ChatDao {
    @Query("SELECT * FROM conversations ORDER BY updatedAt DESC")
    fun observeConversations(): Flow<List<ConversationEntity>>

    @Query("SELECT * FROM conversations WHERE id = :id LIMIT 1")
    suspend fun getConversationById(id: String): ConversationEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertConversation(conversation: ConversationEntity)

    @Query("DELETE FROM conversations WHERE id = :conversationId")
    suspend fun deleteConversation(conversationId: String)

    @Query("DELETE FROM conversations")
    suspend fun deleteAllConversations()

    @Query("SELECT * FROM chat_messages WHERE conversationId = :conversationId ORDER BY createdAt ASC")
    fun observeMessages(conversationId: String): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM chat_messages WHERE conversationId = :conversationId ORDER BY createdAt ASC")
    suspend fun getMessagesOnce(conversationId: String): List<ChatMessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(message: ChatMessageEntity)

    @Query("DELETE FROM chat_messages WHERE conversationId = :conversationId")
    suspend fun clearConversationMessages(conversationId: String)
}
