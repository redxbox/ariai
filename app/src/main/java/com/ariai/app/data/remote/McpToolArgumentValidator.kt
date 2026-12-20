package com.ariai.app.data.remote

import org.json.JSONArray
import org.json.JSONObject

internal fun validateMcpToolArguments(schemaJson: String, arguments: JSONObject) {
    require(arguments.toString().length <= 4_000) { "MCP tool arguments are too large." }
    val schema = runCatching { JSONObject(schemaJson) }.getOrElse { JSONObject() }
    require(schema.optString("type", "object") == "object") { "MCP tool arguments must be an object." }
    val properties = schema.optJSONObject("properties") ?: JSONObject()
    val required = schema.optJSONArray("required") ?: JSONArray()
    require(required.length() <= 64 && properties.length() <= 64) { "MCP tool schema exceeds the supported size." }
    validateRequiredArguments(arguments, required)
    validateObjectEntries(
        value = arguments,
        properties = properties,
        allowAdditional = schema.optBoolean("additionalProperties", true),
        childDepth = 0,
        tooManyArgumentsMessage = "MCP tool has too many arguments."
    )
}

private fun validateRequiredArguments(value: JSONObject, required: JSONArray) {
    for (index in 0 until required.length()) {
        val name = required.optString(index)
        require(name.isNotBlank() && value.has(name) && !value.isNull(name)) {
            "MCP tool is missing a required argument."
        }
    }
}

private fun validateMcpJsonValue(value: Any?, schema: JSONObject, depth: Int) {
    require(depth <= 8) { "MCP tool arguments are nested too deeply." }
    if (value == null || value == JSONObject.NULL) {
        require(schema.optString("type") == "null" || schema.isNull("type")) { "MCP tool argument has an invalid type." }
        return
    }
    val expectedType = schema.optString("type")
    require(mcpTypeMatches(value, expectedType)) { "MCP tool argument has an invalid type." }
    when (value) {
        is String -> validateStringValue(value, schema)
        is Number -> validateNumberValue(value, schema)
        is JSONObject -> validateObjectValue(value, schema, depth)
        is JSONArray -> validateArrayValue(value, schema, depth)
    }
}

private fun mcpTypeMatches(value: Any?, expectedType: String): Boolean = when (expectedType) {
    "string" -> value is String
    "number" -> value is Number
    "integer" -> value is Number && value.toString().toDoubleOrNull()?.let { it % 1.0 == 0.0 } == true
    "boolean" -> value is Boolean
    "object" -> value is JSONObject
    "array" -> value is JSONArray
    "null" -> false
    "", "any" -> true
    else -> false
}

private fun validateStringValue(value: String, schema: JSONObject) {
    require(value.length <= schema.optInt("maxLength", 4_000).coerceIn(0, 4_000)) {
        "MCP tool text argument is too long."
    }
    require(value.length >= schema.optInt("minLength", 0).coerceIn(0, 4_000)) {
        "MCP tool text argument is too short."
    }
}

private fun validateNumberValue(value: Number, schema: JSONObject) {
    val number = value.toDouble()
    if (schema.has("minimum")) require(number >= schema.optDouble("minimum")) {
        "MCP tool number is below its minimum."
    }
    if (schema.has("maximum")) require(number <= schema.optDouble("maximum")) {
        "MCP tool number exceeds its maximum."
    }
}

private fun validateObjectValue(value: JSONObject, schema: JSONObject, depth: Int) {
    val properties = schema.optJSONObject("properties") ?: JSONObject()
    val required = schema.optJSONArray("required") ?: JSONArray()
    require(properties.length() <= 64 && required.length() <= 64) { "MCP tool schema exceeds the supported size." }
    validateRequiredArguments(value, required)
    validateObjectEntries(
        value = value,
        properties = properties,
        allowAdditional = schema.optBoolean("additionalProperties", true),
        childDepth = depth + 1,
        tooManyArgumentsMessage = "MCP tool has too many nested arguments."
    )
}

private fun validateObjectEntries(
    value: JSONObject,
    properties: JSONObject,
    allowAdditional: Boolean,
    childDepth: Int,
    tooManyArgumentsMessage: String
) {
    val keys = value.keys()
    var checked = 0
    while (keys.hasNext()) {
        require(++checked <= 64) { tooManyArgumentsMessage }
        val name = keys.next()
        val child = properties.optJSONObject(name)
        if (child == null) {
            require(allowAdditional) { "MCP tool received an unexpected argument." }
        } else {
            validateMcpJsonValue(value.opt(name), child, childDepth)
        }
    }
}

private fun validateArrayValue(value: JSONArray, schema: JSONObject, depth: Int) {
    require(value.length() <= schema.optInt("maxItems", 64).coerceIn(0, 64)) { "MCP tool array is too large." }
    val itemSchema = schema.optJSONObject("items") ?: return
    for (index in 0 until value.length()) validateMcpJsonValue(value.opt(index), itemSchema, depth + 1)
}
