package com.ariai.app.ui.screens

import com.ariai.app.data.models.Provider
import com.ariai.app.data.models.ProviderType
import com.ariai.app.data.models.SearchMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LocalSearchKeyPolicyTest {
    @Test
    fun `off and native model search do not request a local key`() {
        val keys = mapOf("brave" to "secret")

        assertNull(resolveLocalSearchKeyForRequest(request(SearchMode.OFF, gemini, keys)))
        assertNull(resolveLocalSearchKeyForRequest(request(SearchMode.MODEL, gemini, keys)))
    }

    @Test
    fun `local search returns the selected credential`() {
        val result = resolveLocalSearchKeyForRequest(
            request(SearchMode.LOCAL, openAi, mapOf("brave" to "secret"), "brave")
        )

        assertEquals("brave" to "secret", result)
    }

    @Test
    fun `local search rejects a blank key except for keyless Bing`() {
        assertNull(
            resolveLocalSearchKeyForRequest(
                request(SearchMode.LOCAL, openAi, mapOf("brave" to " "), "brave")
            )
        )
        assertEquals(
            "bing" to "",
            resolveLocalSearchKeyForRequest(
                request(SearchMode.LOCAL, openAi, mapOf("bing" to ""), "bing")
            )
        )
    }

    @Test
    fun `model search falls back to local search only for non-native providers`() {
        val result = resolveLocalSearchKeyForRequest(
            request(SearchMode.MODEL, openAi, mapOf("brave" to "secret"), "brave")
        )

        assertEquals("brave" to "secret", result)
    }

    private fun request(
        mode: SearchMode,
        provider: Provider,
        searchKeys: Map<String, String>,
        preferredProvider: String? = null
    ) = LocalSearchKeyRequest(mode, provider, searchKeys, preferredProvider)

    private val gemini = Provider(
        name = "Gemini",
        type = ProviderType.GEMINI,
        baseUrl = "https://generativelanguage.googleapis.com/v1beta"
    )

    private val openAi = Provider(
        name = "OpenAI compatible",
        type = ProviderType.OPENAI_COMPATIBLE,
        baseUrl = "https://api.example.test/v1"
    )
}
