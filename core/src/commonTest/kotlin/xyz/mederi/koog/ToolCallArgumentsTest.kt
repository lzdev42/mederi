package xyz.mederi.koog

import ai.koog.agents.core.tools.ToolDescriptor
import ai.koog.agents.core.tools.ToolParameterDescriptor
import ai.koog.agents.core.tools.ToolParameterType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import xyz.mederi.infrastructure.koog.InboundToolArgumentsResult
import xyz.mederi.infrastructure.koog.prepareInboundToolArguments
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ToolCallArgumentsTest {

    private val batchDescriptor = ToolDescriptor(
        name = "batch",
        description = "Batch",
        requiredParameters = listOf(
            ToolParameterDescriptor(
                name = "calls",
                description = "Calls",
                type = ToolParameterType.List(
                    ToolParameterType.Object(
                        properties = listOf(
                            ToolParameterDescriptor("tool", "Tool", ToolParameterType.String),
                            ToolParameterDescriptor(
                                "parameters",
                                "Parameters",
                                ToolParameterType.Object(
                                    properties = listOf(
                                        ToolParameterDescriptor("command", "Command", ToolParameterType.String),
                                        ToolParameterDescriptor("offset", "Offset", ToolParameterType.Integer),
                                        ToolParameterDescriptor("background", "Background", ToolParameterType.Boolean),
                                    )
                                ),
                            ),
                        )
                    )
                ),
            )
        ),
    )

    @Test
    fun repairsOnlySymbolTyposWithoutChangingMeaning() {
        val raw = """{"calls":[{"tool":"bash","parameters":{"command":"grep \"foo\|bar\" file.kt","offset":1,"background":false,},},]}"""
        val result = assertIs<InboundToolArgumentsResult.Valid>(
            prepareInboundToolArguments("batch", raw, batchDescriptor)
        )
        val parsed = Json.parseToJsonElement(result.arguments).jsonObject
        val cmd = parsed["calls"]!!.jsonArray[0].jsonObject["parameters"]!!.jsonObject["command"]!!.jsonPrimitive.content
        assertEquals("""grep "foo\|bar" file.kt""", cmd)
    }

    @Test
    fun repairsUnescapedControlCharsInsideJsonString() {
        val raw = "{\"calls\":[{\"tool\":\"bash\",\"parameters\":{\"command\":\"echo a\nb\tc\"}}]}"
        val result = assertIs<InboundToolArgumentsResult.Valid>(
            prepareInboundToolArguments("batch", raw, batchDescriptor)
        )
        val parsed = Json.parseToJsonElement(result.arguments).jsonObject
        val cmd = parsed["calls"]!!.jsonArray[0].jsonObject["parameters"]!!.jsonObject["command"]!!.jsonPrimitive.content
        assertEquals("echo a\nb\tc", cmd)
    }

    @Test
    fun coercesStringifiedContainersAndScalarsBySchema() {
        val raw = """{
            "calls": "[{\"tool\":\"bash\",\"parameters\":\"{\\\"command\\\":\\\"pwd\\\",\\\"offset\\\":\\\"42\\\",\\\"background\\\":\\\"true\\\"}\"}]"
        }"""
        val result = assertIs<InboundToolArgumentsResult.Valid>(
            prepareInboundToolArguments("batch", raw, batchDescriptor)
        )
        val parsed = Json.parseToJsonElement(result.arguments).jsonObject
        val params = parsed["calls"]!!.jsonArray[0].jsonObject["parameters"]!!.jsonObject
        assertEquals("pwd", params["command"]!!.jsonPrimitive.content)
        assertEquals(42, params["offset"]!!.jsonPrimitive.int)
        assertEquals(true, params["background"]!!.jsonPrimitive.boolean)
    }

    @Test
    fun unwrapsDoubleEncodedRootObjectString() {
        val raw = """"{\"calls\":[{\"tool\":\"bash\",\"parameters\":{\"command\":\"pwd\"}}]}""""
        val result = assertIs<InboundToolArgumentsResult.Valid>(
            prepareInboundToolArguments("batch", raw, batchDescriptor)
        )
        val parsed = Json.parseToJsonElement(result.arguments).jsonObject
        assertEquals(
            "pwd",
            parsed["calls"]!!.jsonArray[0].jsonObject["parameters"]!!.jsonObject["command"]!!.jsonPrimitive.content,
        )
    }

    @Test
    fun reportsConciseLocationAndCauseForUnrepairableSyntaxError() {
        val raw = """{"calls":[{"tool":"bash","parameters":{"command":"pwd" "offset":1}}]}"""
        val result = assertIs<InboundToolArgumentsResult.Invalid>(
            prepareInboundToolArguments("batch", raw, batchDescriptor)
        )
        assertContains(result.aiFeedback, "Invalid JSON arguments for tool 'batch'")
        assertContains(result.aiFeedback, "Location: line 1, column 56")
        assertContains(result.aiFeedback, "Cause:")
        assertContains(result.aiFeedback, "',' or '}'")
        assertTrue(result.aiFeedback.endsWith("retry the 'batch' call with valid RFC 8259 JSON."), result.aiFeedback)
        assertTrue(!result.aiFeedback.contains("^"), result.aiFeedback)
        assertTrue(!result.aiFeedback.contains("Context:"), result.aiFeedback)
        assertTrue(result.fatalException.record.contains("JSON syntax location: line 1, column 56"))
    }
}
