package com.ariai.app.ui.screens

import com.ariai.app.util.tx
import com.ariai.app.util.promptTemplates
import com.ariai.app.util.UiLang

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import com.ariai.app.ui.theme.*
import com.ariai.app.ui.components.MenuIconBadge
import com.ariai.app.ui.components.MenuIconTone

import android.content.ClipData
import android.content.ContentValues
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
import androidx.compose.foundation.Image
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import java.io.File
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.ui.res.painterResource
import com.ariai.app.R
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import com.ariai.app.data.DocumentTextExtractor
import com.ariai.app.data.models.Attachment
import com.ariai.app.data.models.AttachmentType
import com.ariai.app.data.models.Agent
import com.ariai.app.data.models.AgentTool
import com.ariai.app.data.models.Chat
import com.ariai.app.data.models.ChatMessage
import com.ariai.app.data.models.MessageRole
import com.ariai.app.data.models.MessageStatus
import com.ariai.app.data.models.Provider
import com.ariai.app.data.models.ProviderType
import com.ariai.app.data.models.ReasoningLevel
import com.ariai.app.data.models.SearchMode
import com.ariai.app.data.remote.ChatGenerationState
import com.ariai.app.data.remote.ConnectionResult
import com.ariai.app.data.remote.ToolExecutionUpdate
import com.ariai.app.util.ReadResult
import com.ariai.app.util.bitmapAttachment
import com.ariai.app.util.readAttachment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Accent: Color @Composable @ReadOnlyComposable get() = AriAccent
private val Ink: Color @Composable @ReadOnlyComposable get() = AriInk
private val Muted: Color @Composable @ReadOnlyComposable get() = AriMuted
private val PageBg: Color @Composable @ReadOnlyComposable get() = AriPaper
/** Builds the speech intent: Persian or English, with Android 14+ language switching. */
private fun buildVoiceRecognitionIntent(): android.content.Intent {
    val preferredSpeechLanguage = if (
        UiLang.code == "fa" || java.util.Locale.getDefault().language == "fa"
    ) {
        "fa-IR"
    } else {
        "en-US"
    }
    return android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, preferredSpeechLanguage)

        // The UI can be English while the spoken language is Persian. Let Android 14+ switch
        // between both supported languages instead of forcing the recognizer to transcribe English.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val voiceLanguages = arrayListOf("fa-IR", "en-US")
            putExtra(android.speech.RecognizerIntent.EXTRA_ENABLE_LANGUAGE_DETECTION, true)
            putStringArrayListExtra(
                android.speech.RecognizerIntent.EXTRA_LANGUAGE_DETECTION_ALLOWED_LANGUAGES,
                voiceLanguages
            )
            putExtra(
                android.speech.RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH,
                android.speech.RecognizerIntent.LANGUAGE_SWITCH_BALANCED
            )
            putStringArrayListExtra(
                android.speech.RecognizerIntent.EXTRA_LANGUAGE_SWITCH_ALLOWED_LANGUAGES,
                voiceLanguages
            )
        }
    }
}

/** Maps a SpeechRecognizer error code to the message shown to the user. */
private fun voiceErrorReason(error: Int): String = when (error) {
    6, 7 -> "No speech was heard. Tap the mic and try again."
    1, 2, 4 -> "Voice input needs an internet connection on this device."
    8 -> "The speech recognizer is busy. Try again in a moment."
    9 -> "Microphone permission is needed for voice input."
    12, 13 -> "This speech language is not installed on this device."
    else -> "Voice input stopped. Try again."
}

/** Why the model cannot be used yet, or the hint to pick one. */
private fun buildModelSetupMessage(
    providers: List<Provider>,
    requestedProvider: Provider?,
    currentProvider: Provider?
): String = when {
    providers.isEmpty() -> tx("Add your first AI provider to start chatting")
    requestedProvider != null && !requestedProvider.enabled -> tx("Selected provider is disabled. Choose another model.")
    currentProvider == null -> tx("No provider is enabled. Enable one to start chatting.")
    currentProvider?.models?.isEmpty() == true -> tx("No models available. Manage providers to fetch models.")
    else -> tx("Tap to choose a model")
}

/** The tool name currently running, or null when no tool is active. */
private fun toolStatusLabel(state: ChatGenerationState, activeToolUpdate: ToolExecutionUpdate?): String? = when (state) {
    is ChatGenerationState.ToolCalling -> "${tx(activeToolUpdate?.label ?: state.toolName)} · ${tx("Calling tool")}"
    is ChatGenerationState.ToolExecuting -> "${tx(activeToolUpdate?.label ?: state.toolName)} · ${tx("Executing")}"
    else -> activeToolUpdate?.let { tx(it.label) }
}

/** Progress steps shown while a reply is being generated. */
private fun waitingStagesFor(replyStarted: Boolean, latestUserHasAttachments: Boolean): List<GenerationStage> = buildList {
    add(GenerationStage(tx("Sending your message"), GenerationStageState.DONE))
    if (latestUserHasAttachments) add(GenerationStage(tx("Reading attachments"), GenerationStageState.DONE))
    add(
        GenerationStage(
            tx("Waiting for the model"),
            if (replyStarted) GenerationStageState.DONE else GenerationStageState.ACTIVE
        )
    )
    add(
        GenerationStage(
            tx("Writing the reply"),
            if (replyStarted) GenerationStageState.ACTIVE else GenerationStageState.PENDING
        )
    )
}

/** Mutable timing values read by the chat UI: when the current generation started and how long each run took. */
private class GenerationTiming {
    var startedAtMs by mutableStateOf<Long?>(null)
    var elapsedSeconds by mutableStateOf(0L)
    var completedSeconds by mutableStateOf<Long?>(null)
    var chatId by mutableStateOf<String?>(null)
}

