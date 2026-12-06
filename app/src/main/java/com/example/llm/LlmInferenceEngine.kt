package com.example.llm

import com.example.data.local.ImportedModelEntity
import com.example.data.model.HardwareBackend
import com.example.data.model.InferenceEngineType
import com.example.data.model.InferenceTuningConfig
import com.example.data.model.MessageRole
import kotlinx.coroutines.flow.Flow

data class ChatTurn(
    val role: MessageRole,
    val content: String,
)

sealed class EngineLoadResult {
    data class Success(
        val actualBackend: HardwareBackend,
        val fallbackNotice: String? = null,
    ) : EngineLoadResult()

    data class Failure(val errorMessage: String) : EngineLoadResult()
}

data class EngineTurnBenchmark(
    val decodeTokensPerSecond: Double,
    val timeToFirstTokenMs: Long,
    val decodeTokenCount: Int,
    val prefillTokensPerSecond: Double = 0.0,
    val prefillTokenCount: Int = 0,
)

interface LlmInferenceEngine {
    val engineType: InferenceEngineType
    val activeBackend: HardwareBackend
    val loadedModelId: Long?
    val runtimeDetail: String?
        get() = null
    val supportsAudioInput: Boolean
        get() = false
    val supportsNativeAudioGen: Boolean
        get() = false

    suspend fun loadModel(
        model: ImportedModelEntity,
        contextLength: Int,
        tuning: InferenceTuningConfig,
    ): EngineLoadResult

    fun generateStream(
        history: List<ChatTurn>,
        userPrompt: String,
        systemInstruction: String,
        tuning: InferenceTuningConfig,
        conversationId: Long? = null,
        loreContext: String = "",
        audioFilePath: String? = null,
        outputAudioPath: String? = null,
    ): Flow<String>

    suspend fun generateSingleShot(
        prompt: String,
        systemInstruction: String,
        tuning: InferenceTuningConfig,
        maxTokens: Int = 220,
    ): String

    fun consumeLastTurnBenchmark(): EngineTurnBenchmark? = null

    fun consumeLastGeneratedAudioPath(): String? = null

    suspend fun resetConversationCache() = Unit

    suspend fun cancelGeneration()

    suspend fun release()
}
