package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import com.example.data.model.HardwareBackend
import com.example.data.model.InferenceEngineType
import com.example.data.model.MessageRole
import com.example.data.model.ModelFormat
import com.example.data.model.ModelRole

class PocketLmConverters {
    @TypeConverter fun fromModelFormat(value: ModelFormat): String = value.name
    @TypeConverter fun toModelFormat(value: String): ModelFormat = ModelFormat.valueOf(value)

    @TypeConverter fun fromEngineType(value: InferenceEngineType): String = value.name
    @TypeConverter fun toEngineType(value: String): InferenceEngineType = InferenceEngineType.valueOf(value)

    @TypeConverter fun fromHardwareBackend(value: HardwareBackend): String = value.name
    @TypeConverter fun toHardwareBackend(value: String): HardwareBackend = HardwareBackend.valueOf(value)

    @TypeConverter fun fromModelRole(value: ModelRole): String = value.name
    @TypeConverter fun toModelRole(value: String): ModelRole =
        runCatching { ModelRole.valueOf(value) }.getOrDefault(ModelRole.CHAT)

    @TypeConverter fun fromMessageRole(value: MessageRole): String = value.name
    @TypeConverter fun toMessageRole(value: String): MessageRole = MessageRole.valueOf(value)
}

@Database(
    entities = [
        ImportedModelEntity::class,
        ConversationEntity::class,
        ChatMessageEntity::class,
        LorebookEntryEntity::class,
    ],
    version = 1,
    exportSchema = false,
)
@TypeConverters(PocketLmConverters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun modelDao(): ModelDao
    abstract fun conversationDao(): ConversationDao
    abstract fun lorebookDao(): LorebookDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "pocketlm_db",
                ).build().also { INSTANCE = it }
            }
        }
    }
}
