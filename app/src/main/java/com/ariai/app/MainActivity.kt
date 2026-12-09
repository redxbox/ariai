package com.ariai.app

import androidx.compose.runtime.remember
import com.ariai.app.ui.screens.StatsScreen
import com.ariai.app.ui.theme.*

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.clickable
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.ariai.app.ui.components.CrashReportNotice
import com.ariai.app.ui.drawer.AppDrawerContent
import com.ariai.app.ui.screens.*
import com.ariai.app.ui.theme.AriAiTheme
import com.ariai.app.data.models.McpServerItem
import com.ariai.app.data.models.OAuth2Config
import com.ariai.app.data.models.Provider
import com.ariai.app.data.models.ProviderType
import com.ariai.app.data.remote.OAuthAuthorizationLauncher
import com.ariai.app.data.models.SearchMode
import com.ariai.app.util.UiLang
import com.ariai.app.util.StoreActions
import com.ariai.app.util.tx
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val PRIVACY_POLICY_URL = "https://github.com/redxbox/ariai/blob/main/PRIVACY_POLICY.md"

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val app = application as AriAiApp
            val viewModelFactory = AppViewModelFactory(
                app.repository,
                app.preferencesManager,
                app.workspaceRepository,
                app.oauthSessionManager
            )
            val viewModel: AppViewModel = viewModel(factory = viewModelFactory)

            val language by viewModel.language.collectAsStateWithLifecycle()
            val theme by viewModel.theme.collectAsStateWithLifecycle()
            val dynamicColor by viewModel.dynamicColor.collectAsStateWithLifecycle()
            val isDarkTheme = when (theme) {
                "light" -> false
                "dark" -> true
                else -> isSystemInDarkTheme()
            }

            SideEffect { UiLang.code = language }
            val direction = if (language == "fa") LayoutDirection.Rtl else LayoutDirection.Ltr
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                AriAiTheme(darkTheme = isDarkTheme, dynamicColor = dynamicColor) {
                    AppRoot(viewModel = viewModel)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppRoot(viewModel: AppViewModel) {
    DisposableEffect(viewModel) {
        val processLifecycle = ProcessLifecycleOwner.get().lifecycle
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) viewModel.onAppBackgrounded()
        }
        processLifecycle.addObserver(observer)
        onDispose { processLifecycle.removeObserver(observer) }
    }
    val navController = rememberNavController()
    val probeClient = (LocalContext.current.applicationContext as AriAiApp).aiClient
    // Opening the app lands directly on a chat, not on a list.
    val startRoute = remember { "chat/${viewModel.createNewChat()}" }
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val backStack by navController.currentBackStackEntryAsState()
    val currentRoute = backStack?.destination?.route ?: startRoute
    val isProtectedSettingsRoute = isSensitiveSettingsRoute(currentRoute)
    val snackbarHostState = remember { SnackbarHostState() }
    var showAbout by remember { mutableStateOf(false) }
    var crashReport by remember { mutableStateOf<String?>(null) }
    var crashReportDismissed by remember { mutableStateOf(false) }

    LaunchedEffect(context) {
        crashReport = withContext(Dispatchers.IO) {
            AppCrashHandler.readReport(context.applicationContext.filesDir)
        }
    }

    fun copyCrashReport() {
        val report = crashReport ?: return
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        if (clipboard == null) {
            scope.launch { snackbarHostState.showSnackbar(tx("Could not access the clipboard.")) }
            return
        }
        clipboard.setPrimaryClip(ClipData.newPlainText(tx("Crash report"), report))
        scope.launch { snackbarHostState.showSnackbar(tx("Crash report copied to clipboard.")) }
    }

    fun deleteCrashReport() {
        val filesDirectory = context.applicationContext.filesDir
        scope.launch {
            val removed = withContext(Dispatchers.IO) { AppCrashHandler.clearReport(filesDirectory) }
            if (removed) {
                crashReport = null
                crashReportDismissed = false
                snackbarHostState.showSnackbar(tx("Crash report deleted."))
            } else {
                snackbarHostState.showSnackbar(tx("Could not delete the crash report."))
            }
        }
    }

    val oauthActions = remember(viewModel, context, scope, snackbarHostState) {
        OAuthActions(viewModel, context, scope, snackbarHostState)
    }

    val providers by viewModel.providers.collectAsStateWithLifecycle()
    val chats by viewModel.chats.collectAsStateWithLifecycle()
    val modelOverrides by viewModel.modelOverrides.collectAsStateWithLifecycle()
    val chatModes by viewModel.chatModes.collectAsStateWithLifecycle()
    val messages by viewModel.messages.collectAsStateWithLifecycle()
    val isStreaming by viewModel.isStreaming.collectAsStateWithLifecycle()
    val messageStats by viewModel.messageStats.collectAsStateWithLifecycle()
    // Most recent assistant models first; NewChatScreen shows them as a picker group.
    val recentModelKeys = remember(messageStats) {
        messageStats.asSequence()
            .filter { it.role == "assistant" && !it.modelId.isNullOrBlank() }
            .sortedByDescending { it.timestamp }
            .map { com.ariai.app.data.models.favoriteKey(it.providerId.orEmpty(), it.modelId!!) }
            .distinct()
            .take(6)
            .toList()
    }
    val isSending by viewModel.isSending.collectAsStateWithLifecycle()
    val streamingContent by viewModel.streamingContent.collectAsStateWithLifecycle()
    val toolExecutionUpdates by viewModel.toolExecutionUpdates.collectAsStateWithLifecycle()
    val generationState by viewModel.generationState.collectAsStateWithLifecycle()
    val generatedMediaBytes by viewModel.generatedMediaBytes.collectAsStateWithLifecycle()
    val language by viewModel.language.collectAsStateWithLifecycle()
    val theme by viewModel.theme.collectAsStateWithLifecycle()
    val dynamicColor by viewModel.dynamicColor.collectAsStateWithLifecycle()
    val agents by viewModel.agents.collectAsStateWithLifecycle()
    val workspaceFiles by viewModel.workspaceFiles.collectAsStateWithLifecycle()
    val mcpServers by viewModel.mcpServers.collectAsStateWithLifecycle()
    val mcpServerRuntime by viewModel.mcpServerRuntime.collectAsStateWithLifecycle()
    val currentChatId by viewModel.currentChatId.collectAsStateWithLifecycle()
    val defaultProviderId by viewModel.defaultProviderId.collectAsStateWithLifecycle()
    val defaultModelId by viewModel.defaultModelId.collectAsStateWithLifecycle()
    val reasoningLevel by viewModel.reasoningLevel.collectAsStateWithLifecycle()
    val streamResponse by viewModel.streamResponse.collectAsStateWithLifecycle()
    val crashReports by viewModel.crashReports.collectAsStateWithLifecycle()
    val biometricLockEnabled by viewModel.biometricLockEnabled.collectAsStateWithLifecycle()
    var protectedSettingsAuthenticated by remember { mutableStateOf(false) }
    var biometricAuthAttempt by remember { mutableIntStateOf(0) }
    var biometricAuthError by remember { mutableStateOf<String?>(null) }
    val searchModeState by viewModel.searchMode.collectAsStateWithLifecycle()
    val searchProviderState by viewModel.searchProvider.collectAsStateWithLifecycle()
    val searchKeys by viewModel.searchKeys.collectAsStateWithLifecycle()
    val favoriteModels by viewModel.favoriteModels.collectAsStateWithLifecycle()
    val fontSize by viewModel.fontSize.collectAsStateWithLifecycle()

    LaunchedEffect(biometricLockEnabled, isProtectedSettingsRoute, biometricAuthAttempt) {
        when {
            !biometricLockEnabled -> {
                protectedSettingsAuthenticated = false
                biometricAuthError = null
            }
            !isProtectedSettingsRoute -> {
                protectedSettingsAuthenticated = false
                biometricAuthError = null
            }
            !protectedSettingsAuthenticated -> {
                val activity = context as? FragmentActivity
                if (activity == null) {
                    biometricAuthError = tx("Biometric authentication is unavailable.")
                } else if (androidx.biometric.BiometricManager.from(activity)
                        .canAuthenticate(biometricAuthenticatorTypes()) != androidx.biometric.BiometricManager.BIOMETRIC_SUCCESS) {
                    biometricAuthError = tx("Biometric authentication is unavailable.")
                } else {
                    biometricAuthError = null
                    val authenticated = authenticateSensitiveSettings(activity)
                    if (authenticated) {
                        protectedSettingsAuthenticated = true
                        biometricAuthError = null
                    } else {
                        biometricAuthError = tx("Authentication was cancelled or failed.")
                    }
                }
            }
        }
    }

    DisposableEffect(biometricLockEnabled, isProtectedSettingsRoute) {
        val lifecycle = ProcessLifecycleOwner.get().lifecycle
        var backgrounded = false
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                backgrounded = true
                if (biometricLockEnabled && isProtectedSettingsRoute) protectedSettingsAuthenticated = false
            } else if (event == Lifecycle.Event.ON_START && backgrounded) {
                backgrounded = false
                if (biometricLockEnabled && isProtectedSettingsRoute) biometricAuthAttempt++
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    val needsBiometricGate = biometricLockEnabled && isProtectedSettingsRoute && !protectedSettingsAuthenticated
    val modelUsageCounts = remember(chats, modelOverrides) {
        chats.mapNotNull { savedChat ->
            val override = modelOverrides[savedChat.id]
            val providerId = override?.first ?: savedChat.providerId
            val modelId = override?.second ?: savedChat.modelId
            if (providerId != null && modelId != null) providerId to modelId else null
        }.groupingBy { it }.eachCount()
    }
    val defaultModelName = providers.firstOrNull { it.id == defaultProviderId }?.let { p ->
        p.models.firstOrNull { it.id == defaultModelId }?.let { "${it.displayName} · ${p.name}" }
    } ?: tx("Not chosen")
    val activeChatForDrawer = chats.firstOrNull { it.id == currentChatId }
    val drawerProviderId = activeChatForDrawer?.let { modelOverrides[it.id]?.first ?: it.providerId } ?: defaultProviderId
    val drawerModelId = activeChatForDrawer?.let { modelOverrides[it.id]?.second ?: it.modelId } ?: defaultModelId
    val drawerProvider = providers.firstOrNull { it.id == drawerProviderId && it.enabled }
    val drawerModelName = drawerProvider?.models?.firstOrNull { it.id == drawerModelId }?.displayName
    val searchModelReady = defaultProviderId != null && defaultModelId != null && providers.any { provider ->
        provider.id == defaultProviderId && provider.enabled && provider.models.any { it.id == defaultModelId }
    }

    fun startMediaChat(image: Boolean) {
        scope.launch { drawerState.close() }
        val available = providers.any { p ->
            p.enabled && p.models.any { if (image) it.supportsImageGen else it.supportsVideoGen }
        }
        if (!available) {
            scope.launch {
                snackbarHostState.showSnackbar(
                    tx(if (image) "No image model found. Add an image model, or fetch the models in provider settings." else "No video model. Fetch models in provider settings.")
                )
            }
            return
        }
        val id = viewModel.createNewChat()
        viewModel.setChatMode(id, if (image) com.ariai.app.ui.screens.ChatMode.IMAGE else com.ariai.app.ui.screens.ChatMode.VIDEO)
        navController.navigate("chat/$id") { launchSingleTop = true }
    }

    fun go(route: String) {
        // Drawer shortcuts that start a new chat in a media mode.
        if (route == "new_image" || route == "new_video") {
            startMediaChat(image = route == "new_image")
            return
        }
        scope.launch { drawerState.close() }
        navController.navigate(route) {
            // Keep the back stack shallow when switching drawer destinations:
            // collapse any previous destination above the graph start and
            // restore the target's saved state instead of stacking screens.
            popUpTo(navController.graph.startDestinationId) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    fun openChat(chatId: String) {
        if (chatId.isBlank()) {
            com.ariai.app.util.AppLog.warn(
                IllegalArgumentException("Refusing to navigate to a chat with a blank ID"),
                "open chat"
            )
            scope.launch {
                drawerState.close()
                snackbarHostState.showSnackbar(tx("This saved chat cannot be opened because its ID is missing."))
            }
            return
        }
        scope.launch { drawerState.close() }
        viewModel.loadChat(chatId)
        navController.navigate("chat/$chatId") { launchSingleTop = true }
    }

    fun newChat() {
        scope.launch { drawerState.close() }
        val id = viewModel.createNewChat()
        navController.navigate("chat/$id") { launchSingleTop = true }
    }

    fun deleteChatFromUi(chatId: String) {
        val deletingActiveChat = currentChatId == chatId
        viewModel.deleteChat(chatId)
        if (deletingActiveChat) {
            scope.launch { drawerState.close() }
            navController.navigate("chats") {
                popUpTo(navController.graph.startDestinationId) { inclusive = true }
                launchSingleTop = true
            }
        }
    }

    fun newImageChat() {
        scope.launch { drawerState.close() }
        val (providerId, modelId) = viewModel.firstImageModel() ?: (null to null)
        val id = viewModel.createNewChat(providerId, modelId)
        viewModel.setChatMode(id, ChatMode.IMAGE)
        navController.navigate("chat/$id") { launchSingleTop = true }
    }

    fun activateNativeSearch(provider: Provider) {
        if (provider.type != ProviderType.GEMINI && provider.type != ProviderType.ANTHROPIC) return
        if (!provider.enabled || provider.apiKey.isBlank() || provider.apiKeyNeedsReentry || provider.providerConfigNeedsReentry) return
        val textModel = provider.models.firstOrNull { it.outputsText && it.id.isNotBlank() } ?: return
        currentChatId?.let { viewModel.updateChatProvider(it, provider.id, textModel.id) }
            ?: viewModel.setDefaultSelection(provider.id, textModel.id)
        viewModel.setSearchMode(SearchMode.MODEL)
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = true,
        scrimColor = Color.Black.copy(alpha = 0.34f),
        drawerContent = {
            ModalDrawerSheet(
                drawerShape = RoundedCornerShape(topEnd = 30.dp, bottomEnd = 30.dp),
                drawerContainerColor = AriCard,
                drawerContentColor = AriInk,
                drawerTonalElevation = 0.dp,
                modifier = Modifier.fillMaxWidth(0.88f).widthIn(max = 360.dp)
            ) {
                AppDrawerContent(
                    chats = chats,
                    contentMatchIds = viewModel.drawerContentMatches.collectAsState().value,
                    onSearchTextChange = { viewModel.setDrawerSearchText(it) },
                    currentChatId = currentChatId,
                    currentRoute = currentRoute,
                    activeProvider = drawerProvider,
                    activeModelName = drawerModelName,
                    onNewChat = { newChat() },
                    onChatClick = { openChat(it.id) },
                    onPinChat = { viewModel.pinChat(it) },
                    onDeleteChat = { deleteChatFromUi(it.id) },
                    onSetChatFolder = { chat, folder -> viewModel.setChatFolder(chat.id, folder) },
                    onNavigate = { go(it) },
                    onAbout = {
                        scope.launch {
                            drawerState.close()
                            showAbout = true
                        }
                    }
                )
            }
        }
    ) {
        // Screens handle their own status/navigation-bar insets, so the outer
        // Scaffold adds none. This removes the double top and bottom margin.
        Scaffold(
            containerColor = AriPaper,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            snackbarHost = { SnackbarHost(snackbarHostState) }
        ) { padding ->
            Column(modifier = Modifier.fillMaxSize().padding(padding)) {
                crashReport?.takeIf { !crashReportDismissed }?.let {
                    CrashReportNotice(
                        onCopyReport = ::copyCrashReport,
                        onDeleteReport = ::deleteCrashReport,
                        onDismiss = { crashReportDismissed = true }
                    )
                }
                NavHost(
                    navController = navController,
                    startDestination = startRoute,
                    modifier = Modifier.weight(1f),
                enterTransition = {
                    fadeIn(tween(220)) + slideInHorizontally(tween(280, easing = FastOutSlowInEasing)) { it / 6 }
                },
                exitTransition = { fadeOut(tween(160)) + slideOutHorizontally(tween(280, easing = FastOutSlowInEasing)) { -it / 6 } },
                popEnterTransition = { fadeIn(tween(220)) + slideInHorizontally(tween(280, easing = FastOutSlowInEasing)) { -it / 6 } },
                popExitTransition = {
                    fadeOut(tween(160)) + slideOutHorizontally(tween(280, easing = FastOutSlowInEasing)) { it / 6 }
                }
            ) {
                composable("chats") {
                    ChatListScreen(
                        chats = chats,
                        onChatClick = { openChat(it.id) },
                        onNewChat = { newChat() },
                        onDeleteChat = { deleteChatFromUi(it.id) },
                        onPinChat = { viewModel.pinChat(it) }
                    )
                }

                composable("agents") {
                    AgentStudioScreen(
                        agents = agents,
                        providers = providers,
                        onBack = { navController.popBackStack() },
                        onSaveAgent = { viewModel.saveAgent(it) },
                        onDeleteAgent = { viewModel.deleteAgent(it) },
                        onStartAgent = { agent ->
                            scope.launch { drawerState.close() }
                            val id = viewModel.createNewChat(agentId = agent.id)
                            navController.navigate("chat/$id") { launchSingleTop = true }
                        }
                    )
                }

                composable("workspace") {
                    WorkspaceScreen(
                        files = workspaceFiles,
                        onBack = { navController.popBackStack() },
                        onCreateFile = { name, content, onResult -> viewModel.createWorkspaceFile(name, content, onResult) },
                        onSaveFile = { name, content, onResult -> viewModel.saveWorkspaceFile(name, content, onResult) },
                        onDeleteFile = { name, onResult -> viewModel.deleteWorkspaceFile(name, onResult) },
                        onGenerateFile = { name, prompt, existingContent, onResult ->
                            viewModel.generateWorkspaceFile(name, prompt, existingContent, onResult)
                        }
                    )
                }

                composable(
                    "chat/{chatId}",
                    arguments = listOf(navArgument("chatId") { type = NavType.StringType })
                ) { entry ->
                    val chatId = entry.arguments?.getString("chatId") ?: ""
                    val currentChat = chats.firstOrNull { it.id == chatId } ?: viewModel.getChatSnapshot(chatId)
                    val activeAgent = currentChat?.agentId?.let { id -> agents.firstOrNull { it.id == id } }
                    LaunchedEffect(chatId) { viewModel.loadChat(chatId) }
                    NewChatScreen(
                        chat = currentChat,
                        activeAgent = activeAgent,
                        screenChatId = chatId,
                        recentModelKeys = recentModelKeys,
                        messages = messages,
                        isStreaming = isStreaming,
                        isSending = isSending,
                        currentStreamingContent = streamingContent,
                        toolExecutionUpdates = toolExecutionUpdates,
                        generationState = generationState,
                        selectedModel = modelOverrides[chatId]?.second ?: currentChat?.modelId,
                        selectedProviderId = modelOverrides[chatId]?.first ?: currentChat?.providerId,
                        providers = providers,
                        reasoning = reasoningLevel,
                        searchMode = searchModeState,
                        searchProvider = searchProviderState,
                        searchKeys = searchKeys,
                        biometricLockEnabled = biometricLockEnabled,
                        favorites = favoriteModels,
                        modelUsageCounts = modelUsageCounts,
                        onSendMessage = { text, files, level, mode, onSaved ->
                            viewModel.sendMessage(text, files, level, mode, onSaved)
                        },
                        onStopGeneration = { viewModel.stopGeneration() },
                        onChatScreenDisposed = { viewModel.onChatScreenDisposed(it) },
                        onBack = { newChat() },
                        onRenameChat = { viewModel.renameChat(chatId, it) },
                        onBranchMessage = {
                            val branchId = viewModel.branchMessage(it)
                            navController.navigate("chat/$branchId") { launchSingleTop = true }
                        },
                        onNavigateToBranch = { messageId ->
                            viewModel.resolveBranchChat(messageId) { branchChatId ->
                                if (branchChatId != null) openChat(branchChatId)
                                else scope.launch { snackbarHostState.showSnackbar(tx("This conversation branch is no longer available.")) }
                            }
                        },
                        onRegenerate = { message ->
                            val retryChatId = viewModel.regenerateMessage(message, reasoningLevel, searchModeState)
                            if (retryChatId != null && retryChatId != chatId) {
                                navController.navigate("chat/$retryChatId") { launchSingleTop = true }
                            }
                        },
                        onCopyMessage = { },
                        onOpenDrawer = { scope.launch { drawerState.open() } },
                        onOpenAgents = { navController.navigate("agents") { launchSingleTop = true } },
                        onSelectModel = { pid, mid -> viewModel.updateChatProvider(chatId, pid, mid) },
                        onEditImage = { message, instruction, mask -> viewModel.editGeneratedImage(message, instruction, mask) },
                        onToggleFavorite = { pid, mid -> viewModel.toggleFavoriteModel(pid, mid) },
                        onReasoningChange = { viewModel.setReasoningLevel(it) },
                        onSearchModeChange = { viewModel.setSearchMode(it) },
                        onSearchProviderChange = { viewModel.setSearchProvider(it) },
                        onSaveSearchKey = { provider, key -> viewModel.setSearchKey(provider, key) },
                        onCompressHistory = { done -> viewModel.compressHistory(done) },
                        onNewImageChat = { newImageChat() },
                        chatMode = chatModes[chatId] ?: ChatMode.TEXT,
                        onChatModeChange = { viewModel.setChatMode(chatId, it) },
                        onOpenExtensions = { navController.navigate("mcp") },
                        fontSize = fontSize,
                        onAddProvider = { navController.navigate("add_provider") },
                        onManageProviders = { navController.navigate("providers") },
                        onSaveNativeSearchProvider = { provider, onSaved ->
                            viewModel.saveProviderAndReturn(provider, onSaved)
                        },
                        onCheckProvider = { provider ->
                            com.ariai.app.data.remote.checkConnection(
                                provider = provider,
                                fetch = { viewModel.fetchModels(it) },
                                probe = { p, modelId ->
                                    com.ariai.app.data.remote.probeProviderCapabilities(probeClient, p, modelId)
                                }
                            )
                        },
                        onUpdateChatOptions = { temperature, topP, systemPrompt ->
                            viewModel.updateChatOptions(chatId, temperature, topP, systemPrompt)
                        }
                    )
                }

                composable("providers") {
                    NewProvidersScreen(
                        providers = providers,
                        onAddProvider = { navController.navigate("add_provider") },
                        onAddPreset = { navController.navigate("add_provider?preset=${it.name}&presetLabelKey=") },
                        onAddProviderPreset = { type, labelKey ->
                            navController.navigate("add_provider?preset=${type.name}&presetLabelKey=$labelKey")
                        },
                        fetchModels = { viewModel.fetchModels(it) },
                        onSaveProvider = { provider, onSaved ->
                            viewModel.saveProviderAndReturn(provider) { savedProvider ->
                                if (savedProvider != null) activateNativeSearch(savedProvider)
                                else scope.launch { snackbarHostState.showSnackbar(tx("Could not save provider. Please try again.")) }
                                onSaved(savedProvider)
                            }
                        },
                        onAuthorizeOAuth = { provider -> oauthActions.authorizeProvider(provider) },
                        onImportProvider = { provider ->
                            viewModel.saveProviderAndReturn(provider) { savedProvider ->
                                if (savedProvider == null) {
                                    scope.launch { snackbarHostState.showSnackbar(tx("Could not save provider. Please try again.")) }
                                } else {
                                    activateNativeSearch(savedProvider)
                                }
                            }
                        },
                        onEditProvider = { navController.navigate("edit_provider/${it.id}") },
                        onBack = { navController.popBackStack() },
                        onToggleProvider = { provider ->
                            viewModel.saveProvider(provider.copy(enabled = !provider.enabled)) { saved ->
                                if (!saved) scope.launch { snackbarHostState.showSnackbar(tx("Could not save provider. Please try again.")) }
                            }
                        }
                    )
                }

                composable(
                    "add_provider?preset={preset}&presetLabelKey={presetLabelKey}",
                    arguments = listOf(
                        navArgument("preset") { type = NavType.StringType; defaultValue = "" },
                        navArgument("presetLabelKey") { type = NavType.StringType; defaultValue = "" }
                    )
                ) { entry ->
                    AddProviderScreen(
                        presetType = entry.arguments?.getString("preset")
                            ?.let { runCatching { com.ariai.app.data.models.ProviderType.valueOf(it) }.getOrNull() },
                        presetLabelKey = entry.arguments?.getString("presetLabelKey")?.ifBlank { null },
                        existingProviderNames = providers.map { it.name }.toSet(),
                        fetchModels = { viewModel.fetchModels(it) },
                        onSave = { provider ->
                            viewModel.saveProviderAndReturn(provider) { savedProvider ->
                                if (savedProvider != null) {
                                    activateNativeSearch(savedProvider)
                                    navController.popBackStack()
                                } else {
                                    scope.launch { snackbarHostState.showSnackbar(tx("Could not save provider. Please try again.")) }
                                }
                            }
                        },
                        onAuthorizeOAuth = { provider -> oauthActions.authorizeProvider(provider) },
                        onBack = { navController.popBackStack() }
                    )
                }

                composable(
                    "edit_provider/{providerId}",
                    arguments = listOf(navArgument("providerId") { type = NavType.StringType })
                ) { entry ->
                    val providerId = entry.arguments?.getString("providerId") ?: ""
                    AddProviderScreen(
                        initialProvider = providers.find { it.id == providerId },
                        existingProviderNames = providers.map { it.name }.toSet(),
                        fetchModels = { viewModel.fetchModels(it) },
                        onSave = { provider ->
                            viewModel.saveProviderAndReturn(provider) { savedProvider ->
                                if (savedProvider != null) {
                                    activateNativeSearch(savedProvider)
                                    navController.popBackStack()
                                } else {
                                    scope.launch { snackbarHostState.showSnackbar(tx("Could not save provider. Please try again.")) }
                                }
                            }
                        },
                        onAuthorizeOAuth = { provider -> oauthActions.authorizeProvider(provider) },
                        onBack = { navController.popBackStack() },
                        onDelete = { id -> viewModel.deleteProvider(id); navController.popBackStack() }
                    )
                }

                composable("settings") {
                    SimpleSettingsScreen(
                        onBack = { navController.popBackStack() },
                        onProvidersClick = { navController.navigate("providers") },
                        onSearchServiceClick = { navController.navigate("search_service") },
                        onStorageClick = { navController.navigate("storage") },
                        onStatisticsClick = { navController.navigate("stats") },
                        onMcpClick = { navController.navigate("mcp") },
                        onClearAll = { navController.navigate("storage") },
                        onDefaultModelClick = { navController.navigate("default_model") },
                        onPreferencesClick = { navController.navigate("preferences") },
                        defaultModelName = defaultModelName,
                        onAboutClick = { showAbout = true },
                        onPrivacyPolicyClick = {
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(PRIVACY_POLICY_URL)))
                            }.onFailure {
                                scope.launch { snackbarHostState.showSnackbar(tx("Could not open the privacy policy.")) }
                            }
                        }
                    )
                }

                composable("preferences") {
                    PreferencesScreen(
                        theme = theme,
                        onThemeChange = { viewModel.setTheme(it) },
                        dynamicColor = dynamicColor,
                        onDynamicColorChange = { viewModel.setDynamicColor(it) },
                        reasoning = reasoningLevel,
                        onReasoningChange = { viewModel.setReasoningLevel(it) },
                        fontSize = fontSize,
                        onFontSizeChange = { viewModel.setFontSize(it) },
                        streamResponse = streamResponse,
                        onStreamResponseChange = { viewModel.setStreamResponse(it) },
                        crashReports = crashReports,
                        onCrashReportsChange = { viewModel.setCrashReports(it) },
                        onSendTestReport = {
                            viewModel.sendTestCrashReport { sent ->
                                scope.launch {
                                    snackbarHostState.showSnackbar(
                                        tx(
                                            if (sent) "Test report sent. Check Sentry in a minute."
                                            else "Reporting is not set up in this build."
                                        )
                                    )
                                }
                            }
                        },
                        biometricLockEnabled = biometricLockEnabled,
                        onBiometricLockChange = { viewModel.setBiometricLockEnabled(it) },
                        currentLanguage = language,
                        onLanguageChange = { viewModel.setLanguage(it) },
                        onBack = { navController.popBackStack() }
                    )
                }

                composable("default_model") {
                    DefaultModelScreen(
                        providers = providers,
                        defaultProviderId = defaultProviderId,
                        defaultModelId = defaultModelId,
                        onSelect = { pid, mid -> viewModel.setDefaultSelection(pid, mid) },
                        onAddProvider = { navController.navigate("add_provider") },
                        onBack = { navController.popBackStack() }
                    )
                }

                composable("search_service") {
                    SearchServiceScreen(
                        providers = providers,
                        searchMode = searchModeState,
                        selectedProviderId = drawerProviderId,
                        selectedModelId = drawerModelId,
                        onModeChange = { viewModel.setSearchMode(it) },
                        onSelectModel = { providerId, modelId ->
                            currentChatId?.let { viewModel.updateChatProvider(it, providerId, modelId) }
                                ?: viewModel.setDefaultSelection(providerId, modelId)
                        },
                        onSaveProvider = { provider, onSaved ->
                            viewModel.saveProviderAndReturn(provider, onSaved)
                        },
                        onBack = { navController.popBackStack() }
                    )
                }

                composable("storage") {
                    val generatedItems by viewModel.generatedMediaItems.collectAsStateWithLifecycle()
                    LaunchedEffect(Unit) { viewModel.refreshGeneratedMediaItems() }
                    StorageScreen(
                        generatedItems = generatedItems,
                        onDeleteGenerated = { paths ->
                            viewModel.deleteGeneratedMedia(paths) {
                                scope.launch { snackbarHostState.showSnackbar(tx("Generated files deleted")) }
                            }
                        },
                        chats = chats,
                        onClearAll = {
                            val ids = chats.map { it.id }
                            val deletingActiveChat = currentChatId != null && currentChatId in ids
                            viewModel.deleteChats(ids) {
                                if (deletingActiveChat) {
                                    navController.navigate("chats") {
                                        popUpTo(navController.graph.startDestinationId) { inclusive = true }
                                        launchSingleTop = true
                                    }
                                }
                                scope.launch { snackbarHostState.showSnackbar(tx("All chats deleted")) }
                            }
                        },
                        onBack = { navController.popBackStack() },
                        generatedBytes = generatedMediaBytes,
                        onClearGenerated = {
                            viewModel.clearGeneratedMedia {
                                scope.launch { snackbarHostState.showSnackbar(tx("Generated files deleted")) }
                            }
                        }
                    )
                }

                composable("stats") {
                    StatsScreen(
                        chatCount = chats.size,
                        stats = messageStats,
                        onBack = { navController.popBackStack() }
                    )
                }

                composable("mcp") {
                    SimpleMcpScreen(
                        servers = mcpServers,
                        onToggle = viewModel::toggleMcpServer,
                        onAdd = { viewModel.addMcpServer(it) },
                        onAuthorizeOAuth = { server -> oauthActions.authorizeMcpServer(server) },
                        onRemove = viewModel::removeMcpServer,
                        onBack = { navController.popBackStack() },
                        runtimeStates = mcpServerRuntime,
                        onTestConnection = viewModel::testMcpServer,
                        onToggleTool = viewModel::toggleMcpTool,
                        onListResources = viewModel::listMcpResources,
                        onListPrompts = viewModel::listMcpPrompts
                    )
                }

                composable("search") {
                    SimpleSearchScreen(
                        onBack = { navController.popBackStack() },
                        canSearch = searchModelReady,
                        onConfigureModel = { navController.navigate("default_model") },
                        onConfigureSearch = { navController.navigate("search_service") },
                        onSearch = { query ->
                            val id = viewModel.createNewChat()
                            navController.navigate("chat/$id")
                            viewModel.sendMessage(query, searchMode = SearchMode.LOCAL)
                        }
                    )
                }
            }
            }
        }
    }

    if (showAbout) {
        val aboutShape = paperPopupShape(26.dp)
        val aboutContext = LocalContext.current
        AlertDialog(
            onDismissRequest = { showAbout = false },
            modifier = paperPopupModifier(aboutShape),
            shape = aboutShape,
            containerColor = AriCard,
            title = { Text(tx("About AriAi"), color = AriInk, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold) },
            text = {
                val uriHandler = LocalUriHandler.current
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("${tx("Version")} ${BuildConfig.VERSION_NAME}", color = AriMuted)
                    Text(tx("Developer"), fontSize = 12.sp, color = AriMuted)
                    Text("وحید مهرابادی", fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, color = AriInk)
                    Text(tx("Software engineer"), color = AriInk)
                    Text(tx("Support"), fontSize = 12.sp, color = AriMuted, modifier = Modifier.padding(top = 4.dp))
                    Text(
                        "support@ariai.codes",
                        color = AriInk,
                        textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline,
                        modifier = Modifier.clickable { uriHandler.openUri("mailto:support@ariai.codes?subject=AriAi") }
                    )
                    Text(
                        "www.ariai.codes",
                        color = AriInk,
                        textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline,
                        modifier = Modifier.clickable { uriHandler.openUri("https://www.ariai.codes") }
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showAbout = false }) { Text(tx("Close")) }
            },
            dismissButton = {
                TextButton(onClick = { StoreActions.checkUpdate(aboutContext) }) { Text(tx("Check for updates")) }
            }
        )
    }
    if (needsBiometricGate) {
        BiometricLockOverlay(
            error = biometricAuthError,
            onRetry = {
                biometricAuthError = null
                biometricAuthAttempt++
            },
            onCancel = {
                navController.popBackStack()
                if (isProtectedSettingsDestination(navController.currentBackStackEntry?.destination?.route)) {
                    navController.popBackStack()
                }
            }
        )
    }
}

