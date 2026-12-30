@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.ariai.app.ui.screens

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ariai.app.ui.theme.AriCard
import com.ariai.app.ui.theme.AriInk
import com.ariai.app.ui.theme.AriLine
import com.ariai.app.util.tx

internal data class ProviderAdvancedPaneState(
    val expanded: Boolean,
    val headers: List<Pair<String, String>>,
    val customBody: String,
    val bodyValid: Boolean
)

internal data class ProviderAdvancedPaneActions(
    val onExpandedChange: (Boolean) -> Unit,
    val onHeadersChange: (List<Pair<String, String>>) -> Unit,
    val onCustomBodyChange: (String) -> Unit
)

@Composable
internal fun ProviderAdvancedPane(state: ProviderAdvancedPaneState, actions: ProviderAdvancedPaneActions) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = AriCard,
        shadowElevation = 0.dp,
        border = BorderStroke(0.75.dp, AriLine.copy(alpha = 0.8f)),
        modifier = Modifier.fillMaxWidth().animateContentSize(tween(220, easing = FastOutSlowInEasing))
    ) {
        Column {
            Row(
                modifier = Modifier.fillMaxWidth().clickable { actions.onExpandedChange(!state.expanded) }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(tx("Advanced"), fontWeight = FontWeight.SemiBold, color = AriInk, modifier = Modifier.weight(1f))
                Icon(
                    if (state.expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    contentDescription = null,
                    tint = AriInk
                )
            }
            if (state.expanded) {
                Column(
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(tx("Custom headers"), fontWeight = FontWeight.Medium, color = AriInk)
                    KeyValueEditor(items = state.headers, onChange = actions.onHeadersChange)
                    OutlinedTextField(
                        value = state.customBody,
                        onValueChange = actions.onCustomBodyChange,
                        label = { Text(tx("Custom body (JSON)")) },
                        minLines = 2,
                        maxLines = 6,
                        isError = !state.bodyValid,
                        supportingText = { if (!state.bodyValid) Text(tx("Must be a JSON object")) },
                        shape = RoundedCornerShape(18.dp),
                        colors = providerFieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}
