package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.ImportedModelEntity
import com.example.data.local.PocketLmRepository
import com.example.data.local.TuningPreferencesStore
import com.example.data.model.FallbackCategory
import com.example.data.model.FallbackNoticeEvent
import com.example.data.model.HardwareBackend
import com.example.data.model.InferenceEngineType
import com.example.data.model.MessageRole
import com.example.data.model.ModelFormat
import com.example.data.model.ModelRole
import com.example.data.model.PromptTemplatePreset
import com.example.ui.components.ComposerBar
import com.example.ui.components.FallbackNoticeBanner
import com.example.ui.theme.PocketLmTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CoreDataAndComposerTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var database: AppDatabase
    private lateinit var repository: PocketLmRepository
    private val tempFiles = mutableListOf<File>()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = PocketLmRepository(
            modelDao = database.modelDao(),
            conversationDao = database.conversationDao(),
            lorebookDao = database.lorebookDao(),
            tuningStore = TuningPreferencesStore(context),
        )
    }

    @After
    fun tearDown() {
        database.close()
        tempFiles.forEach { runCatching { it.delete() } }
    }

    @Test
    fun `repository persists text messages and deletes local model file cleanly`() = runBlocking {
        val modelFile = File(context.cacheDir, "qwen-test-${System.nanoTime()}.gguf").apply {
            writeText("mock-gguf")
        }
        tempFiles += modelFile

        val modelId = repository.addImportedModel(
            ImportedModelEntity(
                displayName = "qwen-test.gguf",
                uriString = "content://test/qwen.gguf",
                localPath = modelFile.absolutePath,
                fileSizeBytes = modelFile.length(),
                format = ModelFormat.GGUF,
                preferredEngine = InferenceEngineType.LLAMA_CPP,
                preferredBackend = HardwareBackend.CPU,
                role = ModelRole.CHAT,
                isActiveForRole = true,
            )
        )
        assertTrue(modelFile.exists())

        val convId = repository.createConversation("Text Chat")
        repository.addMessage(
            conversationId = convId,
            role = MessageRole.USER,
            content = "Hello local model",
        )
        val messages = repository.getMessagesSnapshot(convId)
        assertEquals(1, messages.size)
        assertEquals("Hello local model", messages.first().content)

        repository.deleteConversation(convId)
        assertEquals(0, repository.getMessagesSnapshot(convId).size)

        val savedModel = repository.getModelById(modelId)!!
        repository.deleteModel(savedModel)
        assertNull(repository.getModelById(modelId))
        assertFalse(modelFile.exists())
    }

    @Test
    fun `migration 1 to 2 to 3 to 4 drops legacy audio columns and adds template preset column`() {
        val dbName = "migration_test_${System.nanoTime()}.db"
        val dbFile = context.getDatabasePath(dbName)
        tempFiles += dbFile

        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `imported_models` (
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
                            CREATE TABLE IF NOT EXISTS `conversations` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `title` TEXT NOT NULL,
                                `turnsSinceLastLoreUpdate` INTEGER NOT NULL,
                                `createdAt` INTEGER NOT NULL,
                                `updatedAt` INTEGER NOT NULL
                            )
                            """.trimIndent()
                        )
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `chat_messages` (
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
                            CREATE TABLE IF NOT EXISTS `lorebook_entries` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `conversationId` INTEGER,
                                `title` TEXT NOT NULL,
                                `keywords` TEXT NOT NULL,
                                `content` TEXT NOT NULL,
                                `priority` INTEGER NOT NULL,
                                `isPinned` INTEGER NOT NULL,
                                `isEnabled` INTEGER NOT NULL,
                                `updatedAt` INTEGER NOT NULL
                            )
                            """.trimIndent()
                        )
                        db.execSQL("CREATE INDEX IF NOT EXISTS `index_chat_messages_conversationId` ON `chat_messages` (`conversationId`)")
                        db.execSQL("CREATE INDEX IF NOT EXISTS `index_lorebook_entries_conversationId` ON `lorebook_entries` (`conversationId`)")
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        val db = helper.writableDatabase
        db.execSQL(
            """
            INSERT INTO `imported_models` (`id`, `displayName`, `uriString`, `localPath`, `format`, `role`, `fileSizeBytes`, `preferredEngine`, `preferredBackend`, `isActiveForRole`, `addedAt`, `lastUsedAt`)
            VALUES (1, 'qwen.gguf', 'content://qwen', '/data/qwen.gguf', 'GGUF', 'CHAT', 1234, 'LLAMA_CPP', 'CPU', 1, 100, 200)
            """.trimIndent()
        )
        db.execSQL(
            """
            INSERT INTO `conversations` (`id`, `title`, `turnsSinceLastLoreUpdate`, `createdAt`, `updatedAt`)
            VALUES (10, 'Test Conv', 0, 100, 100)
            """.trimIndent()
        )
        db.execSQL(
            """
            INSERT INTO `chat_messages` (`id`, `conversationId`, `role`, `content`, `tokensPerSecond`, `timeToFirstTokenMs`, `engineLabel`, `createdAt`)
            VALUES (5, 10, 'USER', 'Hello world', NULL, NULL, NULL, 150)
            """.trimIndent()
        )

        AppDatabase.MIGRATION_1_2.migrate(db)
        AppDatabase.MIGRATION_2_3.migrate(db)
        AppDatabase.MIGRATION_3_4.migrate(db)

        db.query("PRAGMA table_info(`imported_models`)").use { cursor ->
            val cols = mutableSetOf<String>()
            while (cursor.moveToNext()) {
                cols += cursor.getString(cursor.getColumnIndexOrThrow("name"))
            }
            assertFalse(cols.contains("supportsAudio"))
            assertFalse(cols.contains("mmprojUriString"))
            assertFalse(cols.contains("mmprojLocalPath"))
            assertFalse(cols.contains("mmprojDisplayName"))
            assertFalse(cols.contains("mmprojFileSizeBytes"))
            assertTrue(cols.contains("preferredEngine"))
            assertTrue(cols.contains("lastUsedAt"))
            assertTrue(cols.contains("promptTemplateOverride"))
        }

        db.query("PRAGMA table_info(`chat_messages`)").use { cursor ->
            val cols = mutableSetOf<String>()
            while (cursor.moveToNext()) {
                cols += cursor.getString(cursor.getColumnIndexOrThrow("name"))
            }
            assertFalse(cols.contains("audioPath"))
            assertFalse(cols.contains("audioDurationMs"))
            assertFalse(cols.contains("audioWaveformCsv"))
            assertFalse(cols.contains("isAudioReply"))
            assertTrue(cols.contains("content"))
        }

        db.query("SELECT `displayName`, `promptTemplateOverride` FROM `imported_models` WHERE `id` = 1").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("qwen.gguf", cursor.getString(0))
            assertEquals("AUTO", cursor.getString(1))
        }
        db.query("SELECT `content` FROM `chat_messages` WHERE `id` = 5").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("Hello world", cursor.getString(0))
        }
        helper.close()

        val roomDb = Room.databaseBuilder(context, AppDatabase::class.java, dbName)
            .addMigrations(
                AppDatabase.MIGRATION_1_2,
                AppDatabase.MIGRATION_2_3,
                AppDatabase.MIGRATION_3_4,
            )
            .allowMainThreadQueries()
            .build()
        runBlocking {
            val msgs = roomDb.conversationDao().getMessagesSnapshot(10L)
            assertEquals(1, msgs.size)
            assertEquals("Hello world", msgs.first().content)
            val model = roomDb.modelDao().getModelById(1L)
            assertEquals(PromptTemplatePreset.AUTO, model?.promptTemplateOverride)
        }
        roomDb.close()
    }

    @Test
    fun `composer bar shows input and send button`() {
        composeTestRule.setContent {
            PocketLmTheme(uiFontSizeSp = 17f) {
                ComposerBar(
                    inputText = "Hello Loom",
                    onInputChange = {},
                    isGenerating = false,
                    isUpdatingLore = false,
                    onSend = {},
                    onStop = {},
                    onTriggerLoreUpdate = {},
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("chat_input").assertIsDisplayed()
        composeTestRule.onNodeWithTag("send_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("composer_lore_update_button").assertIsDisplayed()
    }

    @Test
    fun `fallback notice banner displays when active fallback present`() {
        composeTestRule.setContent {
            PocketLmTheme {
                FallbackNoticeBanner(
                    notices = listOf(
                        FallbackNoticeEvent(
                            category = FallbackCategory.BACKEND,
                            title = "Vulkan -> KleidiAI CPU",
                            detail = "Vulkan unavailable; running on KleidiAI CPU.",
                        )
                    )
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("fallback_status_pill").assertIsDisplayed()
    }
}
