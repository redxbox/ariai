package com.ariai.app.data.remote

import com.ariai.app.data.remote.McpProtocolCodec.MAX_JSON_RESPONSE_BYTES
import com.ariai.app.data.remote.McpProtocolCodec.encodeJsonResponse
import com.ariai.app.data.remote.McpProtocolCodec.parseJsonResponse
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.charset.StandardCharsets

/** Reads one matching JSON-RPC response from a Streamable HTTP SSE body. */
internal object McpSseResponseCodec {
    private const val MAX_SSE_LINE_BYTES = 64 * 1024

    fun readSseResponse(input: InputStream, expectedId: String): String {
        return Reader(input).read(expectedId)
    }

    private class Reader(input: InputStream) {
        private val source = BufferedInputStream(input)
        private val line = ByteArrayOutputStream()
        private val data = StringBuilder()
        private var total = 0

        fun read(expectedId: String): String {
            while (true) {
                val byte = readByte()
                if (byte < 0) break
                val response = consumeByte(byte, expectedId)
                if (response != null) return response
            }
            throw IOException("MCP SSE stream ended before the JSON-RPC response arrived.")
        }

        private fun readByte(): Int {
            val byte = source.read()
            if (byte < 0) return byte
            total++
            if (total > MAX_JSON_RESPONSE_BYTES) {
                throw IOException("MCP response exceeds the 1 MB limit.")
            }
            return byte
        }

        private fun consumeByte(byte: Int, expectedId: String): String? {
            if (byte == '\n'.code) return consumeLine(expectedId)
            appendLineByte(byte)
            return null
        }

        private fun consumeLine(expectedId: String): String? {
            val currentLine = String(line.toByteArray(), StandardCharsets.UTF_8).removeSuffix("\r")
            line.reset()
            if (currentLine.isEmpty()) return completeEvent(expectedId)
            appendDataLine(currentLine)
            return null
        }

        private fun completeEvent(expectedId: String): String? {
            if (data.isEmpty()) return null
            val parsed = parseJsonResponse(data.toString())
            if (parsed.idText() != expectedId) {
                data.clear()
                return null
            }
            return encodeJsonResponse(parsed)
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
