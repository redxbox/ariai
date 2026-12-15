package com.ariai.app.data.remote

import com.ariai.app.data.models.ChatMessage
import com.ariai.app.data.models.MessageRole
import com.ariai.app.data.models.Provider
import com.ariai.app.data.models.ProviderType
import com.ariai.app.data.models.ReasoningLevel
import org.json.JSONArray
import org.json.JSONObject

/**
 * OpenAI Response API (`POST {base}/responses`). Used only when the model has the switch on.
 * This mode sends text and images. Custom function tools are not sent in this mode yet.
 */
internal fun isResponsesMode(provider: Provider, modelId: String): Boolean =
    (provider.type == ProviderType.OPENAI || provider.type == ProviderType.OPENAI_COMPATIBLE) &&
        provider.models.firstOrNull { it.id == modelId }?.useResponseApi == true

/** Per-request settings for one Response API call. */
internal data class ResponsesRequestOptions(
    val modelId: String,
    val systemPrompt: String?,
    val temperature: Float,
    val topP: Float,
    val reasoning: ReasoningLevel,
    val stream: Boolean
)

internal fun buildResponsesBody(
    provider: Provider,
    messages: List<ChatMessage>,
    options: ResponsesRequestOptions
): JSONObject {
    val body = JSONObject()
        .put("model", options.modelId)
        .put("input", responsesInput(messages))
        .put("stream", options.stream)
        .put("store", false)
    if (!options.systemPrompt.isNullOrBlank()) body.put("instructions", options.systemPrompt)
    applySamplingOrReasoning(body, provider, options)
    return body
}

/** Converts chat history to Response API input items. System and tool messages are not sent here. */
private fun responsesInput(messages: List<ChatMessage>): JSONArray {
    val input = JSONArray()
    messages.forEach { message ->
        when (message.role) {
            MessageRole.SYSTEM, MessageRole.TOOL -> Unit
            MessageRole.ASSISTANT -> {
                val text = message.promptText()
                if (text.isNotBlank()) input.put(JSONObject().put("role", "assistant").put("content", text))
            }
            else -> {
                val parts = userContentParts(message)
                if (parts.length() > 0) input.put(JSONObject().put("role", "user").put("content", parts))
            }
        }
    }
    return input
}

/** Text and image parts of one user message. */
private fun userContentParts(message: ChatMessage): JSONArray {
    val parts = JSONArray()
    val text = message.promptText()
    if (text.isNotBlank()) parts.put(JSONObject().put("type", "input_text").put("text", text))
    message.imageParts().forEach { image ->
        parts.put(
            JSONObject()
                .put("type", "input_image")
                .put("image_url", "data:${image.mimeType};base64,${image.base64Data.orEmpty()}")
        )
    }
    return parts
}

/** Reasoning models reject sampling settings, so temperature and top_p are sent only without an effort level. */
private fun applySamplingOrReasoning(body: JSONObject, provider: Provider, options: ResponsesRequestOptions) {
    val supportsReasoning = provider.models.firstOrNull { it.id == options.modelId }?.supportsReasoning != false
    val effort = if (supportsReasoning) options.reasoning.effort else null
    if (effort != null) {
        body.put("reasoning", JSONObject().put("effort", effort))
    } else {
        body.put("temperature", options.temperature.coerceIn(0f, 2f).toDouble())
        body.put("top_p", options.topP.coerceIn(0f, 1f).toDouble())
    }
}

/** Text from a non-streaming Response API object. */
internal fun parseResponsesText(json: JSONObject): String {
    json.optString("output_text").takeIf { it.isNotBlank() }?.let { return it }
    val output = json.optJSONArray("output") ?: return ""
    return buildString {
        for (i in 0 until output.length()) {
            val item = output.optJSONObject(i) ?: continue
            if (item.optString("type") == "message") appendOutputText(item)
        }
    }
}

private fun StringBuilder.appendOutputText(item: JSONObject) {
    val content = item.optJSONArray("content") ?: return
    for (j in 0 until content.length()) {
        val part = content.optJSONObject(j) ?: continue
        if (part.optString("type") == "output_text") append(part.optString("text"))
    }
}
