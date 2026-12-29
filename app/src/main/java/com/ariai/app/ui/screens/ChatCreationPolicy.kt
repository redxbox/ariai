package com.ariai.app.ui.screens

import com.ariai.app.data.models.AIModel
import com.ariai.app.data.models.Agent
import com.ariai.app.data.models.Chat
import com.ariai.app.data.models.Provider

/** Requested and default values used to initialize a chat. */
internal data class ChatCreationRequest(
    val providerId: String? = null,
    val modelId: String? = null,
    val agentId: String? = null,
    val defaultProviderId: String? = null,
    val defaultModelId: String? = null
)

/** Provider and model selected for a new chat, before any repository or navigation work starts. */
internal data class ChatCreationSelection(
    val agent: Agent?,
    val provider: Provider?,
    val model: AIModel?
)

/**
 * Resolves a new chat's selection without changing it.
 *
 * Explicit request values win over agent values, which win over defaults. Only enabled providers
 * are candidates. An unavailable requested/default model falls back to the provider's first model,
 * preserving the existing createNewChat behavior.
 */
internal fun selectChatCreation(
    providers: List<Provider>,
    agents: List<Agent>,
    request: ChatCreationRequest
): ChatCreationSelection {
    val selectedAgent = request.agentId?.let { requested -> agents.firstOrNull { it.id == requested } }
    val requestedProviderId = request.providerId ?: selectedAgent?.providerId
    val requestedModelId = request.modelId ?: selectedAgent?.modelId
    val availableProviders = providers.filter { it.enabled }
    val selectedProvider = requestedProviderId?.let { requested ->
        availableProviders.firstOrNull { it.id == requested }
    } ?: request.defaultProviderId?.let { requested ->
        availableProviders.firstOrNull { it.id == requested }
    } ?: availableProviders.firstOrNull()
    val selectedModel = selectedProvider?.models?.firstOrNull { it.id == requestedModelId }
        ?: selectedProvider?.models?.firstOrNull { it.id == request.defaultModelId }
        ?: selectedProvider?.models?.firstOrNull()
    return ChatCreationSelection(selectedAgent, selectedProvider, selectedModel)
}

/** Builds the initial row without performing navigation, persistence, or other side effects. */
internal fun buildChatCreation(
    id: String,
    selection: ChatCreationSelection,
    requestedAgentId: String?
): Chat {
    val selectedAgent = selection.agent
    return Chat(
        id = id,
        title = selectedAgent?.name?.takeIf { it.isNotBlank() } ?: "New Chat",
        providerId = selection.provider?.id,
        modelId = selection.model?.id,
        agentId = requestedAgentId,
        temperature = selectedAgent?.temperature ?: 0.7f,
        topP = selectedAgent?.topP ?: 1.0f
    )
}
