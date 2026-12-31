package com.ariai.app.data.remote

import java.io.IOException
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class AIToolStreamErrorsTest {
    @Test
    fun `open error keeps HTTP detail and truncation`() {
        val response = response(400, "fallback", "")
        val body = "x".repeat(600)

        val error = toolChatStreamOpenError(response, body)

        assertFalse(error is StreamingNotSupportedException)
        assertEquals("API Error 400: ${"x".repeat(500)}", error.message)
    }

    @Test
    fun `unsupported open error retains its specific type`() {
        val error = toolChatStreamOpenError(response(405, "fallback", ""), "streaming disabled")

        assertTrue(error is StreamingNotSupportedException)
        assertEquals("API Error 405: streaming disabled", error.message)
    }

    @Test
    fun `failure prefers HTTP details and retains the cause`() {
        val cause = IOException("network")
        val response = response(429, "fallback", "")

        val error = toolChatStreamFailure(cause, response, "slow down")

        assertEquals("API Error 429: slow down", error.message)
        assertSame(cause, error.cause)
    }

    @Test
    fun `transport failure uses body then throwable then fallback`() {
        val cause = IOException("network")

        assertEquals("response detail", toolChatStreamFailure(cause, null, "response detail").message)
        assertEquals("network", toolChatStreamFailure(cause, null, "").message)
        assertEquals("Streaming request failed", toolChatStreamFailure(null, null, "").message)
    }

    @Test
    fun `error body reader uses the bounded response body`() {
        val response = response(500, "fallback", "bounded detail")

        assertEquals("bounded detail", readToolChatStreamErrorBody(response))
    }

    private fun response(code: Int, message: String, body: String): Response =
        Response.Builder()
            .request(Request.Builder().url("https://example.test/").build())
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(message)
            .body(body.toResponseBody("text/plain".toMediaType()))
            .build()
}
