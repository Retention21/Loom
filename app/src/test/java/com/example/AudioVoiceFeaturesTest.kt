package com.example

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.audio.SentenceSpeechBuffer
import com.example.audio.WavFormatHelper
import com.example.data.local.AppDatabase
import com.example.data.local.ImportedModelEntity
import com.example.data.local.PocketLmRepository
import com.example.data.local.TuningPreferencesStore
import com.example.data.model.HardwareBackend
import com.example.data.model.InferenceEngineType
import com.example.data.model.MessageRole
import com.example.data.model.ModelFormat
import com.example.data.model.ModelRole
import com.example.llm.ModelStorageHelper
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import com.example.ui.components.ComposerBar
import com.example.ui.ComposerVoiceState
import com.example.ui.theme.PocketLmTheme
import org.junit.Rule
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AudioVoiceFeaturesTest {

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
    fun `wav header duration and waveform extraction roundtrip accurately`() {
        val wavFile = File(context.cacheDir, "test_voice_${System.nanoTime()}.wav")
        tempFiles += wavFile

        // 1 second of 16kHz 16-bit mono PCM = 32,000 bytes
        val sampleCount = 16_000
        val pcmBytes = ByteArray(sampleCount * 2)
        val bb = ByteBuffer.wrap(pcmBytes).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until sampleCount) {
            val amplitude = if (i < sampleCount / 2) 12_000 else 3_000
            val signed = if (i % 2 == 0) amplitude else -amplitude
            bb.putShort(signed.toShort())
        }

        val header = WavFormatHelper.buildWavHeaderBytes(pcmBytes.size.toLong())
        assertEquals(44, header.size)
        assertEquals('R'.code.toByte(), header[0])
        assertEquals('W'.code.toByte(), header[8])

        FileOutputStream(wavFile).use { out ->
            out.write(header)
            out.write(pcmBytes)
        }

        val durationMs = WavFormatHelper.readWavDurationMs(wavFile.absolutePath)
        assertEquals(1000L, durationMs)

        val csv = WavFormatHelper.extractWaveformCsvFromWav(wavFile.absolutePath, barCount = 12)
        val bars = WavFormatHelper.parseWaveformCsv(csv, targetBars = 12)
        assertEquals(12, bars.size)
        assertTrue(bars.first() > bars.last())
    }

    @Test
    fun `cleanTextForSpeech strips thinking tags code blocks and markdown`() {
        val raw = """
            <think>Internal scratchpad reasoning</think>
            Hello **world**! Check [this link](https://example.com) and `inline_code`.
            ```kotlin
            println("hidden")
            ```
            Done.
        """.trimIndent()

        val cleaned = WavFormatHelper.cleanTextForSpeech(raw)
        assertFalse(cleaned.contains("scratchpad"))
        assertFalse(cleaned.contains("hidden"))
        assertFalse(cleaned.contains("**"))
        assertTrue(cleaned.contains("Hello world !"))
        assertTrue(cleaned.contains("Check this link"))
        assertTrue(cleaned.contains("code block omitted."))
        assertTrue(cleaned.endsWith("Done."))
    }

    @Test
    fun `sentence speech buffer splits sentences incrementally and flushes remainder`() {
        val buffer = SentenceSpeechBuffer()
        val firstChunks = buffer.append("First sentence. Second ")
        assertEquals(listOf("First sentence."), firstChunks)

        val secondChunks = buffer.append("sentence! Tail clause")
        assertEquals(listOf("Second sentence!"), secondChunks)

        assertEquals("Tail clause", buffer.flush())
        assertNull(buffer.flush())
    }

    @Test
    fun `audio model auto detection applies strictly to LiteRT-LM filenames`() {
        assertTrue(ModelStorageHelper.detectAudioCapableName("gemma-3n-E2B-it-int4.litertlm", ModelFormat.LITERT_LM))
        assertTrue(ModelStorageHelper.detectAudioCapableName("qwen-omni-audio.task", ModelFormat.LITERT_LM))
        assertFalse(ModelStorageHelper.detectAudioCapableName("gemma-3-1b-it.litertlm", ModelFormat.LITERT_LM))
        // GGUF audio requires explicit mmproj attachment rather than filename guessing
        assertFalse(ModelStorageHelper.detectAudioCapableName("gemma-3n-Q4_K_M.gguf", ModelFormat.GGUF))
        assertFalse(ModelStorageHelper.detectAudioCapableName("qwen2-audio.gguf", ModelFormat.GGUF))
    }

    @Test
    fun `repository attaches detaches mmproj and cleans up wav files on chat deletion`() = runBlocking {
        val modelId = repository.addImportedModel(
            ImportedModelEntity(
                displayName = "qwen-test.gguf",
                uriString = "content://test/qwen.gguf",
                localPath = null,
                fileSizeBytes = 1024L,
                format = ModelFormat.GGUF,
                preferredEngine = InferenceEngineType.LLAMA_CPP,
                preferredBackend = HardwareBackend.CPU,
                role = ModelRole.CHAT,
                isActiveForRole = true,
            )
        )

        val mmprojFile = File(context.cacheDir, "mmproj-audio-${System.nanoTime()}.gguf").apply {
            writeText("mock-mmproj")
        }
        tempFiles += mmprojFile

        repository.attachMmproj(
            modelId = modelId,
            uriString = "content://test/mmproj.gguf",
            localPath = mmprojFile.absolutePath,
            displayName = "mmproj-audio.gguf",
            fileSizeBytes = mmprojFile.length(),
        )
        val attached = repository.getModelById(modelId)!!
        assertEquals(mmprojFile.absolutePath, attached.mmprojLocalPath)
        assertEquals("mmproj-audio.gguf", attached.mmprojDisplayName)

        repository.detachMmproj(modelId)
        val detached = repository.getModelById(modelId)!!
        assertNull(detached.mmprojLocalPath)
        assertNull(detached.mmprojDisplayName)
        assertFalse(mmprojFile.exists())

        val wavFile = File(context.cacheDir, "msg_audio_${System.nanoTime()}.wav").apply {
            writeBytes(WavFormatHelper.buildWavHeaderBytes(0L))
        }
        tempFiles += wavFile

        val convId = repository.createConversation("Voice Chat")
        repository.addMessage(
            conversationId = convId,
            role = MessageRole.USER,
            content = "(Voice message)",
            audioPath = wavFile.absolutePath,
            audioDurationMs = 1200L,
            audioWaveformCsv = "0.2,0.8,0.4",
            isAudioReply = false,
        )
        assertEquals(1, repository.getMessagesSnapshot(convId).size)
        assertTrue(wavFile.exists())

        repository.deleteConversation(convId)
        assertFalse(wavFile.exists())
        assertEquals(0, repository.getMessagesSnapshot(convId).size)
    }

    @Test
    fun `migration 1 to 2 adds mmproj and audio columns cleanly`() {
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
                                `fileSizeBytes` INTEGER NOT NULL,
                                `format` TEXT NOT NULL,
                                `engineType` TEXT NOT NULL,
                                `preferredBackend` TEXT NOT NULL,
                                `role` TEXT NOT NULL,
                                `isActiveForRole` INTEGER NOT NULL,
                                `addedAt` INTEGER NOT NULL
                            )
                            """.trimIndent()
                        )
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `conversations` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `title` TEXT NOT NULL,
                                `createdAt` INTEGER NOT NULL,
                                `updatedAt` INTEGER NOT NULL,
                                `turnCountSinceLastAnalysis` INTEGER NOT NULL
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
                                `createdAt` INTEGER NOT NULL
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
                                `isEnabled` INTEGER NOT NULL,
                                `updatedAt` INTEGER NOT NULL
                            )
                            """.trimIndent()
                        )
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        val v1Db = helper.writableDatabase
        AppDatabase.MIGRATION_1_2.migrate(v1Db)

        v1Db.query("PRAGMA table_info(`imported_models`)").use { cursor ->
            val cols = mutableSetOf<String>()
            while (cursor.moveToNext()) {
                cols += cursor.getString(cursor.getColumnIndexOrThrow("name"))
            }
            assertTrue(cols.contains("supportsAudio"))
            assertTrue(cols.contains("mmprojLocalPath"))
            assertTrue(cols.contains("mmprojDisplayName"))
        }
        v1Db.query("PRAGMA table_info(`chat_messages`)").use { cursor ->
            val cols = mutableSetOf<String>()
            while (cursor.moveToNext()) {
                cols += cursor.getString(cursor.getColumnIndexOrThrow("name"))
            }
            assertTrue(cols.contains("audioPath"))
            assertTrue(cols.contains("audioDurationMs"))
            assertTrue(cols.contains("audioWaveformCsv"))
            assertTrue(cols.contains("isAudioReply"))
        }
        helper.close()
    }

    @Test
    fun `composer recording bar stays visible across rapid waveform updates`() {
        var voiceState by mutableStateOf<ComposerVoiceState>(ComposerVoiceState.Idle)
        composeTestRule.setContent {
            PocketLmTheme(uiFontSizeSp = 17f) {
                ComposerBar(
                    inputText = "",
                    onInputChange = {},
                    isGenerating = false,
                    isUpdatingLore = false,
                    activeModelSupportsAudio = true,
                    voiceState = voiceState,
                    onSend = {},
                    onStop = {},
                    onTriggerLoreUpdate = {},
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.mainClock.autoAdvance = false
        voiceState = ComposerVoiceState.Recording(
            liveRms = 0.25f,
            waveformBars = listOf(0.2f, 0.4f, 0.6f),
            elapsedMs = 400L,
        )
        // Complete the initial Idle -> Recording transition once
        composeTestRule.mainClock.advanceTimeBy(400L)
        composeTestRule.waitForIdle()

        // Simulate rapid ~50ms AudioRecord chunk emissions; AnimatedContent must NOT restart fade-in
        val chunks = listOf(
            listOf(0.2f, 0.5f, 0.7f, 0.3f) to 850L,
            listOf(0.5f, 0.7f, 0.3f, 0.8f) to 910L,
            listOf(0.7f, 0.3f, 0.8f, 0.6f) to 970L,
            listOf(0.3f, 0.8f, 0.6f, 0.9f) to 1050L,
        )
        for ((bars, elapsed) in chunks) {
            voiceState = ComposerVoiceState.Recording(
                liveRms = bars.last(),
                waveformBars = bars,
                elapsedMs = elapsed,
            )
            composeTestRule.mainClock.advanceTimeBy(50L)
            composeTestRule.onNodeWithTag("discard_recording_button").assertIsDisplayed()
            composeTestRule.onNodeWithTag("recording_waveform").assertIsDisplayed()
            composeTestRule.onNodeWithTag("stop_recording_button").assertIsDisplayed()
        }
        composeTestRule.onNodeWithText("0:01").assertIsDisplayed()
    }
}
