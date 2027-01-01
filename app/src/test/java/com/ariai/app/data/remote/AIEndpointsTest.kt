package com.ariai.app.data.remote

import com.ariai.app.data.models.AIModel
import com.ariai.app.data.models.Provider
import com.ariai.app.data.models.ProviderType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class AIEndpointsTest {
    @Test
    fun `Gemini streaming and non-streaming endpoints remain distinct`() {
        val provider = provider(ProviderType.GEMINI, "https://generativelanguage.googleapis.com/v1beta/")

        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.0-flash:streamGenerateContent?alt=sse",
            url(provider, "gemini-2.0-flash")
        )
        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.0-flash:generateContent",
            url(provider, "gemini-2.0-flash", forceNonStream = true)
        )
    }

    @Test
    fun `Gemini rejects missing and path-containing model IDs`() {
        val provider = provider(ProviderType.GEMINI, "https://example.test/v1beta")

        assertThrows(IllegalStateException::class.java) { url(provider, "") }
        assertThrows(IllegalStateException::class.java) { url(provider, "models/gemini") }
    }

    @Test
    fun `Anthropic URL has exactly one version segment`() {
        val versioned = provider(ProviderType.ANTHROPIC, "https://api.anthropic.com/v1/")
        val root = provider(ProviderType.ANTHROPIC, "https://api.anthropic.com/")

        assertEquals("https://api.anthropic.com/v1/messages", url(versioned, "claude"))
        assertEquals("https://api.anthropic.com/v1/messages", url(root, "claude"))
    }

    @Test
    fun `OpenAI compatible endpoint retains chat completions and Responses mode`() {
        val plain = provider(ProviderType.OPENAI_COMPATIBLE, "https://example.test/v1/")
        val responses = plain.copy(
            models = listOf(
                AIModel(
                    id = "reasoning",
                    displayName = "Reasoning",
                    providerId = plain.id,
                    useResponseApi = true
                )
            )
        )

        assertEquals("https://example.test/v1/chat/completions", url(plain, "plain"))
        assertEquals("https://example.test/v1/responses", url(responses, "reasoning"))
    }

    private fun url(provider: Provider, modelId: String = "test-model", forceNonStream: Boolean = false) =
        buildProviderChatUrl(ChatEndpointRequest(provider, modelId, forceNonStream))

    private fun provider(type: ProviderType, baseUrl: String) = Provider(
        id = "provider-1",
        name = "Test",
        type = type,
        baseUrl = baseUrl
    )
}
