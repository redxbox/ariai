package com.ariai.app.data.remote

import com.ariai.app.data.models.Provider
import com.ariai.app.data.models.ProviderType
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AIModelCatalogParsingTest {
    @Test
    fun `Gemini catalog preserves chat image video and audio filtering`() {
        val json = JSONObject("""
            {"models":[
              {"name":"models/gemini-2.0-flash","supportedGenerationMethods":["generateContent"]},
              {"name":"models/imagen-3","supportedGenerationMethods":["predict"]},
              {"name":"models/veo-3","supportedGenerationMethods":["predictLongRunning"]},
              {"name":"models/gemini-tts","supportedGenerationMethods":["generateContent"]}
            ]}
        """.trimIndent())

        val models = parseProviderCatalog(json, provider(ProviderType.GEMINI))

        assertEquals(listOf("gemini-2.0-flash", "imagen-3", "veo-3"), models.map { it.id })
        val chat = models[0]
        assertTrue(chat.supportsVision)
        assertTrue(chat.supportsFunctionCalling)
        assertTrue(chat.outputsText)
        assertTrue(chat.supportsAudioInput)
        assertTrue(chat.supportsVideoInput)
        assertEquals(1000000, chat.contextWindow)
        val image = models[1]
        assertTrue(image.supportsImageGen)
        assertFalse(image.supportsFunctionCalling)
        assertFalse(image.outputsText)
        assertEquals(8192, image.contextWindow)
        val video = models[2]
        assertTrue(video.supportsVideoGen)
        assertFalse(video.supportsFunctionCalling)
        assertFalse(video.outputsText)
        assertEquals(0, video.contextWindow)
        assertEquals("provider-1", models.map { it.providerId }.distinct().single())
    }

    @Test
    fun `Gemini name heuristics are only a fallback for missing methods`() {
        val json = JSONObject("""
            {"models":[
              {"name":"models/veo-fallback"},
              {"name":"models/unknown"}
            ]}
        """.trimIndent())

        val models = parseProviderCatalog(json, provider(ProviderType.GEMINI))

        assertEquals(listOf("veo-fallback"), models.map { it.id })
        assertTrue(models.single().supportsVideoGen)
    }

    @Test
    fun `OpenAI catalog prefers modality metadata over name heuristics`() {
        val json = JSONObject("""
            {"data":[
              {"id":"gpt-4o","architecture":{"input_modalities":["text","image"],"output_modalities":["text"]}},
              {"id":"veo-3","architecture":{"input_modalities":["text"],"output_modalities":["text"]}},
              {"id":"audio-only","architecture":{"output_modalities":["audio"]}},
              {"id":"video-fallback"}
            ]}
        """.trimIndent())

        val models = parseProviderCatalog(json, provider(ProviderType.OPENAI_COMPATIBLE))

        assertEquals(4, models.size)
        assertTrue(models[0].supportsVision)
        assertTrue(models[0].outputsText)
        assertFalse(models[0].supportsAudioGen)
        assertFalse(models[1].supportsVideoGen)
        assertTrue(models[1].outputsText)
        assertTrue(models[2].supportsAudioGen)
        assertFalse(models[2].outputsText)
        assertTrue(models[3].supportsVideoGen)
        assertFalse(models[3].outputsText)
        assertEquals(128000, models[0].contextWindow)
    }

    private fun provider(type: ProviderType) = Provider(
        id = "provider-1",
        name = "Test",
        type = type,
        baseUrl = "https://example.test"
    )
}
