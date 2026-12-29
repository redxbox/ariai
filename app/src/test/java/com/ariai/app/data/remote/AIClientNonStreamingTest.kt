package com.ariai.app.data.remote

import com.ariai.app.data.models.ChatMessage
import com.ariai.app.data.models.MessageRole
import com.ariai.app.data.models.Provider
import com.ariai.app.data.models.ProviderType
import com.ariai.app.data.models.TokenUsage
import java.io.IOException
import kotlinx.coroutines.flow.single
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Test

class AIClientNonStreamingTest {
    private val messages = listOf(
        ChatMessage(chatId = "chat", role = MessageRole.USER, content = "Hello")
    )
    private val successBody = """
        {"choices":[{"message":{"content":"Hello back"}}],"usage":{"prompt_tokens":3,"completion_tokens":2,"total_tokens":5}}
    """.trimIndent()

    @Test
    fun `agent step parses a successful JSON response`() = withServer(jsonResponse(successBody)) { provider ->
        val step = AIClient().chatCompletionStep(
            provider = provider,
            messages = messages,
            modelId = "test-model",
            systemPrompt = null,
            tools = emptyList()
        )

        assertEquals("Hello back", step.text)
        assertEquals(TokenUsage(3, 2, 5), step.usage)
    }

    @Test
    fun `non streaming chat returns text and reports usage`() = withServer(jsonResponse(successBody)) { provider ->
        var reportedUsage: TokenUsage? = null
        val text = AIClient().chatCompletionStream(
            provider = provider,
            messages = messages,
            modelId = "test-model",
            stream = false,
            onUsage = { reportedUsage = it }
        ).single()

        assertEquals("Hello back", text)
        assertEquals(TokenUsage(3, 2, 5), reportedUsage)
    }

    @Test
    fun `non streaming chat reports usage before a provider error`() = withServer(
        jsonResponse("""{"error":{"message":"Bad key"},"usage":{"total_tokens":5}}""")
    ) { provider ->
        var reportedUsage: TokenUsage? = null
        val error = expectIOException {
            AIClient().chatCompletionStream(
                provider = provider,
                messages = messages,
                modelId = "test-model",
                stream = false,
                onUsage = { reportedUsage = it }
            ).single()
        }

        assertEquals("Bad key", error.message)
        assertEquals(TokenUsage(totalTokens = 5), reportedUsage)
    }

    @Test
    fun `agent step keeps HTTP error details`() = withServer(
        MockResponse().setResponseCode(429).setBody("slow down")
    ) { provider ->
        val error = expectIOException {
            AIClient().chatCompletionStep(
                provider = provider,
                messages = messages,
                modelId = "test-model",
                systemPrompt = null,
                tools = emptyList()
            )
        }

        assertEquals("API Error 429: slow down", error.message)
    }

    @Test
    fun `non streaming chat rejects an empty HTTP body`() = withServer(jsonResponse("")) { provider ->
        val error = expectIOException {
            AIClient().chatCompletionStream(
                provider = provider,
                messages = messages,
                modelId = "test-model",
                stream = false
            ).single()
        }

        assertEquals("Empty response from API", error.message)
    }

    @Test
    fun `non streaming chat rejects a response without text`() = withServer(
        jsonResponse("""{"choices":[{"message":{"content":""}}]}""")
    ) { provider ->
        val error = expectIOException {
            AIClient().chatCompletionStream(
                provider = provider,
                messages = messages,
                modelId = "test-model",
                stream = false
            ).single()
        }

        assertEquals("The provider returned no text response", error.message)
    }

    private fun jsonResponse(body: String): MockResponse = MockResponse()
        .setHeader("Content-Type", "application/json")
        .setBody(body)

    private fun withServer(response: MockResponse, block: suspend (Provider) -> Unit) {
        val server = MockWebServer()
        server.enqueue(response)
        server.start()
        val provider = Provider(
            name = "Test",
            type = ProviderType.OPENAI_COMPATIBLE,
            baseUrl = server.url("/v1").toString().trimEnd('/'),
            apiKey = "test-key"
        )
        try {
            runBlocking { block(provider) }
        } finally {
            server.shutdown()
        }
    }

    private suspend fun expectIOException(block: suspend () -> Unit): IOException {
        try {
            block()
        } catch (error: IOException) {
            return error
        }
        throw AssertionError("Expected IOException")
    }
}
