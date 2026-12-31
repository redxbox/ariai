package com.ariai.app.data.remote

import com.ariai.app.data.serialization.appJson
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** Applies provider then model custom JSON without allowing transport fields to be replaced. */
internal fun mergeCustomRequestBodies(
    requestJson: JsonObject,
    customBodies: List<String?>,
    preserveTools: Boolean
): JsonObject {
    val merged = requestJson.toMutableMap()
    customBodies.filterNotNull().forEach { custom ->
        try {
            mergeCustomRequestBody(merged, custom, preserveTools)
        } catch (error: Exception) {
            com.ariai.app.util.AppLog.warn(error)
        }
    }
    return JsonObject(merged)
}

private fun mergeCustomRequestBody(
    merged: MutableMap<String, JsonElement>,
    custom: String,
    preserveTools: Boolean
) {
    val customJson = appJson.parseToJsonElement(custom).jsonObject
    customJson.forEach { (key, value) ->
        if (shouldMergeCustomRequestKey(key, preserveTools)) merged[key] = value
    }
}

private fun shouldMergeCustomRequestKey(key: String, preserveTools: Boolean): Boolean = when (key) {
    "model", "messages", "stream" -> false
    "tools" -> !preserveTools
    else -> true
}
