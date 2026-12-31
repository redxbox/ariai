package com.ariai.app.data.remote

import com.ariai.app.data.serialization.JsonRpcNotification
import com.ariai.app.data.serialization.JsonRpcRequest
import com.ariai.app.data.serialization.JsonRpcResponse
import com.ariai.app.data.serialization.appJson
import com.ariai.app.data.serialization.toAndroidJsonObject
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.charset.StandardCharsets

internal fun JsonRpcResponse.idText(): String? {
    return (id as? JsonPrimitive)?.takeIf { !it.isString }?.content
}

/** JSON-RPC and SSE wire-format mechanics shared by both MCP transports. */
internal object McpProtocolCodec {
    const val MAX_JSON_RESPONSE_BYTES = 1024 * 1024
    private const val MAX_SSE_LINE_BYTES = 64 * 1024

    fun jsonRpcRequest(id: Long, method: String, params: JsonObject): String =
        appJson.encodeToString(JsonRpcRequest.serializer(), JsonRpcRequest(id = id, method = method, params = params))

    fun jsonRpcNotification(method: String, params: JsonObject): String =
        appJson.encodeToString(JsonRpcNotification.serializer(), JsonRpcNotification(method = method, params = params))

    fun parseJsonResponse(raw: String): JsonRpcResponse {
        return runCatching {
            appJson.decodeFromString(JsonRpcResponse.serializer(), raw)
        }.getOrElse { throw IOException("MCP server returned invalid JSON.", it) }
    }

    fun resultFor(response: JsonRpcResponse, expectedId: String): JSONObject {
        if (response.jsonrpc != "2.0") throw IOException("MCP server returned an invalid JSON-RPC response.")
        if (response.idText() != expectedId) {
            throw IOException("MCP server returned a mismatched JSON-RPC response ID.")
        }
        response.error?.let { error ->
            throw IOException(McpOutputSanitizer.safeJsonRpcErrorMessage(error.code ?: -1))
        }
        return (response.result as? JsonObject)?.toAndroidJsonObject()
            ?: throw IOException("MCP server omitted the JSON-RPC result.")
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

    fun readSseResponse(input: InputStream, expectedId: String): String {
        return McpSseResponseReader(input).read(expectedId)
    }

    private class McpSseResponseReader(input: InputStream) {
        private val source = BufferedInputStream(input)
        private val line = ByteArrayOutputStream()
        private val data = StringBuilder()
        private var total = 0

        fun read(expectedId: String): String {
            while (true) {
                val byte = source.read()
                if (byte < 0) break
                total++
                if (total > MAX_JSON_RESPONSE_BYTES) {
                    throw IOException("MCP response exceeds the 1 MB limit.")
                }
                if (byte == '\n'.code) {
                    val currentLine = String(line.toByteArray(), StandardCharsets.UTF_8).removeSuffix("\r")
                    line.reset()
                    if (currentLine.isEmpty()) {
                        val response = completeEvent(expectedId) ?: continue
                        return response
                    }
                    appendDataLine(currentLine)
                } else {
                    appendLineByte(byte)
                }
            }
            throw IOException("MCP SSE stream ended before the JSON-RPC response arrived.")
        }

        private fun completeEvent(expectedId: String): String? {
            if (data.isEmpty()) return null
            val parsed = parseJsonResponse(data.toString())
            data.clear()
            if (parsed.idText() != expectedId) return null
            return appJson.encodeToString(JsonRpcResponse.serializer(), parsed)
        }

        private fun appendDataLine(currentLine: String) {
            if (!currentLine.startsWith("data:")) return
            if (data.isNotEmpty()) data.append('\n')
            data.append(currentLine.removePrefix("data:").trimStart())
        }

        private fun appendLineByte(byte: Int) {
            if (line.size() >= MAX_SSE_LINE_BYTES) {
                throw IOException("MCP SSE response line is too large.")
            }
            line.write(byte)
        }
    }
}
