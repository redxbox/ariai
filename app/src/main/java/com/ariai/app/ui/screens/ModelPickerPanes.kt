package com.ariai.app.ui.screens
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.filled.History
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.ariai.app.data.models.AIModel
import com.ariai.app.data.models.Provider
import com.ariai.app.data.models.ProviderType
import com.ariai.app.data.models.favoriteKey
import com.ariai.app.data.remote.ConnectionResult
import com.ariai.app.ui.components.ProviderBrandMark
import com.ariai.app.ui.theme.*
import com.ariai.app.util.tx
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

// Provider list, model details, and row composables for the model picker workspace.

@Composable
internal fun ProviderPickerPane(
    providers: List<Provider>,
    selectedProviderId: String?,
    totalModelCount: Int,
    onSelectProvider: (String?) -> Unit,
    onManageProviders: () -> Unit,
    modifier: Modifier = Modifier
) {
    PickerPanelSurface(
        modifier = modifier.testTag("model-picker-provider-dock")
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            val dockListState = rememberLazyListState()
            ClearFocusOnScroll(dockListState)
            LazyColumn(
                state = dockListState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                item(key = "provider-filter:all") {
                    ProviderListItem(
                        provider = null,
                        label = tx("All models"),
                        modelCount = totalModelCount,
                        selected = selectedProviderId == null,
                        tag = "provider-filter-all",
                        onClick = { onSelectProvider(null) }
                    )
                }
                items(providers, key = { "provider:${it.id}" }) { provider ->
                    ProviderListItem(
                        provider = provider,
                        label = provider.name,
                        modelCount = provider.models.size,
                        selected = selectedProviderId == provider.id,
                        tag = "provider-filter-${provider.id}",
                        onClick = { onSelectProvider(provider.id) }
                    )
                }
            }
            HorizontalDivider(color = AriLine.copy(alpha = 0.72f), modifier = Modifier.padding(horizontal = 12.dp))
            ManageProvidersItem(onClick = onManageProviders, modifier = Modifier.padding(8.dp))
        }
    }
}

