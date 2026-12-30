@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.ariai.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ariai.app.data.models.OAuth2Config
import com.ariai.app.data.models.ProviderAuthType
import com.ariai.app.data.models.isValidOAuth2Endpoint
import com.ariai.app.ui.theme.AriAccent
import com.ariai.app.ui.theme.AriCard
import com.ariai.app.ui.theme.AriInk
import com.ariai.app.ui.theme.AriLine
import com.ariai.app.ui.theme.AriMuted
import com.ariai.app.util.tx

internal data class ProviderApiKeyState(
    val value: String,
    val reveal: Boolean,
    val needsReentry: Boolean
)

internal data class ProviderApiKeyActions(
    val onValueChange: (String) -> Unit,
    val onRevealChange: (Boolean) -> Unit
)

internal data class ProviderOAuthState(
    val authorizationEndpoint: String,
    val tokenEndpoint: String,
    val clientId: String,
    val scopes: String,
    val stateJson: String?,
    val stateNeedsReentry: Boolean,
    val canConnect: Boolean
)

internal data class ProviderOAuthActions(
    val onAuthorizationEndpointChange: (String) -> Unit,
    val onTokenEndpointChange: (String) -> Unit,
    val onClientIdChange: (String) -> Unit,
    val onScopesChange: (String) -> Unit,
    val onConnect: () -> Unit
)

internal data class ProviderAuthenticationState(
    val type: ProviderAuthType,
    val apiKey: ProviderApiKeyState,
    val oauth: ProviderOAuthState
)

internal data class ProviderConfigurationPaneState(
    val name: String,
    val baseUrl: String,
    val authentication: ProviderAuthenticationState,
    val showLockedConfig: Boolean,
    val fetch: ProviderFetchState
)

internal data class ProviderConfigurationPaneActions(
    val onNameChange: (String) -> Unit,
    val onBaseUrlChange: (String) -> Unit,
    val onAuthTypeChange: (ProviderAuthType) -> Unit,
    val apiKey: ProviderApiKeyActions,
    val oauth: ProviderOAuthActions,
    val onReplaceLockedConfig: () -> Unit,
    val onFetchModels: () -> Unit
)

@Composable
internal fun ProviderConfigurationPane(
    state: ProviderConfigurationPaneState,
    actions: ProviderConfigurationPaneActions
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = AriCard,
        shadowElevation = 0.dp,
        border = BorderStroke(0.75.dp, AriLine.copy(alpha = 0.8f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ProviderIdentityFields(state, actions)
            ProviderAuthenticationSelector(state.authentication.type, actions.onAuthTypeChange)
            when (state.authentication.type) {
                ProviderAuthType.API_KEY -> ProviderApiKeyFields(state.authentication.apiKey, actions.apiKey)
                ProviderAuthType.OAUTH2 -> ProviderOAuthFields(state.authentication.oauth, actions.oauth)
            }
            if (state.showLockedConfig) {
                ProviderLockedConfigMessage(actions.onReplaceLockedConfig)
            }
            FetchModelsRow(state.fetch, actions.onFetchModels)
        }
    }
}

@Composable
private fun ProviderIdentityFields(
    state: ProviderConfigurationPaneState,
    actions: ProviderConfigurationPaneActions
) {
    OutlinedTextField(
        value = state.name,
        onValueChange = actions.onNameChange,
        label = { Text(tx("Name")) },
        singleLine = true,
        shape = RoundedCornerShape(18.dp),
        colors = providerFieldColors(),
        modifier = Modifier.fillMaxWidth()
    )
    OutlinedTextField(
        value = state.baseUrl,
        onValueChange = actions.onBaseUrlChange,
        label = { Text(tx("Base URL")) },
        singleLine = true,
        shape = RoundedCornerShape(18.dp),
        colors = providerFieldColors(),
        modifier = Modifier.fillMaxWidth()
    )
    Text(tx("Authentication"), fontWeight = FontWeight.Medium, color = AriInk)
}

@Composable
private fun ProviderAuthenticationSelector(
    selected: ProviderAuthType,
    onSelect: (ProviderAuthType) -> Unit
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(
            selected = selected == ProviderAuthType.API_KEY,
            onClick = { onSelect(ProviderAuthType.API_KEY) },
            label = { Text(tx("API key")) }
        )
        FilterChip(
            selected = selected == ProviderAuthType.OAUTH2,
            onClick = { onSelect(ProviderAuthType.OAUTH2) },
            label = { Text(tx("OAuth 2.0")) }
        )
    }
}

