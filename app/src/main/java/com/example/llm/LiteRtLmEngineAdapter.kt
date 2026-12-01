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
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

object LiteRtGpuEnvironment {
    fun isEmulator(): Boolean {
        val fp = Build.FINGERPRINT.lowercase()
        val model = Build.MODEL.lowercase()
        val hw = Build.HARDWARE.lowercase()
        val product = Build.PRODUCT.lowercase()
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

    override val engineType: InferenceEngineType = InferenceEngineType.LITERT_LM

    @Volatile
    override var activeBackend: HardwareBackend = HardwareBackend.CPU
        private set

    @Volatile
    override var loadedModelId: Long? = null
        private set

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

        runCatching {
            ExperimentalFlags.filterChannelContentFromKvCache = tuning.halfKvCache
        }

        val cpuThreads = tuning.cpuThreads.coerceIn(1, 8)
        val requestedBackend = model.preferredBackend

        // Android emulators lack AHardwareBuffer/OpenCL shared memory in LiteRT-LM's GPU delegate
        if (requestedBackend == HardwareBackend.GPU && LiteRtGpuEnvironment.isEmulator()) {
            val cpuInit = initializeInternal(
                modelPath = path,
                backend = HardwareBackend.CPU,
                contextLength = contextLength,
                cpuThreads = cpuThreads,
                useFp16Activations = false,
            )
            if (cpuInit.isSuccess) {
                currentModelPath = path
                currentContextLength = contextLength
                loadedModelId = model.id
                activeBackend = HardwareBackend.CPU
                return@withContext EngineLoadResult.Success(
                    actualBackend = HardwareBackend.CPU,
                    fallbackNotice = "Android Emulator GPU delegate unsupported; running LiteRT-LM on CPU ($cpuThreads threads).",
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
            useFp16Activations = requestedBackend == HardwareBackend.GPU && tuning.useFp16Activations,
        )

        if (firstTry.isSuccess) {
            currentModelPath = path
            currentContextLength = contextLength
            loadedModelId = model.id
            activeBackend = requestedBackend
            return@withContext EngineLoadResult.Success(actualBackend = requestedBackend)
        }

        // Automatic fallback from GPU (OpenCL) to CPU if GPU initialization fails
        if (requestedBackend == HardwareBackend.GPU) {
            val gpuError = firstTry.exceptionOrNull()?.message ?: "GPU initialization failed"
            val cpuRetry = initializeInternal(
                modelPath = path,
                backend = HardwareBackend.CPU,
                contextLength = contextLength,
                cpuThreads = cpuThreads,
                useFp16Activations = false,
            )
            if (cpuRetry.isSuccess) {
                currentModelPath = path
                currentContextLength = contextLength
                loadedModelId = model.id
                activeBackend = HardwareBackend.CPU
                return@withContext EngineLoadResult.Success(
                    actualBackend = HardwareBackend.CPU,
                    fallbackNotice = "GPU unavailable ($gpuError). Running on CPU ($cpuThreads threads).",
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
        useFp16Activations: Boolean,
    ): Result<Unit> {
        val primary = tryInitEngine(
            modelPath = modelPath,
            backend = backend,
            contextLength = contextLength,
            cpuThreads = cpuThreads,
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
            activationDataType = null,
        )
    }

    private fun tryInitEngine(
        modelPath: String,
        backend: HardwareBackend,
        contextLength: Int,
        cpuThreads: Int,
        activationDataType: ActivationDataType?,
    ): Result<Unit> = runCatching {
        ensureNativeLibraryLoaded()
        val litertBackend = when (backend) {
            HardwareBackend.GPU -> Backend.GPU()
            HardwareBackend.CPU -> Backend.CPU(threadCount = cpuThreads)
        }
        val config = EngineConfig(
            modelPath = modelPath,
            backend = litertBackend,
            maxNumTokens = contextLength,
            cacheDir = appContext.cacheDir.path,
            activationDataType = activationDataType,
        )
        val created = Engine(config)
        created.initialize()
        engine = created
    }

    override fun generateStream(
        history: List<ChatTurn>,
        userPrompt: String,
        systemInstruction: String,
        tuning: InferenceTuningConfig,
        conversationId: Long?,
    ): Flow<String> = flow {
        val activeEngine = engine ?: throw IllegalStateException("LiteRT-LM engine not loaded.")
        isGenerating.set(true)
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
                        useFp16Activations = tuning.useFp16Activations,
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
