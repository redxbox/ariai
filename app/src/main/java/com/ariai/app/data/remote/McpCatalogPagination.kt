package com.ariai.app.data.remote

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.json.JSONArray
import org.json.JSONObject

private const val MAX_CURSOR_LENGTH = 1_024

internal data class McpCatalogPageSpec(
    val method: String,
    val itemsKey: String,
    val maxPages: Int,
    val itemLimit: Int
)

private fun cursorParams(cursor: String?): JsonObject = buildJsonObject {
    cursor?.let { put("cursor", it) }
}

private class McpCatalogAccumulator<T>(private val itemLimit: Int) {
    val items = mutableListOf<T>()
    private val seenKeys = mutableSetOf<String>()
    val isFull: Boolean get() = items.size >= itemLimit

    fun addPage(
        array: JSONArray,
        keyForItem: (JSONObject) -> String?,
        parseItem: (JSONObject, String) -> T
    ) {
        for (index in 0 until array.length()) {
            if (isFull) break
            val item = array.optJSONObject(index) ?: continue
            val key = keyForItem(item) ?: continue
            // Keep the original order: duplicate/invalid items are rejected before parsing.
            if (!seenKeys.add(key)) continue
            items += parseItem(item, key)
        }
    }
}

/** Shared bounded pagination for MCP tool, resource, and prompt catalogs. */
internal suspend fun <T> listMcpCatalog(
    spec: McpCatalogPageSpec,
    requestPage: suspend (String, JsonObject) -> JSONObject,
    keyForItem: (JSONObject) -> String?,
    parseItem: (JSONObject, String) -> T
): List<T> {
    val catalog = McpCatalogAccumulator<T>(spec.itemLimit)
    val seenCursors = mutableSetOf<String>()
    var cursor: String? = null
    for (page in 0 until spec.maxPages) {
        val result = requestPage(spec.method, cursorParams(cursor))
        val array = result.optJSONArray(spec.itemsKey) ?: JSONArray()
        catalog.addPage(array, keyForItem, parseItem)
        if (catalog.isFull) break
        val next = result.optString("nextCursor").takeIf { it.isNotBlank() } ?: break
        if (next.length > MAX_CURSOR_LENGTH || !seenCursors.add(next)) break
        cursor = next
    }
    return catalog.items
}
