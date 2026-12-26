package xyz.mederi.koog

import ai.koog.agents.core.dsl.extension.ReceivedToolResults
import ai.koog.agents.core.environment.ReceivedToolResult
import ai.koog.agents.core.environment.ToolResultKind
import ai.koog.prompt.message.MessagePart
import ai.koog.serialization.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import xyz.mederi.infrastructure.koog.withNonEmptyToolOutputs

/**
 * 工具结果进入对话前的空输出统一化：空串/纯空白 → "(no output)"（对齐 opencode）。
 * 空串 output 发到严格校验的 Responses 端点会被判为缺少必填参数（商汤 SenseNova 400）。
 */
class EmptyToolOutputTest {
    private fun result(
        id: String,
        output: String,
        parts: List<MessagePart.ContentPart>? = null,
    ) = ReceivedToolResult(
        id = id,
        tool = "bash",
        toolArgs = JSONObject(emptyMap()),
        toolDescription = null,
        output = output,
        resultKind = ToolResultKind.Success,
        result = null,
        parts = parts,
    )

    @Test
    fun testBlankToolOutputBecomesPlaceholder() {
        val normalized = ReceivedToolResults(
            listOf(
                result("empty", "", listOf(MessagePart.Text(""))),
                result("blank", "  \n\t", listOf(MessagePart.Text("  \n\t"))),
                result("ok", "file contents", listOf(MessagePart.Text("file contents"))),
            )
        ).withNonEmptyToolOutputs()

        assertEquals(
            listOf("(no output)", "(no output)", "file contents"),
            normalized.toolResults.map { it.output }
        )
        assertNull(normalized.toolResults[0].parts)
        assertEquals("(no output)", normalized.toolResults[0].toMessagePart().output)
        assertEquals("file contents", normalized.toolResults[2].toMessagePart().output)
    }
}
