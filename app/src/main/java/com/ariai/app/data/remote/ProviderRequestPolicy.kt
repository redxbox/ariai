package com.ariai.app.data.remote

import com.ariai.app.data.models.Provider
import com.ariai.app.data.models.ProviderAuthType
import com.ariai.app.data.models.ProviderType
import com.ariai.app.util.tx
import java.io.IOException

/** Rejects saved credential state that must be re-entered before a request can be authenticated. */
internal fun validateProviderRequestState(provider: Provider) {
    validateProviderConfiguration(provider)
    validateProviderApiKey(provider)
    validateProviderOAuthState(provider)
}

private fun validateProviderConfiguration(provider: Provider) {
    if (provider.providerConfigNeedsReentry) {
        throw IOException(
            "${tx("Saved provider settings could not be unlocked.")} " +
                tx("Re-enter the provider configuration in AI Providers and save.")
        )
    }
}

private fun validateProviderApiKey(provider: Provider) {
    if (!provider.needsApiKeyReentry()) return
    throw IOException(
        "${tx("The saved API key could not be unlocked.")} " +
            tx("Re-enter it in AI Providers and save.")
    )
}

private fun Provider.needsApiKeyReentry(): Boolean {
    if (authType != ProviderAuthType.API_KEY) return false
    if (!apiKeyNeedsReentry) return false
    if (apiKey.isNotBlank()) return false
    return type != ProviderType.OLLAMA
}

private fun validateProviderOAuthState(provider: Provider) {
    if (provider.authType == ProviderAuthType.OAUTH2 && provider.oauthStateNeedsReentry) {
        throw IOException(tx("Reconnect this provider; its saved OAuth state could not be unlocked."))
    }
}
