package com.ariai.app.data.remote

import com.ariai.app.data.models.ChatMessage
import com.ariai.app.data.models.MessageRole
import com.ariai.app.data.models.Provider
import com.ariai.app.util.tx
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

private const val PROBE_TIMEOUT_MS = 30_000L
private const val PROBE_CHAT_ID = "connection-probe"

private class ProbeFailure(message: String) : Exception(message)

/**
 * Runs three real requests against one model, like a manual provider check:
 * a normal reply, a streamed reply, and a forced tool call.
 * Each step reports its own result so a provider that streams but cannot call tools is visible.
 */
suspend fun probeProviderCapabilities(client: AIClient, provider: Provider, modelId: String): List<ProbeStep> {
    fun userMessage(text: String) = listOf(
        ChatMessage(chatId = PROBE_CHAT_ID, role = MessageRole.USER, content = text)
    )
    val replyLabel = tx("Non-streaming")
    val streamLabel = tx("Streaming")
    val toolLabel = tx("Tool call")

    val plain = probeStep(replyLabel) {
        val step = client.chatCompletionStep(
            provider, userMessage("Reply with the single word OK."), modelId, null, emptyList()
        )
        if (step.text.isBlank()) throw ProbeFailure(tx("Empty answer"))
        tx("Answer received")
    }

    val streamed = probeStep(streamLabel) {
        var parts = 0
        client.chatCompletionStream(provider, userMessage("Reply with the single word OK."), modelId).collect { chunk ->
            if (chunk.isNotEmpty()) parts++
        }
        if (parts == 0) throw ProbeFailure(tx("No streamed text received"))
        tx("Streamed text received")
    }

    val probeTool = ChatFunctionTool(
        name = "ariai_probe",
        description = "Connection test. Call this tool once with no arguments.",
        parameters = JSONObject().put("type", "object").put("properties", JSONObject()),
        progressLabel = "ariai_probe",
        timeoutMs = PROBE_TIMEOUT_MS
    ) { "ok" }
    val tool = probeStep(toolLabel) {
        val step = client.chatCompletionStep(
            provider, userMessage("Call the ariai_probe tool now."), modelId, null, listOf(probeTool)
        )
        if (step.toolCalls.isEmpty()) throw ProbeFailure(tx("The model did not call the test tool"))
        tx("Tool call received")
    }
    return listOf(plain, streamed, tool)
}

private suspend fun probeStep(label: String, block: suspend () -> String): ProbeStep = try {
    val detail = withTimeoutOrNull(PROBE_TIMEOUT_MS) { block() }
    if (detail == null) {
        ProbeStep(label, false, tx("No answer within 30 seconds"))
    } else {
        ProbeStep(label, true, detail)
    }
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (e: ProbeFailure) {
    ProbeStep(label, false, e.message.orEmpty())
} catch (e: Exception) {
    ProbeStep(label, false, tx(ErrorMapper.map(e).messageKey))
}
