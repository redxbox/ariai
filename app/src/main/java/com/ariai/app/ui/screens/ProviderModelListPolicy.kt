package com.ariai.app.ui.screens

import com.ariai.app.data.models.AIModel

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
