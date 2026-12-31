package com.ariai.app.data.remote

import com.ariai.app.data.models.ProviderType
import com.ariai.app.data.models.TokenUsage
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AIToolStreamParsingTest {
    @Test
    fun toolParserReturnsErrorBeforeConsumingOrReportingUsage() {
        val accumulator = AgentStepStreamAccumulator(ProviderType.OPENAI)
        var usageReports = 0
        val parser = ToolChatStreamParser(accumulator) { usageReports++ }

        val result = parser.parse("""{"type":"error","error":{"message":"Bad key"}}""", "error")

        assertTrue(result is ToolChatStreamResult.Error)
        assertEquals("Bad key", (result as ToolChatStreamResult.Error).message)
        assertEquals(0, usageReports)
        assertEquals("", accumulator.finish().text)
    }

    @Test
    fun toolParserConsumesTextAndReportsUpdatedUsage() {
        val accumulator = AgentStepStreamAccumulator(ProviderType.OPENAI)
        var reportedUsage: TokenUsage? = null
        val parser = ToolChatStreamParser(accumulator) { reportedUsage = accumulator.usage }
        val json = """{"choices":[{"delta":{"content":"Hello"}}],"usage":{"prompt_tokens":3,"completion_tokens":2,"total_tokens":5}}"""

        val result = parser.parse(json, null)

        assertTrue(result is ToolChatStreamResult.Event)
        assertEquals("Hello", (result as ToolChatStreamResult.Event).text)
        assertEquals(TokenUsage(3, 2, 5), reportedUsage)
    }

    @Test
    fun toolCompletionIsLimitedToAnthropicMessageStop() {
        val stop = JSONObject().put("type", "message_stop")

        assertTrue(isToolChatStreamCompletion(stop, null, ProviderType.ANTHROPIC))
        assertTrue(isToolChatStreamCompletion(JSONObject(), "message_stop", ProviderType.ANTHROPIC))
        assertFalse(isToolChatStreamCompletion(stop, null, ProviderType.OPENAI))
        assertFalse(isToolChatStreamCompletion(JSONObject(), null, ProviderType.ANTHROPIC))
    }
}
