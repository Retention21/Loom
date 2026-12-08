package com.example.llm

import com.example.data.local.ImportedModelEntity
import com.example.data.model.FallbackNoticeEvent
import com.example.data.model.HardwareBackend
import com.example.data.model.InferenceEngineType
import com.example.data.model.InferenceTuningConfig
import com.example.data.model.LoadedArchitectureMetadata
import com.example.data.model.MessageRole
import kotlinx.coroutines.flow.Flow

data class ChatTurn(
    val role: MessageRole,
    val content: String,
)

class NonShiftableContextOverflowException(message: String) : IllegalStateException(message)

sealed class EngineLoadResult {
    data class Success(
        val actualBackend: HardwareBackend,
        val fallbackNotice: String? = null,
        val architecture: LoadedArchitectureMetadata? = null,
        val fallbackNotices: List<FallbackNoticeEvent> = emptyList(),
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
    val loadedArchitecture: LoadedArchitectureMetadata?
        get() = null
    val fallbackNotices: List<FallbackNoticeEvent>
        get() = emptyList()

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
    ): Flow<String>

    suspend fun generateSingleShot(
        prompt: String,
        systemInstruction: String,
        tuning: InferenceTuningConfig,
        maxTokens: Int = 220,
    ): String

    fun consumeLastTurnBenchmark(): EngineTurnBenchmark? = null

    fun currentContextOccupancy(): Pair<Int, Int>? = null

    suspend fun resetConversationCache() = Unit

    suspend fun cancelGeneration()

    suspend fun release()
}
