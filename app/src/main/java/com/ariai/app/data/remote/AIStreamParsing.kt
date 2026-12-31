package com.ariai.app.data.remote

import com.ariai.app.data.models.ProviderType
import org.json.JSONObject

internal sealed interface PlainChatStreamResult {
    data class Text(val text: String) : PlainChatStreamResult
    data class Error(val message: String) : PlainChatStreamResult
    object ToolCall : PlainChatStreamResult
    object Ignore : PlainChatStreamResult
}

/** Parses one non-tool chat SSE event while preserving the original callback order. */
internal fun parsePlainChatStreamEvent(
    data: String,
    providerType: ProviderType,
    reportUsage: (JSONObject) -> Unit
): PlainChatStreamResult {
    try {
        val json = JSONObject(data)
        val error = plainChatStreamError(json)
        if (error != null) return PlainChatStreamResult.Error(error)
        reportUsage(json)
        if (hasUnexecutedToolCalls(json, providerType)) return PlainChatStreamResult.ToolCall
        return PlainChatStreamResult.Text(plainChatStreamText(json, providerType))
    } catch (error: Exception) {
        com.ariai.app.util.AppLog.warn(error, "SSE event parse")
        return PlainChatStreamResult.Ignore
    }
}

private fun plainChatStreamError(json: JSONObject): String? {
    if (!isPlainChatStreamError(json)) return null
    return plainChatStreamErrorMessage(json)
}

private fun isPlainChatStreamError(json: JSONObject): Boolean =
    json.optString("type") == "error" || json.has("error")

private fun plainChatStreamErrorMessage(json: JSONObject): String {
    val message = json.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
    return message ?: json.optString("error", "Provider returned an error")
}

private fun plainChatStreamText(json: JSONObject, providerType: ProviderType): String =
    if (providerType == ProviderType.GEMINI) parseGeminiResponseText(json) else parseOpenAIStreamChunk(json)
