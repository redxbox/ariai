package com.ariai.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ariai.app.data.models.*
import com.ariai.app.data.remote.ConnectionResult
import com.ariai.app.data.remote.checkConnection
import com.ariai.app.ui.theme.*
import com.ariai.app.util.tx
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
internal data class ProviderPreset(val labelKey: String, val type: ProviderType, val baseUrl: String, val color: Color) {
    val label: String get() = tx(labelKey)
}

internal val providerPresets = listOf(
    ProviderPreset("OpenAI", ProviderType.OPENAI, "https://api.openai.com/v1", AriOpenAI),
    ProviderPreset("Gemini", ProviderType.GEMINI, "https://generativelanguage.googleapis.com/v1beta", AriGemini),
    ProviderPreset("Anthropic", ProviderType.ANTHROPIC, "https://api.anthropic.com/v1", AriAnthropic),
    ProviderPreset("Ollama", ProviderType.OLLAMA, "http://localhost:11434/v1", AriOllama),
    ProviderPreset("DeepSeek", ProviderType.OPENAI_COMPATIBLE, "https://api.deepseek.com", Color(0xFF5786FE)),
    ProviderPreset("OpenRouter", ProviderType.OPENAI_COMPATIBLE, "https://openrouter.ai/api/v1", Color(0xFF94A3B8)),
    ProviderPreset("Custom", ProviderType.OPENAI_COMPATIBLE, "", AriCustom)
)

private fun defaultProviderPresetForType(type: ProviderType): ProviderPreset? = when (type) {
    ProviderType.OPENAI_COMPATIBLE, ProviderType.CUSTOM -> providerPresets.firstOrNull { it.labelKey == "Custom" }
    else -> providerPresets.firstOrNull { it.type == type }
}

private fun providerPresetFor(provider: Provider): ProviderPreset? =
    providerPresets.firstOrNull { it.labelKey.equals(provider.name.trim(), ignoreCase = true) }
        ?: defaultProviderPresetForType(provider.type)

