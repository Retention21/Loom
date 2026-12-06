package com.example.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.data.model.HardwareBackend
import com.example.data.model.InferenceEngineType
import com.example.data.model.MessageRole
import com.example.data.model.ModelFormat
import com.example.data.model.ModelRole

@Entity(tableName = "imported_models")
data class ImportedModelEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val displayName: String,
    val uriString: String,
    val localPath: String? = null,
    val format: ModelFormat,
    val role: ModelRole = ModelRole.CHAT,
    val fileSizeBytes: Long = 0L,
    val preferredEngine: InferenceEngineType,
    val preferredBackend: HardwareBackend,
    val isActiveForRole: Boolean = false,
    val addedAt: Long = System.currentTimeMillis(),
    val lastUsedAt: Long = 0L,
    val supportsAudio: Boolean = false,
    val mmprojUriString: String? = null,
    val mmprojLocalPath: String? = null,
    val mmprojDisplayName: String? = null,
    val mmprojFileSizeBytes: Long = 0L,
) {
    val isAudioCapable: Boolean
        get() = supportsAudio || !mmprojLocalPath.isNullOrBlank()
}

@Entity(tableName = "conversations")
data class ConversationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String,
    val turnsSinceLastLoreUpdate: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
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
    indices = [Index("conversationId")],
)
data class ChatMessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val conversationId: Long,
    val role: MessageRole,
    val content: String,
    val tokensPerSecond: Double? = null,
    val timeToFirstTokenMs: Long? = null,
    val engineLabel: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val audioPath: String? = null,
    val audioDurationMs: Long = 0L,
    val audioWaveformCsv: String = "",
    val isAudioReply: Boolean = false,
) {
    val hasAudioClip: Boolean
        get() = !audioPath.isNullOrBlank()
}

@Entity(
    tableName = "lorebook_entries",
    indices = [Index("conversationId")],
)
data class LorebookEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val conversationId: Long? = null,
    val title: String,
    val keywords: String,
    val content: String,
    val priority: Int = 5,
    val isPinned: Boolean = false,
    val isEnabled: Boolean = true,
    val updatedAt: Long = System.currentTimeMillis(),
)
