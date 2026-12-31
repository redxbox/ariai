package com.ariai.app.data.remote

import com.ariai.app.data.models.ProviderType
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AIStreamParsingTest {
    @Test
    fun plainParserReturnsProviderErrorWithoutReportingUsage() {
        val json = JSONObject()
            .put("type", "error")
            .put("error", JSONObject().put("message", "Bad key"))
        var usageReported = false

        val result = parsePlainChatStreamEvent(json.toString(), ProviderType.OPENAI) { usageReported = true }

        assertTrue(result is PlainChatStreamResult.Error)
        assertEquals("Bad key", (result as PlainChatStreamResult.Error).message)
        assertFalse(usageReported)
    }

    @Test
    fun plainParserReportsUsageBeforeRejectingToolCalls() {
        val json = JSONObject()
            .put(
                "choices",
                JSONArray().put(
                    JSONObject().put(
                        "delta",
                        JSONObject().put(
                            "tool_calls",
                            JSONArray().put(JSONObject().put("function", JSONObject().put("name", "lookup")))
                        )
                    )
                )
            )
            .put("usage", JSONObject().put("total_tokens", 5))
        var usageReported = false

        val result = parsePlainChatStreamEvent(json.toString(), ProviderType.OPENAI) { usageReported = true }

        assertTrue(result is PlainChatStreamResult.ToolCall)
        assertTrue(usageReported)
    }

    @Test
    fun plainParserDecodesGeminiTextAndIgnoresMalformedEvents() {
        val json = JSONObject()
            .put(
                "candidates",
                JSONArray().put(
                    JSONObject().put(
                        "content",
                        JSONObject().put("parts", JSONArray().put(JSONObject().put("text", "hello")))
                    )
                )
            )
        var usageReports = 0

        val text = parsePlainChatStreamEvent(json.toString(), ProviderType.GEMINI) { usageReports++ }
        val ignored = parsePlainChatStreamEvent("not-json", ProviderType.GEMINI) { usageReports++ }

        assertTrue(text is PlainChatStreamResult.Text)
        assertEquals("hello", (text as PlainChatStreamResult.Text).text)
        assertTrue(ignored is PlainChatStreamResult.Ignore)
        assertEquals(1, usageReports)
    }
}
