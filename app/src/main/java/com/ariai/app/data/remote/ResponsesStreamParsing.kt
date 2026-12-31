package com.ariai.app.data.remote

import com.ariai.app.util.AppLog
import org.json.JSONObject

internal sealed interface ResponsesStreamResult {
    data class Text(val text: String) : ResponsesStreamResult
    data class Error(val message: String) : ResponsesStreamResult
    object Complete : ResponsesStreamResult
    object Ignore : ResponsesStreamResult
}

/** Parses one Response API SSE payload; transport closing remains in the listener. */
internal fun parseResponsesStreamEvent(data: String): ResponsesStreamResult {
    try {
        val json = JSONObject(data)
        if (json.optString("type") == "error" || json.has("error")) {
            val message = json.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
                ?: "Provider returned an error"
            return ResponsesStreamResult.Error(message)
        }
        return when (json.optString("type")) {
            "response.output_text.delta" -> ResponsesStreamResult.Text(json.optString("delta"))
            "response.completed", "response.incomplete" -> ResponsesStreamResult.Complete
            else -> ResponsesStreamResult.Ignore
        }
    } catch (error: Exception) {
        AppLog.warn(error, "Response API event parse")
        return ResponsesStreamResult.Ignore
    }
}