@Composable
internal fun CompactProviderRail(
    providers: List<Provider>,
    selectedProviderId: String?,
    totalModelCount: Int,
    onSelectProvider: (String?) -> Unit,
    onManageProviders: () -> Unit,
    modifier: Modifier = Modifier
) {
    PickerPanelSurface(
        modifier = modifier.heightIn(min = 52.dp).testTag("model-picker-provider-dock"),
        shape = RoundedCornerShape(18.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 6.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            LazyRow(
                modifier = Modifier.weight(1f).testTag("model-picker-provider-rail"),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)
            ) {
                item(key = "provider-filter:all") {
                    ProviderCompactItem(
                        provider = null,
                        label = tx("All models"),
                        modelCount = totalModelCount,
                        selected = selectedProviderId == null,
                        tag = "provider-filter-all",
                        onClick = { onSelectProvider(null) }
                    )
                }
                items(providers, key = { "provider:${it.id}" }) { provider ->
                    ProviderCompactItem(
                        provider = provider,
                        label = provider.name,
                        modelCount = provider.models.size,
                        selected = selectedProviderId == provider.id,
                        tag = "provider-filter-${provider.id}",
                        onClick = { onSelectProvider(provider.id) }
                    )
                }
            }
            IconButton(
                onClick = onManageProviders,
                modifier = Modifier.size(44.dp).testTag("model-picker-manage-providers")
            ) {
                Icon(Icons.Default.Settings, contentDescription = tx("Manage providers & models"), tint = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
internal fun ModelDetailsPane(
    modifier: Modifier = Modifier,
    compact: Boolean,
    provider: Provider?,
    isAllModels: Boolean,
    totalModelCount: Int,
    query: String,
    onQueryChange: (String) -> Unit,
    groups: List<PickerModelGroup>,
    favorites: Set<String>,
    favoriteEntries: List<PickerModelEntry>,
    recentEntries: List<PickerModelEntry> = emptyList(),
    favoritesExpanded: Boolean,
    onFavoritesExpandedChange: (Boolean) -> Unit,
    selectedProviderId: String?,
    selectedModelId: String?,
    openGroupPopupKey: String?,
    onOpenGroupPopupChange: (String?) -> Unit,
    expandedGroups: Set<String>,
    onExpandedGroupsChange: (Set<String>) -> Unit,
    onSelectProvider: (String?) -> Unit,
    onToggleFavorite: (providerId: String, modelId: String) -> Unit,
    onSelectModel: (providerId: String, modelId: String) -> Unit,
    onAddProvider: () -> Unit,
    onManageProviders: () -> Unit,
    onCheckProvider: suspend (Provider) -> ConnectionResult,
    onDismiss: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    var checkingConnection by remember(provider?.id) { mutableStateOf(false) }
    var connectionResult by remember(provider?.id) { mutableStateOf<ConnectionResult?>(null) }
    val scope = rememberCoroutineScope()
    val displayedModelCount = if (isAllModels) totalModelCount else provider?.models?.size ?: 0

    PickerPanelSurface(modifier = modifier.testTag("model-picker-details-pane")) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 8.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                IconButton(
                    onClick = { if (isAllModels) onDismiss() else onSelectProvider(null) },
                    modifier = Modifier.size(44.dp).testTag("model-picker-back")
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = tx("Back"), tint = AriInk)
                }
                ProviderBadge(provider = provider, isAllModels = isAllModels, selected = true, size = 36.dp)
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        if (isAllModels) tx("All models") else provider?.name.orEmpty(),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = AriInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        modelCountLabel(displayedModelCount),
                        fontSize = 10.sp,
                        color = AriMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("model-picker-selected-count")
                    )
                }
                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier.size(44.dp).testTag("model-picker-overflow")
                    ) {
                        Icon(Icons.Default.MoreVert, contentDescription = tx("More"), tint = AriInk)
                    }
                    val menuShape = RoundedCornerShape(18.dp)
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                        modifier = Modifier.background(AriCard, menuShape).then(paperPopupModifier(menuShape))
                    ) {
                        if (provider != null) {
                            DropdownMenuItem(
                                text = { Text(if (checkingConnection) tx("Checking…") else tx("Check connection")) },
                                leadingIcon = {
                                    if (checkingConnection) {
                                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = AriAccent)
                                    } else {
                                        Icon(Icons.Default.NetworkCheck, contentDescription = null, tint = AriAccent)
                                    }
                                },
                                enabled = !checkingConnection,
                                onClick = {
                                    menuExpanded = false
                                    connectionResult = null
                                    checkingConnection = true
                                    scope.launch {
                                        try {
                                            connectionResult = onCheckProvider(provider)
                                        } catch (cancelled: CancellationException) {
                                            throw cancelled
                                        } catch (error: Exception) {
                                            connectionResult = ConnectionResult.Failed(
                                                tx("Could not connect"),
                                                error.message?.take(180) ?: tx("Check your connection, or the Base URL.")
                                            )
                                        } finally {
                                            checkingConnection = false
                                        }
                                    }
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text(tx("Add provider")) },
                            leadingIcon = { Icon(Icons.Default.Add, contentDescription = null, tint = AriAccent) },
                            modifier = Modifier.testTag("model-picker-add-menu"),
                            onClick = { menuExpanded = false; onAddProvider() }
                        )
                        DropdownMenuItem(
                            text = { Text(tx("Manage providers & models")) },
                            leadingIcon = { Icon(Icons.Default.Settings, contentDescription = null, tint = AriAccent) },
                            modifier = Modifier.testTag("model-picker-manage-menu"),
                            onClick = { menuExpanded = false; onManageProviders() }
                        )
                    }
                }
            }

            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                placeholder = { Text(tx("Search models") + "…", fontSize = 14.sp, color = AriMuted.copy(alpha = 0.75f)) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = AriInk, modifier = Modifier.size(20.dp)) },
                textStyle = MaterialTheme.typography.bodyMedium,
                shape = RoundedCornerShape(16.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = AriInk,
                    unfocusedTextColor = AriInk,
                    cursorColor = AriAccent,
                    focusedBorderColor = AriLine.copy(alpha = 0.62f),
                    unfocusedBorderColor = AriLine.copy(alpha = 0.42f),
                    focusedContainerColor = AriTint.copy(alpha = 0.62f),
                    unfocusedContainerColor = AriTint.copy(alpha = 0.62f)
                ),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp).heightIn(min = 48.dp)
                    .testTag("model-picker-search")
            )

            connectionResult?.let { result ->
                ConnectionStatus(result, modifier = Modifier.padding(horizontal = 16.dp, vertical = 5.dp))
            }

            val modelListScrollState = rememberLazyListState()
            ClearFocusOnScroll(modelListScrollState)
            val listArgs = PickerListArgs(
                query = query,
                isAllModels = isAllModels,
                provider = provider,
                favorites = favorites,
                selectedProviderId = selectedProviderId,
                selectedModelId = selectedModelId,
                openGroupPopupKey = openGroupPopupKey,
                expandedGroups = expandedGroups,
                onOpenGroupPopupChange = onOpenGroupPopupChange,
                onExpandedGroupsChange = onExpandedGroupsChange,
                onSelectModel = onSelectModel,
                onToggleFavorite = onToggleFavorite
            )
            LazyColumn(
                state = modelListScrollState,
                modifier = Modifier.weight(1f).fillMaxWidth().testTag("model-picker-model-list"),
                contentPadding = PaddingValues(start = 10.dp, end = 10.dp, top = 6.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                favoritesSection(listArgs, favoriteEntries, favoritesExpanded, onFavoritesExpandedChange)
                recentSection(listArgs, recentEntries)
                if (groups.isEmpty()) {
                    item(key = "empty-model-list") {
                        EmptyModelResults(query = query, hasProviders = totalModelCount > 0)
                    }
                }
                modelGroupItems(listArgs, groups, compact)
            }
        }
    }
}