/** Starts OAuth sign-in for providers and MCP servers; owns the snackbar and scope it reports through. */
private class OAuthActions(
    private val viewModel: AppViewModel,
    private val context: Context,
    private val scope: kotlinx.coroutines.CoroutineScope,
    private val snackbarHostState: SnackbarHostState
) {
    fun authorizeProvider(provider: Provider) = authorizeWith(
        config = provider.oauthConfig,
        save = { onSaved -> viewModel.persistProvider(provider, onSaved) },
        target = { config -> OAuthTarget("PROVIDER", provider.id, provider.baseUrl, config) },
        saveFailed = tx("Could not save provider. Please try again.")
    )

    fun authorizeMcpServer(server: McpServerItem) = authorizeWith(
        config = server.oauthConfig,
        save = { onSaved -> viewModel.addMcpServer(server, onSaved) },
        target = { config -> OAuthTarget("MCP_SERVER", server.id, server.url, config) },
        saveFailed = tx("Could not save MCP server. Please try again.")
    )

    /** Saves the owner first so the token is bound to a stored record, then opens the sign-in page. */
    private fun authorizeWith(
        config: OAuth2Config?,
        save: ((Boolean) -> Unit) -> Unit,
        target: (OAuth2Config) -> OAuthTarget,
        saveFailed: String
    ) {
        if (config == null) {
            scope.launch { snackbarHostState.showSnackbar(tx("Enter valid OAuth settings and client ID.")) }
            return
        }
        save { saved ->
            if (saved) begin(target(config))
            else scope.launch { snackbarHostState.showSnackbar(saveFailed) }
        }
    }

    private fun begin(target: OAuthTarget) {
        val activity = context.findActivity()
        if (activity == null) {
            scope.launch { snackbarHostState.showSnackbar(tx("OAuth sign-in is unavailable here.")) }
            return
        }
        val app = activity.application as AriAiApp
        scope.launch {
            try {
                OAuthAuthorizationLauncher.begin(
                    activity, app.preferencesManager, target.ownerType, target.ownerId, target.resourceUri, target.config
                )
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                snackbarHostState.showSnackbar(failure.message ?: tx("Could not open the OAuth sign-in page."))
            }
        }
    }
}

private class OAuthTarget(
    val ownerType: String,
    val ownerId: String,
    val resourceUri: String,
    val config: OAuth2Config
)

private fun isProtectedSettingsDestination(route: String?): Boolean =
    route?.let(::isSensitiveSettingsRoute) == true

class AppViewModelFactory(
    private val repository: com.ariai.app.data.repository.ChatRepository,
    private val prefs: com.ariai.app.data.local.PreferencesManager,
    private val workspaceRepository: com.ariai.app.data.repository.WorkspaceRepository,
    private val oauthSessionManager: com.ariai.app.data.remote.OAuthSessionManager
) : androidx.lifecycle.ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(AppViewModel::class.java)) {
            return AppViewModel(repository, prefs, workspaceRepository, oauthSessionManager) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}
