package com.ariai.app.data.remote

import com.ariai.app.data.serialization.JsonRpcResponse
import com.ariai.app.data.serialization.appJson
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonPrimitive
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

internal fun JsonRpcResponse.idText(): String? {
    return (id as? JsonPrimitive)?.takeIf { !it.isString }?.content
}

/** JSON response decoding and tool-result formatting shared by both MCP transports. */
internal object McpProtocolCodec {
    const val MAX_JSON_RESPONSE_BYTES = 1024 * 1024

    fun parseJsonResponse(raw: String): JsonRpcResponse {
        return runCatching {
            appJson.decodeFromString(JsonRpcResponse.serializer(), raw)
        }.getOrElse { throw IOException("MCP server returned invalid JSON.", it) }
    }

    fun encodeJsonResponse(response: JsonRpcResponse): String {
        return appJson.encodeToString(JsonRpcResponse.serializer(), response)
    }

    fun formatToolResult(result: JSONObject): String {
        if (result.optBoolean("isError")) return McpOutputSanitizer.safeToolErrorResult()
        val text = StringBuilder(formatToolContent(result.optJSONArray("content")))
        if (text.isBlank() && result.has("structuredContent")) {
            text.append(result.opt("structuredContent")?.toString().orEmpty())
        }
        if (text.isBlank()) text.append("MCP tool completed without text content.")
        return text.toString()
    }

    private fun formatToolContent(content: JSONArray?): String {
        if (content == null) return ""
        return buildString {
            for (index in 0 until content.length()) {
                val item = content.optJSONObject(index) ?: continue
                val formatted = formatToolContentItem(item) ?: continue
                if (isNotEmpty()) append('\n')
                append(formatted)
            }
        }
    }

    private fun formatToolContentItem(item: JSONObject): String? {
        return when (item.optString("type")) {
            "text" -> item.optString("text")
            "image", "audio", "resource" ->
                "[MCP returned ${item.optString("type")} content not rendered in chat]"
            else -> null
        }
    }
}
