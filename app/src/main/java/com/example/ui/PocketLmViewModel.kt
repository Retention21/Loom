package com.example.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.AppDatabase
import com.example.data.local.ChatMessageEntity
import com.example.data.local.ConversationEntity
import com.example.data.local.ImportedModelEntity
import com.example.data.local.LorebookEntryEntity
import com.example.data.local.PocketLmRepository
import com.example.data.local.TuningPreferencesStore
import com.example.data.model.BenchmarkResult
import com.example.data.model.BenchmarkRunConfig
import com.example.data.model.DEFAULT_LOREBOOK_RULES
import com.example.data.model.FallbackCategory
import com.example.data.model.FallbackNoticeEvent
import com.example.data.model.HardwareBackend
import com.example.data.model.InferenceEngineType
import com.example.data.model.InferenceTelemetry
import com.example.data.model.InferenceTuningConfig
import com.example.data.model.MessageRole
import com.example.data.model.ModelFormat
import com.example.data.model.ModelRole
import com.example.data.model.PromptTemplatePreset
import com.example.llm.ActiveModelState
import com.example.llm.BenchmarkProgressState
import com.example.llm.ChatTurn
import com.example.llm.EngineLoadResult
import com.example.llm.InferenceCoordinator
import com.example.llm.LorebookEngineHelper
import com.example.llm.ModelStorageHelper
import com.example.llm.NonShiftableContextOverflowException
import com.example.llm.StreamPacerHelper
import com.example.llm.TelemetryHelper
import com.example.llm.ThoughtParser
import com.example.ui.theme.ThemePreference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ChatUiState(
    val activeConversationId: Long? = null,
    val isGenerating: Boolean = false,
    val streamingContent: String = "",
    val isImportingModel: Boolean = false,
    val importProgress: Float = 0f,
    val importFileName: String = "",
    val isUpdatingLorebook: Boolean = false,
    val activeLoreMatchCount: Int = 0,
    val shaderCacheSizeBytes: Long = 0L,
    val scrollToBottomNonce: Int = 0,
)

@OptIn(ExperimentalCoroutinesApi::class)
class PocketLmViewModel(application: Application) : AndroidViewModel(application) {

    private val db = AppDatabase.getInstance(application)
    private val tuningStore = TuningPreferencesStore(application)
    private val repository = PocketLmRepository(
        modelDao = db.modelDao(),
        conversationDao = db.conversationDao(),
        lorebookDao = db.lorebookDao(),
        tuningStore = tuningStore,
    )
    private val coordinator = InferenceCoordinator(application, repository)

    private val lifecycleFlushScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _uiState = MutableStateFlow(ChatUiState())
    val uiState: StateFlow<ChatUiState> = _uiState.asStateFlow()

    private val _snackbarEvents = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val snackbarEvents: SharedFlow<String> = _snackbarEvents.asSharedFlow()

