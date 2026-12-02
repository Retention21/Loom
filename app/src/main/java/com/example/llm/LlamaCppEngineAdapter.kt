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
import com.llamatik.core.platform.LlamaSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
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

internal object LlamaPromptContinuationHelper {
    fun extractIncrementalDelta(
        previousPromptPlusReply: String,
        newFullPrompt: String,
    ): String? {
        if (previousPromptPlusReply.isEmpty()) return null
        if (!newFullPrompt.startsWith(previousPromptPlusReply)) return null
        val delta = newFullPrompt.substring(previousPromptPlusReply.length)
        return delta.takeIf { it.isNotEmpty() }
    }
}

class LlamaCppEngineAdapter(
    private val appContext: Context,
    private val onLocalPathStaged: (suspend (Long, String) -> Unit)? = null,
    private val onStatusUpdate: ((String) -> Unit)? = null,
) : LlmInferenceEngine {

    private data class SessionSnapshot(
        val conversationId: Long,
        val modelId: Long,
        val systemInstruction: String,
        val lastFormattedPrompt: String,
        val lastReplyRaw: String,
        val recordedTurns: List<ChatTurn>,
        val expectedNextHistorySize: Int,
        val approxTokenCount: Int,
    )

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "Loom-LlamaCpp").apply { priority = Thread.NORM_PRIORITY }
    }
    // Single-threaded native dispatcher serializing all JNI calls to LlamaBridge / LlamaSession
    private val dispatcher = executor.asCoroutineDispatcher()
    private val hintHelper = PerformanceHintHelper(appContext)

    private var activePfd: ParcelFileDescriptor? = null
    private var activeSession: LlamaSession? = null
    private var sessionSnapshot: SessionSnapshot? = null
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
                onModelInitialized(model.id, contextLength)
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
                onModelInitialized(model.id, contextLength)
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
            onModelInitialized(model.id, contextLength)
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

    private fun onModelInitialized(modelId: Long, contextLength: Int) {
        isModelLoaded.set(true)
        loadedContextLength = contextLength
        loadedModelId = modelId
        activeBackend = HardwareBackend.CPU
        sessionSnapshot = null
        activeSession = runCatching { LlamaBridge.createSession("loom-chat") }.getOrNull()
    }

    override fun generateStream(
        history: List<ChatTurn>,
        userPrompt: String,
        systemInstruction: String,
        tuning: InferenceTuningConfig,
        conversationId: Long?,
        loreContext: String,
    ): Flow<String> = channelFlow {
        if (!isModelLoaded.get()) {
            throw IllegalStateException("llama.cpp model not loaded.")
        }

        val tokenChannel = Channel<String>(Channel.UNLIMITED)
        val errorRef = AtomicReference<String?>(null)
        isGenerating.set(true)

        val effectiveUserPrompt = if (loreContext.isNotBlank()) {
            "[Active Lore Context]\n$loreContext\n\n$userPrompt"
        } else {
            userPrompt
        }

        // Launch blocking JNI generation strictly on the native worker thread while channelFlow collects
        // on Dispatchers.Default so tokens arrive immediately without waiting for generation completion.
        val generationJob = launch(dispatcher) {
            val boost = hintHelper.beginForCurrentThread()
            val rawReply = StringBuilder()
            var generatedCleanly = false

            val streamCallback = object : GenStream {
                override fun onDelta(delta: String) {
                    if (delta.isNotEmpty()) {
                        rawReply.append(delta)
                        tokenChannel.trySend(delta)
                    }
                }

                override fun onComplete() {
                    generatedCleanly = true
                    tokenChannel.close()
                }

                override fun onError(message: String) {
                    errorRef.compareAndSet(null, message)
                    tokenChannel.close()
                }
            }

            try {
                applyBridgeParams(
                    contextLength = loadedContextLength,
                    tuning = tuning,
                    temperature = tuning.temperature,
                    topK = tuning.topK,
                    topP = tuning.topP,
                    maxTokens = tuning.maxGenerateTokens,
                )

                val session = activeSession
                val prev = sessionSnapshot
                val currentModelId = loadedModelId
                val replyBudget = tuning.maxGenerateTokens.coerceAtLeast(128)
                val estDeltaTokens = (effectiveUserPrompt.length / 3) + 32

                var continuationDelta: String? = null
                var candidateFullTranscript: String? = null
                var usedIncrementalContinuation = false

                if (session != null &&
                    prev != null &&
                    conversationId != null &&
                    currentModelId != null &&
                    prev.conversationId == conversationId &&
                    prev.modelId == currentModelId &&
                    prev.systemInstruction == systemInstruction &&
                    history.size == prev.expectedNextHistorySize &&
                    history.lastOrNull()?.content?.trim() == prev.lastReplyRaw.trim() &&
                    (prev.approxTokenCount + estDeltaTokens + replyBudget) < loadedContextLength
                ) {
                    val fullWithContinuation = formatChatPrompt(
                        history = prev.recordedTurns,
                        userPrompt = effectiveUserPrompt,
                        systemInstruction = systemInstruction,
                        capHistory = false,
                    )
                    val delta = LlamaPromptContinuationHelper.extractIncrementalDelta(
                        previousPromptPlusReply = prev.lastFormattedPrompt + prev.lastReplyRaw,
                        newFullPrompt = fullWithContinuation,
                    )
                    if (delta != null) {
                        continuationDelta = delta
                        candidateFullTranscript = fullWithContinuation
                        usedIncrementalContinuation = true
                    }
                }

                val sentPrompt = if (usedIncrementalContinuation && continuationDelta != null) {
                    continuationDelta
                } else {
                    session?.let { runCatching { it.reset() } }
                    sessionSnapshot = null
                    val freshHistory = history.takeLast(8)
                    val freshPrompt = formatChatPrompt(
                        history = freshHistory,
                        userPrompt = effectiveUserPrompt,
                        systemInstruction = systemInstruction,
                        capHistory = false,
                    )
                    candidateFullTranscript = freshPrompt
                    freshPrompt
                }

                if (session != null) {
                    session.stream(sentPrompt, streamCallback)
                } else {
                    LlamaBridge.generateStream(sentPrompt, streamCallback)
                }

                val replyText = rawReply.toString()
                if (generatedCleanly &&
                    errorRef.get().isNullOrBlank() &&
                    replyText.isNotEmpty() &&
                    session != null &&
                    conversationId != null &&
                    currentModelId != null &&
                    candidateFullTranscript != null
                ) {
                    val baseTurns = if (usedIncrementalContinuation && prev != null) {
                        prev.recordedTurns
                    } else {
                        history.takeLast(8)
                    }
                    val baseTokens = if (usedIncrementalContinuation && prev != null) {
                        prev.approxTokenCount
                    } else {
                        0
                    }
                    sessionSnapshot = SessionSnapshot(
                        conversationId = conversationId,
                        modelId = currentModelId,
                        systemInstruction = systemInstruction,
                        lastFormattedPrompt = candidateFullTranscript,
                        lastReplyRaw = replyText,
                        recordedTurns = baseTurns +
                            ChatTurn(MessageRole.USER, effectiveUserPrompt) +
                            ChatTurn(MessageRole.ASSISTANT, replyText),
                        expectedNextHistorySize = history.size + 2,
                        approxTokenCount = baseTokens + (sentPrompt.length / 3) + (replyText.length / 3) + 8,
                    )
                } else if (!generatedCleanly || !errorRef.get().isNullOrBlank()) {
                    session?.let { runCatching { it.reset() } }
                    sessionSnapshot = null
                }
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
            cancelActiveNative()
            sessionSnapshot = null
            throw ce
        } finally {
            withContext(NonCancellable) {
                if (generationJob.isActive) {
                    cancelActiveNative()
                    sessionSnapshot = null
                }
                generationJob.join()
                isGenerating.set(false)
                tokenChannel.close()
            }
        }
    }.flowOn(Dispatchers.Default)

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
        activeSession?.let { runCatching { it.reset() } }
        sessionSnapshot = null

        val boost = hintHelper.beginForCurrentThread()
        val output = StringBuilder()
        val errorRef = AtomicReference<String?>(null)

        val formattedPrompt = formatChatPrompt(emptyList(), prompt, systemInstruction, capHistory = false)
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
            minOf(512, contextLength.coerceAtLeast(64)),
            0,
        )
    }

    private fun formatChatPrompt(
        history: List<ChatTurn>,
        userPrompt: String,
        systemInstruction: String,
        capHistory: Boolean = true,
    ): String {
        val turnsToUse = if (capHistory) history.takeLast(8) else history
        val pairs = buildList {
            if (systemInstruction.isNotBlank()) {
                add("system" to systemInstruction)
            }
            turnsToUse.forEach { turn ->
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
            turnsToUse.forEach { turn ->
                val role = if (turn.role == MessageRole.USER) "user" else "assistant"
                append("<|im_start|>").append(role).append("\n")
                    .append(turn.content).append("<|im_end|>\n")
            }
            append("<|im_start|>user\n").append(userPrompt).append("<|im_end|>\n")
            append("<|im_start|>assistant\n")
        }
    }

    private fun cancelActiveNative() {
        runCatching { activeSession?.cancel() }
        runCatching { LlamaBridge.nativeCancelGenerate() }
    }

    override suspend fun cancelGeneration() {
        if (isGenerating.get()) {
            cancelActiveNative()
        }
    }

    override suspend fun release() {
        if (isGenerating.get()) {
            cancelActiveNative()
        }
        withContext(dispatcher) {
            releaseInternal()
        }
    }

    private fun releaseInternal() {
        sessionSnapshot = null
        runCatching { activeSession?.close() }
        activeSession = null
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
