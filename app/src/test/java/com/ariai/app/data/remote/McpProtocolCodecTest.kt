package com.ariai.app.data.remote

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class McpProtocolCodecTest {
    @Test
    fun sseReaderSkipsMismatchedIdsAndJoinsMultilineData() {
        val stream = buildString {
            append("event: message\n")
            append("data: {\"jsonrpc\":\"2.0\",\"id\":99,\"result\":{}}\n\n")
            append(": keep-alive\n\n")
            append("event: message\n")
            append("data: {\"jsonrpc\":\"2.0\",\r\n")
            append("data:  \"id\":7,\"result\":{\"value\":\"ok\"}}\n\n")
        }

        val encoded = McpSseResponseCodec.readSseResponse(stream.byteInputStream(), "7")
        val response = JSONObject(encoded)

        assertEquals(7, response.getInt("id"))
        assertEquals("ok", response.getJSONObject("result").getString("value"))
    }

    @Test
    fun sseReaderRetainsThePerLineLimit() {
        val stream = "data: " + "x".repeat(64 * 1024)

        val failure = runCatching {
            McpSseResponseCodec.readSseResponse(stream.byteInputStream(), "1")
        }.exceptionOrNull()

        assertTrue(failure is IOException)
        assertEquals("MCP SSE response line is too large.", failure?.message)
    }

    @Test
    fun toolResultFormattingRetainsContentOrderAndFallbacks() {
        val content = JSONArray()
            .put(JSONObject().put("type", "text").put("text", "first"))
            .put(JSONObject().put("type", "image"))
            .put(JSONObject().put("type", "unsupported").put("text", "ignored"))
            .put(JSONObject().put("type", "text").put("text", "second"))

        assertEquals(
            "first\n[MCP returned image content not rendered in chat]\nsecond",
            McpProtocolCodec.formatToolResult(JSONObject().put("content", content))
        )
        assertEquals(
            "{\"answer\":42}",
            McpProtocolCodec.formatToolResult(
                JSONObject().put("structuredContent", JSONObject().put("answer", 42))
            )
        )
        assertEquals(
            "MCP tool completed without text content.",
            McpProtocolCodec.formatToolResult(JSONObject())
        )
        assertEquals(
            McpOutputSanitizer.safeToolErrorResult(),
            McpProtocolCodec.formatToolResult(JSONObject().put("isError", true))
        )
    }
}
