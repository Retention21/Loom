package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.model.ModelRole
import com.example.ui.components.AppDrawerContent
import com.example.ui.components.BenchmarkSheet
import com.example.ui.components.ChatMessageList
import com.example.ui.components.ChatTopBar
import com.example.ui.components.ComposerBar
import com.example.ui.components.EmptyChatView
import com.example.ui.components.LorebookSheet
import com.example.ui.components.ModelAndTuningSheet
import com.example.ui.components.TechnicalLogsSheet
import com.example.ui.components.TelemetryStrip
import kotlinx.coroutines.launch

@Composable
fun ChatScreen(viewModel: PocketLmViewModel) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val models by viewModel.models.collectAsStateWithLifecycle()
    val conversations by viewModel.conversations.collectAsStateWithLifecycle()
    val messages by viewModel.activeMessages.collectAsStateWithLifecycle()
    val loreEntries by viewModel.lorebookEntries.collectAsStateWithLifecycle()
    val tuning by viewModel.tuningConfig.collectAsStateWithLifecycle()
    val modelState by viewModel.modelState.collectAsStateWithLifecycle()
    val telemetry by viewModel.telemetry.collectAsStateWithLifecycle()
    val benchmarkProgress by viewModel.benchmarkProgress.collectAsStateWithLifecycle()
    val benchmarkResults by viewModel.benchmarkResults.collectAsStateWithLifecycle()

    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    var inputText by rememberSaveable { mutableStateOf("") }
    var showModelSheet by rememberSaveable { mutableStateOf(false) }
    var modelSheetTab by rememberSaveable { mutableIntStateOf(0) }
    var showLorebookSheet by rememberSaveable { mutableStateOf(false) }
    var showBenchmarkSheet by rememberSaveable { mutableStateOf(false) }
    var showTechnicalLogsSheet by rememberSaveable { mutableStateOf(false) }
    var pendingImportRole by remember { mutableStateOf(ModelRole.CHAT) }

    val modelPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            viewModel.importModelFromUri(uri, pendingImportRole)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.snackbarEvents.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    BackHandler(
        enabled = drawerState.isOpen || showModelSheet || showLorebookSheet || showBenchmarkSheet || showTechnicalLogsSheet,
    ) {
        when {
            showTechnicalLogsSheet -> showTechnicalLogsSheet = false
            showBenchmarkSheet -> if (!benchmarkProgress.isRunning) showBenchmarkSheet = false
            showModelSheet -> showModelSheet = false
            showLorebookSheet -> showLorebookSheet = false
            drawerState.isOpen -> scope.launch { drawerState.close() }
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            AppDrawerContent(
                conversations = conversations,
                activeConversationId = uiState.activeConversationId,
                onNewChat = {
                    viewModel.startNewChat()
                    scope.launch { drawerState.close() }
                },
                onSelectConversation = { id ->
                    viewModel.selectConversation(id)
                    scope.launch { drawerState.close() }
                },
                onDeleteConversation = { id -> viewModel.deleteConversation(id) },
                onOpenModels = {
                    scope.launch { drawerState.close() }
                    modelSheetTab = 0
                    showModelSheet = true
                },
                onOpenTuning = {
                    scope.launch { drawerState.close() }
                    modelSheetTab = 1
                    showModelSheet = true
                },
                onOpenLorebook = {
                    scope.launch { drawerState.close() }
                    showLorebookSheet = true
                },
                onOpenBenchmark = {
                    scope.launch { drawerState.close() }
                    showBenchmarkSheet = true
                },
                onOpenTechnicalLogs = {
                    scope.launch { drawerState.close() }
                    showTechnicalLogsSheet = true
                },
            )
        },
    ) {
        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                ChatTopBar(
                    modelState = modelState,
                    loreCount = loreEntries.size,
                    isUpdatingLore = uiState.isUpdatingLorebook,
                    showTelemetry = tuning.showTelemetryStrip,
                    onOpenDrawer = { scope.launch { drawerState.open() } },
                    onOpenModelSheet = {
                        modelSheetTab = 0
                        showModelSheet = true
                    },
                    onOpenLorebook = { showLorebookSheet = true },
                    onToggleTelemetry = { viewModel.toggleTelemetryStrip() },
                    onNewChat = { viewModel.startNewChat() },
                )
            },
            bottomBar = {
                ComposerBar(
                    inputText = inputText,
                    onInputChange = { inputText = it },
                    isGenerating = uiState.isGenerating,
                    isUpdatingLore = uiState.isUpdatingLorebook,
                    onSend = {
                        val toSend = inputText
                        inputText = ""
                        viewModel.sendMessage(toSend)
                    },
                    onStop = { viewModel.cancelGeneration() },
                    onTriggerLoreUpdate = { viewModel.triggerManualLorebookUpdate() },
                )
            },
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                AnimatedVisibility(
                    visible = tuning.showTelemetryStrip,
                    enter = expandVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) + fadeIn(),
                    exit = shrinkVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) + fadeOut(),
                ) {
                    TelemetryStrip(
                        telemetry = telemetry,
                        modelState = modelState,
                        activeLoreMatches = uiState.activeLoreMatchCount,
                        onUnloadClick = { viewModel.unloadActiveModel() },
                        onRefreshRam = { viewModel.refreshRamNow() },
                        onOpenBenchmark = { showBenchmarkSheet = true },
                    )
                }

                if (messages.isEmpty() && !uiState.isGenerating) {
                    EmptyChatView(
                        hasModels = models.any { it.role == ModelRole.CHAT },
                        loadedModelName = modelState.loadedModel?.displayName,
                        onOpenModels = {
                            modelSheetTab = 0
                            showModelSheet = true
                        },
                        onStarterPrompt = { prompt ->
                            viewModel.sendMessage(prompt)
                        },
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    ChatMessageList(
                        messages = messages,
                        streamingContent = uiState.streamingContent,
                        isGenerating = uiState.isGenerating,
                        enableThinkingMode = tuning.enableThinkingMode,
                        sweepMode = tuning.sweepAnimationMode,
                        sweepDurationMs = tuning.sweepDurationMs,
                        sweepGradientSoftness = tuning.sweepGradientSoftness,
                        sweepInactiveOpacity = tuning.sweepInactiveOpacity,
                        scrollToBottomNonce = uiState.scrollToBottomNonce,
                        onEditAndRegenerate = { msgId, updatedText ->
                            viewModel.editUserMessageAndRegenerate(msgId, updatedText)
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }

    if (showModelSheet) {
        ModelAndTuningSheet(
            models = models,
            modelState = modelState,
            tuning = tuning,
            isImporting = uiState.isImportingModel,
            importProgress = uiState.importProgress,
            importFileName = uiState.importFileName,
            shaderCacheSizeBytes = uiState.shaderCacheSizeBytes,
            initialTab = modelSheetTab,
            onDismiss = { showModelSheet = false },
            onImportModel = { role ->
                pendingImportRole = role
                modelPickerLauncher.launch(arrayOf("*/*"))
            },
            onConfigurePreLoad = { model, engine, backend ->
                viewModel.configureModelPreLoad(model, engine, backend)
            },
            onAssignRole = { model, role -> viewModel.assignModelRole(model, role) },
            onLoadChatModel = { model -> viewModel.loadChatModel(model) },
            onUnloadModel = { viewModel.unloadActiveModel() },
            onDeleteModel = { model -> viewModel.deleteModel(model) },
            onUpdateTuning = { transform -> viewModel.updateTuning(transform) },
            onReloadActiveModel = { viewModel.reloadActiveModelIfResident() },
            onClearShaderCache = { viewModel.clearShaderCache() },
            onRefreshShaderCache = { viewModel.refreshShaderCacheSize() },
            onOpenBenchmark = {
                showModelSheet = false
                showBenchmarkSheet = true
            },
            onOpenTechnicalLogs = { showTechnicalLogsSheet = true },
        )
    }

    if (showLorebookSheet) {
        val activeLoreModel = models.firstOrNull {
            it.role == ModelRole.LOREBOOK && it.isActiveForRole
        }
        LorebookSheet(
            entries = loreEntries,
            activeConversationId = uiState.activeConversationId,
            activeLoreModel = activeLoreModel,
            tuning = tuning,
            isUpdatingLorebook = uiState.isUpdatingLorebook,
            onDismiss = { showLorebookSheet = false },
            onTriggerUpdateNow = { viewModel.triggerManualLorebookUpdate() },
            onSaveEntry = { entry -> viewModel.saveLorebookEntry(entry) },
            onDeleteEntry = { id -> viewModel.deleteLorebookEntry(id) },
            onSaveRules = { rules -> viewModel.updateLorebookRules(rules) },
            onResetRules = { viewModel.resetLorebookRulesToDefault() },
            onUpdateIntervalN = { n ->
                viewModel.updateTuning { it.copy(lorebookAutoIntervalN = n) }
            },
            onUpdateBudget = { budget ->
                viewModel.updateTuning { it.copy(lorebookTokenBudget = budget) }
            },
        )
    }

    if (showBenchmarkSheet) {
        val activeDraftModel = models.firstOrNull {
            it.role == ModelRole.DRAFT && it.isActiveForRole
        }
        BenchmarkSheet(
            models = models,
            draftModel = activeDraftModel,
            tuning = tuning,
            progress = benchmarkProgress,
            results = benchmarkResults,
            isBusyWithChat = uiState.isGenerating || uiState.isUpdatingLorebook,
            onStartBenchmark = { config -> viewModel.startBenchmark(config) },
            onCancelBenchmark = { viewModel.cancelBenchmark() },
            onClearHistory = { viewModel.clearBenchmarkHistory() },
            onDismiss = { showBenchmarkSheet = false },
        )
    }

    if (showTechnicalLogsSheet) {
        TechnicalLogsSheet(
            onDismiss = { showTechnicalLogsSheet = false },
        )
    }
}