/** Everything the scrolling model list needs, bundled so the section helpers take few arguments. */
private class PickerListArgs(
    val query: String,
    val isAllModels: Boolean,
    val provider: Provider?,
    val favorites: Set<String>,
    val selectedProviderId: String?,
    val selectedModelId: String?,
    val openGroupPopupKey: String?,
    val expandedGroups: Set<String>,
    val onOpenGroupPopupChange: (String?) -> Unit,
    val onExpandedGroupsChange: (Set<String>) -> Unit,
    val onSelectModel: (providerId: String, modelId: String) -> Unit,
    val onToggleFavorite: (providerId: String, modelId: String) -> Unit
) {
    fun isSelected(entry: PickerModelEntry): Boolean =
        isSelectedModel(entry.provider.id, entry.model.id, selectedProviderId, selectedModelId)

    fun isFavorite(entry: PickerModelEntry): Boolean =
        favorites.contains(favoriteKey(entry.provider.id, entry.model.id))
}

/** One row per model; [favoriteOf] decides the star so the favorites section can always show it filled. */
private fun LazyListScope.pickerEntryItems(
    keyPrefix: String,
    entries: List<PickerModelEntry>,
    args: PickerListArgs,
    favoriteOf: (PickerModelEntry) -> Boolean
) {
    items(entries, key = { "$keyPrefix${it.provider.id}:${it.model.id}" }) { entry ->
        PickerModelRow(
            entry = entry,
            selected = args.isSelected(entry),
            favorite = favoriteOf(entry),
            onSelect = { args.onSelectModel(entry.provider.id, entry.model.id) },
            onToggleFavorite = { args.onToggleFavorite(entry.provider.id, entry.model.id) }
        )
    }
}

private fun LazyListScope.favoritesSection(
    args: PickerListArgs,
    entries: List<PickerModelEntry>,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit
) {
    if (!args.isAllModels || entries.isEmpty()) return
    item(key = "group:favorites") {
        PickerGroupHeader(
            title = tx("Favorites"),
            count = entries.size,
            mark = PickerGroupMark.FAVORITES,
            expanded = true,
            onClick = {}
        )
    }
    val visible = if (expanded || args.query.isNotBlank()) entries else entries.take(3)
    pickerEntryItems("favorite:", visible, args) { true }
    if (args.query.isBlank() && entries.size > 3) {
        item(key = "expand:favorites") {
            ExpandPickerModelsButton(
                expanded = expanded,
                count = entries.size,
                tag = "model-picker-expand-favorites",
                onClick = { onExpandedChange(!expanded) }
            )
        }
    }
}

private fun LazyListScope.recentSection(args: PickerListArgs, entries: List<PickerModelEntry>) {
    val showRecent = args.isAllModels && args.query.isBlank()
    if (!showRecent || entries.isEmpty()) return
    item(key = "group:recent") {
        PickerGroupHeader(
            title = tx("Recently used"),
            count = entries.size,
            mark = PickerGroupMark.RECENT,
            expanded = true,
            onClick = {}
        )
    }
    pickerEntryItems("recent:", entries, args) { args.isFavorite(it) }
}

