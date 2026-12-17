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

/** Provider filter inputs shared by the wide provider dock and the compact provider rail. */
internal class ProviderFilterState(
    val providers: List<Provider>,
    val selectedProviderId: String?,
    val totalModelCount: Int,
    val onSelectProvider: (String?) -> Unit,
    val onManageProviders: () -> Unit
)

@Composable
internal fun ProviderPickerPane(
    state: ProviderFilterState,
    modifier: Modifier = Modifier
) {
    val providers = state.providers
    val selectedProviderId = state.selectedProviderId
    val totalModelCount = state.totalModelCount
    val onSelectProvider = state.onSelectProvider
    val onManageProviders = state.onManageProviders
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
                        entry = ProviderFilterEntry(
                            provider = null,
                            label = tx("All models"),
                            modelCount = totalModelCount,
                            selected = selectedProviderId == null,
                            tag = "provider-filter-all"
                        ),
                        onClick = { onSelectProvider(null) }
                    )
                }
                items(providers, key = { "provider:${it.id}" }) { provider ->
                    ProviderListItem(
                        entry = ProviderFilterEntry(
                            provider = provider,
                            label = provider.name,
                            modelCount = provider.models.size,
                            selected = selectedProviderId == provider.id,
                            tag = "provider-filter-${provider.id}"
                        ),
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
    state: ProviderFilterState,
    modifier: Modifier = Modifier
) {
    val providers = state.providers
    val selectedProviderId = state.selectedProviderId
    val totalModelCount = state.totalModelCount
    val onSelectProvider = state.onSelectProvider
    val onManageProviders = state.onManageProviders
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
                        entry = ProviderFilterEntry(
                            provider = null,
                            label = tx("All models"),
                            modelCount = totalModelCount,
                            selected = selectedProviderId == null,
                            tag = "provider-filter-all"
                        ),
                        onClick = { onSelectProvider(null) }
                    )
                }
                items(providers, key = { "provider:${it.id}" }) { provider ->
                    ProviderCompactItem(
                        entry = ProviderFilterEntry(
                            provider = provider,
                            label = provider.name,
                            modelCount = provider.models.size,
                            selected = selectedProviderId == provider.id,
                            tag = "provider-filter-${provider.id}"
                        ),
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

/** Display fields for one provider or "All models" row in the picker's filter lists. */
internal class ProviderFilterEntry(
    val provider: Provider?,
    val label: String,
    val modelCount: Int,
    val selected: Boolean,
    val tag: String
)

@Composable
internal fun ProviderListItem(
    entry: ProviderFilterEntry,
    onClick: () -> Unit
) {
    val provider = entry.provider
    val label = entry.label
    val modelCount = entry.modelCount
    val selected = entry.selected
    val tag = entry.tag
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
    entry: ProviderFilterEntry,
    onClick: () -> Unit
) {
    val provider = entry.provider
    val label = entry.label
    val modelCount = entry.modelCount
    val selected = entry.selected
    val tag = entry.tag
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
