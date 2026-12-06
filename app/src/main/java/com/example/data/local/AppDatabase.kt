package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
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
    version = 2,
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

        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE imported_models ADD COLUMN supportsAudio INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE imported_models ADD COLUMN mmprojUriString TEXT")
                db.execSQL("ALTER TABLE imported_models ADD COLUMN mmprojLocalPath TEXT")
                db.execSQL("ALTER TABLE imported_models ADD COLUMN mmprojDisplayName TEXT")
                db.execSQL("ALTER TABLE imported_models ADD COLUMN mmprojFileSizeBytes INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE chat_messages ADD COLUMN audioPath TEXT")
                db.execSQL("ALTER TABLE chat_messages ADD COLUMN audioDurationMs INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE chat_messages ADD COLUMN audioWaveformCsv TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE chat_messages ADD COLUMN isAudioReply INTEGER NOT NULL DEFAULT 0")
            }
        }

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "pocketlm_db",
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