/** Model group cards: a two-column grid in compact mode, a full-width list otherwise. */
private fun LazyListScope.modelGroupItems(args: PickerListArgs, groups: List<PickerModelGroup>, compact: Boolean) {
    if (compact && args.query.isBlank()) {
        compactGroupRows(args, groups)
    } else {
        groupCardItems(args, groups)
    }
}

private fun LazyListScope.compactGroupRows(args: PickerListArgs, groups: List<PickerModelGroup>) {
    groups.chunked(2).forEachIndexed { rowIndex, rowGroups ->
        item(key = "group-grid-row:$rowIndex") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Top
            ) {
                rowGroups.forEach { group ->
                    PickerModelGroupCard(
                        modifier = Modifier.weight(1f),
                        group = group,
                        provider = args.provider,
                        isAllModels = args.isAllModels,
                        isSearching = false,
                        favorites = args.favorites,
                        selectedProviderId = args.selectedProviderId,
                        selectedModelId = args.selectedModelId,
                        openGroupPopupKey = args.openGroupPopupKey,
                        expandedGroups = args.expandedGroups,
                        onOpenGroupPopupChange = args.onOpenGroupPopupChange,
                        onExpandedGroupsChange = args.onExpandedGroupsChange,
                        onToggleFavorite = args.onToggleFavorite,
                        onSelectModel = args.onSelectModel
                    )
                }
                if (rowGroups.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

private fun LazyListScope.groupCardItems(args: PickerListArgs, groups: List<PickerModelGroup>) {
    val searchActive = args.query.isNotBlank()
    groups.forEach { group ->
        item(key = "group:${group.key}") {
            PickerModelGroupCard(
                modifier = Modifier.fillMaxWidth(),
                group = group,
                provider = args.provider,
                isAllModels = args.isAllModels,
                isSearching = searchActive,
                favorites = args.favorites,
                selectedProviderId = args.selectedProviderId,
                selectedModelId = args.selectedModelId,
                openGroupPopupKey = args.openGroupPopupKey,
                expandedGroups = args.expandedGroups,
                onOpenGroupPopupChange = args.onOpenGroupPopupChange,
                onExpandedGroupsChange = args.onExpandedGroupsChange,
                onToggleFavorite = args.onToggleFavorite,
                onSelectModel = args.onSelectModel
            )
        }
        if (searchActive) {
            pickerEntryItems("model:", group.entries, args) { args.isFavorite(it) }
        }
    }
}

@Composable
internal fun PickerModelGroupCard(
    modifier: Modifier = Modifier,
    group: PickerModelGroup,
    provider: Provider?,
    isAllModels: Boolean,
    isSearching: Boolean,
    favorites: Set<String>,
    selectedProviderId: String?,
    selectedModelId: String?,
    openGroupPopupKey: String?,
    expandedGroups: Set<String>,
    onOpenGroupPopupChange: (String?) -> Unit,
    onExpandedGroupsChange: (Set<String>) -> Unit,
    onToggleFavorite: (providerId: String, modelId: String) -> Unit,
    onSelectModel: (providerId: String, modelId: String) -> Unit
) {
    val isPopupOpen = !isSearching && openGroupPopupKey == group.key
    val previewLimit = if (group.key == OTHER_MODELS_KEY) 3 else 5
    val showAll = isSearching || expandedGroups.contains(group.key)
    val visibleEntries = if (showAll) group.entries else group.entries.take(previewLimit)
    val expandTag = if (group.key == OTHER_MODELS_KEY && !isAllModels && provider != null) {
        "model-picker-expand-${provider.id}"
    } else {
        "model-picker-expand-${group.key}"
    }

    Box(modifier = modifier) {
        PickerGroupHeader(
            title = group.title,
            count = group.entries.size,
            mark = PickerGroupMark.BRAND(group.title),
            expanded = isSearching || isPopupOpen,
            onClick = {
                if (!isSearching) onOpenGroupPopupChange(if (isPopupOpen) null else group.key)
            },
            testTag = "model-picker-group-${group.key}"
        )
        val popupShape = RoundedCornerShape(16.dp)
        DropdownMenu(
            expanded = isPopupOpen,
            onDismissRequest = {
                if (openGroupPopupKey == group.key) onOpenGroupPopupChange(null)
            },
            offset = androidx.compose.ui.unit.DpOffset(0.dp, 7.dp),
            modifier = Modifier.widthIn(min = 220.dp, max = 340.dp)
                .background(AriCard, popupShape)
                .then(paperPopupModifier(popupShape))
                .testTag("model-picker-group-popup-${group.key}")
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 3.dp)) {
                visibleEntries.forEachIndexed { index, entry ->
                    PickerModelRow(
                        entry = entry,
                        selected = isSelectedModel(entry.provider.id, entry.model.id, selectedProviderId, selectedModelId),
                        favorite = favorites.contains(favoriteKey(entry.provider.id, entry.model.id)),
                        onSelect = { onSelectModel(entry.provider.id, entry.model.id) },
                        onToggleFavorite = { onToggleFavorite(entry.provider.id, entry.model.id) }
                    )
                    if (index < visibleEntries.lastIndex) Spacer(Modifier.height(4.dp))
                }
                if (!isSearching && group.entries.size > previewLimit) {
                    Spacer(Modifier.height(4.dp))
                    ExpandPickerModelsButton(
                        expanded = showAll,
                        count = group.entries.size,
                        tag = expandTag,
                        onClick = {
                            val nextExpandedGroups = if (showAll) expandedGroups - group.key
                            else expandedGroups + group.key
                            onExpandedGroupsChange(nextExpandedGroups)
                        }
                    )
                }
            }
        }
    }
}

@Composable
internal fun PickerPanelSurface(
    modifier: Modifier = Modifier,
    shape: RoundedCornerShape = RoundedCornerShape(20.dp),
    content: @Composable () -> Unit
) {
    Surface(
        modifier = modifier,
        shape = shape,
        color = AriCard.copy(alpha = 0.94f),
        contentColor = AriInk,
        shadowElevation = 8.dp,
        border = BorderStroke(0.55.dp, AriLine.copy(alpha = 0.48f)),
        tonalElevation = 0.dp
    ) {
        content()
    }
}

@Composable
internal fun ProviderListItem(
    provider: Provider?,
    label: String,
    modelCount: Int,
    selected: Boolean,
    tag: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        color = if (selected) AriTint.copy(alpha = 0.62f) else Color.Transparent,
        tonalElevation = 0.dp,
        modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp).testTag(tag)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(11.dp)
        ) {
            ProviderBadge(provider = provider, isAllModels = provider == null, selected = selected, size = 40.dp)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    label,
                    fontSize = 14.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    color = AriInk,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    modelCountLabel(modelCount),
                    fontSize = 12.sp,
                    color = AriMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag(if (provider == null) "provider-model-count-all" else "provider-model-count-${provider.id}")
                )
            }
            Icon(
                Icons.Default.KeyboardArrowRight,
                contentDescription = null,
                tint = if (selected) MaterialTheme.colorScheme.primary else AriMuted,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}

