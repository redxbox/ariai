package com.ariai.app.data.remote

import com.ariai.app.data.models.ChatMessage
import com.ariai.app.data.models.MessageRole
import com.ariai.app.data.models.Provider
import com.ariai.app.data.models.ProviderType
import com.ariai.app.data.models.TokenUsage
import java.io.IOException
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AIClientToolStreamIntegrationTest {
    private val messages = listOf(
        ChatMessage(chatId = "chat", role = MessageRole.USER, content = "Hello")
    )

    @Test
    fun `text completion and duplicate usage retain their callback order`() = withServer(
        sseResponse(sse(
            """{"choices":[{"delta":{"content":"Hel"}}]}""",
            """{"choices":[{"delta":{"content":"lo"}}],"usage":{"prompt_tokens":3,"completion_tokens":2,"total_tokens":5}}""",
            """{"choices":[],"usage":{"prompt_tokens":3,"completion_tokens":2,"total_tokens":5}}""",
            "[DONE]"
        ))
    ) { provider ->
        val reported = mutableListOf<TokenUsage>()

        val events = collect(provider) { reported += it }

        assertEquals(listOf("Hel", "lo"), events.filterIsInstance<AgentStepStreamEvent.TextDelta>().map { it.text })
        assertEquals(3, events.size)
        val completed = events.filterIsInstance<AgentStepStreamEvent.Completed>().single()
        assertEquals("Hello", completed.step.text)
        assertEquals(TokenUsage(3, 2, 5), completed.step.usage)
        assertEquals(listOf(TokenUsage(3, 2, 5)), reported)
    }

    @Test
    fun `provider error detail keeps precedence and truncation`() = withServer(
        sseResponse(sse("""{"type":"error","error":{"message":"${"x".repeat(600)}"},"message":"top-level"}"""))
    ) { provider ->
        val error = expectIOException { collect(provider) }

        assertEquals("x".repeat(500), error.message)
    }

    @Test
    fun `Anthropic message stop completes after text and usage`() = withServer(
        sseResponse(sse(
            """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"Done"}}""",
            """{"type":"message_delta","usage":{"output_tokens":4}}""",
            """{"type":"message_stop"}"""
        )),
        ProviderType.ANTHROPIC
    ) { provider ->
        val reported = mutableListOf<TokenUsage>()

        val events = collect(provider) { reported += it }

        assertEquals(listOf("Done"), events.filterIsInstance<AgentStepStreamEvent.TextDelta>().map { it.text })
        val completed = events.filterIsInstance<AgentStepStreamEvent.Completed>().single()
        assertEquals("Done", completed.step.text)
        assertEquals(TokenUsage(0, 4, 4), completed.step.usage)
        assertEquals(listOf(TokenUsage(0, 4, 4)), reported)
    }

    @Test
    fun `malformed event is ignored without preventing done completion`() = withServer(
        sseResponse(sse("not-json", "[DONE]"))
    ) { provider ->
        val events = collect(provider)

        assertEquals(1, events.size)
        assertEquals("", (events.single() as AgentStepStreamEvent.Completed).step.text)
    }

    @Test
    fun `unsupported HTTP streaming response keeps its specific exception`() = withServer(
        MockResponse().setResponseCode(405).setBody("streaming disabled")
    ) { provider ->
        val error = expectIOException { collect(provider) }

        assertTrue(error is StreamingNotSupportedException)
        assertEquals("API Error 405: streaming disabled", error.message)
    }

    private suspend fun collect(
        provider: Provider,
        onUsage: (TokenUsage) -> Unit = {}
    ): List<AgentStepStreamEvent> = AIClient().chatCompletionStepStream(
        provider = provider,
        messages = messages,
        modelId = "test-model",
        tools = emptyList(),
        onUsage = onUsage
    ).toList()

    private fun sseResponse(body: String): MockResponse = MockResponse()
        .setHeader("Content-Type", "text/event-stream")
        .setBody(body)

    private fun sse(vararg events: String): String = events.joinToString("") { "data: $it\n\n" }

    private fun withServer(
        response: MockResponse,
        type: ProviderType = ProviderType.OPENAI_COMPATIBLE,
        block: suspend (Provider) -> Unit
    ) {
        val server = MockWebServer()
        server.enqueue(response)
        server.start()
        val provider = Provider(
            name = "Test",
            type = type,
            baseUrl = server.url("/v1").toString().trimEnd('/'),
            apiKey = "test-key"
        )
        try {
            runBlocking { withTimeout(15_000) { block(provider) } }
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
