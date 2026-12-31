package com.ariai.app.data.remote

import com.ariai.app.data.models.ProviderType
import com.ariai.app.data.models.TokenUsage
import com.ariai.app.util.AppLog
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.channels.ProducerScope
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener

internal data class ToolChatStreamContext(
    val providerType: ProviderType,
    val producer: ProducerScope<AgentStepStreamEvent>,
    val onUsage: (TokenUsage) -> Unit
)

/** Owns the state and transport callbacks for one tool-enabled SSE request. */
internal class ToolChatStreamListener(context: ToolChatStreamContext) : EventSourceListener() {
    private val providerType = context.providerType
    private val producer = context.producer
    private val onUsage = context.onUsage
    private val accumulator = AgentStepStreamAccumulator(providerType)
    private val finished = AtomicBoolean(false)
    private val lastReportedUsage = AtomicReference<TokenUsage?>(null)
    private val eventParser = ToolChatStreamParser(accumulator) { reportUsage() }

    override fun onOpen(eventSource: EventSource, response: Response) {
        if (response.isSuccessful) return
        val body = readToolChatStreamErrorBody(response)
        val message = "API Error ${response.code}: ${body.ifBlank { response.message }.take(500)}"
        val error = if (isUnsupportedToolChatStreamResponse(response.code, body)) {
            StreamingNotSupportedException(message)
        } else {
            IOException(message)
        }
        fail(error)
        eventSource.cancel()
    }

    override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
        if (data.trim() == "[DONE]") {
            complete()
            eventSource.cancel()
            return
        }
        if (data.isBlank()) return
        try {
            when (val event = eventParser.parse(data, type)) {
                is ToolChatStreamResult.Error -> {
                    fail(IOException(event.message))
                    eventSource.cancel()
                }
                is ToolChatStreamResult.Event -> {
                    sendText(eventSource, event.text)
                    if (isToolChatStreamCompletion(event.json, type, providerType)) {
                        complete()
                        eventSource.cancel()
                    }
                }
            }
        } catch (error: Exception) {
            if (error is IOException) {
                fail(error)
                eventSource.cancel()
            } else {
                AppLog.warn(error, "tool SSE event parse")
            }
        }
    }

    override fun onClosed(eventSource: EventSource) {
        complete()
    }

    override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
        val responseBody = readToolChatStreamErrorBody(response)
        val error = toolChatStreamFailure(t, response, responseBody)
        response?.close()
        fail(error)
    }

    private fun reportUsage() {
        val usage = accumulator.usage ?: return
        if (lastReportedUsage.getAndSet(usage) != usage) {
            runCatching { onUsage(usage) }
                .onFailure { AppLog.warn(it, "report streamed tool usage") }
        }
    }

    private fun complete() {
        if (!finished.compareAndSet(false, true)) return
        reportUsage()
        producer.trySend(AgentStepStreamEvent.Completed(accumulator.finish()))
        producer.close()
    }

    private fun fail(error: IOException) {
        if (!finished.compareAndSet(false, true)) return
        producer.close(error)
    }

    private fun sendText(eventSource: EventSource, text: String) {
        if (text.isEmpty()) return
        val result = producer.trySend(AgentStepStreamEvent.TextDelta(text))
        if (result.isFailure) eventSource.cancel()
    }
}

internal fun isUnsupportedToolChatStreamResponse(statusCode: Int, body: String): Boolean {
    if (statusCode in setOf(404, 405, 406, 415, 501)) return true
    if (statusCode != 400) return false
    val detail = body.lowercase()
    return "stream" in detail || "sse" in detail || "event-stream" in detail
}

private fun readToolChatStreamErrorBody(response: Response?): String = runCatching {
    response?.body?.readUtf8AtMost(HttpBodyLimits.ERROR_BYTES).orEmpty()
}.getOrDefault("")

private fun toolChatStreamFailure(t: Throwable?, response: Response?, responseBody: String): IOException {
    if (response != null && !response.isSuccessful) {
        val message = "API Error ${response.code}: ${responseBody.ifBlank { response.message }.take(500)}"
        return if (isUnsupportedToolChatStreamResponse(response.code, responseBody)) {
            StreamingNotSupportedException(message, t)
        } else {
            IOException(message, t)
        }
    }
    return IOException(responseBody.takeIf { it.isNotBlank() } ?: t?.message ?: "Streaming request failed", t)
}
