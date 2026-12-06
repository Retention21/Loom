package com.example.llm

import android.content.Context
import android.os.Build
import com.example.data.local.ImportedModelEntity
import com.example.data.model.HardwareBackend
import com.example.data.model.InferenceEngineType
import com.example.data.model.InferenceTuningConfig
import com.example.data.model.MessageRole
import com.example.data.model.ModelFormat
import com.google.ai.edge.litertlm.ActivationDataType
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.BenchmarkInfo
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.ExperimentalApi
import com.google.ai.edge.litertlm.ExperimentalFlags
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.SamplerConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToLong

object LiteRtGpuEnvironment {
    fun isEmulator(): Boolean {
        val fp = Build.FINGERPRINT.orEmpty().lowercase(Locale.ROOT)
        val model = Build.MODEL.orEmpty().lowercase(Locale.ROOT)
        val hw = Build.HARDWARE.orEmpty().lowercase(Locale.ROOT)
        val product = Build.PRODUCT.orEmpty().lowercase(Locale.ROOT)
        return hw.contains("ranchu") ||
            hw.contains("goldfish") ||
            fp.startsWith("generic") ||
            fp.startsWith("unknown") ||
            fp.contains("emulator") ||
            fp.contains("sdk_gphone") ||
            model.contains("emulator") ||
            model.contains("android sdk built for") ||
            product.contains("sdk_gphone") ||
            product.contains("emulator")
    }
}

/**
 * Strict GPU-only LiteRT-LM runtime adapter.
 * CPU execution (XNNPACK/YNNPACK) is intentionally disabled in Loom; CPU inference
 * runs exclusively via `llama.cpp` + KleidiAI on GGUF models.
 */
