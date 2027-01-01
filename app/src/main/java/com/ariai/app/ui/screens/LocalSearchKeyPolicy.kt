package com.ariai.app.ui.screens

import com.ariai.app.data.models.Provider
import com.ariai.app.data.models.SearchMode
import com.ariai.app.data.models.SearchProviderType
import com.ariai.app.data.models.resolveSearchProviderKey
import com.ariai.app.data.models.searchProviderTypeForKey
import com.ariai.app.data.remote.supportsNativeSearch

/** State needed to choose the local search credential for one outgoing turn. */
internal data class LocalSearchKeyRequest(
    val mode: SearchMode,
    val provider: Provider,
    val searchKeys: Map<String, String>,
    val preferredProvider: String?
)

internal fun resolveLocalSearchKeyForRequest(request: LocalSearchKeyRequest): Pair<String, String>? {
    if (!requiresLocalSearchKey(request)) return null
    return resolveSearchProviderKey(request.searchKeys, request.preferredProvider)?.let { name ->
        val apiKey = request.searchKeys[name].orEmpty()
        if (searchProviderTypeForKey(name) == SearchProviderType.BING || apiKey.isNotBlank()) {
            name to apiKey
        } else {
            null
        }
    }
}

private fun requiresLocalSearchKey(request: LocalSearchKeyRequest): Boolean {
    return when (request.mode) {
        SearchMode.LOCAL -> true
        SearchMode.MODEL -> !supportsNativeSearch(request.provider)
        SearchMode.OFF -> false
    }
}
