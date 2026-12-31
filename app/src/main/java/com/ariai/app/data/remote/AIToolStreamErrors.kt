package com.ariai.app.data.remote

import java.io.IOException
import okhttp3.Response

internal fun readToolChatStreamErrorBody(response: Response?): String = runCatching {
    response?.body?.readUtf8AtMost(HttpBodyLimits.ERROR_BYTES).orEmpty()
}.getOrDefault("")

internal fun toolChatStreamOpenError(response: Response, body: String): IOException {
    val message = toolChatStreamHttpMessage(response.code, body.ifBlank { response.message })
    return if (isUnsupportedToolChatStreamResponse(response.code, body)) {
        StreamingNotSupportedException(message)
    } else {
        IOException(message)
    }
}

internal fun toolChatStreamFailure(t: Throwable?, response: Response?, responseBody: String): IOException {
    if (response != null && !response.isSuccessful) {
        val message = toolChatStreamHttpMessage(response.code, responseBody.ifBlank { response.message })
        return if (isUnsupportedToolChatStreamResponse(response.code, responseBody)) {
            StreamingNotSupportedException(message, t)
        } else {
            IOException(message, t)
        }
    }
    return IOException(responseBody.takeIf { it.isNotBlank() } ?: t?.message ?: "Streaming request failed", t)
}

internal fun isUnsupportedToolChatStreamResponse(statusCode: Int, body: String): Boolean {
    if (statusCode in setOf(404, 405, 406, 415, 501)) return true
    if (statusCode != 400) return false
    val detail = body.lowercase()
    return "stream" in detail || "sse" in detail || "event-stream" in detail
}

private fun toolChatStreamHttpMessage(statusCode: Int, detail: String): String =
    "API Error $statusCode: ${detail.take(500)}"
