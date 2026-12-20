package com.ariai.app.ui.screens

import com.ariai.app.data.models.AIModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderModelMergeTest {
    @Test
    fun manualCapabilitiesSurviveRefreshWhenApiOmitsThem() {
        val manual = AIModel(
            id = "image-model",
            displayName = "My image model",
            providerId = "provider",
            supportsVision = false,
            supportsImageGen = true,
            isCustom = true,
            outputsText = false
        )
        val apiModel = AIModel(
            id = "image-model",
            displayName = "image-model",
            providerId = "provider",
            supportsVision = false,
            supportsImageGen = false,
            outputsText = true
        )

        val merged = mergeFetched(listOf(manual), listOf(apiModel))

        assertEquals(1, merged.size)
        assertEquals("My image model", merged.single().displayName)
        assertTrue(merged.single().supportsImageGen)
        assertFalse(merged.single().supportsVision)
        assertFalse(merged.single().outputsText)
        assertTrue(merged.single().isCustom)
    }

    @Test
    fun userSettingsSurviveEveryRefreshBranch() {
        val base = AIModel(
            id = "provider-model",
            displayName = "Current name",
            providerId = "provider",
            builtInTools = listOf("google_search"),
            headers = mapOf("x-model" to "custom"),
            customBody = "{\"temperature\":0.2}",
            enabled = false,
            supportsReasoning = false,
            useResponseApi = true,
            includeHistoryReasoning = true
        )
        val fresh = AIModel(id = "provider-model", displayName = "Fresh name", providerId = "provider")
        val currentModels = listOf(
            base,
            base.copy(isCustom = true),
            base.copy(capabilityOverridden = true)
        )

        currentModels.forEach { current ->
            val merged = mergeFetched(listOf(current), listOf(fresh)).single()
            assertEquals(current.builtInTools, merged.builtInTools)
            assertEquals(current.headers, merged.headers)
            assertEquals(current.customBody, merged.customBody)
            assertEquals(current.enabled, merged.enabled)
            assertEquals(current.supportsReasoning, merged.supportsReasoning)
            assertEquals(current.useResponseApi, merged.useResponseApi)
            assertEquals(current.includeHistoryReasoning, merged.includeHistoryReasoning)
        }
    }

    @Test
    fun customModelsMissingFromFetchAreRetained() {
        val custom = AIModel(id = "custom", displayName = "Custom", providerId = "provider", isCustom = true)
        val discovered = AIModel(id = "discovered", displayName = "Discovered", providerId = "provider")

        val merged = mergeFetched(listOf(custom, discovered), emptyList())

        assertEquals(listOf(custom), merged)
    }

    @Test
    fun freshApiCapabilitiesUpdateDiscoveredModels() {
        val existing = AIModel(
            id = "provider-model",
            displayName = "Old name",
            providerId = "provider",
            supportsImageGen = false,
            headers = mapOf("x-model" to "custom")
        )
        val apiModel = AIModel(
            id = "provider-model",
            displayName = "Provider model",
            providerId = "provider",
            supportsImageGen = true
        )

        val merged = mergeFetched(listOf(existing), listOf(apiModel)).single()

        assertEquals("Provider model", merged.displayName)
        assertTrue(merged.supportsImageGen)
        assertEquals("custom", merged.headers["x-model"])
    }
}
