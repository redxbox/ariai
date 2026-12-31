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
    val methods = model.optJSONArray("supportedGenerationMethods")
    val methodNames = (0 until (methods?.length() ?: 0)).mapNotNull { methods?.optString(it) }.toSet()
    val imageGen = "predict" in methodNames
    val videoGen = "predictLongRunning" in methodNames || (methodNames.isEmpty() && looksLikeVideoModel(name))
    val chatModel = "generateContent" in methodNames && !looksLikeAudioModel(name)
    if (videoGen) {
        return AIModel(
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
    }
    if (!chatModel && !imageGen) return null
    return AIModel(
        id = name,
        displayName = name,
        providerId = providerId,
        supportsVision = chatModel,
        supportsFunctionCalling = chatModel,
        supportsImageGen = imageGen,
        contextWindow = if (chatModel) 1000000 else 8192,
        outputsText = chatModel,
        supportsAudioInput = chatModel,
        supportsVideoInput = chatModel
    )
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
    val inputs = modalityList(architecture?.optJSONArray("input_modalities"))
    val outputs = modalityList(architecture?.optJSONArray("output_modalities") ?: model.optJSONArray("output_modalities"))
    // Capabilities come from metadata; name guesses apply only when the endpoint publishes none.
    val hasMetadata = inputs.isNotEmpty() || outputs.isNotEmpty()
    val videoOut = "video" in outputs || (!hasMetadata && looksLikeVideoModel(id))
    val audioOut = ("audio" in outputs || (!hasMetadata && looksLikeAudioModel(id))) && "text" !in outputs
    val visionIn = if (inputs.isNotEmpty()) "image" in inputs else id.contains("vision") || id.contains("4o")
    return AIModel(
        id = id,
        displayName = id,
        providerId = providerId,
        supportsVision = visionIn,
        supportsFunctionCalling = true,
        supportsImageGen = "image" in outputs,
        contextWindow = 128000,
        supportsVideoGen = videoOut,
        supportsAudioGen = audioOut,
        outputsText = (outputs.isEmpty() || "text" in outputs) && !videoOut && !audioOut,
        supportsAudioInput = "audio" in inputs,
        supportsVideoInput = "video" in inputs
    )
}
