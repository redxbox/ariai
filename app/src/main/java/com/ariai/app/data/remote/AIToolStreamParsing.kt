package com.ariai.app.data.remote

import com.ariai.app.data.models.ProviderType
import org.json.JSONObject

internal sealed interface ToolChatStreamResult {
    data class Event(val json: JSONObject, val text: String) : ToolChatStreamResult
    data class Error(val message: String) : ToolChatStreamResult
}

/** Consumes one tool-enabled SSE event; transport side effects remain in the listener. */
internal class ToolChatStreamParser(
    private val accumulator: AgentStepStreamAccumulator,
    private val reportUsage: () -> Unit
) {
    fun parse(data: String, eventType: String?): ToolChatStreamResult {
        val json = JSONObject(data)
        val error = toolChatStreamError(json, eventType)
        if (error != null) return ToolChatStreamResult.Error(error.take(500))
        val text = accumulator.consume(json, eventType)
        reportUsage()
        return ToolChatStreamResult.Event(json, text)
    }
}

internal fun isToolChatStreamCompletion(
    json: JSONObject,
    eventType: String?,
    providerType: ProviderType
): Boolean {
    if (providerType != ProviderType.ANTHROPIC) return false
    if (eventType == "message_stop") return true
    return json.optString("type") == "message_stop"
}

private fun toolChatStreamError(json: JSONObject, eventType: String?): String? {
    if (!isToolChatStreamError(json, eventType)) return null
    return toolChatStreamErrorMessage(json)
}

private fun isToolChatStreamError(json: JSONObject, eventType: String?): Boolean {
    if (eventType == "error") return true
    if (json.optString("type") == "error") return true
    return json.has("error")
}

private fun toolChatStreamErrorMessage(json: JSONObject): String {
    val nested = json.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
    if (nested != null) return nested
    val message = json.optString("message").takeIf { it.isNotBlank() }
    if (message != null) return message
    return json.optString("error", "Provider returned an error")
}