@Composable
internal fun ProviderCompactItem(
    provider: Provider?,
    label: String,
    modelCount: Int,
    selected: Boolean,
    tag: String,
    onClick: () -> Unit
) {
    val chipColor by animateColorAsState(
        targetValue = if (selected) AriTint.copy(alpha = 0.62f) else Color.Transparent,
        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
        label = "provider-filter-surface"
    )
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = chipColor,
        modifier = Modifier.heightIn(min = 48.dp).testTag(tag)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            ProviderBadge(provider = provider, isAllModels = provider == null, selected = selected, size = 26.dp)
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(label, fontSize = 10.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    color = AriInk, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    modelCountLabel(modelCount),
                    fontSize = 9.sp,
                    color = AriMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag(if (provider == null) "provider-model-count-all" else "provider-model-count-${provider.id}")
                )
            }
            Box(
                Modifier.padding(start = 1.dp).size(5.dp).clip(CircleShape)
                    .background(if (selected) MaterialTheme.colorScheme.primary else Color.Transparent)
            )
        }
    }
}

@Composable
internal fun ManageProvidersItem(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = Color.Transparent,
        modifier = modifier.fillMaxWidth().heightIn(min = 50.dp).testTag("model-picker-manage-providers")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(Icons.Default.Settings, contentDescription = null, tint = AriInk, modifier = Modifier.size(26.dp))
            Text(
                tx("Manage providers & models"),
                modifier = Modifier.weight(1f),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = AriInk,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Icon(Icons.Default.KeyboardArrowRight, contentDescription = null, tint = AriAccent, modifier = Modifier.size(21.dp))
        }
    }
}
