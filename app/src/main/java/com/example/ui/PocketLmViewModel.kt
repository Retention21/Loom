package com.example.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.audio.HandsFreeSpeechController
import com.example.audio.HandsFreeVadAudioCapture
import com.example.audio.RecordedAudioClip
import com.example.audio.SentenceSpeechBuffer
import com.example.audio.TtsReplySynthesizer
import com.example.audio.VoiceClipPlayer
import com.example.audio.WavFormatHelper
import com.example.audio.WavVoiceRecorder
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
import com.example.data.model.HardwareBackend
import com.example.data.model.InferenceEngineType
import com.example.data.model.InferenceTelemetry
import com.example.data.model.InferenceTuningConfig
import com.example.data.model.MessageRole
import com.example.data.model.ModelFormat
import com.example.data.model.ModelRole
import com.example.llm.ActiveModelState
import com.example.llm.BenchmarkProgressState
import com.example.llm.ChatTurn
import com.example.llm.EngineLoadResult
import com.example.llm.InferenceCoordinator
import com.example.llm.LorebookEngineHelper
import com.example.llm.ModelStorageHelper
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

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

sealed interface ComposerVoiceState {
    data object Idle : ComposerVoiceState
    data class Recording(
        val liveRms: Float = 0f,
        val waveformBars: List<Float> = emptyList(),
        val elapsedMs: Long = 0L,
    ) : ComposerVoiceState
    data class Review(val clip: RecordedAudioClip) : ComposerVoiceState
}

data class AudioPlaybackUiState(
    val playingKey: String? = null,
    val isPlaying: Boolean = false,
    val progress: Float = 0f,
)

enum class HandsFreePhase { LISTENING, THINKING, SPEAKING, PAUSED }

