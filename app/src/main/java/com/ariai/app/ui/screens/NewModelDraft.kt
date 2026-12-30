package com.ariai.app.ui.screens

import com.ariai.app.data.models.AIModel
import com.ariai.app.data.models.ProviderType

/** Immutable form value for the add-model sheet; normalization happens only when it is submitted. */
internal data class NewModelDraft(
    val providerId: String,
    val providerType: ProviderType,
    val modelId: String,
    val displayName: String,
    val isImage: Boolean,
    val vision: Boolean,
    val tools: Boolean,
    val search: Boolean,
    val urlContext: Boolean,
    val headers: List<Pair<String, String>>,
    val customBody: String
) {
    val isGemini: Boolean get() = providerType == ProviderType.GEMINI
    val bodyValid: Boolean get() = isValidJsonObject(customBody)
    val canSubmit: Boolean get() = modelId.isNotBlank() && bodyValid

    fun toModel(): AIModel {
        val id = modelId.trim()
        return AIModel(
            id = id,
            displayName = displayName.trim().ifBlank { id },
            providerId = providerId,
            supportsVision = vision,
            supportsFunctionCalling = tools,
            supportsImageGen = isImage,
            contextWindow = 8192,
            isCustom = true,
            outputsText = !isImage,
            builtInTools = listOfNotNull(
                "google_search".takeIf { search && isGemini },
                "url_context".takeIf { urlContext && isGemini }
            ),
            headers = headers.filter { it.first.isNotBlank() }.toMap(),
            customBody = customBody.trim().ifBlank { null }
        )
    }
}
