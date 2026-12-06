package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.example.data.model.HardwareBackend
import com.example.data.model.InferenceEngineType
import com.example.data.model.ModelRole
import kotlinx.coroutines.flow.Flow

@Dao
interface ModelDao {
    @Query("SELECT * FROM imported_models ORDER BY lastUsedAt DESC, addedAt DESC")
    fun observeAllModels(): Flow<List<ImportedModelEntity>>

    @Query("SELECT * FROM imported_models WHERE role = :role AND isActiveForRole = 1 LIMIT 1")
    suspend fun getActiveModelForRole(role: ModelRole): ImportedModelEntity?

    @Query("SELECT * FROM imported_models WHERE id = :id LIMIT 1")
    suspend fun getModelById(id: Long): ImportedModelEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertModel(model: ImportedModelEntity): Long

    @Update
    suspend fun updateModel(model: ImportedModelEntity)

    @Query("UPDATE imported_models SET isActiveForRole = 0 WHERE role = :role")
    suspend fun clearActiveForRole(role: ModelRole)

    @Query("UPDATE imported_models SET isActiveForRole = 1, lastUsedAt = :timestamp WHERE id = :id")
    suspend fun markActive(id: Long, timestamp: Long = System.currentTimeMillis())

    @Query(
        "UPDATE imported_models SET preferredEngine = :engine, preferredBackend = :backend WHERE id = :id"
    )
    suspend fun updateEngineAndBackend(
        id: Long,
        engine: InferenceEngineType,
        backend: HardwareBackend,
    )

    @Query("UPDATE imported_models SET role = :role, isActiveForRole = :isActive WHERE id = :id")
    suspend fun updateRole(id: Long, role: ModelRole, isActive: Boolean)

    @Query("UPDATE imported_models SET localPath = :localPath WHERE id = :id")
    suspend fun updateLocalPath(id: Long, localPath: String)

    @Query("UPDATE imported_models SET supportsAudio = :supportsAudio WHERE id = :id")
    suspend fun updateSupportsAudio(id: Long, supportsAudio: Boolean)

    @Query(
        "UPDATE imported_models SET mmprojUriString = :uriString, mmprojLocalPath = :localPath, mmprojDisplayName = :displayName, mmprojFileSizeBytes = :fileSizeBytes WHERE id = :id"
    )
    suspend fun updateMmproj(
        id: Long,
        uriString: String?,
        localPath: String?,
        displayName: String?,
        fileSizeBytes: Long,
    )

    @Query("DELETE FROM imported_models WHERE id = :id")
    suspend fun deleteModelById(id: Long)
}

@Dao
interface ConversationDao {
    @Query("SELECT * FROM conversations ORDER BY updatedAt DESC")
    fun observeAllConversations(): Flow<List<ConversationEntity>>

    @Query("SELECT * FROM conversations WHERE id = :id LIMIT 1")
    suspend fun getConversationById(id: Long): ConversationEntity?

    @Query("SELECT * FROM conversations WHERE turnsSinceLastLoreUpdate > 0 ORDER BY updatedAt DESC LIMIT 1")
    suspend fun getLatestDirtyConversation(): ConversationEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertConversation(conversation: ConversationEntity): Long

    @Query("UPDATE conversations SET title = :title, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateTitle(id: Long, title: String, updatedAt: Long = System.currentTimeMillis())

    @Query(
        "UPDATE conversations SET turnsSinceLastLoreUpdate = turnsSinceLastLoreUpdate + 1, updatedAt = :updatedAt WHERE id = :id"
    )
    suspend fun incrementTurnCount(id: Long, updatedAt: Long = System.currentTimeMillis())

    @Query("UPDATE conversations SET turnsSinceLastLoreUpdate = 0 WHERE id = :id")
    suspend fun resetTurnCount(id: Long)

    @Query("DELETE FROM conversations WHERE id = :id")
    suspend fun deleteConversationById(id: Long)

    @Query("SELECT audioPath FROM chat_messages WHERE conversationId = :conversationId AND audioPath IS NOT NULL")
    suspend fun getAudioPathsForConversation(conversationId: Long): List<String>

    @Query("SELECT * FROM chat_messages WHERE conversationId = :conversationId ORDER BY createdAt ASC, id ASC")
    fun observeMessages(conversationId: Long): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM chat_messages WHERE conversationId = :conversationId ORDER BY createdAt ASC, id ASC")
    suspend fun getMessagesSnapshot(conversationId: Long): List<ChatMessageEntity>

    @Query("SELECT * FROM chat_messages WHERE id = :id LIMIT 1")
    suspend fun getMessageById(id: Long): ChatMessageEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(message: ChatMessageEntity): Long

    @Query("UPDATE chat_messages SET content = :newContent WHERE id = :id")
    suspend fun updateMessageContent(id: Long, newContent: String)

    @Query(
        "DELETE FROM chat_messages WHERE conversationId = :conversationId AND (createdAt > :afterCreatedAt OR (createdAt = :afterCreatedAt AND id > :afterId))"
    )
    suspend fun deleteMessagesAfter(conversationId: Long, afterCreatedAt: Long, afterId: Long)

    @Query("DELETE FROM chat_messages WHERE id = :id")
    suspend fun deleteMessageById(id: Long)
}

@Dao
interface LorebookDao {
    @Query("SELECT * FROM lorebook_entries ORDER BY isPinned DESC, priority DESC, updatedAt DESC")
    fun observeAllEntries(): Flow<List<LorebookEntryEntity>>

    @Query(
        "SELECT * FROM lorebook_entries WHERE isEnabled = 1 AND (conversationId IS NULL OR conversationId = :conversationId) ORDER BY isPinned DESC, priority DESC, updatedAt DESC"
    )
    suspend fun getEnabledEntriesForConversation(conversationId: Long?): List<LorebookEntryEntity>

    @Query("SELECT * FROM lorebook_entries WHERE LOWER(title) = LOWER(:title) LIMIT 1")
    suspend fun findByTitle(title: String): LorebookEntryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertEntry(entry: LorebookEntryEntity): Long

    @Update
    suspend fun updateEntry(entry: LorebookEntryEntity)

    @Query("DELETE FROM lorebook_entries WHERE id = :id")
    suspend fun deleteEntryById(id: Long)

    @Query("DELETE FROM lorebook_entries")
    suspend fun deleteAllEntries()
}