class LiteRtLmEngineAdapter(
    private val appContext: Context,
) : LlmInferenceEngine {

    private companion object {
        private val nativePreloaded = AtomicBoolean(false)

        fun ensureNativeLibraryLoaded() {
            if (nativePreloaded.compareAndSet(false, true)) {
                runCatching { System.loadLibrary("litertlm_jni") }
            }
        }
    }

    private data class ConvCacheKey(
        val conversationId: Long?,
        val systemInstruction: String,
        val temperature: Float,
        val topK: Int,
        val topP: Float,
        val enableThinkingMode: Boolean,
    )

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "PocketLM-LiteRT").apply { priority = Thread.NORM_PRIORITY }
    }
    private val dispatcher = executor.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    private var engine: Engine? = null
    private var conversation: Conversation? = null
    private var activeConvKey: ConvCacheKey? = null
    private var activeConvTurnCount: Int = 0
    private var currentModelPath: String? = null
    private var currentContextLength: Int = 2048
    private var currentBenchmarkFlagsEnabled: Boolean = false
    private var currentSupportsAudioInput: Boolean = false
    private val isGenerating = AtomicBoolean(false)
    private val lastTurnBenchmark = AtomicReference<EngineTurnBenchmark?>(null)
    private val lastGeneratedAudioPath = AtomicReference<String?>(null)

    @Volatile
    var nextLoadIsBenchmark: Boolean = false

    override val engineType: InferenceEngineType = InferenceEngineType.LITERT_LM

    @Volatile
    override var activeBackend: HardwareBackend = HardwareBackend.GPU
        private set

    @Volatile
    override var loadedModelId: Long? = null
        private set

    override val runtimeDetail: String
        get() = "OpenCL"

    override val supportsAudioInput: Boolean
        get() = currentSupportsAudioInput

    override fun consumeLastTurnBenchmark(): EngineTurnBenchmark? =
        lastTurnBenchmark.getAndSet(null)

    override fun consumeLastGeneratedAudioPath(): String? =
        lastGeneratedAudioPath.getAndSet(null)

    @OptIn(ExperimentalApi::class)
    override suspend fun loadModel(
        model: ImportedModelEntity,
        contextLength: Int,
        tuning: InferenceTuningConfig,
    ): EngineLoadResult = withContext(dispatcher) {
        val isBenchmarkLoad = nextLoadIsBenchmark
        nextLoadIsBenchmark = false

        if (model.format != ModelFormat.LITERT_LM) {
            return@withContext EngineLoadResult.Failure(
                "LiteRT-LM only supports .litertlm / .task models. Switch engine to llama.cpp for .gguf."
            )
        }
        val path = model.localPath
        if (path.isNullOrBlank() || !File(path).exists()) {
            return@withContext EngineLoadResult.Failure(
                "Staged LiteRT model file not found. Please re-import the model."
            )
        }

        if (LiteRtGpuEnvironment.isEmulator()) {
            return@withContext EngineLoadResult.Failure(
                "LiteRT-LM is GPU-only (OpenCL) and Android Emulators do not support AHardwareBuffer/OpenCL delegates. Load a .gguf model on llama.cpp for CPU inference."
            )
        }

        releaseInternal()
        ensureNativeLibraryLoaded()
        lastTurnBenchmark.set(null)

        TechnicalLogManager.info(
            category = TechnicalLogCategory.INFERENCE,
            tag = "LiteRT-LM",
            message = "Loading ${model.displayName} (nCtx=$contextLength, GPU OpenCL only, halfKv=${tuning.halfKvCache}, benchmark=$isBenchmarkLoad)",
            details = "Path: $path, FP16Activations=${tuning.useFp16Activations}",
        )

        val attempt = initializeGpu(
            modelPath = path,
            contextLength = contextLength,
            halfKvCache = tuning.halfKvCache,
            useFp16Activations = tuning.useFp16Activations,
            enableBenchmark = isBenchmarkLoad,
            enableAudioBackend = model.supportsAudio,
        )

        if (attempt.isSuccess) {
            currentModelPath = path
            currentContextLength = contextLength
            loadedModelId = model.id
            activeBackend = HardwareBackend.GPU
            currentBenchmarkFlagsEnabled = isBenchmarkLoad
            currentSupportsAudioInput = attempt.getOrDefault(false)
            val cpuNotice = if (model.preferredBackend == HardwareBackend.CPU) {
                "LiteRT-LM is GPU-only; running on GPU (OpenCL)."
            } else {
                null
            }
            TechnicalLogManager.info(
                category = TechnicalLogCategory.INFERENCE,
                tag = "LiteRT-LM",
                message = "Model loaded successfully on GPU (OpenCL)",
                details = cpuNotice,
            )
            return@withContext EngineLoadResult.Success(
                actualBackend = HardwareBackend.GPU,
                fallbackNotice = cpuNotice,
            )
        }

        val gpuError = attempt.exceptionOrNull()?.message ?: "OpenCL GPU delegate failed"
        TechnicalLogManager.error(
            category = TechnicalLogCategory.INFERENCE,
            tag = "LiteRT-LM",
            message = "GPU (OpenCL) initialization failed for ${model.displayName}",
            details = gpuError,
        )
        EngineLoadResult.Failure(
            "LiteRT-LM GPU (OpenCL) failed: $gpuError. Use a .gguf model on llama.cpp for CPU inference."
        )
    }

    private fun initializeGpu(
        modelPath: String,
        contextLength: Int,
        halfKvCache: Boolean,
        useFp16Activations: Boolean,
        enableBenchmark: Boolean,
        enableAudioBackend: Boolean,
    ): Result<Boolean> {
        val primary = tryInitGpuEngine(
            modelPath = modelPath,
            contextLength = contextLength,
            halfKvCache = halfKvCache,
            activationDataType = if (useFp16Activations) ActivationDataType.FLOAT16 else null,
            enableBenchmark = enableBenchmark,
            enableAudioBackend = enableAudioBackend,
        )
        if (primary.isSuccess) return Result.success(enableAudioBackend)

        if (enableAudioBackend) {
            val withoutAudio = tryInitGpuEngine(
                modelPath = modelPath,
                contextLength = contextLength,
                halfKvCache = halfKvCache,
                activationDataType = if (useFp16Activations) ActivationDataType.FLOAT16 else null,
                enableBenchmark = enableBenchmark,
                enableAudioBackend = false,
            )
            if (withoutAudio.isSuccess) return Result.success(false)
        }

        if (!useFp16Activations) {
            return primary.map { false }
        }
        val errMsg = primary.exceptionOrNull()?.message.orEmpty()
        val isDelegateFailure = errMsg.contains("CreateSharedMemoryManager", ignoreCase = true) ||
            errMsg.contains("delegate", ignoreCase = true) ||
            errMsg.contains("OpenGL", ignoreCase = true) ||
            errMsg.contains("OpenCL", ignoreCase = true)
        if (isDelegateFailure) {
            return primary.map { false }
        }
        return tryInitGpuEngine(
            modelPath = modelPath,
            contextLength = contextLength,
            halfKvCache = halfKvCache,
            activationDataType = null,
            enableBenchmark = enableBenchmark,
            enableAudioBackend = enableAudioBackend,
        ).map { enableAudioBackend }
    }

    @OptIn(ExperimentalApi::class)
    private fun tryInitGpuEngine(
        modelPath: String,
        contextLength: Int,
        halfKvCache: Boolean,
        activationDataType: ActivationDataType?,
        enableBenchmark: Boolean,
        enableAudioBackend: Boolean,
    ): Result<Unit> = runCatching {
        ensureNativeLibraryLoaded()
        val resolvedCacheDir = runCatching {
            File(appContext.cacheDir, "litertlm_cache").apply { mkdirs() }.absolutePath
        }.getOrNull()
        val config = EngineConfig(
            modelPath = modelPath,
            backend = Backend.GPU(),
            audioBackend = if (enableAudioBackend) Backend.CPU() else null,
            maxNumTokens = contextLength,
            cacheDir = resolvedCacheDir,
            activationDataType = activationDataType,
        )
        ExperimentalFlags.enableBenchmark = enableBenchmark
        ExperimentalFlags.filterChannelContentFromKvCache = halfKvCache
        val created = Engine(config)
        try {
            created.initialize()
        } catch (t: Throwable) {
            ExperimentalFlags.enableBenchmark = false
            throw t
        }
        engine = created
    }

    @OptIn(ExperimentalApi::class)
    override fun generateStream(
        history: List<ChatTurn>,
        userPrompt: String,
        systemInstruction: String,
        tuning: InferenceTuningConfig,
        conversationId: Long?,
        loreContext: String,
        audioFilePath: String?,
        outputAudioPath: String?,
    ): Flow<String> = flow {
        val activeEngine = engine ?: throw IllegalStateException("LiteRT-LM engine not loaded.")
        isGenerating.set(true)
        lastTurnBenchmark.set(null)
        lastGeneratedAudioPath.set(null)
        var succeeded = false
        try {
            val effectiveSystemInstruction = if (tuning.enableThinkingMode) {
                systemInstruction
            } else {
                buildString {
                    if (systemInstruction.isNotBlank()) {
                        append(systemInstruction.trim())
                        append('\n')
                    }
                    append("/no_think Answer directly with the final response only. Do not call functions/tools or emit <think>, <tool_call>, or <function> tags.")
                }
            }

            val requestKey = ConvCacheKey(
                conversationId = conversationId,
                systemInstruction = effectiveSystemInstruction,
                temperature = tuning.temperature,
                topK = tuning.topK,
                topP = tuning.topP,
                enableThinkingMode = tuning.enableThinkingMode,
            )

            val canReuseConversation = tuning.enablePrefixCaching &&
                conversationId != null &&
                conversation != null &&
                activeConvKey == requestKey &&
                history.size == activeConvTurnCount

            val localConversation: Conversation = if (canReuseConversation) {
                TechnicalLogManager.info(
                    category = TechnicalLogCategory.INFERENCE,
                    tag = "LiteRT-LM",
                    message = "Static prefix/Conversation cache hit (turns=$activeConvTurnCount)",
                    details = "Conversation: $conversationId, Backend: GPU (OpenCL)",
                )
                conversation!!
            } else {
                invalidateConversation()
                TechnicalLogManager.info(
                    category = TechnicalLogCategory.INFERENCE,
                    tag = "LiteRT-LM",
                    message = "Creating fresh Conversation (prefixCache=${tuning.enablePrefixCaching}, historyTurns=${history.takeLast(8).size}, thinking=${tuning.enableThinkingMode})",
                    details = "Conversation: $conversationId, Backend: GPU (OpenCL)",
                )
                val initialHistory = history.takeLast(8).map { turn ->
                    when (turn.role) {
                        MessageRole.USER -> Message.user(turn.content)
                        MessageRole.ASSISTANT -> Message.model(turn.content)
                        MessageRole.SYSTEM -> Message.system(turn.content)
                    }
                }
                val convConfig = ConversationConfig(
                    systemInstruction = Contents.of(effectiveSystemInstruction),
                    initialMessages = initialHistory,
                    samplerConfig = SamplerConfig(
                        topK = tuning.topK,
                        topP = tuning.topP.toDouble(),
                        temperature = tuning.temperature.toDouble(),
                    ),
                )
                activeEngine.createConversation(convConfig).also { created ->
                    conversation = created
                    activeConvKey = requestKey
                    activeConvTurnCount = history.size
                }
            }

            val effectiveUserPrompt = if (loreContext.isNotBlank()) {
                "[Active Lore Context]\n$loreContext\n\n$userPrompt"
            } else {
                userPrompt
            }

            var emittedAny = false
            val collectedAudioChunks = ArrayList<ByteArray>()
            val responseFlow = if (!audioFilePath.isNullOrBlank() && File(audioFilePath).exists()) {
                val items = buildList<Content> {
                    add(Content.AudioFile(audioFilePath))
                    if (effectiveUserPrompt.isNotBlank()) {
                        add(Content.Text(effectiveUserPrompt))
                    }
                }
                localConversation.sendMessageAsync(Contents.of(items))
            } else {
                localConversation.sendMessageAsync(effectiveUserPrompt)
            }

            responseFlow.collect { msgChunk ->
                msgChunk.contents.contents.forEach { contentItem ->
                    if (contentItem is Content.AudioBytes) {
                        collectedAudioChunks.add(contentItem.bytes)
                    }
                }
                val chunkText = msgChunk.toString()
                if (chunkText.isNotEmpty()) {
                    emittedAny = true
                    emit(chunkText)
                }
            }
            if (collectedAudioChunks.isNotEmpty() && !outputAudioPath.isNullOrBlank()) {
                val totalLen = collectedAudioChunks.sumOf { it.size }
                if (totalLen > 44) {
                    val outFile = File(outputAudioPath)
                    outFile.parentFile?.mkdirs()
                    val first = collectedAudioChunks.first()
                    val hasRiff = first.size >= 4 && first[0] == 'R'.code.toByte() && first[1] == 'I'.code.toByte()
                    outFile.outputStream().use { os ->
                        if (!hasRiff) {
                            os.write(
                                com.example.audio.WavFormatHelper.buildWavHeaderBytes(
                                    totalAudioBytes = totalLen.toLong(),
                                    sampleRate = 24_000,
                                )
                            )
                        }
                        collectedAudioChunks.forEach { bytes -> os.write(bytes) }
                    }
                    lastGeneratedAudioPath.set(outFile.absolutePath)
                }
            }
            succeeded = emittedAny

            if (succeeded && currentBenchmarkFlagsEnabled) {
                runCatching { localConversation.getBenchmarkInfo() }
                    .getOrNull()
                    ?.let(::toEngineTurnBenchmark)
                    ?.let { bench ->
                        lastTurnBenchmark.set(bench)
                        TechnicalLogManager.info(
                            category = TechnicalLogCategory.INFERENCE,
                            tag = "LiteRT-LM",
                            message = "Benchmark: decode=%.1f tok/s (%d toks), TTFT=%d ms, prefill=%.1f tok/s (%d toks)"
                                .format(Locale.ROOT, bench.decodeTokensPerSecond, bench.decodeTokenCount, bench.timeToFirstTokenMs, bench.prefillTokensPerSecond, bench.prefillTokenCount),
                        )
                    }
            }

            if (succeeded && conversationId != null) {
                activeConvTurnCount = history.size + 2
            } else if (!succeeded) {
                invalidateConversation()
            }
        } catch (t: Throwable) {
            invalidateConversation()
            throw t
        } finally {
            isGenerating.set(false)
        }
    }.flowOn(dispatcher)

    @OptIn(ExperimentalApi::class)
    private fun toEngineTurnBenchmark(info: BenchmarkInfo): EngineTurnBenchmark? {
        val decodeTps = info.lastDecodeTokensPerSecond.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
        val ttftMs = (info.timeToFirstTokenInSecond * 1000.0)
            .takeIf { it.isFinite() && it > 0.0 }
            ?.roundToLong()
            ?: 0L
        val decodeCount = info.lastDecodeTokenCount.coerceAtLeast(0)
        val prefillTps = info.lastPrefillTokensPerSecond.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
        val prefillCount = info.lastPrefillTokenCount.coerceAtLeast(0)
        if (decodeTps <= 0.0 && decodeCount <= 0 && ttftMs <= 0L) {
            return null
        }
        return EngineTurnBenchmark(
            decodeTokensPerSecond = decodeTps,
            timeToFirstTokenMs = ttftMs,
            decodeTokenCount = decodeCount,
            prefillTokensPerSecond = prefillTps,
            prefillTokenCount = prefillCount,
        )
    }

    override suspend fun generateSingleShot(
        prompt: String,
        systemInstruction: String,
        tuning: InferenceTuningConfig,
        maxTokens: Int,
    ): String = withContext(dispatcher) {
        val activeEngine = engine ?: throw IllegalStateException("LiteRT-LM engine not loaded.")
        isGenerating.set(true)
        invalidateConversation()
        var localConversation: Conversation? = null
        try {
            val convConfig = ConversationConfig(
                systemInstruction = Contents.of(systemInstruction),
                samplerConfig = SamplerConfig(
                    topK = 20,
                    topP = 0.85,
                    temperature = 0.2,
                ),
            )
            localConversation = activeEngine.createConversation(convConfig)
            conversation = localConversation
            val reply = localConversation.sendMessage(prompt)
            reply.toString()
        } finally {
            isGenerating.set(false)
            runCatching { localConversation?.close() }
            if (conversation === localConversation) {
                conversation = null
            }
            activeConvKey = null
            activeConvTurnCount = 0
        }
    }

    private fun invalidateConversation() {
        runCatching { conversation?.close() }
        conversation = null
        activeConvKey = null
        activeConvTurnCount = 0
    }

    override suspend fun resetConversationCache() {
        withContext(dispatcher) {
            invalidateConversation()
        }
    }

    override suspend fun cancelGeneration() {
        withContext(dispatcher) {
            runCatching { conversation?.cancelProcess() }
            invalidateConversation()
        }
    }

    override suspend fun release() {
        withContext(dispatcher) {
            releaseInternal()
        }
    }

    @OptIn(ExperimentalApi::class)
    private suspend fun releaseInternal() {
        val prevModelId = loadedModelId
        while (isGenerating.get()) {
            runCatching { conversation?.cancelProcess() }
            delay(50)
        }
        invalidateConversation()
        runCatching { engine?.close() }
        engine = null
        ExperimentalFlags.enableBenchmark = false
        currentBenchmarkFlagsEnabled = false
        currentSupportsAudioInput = false
        currentModelPath = null
        loadedModelId = null
        if (prevModelId != null) {
            TechnicalLogManager.info(
                category = TechnicalLogCategory.INFERENCE,
                tag = "LiteRT-LM",
                message = "Model released (id=$prevModelId, backend=GPU)",
            )
        }
    }

    fun shutdownExecutor() {
        scope.cancel()
        executor.shutdown()
    }
}
