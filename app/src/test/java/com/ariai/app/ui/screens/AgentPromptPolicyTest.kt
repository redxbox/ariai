package com.ariai.app.ui.screens

import com.ariai.app.data.models.AIModel
import com.ariai.app.data.models.Agent
import com.ariai.app.data.models.Chat
import com.ariai.app.data.models.Provider
import com.ariai.app.util.tx
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AgentPromptPolicyTest {
    @Test
    fun `agent prompt receives model display name and custom variables`() {
        val chat = Chat(providerId = "provider", modelId = "model", agentId = "agent")
        val agent = Agent(
            id = "agent",
            name = "Agent",
            systemPrompt = "Model: {model}; Custom: {custom}",
            promptVariables = mapOf("custom" to "value")
        )

        val result = resolveAgentSystemPrompt(chat, listOf(agent), listOf(provider))

        assertEquals("Model: Display model; Custom: value", result)
    }

    @Test
    fun `missing chat or agent leaves the system prompt unresolved`() {
        val agent = Agent(id = "agent", name = "Agent", systemPrompt = "Prompt")

        assertNull(resolveAgentSystemPrompt(null, listOf(agent), listOf(provider)))
        assertNull(resolveAgentSystemPrompt(Chat(agentId = "missing"), listOf(agent), listOf(provider)))
    }

    @Test
    fun `model name falls back to id and then localized AI label`() {
        assertEquals("model", promptModelName(Chat(providerId = "missing", modelId = "model"), listOf(provider)))
        assertEquals(tx("AI"), promptModelName(Chat(), emptyList()))
    }

    private val provider = Provider(
        id = "provider",
        name = "Provider",
        baseUrl = "https://api.example.test/v1",
        models = listOf(
            AIModel(id = "model", displayName = "Display model", providerId = "provider")
        )
    )
}
