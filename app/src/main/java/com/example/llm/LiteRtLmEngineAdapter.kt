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
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.ExperimentalApi
import com.google.ai.edge.litertlm.ExperimentalFlags
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.SamplerConfig
import kotlinx.coroutines.CancellationException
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

    /**
     * Mirrors Google AI Edge Gallery's `HardwareUtils.isOldMaliGpu` heuristic:
     * Pixel 9 / Tensor G4+ and Adreno GPUs work well on OpenCL GPU, whereas
     * pre-G4 Tensor/Exynos/legacy Mali GPUs often run significantly faster on CPU (YNNPACK).
     */
    fun isOldMaliGpu(
        hardware: String = Build.HARDWARE.orEmpty(),
        board: String = Build.BOARD.orEmpty(),
        socModel: String = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MODEL.orEmpty() else "",
        model: String = Build.MODEL.orEmpty(),
    ): Boolean {
        val lowerModel = model.lowercase(Locale.ROOT)
        val lowerBoard = board.lowercase(Locale.ROOT)
        val lowerSocModel = socModel.lowercase(Locale.ROOT)
        val lowerHardware = hardware.lowercase(Locale.ROOT)

        val pixelGeneration =
            Regex("""pixel\s+(\d+)""").find(lowerModel)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val tensorGeneration =
            Regex("""tensor\s+g?(\d+)""").find(lowerSocModel)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        if (pixelGeneration >= 9 || tensorGeneration >= 4) {
            return false
        }

        val combined = "$lowerHardware $lowerBoard $lowerSocModel"
        return "exynos" in combined || "mali" in combined
    }

    fun isCpuUnimplementedError(message: String?): Boolean {
        val msg = message?.lowercase(Locale.ROOT).orEmpty()
        if (msg.isBlank()) return false
        return msg.contains("unimplemented") ||
            msg.contains("not implemented") ||
            msg.contains("litert_compiled_model") ||
            msg.contains("llm_litert_compiled_model_executor")
    }

    fun shortCause(message: String?): String {
        val cleaned = message?.lineSequence()?.firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        return when {
            cleaned.contains("UNIMPLEMENTED", ignoreCase = true) -> "UNIMPLEMENTED op"
            cleaned.length > 64 -> cleaned.take(61) + "..."
            cleaned.isNotEmpty() -> cleaned
            else -> "kernel unsupported"
        }
    }
}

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
    private val hintHelper = PerformanceHintHelper(appContext)

    private var engine: Engine? = null
    private var conversation: Conversation? = null
    private var activeConvKey: ConvCacheKey? = null
    private var activeConvTurnCount: Int = 0
    private var currentModelPath: String? = null
    private var currentContextLength: Int = 2048
    private val isGenerating = AtomicBoolean(false)
    private val lastTurnBenchmark = AtomicReference<EngineTurnBenchmark?>(null)

    override val engineType: InferenceEngineType = InferenceEngineType.LITERT_LM

    @Volatile
    override var activeBackend: HardwareBackend = HardwareBackend.CPU
        private set

    @Volatile
    override var loadedModelId: Long? = null
        private set

    override fun consumeLastTurnBenchmark(): EngineTurnBenchmark? =
        lastTurnBenchmark.getAndSet(null)

    @OptIn(ExperimentalApi::class)
    override suspend fun loadModel(
        model: ImportedModelEntity,
        contextLength: Int,
        tuning: InferenceTuningConfig,
    ): EngineLoadResult = withContext(dispatcher) {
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

        releaseInternal()
        ensureNativeLibraryLoaded()
        lastTurnBenchmark.set(null)

        val cpuThreads = tuning.cpuThreads.coerceIn(1, 8)
        val requestedBackend = model.preferredBackend

        TechnicalLogManager.info(
            category = TechnicalLogCategory.INFERENCE,
            tag = "LiteRT-LM",
            message = "Loading ${model.displayName} (nCtx=$contextLength, backend=${requestedBackend.displayName}, ynnpack=${tuning.enableYnnpack}, halfKv=${tuning.halfKvCache})",
            details = "Path: $path, AutoThreads=${tuning.litertAutoCpuThreads}, Threads=$cpuThreads, FP16Activations=${tuning.useFp16Activations}",
        )

        // Android emulators lack AHardwareBuffer/OpenCL shared memory in LiteRT-LM's GPU delegate
        if (requestedBackend == HardwareBackend.GPU && LiteRtGpuEnvironment.isEmulator()) {
            TechnicalLogManager.warn(
                category = TechnicalLogCategory.NATIVE,
                tag = "LiteRT-LM",
                message = "Android Emulator detected: OpenCL GPU delegate unsupported; routing to CPU",
            )
            val cpuAttempt = initializeCpuWithXnnpackFallback(
                modelPath = path,
                contextLength = contextLength,
                cpuThreads = cpuThreads,
                tuning = tuning,
            )
            if (cpuAttempt.result.isSuccess) {
                currentModelPath = path
                currentContextLength = contextLength
                loadedModelId = model.id
                activeBackend = HardwareBackend.CPU
                val suffix = if (tuning.enableYnnpack && !cpuAttempt.usedYnnpack) " (XNNPACK fallback)" else ""
                TechnicalLogManager.info(
                    category = TechnicalLogCategory.INFERENCE,
                    tag = "LiteRT-LM",
                    message = "Model loaded on CPU (emulator fallback)$suffix",
                )
                return@withContext EngineLoadResult.Success(
                    actualBackend = HardwareBackend.CPU,
                    fallbackNotice = "Android Emulator GPU delegate unsupported; running LiteRT-LM on CPU$suffix.",
                )
            }
            val err = cpuAttempt.result.exceptionOrNull()?.message
                ?: cpuAttempt.ynnpackErrorMessage
                ?: "Failed to initialize LiteRT-LM CPU engine."
            TechnicalLogManager.error(
                category = TechnicalLogCategory.INFERENCE,
                tag = "LiteRT-LM",
                message = "LiteRT-LM CPU initialization failed on emulator",
                details = err,
            )
            return@withContext EngineLoadResult.Failure(err)
        }

        if (requestedBackend == HardwareBackend.CPU) {
            val cpuAttempt = initializeCpuWithXnnpackFallback(
                modelPath = path,
                contextLength = contextLength,
                cpuThreads = cpuThreads,
                tuning = tuning,
            )
            if (cpuAttempt.result.isSuccess) {
                currentModelPath = path
                currentContextLength = contextLength
                loadedModelId = model.id
                activeBackend = HardwareBackend.CPU
                val fallbackNotice = if (tuning.enableYnnpack && !cpuAttempt.usedYnnpack) {
                    val cause = LiteRtGpuEnvironment.shortCause(cpuAttempt.ynnpackErrorMessage)
                    "YNNPACK unsupported for this model ($cause); running CPU (XNNPACK)."
                } else {
                    null
                }
                TechnicalLogManager.info(
                    category = TechnicalLogCategory.INFERENCE,
                    tag = "LiteRT-LM",
                    message = "Model loaded on CPU (${if (cpuAttempt.usedYnnpack) "YNNPACK" else "XNNPACK"})",
                    details = fallbackNotice,
                )
                return@withContext EngineLoadResult.Success(
                    actualBackend = HardwareBackend.CPU,
                    fallbackNotice = fallbackNotice,
                )
            }

            val cpuErr = cpuAttempt.result.exceptionOrNull()?.message ?: cpuAttempt.ynnpackErrorMessage
            // If CPU lacks kernels (e.g., UNIMPLEMENTED on LFM3 custom ops), auto-switch to GPU on physical devices
            if (!LiteRtGpuEnvironment.isEmulator() &&
                (LiteRtGpuEnvironment.isCpuUnimplementedError(cpuErr) ||
                    LiteRtGpuEnvironment.isCpuUnimplementedError(cpuAttempt.ynnpackErrorMessage))
            ) {
                val gpuRetry = initializeInternal(
                    modelPath = path,
                    backend = HardwareBackend.GPU,
                    contextLength = contextLength,
                    cpuThreads = cpuThreads,
                    autoCpuThreads = tuning.litertAutoCpuThreads,
                    enableYnnpack = false,
                    halfKvCache = tuning.halfKvCache,
                    useFp16Activations = tuning.useFp16Activations,
                )
                if (gpuRetry.isSuccess) {
                    currentModelPath = path
                    currentContextLength = contextLength
                    loadedModelId = model.id
                    activeBackend = HardwareBackend.GPU
                    TechnicalLogManager.info(
                        category = TechnicalLogCategory.NATIVE,
                        tag = "LiteRT-LM",
                        message = "CPU lacked kernels; auto-switched to GPU (OpenCL)",
                        details = "Cause: ${LiteRtGpuEnvironment.shortCause(cpuErr)}",
                    )
                    return@withContext EngineLoadResult.Success(
                        actualBackend = HardwareBackend.GPU,
                        fallbackNotice = "CPU backend lacks kernels for this model (${LiteRtGpuEnvironment.shortCause(cpuErr)}); automatically switched to GPU (OpenCL).",
                    )
                }
            }

            TechnicalLogManager.error(
                category = TechnicalLogCategory.INFERENCE,
                tag = "LiteRT-LM",
                message = "LiteRT-LM CPU engine initialization failed",
                details = cpuErr,
            )
            return@withContext EngineLoadResult.Failure(
                cpuErr ?: "Failed to initialize LiteRT-LM CPU engine."
            )
        }

        val firstTry = initializeInternal(
            modelPath = path,
            backend = HardwareBackend.GPU,
            contextLength = contextLength,
            cpuThreads = cpuThreads,
            autoCpuThreads = tuning.litertAutoCpuThreads,
            enableYnnpack = false,
            halfKvCache = tuning.halfKvCache,
            useFp16Activations = tuning.useFp16Activations,
        )

        if (firstTry.isSuccess) {
            currentModelPath = path
            currentContextLength = contextLength
            loadedModelId = model.id
            activeBackend = HardwareBackend.GPU
            val maliNotice = if (LiteRtGpuEnvironment.isOldMaliGpu()) {
                "Legacy Mali/Exynos GPU active; if speed is low, switch this model to CPU (YNNPACK)."
            } else {
                null
            }
            TechnicalLogManager.info(
                category = TechnicalLogCategory.INFERENCE,
                tag = "LiteRT-LM",
                message = "Model loaded successfully on GPU (OpenCL)",
                details = maliNotice,
            )
            return@withContext EngineLoadResult.Success(
                actualBackend = HardwareBackend.GPU,
                fallbackNotice = maliNotice,
            )
        }

        // Automatic fallback from GPU (OpenCL) to CPU (YNNPACK -> XNNPACK) if GPU initialization fails
        val gpuError = firstTry.exceptionOrNull()?.message ?: "GPU initialization failed"
        TechnicalLogManager.warn(
            category = TechnicalLogCategory.NATIVE,
            tag = "LiteRT-LM",
            message = "GPU (OpenCL) initialization failed; falling back to CPU",
            details = gpuError,
        )
        val cpuAttempt = initializeCpuWithXnnpackFallback(
            modelPath = path,
            contextLength = contextLength,
            cpuThreads = cpuThreads,
            tuning = tuning,
        )
        if (cpuAttempt.result.isSuccess) {
            currentModelPath = path
            currentContextLength = contextLength
            loadedModelId = model.id
            activeBackend = HardwareBackend.CPU
            val cpuLabel = if (cpuAttempt.usedYnnpack) " (YNNPACK)" else " (XNNPACK)"
            TechnicalLogManager.info(
                category = TechnicalLogCategory.INFERENCE,
                tag = "LiteRT-LM",
                message = "Loaded on CPU$cpuLabel after GPU failure",
                details = "Original GPU Error: $gpuError",
            )
            return@withContext EngineLoadResult.Success(
                actualBackend = HardwareBackend.CPU,
                fallbackNotice = "GPU unavailable ($gpuError). Running on CPU$cpuLabel.",
            )
        }

        TechnicalLogManager.error(
            category = TechnicalLogCategory.INFERENCE,
            tag = "LiteRT-LM",
            message = "Both GPU and CPU initialization failed for ${model.displayName}",
            details = "GPU Error: $gpuError\nCPU Error: ${cpuAttempt.result.exceptionOrNull()?.message ?: cpuAttempt.ynnpackErrorMessage}",
        )
        EngineLoadResult.Failure(gpuError)
    }

    private data class CpuInitAttempt(
        val result: Result<Unit>,
        val usedYnnpack: Boolean,
        val ynnpackErrorMessage: String? = null,
    )

    private fun initializeCpuWithXnnpackFallback(
        modelPath: String,
        contextLength: Int,
        cpuThreads: Int,
        tuning: InferenceTuningConfig,
    ): CpuInitAttempt {
        if (tuning.enableYnnpack) {
            val ynnResult = initializeInternal(
                modelPath = modelPath,
                backend = HardwareBackend.CPU,
                contextLength = contextLength,
                cpuThreads = cpuThreads,
                autoCpuThreads = tuning.litertAutoCpuThreads,
                enableYnnpack = true,
                halfKvCache = tuning.halfKvCache,
                useFp16Activations = false,
            )
            if (ynnResult.isSuccess) {
                return CpuInitAttempt(ynnResult, usedYnnpack = true)
            }
            val ynnErr = ynnResult.exceptionOrNull()?.message
            val xnnResult = initializeInternal(
                modelPath = modelPath,
                backend = HardwareBackend.CPU,
                contextLength = contextLength,
                cpuThreads = cpuThreads,
                autoCpuThreads = tuning.litertAutoCpuThreads,
                enableYnnpack = false,
                halfKvCache = tuning.halfKvCache,
                useFp16Activations = false,
            )
            return CpuInitAttempt(xnnResult, usedYnnpack = false, ynnpackErrorMessage = ynnErr)
        }

        val xnnOnly = initializeInternal(
            modelPath = modelPath,
            backend = HardwareBackend.CPU,
            contextLength = contextLength,
            cpuThreads = cpuThreads,
            autoCpuThreads = tuning.litertAutoCpuThreads,
            enableYnnpack = false,
            halfKvCache = tuning.halfKvCache,
            useFp16Activations = false,
        )
        return CpuInitAttempt(xnnOnly, usedYnnpack = false)
    }

    private fun initializeInternal(
        modelPath: String,
        backend: HardwareBackend,
        contextLength: Int,
        cpuThreads: Int,
        autoCpuThreads: Boolean,
        enableYnnpack: Boolean,
        halfKvCache: Boolean,
        useFp16Activations: Boolean,
    ): Result<Unit> {
        val primary = tryInitEngine(
            modelPath = modelPath,
            backend = backend,
            contextLength = contextLength,
            cpuThreads = cpuThreads,
            autoCpuThreads = autoCpuThreads,
            enableYnnpack = enableYnnpack,
            halfKvCache = halfKvCache,
            activationDataType = if (backend == HardwareBackend.GPU && useFp16Activations) {
                ActivationDataType.FLOAT16
            } else {
                null
            },
        )
        if (primary.isSuccess || backend != HardwareBackend.GPU || !useFp16Activations) {
            return primary
        }
        val errMsg = primary.exceptionOrNull()?.message.orEmpty()
        // Do not retry GPU a second time when the GPU/OpenGL/OpenCL delegate itself is unsupported
        val isDelegateFailure = errMsg.contains("CreateSharedMemoryManager", ignoreCase = true) ||
            errMsg.contains("delegate", ignoreCase = true) ||
            errMsg.contains("OpenGL", ignoreCase = true) ||
            errMsg.contains("OpenCL", ignoreCase = true)
        if (isDelegateFailure) {
            return primary
        }
        return tryInitEngine(
            modelPath = modelPath,
            backend = backend,
            contextLength = contextLength,
            cpuThreads = cpuThreads,
            autoCpuThreads = autoCpuThreads,
            enableYnnpack = enableYnnpack,
            halfKvCache = halfKvCache,
            activationDataType = null,
        )
    }

    @OptIn(ExperimentalApi::class)
    private fun tryInitEngine(
        modelPath: String,
        backend: HardwareBackend,
        contextLength: Int,
        cpuThreads: Int,
        autoCpuThreads: Boolean,
        enableYnnpack: Boolean,
        halfKvCache: Boolean,
        activationDataType: ActivationDataType?,
    ): Result<Unit> = runCatching {
        ensureNativeLibraryLoaded()
        val litertBackend = when (backend) {
            HardwareBackend.GPU -> Backend.GPU()
            HardwareBackend.CPU -> if (autoCpuThreads) {
                Backend.CPU()
            } else {
                Backend.CPU(threadCount = cpuThreads)
            }
        }
        // Restore persistent shader/weight cache directory to accelerate OpenCL & weight prefill on warm loads
        val resolvedCacheDir = runCatching {
            File(appContext.cacheDir, "litertlm_cache").apply { mkdirs() }.absolutePath
        }.getOrNull()
        val config = EngineConfig(
            modelPath = modelPath,
            backend = litertBackend,
            maxNumTokens = contextLength,
            cacheDir = resolvedCacheDir,
            activationDataType = activationDataType,
        )
        ExperimentalFlags.enableBenchmark = true
        ExperimentalFlags.filterChannelContentFromKvCache = halfKvCache
        ExperimentalFlags.enableYnnpack = if (backend == HardwareBackend.CPU && enableYnnpack) {
            true
        } else {
            null
        }
        val created = Engine(config)
        try {
            created.initialize()
        } finally {
            ExperimentalFlags.enableBenchmark = false
            ExperimentalFlags.enableYnnpack = null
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
    ): Flow<String> = flow {
        val activeEngine = engine ?: throw IllegalStateException("LiteRT-LM engine not loaded.")
        isGenerating.set(true)
        lastTurnBenchmark.set(null)
        val boost = if (activeBackend == HardwareBackend.CPU) {
            hintHelper.beginForCurrentThread()
        } else {
            null
        }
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
                    details = "Conversation: $conversationId, Backend: ${activeBackend.name}",
                )
                conversation!!
            } else {
                invalidateConversation()
                TechnicalLogManager.info(
                    category = TechnicalLogCategory.INFERENCE,
                    tag = "LiteRT-LM",
                    message = "Creating fresh Conversation (prefixCache=${tuning.enablePrefixCaching}, historyTurns=${history.takeLast(8).size}, thinking=${tuning.enableThinkingMode})",
                    details = "Conversation: $conversationId, Backend: ${activeBackend.name}",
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

            // Inject keyword-matched Lorebook snippet at the turn boundary so ConvCacheKey.systemInstruction stays invariant
            val effectiveUserPrompt = if (loreContext.isNotBlank()) {
                "[Active Lore Context]\n$loreContext\n\n$userPrompt"
            } else {
                userPrompt
            }

            var activeConvForBench = localConversation
            var emittedAny = false
            try {
                localConversation.sendMessageAsync(effectiveUserPrompt).collect { msgChunk ->
                    val chunkText = msgChunk.toString()
                    if (chunkText.isNotEmpty()) {
                        emittedAny = true
                        emit(chunkText)
                    }
                }
                succeeded = emittedAny
            } catch (gpuRuntimeErr: Exception) {
                if (gpuRuntimeErr is CancellationException) throw gpuRuntimeErr
                // Handle OpenCL failure on first GPU inference by falling back to CPU cleanly
                if (!emittedAny && activeBackend == HardwareBackend.GPU && currentModelPath != null) {
                    invalidateConversation()
                    engine?.close()
                    engine = null

                    val cpuThreads = tuning.cpuThreads.coerceIn(1, 8)
                    val fallbackAttempt = initializeCpuWithXnnpackFallback(
                        modelPath = currentModelPath!!,
                        contextLength = currentContextLength,
                        cpuThreads = cpuThreads,
                        tuning = tuning,
                    )
                    if (fallbackAttempt.result.isFailure) throw gpuRuntimeErr
                    activeBackend = HardwareBackend.CPU
                    val cpuEngine = engine!!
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
                    val retryConv = cpuEngine.createConversation(convConfig)
                    conversation = retryConv
                    activeConvKey = requestKey
                    activeConvTurnCount = history.size
                    activeConvForBench = retryConv
                    retryConv.sendMessageAsync(effectiveUserPrompt).collect { msgChunk ->
                        val chunkText = msgChunk.toString()
                        if (chunkText.isNotEmpty()) {
                            emittedAny = true
                            emit(chunkText)
                        }
                    }
                    succeeded = emittedAny
                } else {
                    throw gpuRuntimeErr
                }
            }

            if (succeeded) {
                runCatching { activeConvForBench.getBenchmarkInfo() }
                    .getOrNull()
                    ?.let(::toEngineTurnBenchmark)
                    ?.let { bench ->
                        lastTurnBenchmark.set(bench)
                        TechnicalLogManager.info(
                            category = TechnicalLogCategory.INFERENCE,
                            tag = "LiteRT-LM",
                            message = "Turn benchmark: decode=%.1f tok/s (%d toks), TTFT=%d ms, prefill=%.1f tok/s (%d toks)"
                                .format(Locale.ROOT, bench.decodeTokensPerSecond, bench.decodeTokenCount, bench.timeToFirstTokenMs, bench.prefillTokensPerSecond, bench.prefillTokenCount),
                        )
                    }
            }

            if (succeeded && conversationId != null) {
                // User prompt + assistant reply will be appended to persisted history
                activeConvTurnCount = history.size + 2
            } else if (!succeeded) {
                invalidateConversation()
            }
        } catch (t: Throwable) {
            invalidateConversation()
            throw t
        } finally {
            isGenerating.set(false)
            runCatching { boost?.close() }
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
        val boost = if (activeBackend == HardwareBackend.CPU) {
            hintHelper.beginForCurrentThread()
        } else {
            null
        }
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
            runCatching { boost?.close() }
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

    override val runtimeDetail: String?
        get() = if (activeBackend == HardwareBackend.GPU) "OpenCL" else "YNNPACK"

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

    private suspend fun releaseInternal() {
        val prevModelId = loadedModelId
        val prevBackend = activeBackend
        while (isGenerating.get()) {
            runCatching { conversation?.cancelProcess() }
            delay(50)
        }
        invalidateConversation()
        runCatching { engine?.close() }
        engine = null
        currentModelPath = null
        loadedModelId = null
        if (prevModelId != null) {
            TechnicalLogManager.info(
                category = TechnicalLogCategory.INFERENCE,
                tag = "LiteRT-LM",
                message = "Model released (id=$prevModelId, backend=${prevBackend.name})",
            )
        }
    }

    fun shutdownExecutor() {
        scope.cancel()
        executor.shutdown()
    }
}
