package com.ariai.app.data.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class ResponsesStreamParsingTest {
    @Test
    fun `returns only the text delta payload`() {
        val result = parseResponsesStreamEvent(
            """{"type":"response.output_text.delta","delta":"Hello"}"""
        )

        assertEquals(ResponsesStreamResult.Text("Hello"), result)
    }

    @Test
    fun `recognizes both terminal Response API events`() {
        assertSame(
            ResponsesStreamResult.Complete,
            parseResponsesStreamEvent("""{"type":"response.completed"}""")
        )
        assertSame(
            ResponsesStreamResult.Complete,
            parseResponsesStreamEvent("""{"type":"response.incomplete"}""")
        )
    }

    @Test
    fun `keeps provider error precedence and fallback`() {
        assertEquals(
            ResponsesStreamResult.Error("Bad key"),
            parseResponsesStreamEvent("""{"type":"error","error":{"message":"Bad key"},"message":"other"}""")
        )
        assertEquals(
            ResponsesStreamResult.Error("Provider returned an error"),
            parseResponsesStreamEvent("""{"type":"error","message":"other"}""")
        )
    }

    @Test
    fun `ignores malformed blank and unknown events`() {
        assertSame(ResponsesStreamResult.Ignore, parseResponsesStreamEvent("not-json"))
        assertSame(ResponsesStreamResult.Ignore, parseResponsesStreamEvent(""))
        assertSame(
            ResponsesStreamResult.Ignore,
            parseResponsesStreamEvent("""{"type":"response.created"}""")
        )
    }
}