/** Keeps [GenerationTiming] in step with generation start and stop, and resets it when the chat changes. */
@Composable
private fun rememberGenerationTiming(generationActive: Boolean, screenChatId: String?): GenerationTiming {
    val timing = remember { GenerationTiming().apply { chatId = screenChatId } }
    LaunchedEffect(generationActive) {
        if (generationActive) {
            if (timing.startedAtMs == null) {
                timing.startedAtMs = SystemClock.elapsedRealtime()
                timing.elapsedSeconds = 0L
                timing.completedSeconds = null
            }
        } else {
            timing.startedAtMs?.let { startedAt ->
                val duration = ((SystemClock.elapsedRealtime() - startedAt) / 1_000L).coerceAtLeast(1L)
                timing.elapsedSeconds = duration
                timing.completedSeconds = duration
                timing.startedAtMs = null
            }
        }
    }
    LaunchedEffect(timing.startedAtMs) {
        val startedAt = timing.startedAtMs ?: return@LaunchedEffect
        while (true) {
            timing.elapsedSeconds = ((SystemClock.elapsedRealtime() - startedAt) / 1_000L).coerceAtLeast(0L)
            delay(1_000L)
        }
    }
    LaunchedEffect(screenChatId) {
        if (timing.chatId != screenChatId && !generationActive) {
            timing.startedAtMs = null
            timing.elapsedSeconds = 0L
            timing.completedSeconds = null
        }
        timing.chatId = screenChatId
    }
    return timing
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewChatScreen(
    chat: Chat?,
    messages: List<ChatMessage>,
    recentModelKeys: List<String> = emptyList(),
    isStreaming: Boolean,
    isSending: Boolean = false,
    currentStreamingContent: String,
    toolExecutionUpdates: List<ToolExecutionUpdate> = emptyList(),
    generationState: ChatGenerationState = ChatGenerationState.Idle,
    selectedModel: String?,
    selectedProviderId: String? = chat?.providerId,
    providers: List<Provider> = emptyList(),
    reasoning: ReasoningLevel = ReasoningLevel.AUTO,
    searchMode: SearchMode = SearchMode.OFF,
    searchProvider: String? = null,
    searchKeys: Map<String, String> = emptyMap(),
    biometricLockEnabled: Boolean = false,
    favorites: Set<String> = emptySet(),
    modelUsageCounts: Map<Pair<String, String>, Int> = emptyMap(),
    onSendMessage: (String, List<Attachment>, ReasoningLevel, SearchMode, (Boolean) -> Unit) -> Boolean,
    onStopGeneration: () -> Unit = {},
    onBack: () -> Unit,
    onRenameChat: (String) -> Unit = {},
    onBranchMessage: (ChatMessage) -> Unit,
    onNavigateToBranch: (String) -> Unit = {},
    onRegenerate: (ChatMessage) -> Unit,
    onCopyMessage: (String) -> Unit,
    onOpenDrawer: () -> Unit = {},
    onSelectModel: (String, String) -> Unit = { _, _ -> },
    onEditImage: (ChatMessage, String, File?) -> Unit = { _, _, mask -> mask?.delete() },
    onToggleFavorite: (String, String) -> Unit = { _, _ -> },
    onReasoningChange: (ReasoningLevel) -> Unit = {},
    onSearchModeChange: (SearchMode) -> Unit = {},
    onSearchProviderChange: (String) -> Unit = {},
    onSaveSearchKey: (String, String) -> Unit = { _, _ -> },
    onCompressHistory: ((String) -> Unit) -> Unit = {},
    onNewImageChat: () -> Unit = {},
    chatMode: ChatMode = ChatMode.TEXT,
    onChatModeChange: (ChatMode) -> Unit = {},
    onOpenExtensions: () -> Unit = {},
    onAddProvider: () -> Unit = {},
    onManageProviders: () -> Unit = {},
    onSaveNativeSearchProvider: (Provider, (Provider?) -> Unit) -> Unit = { _, onSaved -> onSaved(null) },
    onCheckProvider: suspend (Provider) -> com.ariai.app.data.remote.ConnectionResult,
    onUpdateChatOptions: (Float, Float, String?) -> Unit = { _, _, _ -> },
    fontSize: Int = 15,
    modifier: Modifier = Modifier,
    screenChatId: String? = chat?.id,
    onChatScreenDisposed: (String) -> Unit = {},
    activeAgent: Agent? = null,
    onOpenAgents: () -> Unit = {}
) {
    val onChatDisposedState = rememberUpdatedState(onChatScreenDisposed)
    DisposableEffect(screenChatId) {
        val disposedChatId = screenChatId
        onDispose { disposedChatId?.let(onChatDisposedState.value) }
    }

    var inputText by remember { mutableStateOf("") }
    // Voice input with the device's built-in speech recognizer. Spoken text is added to the input box.
    var listening by remember { mutableStateOf(false) }
    var showVoiceDisclosure by remember { mutableStateOf(false) }
    var voiceDisclosureAccepted by remember { mutableStateOf(false) }
    val voiceContext = LocalContext.current
    val onDeviceSpeechRecognitionAvailable = remember(voiceContext) {
        android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S &&
            android.speech.SpeechRecognizer.isOnDeviceRecognitionAvailable(voiceContext)
    }
    val recognizer = remember(voiceContext, onDeviceSpeechRecognitionAvailable) {
        when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && onDeviceSpeechRecognitionAvailable ->
                android.speech.SpeechRecognizer.createOnDeviceSpeechRecognizer(voiceContext)
            android.speech.SpeechRecognizer.isRecognitionAvailable(voiceContext) ->
                android.speech.SpeechRecognizer.createSpeechRecognizer(voiceContext)
            else -> null
        }
    }
    DisposableEffect(recognizer) { onDispose { recognizer?.destroy() } }
    val standardRecognizer = remember(voiceContext) {
        if (android.speech.SpeechRecognizer.isRecognitionAvailable(voiceContext)) {
            android.speech.SpeechRecognizer.createSpeechRecognizer(voiceContext)
        } else {
            null
        }
    }
    DisposableEffect(standardRecognizer) { onDispose { standardRecognizer?.destroy() } }
    var activeRecognizer by remember { mutableStateOf<android.speech.SpeechRecognizer?>(null) }
    fun startListening(useStandard: Boolean = false) {
        val engine = (if (useStandard) standardRecognizer else recognizer) ?: return
        activeRecognizer = engine
        // Text already typed stays; spoken text is added after it, and partial results update it live.
        val baseText = inputText.trim()
        fun showSpoken(spoken: String) {
            inputText = listOf(baseText, spoken.trim()).filter { it.isNotEmpty() }.joinToString(" ")
        }
        engine.setRecognitionListener(object : android.speech.RecognitionListener {
            override fun onResults(results: android.os.Bundle?) {
                val spoken = results?.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                if (spoken.isNotBlank()) showSpoken(spoken)
                listening = false
            }
            override fun onPartialResults(partialResults: android.os.Bundle?) {
                val spoken = partialResults?.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                if (spoken.isNotBlank()) showSpoken(spoken)
            }
            override fun onError(error: Int) {
                // The on-device engine may lack the language pack; retry once with the standard recognizer.
                if ((error == 12 || error == 13) && !useStandard && standardRecognizer != null) {
                    startListening(useStandard = true)
                    return
                }
                listening = false
                // Any text heard so far is already in the box. Tell the user why it stopped.
                android.widget.Toast.makeText(voiceContext, tx(voiceErrorReason(error)), android.widget.Toast.LENGTH_LONG).show()
            }
            override fun onReadyForSpeech(params: android.os.Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: android.os.Bundle?) {}
        })
        val recognitionIntent = buildVoiceRecognitionIntent()
        engine.startListening(recognitionIntent)
        listening = true
    }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startListening()
    }
    val requestVoiceInput = {
        if (!voiceDisclosureAccepted) {
            showVoiceDisclosure = true
        } else if (
            androidx.core.content.ContextCompat.checkSelfPermission(
                voiceContext, android.Manifest.permission.RECORD_AUDIO
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            startListening()
        } else {
            micPermission.launch(android.Manifest.permission.RECORD_AUDIO)
        }
    }
    if (showVoiceDisclosure) {
        VoiceInputDisclosureDialog(
            onDeviceRecognition = onDeviceSpeechRecognitionAvailable,
            onDismiss = { showVoiceDisclosure = false },
            onContinue = {
                showVoiceDisclosure = false
                voiceDisclosureAccepted = true
                if (
                    androidx.core.content.ContextCompat.checkSelfPermission(
                        voiceContext, android.Manifest.permission.RECORD_AUDIO
                    ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                ) startListening() else micPermission.launch(android.Manifest.permission.RECORD_AUDIO)
            }
        )
    }
    var pending by remember { mutableStateOf<List<Attachment>>(emptyList()) }
    var showModelSheet by remember { mutableStateOf(false) }
    var showQuickParameters by remember { mutableStateOf(false) }
    var showTemplates by remember { mutableStateOf(false) }
    var showFullEditor by remember { mutableStateOf(false) }
    var editingImage by remember { mutableStateOf<ChatMessage?>(null) }
    editingImage?.let { source ->
        EditImageDialog(
            source = source,
            onDismiss = { editingImage = null },
            onConfirm = { instruction, mask ->
                onEditImage(source, instruction, mask)
                editingImage = null
            }
        )
    }
    var showRename by remember { mutableStateOf(false) }
    var renameText by remember { mutableStateOf("") }
    val startRenamingChat = {
        renameText = chat?.title.orEmpty()
        showRename = true
    }
    if (showRename) {
        RenameChatDialog(
            text = renameText,
            onTextChange = { renameText = it },
            onSave = {
                onRenameChat(renameText)
                showRename = false
            },
            onDismiss = { showRename = false }
        )
    }

    if (showFullEditor) {
        FullScreenMessageEditor(
            text = inputText,
            onTextChange = { inputText = it },
            onCollapse = { showFullEditor = false }
        )
    }
    var showAttachments by remember { mutableStateOf(false) }
    var showNonGeminiVideoWarning by remember { mutableStateOf(false) }
    var pendingVideoUris by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var mediaPickerVideoConfirmed by remember { mutableStateOf(false) }
    var showThinking by remember { mutableStateOf(false) }
    var showSearch by remember { mutableStateOf(false) }
    var searchSheetAuthenticated by remember(biometricLockEnabled) { mutableStateOf(!biometricLockEnabled) }
    var sensitiveAuthAttempt by remember { mutableIntStateOf(0) }
    val currentShowSearch by rememberUpdatedState(showSearch)
    var showTopMenu by remember { mutableStateOf(false) }
    DisposableEffect(biometricLockEnabled) {
        val lifecycle = ProcessLifecycleOwner.get().lifecycle
        var backgrounded = false
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                backgrounded = true
                if (biometricLockEnabled && currentShowSearch) searchSheetAuthenticated = false
            } else if (event == Lifecycle.Event.ON_START && backgrounded) {
                backgrounded = false
                if (biometricLockEnabled && currentShowSearch) sensitiveAuthAttempt++
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    val requestedProvider = providers.firstOrNull { it.id == selectedProviderId }
    val currentProvider = requestedProvider?.takeIf { it.enabled } ?: providers.firstOrNull { it.enabled }
    var connectionResult by remember(requestedProvider?.id) { mutableStateOf<ConnectionResult?>(null) }
    var checkingConnection by remember(requestedProvider?.id) { mutableStateOf(false) }
    val selectedModelCapabilities = requestedProvider?.models?.firstOrNull { it.id == selectedModel }
    val selectedModelReady = requestedProvider?.enabled == true && selectedModelCapabilities != null
    val modelSetupMessage = buildModelSetupMessage(providers, requestedProvider, currentProvider)
    val selectedModelLabel = selectedModelCapabilities?.displayName
        ?: selectedModel?.substringAfterLast('/')
        ?: tx("Choose model")
    val selectedModelIsImageOnly = selectedModelCapabilities?.let { it.supportsImageGen && !it.outputsText } == true
    val selectedModelIsVideoOnly = selectedModelCapabilities?.let { it.supportsVideoGen && !it.outputsText } == true
    val selectedModelIsAudioOnly = selectedModelCapabilities?.let { it.supportsAudioGen && !it.outputsText } == true
    val hasStreamingText = currentStreamingContent.isNotBlank()
    val retryableAssistantMessages = remember(messages) { retryableAssistantMessageFlags(messages) }
    val generationActive = isSending || isStreaming
    val showWaitingStatus = generationActive && !hasStreamingText
    val activeToolUpdate = toolExecutionUpdates.lastOrNull { it.phase.isActive }
    val toolStateLabel = toolStatusLabel(generationState, activeToolUpdate)
    val waitingStatus = when {
        toolStateLabel != null -> toolStateLabel
        chatMode == ChatMode.IMAGE || selectedModelIsImageOnly -> tx("Preparing image generation")
        chatMode == ChatMode.VIDEO || selectedModelIsVideoOnly -> tx("Preparing video generation")
        chatMode == ChatMode.AUDIO || selectedModelIsAudioOnly -> tx("Preparing audio generation")
        searchMode != SearchMode.OFF -> tx("Searching the web")
        else -> tx("Thinking")
    }
    val latestUserHasAttachments = messages.lastOrNull { it.role == MessageRole.USER }
        ?.attachments?.isNotEmpty() == true
    val replyStarted = hasStreamingText
    val waitingStages = waitingStagesFor(replyStarted, latestUserHasAttachments)
    val completedStatus = when {
        chatMode == ChatMode.IMAGE || selectedModelIsImageOnly -> tx("Image ready")
        chatMode == ChatMode.VIDEO || selectedModelIsVideoOnly -> tx("Video ready")
        chatMode == ChatMode.AUDIO || selectedModelIsAudioOnly -> tx("Audio ready")
        searchMode != SearchMode.OFF -> tx("Search finished")
        else -> tx("Think time")
    }
    val timing = rememberGenerationTiming(generationActive, screenChatId)
    val showCompletedTiming = !generationActive && timing.completedSeconds != null &&
        messages.lastOrNull()?.let { it.role == MessageRole.ASSISTANT && it.status != MessageStatus.ERROR } == true
    val imageGenerationAvailable = providers.any { provider ->
        provider.enabled && provider.models.any { it.supportsImageGen }
    }
    val agentExamples = activeAgent?.examples.orEmpty()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()
        .take(5)
    val agentToolsSummary = activeAgent?.tools.orEmpty().mapNotNull { tool ->
        when (tool) {
            AgentTool.CALCULATOR -> tx("Calculator") +
                if (selectedModelCapabilities?.supportsFunctionCalling == false) " (${tx("Off")})" else ""
            AgentTool.WEB_SEARCH -> tx("Web search") + if (searchMode == SearchMode.OFF) " (${tx("Off")})" else ""
            AgentTool.IMAGE_GENERATION -> tx("Image mode") + if (chatMode != ChatMode.IMAGE) " (${tx("Off")})" else ""
            AgentTool.MCP -> tx("MCP tools")
            AgentTool.CODE_EXECUTION, AgentTool.MEMORY -> null
        }
    }.distinct()
    val storedChatTitle = chat?.title?.takeIf { it.isNotBlank() }
    val isUntitledChat = storedChatTitle == null ||
        storedChatTitle.equals("New Chat", ignoreCase = true) || storedChatTitle == tx("New chat")
    val chatHeaderTitle = if (activeAgent != null && isUntitledChat) {
        activeAgent.name
    } else {
        storedChatTitle ?: tx("New chat")
    }

    // Follow the newest text only while the user is at the bottom. Once they scroll up, stay where they are.
    var followStream by remember { mutableStateOf(true) }
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
            if (!scrolling) {
                followStream = !listState.canScrollForward
            }
        }
    }
    // Wait for the streamed text to be measured, then keep the bottom of its row inside the viewport.
    // Streaming rows do not animate their size: an animated height would make the scroll chase stale layout.
    suspend fun followToEnd() {
        val itemCount = messages.size + if (hasStreamingText || showWaitingStatus) 1 else 0
        val target = itemCount - 1
        if (target < 0) return

        repeat(4) {
            withFrameNanos { }
            val info = listState.layoutInfo
            if (target >= info.totalItemsCount) return@repeat
            val lastItem = info.visibleItemsInfo.firstOrNull { it.index == target }
            if (lastItem == null) {
                listState.scrollToItem(target)
                return@repeat
            }
            if (lastItem.size <= 0) return@repeat

            val overflow = lastItem.offset + lastItem.size - info.viewportEndOffset
            if (overflow <= 0) return
            // scrollToItem's offset is relative to the first visible item, so add only the hidden tail.
            listState.scrollToItem(
                listState.firstVisibleItemIndex,
                listState.firstVisibleItemScrollOffset + overflow
            )
        }
    }

    LaunchedEffect(messages.size, currentStreamingContent.length, showWaitingStatus) {
        if (!hasStreamingText && messages.lastOrNull()?.role == MessageRole.USER) followStream = true
        if (followStream) followToEnd()
    }
    // The keyboard shrinks the list. If the user was at the bottom, keep the newest text visible.
    val imeBottom = WindowInsets.ime.getBottom(LocalDensity.current)
    LaunchedEffect(imeBottom) {
        if (followStream) followToEnd()
    }

    fun showNote(text: String) {
        scope.launch { snackbarHostState.showSnackbar(text) }
    }

    LaunchedEffect(showSearch, biometricLockEnabled, sensitiveAuthAttempt) {
        if (!showSearch) {
            searchSheetAuthenticated = !biometricLockEnabled
            return@LaunchedEffect
        }
        if (!biometricLockEnabled) {
            searchSheetAuthenticated = true
            return@LaunchedEffect
        }
        searchSheetAuthenticated = false
        val activity = context as? androidx.fragment.app.FragmentActivity
        val authenticated = activity != null && authenticateSensitiveSettings(activity)
        if (authenticated) {
            searchSheetAuthenticated = true
        } else {
            showSearch = false
            showNote(tx("Authentication was cancelled or failed."))
        }
    }

    fun copyToClipboard(text: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(tx("Message"), text))
        showNote(tx("Copied"))
        onCopyMessage(text)
    }

    fun shareText(text: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        context.startActivity(Intent.createChooser(intent, null))
    }

    fun saveImage(path: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            showNote(tx("Saving needs Android 10 or newer"))
            return
        }
        scope.launch {
            val result = try {
                withContext(Dispatchers.IO) {
                    val file = File(path)
                    val extension = file.extension.lowercase().takeIf { it in setOf("png", "jpg", "jpeg", "webp", "gif") } ?: "png"
                    val mimeType = when (extension) {
                        "jpg", "jpeg" -> "image/jpeg"
                        "webp" -> "image/webp"
                        "gif" -> "image/gif"
                        else -> "image/png"
                    }
                    val values = ContentValues().apply {
                        put(MediaStore.Images.Media.DISPLAY_NAME, "ariai_${System.currentTimeMillis()}.$extension")
                        put(MediaStore.Images.Media.MIME_TYPE, mimeType)
                        put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/AriAi")
                    }
                    val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                        ?: throw java.io.IOException("Could not create image in MediaStore")
                    try {
                        val output = context.contentResolver.openOutputStream(uri)
                            ?: throw java.io.IOException("Could not open image output stream")
                        output.use { out -> file.inputStream().use { it.copyTo(out) } }
                    } catch (e: Exception) {
                        context.contentResolver.delete(uri, null, null)
                        throw e
                    }
                }
                Result.success(Unit)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
            result.onSuccess { showNote(tx("Saved to Pictures/AriAi")) }
                .onFailure { showNote(tx("Save failed")) }
        }
    }

    fun readFiles(uris: List<Uri>) {
        if (uris.isEmpty()) return
        scope.launch {
            val documentExtractor = DocumentTextExtractor(context)
            for (uri in uris) {
                val isDocument = try {
                    documentExtractor.supports(uri)
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    com.ariai.app.util.AppLog.warn(e, "NewChatScreen.kt")
                    false
                }
                val result = if (isDocument) {
                    val extractedText = documentExtractor.extractText(uri)
                    if (extractedText.isFailure) {
                        showNote(tx("Could not read this document."))
                        continue
                    }
                    readAttachment(context, uri, extractedText.getOrThrow())
                } else {
                    readAttachment(context, uri)
                }
                when (result) {
                    is ReadResult.Ok -> pending = pending + result.attachment
                    is ReadResult.Error -> showNote(result.message)
                }
            }
        }
    }

    fun addFiles(uris: List<Uri>, videoAlreadyConfirmed: Boolean = false) {
        val hasAudio = uris.any { uri ->
            runCatching { context.contentResolver.getType(uri)?.startsWith("audio/", ignoreCase = true) == true }
                .getOrDefault(false)
        }
        if (hasAudio && selectedModelCapabilities?.supportsAudioInput != true) {
            showNote(tx("This model cannot listen to audio. Choose a model with audio input, or the audio will be sent as a note only."))
        }
        val videoUris = uris.filter { uri ->
            runCatching { context.contentResolver.getType(uri)?.startsWith("video/", ignoreCase = true) == true }
                .getOrDefault(false)
        }
        val otherUris = uris.filterNot(videoUris.toSet()::contains)
        readFiles(otherUris)
        if (videoUris.isEmpty() || currentProvider?.type == ProviderType.GEMINI || videoAlreadyConfirmed) {
            readFiles(videoUris)
        } else {
            pendingVideoUris = (pendingVideoUris + videoUris).distinct()
            showNonGeminiVideoWarning = true
        }
    }

    val mediaPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(20)) { uris ->
        val confirmedVideo = mediaPickerVideoConfirmed
        mediaPickerVideoConfirmed = false
        if (uris.isNotEmpty()) addFiles(uris, videoAlreadyConfirmed = confirmedVideo)
    }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) addFiles(uris)
    }
    val cameraPicker = rememberLauncherForActivityResult(ActivityResultContracts.TakePicturePreview()) { bitmap ->
        if (bitmap != null) {
            scope.launch {
                pending = pending + withContext(Dispatchers.Default) { bitmapAttachment(bitmap) }
            }
        }
    }

    fun send() {
        val text = inputText.trim()
        val submittedAttachments = pending
        if ((text.isBlank() && submittedAttachments.isEmpty()) || !selectedModelReady || isStreaming || isSending) return
        onSendMessage(text, submittedAttachments, reasoning, searchMode) { saved ->
            if (saved && inputText.trim() == text && pending == submittedAttachments) {
                inputText = ""
                pending = emptyList()
            }
        }
    }

    fun launchPickerAfterSheetCloses(launch: () -> Unit) {
        // Let the modal finish dismissing before handing control to an external Android activity.
        scope.launch {
            delay(350)
            launch()
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            launchPickerAfterSheetCloses { cameraPicker.launch(null) }
        } else {
            showNote(tx("Camera permission denied."))
        }
    }

    fun launchCameraCapture() {
        if (
            androidx.core.content.ContextCompat.checkSelfPermission(
                context, android.Manifest.permission.CAMERA
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            launchPickerAfterSheetCloses { cameraPicker.launch(null) }
        } else {
            cameraPermissionLauncher.launch(android.Manifest.permission.CAMERA)
        }
    }

    if (showModelSheet) {
        ModelPickerWorkspace(
            providers = providers.map { p -> p.copy(models = p.models.filter { it.enabled }) },
            recentModelKeys = recentModelKeys,
            selectedProviderId = selectedProviderId,
            selectedModelId = selectedModel,
            favorites = favorites,
            modelUsageCounts = modelUsageCounts,
            onToggleFavorite = onToggleFavorite,
            onSelect = onSelectModel,
            onAddProvider = { showModelSheet = false; onAddProvider() },
            onManageProviders = { showModelSheet = false; onManageProviders() },
            onCheckProvider = onCheckProvider,
            onDismiss = { showModelSheet = false }
        )
    }
    if (showTemplates) {
        PromptTemplatesDialog(
            onDismiss = { showTemplates = false },
            onPick = { text ->
                inputText = if (inputText.isBlank()) text else inputText.trimEnd() + "\n\n" + text
                showTemplates = false
            }
        )
    }
    if (showQuickParameters) {
        QuickParametersSheet(
            temperature = chat?.temperature ?: 0.7f,
            topP = chat?.topP ?: 1.0f,
            systemPrompt = chat?.systemPrompt,
            onSave = { temperature, topP, systemPrompt ->
                onUpdateChatOptions(temperature, topP, systemPrompt)
                showQuickParameters = false
            },
            onDismiss = { showQuickParameters = false }
        )
    }
    if (showAttachments) {
        AttachmentSheet(
            onPhoto = {
                mediaPickerVideoConfirmed = false
                launchPickerAfterSheetCloses {
                    mediaPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }
            },
            onVideoFile = {
                if (currentProvider?.type == ProviderType.GEMINI) {
                    mediaPickerVideoConfirmed = true
                    launchPickerAfterSheetCloses {
                        mediaPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                    }
                } else {
                    pendingVideoUris = emptyList()
                    showNonGeminiVideoWarning = true
                }
            },
            onCamera = { launchCameraCapture() },
            onFile = {
                launchPickerAfterSheetCloses {
                    // Any file type: unknown types are checked by readAttachment (text is accepted, binary refused).
                    filePicker.launch(arrayOf("*/*"))
                }
            },
            onCompress = { onCompressHistory { showNote(it) } },
            onExtensions = onOpenExtensions,
            onImage = {
                if (imageGenerationAvailable) onChatModeChange(ChatMode.IMAGE)
                else showNote(tx("No image model found. Add an image model, or fetch the models in provider settings."))
            },
            onVideo = {
                if (providers.any { p -> p.enabled && p.models.any { it.supportsVideoGen } }) onChatModeChange(ChatMode.VIDEO)
                else showNote(tx("No video model. Fetch models in provider settings."))
            },
            onAudio = {
                if (providers.any { p -> p.enabled && p.models.any { it.supportsAudioGen } }) onChatModeChange(ChatMode.AUDIO)
                else showNote(tx("No audio model. Fetch models in provider settings."))
            },
            onDismiss = { showAttachments = false }
        )
    }
    if (showNonGeminiVideoWarning) {
        NonGeminiVideoWarningDialog(
            onDismiss = {
                showNonGeminiVideoWarning = false
                pendingVideoUris = emptyList()
            },
            onContinue = {
                showNonGeminiVideoWarning = false
                val selectedVideos = pendingVideoUris
                pendingVideoUris = emptyList()
                if (selectedVideos.isNotEmpty()) {
                    readFiles(selectedVideos)
                } else {
                    mediaPickerVideoConfirmed = true
                    launchPickerAfterSheetCloses {
                        mediaPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                    }
                }
            }
        )
    }
    if (showThinking) {
        ThinkingDepthSheet(level = reasoning, onLevelChange = onReasoningChange, onDismiss = { showThinking = false })
    }
    if (showSearch && (!biometricLockEnabled || searchSheetAuthenticated)) {
        SearchSheet(
            mode = searchMode,
            providers = providers,
            selectedProviderId = selectedProviderId,
            selectedModelId = selectedModel,
            onModeChange = onSearchModeChange,
            onSelectSearchModel = onSelectModel,
            onSaveProvider = onSaveNativeSearchProvider,
            onDismiss = { showSearch = false },
            searchProvider = searchProvider,
            searchKeys = searchKeys,
            onSearchProviderChange = onSearchProviderChange,
            onSaveSearchKey = onSaveSearchKey
        )
    }

    // One continuous backdrop: page colour at the top fading smoothly into icy blue at the bottom.
    val chatBackdrop = Brush.verticalGradient(
        colorStops = arrayOf(
            0f to PageBg,
            0.45f to PageBg,
            1f to AriAccentSoft.copy(alpha = 0.6f).compositeOver(PageBg)
        )
    )
    Scaffold(
        containerColor = Color.Transparent,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        modifier = modifier.background(chatBackdrop),
        topBar = {
            Column(modifier = Modifier.fillMaxWidth()) {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                    navigationIcon = {
                        IconButton(onClick = onOpenDrawer) {
                            Icon(painterResource(R.drawable.ic_menu_staggered), contentDescription = tx("Open menu"), tint = Ink)
                        }
                    },
                    title = {
                        ChatHeaderTitle(
                            chatTitle = chatHeaderTitle,
                            activeAgent = activeAgent,
                            onTitleClick = startRenamingChat,
                            onAgentClick = onOpenAgents
                        )
                    },
                    actions = {
                        val contextLimit = selectedModelCapabilities?.contextWindow?.takeIf { it > 0 } ?: 0
                        if (contextLimit > 0) {
                            val latestUserIndex = messages.indexOfLast { it.role == MessageRole.USER }
                            val latestAssistantIndex = messages.indexOfLast { it.role == MessageRole.ASSISTANT }
                            val actualPromptTokens = messages.getOrNull(latestAssistantIndex)
                                ?.takeIf { latestAssistantIndex > latestUserIndex && it.status != MessageStatus.ERROR }
                                ?.usage?.promptTokens?.takeIf { it > 0 }
                            val visibleTokens = messages.filter { it.role != MessageRole.SYSTEM }.sumOf { message ->
                                ((message.content.length + 3).toLong() / 4L) + message.attachments.sumOf { attachment ->
                                    ((attachment.textContent?.length ?: 0).toLong() + 3L) / 4L + when (attachment.type) {
                                        AttachmentType.IMAGE -> 768L
                                        AttachmentType.VIDEO -> 2048L
                                        else -> 0L
                                    }
                                }
                            } + ((chat?.systemPrompt?.length ?: 0).toLong() + 3L) / 4L
                            val tokenCount = actualPromptTokens ?: visibleTokens.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                            ContextUsageIndicator(
                                tokens = tokenCount,
                                contextWindow = contextLimit,
                                approximate = actualPromptTokens == null,
                                onClick = {
                                    val prefix = if (actualPromptTokens == null) tx("Approx.") + " " else ""
                                    showNote("$prefix$tokenCount / $contextLimit ${tx("tokens in context")}")
                                }
                            )
                        } else {
                            // Fresh chat or a model without a known context window: keep the
                            // indicator visible; tapping it points the user at the model picker.
                            ContextUsageIndicator(
                                tokens = 0,
                                contextWindow = 0,
                                approximate = true,
                                onClick = { showNote(tx("Choose model")) }
                            )
                        }
                        Box {
                            IconButton(onClick = { showTopMenu = true }) {
                                Icon(Icons.Default.MoreHoriz, contentDescription = tx("More"), tint = Ink)
                            }
                            val menuShape = paperPopupShape(18.dp)
                            val tokensUsed = remember(messages) { messages.sumOf { it.usage?.totalTokens ?: 0 } }
                            DropdownMenu(
                                expanded = showTopMenu,
                                onDismissRequest = { showTopMenu = false },
                                modifier = Modifier.background(AriCard, menuShape).then(paperPopupModifier(menuShape))
                            ) {
                                DropdownMenuItem(
                                    text = { Text(if (checkingConnection) tx("Checking…") else tx("Check connection")) },
                                    leadingIcon = { MenuIconBadge(Icons.Default.NetworkCheck, MenuIconTone.Blue, badgeSize = 30.dp, iconSize = 16.dp) },
                                    enabled = requestedProvider?.enabled == true && !checkingConnection,
                                    onClick = {
                                        showTopMenu = false
                                        val provider = requestedProvider?.takeIf { it.enabled }
                                        if (provider != null) scope.launch {
                                            checkingConnection = true
                                            try {
                                                connectionResult = onCheckProvider(provider)
                                                when (val result = connectionResult) {
                                                    is ConnectionResult.Ok -> showNote("${tx("Connected")} · ${result.durationMs} ms · ${result.models} ${tx("models")}")
                                                    is ConnectionResult.Failed -> showNote(result.problem)
                                                    null -> Unit
                                                }
                                            } catch (cancelled: CancellationException) {
                                                throw cancelled
                                            } catch (error: Exception) {
                                                connectionResult = ConnectionResult.Failed(tx("Could not connect"), error.message.orEmpty())
                                                showNote(tx("Could not connect"))
                                            } finally {
                                                checkingConnection = false
                                            }
                                        }
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(tx("Quick parameters")) },
                                    leadingIcon = { MenuIconBadge(Icons.Default.Tune, MenuIconTone.Mint, badgeSize = 30.dp, iconSize = 16.dp) },
                                    onClick = { showTopMenu = false; showQuickParameters = true }
                                )
                                DropdownMenuItem(
                                    text = { Text(tx("Rename chat")) },
                                    leadingIcon = { MenuIconBadge(Icons.Default.Edit, MenuIconTone.Blue, badgeSize = 30.dp, iconSize = 16.dp) },
                                    onClick = {
                                        showTopMenu = false
                                        startRenamingChat()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(tx("Copy conversation")) },
                                    leadingIcon = { MenuIconBadge(Icons.Default.ContentCopy, MenuIconTone.Mint, badgeSize = 30.dp, iconSize = 16.dp) },
                                    onClick = {
                                        showTopMenu = false
                                        copyToClipboard(messages.filter { it.role != MessageRole.SYSTEM }.joinToString("\n\n") { it.content })
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(tx("Export chat")) },
                                    leadingIcon = { MenuIconBadge(Icons.Default.Share, MenuIconTone.Blue, badgeSize = 30.dp, iconSize = 16.dp) },
                                    enabled = messages.any { it.role != MessageRole.SYSTEM && it.content.isNotBlank() },
                                    onClick = {
                                        showTopMenu = false
                                        shareText(chatTranscript(messages))
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(tx("Prompt templates")) },
                                    leadingIcon = { MenuIconBadge(Icons.Default.Description, MenuIconTone.Mint, badgeSize = 30.dp, iconSize = 16.dp) },
                                    onClick = { showTopMenu = false; showTemplates = true }
                                )
                                if (tokensUsed > 0) {
                                    DropdownMenuItem(
                                        text = { Text("${tx("Tokens used")}: ${"%,d".format(tokensUsed)}") },
                                        leadingIcon = { MenuIconBadge(Icons.Default.Tune, MenuIconTone.Mint, badgeSize = 30.dp, iconSize = 16.dp) },
                                        enabled = false,
                                        onClick = {}
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text(tx("Image chat")) },
                                    leadingIcon = { MenuIconBadge(Icons.Default.Image, MenuIconTone.Blue, badgeSize = 30.dp, iconSize = 16.dp) },
                                    onClick = {
                                        showTopMenu = false
                                        if (imageGenerationAvailable) onNewImageChat()
                                        else showNote(tx("No image model found. Add an image model, or fetch the models in provider settings."))
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(tx("Compress history")) },
                                    leadingIcon = { MenuIconBadge(Icons.Default.Archive, MenuIconTone.Mint, badgeSize = 30.dp, iconSize = 16.dp) },
                                    onClick = {
                                        showTopMenu = false
                                        onCompressHistory { showNote(it) }
                                    }
                                )
                            }
                        }
                    }
                )
                Box(
                    modifier = Modifier.fillMaxWidth()
                        .testTag("chat-model-selector-container")
                        .padding(horizontal = 12.dp, vertical = 2.dp),
                    contentAlignment = Alignment.Center
                ) {
                    ChatModelSelector(
                        provider = requestedProvider ?: currentProvider,
                        modelName = selectedModelLabel,
                        onClick = { showModelSheet = true },
                        modifier = Modifier.testTag("chat-model-floater")
                    )
                }
            }
        },
        bottomBar = {
            ChatComposerBar(
                state = ChatComposerState(
                    pending = pending,
                    inputText = inputText,
                    chatMode = chatMode,
                    selectedModelReady = selectedModelReady,
                    isStreaming = isStreaming,
                    isSending = isSending,
                    searchMode = searchMode,
                    listening = listening,
                    activeAgent = activeAgent
                ),
                callbacks = ChatComposerCallbacks(
                    onRemoveAttachment = { attachmentId ->
                        pending = pending.filterNot { it.id == attachmentId }
                    },
                    onInputTextChange = { inputText = it },
                    onExpand = { showFullEditor = true },
                    onChatModeChange = onChatModeChange,
                    onStopGeneration = onStopGeneration,
                    onSend = { send() },
                    onShowAttachments = { showAttachments = true },
                    onShowSearch = { showSearch = true },
                    onToggleListening = {
                        if (listening) {
                            activeRecognizer?.stopListening()
                            listening = false
                        } else {
                            requestVoiceInput()
                        }
                    }
                )
            )
        }
    ) { padding ->
        if (messages.isEmpty() && !hasStreamingText && !isSending) {
            EmptyChatWelcome(
                modifier = Modifier.fillMaxSize().padding(padding).clipToBounds(),
                content = WelcomeContent(
                    activeAgent = activeAgent,
                    compactWelcome = imeBottom > 0,
                    selectedModelReady = selectedModelReady,
                    modelSetupMessage = modelSetupMessage,
                    providers = providers,
                    currentProvider = currentProvider,
                    agentToolsSummary = agentToolsSummary,
                    agentExamples = agentExamples
                ),
                onManageProviders = onManageProviders,
                onInputTextChange = { inputText = it }
            )
        } else {
            Column(modifier = Modifier.fillMaxSize().padding(padding)) {
                // Keep this control in normal layout flow so it reserves room above the first
                // message instead of obscuring the message text beneath it.
                ThinkingChip(
                    level = reasoning,
                    onClick = { showThinking = true },
                    modifier = Modifier
                        .padding(start = 12.dp, top = 6.dp, bottom = 4.dp)
                        .testTag("chat-thinking-chip")
                )
                Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                    ChatMessageList(
                        listState = listState,
                        state = ChatMessageListState(
                            messages = messages,
                            retryableAssistantMessages = retryableAssistantMessages,
                            toolExecutionUpdates = toolExecutionUpdates,
                            showCompletedTiming = showCompletedTiming,
                            completedStatus = completedStatus,
                            completedGenerationSeconds = timing.completedSeconds,
                            isStreaming = isStreaming,
                            isSending = isSending,
                            fontSize = fontSize,
                            hasStreamingText = hasStreamingText,
                            showWaitingStatus = showWaitingStatus,
                            generationActive = generationActive,
                            waitingStatus = waitingStatus,
                            elapsedGenerationSeconds = timing.elapsedSeconds,
                            waitingStages = waitingStages,
                            currentStreamingContent = currentStreamingContent
                        ),
                        actions = ChatMessageActions(
                            copyToClipboard = ::copyToClipboard,
                            shareText = ::shareText,
                            saveImage = ::saveImage,
                            onEditImage = { editingImage = it },
                            onBranchMessage = onBranchMessage,
                            onRegenerate = onRegenerate,
                            onNavigateToBranch = onNavigateToBranch
                        )
                    )
                    ScrollJumpControls(
                        listState = listState,
                        onTop = { scope.launch { listState.animateScrollToItem(0) } },
                        onLatest = {
                            followStream = true
                            scope.launch {
                                val last = listState.layoutInfo.totalItemsCount - 1
                                if (last >= 0) listState.animateScrollToItem(last)
                            }
                        }
                    )
                }
            }

        }
    }
}

