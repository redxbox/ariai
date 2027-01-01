package com.ariai.app.data.remote

import com.ariai.app.data.models.Provider
import com.ariai.app.data.models.ProviderAuthType
import com.ariai.app.data.models.ProviderType
import com.ariai.app.util.tx
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ProviderRequestPolicyTest {
    @Test
    fun `configuration reentry takes precedence over other credential state`() {
        val error = errorFor(
            provider(
                providerConfigNeedsReentry = true,
                apiKeyNeedsReentry = true,
                oauthStateNeedsReentry = true
            )
        )

        assertEquals(
            "${tx("Saved provider settings could not be unlocked.")} " +
                tx("Re-enter the provider configuration in AI Providers and save."),
            error.message
        )
    }

    @Test
    fun `blank locked API key requires reentry except for Ollama`() {
        val error = errorFor(provider(apiKeyNeedsReentry = true))

        assertEquals(
            "${tx("The saved API key could not be unlocked.")} " +
                tx("Re-enter it in AI Providers and save."),
            error.message
        )
        validateProviderRequestState(
            provider(type = ProviderType.OLLAMA, apiKeyNeedsReentry = true)
        )
    }

    @Test
    fun `a replacement API key clears the reentry requirement`() {
        validateProviderRequestState(provider(apiKey = "replacement", apiKeyNeedsReentry = true))
    }

    @Test
    fun `OAuth reentry applies only to OAuth providers`() {
        val oauth = provider(authType = ProviderAuthType.OAUTH2, oauthStateNeedsReentry = true)
        val error = errorFor(oauth)

        assertEquals(tx("Reconnect this provider; its saved OAuth state could not be unlocked."), error.message)
        validateProviderRequestState(provider(oauthStateNeedsReentry = true))
    }

    @Test
    fun `usable credential state is accepted`() {
        validateProviderRequestState(provider(apiKey = "key"))
    }

    private fun errorFor(provider: Provider): IOException =
        assertThrows(IOException::class.java) { validateProviderRequestState(provider) }

    private fun provider(
        type: ProviderType = ProviderType.OPENAI_COMPATIBLE,
        authType: ProviderAuthType = ProviderAuthType.API_KEY,
        apiKey: String = "",
        apiKeyNeedsReentry: Boolean = false,
        providerConfigNeedsReentry: Boolean = false,
        oauthStateNeedsReentry: Boolean = false
    ) = Provider(
        name = "Test provider",
        type = type,
        baseUrl = "https://api.example.test/v1",
        authType = authType,
        apiKey = apiKey,
        apiKeyNeedsReentry = apiKeyNeedsReentry,
        providerConfigNeedsReentry = providerConfigNeedsReentry,
        oauthStateNeedsReentry = oauthStateNeedsReentry
    )
}
