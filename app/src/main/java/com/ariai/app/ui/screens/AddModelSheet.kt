@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.ariai.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ariai.app.data.models.AIModel
import com.ariai.app.data.models.ProviderType
import com.ariai.app.ui.theme.AriAccent
import com.ariai.app.ui.theme.AriInk
import com.ariai.app.ui.theme.AriMuted
import com.ariai.app.ui.theme.AriOnAccent
import com.ariai.app.ui.theme.ClearFocusOnScroll
import com.ariai.app.ui.theme.PaperBottomSheet
import com.ariai.app.ui.theme.paperSheetShape
import com.ariai.app.util.tx

private data class AddModelFormActions(
    val onModelIdChange: (String) -> Unit,
    val onDisplayNameChange: (String) -> Unit,
    val onImageChange: (Boolean) -> Unit,
    val onVisionChange: (Boolean) -> Unit,
    val onToolsChange: (Boolean) -> Unit,
    val onSearchChange: (Boolean) -> Unit,
    val onUrlContextChange: (Boolean) -> Unit,
    val onHeadersChange: (List<Pair<String, String>>) -> Unit,
    val onCustomBodyChange: (String) -> Unit
)

private class AddModelFormState {
    var tab by mutableStateOf(0)
    private var modelId by mutableStateOf("")
    private var displayName by mutableStateOf("")
    private var isImage by mutableStateOf(false)
    private var vision by mutableStateOf(false)
    private var tools by mutableStateOf(true)
    private var search by mutableStateOf(false)
    private var urlContext by mutableStateOf(false)
    private var headers by mutableStateOf(listOf<Pair<String, String>>())
    private var customBody by mutableStateOf("")

    fun toDraft(providerId: String, providerType: ProviderType) = NewModelDraft(
        providerId = providerId,
        providerType = providerType,
        modelId = modelId,
        displayName = displayName,
        isImage = isImage,
        vision = vision,
        tools = tools,
        search = search,
        urlContext = urlContext,
        headers = headers,
        customBody = customBody
    )

    val actions: AddModelFormActions
        get() = AddModelFormActions(
            onModelIdChange = { modelId = it },
            onDisplayNameChange = { displayName = it },
            onImageChange = { isImage = it },
            onVisionChange = { vision = it },
            onToolsChange = { tools = it },
            onSearchChange = { search = it },
            onUrlContextChange = { urlContext = it },
            onHeadersChange = { headers = it },
            onCustomBodyChange = { customBody = it }
        )
}

private data class AddModelSheetContentState(
    val draft: NewModelDraft,
    val tab: Int,
    val actions: AddModelFormActions,
    val onTabChange: (Int) -> Unit,
    val onAdd: (AIModel) -> Unit,
    val onDismiss: () -> Unit
)

