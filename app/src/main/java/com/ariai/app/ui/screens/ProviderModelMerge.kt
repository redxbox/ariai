package com.ariai.app.ui.screens

import com.ariai.app.data.models.AIModel

/** Replaces fetched models while retaining per-model settings and explicit custom capabilities. */
internal fun mergeFetched(current: List<AIModel>, fetched: List<AIModel>): List<AIModel> {
    val currentById = current.associateBy { it.id }
    val refreshed = fetched.map { fresh ->
        val currentModel = currentById[fresh.id] ?: return@map fresh
        mergeFetchedModel(currentModel, fresh)
    }
    val customOnly = current.filter { model ->
        model.isCustom && fetched.none { fresh -> fresh.id == model.id }
    }
    return refreshed + customOnly
}

private fun mergeFetchedModel(current: AIModel, fresh: AIModel): AIModel {
    val withUserSettings = fresh.retainingUserSettingsFrom(current)
    return when {
        current.isCustom -> withUserSettings.copy(
            displayName = current.displayName,
            supportsVision = current.supportsVision || fresh.supportsVision,
            supportsFunctionCalling = current.supportsFunctionCalling || fresh.supportsFunctionCalling,
            supportsImageGen = current.supportsImageGen || fresh.supportsImageGen,
            isCustom = true,
            outputsText = current.outputsText && fresh.outputsText
        )
        current.capabilityOverridden -> withUserSettings.copy(
            supportsVision = current.supportsVision,
            supportsFunctionCalling = current.supportsFunctionCalling,
            supportsImageGen = current.supportsImageGen,
            supportsVideoGen = current.supportsVideoGen,
            supportsAudioGen = current.supportsAudioGen,
            outputsText = current.outputsText,
            supportsAudioInput = current.supportsAudioInput,
            supportsVideoInput = current.supportsVideoInput,
            capabilityOverridden = true
        )
        else -> withUserSettings
    }
}

/** Request customization and user choices survive every kind of catalog refresh. */
private fun AIModel.retainingUserSettingsFrom(current: AIModel): AIModel = copy(
    builtInTools = current.builtInTools,
    headers = current.headers,
    customBody = current.customBody,
    enabled = current.enabled,
    supportsReasoning = current.supportsReasoning,
    useResponseApi = current.useResponseApi,
    includeHistoryReasoning = current.includeHistoryReasoning
)
