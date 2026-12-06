package com.example.data.local

import com.example.data.model.HardwareBackend
import com.example.data.model.InferenceEngineType
import com.example.data.model.InferenceTuningConfig
import com.example.data.model.MessageRole
import com.example.data.model.ModelRole
import kotlinx.coroutines.flow.Flow
import java.io.File

class PocketLmRepository(
    private val modelDao: ModelDao,
    private val conversationDao: ConversationDao,
    private val lorebookDao: LorebookDao,
    private val tuningStore: TuningPreferencesStore,
) {
    val modelsFlow: Flow<List<ImportedModelEntity>> = modelDao.observeAllModels()
    val conversationsFlow: Flow<List<ConversationEntity>> = conversationDao.observeAllConversations()
    val lorebookFlow: Flow<List<LorebookEntryEntity>> = lorebookDao.observeAllEntries()
    val tuningFlow: Flow<InferenceTuningConfig> = tuningStore.configFlow

    fun observeMessages(conversationId: Long): Flow<List<ChatMessageEntity>> =
        conversationDao.observeMessages(conversationId)

    suspend fun getMessagesSnapshot(conversationId: Long): List<ChatMessageEntity> =
        conversationDao.getMessagesSnapshot(conversationId)

    suspend fun getConversation(conversationId: Long): ConversationEntity? =
        conversationDao.getConversationById(conversationId)

    suspend fun getLatestDirtyConversation(): ConversationEntity? =
        conversationDao.getLatestDirtyConversation()

    suspend fun createConversation(title: String = "New Chat"): Long =
        conversationDao.insertConversation(ConversationEntity(title = title))

    suspend fun updateConversationTitle(conversationId: Long, title: String) {
        conversationDao.updateTitle(conversationId, title)
    }

    suspend fun deleteConversation(conversationId: Long) {
        val audioPaths = conversationDao.getAudioPathsForConversation(conversationId)
        audioPaths.forEach { path ->
            runCatching { File(path).delete() }
        }
        conversationDao.deleteConversationById(conversationId)
    }

    suspend fun addMessage(
        conversationId: Long,
        role: MessageRole,
        content: String,
        tokensPerSecond: Double? = null,
        timeToFirstTokenMs: Long? = null,
        engineLabel: String? = null,
        audioPath: String? = null,
        audioDurationMs: Long = 0L,
        audioWaveformCsv: String = "",
        isAudioReply: Boolean = false,
    ): Long {
        return conversationDao.insertMessage(
            ChatMessageEntity(
                conversationId = conversationId,
                role = role,
                content = content,
                tokensPerSecond = tokensPerSecond,
                timeToFirstTokenMs = timeToFirstTokenMs,
                engineLabel = engineLabel,
                audioPath = audioPath,
                audioDurationMs = audioDurationMs,
                audioWaveformCsv = audioWaveformCsv,
                isAudioReply = isAudioReply,
            )
        )
    }

    suspend fun editUserMessageAndTruncateAfter(
        conversationId: Long,
        messageId: Long,
        newContent: String,
    ): Boolean {
        val target = conversationDao.getMessageById(messageId) ?: return false
        if (target.conversationId != conversationId) return false
        conversationDao.updateMessageContent(messageId, newContent)
        conversationDao.deleteMessagesAfter(
            conversationId = conversationId,
            afterCreatedAt = target.createdAt,
            afterId = target.id,
        )
        return true
    }

    suspend fun incrementTurnCount(conversationId: Long) {
        conversationDao.incrementTurnCount(conversationId)
    }

    suspend fun resetTurnCount(conversationId: Long) {
        conversationDao.resetTurnCount(conversationId)
    }

    suspend fun addImportedModel(model: ImportedModelEntity): Long {
        if (model.isActiveForRole) {
            modelDao.clearActiveForRole(model.role)
        }
        return modelDao.insertModel(model)
    }

    suspend fun getModelById(id: Long): ImportedModelEntity? = modelDao.getModelById(id)

    suspend fun getActiveModelForRole(role: ModelRole): ImportedModelEntity? =
        modelDao.getActiveModelForRole(role)

    suspend fun assignRoleAndActivate(modelId: Long, role: ModelRole) {
        modelDao.clearActiveForRole(role)
        modelDao.updateRole(modelId, role, isActive = true)
        modelDao.markActive(modelId)
    }

    suspend fun updateEngineAndBackend(
        modelId: Long,
        engine: InferenceEngineType,
        backend: HardwareBackend,
    ) {
        modelDao.updateEngineAndBackend(modelId, engine, backend)
    }

    suspend fun updateModelLocalPath(modelId: Long, localPath: String) {
        modelDao.updateLocalPath(modelId, localPath)
    }

    suspend fun updateSupportsAudio(modelId: Long, supportsAudio: Boolean) {
        modelDao.updateSupportsAudio(modelId, supportsAudio)
    }

    suspend fun attachMmproj(
        modelId: Long,
        uriString: String?,
        localPath: String,
        displayName: String,
        fileSizeBytes: Long,
    ) {
        val existing = modelDao.getModelById(modelId)
        if (existing?.mmprojLocalPath != null && existing.mmprojLocalPath != localPath) {
            runCatching { File(existing.mmprojLocalPath).delete() }
        }
        modelDao.updateMmproj(
            id = modelId,
            uriString = uriString,
            localPath = localPath,
            displayName = displayName,
            fileSizeBytes = fileSizeBytes,
        )
    }

    suspend fun detachMmproj(modelId: Long) {
        val existing = modelDao.getModelById(modelId)
        existing?.mmprojLocalPath?.let { path ->
            runCatching { File(path).delete() }
        }
        modelDao.updateMmproj(
            id = modelId,
            uriString = null,
            localPath = null,
            displayName = null,
            fileSizeBytes = 0L,
        )
    }

    suspend fun deleteModel(model: ImportedModelEntity) {
        model.localPath?.let { path ->
            runCatching { File(path).delete() }
        }
        model.mmprojLocalPath?.let { path ->
            runCatching { File(path).delete() }
        }
        modelDao.deleteModelById(model.id)
    }

    suspend fun getEnabledLorebookEntries(conversationId: Long?): List<LorebookEntryEntity> =
        lorebookDao.getEnabledEntriesForConversation(conversationId)

    suspend fun upsertLorebookByTitle(
        title: String,
        keywords: String,
        content: String,
        conversationId: Long?,
        priority: Int = 5,
    ): Long {
        val existing = lorebookDao.findByTitle(title.trim())
        val entry = if (existing != null) {
            existing.copy(
                keywords = keywords.trim().ifEmpty { existing.keywords },
                content = content.trim(),
                updatedAt = System.currentTimeMillis(),
            )
        } else {
            LorebookEntryEntity(
                conversationId = conversationId,
                title = title.trim(),
                keywords = keywords.trim(),
                content = content.trim(),
                priority = priority,
            )
        }
        return lorebookDao.upsertEntry(entry)
    }

    suspend fun saveLorebookEntry(entry: LorebookEntryEntity): Long =
        lorebookDao.upsertEntry(entry.copy(updatedAt = System.currentTimeMillis()))

    suspend fun deleteLorebookEntry(id: Long) {
        lorebookDao.deleteEntryById(id)
    }

    suspend fun updateTuningConfig(transform: (InferenceTuningConfig) -> InferenceTuningConfig) {
        tuningStore.updateConfig(transform)
    }
}
