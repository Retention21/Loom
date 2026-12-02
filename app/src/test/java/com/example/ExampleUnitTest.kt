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
    fun tuningDefaults_setFiftyTurnLorebookAndEdgeGalleryDefaults() {
        val defaults = com.example.data.model.InferenceTuningConfig()
        assertEquals(50, defaults.lorebookAutoIntervalN)
        assertTrue(defaults.adaptiveHighRefreshRate)
        assertTrue(defaults.showTelemetryStrip)
        assertFalse(defaults.halfKvCache)
        assertFalse(defaults.useFp16Activations)
        assertTrue(defaults.enableYnnpack)
        assertTrue(defaults.litertAutoCpuThreads)
        assertEquals(2048, defaults.effectiveContextLength(2048))
        val halved = defaults.copy(halfKvCache = true)
        assertEquals(1024, halved.effectiveContextLength(2048))
        assertEquals(512, halved.effectiveContextLength(512))
    }

    @Test
    fun oldMaliGpuDetection_matchesEdgeGalleryHeuristics() {
        // Older Tensor / Mali / Exynos -> true
        assertTrue(
            com.example.llm.LiteRtGpuEnvironment.isOldMaliGpu(
                hardware = "gs201",
                board = "cheetah",
                socModel = "Tensor G2 Mali-G710",
                model = "Pixel 7 Pro",
            )
        )
        assertTrue(
            com.example.llm.LiteRtGpuEnvironment.isOldMaliGpu(
                hardware = "exynos2200",
                board = "s5e9925",
                socModel = "Exynos 2200",
                model = "SM-S908B",
            )
        )
        // Pixel 9+ / Tensor G4+ / Snapdragon -> false
        assertFalse(
            com.example.llm.LiteRtGpuEnvironment.isOldMaliGpu(
                hardware = "zumapro",
                board = "komodo",
                socModel = "Tensor G4 Mali-G715",
                model = "Pixel 9 Pro",
            )
        )
        assertFalse(
            com.example.llm.LiteRtGpuEnvironment.isOldMaliGpu(
                hardware = "qcom",
                board = "pineapple",
                socModel = "SM8650",
                model = "Galaxy S24 Ultra",
            )
        )
    }

    @Test
    fun computePureDecodeTps_excludesPrefillTime() {
        // 11 chunks emitted over 1.0s after first token -> (11 - 1) / 1.0 = 10.0 tok/s
        val tps = com.example.llm.InferenceCoordinator.computePureDecodeTps(
            chunkCount = 11,
            firstTokenEpochMs = 5000L,
            nowMs = 6000L,
        )
        assertEquals(10.0, tps, 0.01)
        assertEquals(
            0.0,
            com.example.llm.InferenceCoordinator.computePureDecodeTps(1, 5000L, 6000L),
            0.001,
        )
    }

    @Test
    fun cpuTopologyHelper_excludesEfficiencyCoresFromBigCoreCount() {
        // 1+3+4 SoC: 4 little cores @ 1.8GHz, 3 big @ 2.8GHz, 1 prime @ 3.3GHz -> 4 big cores
        val profile134 = com.example.llm.CpuTopologyHelper.computeBigCoreProfile(
            listOf(1800000, 1800000, 1800000, 1800000, 2800000, 2800000, 2800000, 3300000)
        )
        assertTrue(profile134.hasHeterogeneousClusters)
        assertEquals(8, profile134.totalCores)
        assertEquals(4, profile134.bigCoreCount)
        assertEquals(3300, profile134.maxBigFreqMhz)

        // 2+6 SoC: 6 little @ 2.0GHz, 2 big @ 3.0GHz -> 2 big cores
        val profile26 = com.example.llm.CpuTopologyHelper.computeBigCoreProfile(
            listOf(2000000, 2000000, 2000000, 2000000, 2000000, 2000000, 3000000, 3000000)
        )
        assertEquals(2, profile26.bigCoreCount)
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

    @Test
    fun cpuUnimplementedDetector_matchesLiteRtCompiledModelFailure() {
        val stack = "Failed to create engine: UNIMPLEMENTED: ERROR: [third_party/odml/litert_lm/runtime/executor/llm_litert_compiled_model_executor_factory.cc:286] - ERROR: [third_party/odml/litert_lm/runtime/executor/llm_litert_compiled_model_executor.cc:2702] -> ERROR: [./third_party/odml/litert/litert/cc/litert_compiled_model.h:2090]"
        assertTrue(com.example.llm.LiteRtGpuEnvironment.isCpuUnimplementedError(stack))
        assertFalse(com.example.llm.LiteRtGpuEnvironment.isCpuUnimplementedError("Out of memory"))
        assertFalse(com.example.llm.LiteRtGpuEnvironment.isCpuUnimplementedError(null))
    }

    @Test
    fun llamaIncrementalDelta_extractsOnlySuffixWhenPrefixMatches() {
        val evaluated = "<|im_start|>system\nSys<|im_end|>\n<|im_start|>user\nHi<|im_end|>\n<|im_start|>assistant\nHello!"
        val nextFull = evaluated + "<|im_end|>\n<|im_start|>user\nNext<|im_end|>\n<|im_start|>assistant\n"
        val delta = com.example.llm.LlamaPromptContinuationHelper.extractIncrementalDelta(
            previousPromptPlusReply = evaluated,
            newFullPrompt = nextFull,
        )
        assertEquals("<|im_end|>\n<|im_start|>user\nNext<|im_end|>\n<|im_start|>assistant\n", delta)

        // Different prefix or system prompt change triggers full reset (null delta)
        val diverged = "<|im_start|>system\nChanged<|im_end|>\n<|im_start|>user\nNext<|im_end|>\n<|im_start|>assistant\n"
        assertEquals(
            null,
            com.example.llm.LlamaPromptContinuationHelper.extractIncrementalDelta(
                previousPromptPlusReply = evaluated,
                newFullPrompt = diverged,
            ),
        )
    }
}
