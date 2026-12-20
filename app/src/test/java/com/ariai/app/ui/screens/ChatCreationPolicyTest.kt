package com.ariai.app.ui.screens

import com.ariai.app.data.models.AIModel
import com.ariai.app.data.models.Agent
import com.ariai.app.data.models.Provider
import com.ariai.app.data.models.ProviderType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChatCreationPolicyTest {
    private val firstModel = AIModel("first", "First", "provider-a")
    private val secondModel = AIModel("second", "Second", "provider-a")
    private val providerA = Provider(
        id = "provider-a",
        name = "Provider A",
        type = ProviderType.OPENAI_COMPATIBLE,
        baseUrl = "https://a.example/v1",
        models = listOf(firstModel, secondModel)
    )
    private val providerB = Provider(
        id = "provider-b",
        name = "Provider B",
        type = ProviderType.OPENAI_COMPATIBLE,
        baseUrl = "https://b.example/v1",
        models = listOf(AIModel("other", "Other", "provider-b"))
    )
    private val disabledProvider = providerB.copy(id = "disabled", enabled = false)
    private val agent = Agent(
        id = "agent",
        name = "Researcher",
        systemPrompt = "Help",
        providerId = providerB.id,
        modelId = "other"
    )

    @Test
    fun explicitRequestWinsOverAgentAndDefaults() {
        val selection = select(
            providers = listOf(providerA, providerB),
            agents = listOf(agent),
            request = ChatCreationRequest(
                providerId = providerA.id,
                modelId = secondModel.id,
                agentId = agent.id,
                defaultProviderId = providerB.id,
                defaultModelId = "other"
            )
        )

        assertEquals(agent, selection.agent)
        assertEquals(providerA, selection.provider)
        assertEquals(secondModel, selection.model)
    }

    @Test
    fun agentSelectionIsUsedWhenRequestHasNoProviderOrModel() {
        val selection = select(
            providers = listOf(providerA, providerB),
            agents = listOf(agent),
            request = ChatCreationRequest(
                agentId = agent.id,
                defaultProviderId = providerA.id,
                defaultModelId = firstModel.id
            )
        )

        assertEquals(providerB, selection.provider)
        assertEquals("other", selection.model?.id)
    }

    @Test
    fun defaultsAreUsedWithoutRequestOrAgentSelection() {
        val selection = select(
            providers = listOf(providerA, providerB),
            request = ChatCreationRequest(
                defaultProviderId = providerA.id,
                defaultModelId = secondModel.id
            )
        )

        assertNull(selection.agent)
        assertEquals(providerA, selection.provider)
        assertEquals(secondModel, selection.model)
    }

    @Test
    fun disabledProvidersAreNeverSelected() {
        val selection = select(
            providers = listOf(disabledProvider, providerA),
            request = ChatCreationRequest(
                providerId = disabledProvider.id,
                defaultProviderId = disabledProvider.id
            )
        )

        assertEquals(providerA, selection.provider)
        assertEquals(firstModel, selection.model)
    }

    @Test
    fun unavailableModelFallsBackToFirstModelOfSelectedProvider() {
        val selection = select(
            providers = listOf(providerA),
            request = ChatCreationRequest(
                providerId = providerA.id,
                modelId = "missing",
                defaultModelId = "also-missing"
            )
        )

        assertEquals(firstModel, selection.model)
    }

    @Test
    fun missingRequestedProviderFallsBackToDefaultProvider() {
        val selection = select(
            providers = listOf(providerA, providerB),
            request = ChatCreationRequest(
                providerId = "deleted-provider",
                defaultProviderId = providerB.id,
                defaultModelId = "other"
            )
        )

        assertEquals(providerB, selection.provider)
        assertEquals("other", selection.model?.id)
    }

    @Test
    fun noEnabledProviderProducesEmptySelection() {
        val selection = select(
            providers = listOf(disabledProvider),
            request = ChatCreationRequest()
        )

        assertNull(selection.provider)
        assertNull(selection.model)
    }

    private fun select(
        providers: List<Provider>,
        agents: List<Agent> = emptyList(),
        request: ChatCreationRequest
    ): ChatCreationSelection = selectChatCreation(providers, agents, request)
}
