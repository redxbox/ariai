package com.ariai.app.data.remote

import com.ariai.app.data.models.ProviderType
import java.io.IOException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class AINonStreamingResponseParsingTest {
    @Test
    fun `shared parser omits Gemini thought parts`() {
        val json = JSONObject(
            """{"candidates":[{"content":{"parts":[{"text":"hidden","thought":true},{"text":"Visible"}]}}]}"""
        )

        assertEquals("Visible", parseNonStreamingResponse(json, ProviderType.GEMINI))
    }

    @Test
    fun `shared parser concatenates Anthropic text blocks`() {
        val json = JSONObject(
            """{"content":[{"type":"text","text":"First "},{"type":"text","text":"second"}]}"""
        )

        assertEquals("First second", parseNonStreamingResponse(json, ProviderType.ANTHROPIC))
    }

    @Test
    fun `shared parser rejects an unexecuted tool call`() {
        val json = JSONObject(
            """{"choices":[{"message":{"content":"","tool_calls":[{"function":{"name":"lookup","arguments":"{}"}}]}}]}"""
        )

        val error = assertThrows(IOException::class.java) {
            parseNonStreamingResponse(json, ProviderType.OPENAI_COMPATIBLE)
        }
        assertEquals(
            "The provider requested a tool call that AriAi cannot execute yet. Disable custom tools or use built-in search.",
            error.message
        )
    }
}