private data class ChatMessageListState(
    val messages: List<ChatMessage>,
    val retryableAssistantMessages: List<Boolean>,
    val toolExecutionUpdates: List<ToolExecutionUpdate>,
    val showCompletedTiming: Boolean,
    val completedStatus: String,
    val completedGenerationSeconds: Long?,
    val isStreaming: Boolean,
    val isSending: Boolean,
    val fontSize: Int,
    val hasStreamingText: Boolean,
    val showWaitingStatus: Boolean,
    val generationActive: Boolean,
    val waitingStatus: String,
    val elapsedGenerationSeconds: Long,
    val waitingStages: List<GenerationStage>,
    val currentStreamingContent: String
)

private data class ChatMessageActions(
    val copyToClipboard: (String) -> Unit,
    val shareText: (String) -> Unit,
    val saveImage: (String) -> Unit,
    val onEditImage: (ChatMessage) -> Unit,
    val onBranchMessage: (ChatMessage) -> Unit,
    val onRegenerate: (ChatMessage) -> Unit,
    val onNavigateToBranch: (String) -> Unit
)

@Composable
private fun ChatMessageList(
    listState: androidx.compose.foundation.lazy.LazyListState,
    state: ChatMessageListState,
    actions: ChatMessageActions
) {
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        items(count = state.messages.size, key = { i -> state.messages[i].id }) { i ->
            ChatMessageRow(index = i, state = state, actions = actions)
        }
        when (chatTailItem(state)) {
            ChatTailItem.STREAMING -> item(key = "streaming") { StreamingMessageItem(state) }
            ChatTailItem.WAITING -> item(key = "waiting-status") { WaitingStatusItem(state) }
            ChatTailItem.TOOL_TIMELINE -> item(key = "tool-timeline") {
                ToolExecutionTimeline(state.toolExecutionUpdates)
            }
            ChatTailItem.NONE -> Unit
        }
    }
}