    val models: StateFlow<List<ImportedModelEntity>> = repository.modelsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val conversations: StateFlow<List<ConversationEntity>> = repository.conversationsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val lorebookEntries: StateFlow<List<LorebookEntryEntity>> = repository.lorebookFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val tuningConfig: StateFlow<InferenceTuningConfig> = repository.tuningFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), InferenceTuningConfig())

    val modelState: StateFlow<ActiveModelState> = coordinator.modelState
    val telemetry: StateFlow<InferenceTelemetry> = coordinator.telemetry
    val benchmarkProgress: StateFlow<BenchmarkProgressState> = coordinator.benchmarkProgress

    private val _benchmarkResults = MutableStateFlow<List<BenchmarkResult>>(emptyList())
    val benchmarkResults: StateFlow<List<BenchmarkResult>> = _benchmarkResults.asStateFlow()

    val activeMessages: StateFlow<List<ChatMessageEntity>> = _uiState
        .flatMapLatest { state ->
            val id = state.activeConversationId
            if (id == null) flowOf(emptyList()) else repository.observeMessages(id)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private var generationJob: Job? = null

    init {
        viewModelScope.launch {
            conversations.collect { list ->
                if (_uiState.value.activeConversationId == null && list.isNotEmpty()) {
                    _uiState.update { it.copy(activeConversationId = list.first().id) }
                }
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            ModelStorageHelper.pruneNonInferenceTempCaches(application)
            refreshShaderCacheSize()
        }
    }

    fun refreshShaderCacheSize() {
        val bytes = ModelStorageHelper.getInferenceCacheSizeBytes(getApplication())
        _uiState.update { it.copy(shaderCacheSizeBytes = bytes) }
    }

    fun clearShaderCache() {
        viewModelScope.launch {
            val reclaimed = ModelStorageHelper.clearInferenceCache(
                context = getApplication(),
                includeShaderCache = true,
            )
            refreshShaderCacheSize()
            _snackbarEvents.tryEmit(
                if (reclaimed > 0L) {
                    "Cleared ${TelemetryHelper.formatBytes(reclaimed)} of shader cache."
                } else {
                    "Inference shader cache is already empty."
                }
            )
        }
    }

    fun startNewChat() {
        if (_uiState.value.isGenerating || benchmarkProgress.value.isRunning) return
        viewModelScope.launch {
            val id = repository.createConversation("New Chat")
            _uiState.update { it.copy(activeConversationId = id, streamingContent = "") }
        }
    }

    fun selectConversation(conversationId: Long) {
        if (_uiState.value.isGenerating || benchmarkProgress.value.isRunning) return
        _uiState.update { it.copy(activeConversationId = conversationId, streamingContent = "") }
    }

    fun deleteConversation(conversationId: Long) {
        viewModelScope.launch {
            repository.deleteConversation(conversationId)
            if (_uiState.value.activeConversationId == conversationId) {
                _uiState.update { it.copy(activeConversationId = null) }
            }
        }
    }

    fun importModelFromUri(uri: Uri, targetRole: ModelRole) {
        viewModelScope.launch(Dispatchers.IO) {
            val context = getApplication<Application>()
            val inspected = ModelStorageHelper.inspectUri(context, uri)
            if (inspected == null) {
                _snackbarEvents.tryEmit("Unsupported file. Please pick a .litertlm, .task, or .gguf model.")
                return@launch
            }

            val defaultEngine = when (inspected.format) {
                ModelFormat.LITERT_LM -> InferenceEngineType.LITERT_LM
                ModelFormat.GGUF -> InferenceEngineType.LLAMA_CPP
            }
            val defaultBackend = when (defaultEngine) {
                InferenceEngineType.LITERT_LM -> HardwareBackend.GPU
                InferenceEngineType.LLAMA_CPP -> HardwareBackend.CPU
            }

            var stagedPath: String? = null
            if (inspected.format == ModelFormat.LITERT_LM || !inspected.hasPersistablePermission) {
                _uiState.update {
                    it.copy(
                        isImportingModel = true,
                        importProgress = 0f,
                        importFileName = inspected.displayName,
                    )
                }
                val staged = runCatching {
                    ModelStorageHelper.stageModelToPrivateStorage(
                        context = context,
                        uri = uri,
                        fileName = inspected.displayName,
                        totalBytes = inspected.fileSizeBytes,
                        onProgress = { progress ->
                            _uiState.update { it.copy(importProgress = progress) }
                        },
                    )
                }
                _uiState.update { it.copy(isImportingModel = false, importProgress = 0f) }
                if (staged.isFailure) {
                    _snackbarEvents.tryEmit(
                        "Failed to import model: ${staged.exceptionOrNull()?.message ?: "IO error"}"
                    )
                    return@launch
                }
                stagedPath = staged.getOrNull()
            }

            val existingActive = repository.getActiveModelForRole(targetRole)
            val entity = ImportedModelEntity(
                displayName = inspected.displayName,
                uriString = uri.toString(),
                localPath = stagedPath,
                format = inspected.format,
                role = targetRole,
                fileSizeBytes = inspected.fileSizeBytes,
                preferredEngine = defaultEngine,
                preferredBackend = defaultBackend,
                isActiveForRole = existingActive == null,
            )
            repository.addImportedModel(entity)
            _snackbarEvents.tryEmit(
                "Imported ${inspected.displayName} (${inspected.format.label}) for ${targetRole.displayName}"
            )
        }
    }

    fun configureModelPreLoad(
        model: ImportedModelEntity,
        engine: InferenceEngineType,
        backend: HardwareBackend,
    ) {
        viewModelScope.launch {
            if (modelState.value.loadedModel?.id == model.id) {
                coordinator.unloadActiveModel()
                _snackbarEvents.tryEmit("Model unloaded so new engine/backend takes effect on load.")
            }
            val safeBackend = when (engine) {
                InferenceEngineType.LLAMA_CPP -> backend
                InferenceEngineType.LITERT_LM -> HardwareBackend.GPU
            }
            repository.updateEngineAndBackend(model.id, engine, safeBackend)
        }
    }

    fun updateModelPromptTemplate(model: ImportedModelEntity, preset: PromptTemplatePreset) {
        viewModelScope.launch {
            repository.updatePromptTemplateOverride(model.id, preset)
            if (modelState.value.loadedModel?.id == model.id) {
                coordinator.updateLoadedTemplatePreset(preset)
            }
            _snackbarEvents.tryEmit("${model.displayName} template set to ${preset.label}.")
        }
    }

    fun applyDimensity7200ProPreset() {
        updateTuning { it.withDimensity7200ProPreset() }
        _snackbarEvents.tryEmit(
            "Applied Dimensity 7200 Pro preset (2 decode / 4 prefill threads, 16 Vulkan layers, ubatch 256, Half KV)."
        )
    }

    fun assignModelRole(model: ImportedModelEntity, role: ModelRole) {
        viewModelScope.launch {
            if (modelState.value.loadedModel?.id == model.id && role != ModelRole.CHAT) {
                coordinator.unloadActiveModel()
            }
            repository.assignRoleAndActivate(model.id, role)
            _snackbarEvents.tryEmit("${model.displayName} assigned as ${role.displayName}.")
        }
    }

    fun loadChatModel(model: ImportedModelEntity) {
        if (_uiState.value.isGenerating || benchmarkProgress.value.isRunning) {
            _snackbarEvents.tryEmit("Stop active generation or benchmark before switching models.")
            return
        }
        viewModelScope.launch {
            repository.assignRoleAndActivate(model.id, ModelRole.CHAT)
            val refreshed = repository.getModelById(model.id) ?: model
            val result = coordinator.loadModel(
                model = refreshed,
                contextLength = tuningConfig.value.chatContextLength,
                tuning = tuningConfig.value,
            )
            refreshShaderCacheSize()
            when (result) {
                is EngineLoadResult.Success -> {
                    val detail = modelState.value.runtimeDetail?.let { " ($it)" }.orEmpty()
                    val notice = result.fallbackNotice
                        ?: "Loaded ${refreshed.displayName} (${refreshed.preferredEngine.displayName}$detail · ${result.actualBackend.name})"
                    _snackbarEvents.tryEmit(notice)
                }
                is EngineLoadResult.Failure -> {
                    _snackbarEvents.tryEmit("Load failed: ${result.errorMessage}")
                }
            }
        }
    }

    fun reloadActiveModelIfResident() {
        val resident = modelState.value.loadedModel ?: return
        loadChatModel(resident)
    }

    fun unloadActiveModel() {
        if (_uiState.value.isGenerating) {
            cancelGeneration()
        }
        viewModelScope.launch {
            coordinator.unloadActiveModel()
            _snackbarEvents.tryEmit("Model unloaded to reclaim RAM.")
        }
    }

    fun deleteModel(model: ImportedModelEntity) {
        viewModelScope.launch {
            if (modelState.value.loadedModel?.id == model.id) {
                coordinator.unloadActiveModel()
            }
            repository.deleteModel(model)
            _snackbarEvents.tryEmit("Removed ${model.displayName}.")
        }
    }

    fun sendMessage(rawText: String) {
        val text = rawText.trim()
        if (text.isEmpty() || _uiState.value.isGenerating || benchmarkProgress.value.isRunning) return

        if (text.equals("/lore update", ignoreCase = true) ||
            text.equals("update lorebook", ignoreCase = true) ||
            text.equals("update the lorebook", ignoreCase = true)
        ) {
            triggerManualLorebookUpdate()
            return
        }

        _uiState.update { it.copy(scrollToBottomNonce = it.scrollToBottomNonce + 1) }

        generationJob = viewModelScope.launch {
            val tuning = tuningConfig.value
            val convId = ensureActiveConversation(text.take(42))

            val ensureResult = coordinator.ensureChatModelLoaded(tuning)
            if (ensureResult is EngineLoadResult.Failure) {
                _snackbarEvents.tryEmit(ensureResult.errorMessage)
                return@launch
            }
            if (ensureResult is EngineLoadResult.Success && ensureResult.fallbackNotice != null) {
                _snackbarEvents.tryEmit(ensureResult.fallbackNotice)
            }

            val existingMessages = repository.getMessagesSnapshot(convId)
            repository.addMessage(convId, MessageRole.USER, text)
            val historyTurns = existingMessages.map { ChatTurn(it.role, it.content) }

            streamAndPersistReply(
                convId = convId,
                userPrompt = text,
                historyMessages = existingMessages,
                historyTurns = historyTurns,
                tuning = tuning,
            )
        }
    }

    private suspend fun ensureActiveConversation(initialTitle: String): Long {
        val currentId = _uiState.value.activeConversationId
        if (currentId != null) {
            val existingConv = repository.getConversation(currentId)
            val existingMessages = repository.getMessagesSnapshot(currentId)
            if (existingConv != null && existingConv.title == "New Chat" && existingMessages.isEmpty()) {
                repository.updateConversationTitle(currentId, initialTitle.take(42))
            }
            return currentId
        }
        val newId = repository.createConversation(title = initialTitle.take(42))
        _uiState.update { it.copy(activeConversationId = newId) }
        return newId
    }

    fun editUserMessageAndRegenerate(messageId: Long, rawNewContent: String) {
        val newText = rawNewContent.trim()
        if (newText.isEmpty() || _uiState.value.isGenerating || benchmarkProgress.value.isRunning) return
        val convId = _uiState.value.activeConversationId ?: return

        _uiState.update { it.copy(scrollToBottomNonce = it.scrollToBottomNonce + 1) }

        generationJob = viewModelScope.launch {
            val tuning = tuningConfig.value
            val ensureResult = coordinator.ensureChatModelLoaded(tuning)
            if (ensureResult is EngineLoadResult.Failure) {
                _snackbarEvents.tryEmit(ensureResult.errorMessage)
                return@launch
            }
            if (ensureResult is EngineLoadResult.Success && ensureResult.fallbackNotice != null) {
                _snackbarEvents.tryEmit(ensureResult.fallbackNotice)
            }

            coordinator.resetActiveConversationCache()

            val edited = repository.editUserMessageAndTruncateAfter(
                conversationId = convId,
                messageId = messageId,
                newContent = newText,
            )
            if (!edited) {
                _snackbarEvents.tryEmit("Unable to edit selected message.")
                return@launch
            }

            val remaining = repository.getMessagesSnapshot(convId)
            val historyBeforeEdited = remaining.filter { it.id != messageId }
            val historyTurns = historyBeforeEdited.map { ChatTurn(it.role, it.content) }

            streamAndPersistReply(
                convId = convId,
                userPrompt = newText,
                historyMessages = historyBeforeEdited,
                historyTurns = historyTurns,
                tuning = tuning,
            )
        }
    }

    private suspend fun streamAndPersistReply(
        convId: Long,
        userPrompt: String,
        historyMessages: List<ChatMessageEntity>,
        historyTurns: List<ChatTurn>,
        tuning: InferenceTuningConfig,
    ): String {
        var effectiveHistoryMessages = historyMessages
        var effectiveHistoryTurns = historyTurns

        val arch = modelState.value.architecture
        val isNonShiftable = arch != null && (!arch.canShift || arch.family.isRecurrentOrHybrid)
        val initialOccupancy = coordinator.getContextOccupancy()
        if (isNonShiftable && initialOccupancy != null && effectiveHistoryMessages.size >= 4) {
            val (curPos, nCtx) = initialOccupancy
            if (nCtx > 0 && curPos.toFloat() / nCtx.toFloat() >= 0.78f) {
                _uiState.update { it.copy(isUpdatingLorebook = true) }
                val rolloverRes = coordinator.executeLorebookUpdate(
                    conversationId = convId,
                    tuning = tuning,
                    turnWindow = 4,
                    keepChatModelUnloadedAfter = false,
                )
                _uiState.update { it.copy(isUpdatingLorebook = false) }
                coordinator.resetActiveConversationCache()
                val recentMessages = effectiveHistoryMessages.takeLast(4)
                effectiveHistoryMessages = recentMessages
                effectiveHistoryTurns = recentMessages.map { ChatTurn(it.role, it.content) }
                val updatedCount = rolloverRes.getOrNull() ?: 0
                coordinator.recordFallbackNotice(
                    FallbackNoticeEvent(
                        category = FallbackCategory.CONTEXT,
                        title = "Lorebook Rollover",
                        detail = "Recurrent context reached $curPos/$nCtx tokens; saved $updatedCount Lorebook fact(s), reset hidden state, and replayed recent turns.",
                    )
                )
            }
        }

        val loreEntries = repository.getEnabledLorebookEntries(convId)
        var matchedLore = LorebookEngineHelper.buildMatchingLoreContext(
            entries = loreEntries,
            recentMessages = effectiveHistoryMessages,
            currentUserPrompt = userPrompt,
            tokenBudget = tuning.lorebookTokenBudget,
        )
        val matchedLines = if (matchedLore.isBlank()) 0 else matchedLore.lines().size - 1

        _uiState.update {
            it.copy(
                isGenerating = true,
                streamingContent = "",
                activeLoreMatchCount = matchedLines.coerceAtLeast(0),
            )
        }

        val replyBuffer = StringBuilder()
        val visibleStreamingBuffer = StringBuilder()
        var errorMsg: String? = null

        for (attempt in 0..1) {
            var overflowException: NonShiftableContextOverflowException? = null
            try {
                val rawStream = coordinator.streamChatReply(
                    history = effectiveHistoryTurns,
                    userPrompt = userPrompt,
                    systemInstruction = tuning.systemPrompt,
                    tuning = tuning,
                    conversationId = convId,
                    loreContext = matchedLore,
                )
                val filter = if (tuning.enableThinkingMode) null else com.example.llm.ThoughtStreamFilter()
                val markdownBuffer = com.example.util.MarkdownStreamHoldBuffer()
                val streamForPacer = kotlinx.coroutines.flow.flow {
                    rawStream.collect { rawChunk ->
                        replyBuffer.append(rawChunk)
                        val preFiltered = if (filter == null) rawChunk else filter.accept(rawChunk)
                        if (preFiltered.isNotEmpty()) {
                            val readyMarkdown = markdownBuffer.accept(preFiltered)
                            if (readyMarkdown.isNotEmpty()) emit(readyMarkdown)
                        }
                    }
                    if (filter != null) {
                        val tail = filter.flush()
                        if (tail.isNotEmpty()) {
                            val readyTail = markdownBuffer.accept(tail)
                            if (readyTail.isNotEmpty()) emit(readyTail)
                        }
                    }
                    val finalMarkdownTail = markdownBuffer.flush()
                    if (finalMarkdownTail.isNotEmpty()) emit(finalMarkdownTail)
                }
                val pacedStream = StreamPacerHelper.pace(
                    upstream = streamForPacer,
                    lineDisplayDurationMs = tuning.lineDisplayDurationMs,
                    requireWordBuffer = true,
                )
                pacedStream.collect { visibleChunk ->
                    visibleStreamingBuffer.append(visibleChunk)
                    _uiState.update { it.copy(streamingContent = visibleStreamingBuffer.toString()) }
                }
                break
            } catch (_: CancellationException) {
                break
            } catch (overflow: NonShiftableContextOverflowException) {
                overflowException = overflow
            } catch (e: Exception) {
                errorMsg = e.message ?: "Inference error."
                break
            }

            if (overflowException != null) {
                if (attempt == 0) {
                    _uiState.update { it.copy(isUpdatingLorebook = true, streamingContent = "") }
                    val rolloverRes = coordinator.executeLorebookUpdate(
                        conversationId = convId,
                        tuning = tuning,
                        turnWindow = 4,
                        keepChatModelUnloadedAfter = false,
                    )
                    _uiState.update { it.copy(isUpdatingLorebook = false) }
                    coordinator.resetActiveConversationCache()
                    val recentMessages = effectiveHistoryMessages.takeLast(2)
                    effectiveHistoryMessages = recentMessages
                    effectiveHistoryTurns = recentMessages.map { ChatTurn(it.role, it.content) }
                    val refreshedLoreEntries = repository.getEnabledLorebookEntries(convId)
                    matchedLore = LorebookEngineHelper.buildMatchingLoreContext(
                        entries = refreshedLoreEntries,
                        recentMessages = effectiveHistoryMessages,
                        currentUserPrompt = userPrompt,
                        tokenBudget = tuning.lorebookTokenBudget,
                    )
                    val updatedCount = rolloverRes.getOrNull() ?: 0
                    val updatedMatchLines = if (matchedLore.isBlank()) 0 else matchedLore.lines().size - 1
                    _uiState.update { it.copy(activeLoreMatchCount = updatedMatchLines.coerceAtLeast(0)) }
                    replyBuffer.clear()
                    visibleStreamingBuffer.clear()
                    coordinator.recordFallbackNotice(
                        FallbackNoticeEvent(
                            category = FallbackCategory.CONTEXT,
                            title = "Lorebook Rollover",
                            detail = "${overflowException.message ?: "Recurrent context ceiling reached."} Saved $updatedCount Lorebook fact(s), reset hidden state, and replayed recent turns.",
                        )
                    )
                } else {
                    errorMsg = overflowException.message ?: "Context window full for recurrent model."
                    break
                }
            }
        }

        if (errorMsg != null) {
            _snackbarEvents.tryEmit(errorMsg)
        }

        var didPersistReply = false
        var persistedReplyText = ""

        withContext(NonCancellable) {
            try {
                val rawFinal = replyBuffer.toString().trim()
                var persistedReply = if (tuning.enableThinkingMode) {
                    rawFinal
                } else {
                    ThoughtParser.stripThinkingTags(rawFinal)
                }

                if (!tuning.enableThinkingMode && rawFinal.isNotBlank() && persistedReply.isBlank()) {
                    val recovered = ThoughtParser.recoverVisibleFromExhaustedThinking(rawFinal)
                    if (!recovered.isNullOrBlank()) {
                        persistedReply = recovered
                        coordinator.recordFallbackNotice(
                            FallbackNoticeEvent(
                                category = FallbackCategory.THINKING,
                                title = "Thinking Recovery",
                                detail = "Model spent output inside <think> with Thinking Mode Off; surfaced final summary. Try RWKV World or ChatML preset if this repeats.",
                            )
                        )
                    } else {
                        coordinator.recordFallbackNotice(
                            FallbackNoticeEvent(
                                category = FallbackCategory.THINKING,
                                title = "Empty Reply Recovered",
                                detail = "Model emitted only unclosed <think> tags with no visible reply; try switching Prompt Template or enabling Thinking Mode.",
                            )
                        )
                        _snackbarEvents.tryEmit("Model spent tokens inside unclosed <think> tags. Try switching Prompt Template in Models & Engine.")
                    }
                } else if (rawFinal.isBlank() && errorMsg == null) {
                    coordinator.recordFallbackNotice(
                        FallbackNoticeEvent(
                            category = FallbackCategory.THINKING,
                            title = "0-Char Stop Guard",
                            detail = "Model stopped immediately before generating tokens. Try selecting RWKV World, ChatML, or Raw preset in Models & Engine.",
                        )
                    )
                    _snackbarEvents.tryEmit("Model returned 0 characters (immediate EOS). Try adjusting Prompt Template in Models & Engine.")
                }

                persistedReplyText = persistedReply

                if (persistedReply.isNotEmpty()) {
                    val stats = telemetry.value
                    repository.addMessage(
                        conversationId = convId,
                        role = MessageRole.ASSISTANT,
                        content = persistedReply,
                        tokensPerSecond = stats.tokensPerSecond,
                        timeToFirstTokenMs = stats.timeToFirstTokenMs,
                        engineLabel = stats.engineLabel,
                    )
                    repository.incrementTurnCount(convId)
                    didPersistReply = true
                }
            } finally {
                _uiState.update { it.copy(isGenerating = false, streamingContent = "") }
            }
        }

        if (didPersistReply) {
            val updatedConv = repository.getConversation(convId)
            val shouldAutoLore = LorebookEngineHelper.isExplicitLoreUpdateCommand(userPrompt) ||
                (updatedConv != null &&
                    tuning.lorebookAutoIntervalN > 0 &&
                    updatedConv.turnsSinceLastLoreUpdate >= tuning.lorebookAutoIntervalN)

            if (shouldAutoLore) {
                runLorebookUpdateInternal(
                    conversationId = convId,
                    keepChatModelUnloadedAfter = false,
                )
            }
        }

        return persistedReplyText
    }

    fun cancelGeneration() {
        viewModelScope.launch {
            coordinator.cancelActiveGeneration()
            generationJob?.cancel()
        }
    }

    fun triggerManualLorebookUpdate() {
        val convId = _uiState.value.activeConversationId
        if (convId == null) {
            _snackbarEvents.tryEmit("Start a conversation before updating the Lorebook.")
            return
        }
        if (_uiState.value.isGenerating || _uiState.value.isUpdatingLorebook || benchmarkProgress.value.isRunning) {
            _snackbarEvents.tryEmit("Wait for active inference or benchmark to finish.")
            return
        }
        viewModelScope.launch {
            runLorebookUpdateInternal(
                conversationId = convId,
                keepChatModelUnloadedAfter = false,
            )
        }
    }

    private suspend fun runLorebookUpdateInternal(
        conversationId: Long,
        keepChatModelUnloadedAfter: Boolean,
    ) {
        val tuning = tuningConfig.value
        _uiState.update { it.copy(isUpdatingLorebook = true) }
        val res = coordinator.executeLorebookUpdate(
            conversationId = conversationId,
            tuning = tuning,
            turnWindow = tuning.lorebookAutoIntervalN.coerceAtLeast(2),
            keepChatModelUnloadedAfter = keepChatModelUnloadedAfter,
        )
        _uiState.update { it.copy(isUpdatingLorebook = false) }
        res.onSuccess { count ->
            val msg = if (count > 0) {
                "Lorebook updated ($count entry changes)."
            } else {
                "Lorebook checked — no new durable facts."
            }
            _snackbarEvents.tryEmit(msg)
        }.onFailure { err ->
            _snackbarEvents.tryEmit(err.message ?: "Lorebook update skipped.")
        }
    }

    fun startBenchmark(config: BenchmarkRunConfig) {
        if (_uiState.value.isGenerating || _uiState.value.isUpdatingLorebook || benchmarkProgress.value.isRunning) {
            _snackbarEvents.tryEmit("Wait for active inference to finish before starting benchmark.")
            return
        }
        viewModelScope.launch {
            val result = coordinator.runBenchmark(config, tuningConfig.value)
            result.onSuccess { benchmarkResult ->
                _benchmarkResults.update { listOf(benchmarkResult) + it }
            }.onFailure { err ->
                _snackbarEvents.tryEmit(err.message ?: "Benchmark did not complete.")
            }
        }
    }

    fun cancelBenchmark() {
        viewModelScope.launch {
            coordinator.cancelBenchmark()
        }
    }

    fun clearBenchmarkHistory() {
        _benchmarkResults.value = emptyList()
    }

    fun onAppBackgroundedOrClosing() {
        if (_uiState.value.isGenerating || _uiState.value.isUpdatingLorebook || benchmarkProgress.value.isRunning) return
        val tuning = tuningConfig.value
        lifecycleFlushScope.launch {
            val dirtyConv = repository.getLatestDirtyConversation()
            val loreModel = repository.getActiveModelForRole(ModelRole.LOREBOOK)
            if (dirtyConv != null && dirtyConv.turnsSinceLastLoreUpdate > 0 && loreModel != null) {
                coordinator.executeLorebookUpdate(
                    conversationId = dirtyConv.id,
                    tuning = tuning,
                    turnWindow = tuning.lorebookAutoIntervalN.coerceAtLeast(2),
                    keepChatModelUnloadedAfter = true,
                )
            } else {
                coordinator.unloadActiveModel()
            }
        }
    }

    fun onTrimMemoryWarning() {
        if (!_uiState.value.isGenerating &&
            !_uiState.value.isUpdatingLorebook &&
            !benchmarkProgress.value.isRunning
        ) {
            lifecycleFlushScope.launch {
                coordinator.unloadActiveModel()
            }
        }
    }

    fun saveLorebookEntry(entry: LorebookEntryEntity) {
        viewModelScope.launch {
            repository.saveLorebookEntry(entry)
            _snackbarEvents.tryEmit("Saved Lorebook entry \"${entry.title}\".")
        }
    }

    fun deleteLorebookEntry(id: Long) {
        viewModelScope.launch {
            repository.deleteLorebookEntry(id)
        }
    }

    fun updateLorebookRules(rules: String) {
        viewModelScope.launch {
            repository.updateTuningConfig { it.copy(lorebookRulesPrompt = rules) }
        }
    }

    fun resetLorebookRulesToDefault() {
        viewModelScope.launch {
            repository.updateTuningConfig { it.copy(lorebookRulesPrompt = DEFAULT_LOREBOOK_RULES) }
            _snackbarEvents.tryEmit("Lorebook rules reset to concise defaults.")
        }
    }

    fun updateTuning(transform: (InferenceTuningConfig) -> InferenceTuningConfig) {
        val prev = tuningConfig.value
        viewModelScope.launch {
            repository.updateTuningConfig(transform)
            val next = transform(prev)
            val loadedModel = modelState.value.loadedModel
            if (loadedModel?.preferredEngine == InferenceEngineType.LLAMA_CPP) {
                if (prev.enableKleidiai != next.enableKleidiai) {
                    _snackbarEvents.tryEmit(
                        "KleidiAI change will auto-reload the GGUF model on your next message."
                    )
                } else if (prev.vulkanGpuLayers != next.vulkanGpuLayers &&
                    loadedModel.preferredBackend == HardwareBackend.GPU
                ) {
                    _snackbarEvents.tryEmit(
                        "Vulkan GPU layer count (${next.vulkanGpuLayers}) will apply on next load/message."
                    )
                }
            }
        }
    }

    fun setThemePreference(pref: ThemePreference) {
        updateTuning { it.copy(themePreference = pref) }
    }

    fun toggleTelemetryStrip() {
        updateTuning { it.copy(showTelemetryStrip = !it.showTelemetryStrip) }
    }

    fun refreshRamNow() {
        coordinator.refreshRamTelemetry()
    }

    override fun onCleared() {
        super.onCleared()
        lifecycleFlushScope.launch {
            coordinator.shutdownAll()
        }.invokeOnCompletion {
            lifecycleFlushScope.cancel()
        }
    }
}
