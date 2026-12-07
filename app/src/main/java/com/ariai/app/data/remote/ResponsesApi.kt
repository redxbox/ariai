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

internal fun buildResponsesBody(
    provider: Provider,
    messages: List<ChatMessage>,
    modelId: String,
    systemPrompt: String?,
    temperature: Float,
    topP: Float,
    reasoning: ReasoningLevel,
    stream: Boolean
): JSONObject {
    val input = JSONArray()
    messages.forEach { message ->
        when (message.role) {
            MessageRole.SYSTEM, MessageRole.TOOL -> Unit
            MessageRole.ASSISTANT -> {
                val text = message.promptText()
                if (text.isNotBlank()) input.put(JSONObject().put("role", "assistant").put("content", text))
            }
            else -> {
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
                if (parts.length() > 0) input.put(JSONObject().put("role", "user").put("content", parts))
            }
        }
    }
    val supportsReasoning = provider.models.firstOrNull { it.id == modelId }?.supportsReasoning != false
    val effort = if (supportsReasoning) reasoning.effort else null
    val body = JSONObject()
        .put("model", modelId)
        .put("input", input)
        .put("stream", stream)
        .put("store", false)
    if (!systemPrompt.isNullOrBlank()) body.put("instructions", systemPrompt)
    if (effort != null) {
        body.put("reasoning", JSONObject().put("effort", effort))
    } else {
        // Reasoning models reject sampling settings, so they are sent only without an effort level.
        body.put("temperature", temperature.coerceIn(0f, 2f).toDouble())
        body.put("top_p", topP.coerceIn(0f, 1f).toDouble())
    }
    return body
}

/** Text from a non-streaming Response API object. */
internal fun parseResponsesText(json: JSONObject): String {
    json.optString("output_text").takeIf { it.isNotBlank() }?.let { return it }
    val output = json.optJSONArray("output") ?: return ""
    return buildString {
        for (i in 0 until output.length()) {
            val item = output.optJSONObject(i) ?: continue
            if (item.optString("type") != "message") continue
            val content = item.optJSONArray("content") ?: continue
            for (j in 0 until content.length()) {
                val part = content.optJSONObject(j) ?: continue
                if (part.optString("type") == "output_text") append(part.optString("text"))
            }
        }
    }
}
