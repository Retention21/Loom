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
import com.example.data.model.PromptTemplatePreset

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

    @TypeConverter fun fromPromptTemplatePreset(value: PromptTemplatePreset): String = value.name
    @TypeConverter fun toPromptTemplatePreset(value: String): PromptTemplatePreset =
        runCatching { PromptTemplatePreset.valueOf(value) }.getOrDefault(PromptTemplatePreset.AUTO)
}

@Database(
    entities = [
        ImportedModelEntity::class,
        ConversationEntity::class,
        ChatMessageEntity::class,
        LorebookEntryEntity::class,
    ],
    version = 4,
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

        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `imported_models_new` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `displayName` TEXT NOT NULL,
                        `uriString` TEXT NOT NULL,
                        `localPath` TEXT,
                        `format` TEXT NOT NULL,
                        `role` TEXT NOT NULL,
                        `fileSizeBytes` INTEGER NOT NULL,
                        `preferredEngine` TEXT NOT NULL,
                        `preferredBackend` TEXT NOT NULL,
                        `isActiveForRole` INTEGER NOT NULL,
                        `addedAt` INTEGER NOT NULL,
                        `lastUsedAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO `imported_models_new` (
                        `id`, `displayName`, `uriString`, `localPath`, `format`, `role`,
                        `fileSizeBytes`, `preferredEngine`, `preferredBackend`,
                        `isActiveForRole`, `addedAt`, `lastUsedAt`
                    )
                    SELECT
                        `id`, `displayName`, `uriString`, `localPath`, `format`, `role`,
                        `fileSizeBytes`, `preferredEngine`, `preferredBackend`,
                        `isActiveForRole`, `addedAt`, `lastUsedAt`
                    FROM `imported_models`
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE `imported_models`")
                db.execSQL("ALTER TABLE `imported_models_new` RENAME TO `imported_models`")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `chat_messages_new` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `conversationId` INTEGER NOT NULL,
                        `role` TEXT NOT NULL,
                        `content` TEXT NOT NULL,
                        `tokensPerSecond` REAL,
                        `timeToFirstTokenMs` INTEGER,
                        `engineLabel` TEXT,
                        `createdAt` INTEGER NOT NULL,
                        FOREIGN KEY(`conversationId`) REFERENCES `conversations`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO `chat_messages_new` (
                        `id`, `conversationId`, `role`, `content`,
                        `tokensPerSecond`, `timeToFirstTokenMs`, `engineLabel`, `createdAt`
                    )
                    SELECT
                        `id`, `conversationId`, `role`, `content`,
                        `tokensPerSecond`, `timeToFirstTokenMs`, `engineLabel`, `createdAt`
                    FROM `chat_messages`
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE `chat_messages`")
                db.execSQL("ALTER TABLE `chat_messages_new` RENAME TO `chat_messages`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_chat_messages_conversationId` ON `chat_messages` (`conversationId`)")
            }
        }

        val MIGRATION_3_4: Migration = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE `imported_models` ADD COLUMN `promptTemplateOverride` TEXT NOT NULL DEFAULT 'AUTO'"
                )
            }
        }

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "pocketlm_db",
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
