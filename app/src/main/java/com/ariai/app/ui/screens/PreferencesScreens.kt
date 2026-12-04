package com.ariai.app.ui.screens

import com.ariai.app.util.tx

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import com.ariai.app.ui.theme.*

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.ui.platform.testTag
import com.ariai.app.data.models.ReasoningLevel
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.biometric.BiometricManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ariai.app.data.models.Provider

private val Ink: Color @Composable @ReadOnlyComposable get() = AriInk
private val Surface0: Color @Composable @ReadOnlyComposable get() = AriPaper
@Composable
private fun SectionTitle(text: String) {
    Text(text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Ink.copy(alpha = 0.5f), modifier = Modifier.padding(start = 6.dp, top = 8.dp))
}

@Composable
private fun SettingCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = RoundedCornerShape(24.dp), color = AriCard, shadowElevation = 0.dp, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

@Composable
private fun SwitchRow(title: String, subtitle: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Medium, color = Ink, fontSize = 15.sp)
            Text(subtitle, fontSize = 12.sp, color = Ink.copy(alpha = 0.5f))
        }
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            enabled = enabled,
            colors = SwitchDefaults.colors(checkedTrackColor = AriMenuMintStart, checkedThumbColor = AriMenuInk)
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PreferencesScreen(
    theme: String,
    onThemeChange: (String) -> Unit,
    dynamicColor: Boolean,
    onDynamicColorChange: (Boolean) -> Unit,
    reasoning: ReasoningLevel,
    onReasoningChange: (ReasoningLevel) -> Unit,
    fontSize: Int,
    onFontSizeChange: (Int) -> Unit,
    streamResponse: Boolean,
    onStreamResponseChange: (Boolean) -> Unit,
    crashReports: Boolean = false,
    onCrashReportsChange: (Boolean) -> Unit = {},
    onSendTestReport: () -> Unit = {},
    biometricLockEnabled: Boolean,
    onBiometricLockChange: (Boolean) -> Unit,
    currentLanguage: String,
    onLanguageChange: (String) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val biometricAvailable = remember(context) {
        BiometricManager.from(context).canAuthenticate(biometricAuthenticatorTypes()) == BiometricManager.BIOMETRIC_SUCCESS
    }
    val menuChipColors = FilterChipDefaults.filterChipColors(
        containerColor = AriCard,
        labelColor = Ink,
        selectedContainerColor = AriMenuBlueStart,
        selectedLabelColor = AriMenuInk,
        selectedLeadingIconColor = AriMenuInk,
        selectedTrailingIconColor = AriMenuInk
    )
    Scaffold(
        containerColor = Surface0,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Surface0),
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = tx("Back"), tint = Ink) } },
                title = { Text(tx("Preferences"), fontWeight = FontWeight.SemiBold, color = Ink) }
            )
        }
    ) { padding ->
        val listState = rememberLazyListState()
        ClearFocusOnScroll(listState)
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item { SectionTitle(tx("Appearance")) }
            item {
                SettingCard {
                    Text(tx("Theme"), fontWeight = FontWeight.Medium, color = Ink)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        listOf("system" to tx("System"), "light" to tx("Light"), "dark" to tx("Dark")).forEach { (key, label) ->
                            FilterChip(selected = theme == key, onClick = { onThemeChange(key) }, label = { Text(label) }, colors = menuChipColors, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }

            item { SectionTitle(tx("Language")) }
            item {
                SettingCard {
                    Text(tx("Choose the app language."), fontSize = 12.sp, color = Ink.copy(alpha = 0.5f))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        listOf("en" to tx("English"), "fa" to tx("Persian")).forEach { (code, label) ->
                            FilterChip(
                                selected = currentLanguage == code,
                                onClick = { onLanguageChange(code) },
                                label = { Text(label) },
                                colors = menuChipColors,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            item { SectionTitle(tx("Privacy & security")) }
            item {
                SettingCard {
                    SwitchRow(
                        title = tx("Lock API keys and MCP"),
                        subtitle = tx("Require biometric authentication to open provider and MCP settings."),
                        checked = biometricLockEnabled,
                        enabled = biometricAvailable || biometricLockEnabled,
                        onChange = onBiometricLockChange
                    )
                    if (!biometricAvailable) {
                        Text(
                            tx("Set up a fingerprint, face, or device screen lock before enabling this option."),
                            fontSize = 12.sp,
                            color = Ink.copy(alpha = 0.55f)
                        )
                    }
                }
            }

            item { SectionTitle(tx("Diagnostics")) }
            item {
                SettingCard {
                    SwitchRow(
                        title = tx("Send crash reports"),
                        subtitle = tx("Off by default. Sends crash details only, to help fix bugs. Chats and files are not sent on purpose."),
                        checked = crashReports,
                        onChange = onCrashReportsChange
                    )
                    if (crashReports) {
                        HorizontalDivider(color = AriLine.copy(alpha = 0.65f))
                        OutlinedButton(
                            onClick = onSendTestReport,
                            modifier = Modifier.fillMaxWidth().testTag("send-test-crash-report")
                        ) {
                            Text(tx("Send test report"))
                        }
                    }
                }
            }

            item { SectionTitle(tx("Chat")) }
            item {
                SettingCard {
                    SwitchRow(
                        title = tx("Stream replies"),
                        subtitle = tx("Show text as the model generates it"),
                        checked = streamResponse,
                        onChange = onStreamResponseChange
                    )
                    HorizontalDivider(color = AriLine.copy(alpha = 0.65f))
                    Text(tx("Default thinking depth"), fontWeight = FontWeight.Medium, color = Ink)
                    Text(tx("Used for new messages. You can change it per message in the chat."), fontSize = 12.sp, color = Ink.copy(alpha = 0.5f))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        ReasoningLevel.values().forEach { level ->
                            FilterChip(
                                selected = reasoning == level,
                                onClick = { onReasoningChange(level) },
                                label = { Text(level.label, fontSize = 12.sp, maxLines = 1) },
                                colors = menuChipColors,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    HorizontalDivider(color = AriLine.copy(alpha = 0.65f))
                    Text(tx("Message text size"), fontWeight = FontWeight.Medium, color = Ink)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        listOf(13 to tx("Small"), 15 to tx("Medium"), 17 to tx("Large")).forEach { (size, label) ->
                            FilterChip(selected = fontSize == size, onClick = { onFontSizeChange(size) }, label = { Text(label) }, colors = menuChipColors, modifier = Modifier.weight(1f))
                        }
                    }
                    Text(tx("Preview: the quick brown fox jumps over the lazy dog."), fontSize = fontSize.sp, color = Ink.copy(alpha = 0.7f))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DefaultModelScreen(
    providers: List<Provider>,
    defaultProviderId: String?,
    defaultModelId: String?,
    onSelect: (providerId: String, modelId: String) -> Unit,
    onAddProvider: () -> Unit,
    onBack: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    val groups = providers
        .filter { it.enabled }
        .map { p -> p to p.models.filter { query.isBlank() || it.displayName.contains(query, true) || it.id.contains(query, true) } }
        .filter { it.second.isNotEmpty() }

    Scaffold(
        containerColor = Surface0,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Surface0),
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = tx("Back"), tint = Ink) } },
                title = { Text(tx("Default model"), fontWeight = FontWeight.SemiBold, color = Ink) }
            )
        }
    ) { padding ->
        val listState = rememberLazyListState()
        ClearFocusOnScroll(listState)
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item {
                Text(tx("New chats start with this model."), fontSize = 13.sp, color = Ink.copy(alpha = 0.6f), modifier = Modifier.padding(bottom = 4.dp))
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    placeholder = { Text(tx("Search models")) },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    shape = RoundedCornerShape(20.dp),
                    colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = AriCard, unfocusedContainerColor = AriCard),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (groups.isEmpty()) {
                item {
                    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(tx("No models yet"), fontWeight = FontWeight.SemiBold, color = Ink)
                        Button(
                            onClick = onAddProvider,
                            shape = RoundedCornerShape(18.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = AriMenuMintStart, contentColor = AriMenuInk)
                        ) { Text(tx("Add provider")) }
                    }
                }
            }
            groups.forEach { (provider, models) ->
                item(key = "h_${provider.id}") {
                    Text(provider.name, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Ink.copy(alpha = 0.5f), modifier = Modifier.padding(top = 10.dp, start = 6.dp))
                }
                itemsIndexed(models, key = { _, m -> "model:${provider.id}:${m.id}" }) { _, model ->
                    val selected = isSelectedModel(provider.id, model.id, defaultProviderId, defaultModelId)
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = if (selected) AriMenuBlueStart.copy(alpha = 0.10f) else AriCard,
                        modifier = Modifier.fillMaxWidth().clickable { onSelect(provider.id, model.id) }
                    ) {
                        Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(model.displayName, fontWeight = FontWeight.Medium, color = Ink)
                                Text(model.id, fontSize = 11.sp, color = Ink.copy(alpha = 0.45f))
                            }
                            RadioButton(selected = selected, onClick = { onSelect(provider.id, model.id) }, colors = RadioButtonDefaults.colors(selectedColor = AriMenuBlueStart))
                        }
                    }
                }
            }
        }
    }
}
