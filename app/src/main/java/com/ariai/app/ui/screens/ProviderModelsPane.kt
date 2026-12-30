@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.ariai.app.ui.screens

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ariai.app.data.models.AIModel
import com.ariai.app.ui.theme.AriAccent
import com.ariai.app.ui.theme.AriAccentSoft
import com.ariai.app.ui.theme.AriCard
import com.ariai.app.ui.theme.AriInk
import com.ariai.app.ui.theme.AriLine
import com.ariai.app.ui.theme.AriMuted
import com.ariai.app.ui.theme.AriTagAmberBg
import com.ariai.app.ui.theme.AriTagAmberFg
import com.ariai.app.ui.theme.AriTint
import com.ariai.app.util.tx

internal data class ProviderModelsPaneState(
    val models: List<AIModel>,
    val filter: String,
    val expanded: Boolean,
    val fetchError: String?,
    val sourceChanged: Boolean
)

internal data class ProviderModelsPaneActions(
    val onFilterChange: (String) -> Unit,
    val onExpandedChange: (Boolean) -> Unit,
    val onModelToggle: (String, Boolean) -> Unit,
    val onEditModel: (AIModel) -> Unit,
    val onRemoveModel: (String) -> Unit,
    val onAddModel: () -> Unit
)

@Composable
internal fun ProviderModelsPane(state: ProviderModelsPaneState, actions: ProviderModelsPaneActions) {
    val window = providerModelListWindow(state.models, state.filter, state.expanded)
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = AriCard,
        shadowElevation = 0.dp,
        border = BorderStroke(0.75.dp, AriLine.copy(alpha = 0.8f)),
        modifier = Modifier.fillMaxWidth().animateContentSize(tween(220, easing = FastOutSlowInEasing))
    ) {
        Column {
            ProviderModelsHeader(state)
            if (state.models.size > 8) {
                ProviderModelFilter(state.filter, actions.onFilterChange)
            }
            if (state.models.isEmpty()) {
                Text(tx("No models yet"), fontSize = 13.sp, color = AriMuted, modifier = Modifier.padding(16.dp))
            }
            ProviderModelList(window.shownModels, actions)
            if (window.collapsible) {
                ProviderModelExpandControl(window, state.expanded, actions.onExpandedChange)
            }
            HorizontalDivider(color = AriTint)
            TextButton(onClick = actions.onAddModel, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.Add, contentDescription = null, tint = AriInk, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(tx("Add model"), color = AriInk, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun ProviderModelsHeader(state: ProviderModelsPaneState) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                if (state.models.isEmpty()) tx("No models yet") else "${state.models.size} ${tx("models")}",
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = AriInk
            )
            Text(
                state.fetchError ?: when {
                    state.models.isEmpty() -> tx("Fetch models to preview available models")
                    !state.sourceChanged -> tx("Models are up to date")
                    else -> tx("Connection changed. Fetch or save to refresh models.")
                },
                fontSize = 12.sp,
                color = if (state.fetchError != null) AriAccent else AriMuted
            )
            Text(
                tx("Image mode uses provider output metadata when available. Vision input alone does not mean image generation."),
                fontSize = 11.sp,
                color = AriMuted
            )
        }
    }
}

@Composable
private fun ProviderModelFilter(filter: String, onFilterChange: (String) -> Unit) {
    OutlinedTextField(
        value = filter,
        onValueChange = onFilterChange,
        placeholder = { Text(tx("Filter models")) },
        singleLine = true,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
    )
}

@Composable
private fun ProviderModelList(models: List<AIModel>, actions: ProviderModelsPaneActions) {
    models.forEachIndexed { index, model ->
        if (index > 0) HorizontalDivider(color = AriTint, modifier = Modifier.padding(horizontal = 16.dp))
        ModelRow(
            model = model,
            onToggle = { enabled -> actions.onModelToggle(model.id, enabled) },
            onEdit = { actions.onEditModel(model) },
            onRemove = { actions.onRemoveModel(model.id) }
        )
    }
}

