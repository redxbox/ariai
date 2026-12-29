package com.ariai.app.data.remote

import java.io.IOException
import okhttp3.Response
import org.json.JSONObject

/** Reads and closes one JSON HTTP response before delegating provider-specific parsing. */
internal fun <T> readJsonResponse(
    response: Response,
    parseResponse: (JSONObject) -> T
): T = response.use { received ->
    val raw = received.body?.readUtf8AtMost(HttpBodyLimits.JSON_BYTES).orEmpty()
    if (!received.isSuccessful) {
        throw IOException("API Error ${received.code}: ${raw.ifBlank { received.message }.take(500)}")
    }
    if (raw.isBlank()) throw IOException("Empty response from API")
    parseResponse(JSONObject(raw))
}