/** Model form with the reference's three tabs: Built-in Tools, Advanced, Basic. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AddModelSheet(
    providerId: String,
    providerType: ProviderType,
    onAdd: (AIModel) -> Unit,
    onDismiss: () -> Unit
) {
    val form = remember { AddModelFormState() }
    AddModelSheetLayout(
        AddModelSheetContentState(
            draft = form.toDraft(providerId, providerType),
            tab = form.tab,
            actions = form.actions,
            onTabChange = { form.tab = it },
            onAdd = onAdd,
            onDismiss = onDismiss
        )
    )
}

@Composable
private fun AddModelSheetLayout(state: AddModelSheetContentState) {
    val sheetShape = paperSheetShape(28.dp)
    PaperBottomSheet(
        onDismissRequest = state.onDismiss,
        shape = sheetShape,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth()
                .heightIn(max = 760.dp)
                .fillMaxHeight(0.92f)
                .navigationBarsPadding()
        ) {
            AddModelSheetHeader(state.draft, state.onAdd)
            AddModelSheetBody(state, Modifier.weight(1f))
        }
    }
}

@Composable
private fun AddModelSheetHeader(draft: NewModelDraft, onAdd: (AIModel) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            tx("Add model"),
            fontWeight = FontWeight.SemiBold,
            fontSize = 18.sp,
            color = AriInk,
            modifier = Modifier.weight(1f)
        )
        Button(
            onClick = { onAdd(draft.toModel()) },
            enabled = draft.canSubmit,
            shape = RoundedCornerShape(18.dp),
            colors = ButtonDefaults.buttonColors(containerColor = AriAccent, contentColor = AriOnAccent),
            modifier = Modifier.heightIn(min = 48.dp)
        ) { Text(tx("Add"), fontWeight = FontWeight.SemiBold) }
    }
}

@Composable
private fun AddModelSheetBody(state: AddModelSheetContentState, modifier: Modifier) {
    // Scrollable body: the add action stays reachable in the sheet header.
    val addModelScrollState = rememberScrollState()
    ClearFocusOnScroll(addModelScrollState)
    Column(
        modifier = modifier.fillMaxWidth()
            .verticalScroll(addModelScrollState)
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        SegmentedTabs(
            labels = listOf(tx("Basic"), tx("Advanced"), tx("Built-in Tools")),
            selected = state.tab,
            onSelect = state.onTabChange
        )

        when (state.tab) {
            2 -> AddModelToolsTab(state.draft, state.actions)
            1 -> AddModelAdvancedTab(state.draft, state.actions)
            else -> AddModelBasicTab(state.draft, state.actions)
        }
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun AddModelBasicTab(draft: NewModelDraft, actions: AddModelFormActions) {
    OutlinedTextField(
        value = draft.modelId,
        onValueChange = actions.onModelIdChange,
        label = { Text(tx("Model ID")) },
        singleLine = true,
        shape = RoundedCornerShape(18.dp),
        colors = providerFieldColors(),
        modifier = Modifier.fillMaxWidth()
    )
    OutlinedTextField(
        value = draft.displayName,
        onValueChange = actions.onDisplayNameChange,
        label = { Text(tx("Display name (optional)")) },
        singleLine = true,
        shape = RoundedCornerShape(18.dp),
        colors = providerFieldColors(),
        modifier = Modifier.fillMaxWidth()
    )
    Text(tx("Type"), fontSize = 12.sp, color = AriMuted)
    SegmentedTabs(
        labels = listOf(tx("Chat"), tx("Image")),
        selected = if (draft.isImage) 1 else 0,
        onSelect = { actions.onImageChange(it == 1) }
    )
    Text(
        tx("Image generation is separate from Vision input. If API metadata is missing, mark this as Image only when the model can create images."),
        fontSize = 12.sp,
        color = AriMuted
    )
    ToolToggleRow(
        ProviderToggleState(tx("Accepts images"), tx("Vision input"), draft.vision),
        actions.onVisionChange
    )
    ToolToggleRow(
        ProviderToggleState(tx("Tool calling"), tx("Function calling"), draft.tools),
        actions.onToolsChange
    )
}

@Composable
private fun AddModelAdvancedTab(draft: NewModelDraft, actions: AddModelFormActions) {
    Text(tx("Extra headers for this model only."), fontSize = 12.sp, color = AriMuted)
    KeyValueEditor(items = draft.headers, onChange = actions.onHeadersChange)
    OutlinedTextField(
        value = draft.customBody,
        onValueChange = actions.onCustomBodyChange,
        label = { Text(tx("Custom body (JSON)")) },
        placeholder = { Text("{\"temperature\": 0.2}") },
        minLines = 3,
        maxLines = 6,
        isError = !draft.bodyValid,
        supportingText = { if (!draft.bodyValid) Text(tx("Must be a JSON object")) },
        shape = RoundedCornerShape(18.dp),
        colors = providerFieldColors(),
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun AddModelToolsTab(draft: NewModelDraft, actions: AddModelFormActions) {
    Text(
        if (draft.isGemini) tx("Tools the API runs for this model.") else tx("Built-in tools need the official Gemini API. Turn on a Gemini provider to use them."),
        fontSize = 12.sp,
        color = AriMuted
    )
    ToolToggleRow(
        ProviderToggleState(tx("Search"), tx("Google Search grounding"), draft.search, draft.isGemini),
        actions.onSearchChange
    )
    ToolToggleRow(
        ProviderToggleState(tx("URL context"), tx("Read the links in the message"), draft.urlContext, draft.isGemini),
        actions.onUrlContextChange
    )
}
