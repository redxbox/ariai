package com.ariai.app.ui.screens

import com.ariai.app.data.models.ProviderAuthType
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

internal fun isValidJsonObject(text: String): Boolean =
    text.isBlank() || runCatching { JSONObject(text) }.isSuccess
