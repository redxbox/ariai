package com.ariai.app.data.remote

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class McpCatalogPaginationTest {
    @Test
    fun followsCursorOnceAndDeduplicatesAcrossPages() = runBlocking {
        val pages = mapOf<String?, JSONObject>(
            null to catalogPage(listOf("a", "a", ""), nextCursor = "next"),
            "next" to catalogPage(listOf("a", "b", "c"), nextCursor = "next")
        )
        val requestedCursors = mutableListOf<String?>()

        val result = listMcpCatalog(
            spec = McpCatalogPageSpec("tools/list", "tools", maxPages = 8, itemLimit = 16),
            requestPage = { method, params ->
                assertEquals("tools/list", method)
                val cursor = params["cursor"]?.toString()?.removeSurrounding("\"")
                requestedCursors += cursor
                pages.getValue(cursor)
            },
            keyForItem = { item -> item.optString("name").trim().takeIf { it.isNotBlank() } },
            parseItem = { _, name -> name }
        )

        assertEquals(listOf("a", "b", "c"), result)
        assertEquals(listOf(null, "next"), requestedCursors)
    }

    @Test
    fun stopsImmediatelyAtItemLimit() = runBlocking {
        var requestCount = 0
        val result = listMcpCatalog(
            spec = McpCatalogPageSpec("tools/list", "tools", maxPages = 8, itemLimit = 2),
            requestPage = { _, _ ->
                requestCount++
                catalogPage(listOf("a", "b", "c"), nextCursor = "unused")
            },
            keyForItem = { item -> item.optString("name") },
            parseItem = { _, name -> name }
        )

        assertEquals(listOf("a", "b"), result)
        assertEquals(1, requestCount)
    }

    @Test
    fun rejectsDuplicateAndInvalidItemsBeforeParsing() = runBlocking {
        var parsedCount = 0
        val result = listMcpCatalog(
            spec = McpCatalogPageSpec("tools/list", "tools", maxPages = 1, itemLimit = 16),
            requestPage = { _, _ -> catalogPage(listOf("a", "a", "", "b")) },
            keyForItem = { item -> item.optString("name").trim().takeIf { it.isNotBlank() } },
            parseItem = { _, name ->
                parsedCount++
                name
            }
        )

        assertEquals(listOf("a", "b"), result)
        assertEquals(2, parsedCount)
    }

    @Test
    fun rejectsOverlongCursorBeforeAnotherRequest() = runBlocking {
        var requestCount = 0
        val result = listMcpCatalog(
            spec = McpCatalogPageSpec("tools/list", "tools", maxPages = 8, itemLimit = 16),
            requestPage = { _, _ ->
                requestCount++
                catalogPage(listOf("a"), nextCursor = "x".repeat(1_025))
            },
            keyForItem = { item -> item.optString("name") },
            parseItem = { _, name -> name }
        )

        assertEquals(listOf("a"), result)
        assertEquals(1, requestCount)
    }

    private fun catalogPage(names: List<String>, nextCursor: String? = null): JSONObject {
        val items = JSONArray()
        names.forEach { name -> items.put(JSONObject().put("name", name)) }
        val result = JSONObject().put("tools", items)
        if (nextCursor != null) result.put("nextCursor", nextCursor)
        return result
    }
}