data class HandsFreeVoiceState(
    val isOpen: Boolean = false,
    val phase: HandsFreePhase = HandsFreePhase.PAUSED,
    val liveRms: Float = 0f,
    val liveUserTranscript: String = "",
    val liveAssistantTranscript: String = "",
    val isMuted: Boolean = false,
    val statusHint: String = "",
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

    private val voiceRecorder = WavVoiceRecorder()
    private val clipPlayer = VoiceClipPlayer()
    private val ttsSynthesizer = TtsReplySynthesizer(application)
    private val handsFreeSpeech = HandsFreeSpeechController(application)
    private val handsFreeVad = HandsFreeVadAudioCapture()

    private val lifecycleFlushScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _uiState = MutableStateFlow(ChatUiState())
    val uiState: StateFlow<ChatUiState> = _uiState.asStateFlow()

    private val _composerVoiceState = MutableStateFlow<ComposerVoiceState>(ComposerVoiceState.Idle)
    val composerVoiceState: StateFlow<ComposerVoiceState> = _composerVoiceState.asStateFlow()

    private val _handsFreeState = MutableStateFlow(HandsFreeVoiceState())
    val handsFreeState: StateFlow<HandsFreeVoiceState> = _handsFreeState.asStateFlow()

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

    val playbackState: StateFlow<AudioPlaybackUiState> = combine(
        clipPlayer.playingKey,
        clipPlayer.isPlaying,
        clipPlayer.progress,
    ) { key, playing, progress ->
        AudioPlaybackUiState(playingKey = key, isPlaying = playing, progress = progress)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AudioPlaybackUiState())

    val activeModelSupportsAudio: StateFlow<Boolean> = combine(modelState, models) { active, list ->
        val loaded = active.loadedModel
        if (loaded != null) {
            val fresh = list.firstOrNull { it.id == loaded.id } ?: loaded
            fresh.isAudioCapable || active.loadedSupportsAudio
        } else {
            val activeChat = list.firstOrNull { it.role == ModelRole.CHAT && it.isActiveForRole }
            activeChat?.isAudioCapable == true
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    private val _benchmarkResults = MutableStateFlow<List<BenchmarkResult>>(emptyList())
    val benchmarkResults: StateFlow<List<BenchmarkResult>> = _benchmarkResults.asStateFlow()

    val activeMessages: StateFlow<List<ChatMessageEntity>> = _uiState
        .flatMapLatest { state ->
            val id = state.activeConversationId
            if (id == null) flowOf(emptyList()) else repository.observeMessages(id)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private var generationJob: Job? = null
    private var recordingObserverJob: Job? = null
    private var handsFreeTurnJob: Job? = null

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
        clipPlayer.stop()
        viewModelScope.launch {
            val id = repository.createConversation("New Chat")
            _uiState.update { it.copy(activeConversationId = id, streamingContent = "") }
        }
    }

    fun selectConversation(conversationId: Long) {
        if (_uiState.value.isGenerating || benchmarkProgress.value.isRunning) return
        clipPlayer.stop()
        _uiState.update { it.copy(activeConversationId = conversationId, streamingContent = "") }
    }

    fun deleteConversation(conversationId: Long) {
        clipPlayer.stop()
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
                supportsAudio = ModelStorageHelper.detectAudioCapableName(inspected.displayName, inspected.format),
            )
            repository.addImportedModel(entity)
            _snackbarEvents.tryEmit(
                "Imported ${inspected.displayName} (${inspected.format.label}) for ${targetRole.displayName}"
            )
        }
    }

    fun attachMmprojToModel(model: ImportedModelEntity, uri: Uri) {
        if (model.format != ModelFormat.GGUF) {
            _snackbarEvents.tryEmit("Separate mmproj audio projectors apply only to GGUF models.")
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val context = getApplication<Application>()
            val inspected = ModelStorageHelper.inspectUri(context, uri)
            if (inspected == null || inspected.format != ModelFormat.GGUF) {
                _snackbarEvents.tryEmit("Please select a valid .gguf mmproj audio projector file.")
                return@launch
            }
            if (!ModelStorageHelper.verifyGgufUriMagic(context, uri)) {
                _snackbarEvents.tryEmit("Selected file does not appear to be a valid GGUF binary.")
                return@launch
            }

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
            val stagedPath = staged.getOrNull()
            if (stagedPath == null) {
                _snackbarEvents.tryEmit(
                    "Failed to stage mmproj: ${staged.exceptionOrNull()?.message ?: "IO error"}"
                )
                return@launch
            }

            repository.attachMmproj(
                modelId = model.id,
                uriString = uri.toString(),
                localPath = stagedPath,
                displayName = inspected.displayName,
                fileSizeBytes = inspected.fileSizeBytes,
            )

            val wasLoaded = modelState.value.loadedModel?.id == model.id
            if (wasLoaded) {
                withContext(Dispatchers.Main) {
                    val refreshed = repository.getModelById(model.id) ?: return@withContext
                    loadChatModel(refreshed)
                }
            } else {
                _snackbarEvents.tryEmit("Attached audio projector ${inspected.displayName} to ${model.displayName}.")
            }
        }
    }

    fun detachMmprojFromModel(model: ImportedModelEntity) {
        viewModelScope.launch {
            repository.detachMmproj(model.id)
            if (modelState.value.loadedModel?.id == model.id) {
                val refreshed = repository.getModelById(model.id)
                if (refreshed != null) {
                    loadChatModel(refreshed)
                }
            } else {
                _snackbarEvents.tryEmit("Detached audio projector from ${model.displayName}.")
            }
        }
    }

    fun toggleModelSupportsAudio(model: ImportedModelEntity, enabled: Boolean) {
        viewModelScope.launch {
            repository.updateSupportsAudio(model.id, enabled)
            if (modelState.value.loadedModel?.id == model.id) {
                val refreshed = repository.getModelById(model.id)
                if (refreshed != null) {
                    loadChatModel(refreshed)
                }
            } else {
                _snackbarEvents.tryEmit(
                    if (enabled) "Marked ${model.displayName} as audio-capable."
                    else "Marked ${model.displayName} as text-only."
                )
            }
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

    fun notifyVoiceRequiresAudioModel() {
        _snackbarEvents.tryEmit(
            "Voice messages require an audio-capable model (enable Audio on a LiteRT-LM model or attach a GGUF mmproj audio projector in Models)."
        )
    }

    fun onAudioPermissionDenied() {
        _snackbarEvents.tryEmit("Microphone permission is required for voice recording and hands-free mode.")
    }

    fun startVoiceRecording() {
        if (_uiState.value.isGenerating || benchmarkProgress.value.isRunning) return
        if (!activeModelSupportsAudio.value) {
            notifyVoiceRequiresAudioModel()
            return
        }
        clipPlayer.stop()
        ttsSynthesizer.stopSpeaking()

        val outFile = File(
            ModelStorageHelper.voiceMessagesDir(getApplication()),
            "voice_user_${System.currentTimeMillis()}.wav",
        )
        val started = voiceRecorder.start(outFile)
        if (!started) {
            _snackbarEvents.tryEmit("Unable to start microphone recording.")
            return
        }
        recordingObserverJob?.cancel()
        _composerVoiceState.value = ComposerVoiceState.Recording()
        recordingObserverJob = viewModelScope.launch {
            combine(
                voiceRecorder.liveRms,
                voiceRecorder.liveBars,
                voiceRecorder.elapsedMs,
            ) { rms, bars, elapsed ->
                ComposerVoiceState.Recording(
                    liveRms = rms,
                    waveformBars = bars,
                    elapsedMs = elapsed,
                )
            }.collect { recState ->
                _composerVoiceState.value = recState
            }
        }
    }

    fun stopVoiceRecording() {
        recordingObserverJob?.cancel()
        recordingObserverJob = null
        viewModelScope.launch {
            val clip = voiceRecorder.stop()
            if (clip == null || clip.durationMs < 250L) {
                clip?.let { runCatching { File(it.filePath).delete() } }
                _composerVoiceState.value = ComposerVoiceState.Idle
                _snackbarEvents.tryEmit("Voice recording was too short.")
            } else {
                _composerVoiceState.value = ComposerVoiceState.Review(clip)
            }
        }
    }

    fun discardRecordedVoiceClip() {
        recordingObserverJob?.cancel()
        recordingObserverJob = null
        clipPlayer.stop()
        when (val current = _composerVoiceState.value) {
            is ComposerVoiceState.Recording -> voiceRecorder.cancel()
            is ComposerVoiceState.Review -> runCatching { File(current.clip.filePath).delete() }
            ComposerVoiceState.Idle -> Unit
        }
        _composerVoiceState.value = ComposerVoiceState.Idle
    }

    fun togglePlayVoiceClip(clipKey: String, filePath: String) {
        ttsSynthesizer.stopSpeaking()
        clipPlayer.togglePlayPause(clipKey, filePath)
    }

    fun sendVoiceMessage(caption: String = "") {
        val review = _composerVoiceState.value as? ComposerVoiceState.Review ?: return
        if (_uiState.value.isGenerating || benchmarkProgress.value.isRunning) return
        if (!activeModelSupportsAudio.value) {
            runCatching { File(review.clip.filePath).delete() }
            _composerVoiceState.value = ComposerVoiceState.Idle
            notifyVoiceRequiresAudioModel()
            return
        }
        clipPlayer.stop()
        _composerVoiceState.value = ComposerVoiceState.Idle
        _uiState.update { it.copy(scrollToBottomNonce = it.scrollToBottomNonce + 1) }

        val cleanCaption = caption.trim()
        generationJob = viewModelScope.launch {
            val tuning = tuningConfig.value
            val convId = ensureActiveConversation(cleanCaption.ifEmpty { "Voice message" })

            val ensureResult = coordinator.ensureChatModelLoaded(tuning)
            if (ensureResult is EngineLoadResult.Failure) {
                _snackbarEvents.tryEmit(ensureResult.errorMessage)
                return@launch
            }
            if (ensureResult is EngineLoadResult.Success && ensureResult.fallbackNotice != null) {
                _snackbarEvents.tryEmit(ensureResult.fallbackNotice)
            }

            if (!modelState.value.loadedSupportsAudio) {
                _snackbarEvents.tryEmit("Loaded model does not have active audio input capability.")
                return@launch
            }

            val existingMessages = repository.getMessagesSnapshot(convId)
            val historyTurns = existingMessages.map { ChatTurn(it.role, it.content) }

            repository.addMessage(
                conversationId = convId,
                role = MessageRole.USER,
                content = cleanCaption,
                audioPath = review.clip.filePath,
                audioDurationMs = review.clip.durationMs,
                audioWaveformCsv = review.clip.waveformCsv,
                isAudioReply = false,
            )

            val promptText = cleanCaption.ifEmpty { "Respond naturally to my voice message." }
            streamAndPersistReply(
                convId = convId,
                userPrompt = promptText,
                historyMessages = existingMessages,
                historyTurns = historyTurns,
                tuning = tuning,
                audioFilePath = review.clip.filePath,
                requestAudioReply = tuning.replyInAudioEnabled,
                isHandsFreeTurn = false,
            )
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

            val audioOutputRequested = tuning.replyInAudioEnabled && modelState.value.loadedSupportsAudio
            streamAndPersistReply(
                convId = convId,
                userPrompt = text,
                historyMessages = existingMessages,
                historyTurns = historyTurns,
                tuning = tuning,
                audioFilePath = null,
                requestAudioReply = audioOutputRequested,
                isHandsFreeTurn = false,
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
            val audioOutputRequested = tuning.replyInAudioEnabled && modelState.value.loadedSupportsAudio

            streamAndPersistReply(
                convId = convId,
                userPrompt = newText,
                historyMessages = historyBeforeEdited,
                historyTurns = historyTurns,
                tuning = tuning,
                requestAudioReply = audioOutputRequested,
            )
        }
    }

    private suspend fun streamAndPersistReply(
        convId: Long,
        userPrompt: String,
        historyMessages: List<ChatMessageEntity>,
        historyTurns: List<ChatTurn>,
        tuning: InferenceTuningConfig,
        audioFilePath: String? = null,
        requestAudioReply: Boolean = false,
        isHandsFreeTurn: Boolean = false,
    ): Pair<String, String?> {
        val loreEntries = repository.getEnabledLorebookEntries(convId)
        val matchedLore = LorebookEngineHelper.buildMatchingLoreContext(
            entries = loreEntries,
            recentMessages = historyMessages,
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

        val voiceDir = ModelStorageHelper.voiceMessagesDir(getApplication())
        val wantNativeAudioOutput = requestAudioReply || (isHandsFreeTurn && modelState.value.loadedNativeAudioGen)
        val candidateOutAudioPath = if (wantNativeAudioOutput) {
            File(voiceDir, "voice_reply_${System.currentTimeMillis()}.wav").absolutePath
        } else {
            null
        }

        val replyBuffer = StringBuilder()
        val visibleStreamingBuffer = StringBuilder()
        val speechBuffer = SentenceSpeechBuffer()
        var startedTtsSpeaking = false
        var errorMsg: String? = null

        try {
            val rawStream = coordinator.streamChatReply(
                history = historyTurns,
                userPrompt = userPrompt,
                systemInstruction = tuning.systemPrompt,
                tuning = tuning,
                conversationId = convId,
                loreContext = matchedLore,
                audioFilePath = audioFilePath,
                outputAudioPath = candidateOutAudioPath,
            )
            val filter = if (tuning.enableThinkingMode && !isHandsFreeTurn) null else com.example.llm.ThoughtStreamFilter()
            val markdownBuffer = com.example.util.MarkdownStreamHoldBuffer()
            val streamForPacer = kotlinx.coroutines.flow.flow {
                rawStream.collect { rawChunk ->
                    replyBuffer.append(rawChunk)
                    val preFiltered = if (filter == null) rawChunk else filter.accept(rawChunk)
                    if (preFiltered.isNotEmpty()) {
                        if (isHandsFreeTurn && !modelState.value.loadedNativeAudioGen && !_handsFreeState.value.isMuted) {
                            val sentences = speechBuffer.append(preFiltered)
                            for (sentence in sentences) {
                                if (!startedTtsSpeaking) {
                                    startedTtsSpeaking = true
                                    _handsFreeState.update { it.copy(phase = HandsFreePhase.SPEAKING) }
                                }
                                ttsSynthesizer.speakChunk(sentence, flushPrevious = false)
                            }
                        }
                        val readyMarkdown = markdownBuffer.accept(preFiltered)
                        if (readyMarkdown.isNotEmpty()) emit(readyMarkdown)
                    }
                }
                if (filter != null) {
                    val tail = filter.flush()
                    if (tail.isNotEmpty()) {
                        if (isHandsFreeTurn && !modelState.value.loadedNativeAudioGen && !_handsFreeState.value.isMuted) {
                            for (sentence in speechBuffer.append(tail)) {
                                if (!startedTtsSpeaking) {
                                    startedTtsSpeaking = true
                                    _handsFreeState.update { it.copy(phase = HandsFreePhase.SPEAKING) }
                                }
                                ttsSynthesizer.speakChunk(sentence, flushPrevious = false)
                            }
                        }
                        val readyTail = markdownBuffer.accept(tail)
                        if (readyTail.isNotEmpty()) emit(readyTail)
                    }
                }
                val finalMarkdownTail = markdownBuffer.flush()
                if (finalMarkdownTail.isNotEmpty()) emit(finalMarkdownTail)
            }
            val pacedStream = StreamPacerHelper.pace(
                upstream = streamForPacer,
                lineDisplayDurationMs = if (isHandsFreeTurn) 0 else tuning.lineDisplayDurationMs,
                requireWordBuffer = true,
            )
            pacedStream.collect { visibleChunk ->
                visibleStreamingBuffer.append(visibleChunk)
                _uiState.update { it.copy(streamingContent = visibleStreamingBuffer.toString()) }
                if (isHandsFreeTurn) {
                    _handsFreeState.update { it.copy(liveAssistantTranscript = visibleStreamingBuffer.toString()) }
                }
            }
            if (isHandsFreeTurn && !modelState.value.loadedNativeAudioGen && !_handsFreeState.value.isMuted) {
                speechBuffer.flush()?.let { tailChunk ->
                    if (!startedTtsSpeaking) {
                        startedTtsSpeaking = true
                        _handsFreeState.update { it.copy(phase = HandsFreePhase.SPEAKING) }
                    }
                    ttsSynthesizer.speakChunk(tailChunk, flushPrevious = false)
                }
            }
        } catch (_: CancellationException) {
            speechBuffer.clear()
        } catch (e: Exception) {
            speechBuffer.clear()
            errorMsg = e.message ?: "Inference error."
        }

        if (errorMsg != null) {
            _snackbarEvents.tryEmit(errorMsg)
        }

        var didPersistReply = false
        var persistedReplyText = ""
        var persistedAudioPath: String? = null

        withContext(NonCancellable) {
            try {
                val rawFinal = replyBuffer.toString().trim()
                val persistedReply = if (tuning.enableThinkingMode) {
                    rawFinal
                } else {
                    ThoughtParser.stripThinkingTags(rawFinal)
                }
                persistedReplyText = persistedReply

                val nativeAudioPath = coordinator.consumeLastGeneratedAudioPath()
                    ?.takeIf { path -> File(path).let { it.exists() && it.length() > 44L } }

                var resolvedClip: RecordedAudioClip? = null
                if (nativeAudioPath != null) {
                    val dur = WavFormatHelper.readWavDurationMs(nativeAudioPath)
                    val csv = WavFormatHelper.extractWaveformCsvFromWav(nativeAudioPath)
                    resolvedClip = RecordedAudioClip(nativeAudioPath, dur, csv)
                } else {
                    candidateOutAudioPath?.let { runCatching { File(it).delete() } }
                    if (requestAudioReply && persistedReply.isNotBlank()) {
                        val ttsTarget = File(voiceDir, "voice_reply_${System.currentTimeMillis()}.wav")
                        resolvedClip = ttsSynthesizer.synthesizeToWavFile(persistedReply, ttsTarget)
                        if (resolvedClip == null) {
                            runCatching { ttsTarget.delete() }
                        }
                    }
                }

                if (persistedReply.isNotEmpty() || resolvedClip != null) {
                    val stats = telemetry.value
                    val insertedId = repository.addMessage(
                        conversationId = convId,
                        role = MessageRole.ASSISTANT,
                        content = persistedReply.ifEmpty { "(Audio reply)" },
                        tokensPerSecond = stats.tokensPerSecond,
                        timeToFirstTokenMs = stats.timeToFirstTokenMs,
                        engineLabel = stats.engineLabel,
                        audioPath = resolvedClip?.filePath,
                        audioDurationMs = resolvedClip?.durationMs ?: 0L,
                        audioWaveformCsv = resolvedClip?.waveformCsv.orEmpty(),
                        isAudioReply = resolvedClip != null,
                    )
                    repository.incrementTurnCount(convId)
                    didPersistReply = true
                    persistedAudioPath = resolvedClip?.filePath

                    if (!isHandsFreeTurn && resolvedClip != null) {
                        withContext(Dispatchers.Main) {
                            clipPlayer.togglePlayPause("msg_$insertedId", resolvedClip.filePath)
                        }
                    }
                }
            } finally {
                _uiState.update { it.copy(isGenerating = false, streamingContent = "") }
            }
        }

        if (didPersistReply && !isHandsFreeTurn) {
            val updatedConv = repository.getConversation(convId)
            val shouldAutoLore = LorebookEngineHelper.isExplicitLoreUpdateCommand(userPrompt) ||
                (updatedConv != null &&
                    tuning.lorebookAutoIntervalN > 0 &&
                    updatedConv.turnsSinceLastLoreUpdate >= tuning.lorebookAutoIntervalN)

            if (shouldAutoLore && repository.getActiveModelForRole(ModelRole.LOREBOOK) != null) {
                runLorebookUpdateInternal(
                    conversationId = convId,
                    keepChatModelUnloadedAfter = false,
                )
            }
        }

        return persistedReplyText to persistedAudioPath
    }

    // --- Hands-Free Voice Mode ---

    fun openHandsFreeMode() {
        if (_uiState.value.isGenerating || benchmarkProgress.value.isRunning) {
            _snackbarEvents.tryEmit("Wait for active generation or benchmark to finish.")
            return
        }
        clipPlayer.stop()
        ttsSynthesizer.stopSpeaking()
        if (_composerVoiceState.value !is ComposerVoiceState.Idle) {
            discardRecordedVoiceClip()
        }

        _handsFreeState.value = HandsFreeVoiceState(
            isOpen = true,
            phase = HandsFreePhase.PAUSED,
            statusHint = "Preparing model...",
        )

        handsFreeTurnJob?.cancel()
        handsFreeTurnJob = viewModelScope.launch {
            val tuning = tuningConfig.value
            val ensure = coordinator.ensureChatModelLoaded(tuning)
            if (ensure is EngineLoadResult.Failure) {
                _handsFreeState.value = HandsFreeVoiceState(isOpen = false)
                _snackbarEvents.tryEmit(ensure.errorMessage)
                return@launch
            }
            if (!_handsFreeState.value.isOpen) return@launch
            startHandsFreeListeningTurn()
        }
    }

    fun closeHandsFreeMode() {
        handsFreeTurnJob?.cancel()
        handsFreeTurnJob = null
        handsFreeSpeech.destroy()
        handsFreeVad.stop()
        clipPlayer.stop()
        ttsSynthesizer.stopSpeaking()
        if (_uiState.value.isGenerating) {
            cancelGeneration()
        }
        _handsFreeState.value = HandsFreeVoiceState(isOpen = false)
    }

    fun toggleHandsFreeMute() {
        val nextMuted = !_handsFreeState.value.isMuted
        _handsFreeState.update { it.copy(isMuted = nextMuted) }
        if (nextMuted) {
            ttsSynthesizer.stopSpeaking()
            clipPlayer.stop()
            if (_handsFreeState.value.phase == HandsFreePhase.SPEAKING) {
                startHandsFreeListeningTurn()
            }
        }
    }

    fun toggleHandsFreePause() {
        val state = _handsFreeState.value
        if (!state.isOpen) return
        if (state.phase == HandsFreePhase.PAUSED) {
            startHandsFreeListeningTurn()
        } else {
            handsFreeTurnJob?.cancel()
            handsFreeTurnJob = null
            handsFreeSpeech.destroy()
            handsFreeVad.stop()
            ttsSynthesizer.stopSpeaking()
            clipPlayer.stop()
            if (_uiState.value.isGenerating) {
                viewModelScope.launch {
                    coordinator.cancelActiveGeneration()
                    generationJob?.cancel()
                }
            }
            _handsFreeState.update {
                it.copy(phase = HandsFreePhase.PAUSED, liveRms = 0f, statusHint = "Paused")
            }
        }
    }

    fun interruptHandsFreeAndListen() {
        if (!_handsFreeState.value.isOpen) return
        ttsSynthesizer.stopSpeaking()
        clipPlayer.stop()
        viewModelScope.launch {
            if (_uiState.value.isGenerating) {
                coordinator.cancelActiveGeneration()
                generationJob?.cancel()
                generationJob?.join()
            }
            startHandsFreeListeningTurn()
        }
    }

    fun toggleHandsFreeNativeAudio() {
        val next = !tuningConfig.value.handsFreeSendNativeAudio
        updateTuning { it.copy(handsFreeSendNativeAudio = next) }
        if (_handsFreeState.value.isOpen && _handsFreeState.value.phase == HandsFreePhase.LISTENING) {
            startHandsFreeListeningTurn(overrideNativeAudio = next)
        }
    }

    private fun startHandsFreeListeningTurn(overrideNativeAudio: Boolean? = null) {
        if (!_handsFreeState.value.isOpen) return
        handsFreeTurnJob?.cancel()
        handsFreeSpeech.destroy()
        handsFreeVad.stop()

        val useNativeAudio = (overrideNativeAudio ?: tuningConfig.value.handsFreeSendNativeAudio) &&
            activeModelSupportsAudio.value &&
            modelState.value.loadedSupportsAudio

        val speechAvailable = handsFreeSpeech.isAvailable
        val shouldUseVad = useNativeAudio || (!speechAvailable && activeModelSupportsAudio.value)

        _handsFreeState.update {
            it.copy(
                phase = HandsFreePhase.LISTENING,
                liveRms = 0f,
                liveUserTranscript = "",
                statusHint = if (shouldUseVad) "Listening (direct voice audio)..." else "Listening...",
            )
        }

        if (shouldUseVad) {
            val outFile = File(
                ModelStorageHelper.voiceMessagesDir(getApplication()),
                "hf_user_${System.currentTimeMillis()}.wav",
            )
            handsFreeVad.startCaptureTurn(
                outputFile = outFile,
                onRms = { rms ->
                    _handsFreeState.update { it.copy(liveRms = rms) }
                },
                onCaptured = { clip ->
                    if (!_handsFreeState.value.isOpen) {
                        runCatching { File(clip.filePath).delete() }
                        return@startCaptureTurn
                    }
                    handsFreeTurnJob = viewModelScope.launch {
                        processHandsFreeTurn(userText = "", userAudioClip = clip)
                    }
                },
                onError = { err ->
                    if (!_handsFreeState.value.isOpen) return@startCaptureTurn
                    if (err == "NO_SPEECH") {
                        handsFreeTurnJob = viewModelScope.launch {
                            delay(350L)
                            if (_handsFreeState.value.isOpen && _handsFreeState.value.phase == HandsFreePhase.LISTENING) {
                                startHandsFreeListeningTurn()
                            }
                        }
                    } else {
                        _handsFreeState.update {
                            it.copy(phase = HandsFreePhase.PAUSED, liveRms = 0f, statusHint = err)
                        }
                    }
                },
            )
        } else {
            if (!speechAvailable) {
                _handsFreeState.update {
                    it.copy(
                        phase = HandsFreePhase.PAUSED,
                        statusHint = "On-device Speech Recognition is unavailable. Load an audio-capable model for direct audio VAD.",
                    )
                }
                return
            }
            handsFreeSpeech.startListening(
                onPartial = { partial ->
                    _handsFreeState.update { it.copy(liveUserTranscript = partial) }
                },
                onRms = { rms ->
                    _handsFreeState.update { it.copy(liveRms = rms) }
                },
                onSpeechEnd = {
                    _handsFreeState.update { it.copy(statusHint = "Processing speech...") }
                },
                onFinalResult = { text ->
                    if (!_handsFreeState.value.isOpen) return@startListening
                    if (text.isBlank()) {
                        handsFreeTurnJob = viewModelScope.launch {
                            delay(400L)
                            if (_handsFreeState.value.isOpen && _handsFreeState.value.phase == HandsFreePhase.LISTENING) {
                                startHandsFreeListeningTurn()
                            }
                        }
                    } else {
                        handsFreeTurnJob = viewModelScope.launch {
                            processHandsFreeTurn(userText = text, userAudioClip = null)
                        }
                    }
                },
                onError = { _, msg ->
                    if (!_handsFreeState.value.isOpen) return@startListening
                    val recoverable = msg.contains("No speech", ignoreCase = true) ||
                        msg.contains("timed out", ignoreCase = true) ||
                        msg.contains("busy", ignoreCase = true)
                    if (recoverable) {
                        handsFreeTurnJob = viewModelScope.launch {
                            delay(450L)
                            if (_handsFreeState.value.isOpen && _handsFreeState.value.phase == HandsFreePhase.LISTENING) {
                                startHandsFreeListeningTurn()
                            }
                        }
                    } else {
                        _handsFreeState.update {
                            it.copy(phase = HandsFreePhase.PAUSED, liveRms = 0f, statusHint = msg)
                        }
                    }
                },
            )
        }
    }

    private suspend fun processHandsFreeTurn(
        userText: String,
        userAudioClip: RecordedAudioClip?,
    ) {
        if (!_handsFreeState.value.isOpen) return
        val displayPrompt = userText.ifBlank { "Voice message" }
        _handsFreeState.update {
            it.copy(
                phase = HandsFreePhase.THINKING,
                liveRms = 0f,
                liveUserTranscript = if (userAudioClip != null) "Voice audio sent..." else displayPrompt,
                liveAssistantTranscript = "",
                statusHint = "Thinking...",
            )
        }

        val tuning = tuningConfig.value
        val convId = ensureActiveConversation(displayPrompt.take(42))
        val ensure = coordinator.ensureChatModelLoaded(tuning)
        if (ensure is EngineLoadResult.Failure) {
            _handsFreeState.update {
                it.copy(phase = HandsFreePhase.PAUSED, statusHint = ensure.errorMessage)
            }
            return
        }

        val existingMessages = repository.getMessagesSnapshot(convId)
        val historyTurns = existingMessages.map { ChatTurn(it.role, it.content) }

        repository.addMessage(
            conversationId = convId,
            role = MessageRole.USER,
            content = userText,
            audioPath = userAudioClip?.filePath,
            audioDurationMs = userAudioClip?.durationMs ?: 0L,
            audioWaveformCsv = userAudioClip?.waveformCsv.orEmpty(),
            isAudioReply = false,
        )

        val promptForModel = userText.ifBlank { "Listen to my voice and reply conversationally." }
        val (_, generatedWavPath) = streamAndPersistReply(
            convId = convId,
            userPrompt = promptForModel,
            historyMessages = existingMessages,
            historyTurns = historyTurns,
            tuning = tuning,
            audioFilePath = userAudioClip?.filePath,
            requestAudioReply = tuning.replyInAudioEnabled && modelState.value.loadedSupportsAudio,
            isHandsFreeTurn = true,
        )

        if (!_handsFreeState.value.isOpen) return

        // If the model emitted a native audio clip directly and not muted, play it aloud
        if (generatedWavPath != null && modelState.value.loadedNativeAudioGen && !_handsFreeState.value.isMuted) {
            _handsFreeState.update { it.copy(phase = HandsFreePhase.SPEAKING, statusHint = "Speaking...") }
            withContext(Dispatchers.Main) {
                clipPlayer.togglePlayPause("hf_reply_${System.currentTimeMillis()}", generatedWavPath)
            }
            while (_handsFreeState.value.isOpen && !_handsFreeState.value.isMuted && clipPlayer.isPlaying.value) {
                delay(100L)
            }
        } else {
            // Wait for any streamed TTS sentences to finish speaking
            if (ttsSynthesizer.isSpeaking.value && !_handsFreeState.value.isMuted) {
                _handsFreeState.update { it.copy(phase = HandsFreePhase.SPEAKING, statusHint = "Speaking...") }
                while (_handsFreeState.value.isOpen && !_handsFreeState.value.isMuted && ttsSynthesizer.isSpeaking.value) {
                    delay(120L)
                }
            }
        }

        if (kotlinx.coroutines.currentCoroutineContext().isActive &&
            _handsFreeState.value.isOpen &&
            _handsFreeState.value.phase != HandsFreePhase.PAUSED
        ) {
            delay(250L)
            startHandsFreeListeningTurn()
        }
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
        if (_handsFreeState.value.isOpen) {
            closeHandsFreeMode()
        }
        clipPlayer.stop()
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
        handsFreeTurnJob?.cancel()
        recordingObserverJob?.cancel()
        voiceRecorder.cancel()
        clipPlayer.stop()
        ttsSynthesizer.shutdown()
        handsFreeSpeech.destroy()
        handsFreeVad.stop()
        lifecycleFlushScope.launch {
            coordinator.shutdownAll()
        }.invokeOnCompletion {
            lifecycleFlushScope.cancel()
        }
    }
}
