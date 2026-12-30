@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.ariai.app.ui.screens

import androidx.compose.animation.animateColorAsState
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ariai.app.data.models.ProviderType
import com.ariai.app.ui.components.ProviderBrandMark
import com.ariai.app.ui.theme.AriAccent
import com.ariai.app.ui.theme.AriCard
import com.ariai.app.ui.theme.AriError
import com.ariai.app.ui.theme.AriFold
import com.ariai.app.ui.theme.AriInk
import com.ariai.app.ui.theme.AriLine
import com.ariai.app.ui.theme.AriMuted
import com.ariai.app.ui.theme.AriOnAccent
import com.ariai.app.ui.theme.AriTint
import com.ariai.app.util.tx

internal data class ProviderFetchState(
    val fetching: Boolean,
    val canFetch: Boolean,
    val status: String?,
    val isError: Boolean
)

internal data class ProviderEditHeaderState(
    val name: String,
    val type: ProviderType,
    val baseUrl: String,
    val enabled: Boolean
)

internal data class ProviderToggleState(
    val title: String,
    val subtitle: String,
    val checked: Boolean,
    val enabled: Boolean = true
)

@Composable
internal fun providerFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = AriMuted,
    unfocusedBorderColor = AriLine,
    focusedLabelColor = AriMuted,
    unfocusedLabelColor = AriMuted,
    cursorColor = MaterialTheme.colorScheme.primary,
    focusedContainerColor = AriCard,
    unfocusedContainerColor = AriCard,
    errorBorderColor = AriError,
    errorLabelColor = AriError,
    errorSupportingTextColor = AriError
)

/** Key/value rows for custom headers. */
@Composable
internal fun KeyValueEditor(items: List<Pair<String, String>>, onChange: (List<Pair<String, String>>) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEachIndexed { index, pair ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = pair.first,
                    onValueChange = { key -> onChange(items.toMutableList().also { it[index] = key to pair.second }) },
                    label = { Text(tx("Header")) },
                    singleLine = true,
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = pair.second,
                    onValueChange = { value -> onChange(items.toMutableList().also { it[index] = pair.first to value }) },
                    label = { Text(tx("Value")) },
                    singleLine = true,
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = { onChange(items.toMutableList().also { it.removeAt(index) }) }) {
                    Icon(Icons.Default.Close, contentDescription = tx("Remove header"), tint = AriMuted)
                }
            }
        }
        OutlinedButton(
            onClick = { onChange(items + ("" to "")) },
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(tx("Add header"))
        }
    }
}

@Composable
internal fun ToolToggleRow(state: ProviderToggleState, onChange: (Boolean) -> Unit) {
    Surface(shape = RoundedCornerShape(16.dp), color = AriTint, modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(state.title, fontWeight = FontWeight.Medium, color = if (state.enabled) AriInk else AriMuted)
                Text(state.subtitle, fontSize = 12.sp, color = AriMuted)
            }
            Switch(checked = state.checked, onCheckedChange = onChange, enabled = state.enabled)
        }
    }
}

/** Fetch models from the API, with the status or error underneath. */
@Composable
internal fun FetchModelsRow(state: ProviderFetchState, onFetch: () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth().padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedButton(
            onClick = onFetch,
            enabled = !state.fetching && state.canFetch,
            shape = RoundedCornerShape(50),
            border = BorderStroke(1.dp, AriLine)
        ) {
            Icon(Icons.Default.Refresh, contentDescription = null, tint = AriInk, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(if (state.fetching) tx("Loading…") else tx("Fetch models"), color = AriInk, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        }
        state.status?.let { status ->
            Text(status, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (state.isError) AriAccent else AriInk)
        }
    }
}

@Composable
internal fun ProviderEditHeader(state: ProviderEditHeaderState, onToggle: (Boolean) -> Unit) {
    val host = remember(state.baseUrl) {
        runCatching { java.net.URI(state.baseUrl.trim()).host }.getOrNull()?.removePrefix("www.").orEmpty()
    }
    val displayName = state.name.trim().ifBlank { tx("New provider") }
    Surface(
        shape = RoundedCornerShape(26.dp),
        color = AriCard,
        shadowElevation = 1.dp,
        border = BorderStroke(0.75.dp, AriLine.copy(alpha = 0.65f)),
        modifier = Modifier.fillMaxWidth().testTag("provider-edit-header")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ProviderBrandMark(type = state.type, name = displayName, size = 42.dp)
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    displayName,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp,
                    color = AriInk,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    listOf(providerTypeLabel(state.type), host).filter { it.isNotBlank() }.joinToString(" · "),
                    fontSize = 12.sp,
                    color = AriMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Switch(
                checked = state.enabled,
                onCheckedChange = onToggle,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = AriOnAccent,
                    checkedTrackColor = AriMuted,
                    checkedBorderColor = AriMuted,
                    uncheckedThumbColor = AriMuted,
                    uncheckedTrackColor = AriTint,
                    uncheckedBorderColor = AriLine
                )
            )
        }
    }
}

@Composable
internal fun SegmentedTabs(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val trackColor = AriTint.copy(alpha = 0.56f)
    val trackBorder = AriLine.copy(alpha = 0.62f)
    val activeColor = AriFold.copy(alpha = 0.78f)
    val activeTextColor = AriInk
    val inactiveTextColor = AriMuted
    val tabShape = RoundedCornerShape(16.dp)

    Surface(
        modifier = Modifier.fillMaxWidth().testTag("provider-segmented-tabs"),
        shape = RoundedCornerShape(22.dp),
        color = trackColor,
        border = BorderStroke(1.dp, trackBorder),
        tonalElevation = 0.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(3.dp)
                .animateContentSize(tween(220, easing = FastOutSlowInEasing)),
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            labels.forEachIndexed { index, label ->
                val isSelected = index == selected
                val tabColor by animateColorAsState(
                    targetValue = if (isSelected) activeColor else Color.Transparent,
                    animationSpec = tween(180, easing = FastOutSlowInEasing),
                    label = "provider-tab-background"
                )
                val textColor by animateColorAsState(
                    targetValue = if (isSelected) activeTextColor else inactiveTextColor,
                    animationSpec = tween(180, easing = FastOutSlowInEasing),
                    label = "provider-tab-foreground"
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(38.dp)
                        .clip(tabShape)
                        .background(tabColor)
                        .clickable { onSelect(index) }
                        .testTag("provider-tab-$index"),
                    contentAlignment = Alignment.Center
                ) {
                    Text(label, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = textColor)
                }
            }
        }
    }
}
