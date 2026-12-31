package com.ariai.app.data.remote

import com.ariai.app.data.models.AIModel
import com.ariai.app.data.models.Provider
import com.ariai.app.data.models.ProviderType
import org.json.JSONArray
import org.json.JSONObject

/** Converts the primary /models response without changing network or catalog-merge behavior. */
internal fun parseProviderCatalog(json: JSONObject, provider: Provider): List<AIModel> =
    if (provider.type == ProviderType.GEMINI) {
        parseGeminiCatalog(json, provider.id)
    } else {
        parseOpenAiCatalog(json, provider.id)
    }

private fun parseGeminiCatalog(json: JSONObject, providerId: String): List<AIModel> {
    val models = json.optJSONArray("models") ?: JSONArray()
    return (0 until models.length()).mapNotNull { index ->
        geminiCatalogModel(models.getJSONObject(index), providerId)
    }
}

private fun geminiCatalogModel(model: JSONObject, providerId: String): AIModel? {
    val name = model.getString("name").removePrefix("models/")
    // Gemini TTS uses a different API from chat; it is not offered as a chat model.
    if (looksLikeAudioModel(name)) return null
    val capabilities = GeminiCatalogCapabilities(name, geminiMethodNames(model))
    if (capabilities.videoGen) return geminiVideoModel(name, providerId)
    return geminiChatOrImageModel(providerId, capabilities)
}

private fun geminiChatOrImageModel(
    providerId: String,
    capabilities: GeminiCatalogCapabilities
): AIModel? {
    if (!capabilities.chatModel && !capabilities.imageGen) return null
    val name = capabilities.name
    return AIModel(
        id = name,
        displayName = name,
        providerId = providerId,
        supportsVision = capabilities.chatModel,
        supportsFunctionCalling = capabilities.chatModel,
        supportsImageGen = capabilities.imageGen,
        contextWindow = geminiContextWindow(capabilities.chatModel),
        outputsText = capabilities.chatModel,
        supportsAudioInput = capabilities.chatModel,
        supportsVideoInput = capabilities.chatModel
    )
}

private fun geminiContextWindow(chatModel: Boolean): Int = if (chatModel) 1000000 else 8192

private fun geminiMethodNames(model: JSONObject): Set<String> {
    val methods = model.optJSONArray("supportedGenerationMethods")
    return (0 until (methods?.length() ?: 0)).mapNotNull { methods?.optString(it) }.toSet()
}

private fun geminiVideoModel(name: String, providerId: String) = AIModel(
    id = name,
    displayName = name,
    providerId = providerId,
    supportsVision = false,
    supportsFunctionCalling = false,
    supportsImageGen = false,
    contextWindow = 0,
    supportsVideoGen = true,
    outputsText = false
)

private data class GeminiCatalogCapabilities(
    val name: String,
    val methodNames: Set<String>
) {
    val imageGen: Boolean get() = "predict" in methodNames
    private val videoByName: Boolean get() = methodNames.isEmpty() && looksLikeVideoModel(name)
    val videoGen: Boolean get() = "predictLongRunning" in methodNames || videoByName
    val chatModel: Boolean get() = "generateContent" in methodNames && !looksLikeAudioModel(name)
}

private fun parseOpenAiCatalog(json: JSONObject, providerId: String): List<AIModel> {
    val models = json.optJSONArray("data") ?: JSONArray()
    return (0 until models.length()).map { index ->
        openAiCatalogModel(models.getJSONObject(index), providerId)
    }
}

private fun openAiCatalogModel(model: JSONObject, providerId: String): AIModel {
    val id = model.getString("id")
    val architecture = model.optJSONObject("architecture")
    val modalities = OpenAiCatalogModalities(
        id = id,
        inputs = modalityList(architecture?.optJSONArray("input_modalities")),
        outputs = modalityList(architecture?.optJSONArray("output_modalities") ?: model.optJSONArray("output_modalities"))
    )
    return AIModel(
        id = id,
        displayName = id,
        providerId = providerId,
        supportsVision = modalities.visionIn,
        supportsFunctionCalling = true,
        supportsImageGen = modalities.imageOut,
        contextWindow = 128000,
        supportsVideoGen = modalities.videoOut,
        supportsAudioGen = modalities.audioOut,
        outputsText = modalities.outputsText,
        supportsAudioInput = modalities.audioInput,
        supportsVideoInput = modalities.videoInput
    )
}

private data class OpenAiCatalogModalities(
    val id: String,
    val inputs: List<String>,
    val outputs: List<String>
) {
    private val hasMetadata: Boolean get() = inputs.isNotEmpty() || outputs.isNotEmpty()
    private val videoByName: Boolean get() = !hasMetadata && looksLikeVideoModel(id)
    val videoOut: Boolean get() = "video" in outputs || videoByName
    private val audioByName: Boolean get() = !hasMetadata && looksLikeAudioModel(id)
    private val audioCandidate: Boolean get() = "audio" in outputs || audioByName
    private val hasTextOutput: Boolean get() = "text" in outputs
    val audioOut: Boolean get() = audioCandidate && !hasTextOutput
    val visionIn: Boolean get() = if (inputs.isNotEmpty()) "image" in inputs else id.contains("vision") || id.contains("4o")
    val imageOut: Boolean get() = "image" in outputs
    private val textOutput: Boolean get() = outputs.isEmpty() || hasTextOutput
    private val nonTextOutput: Boolean get() = !videoOut && !audioOut
    val outputsText: Boolean get() = textOutput && nonTextOutput
    val audioInput: Boolean get() = "audio" in inputs
    val videoInput: Boolean get() = "video" in inputs
}
