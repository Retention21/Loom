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
        val fp = Build.FINGERPRINT.lowercase(Locale.ROOT)
        val model = Build.MODEL.lowercase(Locale.ROOT)
        val hw = Build.HARDWARE.lowercase(Locale.ROOT)
        val product = Build.PRODUCT.lowercase(Locale.ROOT)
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
        hardware: String = Build.HARDWARE,
        board: String = Build.BOARD,
        socModel: String = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MODEL else "",
        model: String = Build.MODEL,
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

        // Android emulators lack AHardwareBuffer/OpenCL shared memory in LiteRT-LM's GPU delegate
        if (requestedBackend == HardwareBackend.GPU && LiteRtGpuEnvironment.isEmulator()) {
            val cpuInit = initializeInternal(
                modelPath = path,
                backend = HardwareBackend.CPU,
                contextLength = contextLength,
                cpuThreads = cpuThreads,
                autoCpuThreads = tuning.litertAutoCpuThreads,
                enableYnnpack = tuning.enableYnnpack,
                halfKvCache = tuning.halfKvCache,
                useFp16Activations = false,
            )
            if (cpuInit.isSuccess) {
                currentModelPath = path
                currentContextLength = contextLength
                loadedModelId = model.id
                activeBackend = HardwareBackend.CPU
                return@withContext EngineLoadResult.Success(
                    actualBackend = HardwareBackend.CPU,
                    fallbackNotice = "Android Emulator GPU delegate unsupported; running LiteRT-LM on CPU.",
                )
            }
            val err = cpuInit.exceptionOrNull()?.message ?: "Failed to initialize LiteRT-LM CPU engine."
            return@withContext EngineLoadResult.Failure(err)
        }

        val firstTry = initializeInternal(
            modelPath = path,
            backend = requestedBackend,
            contextLength = contextLength,
            cpuThreads = cpuThreads,
            autoCpuThreads = tuning.litertAutoCpuThreads,
            enableYnnpack = tuning.enableYnnpack,
            halfKvCache = tuning.halfKvCache,
            useFp16Activations = requestedBackend == HardwareBackend.GPU && tuning.useFp16Activations,
        )

        if (firstTry.isSuccess) {
            currentModelPath = path
            currentContextLength = contextLength
            loadedModelId = model.id
            activeBackend = requestedBackend
            val maliNotice = if (requestedBackend == HardwareBackend.GPU && LiteRtGpuEnvironment.isOldMaliGpu()) {
                "Legacy Mali/Exynos GPU active; if speed is low, switch this model to CPU (YNNPACK)."
            } else {
                null
            }
            return@withContext EngineLoadResult.Success(
                actualBackend = requestedBackend,
                fallbackNotice = maliNotice,
            )
        }

        // Automatic fallback from GPU (OpenCL) to CPU if GPU initialization fails
        if (requestedBackend == HardwareBackend.GPU) {
            val gpuError = firstTry.exceptionOrNull()?.message ?: "GPU initialization failed"
            val cpuRetry = initializeInternal(
                modelPath = path,
                backend = HardwareBackend.CPU,
                contextLength = contextLength,
                cpuThreads = cpuThreads,
                autoCpuThreads = tuning.litertAutoCpuThreads,
                enableYnnpack = tuning.enableYnnpack,
                halfKvCache = tuning.halfKvCache,
                useFp16Activations = false,
            )
            if (cpuRetry.isSuccess) {
                currentModelPath = path
                currentContextLength = contextLength
                loadedModelId = model.id
                activeBackend = HardwareBackend.CPU
                return@withContext EngineLoadResult.Success(
                    actualBackend = HardwareBackend.CPU,
                    fallbackNotice = "GPU unavailable ($gpuError). Running on CPU${if (tuning.enableYnnpack) " (YNNPACK)" else ""}.",
                )
            }
        }

        val err = firstTry.exceptionOrNull()?.message ?: "Failed to initialize LiteRT-LM engine."
        EngineLoadResult.Failure(err)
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
        // Match Edge Gallery: only pass cacheDir for /data/local/tmp pushed models
        val resolvedCacheDir = if (modelPath.startsWith("/data/local/tmp")) {
            appContext.getExternalFilesDir(null)?.absolutePath
        } else {
            null
        }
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
            val requestKey = ConvCacheKey(
                conversationId = conversationId,
                systemInstruction = systemInstruction,
                temperature = tuning.temperature,
                topK = tuning.topK,
                topP = tuning.topP,
            )

            val canReuseConversation = conversationId != null &&
                conversation != null &&
                activeConvKey == requestKey &&
                history.size == activeConvTurnCount

            val localConversation: Conversation = if (canReuseConversation) {
                conversation!!
            } else {
                invalidateConversation()
                val initialHistory = history.takeLast(8).map { turn ->
                    when (turn.role) {
                        MessageRole.USER -> Message.user(turn.content)
                        MessageRole.ASSISTANT -> Message.model(turn.content)
                        MessageRole.SYSTEM -> Message.system(turn.content)
                    }
                }
                val convConfig = ConversationConfig(
                    systemInstruction = Contents.of(systemInstruction),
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

            var activeConvForBench = localConversation
            var emittedAny = false
            try {
                localConversation.sendMessageAsync(userPrompt).collect { msgChunk ->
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
                    val fallbackInit = initializeInternal(
                        modelPath = currentModelPath!!,
                        backend = HardwareBackend.CPU,
                        contextLength = currentContextLength,
                        cpuThreads = cpuThreads,
                        autoCpuThreads = tuning.litertAutoCpuThreads,
                        enableYnnpack = tuning.enableYnnpack,
                        halfKvCache = tuning.halfKvCache,
                        useFp16Activations = false,
                    )
                    if (fallbackInit.isFailure) throw gpuRuntimeErr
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
                        systemInstruction = Contents.of(systemInstruction),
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
                    retryConv.sendMessageAsync(userPrompt).collect { msgChunk ->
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
                    ?.let { lastTurnBenchmark.set(it) }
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
        while (isGenerating.get()) {
            runCatching { conversation?.cancelProcess() }
            delay(50)
        }
        invalidateConversation()
        runCatching { engine?.close() }
        engine = null
        currentModelPath = null
        loadedModelId = null
    }

    fun shutdownExecutor() {
        scope.cancel()
        executor.shutdown()
    }
}