private enum class ChatTailItem { STREAMING, WAITING, TOOL_TIMELINE, NONE }

/** Which trailing item the list shows: streaming text first, then waiting status, then a lone tool timeline. */
private fun chatTailItem(state: ChatMessageListState): ChatTailItem = when {
    state.hasStreamingText -> ChatTailItem.STREAMING
    state.showWaitingStatus -> ChatTailItem.WAITING
    state.toolExecutionUpdates.isNotEmpty() &&
        state.messages.lastOrNull()?.role != MessageRole.ASSISTANT -> ChatTailItem.TOOL_TIMELINE
    else -> ChatTailItem.NONE
}

@Composable
private fun ChatMessageRow(index: Int, state: ChatMessageListState, actions: ChatMessageActions) {
    val message = state.messages[index]
    when (message.role) {
        MessageRole.SYSTEM -> AppearIn(message.id) { CompressedNotice() }
        MessageRole.USER -> AppearIn(message.id) {
            UserBubble(message.content, message.attachments, state.fontSize)
        }
        else -> AppearIn(message.id) {
            AssistantMessageColumn(index = index, message = message, state = state, actions = actions)
        }
    }
}

@Composable
private fun AssistantMessageColumn(
    index: Int,
    message: ChatMessage,
    state: ChatMessageListState,
    actions: ChatMessageActions
) {
    val isLast = index == state.messages.lastIndex
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (isLast && state.toolExecutionUpdates.isNotEmpty()) {
            ToolExecutionTimeline(state.toolExecutionUpdates)
        }
        if (state.showCompletedTiming && isLast) {
            GenerationStatus(
                label = state.completedStatus,
                elapsedSeconds = state.completedGenerationSeconds ?: 0L,
                active = false
            )
        }
        val branchIds = branchNavigationIds(message.id, message.branchChildren)
        AssistantBlock(
            text = message.content,
            fontSize = state.fontSize,
            imagePath = message.imagePath,
            isError = message.status == MessageStatus.ERROR,
            retryable = state.retryableAssistantMessages[index] && !state.isStreaming && !state.isSending,
            onCopy = { actions.copyToClipboard(message.content) },
            onShare = { actions.shareText(message.content) },
            onEdit = { actions.onEditImage(message) },
            onSave = { message.imagePath?.let(actions.saveImage) },
            onBranch = { actions.onBranchMessage(message) },
            onRetry = { actions.onRegenerate(message) }
        )
        if (branchIds.size > 1) {
            BranchNavigator(
                messageId = message.id,
                branchMessageIds = branchIds,
                onNavigate = actions.onNavigateToBranch
            )
        }
    }
}

