package com.example

import com.example.data.local.ChatMessageEntity
import com.example.data.local.LorebookEntryEntity
import com.example.data.model.MessageRole
import com.example.llm.LorebookEngineHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExampleUnitTest {

    @Test
    fun parseLorebookUpdates_parsesUpsertLinesAndIgnoresNone() {
        val raw = """
            UPSERT | Elena | elena, archivist | Works in the Northern Archive and speaks fluent Elvish.
            - UPSERT | Iron Key | key, vault | Unlocks the lower obsidian gate.
        """.trimIndent()

        val parsed = LorebookEngineHelper.parseLorebookUpdates(raw)
        assertEquals(2, parsed.size)
        assertEquals("Elena", parsed[0].title)
        assertEquals("elena, archivist", parsed[0].keywords)
        assertTrue(parsed[0].content.contains("Northern Archive"))

        assertTrue(LorebookEngineHelper.parseLorebookUpdates("NONE").isEmpty())
    }

    @Test
    fun buildMatchingLoreContext_enforcesBudgetAndKeywordTriggers() {
        val entries = listOf(
            LorebookEntryEntity(
                id = 1L,
                title = "Pinned World Rule",
                keywords = "",
                content = "Magic drains stamina quickly.",
                priority = 10,
                isPinned = true,
            ),
            LorebookEntryEntity(
                id = 2L,
                title = "Silver Tower",
                keywords = "tower, spire",
                content = "Located north of the frozen river.",
                priority = 5,
            ),
            LorebookEntryEntity(
                id = 3L,
                title = "Unrelated Entry",
                keywords = "dragon",
                content = "Sleeps beneath the volcano.",
                priority = 5,
            ),
        )
        val recent = listOf(
            ChatMessageEntity(
                id = 1L,
                conversationId = 1L,
                role = MessageRole.USER,
                content = "Let us head toward the spire.",
            )
        )

        val lore = LorebookEngineHelper.buildMatchingLoreContext(
            entries = entries,
            recentMessages = recent,
            currentUserPrompt = "How far is it?",
            tokenBudget = 128,
        )
        assertTrue(lore.contains("Pinned World Rule"))
        assertTrue(lore.contains("Silver Tower"))
        assertFalse(lore.contains("Unrelated Entry"))
    }

    @Test
    fun explicitLoreUpdateCommand_detectsTriggers() {
        assertTrue(LorebookEngineHelper.isExplicitLoreUpdateCommand("/lore update"))
        assertTrue(LorebookEngineHelper.isExplicitLoreUpdateCommand("Please update lorebook now"))
        assertFalse(LorebookEngineHelper.isExplicitLoreUpdateCommand("Tell me a joke"))
    }

    @Test
    fun tuningDefaults_setFiftyTurnLorebookAndAdaptiveRefresh() {
        val defaults = com.example.data.model.InferenceTuningConfig()
        assertEquals(50, defaults.lorebookAutoIntervalN)
        assertTrue(defaults.adaptiveHighRefreshRate)
        assertTrue(defaults.showTelemetryStrip)
    }

    @Test
    fun verifyGgufFileMagic_validatesHeaderBytes() {
        val valid = java.io.File.createTempFile("valid_", ".gguf")
        val invalid = java.io.File.createTempFile("invalid_", ".gguf")
        try {
            valid.writeBytes(byteArrayOf(0x47, 0x47, 0x55, 0x46, 0x03, 0x00))
            invalid.writeBytes(byteArrayOf(0x3C, 0x68, 0x74, 0x6D)) // "<htm"
            assertTrue(com.example.llm.ModelStorageHelper.verifyGgufFileMagic(valid.absolutePath))
            assertFalse(com.example.llm.ModelStorageHelper.verifyGgufFileMagic(invalid.absolutePath))
        } finally {
            valid.delete()
            invalid.delete()
        }
    }
}
