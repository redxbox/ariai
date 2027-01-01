package com.ariai.app.ui.screens

import com.ariai.app.data.models.Agent
import com.ariai.app.data.models.Chat
import com.ariai.app.data.models.Provider
import com.ariai.app.util.tx

/** Resolves the selected agent prompt with the same chat and provider state used by the view model. */
internal fun resolveAgentSystemPrompt(
    chat: Chat?,
    agents: List<Agent>,
    providers: List<Provider>
): String? {
    val currentChat = chat ?: return null
    val agent = currentChat.agentId?.let { id -> agents.find { it.id == id } } ?: return null
    return resolvePromptVariables(
        agent.systemPrompt,
        agent,
        currentChat,
        promptModelName(currentChat, providers)
    )
}

/** Display name of the chat's model, used for the model prompt variable. */
internal fun promptModelName(chat: Chat, providers: List<Provider>): String {
    return providers.firstOrNull { it.id == chat.providerId }
        ?.models?.firstOrNull { it.id == chat.modelId }?.displayName
        ?: chat.modelId
        ?: tx("AI")
}