@Composable
private fun StreamingMessageItem(state: ChatMessageListState) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (state.generationActive) {
            GenerationWorkCard(
                status = GenerationWorkStatus(
                    label = state.waitingStatus,
                    elapsedSeconds = state.elapsedGenerationSeconds,
                    stages = state.waitingStages
                ),
                updates = state.toolExecutionUpdates
            )
        } else {
            ToolExecutionTimeline(state.toolExecutionUpdates)
        }
        AssistantBlock(
            text = state.currentStreamingContent,
            streaming = state.isStreaming,
            fontSize = state.fontSize
        )
    }
}

@Composable
private fun WaitingStatusItem(state: ChatMessageListState) {
    GenerationWorkCard(
        status = GenerationWorkStatus(
            label = state.waitingStatus,
            elapsedSeconds = state.elapsedGenerationSeconds,
            stages = state.waitingStages
        ),
        updates = state.toolExecutionUpdates
    )
}

/** Plain-text transcript of a chat, for sharing outside the app. */
private fun chatTranscript(messages: List<ChatMessage>): String =
    messages.filter { it.role != MessageRole.SYSTEM && it.content.isNotBlank() }
        .joinToString("\n\n") { message ->
            (if (message.role == MessageRole.USER) tx("You") else tx("Assistant")) + ":\n" + message.content
        }
