package com.example.llm

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.example.data.local.ImportedModelEntity
import com.example.data.model.HardwareBackend
import com.example.data.model.InferenceEngineType
import com.example.data.model.InferenceTuningConfig
import com.example.data.model.MessageRole
import com.example.data.model.ModelFormat
import com.llamatik.core.platform.GenStream
import com.llamatik.core.platform.LlamaBridge
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class LlamaCppEngineAdapter(
    private val appContext: Context,
    private val onLocalPathStaged: (suspend (Long, String) -> Unit)? = null,
    private val onStatusUpdate: ((String) -> Unit)? = null,
) : LlmInferenceEngine {

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "Loom-LlamaCpp").apply { priority = Thread.NORM_PRIORITY }
    }
    private val dispatcher = executor.asCoroutineDispatcher()
    private val hintHelper = PerformanceHintHelper(appContext)

    private var activePfd: ParcelFileDescriptor? = null
    private var loadedContextLength: Int = 2048
    private val isModelLoaded = AtomicBoolean(false)
    private val isGenerating = AtomicBoolean(false)

    override val engineType: InferenceEngineType = InferenceEngineType.LLAMA_CPP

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
        if (model.format != ModelFormat.GGUF) {
            return@withContext EngineLoadResult.Failure(
                "llama.cpp only supports .gguf models. Switch engine to LiteRT-LM for .litertlm."
            )
        }

        releaseInternal()

        val fallbackNotice = if (model.preferredBackend == HardwareBackend.GPU) {
            "GPU acceleration uses LiteRT-LM; llama.cpp is running on optimized ARM CPU (NEON/mmap)."
        } else {
            null
        }

        applyBridgeParams(
            contextLength = contextLength,
            tuning = tuning,
            temperature = tuning.temperature,
            topK = tuning.topK,
            topP = tuning.topP,
            maxTokens = tuning.maxGenerateTokens,
        )

        val existingLocalPath = model.localPath?.takeIf { it.isNotBlank() && File(it).exists() }
        if (existingLocalPath != null) {
            if (!ModelStorageHelper.verifyGgufFileMagic(existingLocalPath)) {
                return@withContext EngineLoadResult.Failure(
                    "Invalid GGUF header in ${model.displayName}. The file may be corrupted or incomplete."
                )
            }
            val loaded = runCatching { LlamaBridge.initGenerateModel(existingLocalPath) }
            if (loaded.getOrDefault(false)) {
                isModelLoaded.set(true)
                loadedContextLength = contextLength
                loadedModelId = model.id
                activeBackend = HardwareBackend.CPU
                return@withContext EngineLoadResult.Success(
                    actualBackend = HardwareBackend.CPU,
                    fallbackNotice = fallbackNotice,
                )
            }
            val cause = loaded.exceptionOrNull()?.message
            return@withContext EngineLoadResult.Failure(
                cause ?: "Failed to initialize llama.cpp context for ${model.displayName} (n_ctx=$contextLength). Check available RAM or lower n_ctx."
            )
        }

        val uri = Uri.parse(model.uriString)
        if (!ModelStorageHelper.verifyGgufUriMagic(appContext, uri)) {
            return@withContext EngineLoadResult.Failure(
                "Unable to verify GGUF header for ${model.displayName}. Ensure read permission is valid and the download completed."
            )
        }

        // 1. Try zero-copy SAF file descriptor path (/proc/self/fd/<fd>) first
        val pfd = ModelStorageHelper.openReadOnlyFd(appContext, uri)
        if (pfd != null) {
            val fdPath = "/proc/self/fd/${pfd.fd}"
            val fdResult = runCatching { LlamaBridge.initGenerateModel(fdPath) }
            if (fdResult.getOrDefault(false)) {
                activePfd = pfd
                isModelLoaded.set(true)
                loadedContextLength = contextLength
                loadedModelId = model.id
                activeBackend = HardwareBackend.CPU
                return@withContext EngineLoadResult.Success(
                    actualBackend = HardwareBackend.CPU,
                    fallbackNotice = fallbackNotice,
                )
            }
            runCatching { pfd.close() }
        }

        // 2. Provider didn't allow mmap on /proc/self/fd/<fd>: stage once into app-private storage and retry
        onStatusUpdate?.invoke("Staging ${model.displayName} for mmap...")
        val stagedResult = runCatching {
            ModelStorageHelper.stageModelToPrivateStorage(
                context = appContext,
                uri = uri,
                fileName = model.displayName,
                totalBytes = model.fileSizeBytes,
                onProgress = { pct ->
                    onStatusUpdate?.invoke("Staging ${model.displayName} (${(pct * 100).toInt()}%)...")
                },
            )
        }
        val stagedPath = stagedResult.getOrNull()
            ?: return@withContext EngineLoadResult.Failure(
                "Failed to stage GGUF file: ${stagedResult.exceptionOrNull()?.message ?: "IO error"}"
            )

        onLocalPathStaged?.invoke(model.id, stagedPath)

        onStatusUpdate?.invoke("Loading ${model.displayName} (llama.cpp)...")
        applyBridgeParams(
            contextLength = contextLength,
            tuning = tuning,
            temperature = tuning.temperature,
            topK = tuning.topK,
            topP = tuning.topP,
            maxTokens = tuning.maxGenerateTokens,
        )

        val retryLoaded = runCatching { LlamaBridge.initGenerateModel(stagedPath) }
        if (retryLoaded.getOrDefault(false)) {
            isModelLoaded.set(true)
            loadedContextLength = contextLength
            loadedModelId = model.id
            activeBackend = HardwareBackend.CPU
            return@withContext EngineLoadResult.Success(
                actualBackend = HardwareBackend.CPU,
                fallbackNotice = fallbackNotice
                    ?: "Staged ${model.displayName} locally for mmap after provider FD fallback.",
            )
        }

        val err = retryLoaded.exceptionOrNull()?.message
            ?: "Failed to initialize llama.cpp context for ${model.displayName} (n_ctx=$contextLength). Ensure free RAM is sufficient or reduce n_ctx in Tuning."
        EngineLoadResult.Failure(err)
    }

    override fun generateStream(
        history: List<ChatTurn>,
        userPrompt: String,
        systemInstruction: String,
        tuning: InferenceTuningConfig,
        conversationId: Long?,
    ): Flow<String> = channelFlow {
        if (!isModelLoaded.get()) {
            throw IllegalStateException("llama.cpp model not loaded.")
        }

        val tokenChannel = Channel<String>(Channel.UNLIMITED)
        val errorRef = AtomicReference<String?>(null)
        isGenerating.set(true)

        val formattedPrompt = formatChatPrompt(history, userPrompt, systemInstruction)
        applyBridgeParams(
            contextLength = loadedContextLength,
            tuning = tuning,
            temperature = tuning.temperature,
            topK = tuning.topK,
            topP = tuning.topP,
            maxTokens = tuning.maxGenerateTokens,
        )

        val streamCallback = object : GenStream {
            override fun onDelta(delta: String) {
                if (delta.isNotEmpty()) {
                    tokenChannel.trySend(delta)
                }
            }

            override fun onComplete() {
                tokenChannel.close()
            }

            override fun onError(message: String) {
                errorRef.compareAndSet(null, message)
                tokenChannel.close()
            }
        }

        val generationJob = launch(dispatcher) {
            val boost = hintHelper.beginForCurrentThread()
            try {
                LlamaBridge.generateStream(formattedPrompt, streamCallback)
            } finally {
                runCatching { boost.close() }
                tokenChannel.close()
            }
        }

        try {
            for (token in tokenChannel) {
                send(token)
            }
            generationJob.join()
            errorRef.get()?.takeIf { it.isNotBlank() }?.let { err ->
                throw IllegalStateException(err)
            }
        } catch (ce: CancellationException) {
            runCatching { LlamaBridge.nativeCancelGenerate() }
            throw ce
        } finally {
            isGenerating.set(false)
            tokenChannel.close()
        }
    }.flowOn(dispatcher)

    override suspend fun generateSingleShot(
        prompt: String,
        systemInstruction: String,
        tuning: InferenceTuningConfig,
        maxTokens: Int,
    ): String = withContext(dispatcher) {
        if (!isModelLoaded.get()) {
            throw IllegalStateException("llama.cpp model not loaded.")
        }

        isGenerating.set(true)
        val boost = hintHelper.beginForCurrentThread()
        val output = StringBuilder()
        val errorRef = AtomicReference<String?>(null)

        val formattedPrompt = formatChatPrompt(emptyList(), prompt, systemInstruction)
        applyBridgeParams(
            contextLength = loadedContextLength,
            tuning = tuning,
            temperature = 0.2f,
            topK = 20,
            topP = 0.85f,
            maxTokens = maxTokens,
        )

        val callback = object : GenStream {
            override fun onDelta(delta: String) {
                output.append(delta)
            }

            override fun onComplete() = Unit

            override fun onError(message: String) {
                errorRef.compareAndSet(null, message)
            }
        }

        try {
            LlamaBridge.generateStream(formattedPrompt, callback)
            errorRef.get()?.takeIf { it.isNotBlank() }?.let { err ->
                if (output.isEmpty()) throw IllegalStateException(err)
            }
            output.toString()
        } finally {
            runCatching { boost.close() }
            isGenerating.set(false)
        }
    }

    private fun applyBridgeParams(
        contextLength: Int,
        tuning: InferenceTuningConfig,
        temperature: Float,
        topK: Int,
        topP: Float,
        maxTokens: Int,
    ) {
        LlamaBridge.updateGenerateParams(
            temperature,
            maxTokens.coerceAtLeast(32),
            topP.coerceIn(0.05f, 1.0f),
            topK.coerceAtLeast(1),
            1.1f,
            contextLength.coerceAtLeast(256),
            tuning.cpuThreads.coerceIn(1, 8),
            tuning.useMmap,
            true,
            minOf(256, contextLength.coerceAtLeast(64)),
            0,
        )
    }

    private fun formatChatPrompt(
        history: List<ChatTurn>,
        userPrompt: String,
        systemInstruction: String,
    ): String {
        val pairs = buildList {
            if (systemInstruction.isNotBlank()) {
                add("system" to systemInstruction)
            }
            history.takeLast(8).forEach { turn ->
                val roleStr = when (turn.role) {
                    MessageRole.USER -> "user"
                    MessageRole.ASSISTANT -> "assistant"
                    MessageRole.SYSTEM -> "system"
                }
                add(roleStr to turn.content)
            }
            add("user" to userPrompt)
        }

        val templated = runCatching {
            LlamaBridge.applyChatTemplate(pairs, true)
        }.getOrNull()

        if (!templated.isNullOrBlank()) return templated

        // Compact ChatML fallback if GGUF lacks an embedded Jinja chat_template
        return buildString {
            if (systemInstruction.isNotBlank()) {
                append("<|im_start|>system\n").append(systemInstruction).append("<|im_end|>\n")
            }
            history.takeLast(8).forEach { turn ->
                val role = if (turn.role == MessageRole.USER) "user" else "assistant"
                append("<|im_start|>").append(role).append("\n")
                    .append(turn.content).append("<|im_end|>\n")
            }
            append("<|im_start|>user\n").append(userPrompt).append("<|im_end|>\n")
            append("<|im_start|>assistant\n")
        }
    }

    override suspend fun cancelGeneration() {
        if (isGenerating.get()) {
            runCatching { LlamaBridge.nativeCancelGenerate() }
        }
    }

    override suspend fun release() {
        if (isGenerating.get()) {
            runCatching { LlamaBridge.nativeCancelGenerate() }
        }
        withContext(dispatcher) {
            releaseInternal()
        }
    }

    private fun releaseInternal() {
        if (isModelLoaded.get()) {
            runCatching { LlamaBridge.shutdown() }
        }
        runCatching { activePfd?.close() }
        activePfd = null
        isModelLoaded.set(false)
        loadedModelId = null
    }

    fun shutdownExecutor() {
        executor.shutdown()
    }
}
