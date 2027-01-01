package com.ariai.app.data.remote

import com.ariai.app.data.models.Provider
import com.ariai.app.data.models.ProviderType

/** Inputs for one provider-specific chat endpoint. */
internal data class ChatEndpointRequest(
    val provider: Provider,
    val modelId: String = "",
    val forceNonStream: Boolean = false
)

/** Builds the same provider endpoint while keeping URL dialects out of the client body. */
internal fun buildProviderChatUrl(request: ChatEndpointRequest): String {
    return when (request.provider.type) {
        ProviderType.GEMINI -> geminiChatUrl(request)
        ProviderType.ANTHROPIC -> anthropicChatUrl(request)
        else -> openAiChatUrl(request)
    }
}

private fun geminiChatUrl(request: ChatEndpointRequest): String {
    val base = request.provider.baseUrl.trimEnd('/')
    val model = request.modelId.takeIf { it.isNotBlank() && !it.contains("/") }
        ?: throw IllegalStateException("No Gemini model is selected")
    if (request.forceNonStream) return "$base/models/$model:generateContent"
    return "$base/models/$model:streamGenerateContent?alt=sse"
}

private fun anthropicChatUrl(request: ChatEndpointRequest): String {
    val base = request.provider.baseUrl.trimEnd('/')
    return "${base.removeSuffix("/v1")}/v1/messages"
}

private fun openAiChatUrl(request: ChatEndpointRequest): String {
    val base = request.provider.baseUrl.trimEnd('/')
    if (isResponsesMode(request.provider, request.modelId)) return "$base/responses"
    return "$base/chat/completions"
}