@Composable
private fun ProviderModelExpandControl(
    window: ProviderModelListWindow,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit
) {
    HorizontalDivider(color = AriTint)
    if (!expanded) {
        Text(
            "${window.shownModels.size} ${tx("shown")} · ${window.visibleModels.size - window.shownModels.size} ${tx("more models")}",
            fontSize = 12.sp,
            color = AriMuted,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
        )
    }
    TextButton(onClick = { onExpandedChange(!expanded) }, modifier = Modifier.fillMaxWidth()) {
        Icon(
            if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
            contentDescription = if (expanded) tx("Collapse") else tx("Expand"),
            tint = AriInk,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(6.dp))
        Text(
            if (expanded) tx("Show less") else "${tx("Show all")} ${window.visibleModels.size}",
            color = AriInk,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun ModelRow(
    model: AIModel,
    onToggle: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onRemove: () -> Unit
) {
    Row(
        // Tapping the row opens the capability sheet, the same as the pencil button.
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onEdit)
            .padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp)
            .testTag("provider-model-row"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier.size(32.dp).clip(CircleShape).background(AriInk.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center
        ) {
            Text(model.displayName.firstOrNull()?.uppercase() ?: "M", color = AriInk, fontWeight = FontWeight.Bold, fontSize = 13.sp)
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                model.displayName,
                fontWeight = FontWeight.Medium,
                fontSize = 14.sp,
                color = if (model.enabled) AriInk else AriMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(model.id, fontSize = 11.sp, color = AriMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            ProviderModelTags(model)
        }
        Switch(
            checked = model.enabled,
            onCheckedChange = onToggle,
            modifier = Modifier.testTag("provider-model-enabled"),
            colors = SwitchDefaults.colors(checkedTrackColor = AriAccent)
        )
        IconButton(onClick = onEdit, modifier = Modifier.size(48.dp)) {
            Icon(Icons.Default.Edit, contentDescription = tx("Edit capabilities"), tint = AriMuted, modifier = Modifier.size(18.dp))
        }
        IconButton(onClick = onRemove, modifier = Modifier.size(48.dp)) {
            Icon(Icons.Default.Close, contentDescription = tx("Remove model"), tint = AriMuted, modifier = Modifier.size(18.dp))
        }
    }
}

private data class ProviderModelTagSpec(
    val label: String,
    val background: Color,
    val foreground: Color,
    val visible: Boolean
)

@Composable
private fun ProviderModelTags(model: AIModel) {
    val tags = listOf(
        ProviderModelTagSpec(tx("Vision"), AriAccentSoft, AriAccent, model.supportsVision),
        ProviderModelTagSpec(tx("Audio input"), AriAccentSoft, AriAccent, model.supportsAudioInput),
        ProviderModelTagSpec(tx("Video input"), AriAccentSoft, AriAccent, model.supportsVideoInput),
        ProviderModelTagSpec(tx("Tools"), AriAccentSoft, AriAccent, model.supportsFunctionCalling),
        ProviderModelTagSpec(tx("Image"), AriTagAmberBg, AriTagAmberFg, model.supportsImageGen),
        ProviderModelTagSpec(tx("Reasoning"), AriAccentSoft, AriAccent, model.supportsReasoning),
        ProviderModelTagSpec(tx("Video output"), AriTagAmberBg, AriTagAmberFg, model.supportsVideoGen),
        ProviderModelTagSpec(tx("Audio output"), AriTagAmberBg, AriTagAmberFg, model.supportsAudioGen),
        ProviderModelTagSpec(tx("Search"), AriTagAmberBg, AriTagAmberFg, "google_search" in model.builtInTools),
        ProviderModelTagSpec("URL", AriTagAmberBg, AriTagAmberFg, "url_context" in model.builtInTools)
    ).filter { it.visible }
    if (tags.isNotEmpty()) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(top = 4.dp)) {
            tags.forEach { tag -> ModelTag(tag.label, tag.background, tag.foreground) }
        }
    }
}

@Composable
private fun ModelTag(label: String, bg: Color, fg: Color) {
    Box(modifier = Modifier.clip(RoundedCornerShape(50)).background(bg).padding(horizontal = 8.dp, vertical = 2.dp)) {
        Text(label, fontSize = 10.sp, color = fg, fontWeight = FontWeight.Medium)
    }
}
