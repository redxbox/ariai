package com.ariai.app

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.material3.SnackbarHostState
import com.ariai.app.data.models.McpServerItem
import com.ariai.app.data.models.OAuth2Config
import com.ariai.app.data.models.Provider
import com.ariai.app.data.remote.OAuthAuthorizationLauncher
import com.ariai.app.ui.screens.AppViewModel
import com.ariai.app.util.tx
import kotlinx.coroutines.launch

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** Starts OAuth sign-in for providers and MCP servers; owns the snackbar and scope it reports through. */
internal class OAuthActions(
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
