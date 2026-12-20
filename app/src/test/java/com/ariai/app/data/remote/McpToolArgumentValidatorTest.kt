package com.ariai.app.data.remote

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class McpToolArgumentValidatorTest {
    @Test
    fun acceptsNestedValuesWithinSchemaLimits() {
        val profileSchema = JSONObject()
            .put("type", "object")
            .put("properties", JSONObject().put("name", JSONObject().put("type", "string").put("minLength", 2)))
            .put("required", JSONArray().put("name"))
            .put("additionalProperties", false)
        val schema = JSONObject()
            .put("type", "object")
            .put(
                "properties",
                JSONObject()
                    .put("profile", profileSchema)
                    .put("tags", JSONObject().put("type", "array").put("maxItems", 2).put("items", JSONObject().put("type", "string")))
                    .put("count", JSONObject().put("type", "integer").put("minimum", 1).put("maximum", 3))
            )
        val arguments = JSONObject()
            .put("profile", JSONObject().put("name", "Ali"))
            .put("tags", JSONArray().put("a").put("b"))
            .put("count", 2)

        validateMcpToolArguments(schema.toString(), arguments)
    }

    @Test
    fun preservesRequiredTypeAndAdditionalPropertyErrors() {
        val schema = JSONObject()
            .put("type", "object")
            .put("properties", JSONObject().put("path", JSONObject().put("type", "string")))
            .put("required", JSONArray().put("path"))
            .put("additionalProperties", false)

        val missing = assertThrows(IllegalArgumentException::class.java) {
            validateMcpToolArguments(schema.toString(), JSONObject())
        }
        assertEquals("MCP tool is missing a required argument.", missing.message)
        val wrongType = assertThrows(IllegalArgumentException::class.java) {
            validateMcpToolArguments(schema.toString(), JSONObject().put("path", 42))
        }
        assertEquals("MCP tool argument has an invalid type.", wrongType.message)
        val unexpected = assertThrows(IllegalArgumentException::class.java) {
            validateMcpToolArguments(schema.toString(), JSONObject().put("path", "/ok").put("extra", true))
        }
        assertEquals("MCP tool received an unexpected argument.", unexpected.message)
    }

    @Test
    fun enforcesStringNumberAndArrayConstraints() {
        val schema = JSONObject()
            .put("type", "object")
            .put(
                "properties",
                JSONObject()
                    .put("text", JSONObject().put("type", "string").put("minLength", 2).put("maxLength", 4))
                    .put("count", JSONObject().put("type", "number").put("minimum", 1).put("maximum", 3))
                    .put("items", JSONObject().put("type", "array").put("maxItems", 2))
            )

        val shortText = assertThrows(IllegalArgumentException::class.java) {
            validateMcpToolArguments(schema.toString(), JSONObject().put("text", "a"))
        }
        assertEquals("MCP tool text argument is too short.", shortText.message)
        val highNumber = assertThrows(IllegalArgumentException::class.java) {
            validateMcpToolArguments(schema.toString(), JSONObject().put("count", 4))
        }
        assertEquals("MCP tool number exceeds its maximum.", highNumber.message)
        val largeArray = assertThrows(IllegalArgumentException::class.java) {
            validateMcpToolArguments(schema.toString(), JSONObject().put("items", JSONArray().put(1).put(2).put(3)))
        }
        assertEquals("MCP tool array is too large.", largeArray.message)
    }

    @Test
    fun allowsDepthEightAndRejectsDepthNine() {
        val (valueAtEight, schemaAtEight) = nestedValueAndSchema(8)
        validateMcpToolArguments(rootSchema(schemaAtEight).toString(), JSONObject().put("root", valueAtEight))

        val (valueAtNine, schemaAtNine) = nestedValueAndSchema(9)
        val error = assertThrows(IllegalArgumentException::class.java) {
            validateMcpToolArguments(rootSchema(schemaAtNine).toString(), JSONObject().put("root", valueAtNine))
        }
        assertEquals("MCP tool arguments are nested too deeply.", error.message)
    }

    @Test
    fun rejectsMoreThanSixtyFourArguments() {
        val arguments = JSONObject()
        for (index in 0 until 65) arguments.put("k$index", index)
        val error = assertThrows(IllegalArgumentException::class.java) {
            validateMcpToolArguments("{\"type\":\"object\"}", arguments)
        }
        assertEquals("MCP tool has too many arguments.", error.message)
    }

    private fun rootSchema(propertySchema: JSONObject): JSONObject = JSONObject()
        .put("type", "object")
        .put("properties", JSONObject().put("root", propertySchema))

    private fun nestedValueAndSchema(levels: Int): Pair<JSONObject, JSONObject> {
        var value: Any = "ok"
        var schema = JSONObject().put("type", "string")
        repeat(levels) {
            value = JSONObject().put("child", value)
            schema = JSONObject()
                .put("type", "object")
                .put("properties", JSONObject().put("child", schema))
        }
        return (value as JSONObject) to schema
    }
}
