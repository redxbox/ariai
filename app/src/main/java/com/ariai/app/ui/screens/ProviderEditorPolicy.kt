package com.ariai.app.ui.screens

import com.ariai.app.data.models.AIModel
import com.ariai.app.data.models.ProviderAuthType
import com.ariai.app.data.models.ProviderType
import org.json.JSONObject

/** Authentication and locked-configuration state that controls whether a catalog fetch can run. */
internal data class ProviderCatalogAccess(
    val baseUrl: String,
    val authType: ProviderAuthType,
    val keyNeedsReentry: Boolean,
    val oauthState: String?,
    val oauthStateNeedsReentry: Boolean,
    val configNeedsReentry: Boolean,
    val replaceLockedConfigConfirmed: Boolean
) {
    fun canFetchModels(): Boolean =
        baseUrl.isNotBlank() && !keyNeedsReentry &&
            (authType == ProviderAuthType.API_KEY || (!oauthState.isNullOrBlank() && !oauthStateNeedsReentry)) &&
            (!configNeedsReentry || replaceLockedConfigConfirmed)
}

/** Validation and reentry rules shared by the action dock and the editor panes. */
internal data class ProviderSaveEligibility(
    val name: String,
    val baseUrl: String,
    val customBody: String,
    val keyNeedsReentry: Boolean,
    val oauthConfigError: String?
) {
    fun canSave(): Boolean =
        name.isNotBlank() && baseUrl.isNotBlank() && isValidJsonObject(customBody) &&
            !keyNeedsReentry && oauthConfigError == null
}

/** Saves directly unless a changed, authorized source must be refreshed first. */
internal data class ProviderSaveRoute(
    val sourceChanged: Boolean,
    val oauthNeedsInitialAuthorization: Boolean,
    val configNeedsReentry: Boolean,
    val replaceLockedConfigConfirmed: Boolean
) {
    fun shouldRefreshCatalog(): Boolean =
        sourceChanged && !oauthNeedsInitialAuthorization &&
            (!configNeedsReentry || replaceLockedConfigConfirmed)
}

internal data class ProviderModelListWindow(
    val visibleModels: List<AIModel>,
    val shownModels: List<AIModel>,
    val collapsible: Boolean
)

internal fun filterProviderModels(models: List<AIModel>, filter: String): List<AIModel> =
    models.filter {
        filter.isBlank() || it.id.contains(filter, ignoreCase = true) ||
            it.displayName.contains(filter, ignoreCase = true)
    }

/** Keeps tight filtering and the five-row collapsed catalog window in one testable policy. */
internal fun providerModelListWindow(
    models: List<AIModel>,
    filter: String,
    expanded: Boolean
): ProviderModelListWindow {
    val visibleModels = filterProviderModels(models, filter)
    val collapsible = visibleModels.size > 5 && filter.isBlank()
    val shownModels = if (collapsible && !expanded) visibleModels.take(5) else visibleModels
    return ProviderModelListWindow(visibleModels, shownModels, collapsible)
}

internal fun isValidJsonObject(text: String): Boolean =
    text.isBlank() || runCatching { JSONObject(text) }.isSuccess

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
