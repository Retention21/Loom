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
    fun tuningDefaults_setFiftyTurnLorebookAndPreserveFullContextUnderHalfKv() {
        val defaults = com.example.data.model.InferenceTuningConfig()
        assertEquals(50, defaults.lorebookAutoIntervalN)
        assertTrue(defaults.showTelemetryStrip)
        assertFalse(defaults.halfKvCache)
        assertFalse(defaults.useFp16Activations)
        assertEquals(700, defaults.lineDisplayDurationMs)
        assertTrue(defaults.isSweepEffectivelyEnabled)
        assertTrue(defaults.derivedWordSweepDurationMs in 90..650)
        assertEquals(16f, defaults.chatFontSizeSp, 0.01f)
        assertEquals(1.5f, defaults.chatLineSpacingMultiplier, 0.01f)
        assertEquals(14f, defaults.uiFontSizeSp, 0.01f)
        val scaledTypo = com.example.ui.theme.scaledLoomTypography(
            uiFontSizeSp = 18f,
        )
        assertEquals(18f, scaledTypo.bodyMedium.fontSize.value, 0.05f)
        assertFalse(defaults.copy(lineDisplayDurationMs = 0).isSweepEffectivelyEnabled)
        assertTrue(defaults.copy(lineDisplayDurationMs = 0).isLinePacingUnthrottled)
        assertEquals(0, defaults.copy(lineDisplayDurationMs = 0).derivedWordSweepDurationMs)
        assertEquals(2048, defaults.effectiveContextLength(2048))
        val halved = defaults.copy(halfKvCache = true)
        assertEquals(2048, halved.effectiveContextLength(2048))
        assertEquals(512, halved.effectiveContextLength(512))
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

    @Test
    fun contextRamPredictor_gradesLightMidHeavyAndAppliesHalfKv() {
        val light = com.example.llm.ContextRamPredictor.predict(
            requestedContext = 2048,
            halfKvCache = false,
            activeModelSizeBytes = 1_500L * 1024L * 1024L,
            totalDeviceRamMb = 12_288L,
            availableDeviceRamMb = 6_144L,
        )
        assertEquals(com.example.llm.RamRiskLevel.LIGHT, light.riskLevel)

        val heavy16k = com.example.llm.ContextRamPredictor.predict(
            requestedContext = 16384,
            halfKvCache = false,
            activeModelSizeBytes = 4_200L * 1024L * 1024L,
            totalDeviceRamMb = 8_192L,
            availableDeviceRamMb = 4_096L,
        )
        assertEquals(com.example.llm.RamRiskLevel.HEAVY, heavy16k.riskLevel)

        val halved = com.example.llm.ContextRamPredictor.predict(
            requestedContext = 16384,
            halfKvCache = true,
            activeModelSizeBytes = 4_200L * 1024L * 1024L,
            totalDeviceRamMb = 8_192L,
            availableDeviceRamMb = 4_096L,
        )
        assertTrue(halved.kvCacheMb < heavy16k.kvCacheMb)
        assertEquals(16384, halved.effectiveKvTokens)
        assertTrue(com.example.llm.ContextRamPredictor.SUPPORTED_CONTEXT_LENGTHS.contains(16384))
    }

    @Test
    fun thoughtParser_extractsAndStripsThinkBlocksCleanly() {
        val raw = "<think>First verify constraints.\nStep 2.</think>\nFinal concise answer."
        val parsed = com.example.llm.ThoughtParser.parse(raw)
        assertEquals("First verify constraints.\nStep 2.", parsed.thoughtProcess)
        assertEquals("Final concise answer.", parsed.visibleContent)
        assertFalse(parsed.isThinkingInProgress)

        val streamingOpen = "<think>Still reasoning..."
        val streamingParsed = com.example.llm.ThoughtParser.parse(streamingOpen)
        assertTrue(streamingParsed.isThinkingInProgress)
        assertEquals("Still reasoning...", streamingParsed.thoughtProcess)
        assertEquals("", streamingParsed.visibleContent)

        assertEquals("Final concise answer.", com.example.llm.ThoughtParser.stripThinkingTags(raw))
    }

    @Test
    fun customSeedColorPalette_parsesHexAndRoundTripsHsv() {
        val parsed = com.example.ui.theme.CustomSeedColorPalette.parseHexColorOrNull("#3B6AE8")
        assertTrue(parsed != null)
        assertEquals("#3B6AE8", com.example.ui.theme.CustomSeedColorPalette.formatHex(parsed!!))
        assertEquals(null, com.example.ui.theme.CustomSeedColorPalette.parseHexColorOrNull("XYZ123"))
        val hsv = com.example.ui.theme.CustomSeedColorPalette.rgbToHsv(parsed)
        val reconstructed = com.example.ui.theme.CustomSeedColorPalette.hsvToColor(hsv[0], hsv[1], hsv[2])
        assertEquals("#3B6AE8", com.example.ui.theme.CustomSeedColorPalette.formatHex(reconstructed))
    }

    @Test
    fun socCapabilityDetector_parsesCpuInfoArmFlags() {
        val sample = """
            processor : 0
            BogoMIPS  : 48.00
            Features  : fp asimd evtstrm aes pmull sha1 sha2 crc32 atomics fphp asimdhp cpuid asimdrdm jscvt fcma lrcpc dcpop sha3 sm3 sm4 asimddp sha512 sve asimdfhm dit uscat ilrcpc flagm ssbs sb paca pacg dgh bti i8mm bf16 rng
        """.trimIndent()
        val parsed = com.example.llm.SocCapabilityDetector.parseCpuInfoFeatures(sample)
        assertTrue(parsed.supportsDotProd)
        assertTrue(parsed.supportsI8mm)
        assertTrue(parsed.supportsSve)
        assertTrue(parsed.supportsFp16)
        assertFalse(parsed.supportsSme)
    }

    @Test
    fun streamPacerHelper_splitsLongChunksWithoutDroppingCharacters() {
        val raw = "Hello world from local KleidiAI!"
        val pieces = com.example.llm.StreamPacerHelper.splitForSmoothPacing(raw)
        assertEquals(raw, pieces.joinToString(""))
        assertTrue(pieces.size >= 4)
        assertEquals(listOf("Hi "), com.example.llm.StreamPacerHelper.splitForSmoothPacing("Hi "))
    }

    @Test
    fun nonThinkingPromptEnforcer_closesDanglingThinkOrInjectsEmptyThinkBlock() {
        val dangling = "<|im_start|>assistant\n<think>\n"
        assertEquals(
            "<|im_start|>assistant\n<think>\n</think>\n",
            com.example.llm.NonThinkingPromptEnforcer.enforceNoThinkingPrefill(
                prompt = dangling,
                modelDisplayName = "Qwen3-1.7B.gguf",
                supportsThinkingTemplate = true,
                enableThinking = false,
            ),
        )

        val lfmOpen = "<|im_start|>assistant\n"
        assertEquals(
            "<|im_start|>assistant\n<think>\n</think>\n",
            com.example.llm.NonThinkingPromptEnforcer.enforceNoThinkingPrefill(
                prompt = lfmOpen,
                modelDisplayName = "LFM3-1.7B-QAD-Q4_K_M.gguf",
                supportsThinkingTemplate = false,
                enableThinking = false,
            ),
        )

        // When Thinking Mode is enabled, prompt remains untouched
        assertEquals(
            dangling,
            com.example.llm.NonThinkingPromptEnforcer.enforceNoThinkingPrefill(
                prompt = dangling,
                modelDisplayName = "LFM3-1.7B-QAD-Q4_K_M.gguf",
                supportsThinkingTemplate = true,
                enableThinking = true,
            ),
        )
    }

    @Test
    fun thoughtStreamFilter_dropsHiddenThinkChunksWithoutBufferingVisibleReply() {
        val filter = com.example.llm.ThoughtStreamFilter()
        val chunks = listOf("<thi", "nk>internal", " chain</th", "ink>\n\n2 * 7 ", "= 14.")
        val visible = buildString {
            chunks.forEach { append(filter.accept(it)) }
            append(filter.flush())
        }
        assertEquals("2 * 7 = 14.", visible)
    }

    @Test
    fun inferenceCoordinator_detectsKleidiaiReloadMismatchOnlyForGguf() {
        val gguf = com.example.data.local.ImportedModelEntity(
            id = 1L,
            displayName = "LFM3.gguf",
            uriString = "content://test/lfm3",
            localPath = null,
            format = com.example.data.model.ModelFormat.GGUF,
            role = com.example.data.model.ModelRole.CHAT,
            fileSizeBytes = 1000L,
            preferredEngine = com.example.data.model.InferenceEngineType.LLAMA_CPP,
            preferredBackend = com.example.data.model.HardwareBackend.CPU,
            isActiveForRole = true,
        )
        assertTrue(
            com.example.llm.InferenceCoordinator.requiresKleidiaiReload(
                loadedModel = gguf,
                loadedWithKleidiai = false,
                tuningEnableKleidiai = true,
            )
        )
        assertFalse(
            com.example.llm.InferenceCoordinator.requiresKleidiaiReload(
                loadedModel = gguf,
                loadedWithKleidiai = true,
                tuningEnableKleidiai = true,
            )
        )
    }

    @Test
    fun streamPacerHelper_emitsFirstTokenAndScalesLineDurationInterval() = kotlinx.coroutines.test.runTest {
        assertEquals(0L, com.example.llm.StreamPacerHelper.computeWordIntervalMs(0))
        val slowInterval = com.example.llm.StreamPacerHelper.computeWordIntervalMs(5000)
        val defaultInterval = com.example.llm.StreamPacerHelper.computeWordIntervalMs(700)
        assertTrue(slowInterval > defaultInterval)

        val upstream = kotlinx.coroutines.flow.flow {
            emit("First")
            kotlinx.coroutines.delay(50)
            emit(" second")
        }
        val collected = mutableListOf<String>()
        com.example.llm.StreamPacerHelper.pace(
            upstream = upstream,
            lineDisplayDurationMs = 700,
        ).collect { collected.add(it) }
        assertEquals("First second", collected.joinToString(""))
    }

    @Test
    fun technicalLogManager_recordsAndFiltersByCategoryAndLevel() {
        com.example.llm.TechnicalLogManager.clear()
        assertTrue(com.example.llm.TechnicalLogManager.logs.value.isEmpty())

        com.example.llm.TechnicalLogManager.info(
            category = com.example.llm.TechnicalLogCategory.NATIVE,
            tag = "KleidiAI",
            message = "NDK bridge loaded successfully",
            details = "ABI: arm64-v8a",
        )
        com.example.llm.TechnicalLogManager.info(
            category = com.example.llm.TechnicalLogCategory.INFERENCE,
            tag = "llama.cpp",
            message = "Model loaded with custom NDK KleidiAI runtime",
        )
        com.example.llm.TechnicalLogManager.warn(
            category = com.example.llm.TechnicalLogCategory.STORAGE,
            tag = "MMAP",
            message = "Zero-copy FD mmap failed; staged to private storage",
        )
        com.example.llm.TechnicalLogManager.error(
            category = com.example.llm.TechnicalLogCategory.NATIVE,
            tag = "KleidiAI",
            message = "nativeLoadModel rc=-1",
            details = "OutOfMemory allocating KV cache",
        )

        val entries = com.example.llm.TechnicalLogManager.logs.value
        assertEquals(4, entries.size)

        val nativeEntries = entries.filter { it.category == com.example.llm.TechnicalLogCategory.NATIVE }
        assertEquals(2, nativeEntries.size)

        val errorEntries = entries.filter { it.level == com.example.llm.TechnicalLogLevel.ERROR }
        assertEquals(1, errorEntries.size)
        assertEquals("nativeLoadModel rc=-1", errorEntries[0].message)
        assertEquals("OutOfMemory allocating KV cache", errorEntries[0].details)

        val plainExportAll = com.example.llm.TechnicalLogManager.exportPlainText(com.example.llm.TechnicalLogCategory.ALL)
        assertTrue(plainExportAll.contains("=== Loom Technical Runtime Log ==="))
        assertTrue(plainExportAll.contains("[INF] [KleidiAI] NDK bridge loaded successfully"))
        assertTrue(plainExportAll.contains("Details: ABI: arm64-v8a"))
        assertTrue(plainExportAll.contains("[ERR] [KleidiAI] nativeLoadModel rc=-1"))

        val plainExportStorage = com.example.llm.TechnicalLogManager.exportPlainText(com.example.llm.TechnicalLogCategory.STORAGE)
        assertTrue(plainExportStorage.contains("Zero-copy FD mmap failed"))
        assertFalse(plainExportStorage.contains("NDK bridge loaded successfully"))
    }

    @Test
    fun technicalLogManager_enforcesCapacityLimitAndClears() {
        com.example.llm.TechnicalLogManager.clear()
        for (i in 1..550) {
            com.example.llm.TechnicalLogManager.info(
                category = com.example.llm.TechnicalLogCategory.INFERENCE,
                tag = "Test",
                message = "Log item $i",
            )
        }

        val entries = com.example.llm.TechnicalLogManager.logs.value
        assertEquals(500, entries.size)
        // Earliest retained entry should be item 51 (1..50 dropped)
        assertEquals("Log item 51", entries.first().message)
        assertEquals("Log item 550", entries.last().message)

        com.example.llm.TechnicalLogManager.clear()
        assertTrue(com.example.llm.TechnicalLogManager.logs.value.isEmpty())
        assertEquals("No technical log entries recorded.", com.example.llm.TechnicalLogManager.exportPlainText())
    }

    @Test
    fun thoughtParser_stripsToolAndFunctionCallsCleanly() {
        val rawWithToolCall = "Here is the response.<tool_call><function=bash><parameter=answer>Test</parameter></function></tool_call> Enjoy!"
        val parsed = com.example.llm.ThoughtParser.parse(rawWithToolCall)
        assertEquals("Here is the response. Enjoy!", parsed.visibleContent)

        val rawWithDanglingClose = "Hello </function> world"
        val parsedDangling = com.example.llm.ThoughtParser.parse(rawWithDanglingClose)
        assertEquals("Hello  world", parsedDangling.visibleContent)

        val rawWithUnclosedOpen = "Hello <function=bash> secret args"
        assertEquals("Hello", com.example.llm.ThoughtParser.parse(rawWithUnclosedOpen).visibleContent)

        val unclosedToolCall = "Done.<tool_call><function=search><parameter=q>hello world"
        assertEquals("Done.", com.example.llm.ThoughtParser.parse(unclosedToolCall).visibleContent)
    }

    @Test
    fun thoughtStreamFilter_stripsNestedToolCallsWhilePreservingMathInequalities() {
        val filter = com.example.llm.ThoughtStreamFilter()
        val chunks = listOf(
            "Check: 2 < 5 ",
            "is true.<to",
            "ol_call>\n<func",
            "tion=bash>\n<parameter=answer>secret</pa",
            "rameter>\n</function>\n</tool_call>",
            " Done.",
        )
        val visible = buildString {
            chunks.forEach { append(filter.accept(it)) }
            append(filter.flush())
        }
        assertEquals("Check: 2 < 5 is true. Done.", visible)
    }

    @Test
    fun markdownAnnotator_parsesBoldItalicAndCodeSpans() {
        val annotated = com.example.util.MarkdownAnnotator.toAnnotatedString(
            "This is **bold**, *italic*, ***both***, ~~old~~, `code`, my_var_name, and [Loom](https://example.com)."
        )
        assertTrue(annotated.text.contains("This is bold, italic, both, old, code, my_var_name, and Loom."))
        assertFalse(annotated.text.contains("**"))
        assertFalse(annotated.text.contains("~~"))
        assertTrue(annotated.spanStyles.size >= 5)
    }

    @Test
    fun markdownBlockParser_parsesHeadingsListsQuotesRulesAndCodeFences() {
        val md = """
            # Main Title
            ## Subhead
            ---
            - First bullet
            * Second bullet
            1. Step one
            2. Step two
            > Wise note
            > second line
            ```kotlin
            val x = 42
            ```
            Tail paragraph.
        """.trimIndent()
        val blocks = com.example.util.MarkdownBlockParser.parseBlocks(md)
        assertTrue(blocks[0] is com.example.util.MarkdownBlock.Heading)
        assertEquals(1, (blocks[0] as com.example.util.MarkdownBlock.Heading).level)
        assertTrue(blocks[1] is com.example.util.MarkdownBlock.Heading)
        assertEquals(2, (blocks[1] as com.example.util.MarkdownBlock.Heading).level)
        assertTrue(blocks[2] is com.example.util.MarkdownBlock.HorizontalRule)
        assertTrue(blocks[3] is com.example.util.MarkdownBlock.BulletList)
        assertEquals(2, (blocks[3] as com.example.util.MarkdownBlock.BulletList).items.size)
        assertTrue(blocks[4] is com.example.util.MarkdownBlock.NumberedList)
        assertEquals("1.", (blocks[4] as com.example.util.MarkdownBlock.NumberedList).items[0].first)
        assertTrue(blocks[5] is com.example.util.MarkdownBlock.Blockquote)
        assertTrue(blocks[6] is com.example.util.MarkdownBlock.CodeFence)
        assertEquals("kotlin", (blocks[6] as com.example.util.MarkdownBlock.CodeFence).language)
        assertTrue((blocks[6] as com.example.util.MarkdownBlock.CodeFence).isClosed)
        assertTrue(blocks[7] is com.example.util.MarkdownBlock.Paragraph)
    }

    @Test
    fun tuningAndBenchmarkConfigs_clampBatchAndUbatchAndPredictDraftRam() {
        val cfg = com.example.data.model.InferenceTuningConfig(
            chatContextLength = 1024,
            batchSize = 2048,
            ubatchSize = 1024,
        )
        assertEquals(1024, cfg.effectiveBatchSize(1024))
        assertEquals(1024, cfg.effectiveUbatchSize(1024))

        val bench = com.example.data.model.BenchmarkRunConfig(
            modelId = 1L,
            engineType = com.example.data.model.InferenceEngineType.LLAMA_CPP,
            backend = com.example.data.model.HardwareBackend.CPU,
            contextLength = 2048,
            batchSize = 256,
            ubatchSize = 512,
        )
        assertEquals(256, bench.clampedBatchSize())
        assertEquals(256, bench.clampedUbatchSize())

        val single = com.example.llm.ContextRamPredictor.predict(
            requestedContext = 2048,
            halfKvCache = false,
            activeModelSizeBytes = 1_500L * 1024L * 1024L,
            totalDeviceRamMb = 12_288L,
            availableDeviceRamMb = 6_144L,
        )
        assertTrue(single.totalPredictedMb > 0L)
    }

    @Test
    fun wordBufferAccumulator_holdsIncompleteTokenUntilWordBoundaryAndFlushesTail() {
        val acc = com.example.llm.WordBufferAccumulator()
        assertEquals(emptyList<String>(), acc.accept("Hel"))
        assertTrue(acc.hasPending())
        assertEquals(listOf("Hello "), acc.accept("lo "))
        assertEquals(emptyList<String>(), acc.accept("world!"))
        assertEquals(listOf("world!"), acc.flushRemaining())
        assertFalse(acc.hasPending())
    }

    @Test
    fun streamPacerHelper_adaptiveDelayStretchesWhenBufferLow() {
        val base = 50L
        val starved = com.example.llm.StreamPacerHelper.computeAdaptiveDelayMs(base, queuedUnits = 1, upstreamClosed = false)
        val healthy = com.example.llm.StreamPacerHelper.computeAdaptiveDelayMs(base, queuedUnits = 4, upstreamClosed = false)
        val draining = com.example.llm.StreamPacerHelper.computeAdaptiveDelayMs(
            baseIntervalMs = base,
            queuedUnits = 1,
            upstreamClosed = true,
            activeIntervalMs = 100L,
        )
        assertTrue(starved > base)
        assertEquals(base, healthy)
        assertEquals(100L, draining)
    }

    @Test
    fun streamPacerHelper_waitsForCompleteWordWhenSweepBufferEnabled() = kotlinx.coroutines.test.runTest {
        val upstream = kotlinx.coroutines.flow.flow {
            emit("Str")
            emit("eam ")
            emit("smoothly")
        }
        val collected = mutableListOf<String>()
        com.example.llm.StreamPacerHelper.pace(
            upstream = upstream,
            lineDisplayDurationMs = 500,
            requireWordBuffer = true,
        ).collect { collected.add(it) }
        assertEquals(listOf("Stream ", "smoothly"), collected)
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun streamPacerHelper_preservesPaceAfterUpstreamCompletes() = kotlinx.coroutines.test.runTest {
        val upstream = kotlinx.coroutines.flow.flow {
            emit("one two three ")
            kotlinx.coroutines.delay(10)
            emit("four")
        }
        val collected = mutableListOf<Pair<String, Long>>()
        com.example.llm.StreamPacerHelper.pace(
            upstream = upstream,
            lineDisplayDurationMs = 1000, // baseInterval = 100ms
            requireWordBuffer = true,
            nowMs = { testScheduler.currentTime },
        ).collect { unit ->
            collected += unit to testScheduler.currentTime
        }
        assertEquals("one two three four", collected.joinToString("") { it.first })
        assertEquals(4, collected.size)
        val intervals = collected.zipWithNext { a, b -> b.second - a.second }
        // "one " emits at t=0; with 2 queued words ("two ", "three ") active interval stretches to 150ms.
        // After upstream closes at t=10 with "four" added, remaining words drain at that exact 150ms pace.
        assertEquals(listOf(150L, 150L, 150L), intervals)
    }

    @Test
    fun markdownStreamHoldBuffer_holdsIncompleteSpansAndLinePrefixesUntilClosed() {
        val hold = com.example.util.MarkdownStreamHoldBuffer()
        assertEquals("", hold.accept("##"))
        assertEquals("", hold.accept(" "))
        assertEquals("## Heading\n", hold.accept("Heading\n"))

        assertEquals("Use ", hold.accept("Use **bo"))
        assertEquals("", hold.accept("ld text"))
        assertEquals("**bold text** and ", hold.accept("** and "))

        assertEquals("", hold.accept("`inline"))
        assertEquals("`inlineCode`.", hold.accept("Code`."))
        assertEquals("", hold.flush())
    }

    @Test
    fun benchmarkPromptBuilder_scalesSyntheticPromptWithTargetTokensAndPriorTurn() {
        val shortPrompt = com.example.llm.BenchmarkPromptBuilder.buildSyntheticTurnPrompt(
            turnIndex = 0,
            targetTokens = 64,
            previousAssistantReply = null,
        )
        val longPrompt = com.example.llm.BenchmarkPromptBuilder.buildSyntheticTurnPrompt(
            turnIndex = 1,
            targetTokens = 512,
            previousAssistantReply = "Online softmax maintains running max statistics.",
        )
        assertTrue(longPrompt.length > shortPrompt.length * 3)
        assertTrue(longPrompt.contains("Online softmax"))
    }

    @Test
    fun telemetryHelper_parsesStatmVmRssCleanly() {
        // 262144 resident pages * 4096 bytes = 1024 MB
        assertEquals(1024L, com.example.llm.TelemetryHelper.parseStatmVmRssMb("500000 262144 10000 10 0 100 0", 4096L))
        assertEquals(0L, com.example.llm.TelemetryHelper.parseStatmVmRssMb("invalid", 4096L))
    }

    @Test
    fun sweepMaskMath_sweepsCurtainCleanlyFromPreZeroToFullWidth() {
        val width = 200f
        val softness = 0.25f
        val start = com.example.ui.components.SweepMaskMath.computeCurtainGeometry(
            progress = 0f,
            widthPx = width,
            edgeSoftness = softness,
        )
        // At p=0, endPx sits right at 0px so nothing is revealed prematurely
        assertEquals(0f, start.endPx, 0.01f)
        assertTrue(start.startPx < 0f)

        val mid = com.example.ui.components.SweepMaskMath.computeCurtainGeometry(
            progress = 0.5f,
            widthPx = width,
            edgeSoftness = softness,
        )
        // At p=0.5, the gradient feather spans symmetrically around width / 2
        assertEquals(width * 0.25f, mid.startPx, 0.01f)
        assertEquals(width * 0.75f, mid.endPx, 0.01f)

        val end = com.example.ui.components.SweepMaskMath.computeCurtainGeometry(
            progress = 1f,
            widthPx = width,
            edgeSoftness = softness,
        )
        // At p=1, startPx reaches full width so every pixel is at 100% alpha
        assertEquals(width, end.startPx, 0.01f)
        assertTrue(end.endPx > width)
    }

    @Test
    fun blockquoteLongItalicSpan_streamsProgressivelyWithoutStallingOrDumpingOneBurst() {
        val hold = com.example.util.MarkdownStreamHoldBuffer()
        val pacerAcc = com.example.llm.WordBufferAccumulator()
        val tokens = listOf(
            "> ",
            "*The ",
            "moon",
            "light ",
            "streamed ",
            "through ",
            "the ",
            "window, ",
            "casting ",
            "soft ",
            "silver ",
            "patterns ",
            "on ",
            "the ",
            "floor.*",
        )
        val emittedByHold = mutableListOf<String>()
        val emittedWords = mutableListOf<String>()
        for (tok in tokens) {
            val heldReady = hold.accept(tok)
            if (heldReady.isNotEmpty()) {
                emittedByHold.add(heldReady)
                emittedWords.addAll(pacerAcc.accept(heldReady))
            }
        }
        val tailHold = hold.flush()
        if (tailHold.isNotEmpty()) {
            emittedByHold.add(tailHold)
            emittedWords.addAll(pacerAcc.accept(tailHold))
        }
        emittedWords.addAll(pacerAcc.flushRemaining())

        val combined = emittedWords.joinToString("")
        assertEquals(
            "> *The moonlight streamed through the window, casting soft silver patterns on the floor.*",
            combined,
        )
        // Must stream in multiple incremental releases rather than stalling until the closing '*' at char ~88
        assertTrue("Expected incremental releases, got $emittedByHold", emittedByHold.size >= 6)
        assertTrue("Expected per-word emissions, got $emittedWords", emittedWords.size >= 10)
        assertTrue("No queued unit should contain an entire stalled paragraph", emittedWords.none { it.length > 36 })
    }

    @Test
    fun hardwareBackendDisplayNameForEngine_distinguishesVulkanAndOpenCl() {
        assertEquals(
            "GPU (Vulkan)",
            com.example.data.model.HardwareBackend.GPU.displayNameForEngine(com.example.data.model.InferenceEngineType.LLAMA_CPP),
        )
        assertEquals(
            "GPU (OpenCL)",
            com.example.data.model.HardwareBackend.GPU.displayNameForEngine(com.example.data.model.InferenceEngineType.LITERT_LM),
        )
        assertEquals(
            "CPU",
            com.example.data.model.HardwareBackend.CPU.displayNameForEngine(com.example.data.model.InferenceEngineType.LLAMA_CPP),
        )
    }

    @Test
    fun socCapabilityProfile_reportsEmulatorVulkanSkipCleanly() {
        val emulatorProfile = com.example.llm.SocCapabilityProfile(
            socLabel = "ranchu",
            archAbi = "arm64-v8a",
            supportsDotProd = false,
            supportsI8mm = false,
            supportsSve = false,
            supportsFp16 = false,
            supportsSme = false,
            isEmulator = true,
            cpuProfile = com.example.llm.CpuTopologyHelper.computeBigCoreProfile(listOf(2000000, 2000000)),
        )
        val info = emulatorProfile.detailedInfoText(
            kleidiaiEnabled = true,
            nativeKleidiaiVerified = false,
            runtimeActiveKleidiai = null,
            lastDiagnosticError = null,
            nativeVulkanCompiled = false,
            vulkanDeviceName = "",
        )
        assertTrue(info.contains("Emulator detected (Vulkan GPU offload skipped; using CPU)"))
        assertTrue(info.contains("Emulator detected (no OpenCL GPU delegate"))
    }

    @Test
    fun loadedArchitectureMetadata_parsesNativeKeyValueAndDetectsFamilies() {
        val rwkvRaw = """
            arch=rwkv7
            name=RWKV-7-World-1.5B-Q4_K_M
            isRecurrent=1
            isHybrid=0
            canShift=0
            hasExplicitTemplate=0
            supportsThinking=1
            addBos=0
            vulkanActive=0
            kleidiaiActive=1
            flaFallback=0
            vulkanFallback=1
            fallbackReason=Vulkan skipped
            nCtx=4096
            curPos=128
        """.trimIndent()
        val rwkvMeta = com.example.data.model.LoadedArchitectureMetadata.parseKeyValueString(rwkvRaw)
        assertEquals(com.example.data.model.ArchitectureFamily.RWKV, rwkvMeta.family)
        assertTrue(rwkvMeta.isRecurrent)
        assertFalse(rwkvMeta.isHybrid)
        assertFalse(rwkvMeta.canShift)
        assertFalse(rwkvMeta.hasExplicitTemplate)
        assertTrue(rwkvMeta.kleidiaiActive)
        assertTrue(rwkvMeta.vulkanFallback)
        assertEquals(4096, rwkvMeta.nCtx)
        assertEquals(128, rwkvMeta.curPos)

        val qwen3Next = com.example.data.model.ArchitectureFamily.fromArchAndName(
            arch = "qwen3next",
            modelName = "Qwen3-Next-3B",
            isRecurrent = false,
            isHybrid = true,
        )
        assertEquals(com.example.data.model.ArchitectureFamily.HYBRID_RECURRENT, qwen3Next)
        assertFalse(qwen3Next.isPureRecurrent)

        val mamba = com.example.data.model.ArchitectureFamily.fromArchAndName(
            arch = "mamba2",
            modelName = "Mamba2-1.3B",
            isRecurrent = true,
            isHybrid = false,
        )
        assertEquals(com.example.data.model.ArchitectureFamily.MAMBA, mamba)
        assertTrue(mamba.isPureRecurrent)
    }

    @Test
    fun promptTemplateFormatter_autoFallbacksToRwkvWorldAndAppliesNoThink() {
        val formatted = com.example.llm.PromptTemplateFormatter.format(
            preset = com.example.data.model.PromptTemplatePreset.AUTO,
            archFamily = com.example.data.model.ArchitectureFamily.RWKV,
            hasExplicitGgufTemplate = false,
            templatedFromGguf = null,
            history = listOf(
                com.example.llm.ChatTurn(MessageRole.USER, "Hi"),
                com.example.llm.ChatTurn(MessageRole.ASSISTANT, "Hello!"),
            ),
            userPrompt = "Explain 2+2.",
            systemInstruction = "Be concise.",
            modelDisplayName = "rwkv7-g1a-1.5b.gguf",
            supportsThinkingTemplate = true,
            enableThinking = false,
        )
        assertEquals(com.example.data.model.PromptTemplatePreset.RWKV_WORLD, formatted.resolvedPreset)
        assertTrue(formatted.fallbackNotice != null)
        assertEquals(com.example.data.model.FallbackCategory.TEMPLATE, formatted.fallbackNotice!!.category)
        assertTrue(formatted.prompt.contains("User: Explain 2+2.\n\nAssistant: <think>\n</think>\n"))
        assertTrue(formatted.customStops.contains("\n\nUser:"))

        val chatml = com.example.llm.PromptTemplateFormatter.format(
            preset = com.example.data.model.PromptTemplatePreset.CHATML,
            archFamily = com.example.data.model.ArchitectureFamily.MAMBA,
            hasExplicitGgufTemplate = false,
            templatedFromGguf = null,
            history = emptyList(),
            userPrompt = "Ping",
            systemInstruction = "Sys",
            modelDisplayName = "mamba-chat.gguf",
            supportsThinkingTemplate = true,
            enableThinking = false,
        )
        assertTrue(chatml.prompt.contains("<|im_start|>assistant\n<think>\n</think>\n"))
        assertTrue(chatml.customStops.contains("<|im_end|>"))
    }

    @Test
    fun thoughtParser_recoversVisibleFromExhaustedThinking() {
        val unclosed = "<think>Step 1 consider X.\n\nStep 2 consider Y.\n\nThe answer is 42 because both match."
        assertEquals("", com.example.llm.ThoughtParser.stripThinkingTags(unclosed))
        val recovered = com.example.llm.ThoughtParser.recoverVisibleFromExhaustedThinking(unclosed).orEmpty()
        assertTrue(recovered.contains("42"))
        assertFalse(recovered.contains("<think>"))
    }

    @Test
    fun dimensity7200ProPreset_setsDualThreadsAndBalanced8GbDefaults() {
        val profile26 = com.example.llm.CpuTopologyHelper.computeBigCoreProfile(
            listOf(2000000, 2000000, 2000000, 2000000, 2000000, 2000000, 2800000, 2800000)
        )
        assertEquals(2, profile26.bigCoreCount)
        assertEquals(4, profile26.prefillThreadCount)

        val preset = com.example.data.model.InferenceTuningConfig().withDimensity7200ProPreset()
        assertEquals(2, preset.cpuThreads)
        assertEquals(4, preset.prefillThreads)
        assertEquals(16, preset.vulkanGpuLayers)
        assertEquals(256, preset.ubatchSize)
        assertTrue(preset.halfKvCache)
        assertTrue(preset.enableKleidiai)
    }

    @Test
    fun contextRamPredictor_keepsRecurrentStateConstantAcrossContexts() {
        val ctx2k = com.example.llm.ContextRamPredictor.predict(
            requestedContext = 2048,
            halfKvCache = false,
            activeModelSizeBytes = 1_500L * 1024L * 1024L,
            totalDeviceRamMb = 8_192L,
            availableDeviceRamMb = 4_500L,
            isPureRecurrent = true,
        )
        val ctx16k = com.example.llm.ContextRamPredictor.predict(
            requestedContext = 16384,
            halfKvCache = false,
            activeModelSizeBytes = 1_500L * 1024L * 1024L,
            totalDeviceRamMb = 8_192L,
            availableDeviceRamMb = 4_500L,
            isPureRecurrent = true,
        )
        assertEquals(ctx2k.kvCacheMb, ctx16k.kvCacheMb)
        assertTrue(ctx16k.justification.contains("constant across context", ignoreCase = true))
        assertTrue(ctx16k.justification.contains("Lorebook rollover", ignoreCase = true))
    }
}
