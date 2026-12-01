package com.example.llm

import android.content.Context
import com.example.data.local.ImportedModelEntity
import com.example.data.model.HardwareBackend
import com.example.data.model.InferenceEngineType
import com.example.data.model.InferenceTuningConfig
import com.example.data.model.MessageRole
import com.example.data.model.ModelFormat
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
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

class LiteRtLmEngineAdapter(
    private val appContext: Context,
) : LlmInferenceEngine {

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "PocketLM-LiteRT").apply { priority = Thread.NORM_PRIORITY }
    }
    private val dispatcher = executor.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    private var engine: Engine? = null
    private var conversation: Conversation? = null
    private var currentModelPath: String? = null
    private val isGenerating = AtomicBoolean(false)

    override val engineType: InferenceEngineType = InferenceEngineType.LITERT_LM

    @Volatile
    override var activeBackend: HardwareBackend = HardwareBackend.CPU
        private set

    @Volatile
    override var loadedModelId: Long? = null
        private set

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

        val requestedBackend = model.preferredBackend
        val firstTry = initializeInternal(
            modelPath = path,
            backend = requestedBackend,
            contextLength = contextLength,
        )

        if (firstTry.isSuccess) {
            currentModelPath = path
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
            )
            if (cpuRetry.isSuccess) {
                currentModelPath = path
                loadedModelId = model.id
                activeBackend = HardwareBackend.CPU
                return@withContext EngineLoadResult.Success(
                    actualBackend = HardwareBackend.CPU,
                    fallbackNotice = "GPU unavailable ($gpuError). Running on CPU.",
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
    ): Result<Unit> = runCatching {
        val litertBackend = when (backend) {
            HardwareBackend.GPU -> Backend.GPU()
            HardwareBackend.CPU -> Backend.CPU()
        }
        val config = EngineConfig(
            modelPath = modelPath,
            backend = litertBackend,
            maxNumTokens = contextLength,
            cacheDir = appContext.cacheDir.path,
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
    ): Flow<String> = flow {
        val activeEngine = engine ?: throw IllegalStateException("LiteRT-LM engine not loaded.")
        isGenerating.set(true)
        var localConversation: Conversation? = null
        try {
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
            localConversation = activeEngine.createConversation(convConfig)
            conversation = localConversation

            var emittedAny = false
            try {
                localConversation.sendMessageAsync(userPrompt).collect { msgChunk ->
                    val chunkText = msgChunk.toString()
                    if (chunkText.isNotEmpty()) {
                        emittedAny = true
                        emit(chunkText)
                    }
                }
            } catch (gpuRuntimeErr: Exception) {
                if (gpuRuntimeErr is CancellationException) throw gpuRuntimeErr
                // Handle OpenCL failure on first GPU inference by falling back to CPU cleanly
                if (!emittedAny && activeBackend == HardwareBackend.GPU && currentModelPath != null) {
                    localConversation.close()
                    conversation = null
                    engine?.close()
                    engine = null

                    val fallbackInit = initializeInternal(
                        modelPath = currentModelPath!!,
                        backend = HardwareBackend.CPU,
                        contextLength = tuning.chatContextLength,
                    )
                    if (fallbackInit.isFailure) throw gpuRuntimeErr
                    activeBackend = HardwareBackend.CPU
                    val cpuEngine = engine!!
                    val retryConv = cpuEngine.createConversation(convConfig)
                    localConversation = retryConv
                    conversation = retryConv
                    retryConv.sendMessageAsync(userPrompt).collect { msgChunk ->
                        val chunkText = msgChunk.toString()
                        if (chunkText.isNotEmpty()) emit(chunkText)
                    }
                } else {
                    throw gpuRuntimeErr
                }
            }
        } finally {
            isGenerating.set(false)
            runCatching { localConversation?.close() }
            if (conversation === localConversation) {
                conversation = null
            }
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
        }
    }

    override suspend fun cancelGeneration() {
        withContext(dispatcher) {
            runCatching { conversation?.cancelProcess() }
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
        runCatching { conversation?.close() }
        conversation = null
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
