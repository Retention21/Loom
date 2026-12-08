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
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.model.ModelRole
import com.example.ui.components.AppDrawerContent
import com.example.ui.components.BenchmarkSheet
import com.example.ui.components.ChatMessageList
import com.example.ui.components.ChatTopBar
import com.example.ui.components.ComposerBar
import com.example.ui.components.EmptyChatView
import com.example.ui.components.FallbackNoticeBanner
import com.example.ui.components.LoomAlertDialog
import com.example.ui.components.LoomButton
import com.example.ui.components.LoomModalDrawer
import com.example.ui.components.LoomScaffold
import com.example.ui.components.LoomSnackbarHost
import com.example.ui.components.LoomSnackbarHostState
import com.example.ui.components.LoomText
import com.example.ui.components.LoomTextButton
import com.example.ui.components.LorebookSheet
import com.example.ui.components.ModelAndTuningSheet
import com.example.ui.components.TechnicalLogsSheet
import com.example.ui.components.TelemetryStrip
import com.example.ui.theme.LoomTheme

@Composable
fun ChatScreen(viewModel: PocketLmViewModel) {
    val context = LocalContext.current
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

    var drawerOpen by rememberSaveable { mutableStateOf(false) }
    val snackbarHostState = remember { LoomSnackbarHostState() }

    var inputText by rememberSaveable { mutableStateOf("") }
    var showModelSheet by rememberSaveable { mutableStateOf(false) }
    var modelSheetTab by rememberSaveable { mutableIntStateOf(0) }
    var showLorebookSheet by rememberSaveable { mutableStateOf(false) }
    var showBenchmarkSheet by rememberSaveable { mutableStateOf(false) }
    var showTechnicalLogsSheet by rememberSaveable { mutableStateOf(false) }
    var pendingImportRole by remember { mutableStateOf(ModelRole.CHAT) }

    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val dismissKeyboardOnTouchModifier = remember(focusManager, keyboardController) {
        Modifier.pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                focusManager.clearFocus(force = true)
                keyboardController?.hide()
            }
        }
    }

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

    var showExitConfirmation by rememberSaveable { mutableStateOf(false) }

    BackHandler(
        enabled = drawerOpen || showModelSheet || showLorebookSheet || showBenchmarkSheet || showTechnicalLogsSheet,
    ) {
        when {
            showTechnicalLogsSheet -> showTechnicalLogsSheet = false
            showBenchmarkSheet -> if (!benchmarkProgress.isRunning) showBenchmarkSheet = false
            showModelSheet -> showModelSheet = false
            showLorebookSheet -> showLorebookSheet = false
            drawerOpen -> drawerOpen = false
        }
    }

    BackHandler(
        enabled = !showExitConfirmation &&
            !(drawerOpen || showModelSheet || showLorebookSheet || showBenchmarkSheet || showTechnicalLogsSheet),
    ) {
        showExitConfirmation = true
    }

    LoomModalDrawer(
        isOpen = drawerOpen,
        onClose = { drawerOpen = false },
        drawerContent = {
            AppDrawerContent(
                conversations = conversations,
                activeConversationId = uiState.activeConversationId,
                onNewChat = {
                    viewModel.startNewChat()
                    drawerOpen = false
                },
                onSelectConversation = { id ->
                    viewModel.selectConversation(id)
                    drawerOpen = false
                },
                onDeleteConversation = { id -> viewModel.deleteConversation(id) },
                onOpenModels = {
                    drawerOpen = false
                    modelSheetTab = 0
                    showModelSheet = true
                },
                onOpenTuning = {
                    drawerOpen = false
                    modelSheetTab = 1
                    showModelSheet = true
                },
                onOpenLorebook = {
                    drawerOpen = false
                    showLorebookSheet = true
                },
                onOpenBenchmark = {
                    drawerOpen = false
                    showBenchmarkSheet = true
                },
                onOpenTechnicalLogs = {
                    drawerOpen = false
                    showTechnicalLogsSheet = true
                },
            )
        },
    ) {
        LoomScaffold(
            snackbarHost = { LoomSnackbarHost(snackbarHostState) },
            topBar = {
                Box(modifier = dismissKeyboardOnTouchModifier) {
                    ChatTopBar(
                        modelState = modelState,
                        loreCount = loreEntries.size,
                        isUpdatingLore = uiState.isUpdatingLorebook,
                        showTelemetry = tuning.showTelemetryStrip,
                        onOpenDrawer = { drawerOpen = true },
                        onOpenModelSheet = {
                            modelSheetTab = 0
                            showModelSheet = true
                        },
                        onOpenLorebook = { showLorebookSheet = true },
                        onToggleTelemetry = { viewModel.toggleTelemetryStrip() },
                        onNewChat = { viewModel.startNewChat() },
                    )
                }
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
        ) { bodyModifier ->
            Column(modifier = bodyModifier.then(dismissKeyboardOnTouchModifier).fillMaxSize()) {
                AnimatedVisibility(
                    visible = modelState.fallbackNotices.isNotEmpty(),
                    enter = expandVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) + fadeIn(),
                    exit = shrinkVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) + fadeOut(),
                ) {
                    FallbackNoticeBanner(notices = modelState.fallbackNotices)
                }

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
                        enableSweep = tuning.isSweepEffectivelyEnabled,
                        sweepDurationMs = tuning.derivedWordSweepDurationMs,
                        sweepInactiveOpacity = tuning.sweepInactiveOpacity,
                        chatFontSizeSp = tuning.chatFontSizeSp,
                        chatLineSpacingMultiplier = tuning.chatLineSpacingMultiplier,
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
            onUpdatePromptTemplate = { model, preset ->
                viewModel.updateModelPromptTemplate(model, preset)
            },
            onAssignRole = { model, role -> viewModel.assignModelRole(model, role) },
            onLoadChatModel = { model -> viewModel.loadChatModel(model) },
            onUnloadModel = { viewModel.unloadActiveModel() },
            onDeleteModel = { model -> viewModel.deleteModel(model) },
            onUpdateTuning = { transform -> viewModel.updateTuning(transform) },
            onApplyDimensityPreset = { viewModel.applyDimensity7200ProPreset() },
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
        BenchmarkSheet(
            models = models,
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

    if (showExitConfirmation) {
        LoomAlertDialog(
            onDismissRequest = { showExitConfirmation = false },
            title = { LoomText("Exit Loom?", style = LoomTheme.typography.titleLarge) },
            text = { LoomText("Are you sure you want to exit the application?", style = LoomTheme.typography.bodyMedium) },
            confirmButton = {
                LoomButton(
                    onClick = {
                        showExitConfirmation = false
                        (context as? android.app.Activity)?.finish()
                    },
                    modifier = Modifier.testTag("confirm_exit_button"),
                ) {
                    LoomText("Exit", style = LoomTheme.typography.labelLarge)
                }
            },
            dismissButton = {
                LoomTextButton(
                    onClick = { showExitConfirmation = false },
                    modifier = Modifier.testTag("cancel_exit_button"),
                ) {
                    LoomText("Stay", style = LoomTheme.typography.labelLarge)
                }
            },
        )
    }
}