@Composable
private fun ProviderApiKeyFields(state: ProviderApiKeyState, actions: ProviderApiKeyActions) {
    OutlinedTextField(
        value = state.value,
        onValueChange = actions.onValueChange,
        label = { Text(tx("API key")) },
        singleLine = true,
        visualTransformation = if (state.reveal) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
            IconButton(onClick = { actions.onRevealChange(!state.reveal) }) {
                Icon(
                    Icons.Default.Visibility,
                    contentDescription = if (state.reveal) tx("Hide key") else tx("Show key"),
                    tint = AriInk.copy(alpha = 0.5f)
                )
            }
        },
        shape = RoundedCornerShape(18.dp),
        colors = providerFieldColors(),
        modifier = Modifier.fillMaxWidth()
            .testTag("provider-api-key")
            .semantics { contentDescription = tx("Provider API key") }
    )
    Text(tx("Stored only on this device."), fontSize = 12.sp, color = AriInk.copy(alpha = 0.5f))
    if (state.needsReentry) {
        Text(
            "${tx("The saved API key could not be unlocked.")} ${tx("Re-enter it in AI Providers and save.")}",
            fontSize = 12.sp,
            color = AriAccent
        )
    }
}

private data class ProviderOAuthFieldState(
    val value: String,
    val label: String,
    val maxLength: Int,
    val testTag: String,
    val isError: Boolean = false
)

@Composable
private fun ProviderOAuthField(field: ProviderOAuthFieldState, onValueChange: (String) -> Unit) {
    OutlinedTextField(
        value = field.value,
        onValueChange = { onValueChange(it.take(field.maxLength)) },
        label = { Text(field.label) },
        singleLine = true,
        isError = field.isError,
        shape = RoundedCornerShape(18.dp),
        colors = providerFieldColors(),
        modifier = Modifier.fillMaxWidth().testTag(field.testTag)
    )
}

@Composable
private fun ProviderOAuthFields(state: ProviderOAuthState, actions: ProviderOAuthActions) {
    Text(
        tx("Uses OAuth 2.0 Authorization Code with PKCE for native public clients. AriAi never stores a client secret."),
        fontSize = 12.sp,
        color = AriInk.copy(alpha = 0.62f)
    )
    ProviderOAuthField(
        ProviderOAuthFieldState(
            value = state.authorizationEndpoint,
            label = tx("Authorization endpoint (HTTPS)"),
            maxLength = OAuth2Config.MAX_ENDPOINT_LENGTH,
            testTag = "provider-oauth-authorization-endpoint",
            isError = state.authorizationEndpoint.isNotBlank() && !isValidOAuth2Endpoint(state.authorizationEndpoint)
        ),
        actions.onAuthorizationEndpointChange
    )
    ProviderOAuthField(
        ProviderOAuthFieldState(
            value = state.tokenEndpoint,
            label = tx("Token endpoint (HTTPS)"),
            maxLength = OAuth2Config.MAX_ENDPOINT_LENGTH,
            testTag = "provider-oauth-token-endpoint",
            isError = state.tokenEndpoint.isNotBlank() && !isValidOAuth2Endpoint(state.tokenEndpoint)
        ),
        actions.onTokenEndpointChange
    )
    ProviderOAuthField(
        ProviderOAuthFieldState(
            value = state.clientId,
            label = tx("OAuth client ID"),
            maxLength = OAuth2Config.MAX_CLIENT_ID_LENGTH,
            testTag = "provider-oauth-client-id"
        ),
        actions.onClientIdChange
    )
    ProviderOAuthField(
        ProviderOAuthFieldState(
            value = state.scopes,
            label = tx("Scopes (space-separated)"),
            maxLength = OAuth2Config.MAX_SCOPES_LENGTH,
            testTag = "provider-oauth-scopes"
        ),
        actions.onScopesChange
    )
    Text(tx("Redirect URI"), fontSize = 12.sp, color = AriMuted)
    SelectionContainer {
        Text(OAuth2Config.DEFAULT_REDIRECT_URI, fontSize = 13.sp, color = AriInk)
    }
    Text(
        if (state.stateNeedsReentry) tx("Saved OAuth state could not be unlocked. Connect again to replace it.")
        else if (!state.stateJson.isNullOrBlank()) tx("OAuth connected; tokens are stored encrypted on this device.")
        else tx("Not connected. Save and connect to authorize this provider."),
        fontSize = 12.sp,
        color = if (state.stateNeedsReentry) AriAccent else AriInk.copy(alpha = 0.62f)
    )
    OutlinedButton(
        onClick = actions.onConnect,
        enabled = state.canConnect,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("provider-oauth-connect")
    ) { Text(tx("Connect with OAuth"), fontWeight = FontWeight.SemiBold) }
}

@Composable
private fun ProviderLockedConfigMessage(onReplace: () -> Unit) {
    Text(
        "${tx("Saved provider settings could not be unlocked.")} ${tx("Re-enter the provider configuration in AI Providers and save.")}",
        fontSize = 12.sp,
        color = AriAccent
    )
    TextButton(onClick = onReplace) {
        Text(tx("Replace with current provider settings"), color = AriAccent)
    }
}
