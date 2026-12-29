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
            addItem(array.optJSONObject(index), keyForItem, parseItem)
        }
    }

    private fun addItem(
        item: JSONObject?,
        keyForItem: (JSONObject) -> String?,
        parseItem: (JSONObject, String) -> T
    ) {
        val validItem = item ?: return
        val key = keyForItem(validItem) ?: return
        // Keep the original order: duplicate/invalid items are rejected before parsing.
        if (!seenKeys.add(key)) return
        items += parseItem(validItem, key)
    }
}

private class McpCatalogPaginator<T>(
    private val spec: McpCatalogPageSpec,
    private val requestPage: suspend (String, JsonObject) -> JSONObject,
    private val keyForItem: (JSONObject) -> String?,
    private val parseItem: (JSONObject, String) -> T
) {
    private val catalog = McpCatalogAccumulator<T>(spec.itemLimit)
    private val seenCursors = mutableSetOf<String>()
    private var cursor: String? = null

    suspend fun collect(): List<T> {
        for (page in 0 until spec.maxPages) {
            if (!collectPage()) break
        }
        return catalog.items
    }

    private suspend fun collectPage(): Boolean {
        val result = requestPage(spec.method, cursorParams(cursor))
        val array = result.optJSONArray(spec.itemsKey) ?: JSONArray()
        catalog.addPage(array, keyForItem, parseItem)
        if (catalog.isFull) return false
        val next = result.optString("nextCursor").takeIf { it.isNotBlank() } ?: return false
        if (!acceptCursor(next)) return false
        cursor = next
        return true
    }

    private fun acceptCursor(next: String): Boolean =
        next.length <= MAX_CURSOR_LENGTH && seenCursors.add(next)
}

/** Shared bounded pagination for MCP tool, resource, and prompt catalogs. */
internal suspend fun <T> listMcpCatalog(
    spec: McpCatalogPageSpec,
    requestPage: suspend (String, JsonObject) -> JSONObject,
    keyForItem: (JSONObject) -> String?,
    parseItem: (JSONObject, String) -> T
): List<T> = McpCatalogPaginator(spec, requestPage, keyForItem, parseItem).collect()
