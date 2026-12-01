package com.example.llm

import android.content.Context
import android.net.Uri
import com.example.data.local.ImportedModelEntity
import com.example.data.model.HardwareBackend
import com.example.data.model.InferenceEngineType
import com.example.data.model.InferenceTuningConfig
import com.example.data.model.MessageRole
import com.example.data.model.ModelFormat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.nehuatl.llamacpp.LlamaAndroid
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class LlamaCppEngineAdapter(
    private val appContext: Context,
) : LlmInferenceEngine {

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "PocketLM-LlamaCpp").apply { priority = Thread.NORM_PRIORITY }
    }
    private val dispatcher = executor.asCoroutineDispatcher()
    private val llama = LlamaAndroid(appContext.contentResolver)

    private var contextId: Int? = null
    private val isGenerating = AtomicBoolean(false)
    private val activeTokenChannel = AtomicReference<Channel<String>?>(null)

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

        val params = mutableMapOf<String, Any>(
            "n_ctx" to contextLength,
            "n_threads" to tuning.cpuThreads.coerceIn(1, 8),
            "n_batch" to 256,
            "use_mmap" to tuning.useMmap,
            "use_mlock" to false,
            "flash_attn" to true,
            "n_gpu_layers" to 0,
            "embedding" to false,
        )

        val localPath = model.localPath
        if (!localPath.isNullOrBlank() && File(localPath).exists()) {
            params["model"] = localPath
        } else {
            val uri = Uri.parse(model.uriString)
            val fd = runCatching {
                appContext.contentResolver.openFileDescriptor(uri, "r")?.detachFd()
            }.getOrNull() ?: return@withContext EngineLoadResult.Failure(
                "Unable to access GGUF file descriptor. Please re-import the model."
            )
            params["model"] = model.uriString
            params["model_fd"] = fd
        }

        val result = runCatching {
            llama.startEngine(params) { tokenText ->
                if (tokenText.isNotEmpty()) {
                    activeTokenChannel.get()?.trySend(tokenText)
                }
            }
        }

        val map = result.getOrNull()
        val id = (map?.get("contextId") as? Number)?.toInt()
        if (result.isFailure || id == null) {
            val err = result.exceptionOrNull()?.message ?: "Failed to initialize llama.cpp context."
            return@withContext EngineLoadResult.Failure(err)
        }

        contextId = id
        loadedModelId = model.id
        activeBackend = HardwareBackend.CPU
        EngineLoadResult.Success(
            actualBackend = HardwareBackend.CPU,
            fallbackNotice = fallbackNotice,
        )
    }

    override fun generateStream(
        history: List<ChatTurn>,
        userPrompt: String,
        systemInstruction: String,
        tuning: InferenceTuningConfig,
    ): Flow<String> = channelFlow {
        val ctxId = contextId ?: throw IllegalStateException("llama.cpp model not loaded.")
        val tokenChannel = Channel<String>(Channel.UNLIMITED)
        activeTokenChannel.set(tokenChannel)
        isGenerating.set(true)

        val formattedPrompt = formatChatPrompt(ctxId, history, userPrompt, systemInstruction)
        val completionParams = mapOf<String, Any>(
            "prompt" to formattedPrompt,
            "temperature" to tuning.temperature.toDouble(),
            "top_k" to tuning.topK,
            "top_p" to tuning.topP.toDouble(),
            "n_predict" to tuning.maxGenerateTokens,
            "emit_partial_completion" to true,
            "stop" to listOf("<|im_end|>", "<|eot_id|>", "</s>", "<end_of_turn>"),
        )

        val completionJob = launch(dispatcher) {
            try {
                llama.launchCompletion(ctxId, completionParams)
            } finally {
                tokenChannel.close()
            }
        }

        try {
            for (token in tokenChannel) {
                send(token)
            }
            completionJob.join()
        } catch (ce: CancellationException) {
            runCatching { llama.stopCompletion(ctxId) }
            throw ce
        } finally {
            isGenerating.set(false)
            activeTokenChannel.compareAndSet(tokenChannel, null)
            tokenChannel.close()
        }
    }.flowOn(dispatcher)

    override suspend fun generateSingleShot(
        prompt: String,
        systemInstruction: String,
        tuning: InferenceTuningConfig,
        maxTokens: Int,
    ): String = withContext(dispatcher) {
        val ctxId = contextId ?: throw IllegalStateException("llama.cpp model not loaded.")
        isGenerating.set(true)
        val output = StringBuilder()
        val collectorChannel = Channel<String>(Channel.UNLIMITED)
        activeTokenChannel.set(collectorChannel)

        val formatted = formatChatPrompt(ctxId, emptyList(), prompt, systemInstruction)
        val params = mapOf<String, Any>(
            "prompt" to formatted,
            "temperature" to 0.2,
            "top_k" to 20,
            "top_p" to 0.85,
            "n_predict" to maxTokens,
            "emit_partial_completion" to true,
            "stop" to listOf("<|im_end|>", "<|eot_id|>", "</s>", "<end_of_turn>"),
        )

        try {
            val result = llama.launchCompletion(ctxId, params)
            while (true) {
                val chunk = collectorChannel.tryReceive().getOrNull() ?: break
                output.append(chunk)
            }
            if (output.isNotEmpty()) {
                output.toString()
            } else {
                (result?.get("text") as? String).orEmpty()
            }
        } finally {
            isGenerating.set(false)
            activeTokenChannel.compareAndSet(collectorChannel, null)
            collectorChannel.close()
        }
    }

    private suspend fun formatChatPrompt(
        ctxId: Int,
        history: List<ChatTurn>,
        userPrompt: String,
        systemInstruction: String,
    ): String {
        val messages = buildList {
            if (systemInstruction.isNotBlank()) {
                add(mapOf("role" to "system", "content" to systemInstruction))
            }
            history.takeLast(8).forEach { turn ->
                val roleStr = when (turn.role) {
                    MessageRole.USER -> "user"
                    MessageRole.ASSISTANT -> "assistant"
                    MessageRole.SYSTEM -> "system"
                }
                add(mapOf("role" to roleStr, "content" to turn.content))
            }
            add(mapOf("role" to "user", "content" to userPrompt))
        }

        val templated = runCatching {
            llama.getFormattedChat(ctxId, messages, "").firstOrNull()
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
        val ctxId = contextId ?: return
        runCatching { llama.stopCompletion(ctxId) }
    }

    override suspend fun release() {
        withContext(dispatcher) {
            releaseInternal()
        }
    }

    private suspend fun releaseInternal() {
        val ctxId = contextId ?: return
        if (isGenerating.get()) {
            runCatching { llama.stopCompletion(ctxId) }
        }
        activeTokenChannel.getAndSet(null)?.close()
        runCatching { llama.releaseContext(ctxId) }
        contextId = null
        loadedModelId = null
    }

    fun shutdownExecutor() {
        executor.shutdown()
    }
}