/**
 * Add or edit an AI provider. Brand presets fill in the endpoint and type,
 * models are created from the provider defaults when the provider is first saved.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddProviderScreen(
    initialProvider: Provider? = null,
    presetType: ProviderType? = null,
    presetLabelKey: String? = null,
    fetchModels: suspend (Provider) -> List<AIModel>,
    onSave: (Provider) -> Unit,
    onAuthorizeOAuth: (Provider) -> Unit = {},
    onBack: () -> Unit,
    onCheckProvider: suspend (Provider) -> ConnectionResult = { provider -> checkConnection(provider, fetchModels) },
    onDelete: (String) -> Unit = {},
    existingProviderNames: Set<String> = emptySet(),
    embeddedInBottomSheet: Boolean = false,
    modifier: Modifier = Modifier
) {
    val isEdit = initialProvider != null
    val initialPreset = initialProvider?.let(::providerPresetFor)
        ?: presetLabelKey?.let { key -> providerPresets.firstOrNull { it.labelKey == key } }
        ?: presetType?.let(::defaultProviderPresetForType)
    fun defaultNameFor(preset: ProviderPreset?): String {
        if (preset == null) return ""
        return if (preset.labelKey == "Custom") {
            nextUniqueProviderName(preset.label, existingProviderNames)
        } else {
            preset.label
        }
    }
    var name by remember(initialProvider?.id, presetLabelKey, presetType, existingProviderNames) {
        mutableStateOf(initialProvider?.name ?: defaultNameFor(initialPreset))
    }
    var baseUrl by remember(initialProvider?.id, presetLabelKey, presetType) {
        mutableStateOf(initialProvider?.baseUrl ?: initialPreset?.baseUrl ?: "https://api.openai.com/v1")
    }
    var apiKey by remember { mutableStateOf(initialProvider?.apiKey ?: "") }
    var selectedType by remember(initialProvider?.id, presetLabelKey, presetType) {
        mutableStateOf(initialProvider?.type ?: initialPreset?.type ?: presetType ?: ProviderType.OPENAI)
    }
    var authType by remember(initialProvider?.id) {
        mutableStateOf(initialProvider?.authType ?: ProviderAuthType.API_KEY)
    }
    var oauthAuthorizationEndpoint by remember(initialProvider?.id) {
        mutableStateOf(initialProvider?.oauthConfig?.authorizationEndpoint.orEmpty())
    }
    var oauthTokenEndpoint by remember(initialProvider?.id) {
        mutableStateOf(initialProvider?.oauthConfig?.tokenEndpoint.orEmpty())
    }
    var oauthClientId by remember(initialProvider?.id) {
        mutableStateOf(initialProvider?.oauthConfig?.clientId.orEmpty())
    }
    var oauthScopes by remember(initialProvider?.id) {
        mutableStateOf(initialProvider?.oauthConfig?.scopes.orEmpty())
    }
    val oauthConfig = OAuth2Config(
        authorizationEndpoint = oauthAuthorizationEndpoint,
        tokenEndpoint = oauthTokenEndpoint,
        clientId = oauthClientId,
        scopes = oauthScopes
    ).normalized()
    val oauthSettingsUnchanged = initialProvider?.let {
        it.oauthConfig.sameSettingsAs(oauthConfig) && it.baseUrl.trim() == baseUrl.trim()
    } == true
    val oauthState = initialProvider?.oauthStateJson?.takeIf {
        authType == ProviderAuthType.OAUTH2 && oauthSettingsUnchanged
    }
    val oauthStateNeedsReentry = authType == ProviderAuthType.OAUTH2 &&
        initialProvider?.oauthStateNeedsReentry == true && oauthSettingsUnchanged
    var reveal by remember { mutableStateOf(false) }
    var tab by remember { mutableStateOf(0) }
    var advancedOpen by remember { mutableStateOf(false) }
    var enabled by remember { mutableStateOf(initialProvider?.enabled ?: true) }
    var confirmDelete by remember { mutableStateOf(false) }
    val providerId = remember { initialProvider?.id ?: java.util.UUID.randomUUID().toString() }
    var models by remember { mutableStateOf(initialProvider?.models ?: emptyList()) }
    var modelsEdited by remember { mutableStateOf(initialProvider != null) }
    val configNeedsReentry = initialProvider?.providerConfigNeedsReentry == true
    var replaceLockedConfigConfirmed by remember(initialProvider?.id) { mutableStateOf(false) }
    var showAddModel by remember { mutableStateOf(false) }
    var modelFilter by remember { mutableStateOf("") }
    var modelsExpanded by remember { mutableStateOf(false) }
    var editingModel by remember { mutableStateOf<AIModel?>(null) }
    editingModel?.let { model ->
        ModelCapabilitiesDialog(
            model = model,
            onSave = { edited ->
                models = models.map { if (it.id == edited.id) edited else it }
                modelsEdited = true
                editingModel = null
            },
            onDismiss = { editingModel = null }
        )
    }
    var headers by remember { mutableStateOf(initialProvider?.customHeaders?.map { it.key to it.value }.orEmpty()) }
    var customBody by remember { mutableStateOf(initialProvider?.customBody.orEmpty()) }
    val scope = rememberCoroutineScope()
    var fetching by remember { mutableStateOf(false) }
    var fetchError by remember { mutableStateOf<String?>(null) }
    var showConnectionDialog by remember { mutableStateOf(false) }
    var checkingConnection by remember { mutableStateOf(false) }
    var connectionResult by remember { mutableStateOf<ConnectionResult?>(null) }
    // Bound auth settings to the model catalog source so changes require an explicit refresh.
    fun sourceKey() = if (authType == ProviderAuthType.OAUTH2) {
        "${baseUrl.trim()}|$selectedType|${oauthConfig.fingerprint()}"
    } else "${baseUrl.trim()}|${apiKey.trim()}|$selectedType|${authType.name}"
    var fetchedKey by remember {
        mutableStateOf(initialProvider?.let { provider ->
            if (provider.authType == ProviderAuthType.OAUTH2 && provider.oauthConfig != null) {
                "${provider.baseUrl.trim()}|${provider.type}|${provider.oauthConfig.fingerprint()}"
            } else "${provider.baseUrl.trim()}|${provider.apiKey.trim()}|${provider.type}|${provider.authType.name}"
        })
    }
    fun draftProvider(list: List<AIModel>) = Provider(
        id = providerId,
        name = name.trim(),
        type = selectedType,
        baseUrl = baseUrl.trim(),
        apiKey = apiKey.trim(),
        models = (if (authType == ProviderAuthType.OAUTH2 && list.isEmpty()) {
            getDefaultModelsForType(selectedType, providerId)
        } else list).map { it.copy(providerId = providerId) },
        enabled = enabled,
        customHeaders = headers.filter { it.first.isNotBlank() }.toMap(),
        customBody = customBody.trim().ifBlank { null },
        createdAt = initialProvider?.createdAt ?: System.currentTimeMillis(),
        apiKeyNeedsReentry = selectedType != ProviderType.OLLAMA && initialProvider?.apiKeyNeedsReentry == true && apiKey.isBlank(),
        providerConfigNeedsReentry = configNeedsReentry && !replaceLockedConfigConfirmed,
        authType = authType,
        oauthConfig = oauthConfig.takeIf { authType == ProviderAuthType.OAUTH2 },
        oauthStateJson = oauthState,
        oauthStateNeedsReentry = oauthStateNeedsReentry
    )
    fun runConnectionCheck() {
        if (checkingConnection || fetching) return
        val requestProvider = draftProvider(models)
        showConnectionDialog = true
        checkingConnection = true
        connectionResult = null
        scope.launch {
            val result = try {
                onCheckProvider(requestProvider)
            } catch (cancelled: CancellationException) {
                checkingConnection = false
                throw cancelled
            } catch (e: Exception) {
                com.ariai.app.util.AppLog.warn(e, "ProviderScreen.kt")
                ConnectionResult.Failed(
                    problem = tx("Could not connect"),
                    hint = tx("Check your connection, or the Base URL.")
                )
            }
            connectionResult = result
            checkingConnection = false
        }
    }
    fun fetchAndMerge(
        onDone: (List<AIModel>) -> Unit,
        showModelsWhenFetched: Boolean = false
    ) {
        val requestedSourceKey = sourceKey()
        val requestProvider = draftProvider(models)
        fetching = true
        fetchError = null
        scope.launch {
            val outcome = try {
                refreshProviderModels(
                    fetch = { fetchModels(requestProvider) },
                    sourceIsCurrent = { sourceKey() == requestedSourceKey }
                ) { fetched ->
                    // When the endpoint/key/type changed, only retain explicitly custom models from the old source.
                    val mergeBase = if (requestedSourceKey == fetchedKey) models else models.filter { it.isCustom }
                    val merged = mergeFetched(mergeBase, fetched)
                    models = merged
                    fetchedKey = requestedSourceKey
                    if (showModelsWhenFetched) {
                        modelFilter = ""
                        modelsExpanded = false
                        tab = 1
                    }
                    onDone(merged)
                }
            } catch (cancelled: CancellationException) {
                fetching = false
                throw cancelled
            }
            fetching = false
            when (outcome) {
                ProviderRefreshOutcome.Updated -> Unit
                ProviderRefreshOutcome.SourceChanged -> {
                    fetchError = tx("Connection changed while fetching. Fetch again.")
                }
                is ProviderRefreshOutcome.Failed -> {
                    val error = outcome.error
                    fetchError = "${tx("Could not load models")}: ${error.message ?: error::class.java.simpleName}"
                }
            }
        }
    }
    val keyNeedsReentry = authType == ProviderAuthType.API_KEY && selectedType != ProviderType.OLLAMA &&
        initialProvider?.apiKeyNeedsReentry == true && apiKey.isBlank()
    val oauthConfigError = if (authType == ProviderAuthType.OAUTH2) oauthConfig.validationError() else null
    val canSave = ProviderSaveEligibility(
        name = name,
        baseUrl = baseUrl,
        customBody = customBody,
        keyNeedsReentry = keyNeedsReentry,
        oauthConfigError = oauthConfigError
    ).canSave()
    fun saveProviderDraft() {
        val route = ProviderSaveRoute(
            sourceChanged = sourceKey() != fetchedKey,
            oauthNeedsInitialAuthorization = authType == ProviderAuthType.OAUTH2 && oauthState.isNullOrBlank(),
            configNeedsReentry = configNeedsReentry,
            replaceLockedConfigConfirmed = replaceLockedConfigConfirmed
        )
        if (route.shouldRefreshCatalog()) {
            // Refresh catalogs only when the selected authentication state can access the endpoint.
            fetchAndMerge(onDone = { list -> onSave(draftProvider(list)) })
        } else {
            // The repository preserves locked ciphertext unless replacement was explicitly confirmed.
            onSave(draftProvider(models))
        }
    }
    val modelListState = rememberLazyListState()
    LaunchedEffect(tab) { modelListState.scrollToItem(0) }
    // A focused field keeps pulling the list back under the keyboard (bring-into-view);
    // dropping focus on the user's own vertical drag keeps the list where it is put.
    ClearFocusOnScroll(modelListState)
    if (showConnectionDialog) {
        ProviderConnectionDialog(
            state = ConnectionDialogState(
                providerName = name.trim().ifBlank { tx("New provider") },
                checking = checkingConnection,
                result = connectionResult
            ),
            onRetry = { runConnectionCheck() },
            onDismiss = { showConnectionDialog = false }
        )
    }
    if (showAddModel) {
        AddModelSheet(
            providerId = providerId,
            providerType = selectedType,
            onAdd = { model ->
                // Re-adding a discovered model lets users correct capability flags when an API omits them.
                models = models.filterNot { it.id == model.id } + model
                modelsEdited = true
                showAddModel = false
            },
            onDismiss = { showAddModel = false }
        )
    }

    if (confirmDelete && initialProvider != null) {
        val dialogShape = paperPopupShape(26.dp)
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            modifier = paperPopupModifier(dialogShape),
            shape = dialogShape,
            containerColor = AriCard,
            title = { Text(tx("Delete provider?")) },
            text = { Text("${initialProvider.name} and its models will be removed.") },
            confirmButton = { TextButton(onClick = { confirmDelete = false; onDelete(initialProvider.id) }) { Text(tx("Delete"), color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(tx("Cancel")) } }
        )
    }

    val isImeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val topBarInsets = if (embeddedInBottomSheet) WindowInsets(0, 0, 0, 0) else TopAppBarDefaults.windowInsets
    val scaffoldInsets = if (embeddedInBottomSheet) WindowInsets(0, 0, 0, 0) else ScaffoldDefaults.contentWindowInsets

    Scaffold(
        contentWindowInsets = scaffoldInsets,
        modifier = modifier.fillMaxSize().background(
            Brush.verticalGradient(
                colors = listOf(AriPaper, AriAccentSoft.copy(alpha = 0.18f), AriPaper)
            )
        ).testTag("provider-editor-screen"),
        containerColor = Color.Transparent,
        topBar = {
            TopAppBar(
                windowInsets = topBarInsets,
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = tx("Back"), tint = AriInk) } },
                title = { Text(if (isEdit) tx("Edit provider") else tx("Add provider"), fontWeight = FontWeight.SemiBold, color = AriInk) },
                actions = {
                    if (isEdit) {
                        IconButton(onClick = { confirmDelete = true }, modifier = Modifier.testTag("provider-delete")) {
                            Icon(Icons.Default.DeleteOutline, contentDescription = tx("Delete provider"), tint = AriMuted)
                        }
                    }
                }
            )
        },
        bottomBar = {
            // Keep the form unobstructed while the keyboard is open. Actions return to the
            // bottom dock as soon as the user dismisses the IME.
            if (!isImeVisible) {
                ProviderActionBar(
                    state = ProviderActionState(
                        fetching = fetching,
                        checkingConnection = checkingConnection,
                        canSave = canSave && !fetching
                    ),
                    onSave = { saveProviderDraft() },
                    onCheckConnection = { if (!checkingConnection && !fetching) runConnectionCheck() }
                )
            }
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ProviderEditHeader(
                    state = ProviderEditHeaderState(
                        name = name,
                        type = selectedType,
                        baseUrl = baseUrl,
                        enabled = enabled
                    ),
                    onToggle = { enabled = it }
                )
                SegmentedTabs(
                    labels = listOf(tx("Configuration"), tx("Models"), tx("Advanced Settings")),
                    selected = tab,
                    onSelect = { tab = it }
                )
            }
            LazyColumn(
                state = modelListState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                when (tab) {
                    0 -> item {
                        val catalogAccess = ProviderCatalogAccess(
                            baseUrl = baseUrl,
                            authType = authType,
                            keyNeedsReentry = keyNeedsReentry,
                            oauthState = oauthState,
                            oauthStateNeedsReentry = oauthStateNeedsReentry,
                            configNeedsReentry = configNeedsReentry,
                            replaceLockedConfigConfirmed = replaceLockedConfigConfirmed
                        )
                        ProviderConfigurationPane(
                            state = ProviderConfigurationPaneState(
                                name = name,
                                baseUrl = baseUrl,
                                authentication = ProviderAuthenticationState(
                                    type = authType,
                                    apiKey = ProviderApiKeyState(
                                        value = apiKey,
                                        reveal = reveal,
                                        needsReentry = keyNeedsReentry
                                    ),
                                    oauth = ProviderOAuthState(
                                        authorizationEndpoint = oauthAuthorizationEndpoint,
                                        tokenEndpoint = oauthTokenEndpoint,
                                        clientId = oauthClientId,
                                        scopes = oauthScopes,
                                        stateJson = oauthState,
                                        stateNeedsReentry = oauthStateNeedsReentry,
                                        canConnect = name.isNotBlank() && baseUrl.isNotBlank() && oauthConfigError == null
                                    )
                                ),
                                showLockedConfig = configNeedsReentry,
                                fetch = ProviderFetchState(
                                    fetching = fetching,
                                    canFetch = catalogAccess.canFetchModels(),
                                    status = fetchError ?: if (models.isEmpty()) null else "${models.size} ${tx("models")}",
                                    isError = fetchError != null
                                )
                            ),
                            actions = ProviderConfigurationPaneActions(
                                onNameChange = { name = it },
                                onBaseUrlChange = { baseUrl = it },
                                onAuthTypeChange = { authType = it },
                                apiKey = ProviderApiKeyActions(
                                    onValueChange = { apiKey = it },
                                    onRevealChange = { reveal = it }
                                ),
                                oauth = ProviderOAuthActions(
                                    onAuthorizationEndpointChange = { oauthAuthorizationEndpoint = it },
                                    onTokenEndpointChange = { oauthTokenEndpoint = it },
                                    onClientIdChange = { oauthClientId = it },
                                    onScopesChange = { oauthScopes = it },
                                    onConnect = { onAuthorizeOAuth(draftProvider(models)) }
                                ),
                                onReplaceLockedConfig = { replaceLockedConfigConfirmed = true },
                                onFetchModels = { fetchAndMerge({}, showModelsWhenFetched = true) }
                            )
                        )
                    }
                    2 -> item {
                        ProviderAdvancedPane(
                            state = ProviderAdvancedPaneState(
                                expanded = advancedOpen,
                                headers = headers,
                                customBody = customBody,
                                bodyValid = isValidJsonObject(customBody)
                            ),
                            actions = ProviderAdvancedPaneActions(
                                onExpandedChange = { advancedOpen = it },
                                onHeadersChange = { headers = it },
                                onCustomBodyChange = { customBody = it }
                            )
                        )
                    }
                    1 -> item {
                        ProviderModelsPane(
                            state = ProviderModelsPaneState(
                                models = models,
                                filter = modelFilter,
                                expanded = modelsExpanded,
                                fetchError = fetchError,
                                sourceChanged = fetchedKey != sourceKey()
                            ),
                            actions = ProviderModelsPaneActions(
                                onFilterChange = { modelFilter = it },
                                onExpandedChange = { modelsExpanded = it },
                                onModelToggle = { id, enabled ->
                                    models = models.map { if (it.id == id) it.copy(enabled = enabled) else it }
                                },
                                onEditModel = { editingModel = it },
                                onRemoveModel = { id -> models = models.filterNot { it.id == id } },
                                onAddModel = { showAddModel = true }
                            )
                        )
                    }
                }
            }
        }
    }
}
