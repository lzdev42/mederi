package xyz.mederi.ui.aeroui

import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import xyz.mederi.core.contract.models.FileDiffSummaryUi
import xyz.mederi.core.contract.models.QuestionRequest
import xyz.mederi.core.contract.models.ToolCallState
import xyz.mederi.core.contract.models.ToolCallUi
import xyz.mederi.core.contract.models.TurnDiffSummaryUi
import xyz.mederi.ui.aeroui.interaction.ArConversationInteraction
import kotlin.test.Test
import kotlin.test.assertEquals

/** 「只有推理与工具调用进过程块」折叠规则契约：纯 JVM 计算观测，stdout 末行输出扁平 JSON。 */
class ArConversationFoldContractTest {

    @Test
    fun foldContract() {
        val observations = linkedMapOf<String, String>()

        // ST1_ALL_TEXTS_VISIBLE
        run {
            val source = listOf(
                msg("u1", isUser = true, content = "帮我看看"),
                msg("t1", content = "我先看一下相关代码"),
                tool("tool1"),
                msg("t2", content = "找到了 bug 点"),
                msg("final", content = "完成", isFinalAnswer = true),
            )
            val projected = projectArConversationTimeline(source)
            observations["ST1_ALL_TEXTS_VISIBLE"] = projected.joinToString("|") { it.key }
        }

        // ST1_BLOCKS_SPLIT_BY_VISIBLE
        run {
            val source = listOf(tool("toolA"), msg("mid", content = "中间"), tool("toolB"), question("q1"), tool("toolC"))
            val projected = projectArConversationTimeline(source)
            observations["ST1_BLOCKS_SPLIT_BY_VISIBLE"] = projected.count { it is ArTimelineItem.Process }.toString()
        }

        // ST1_TOOL_GROUP_KEPT / ST1_TOOL_GROUP_SIZE
        run {
            val projected = projectArConversationTimeline(listOf(tool("toolA"), tool("toolB")))
            val process = projected.single() as ArTimelineItem.Process
            observations["ST1_TOOL_GROUP_KEPT"] = process.items.joinToString("|") { it.key }
            observations["ST1_TOOL_GROUP_SIZE"] = (process.items.single() as ArTimelineItem.Tools).messages.size.toString()
        }

        // ST1_INTERACTION_BOUNDARY
        run {
            val source = listOf(tool("toolX"), question("q1"), tool("toolY"))
            val projected = projectArConversationTimeline(source)
            observations["ST1_INTERACTION_BOUNDARY"] = projected.joinToString("|") { it.key }
        }

        // ST1_CARDS_BOUNDARY
        run {
            val doc = msg("doc").copy(
                document = ArDocumentRef(
                    projectId = "proj",
                    docId = "doc-1",
                    title = "文档卡",
                    path = "projects/proj/documents/doc-1.md",
                    mimeType = "text/markdown",
                    lineCount = 10,
                    charCount = 100,
                ),
            )
            val diff = msg("diff").copy(
                turnDiffSummary = TurnDiffSummaryUi(
                    files = listOf(FileDiffSummaryUi("a.txt", "MODIFIED", 1, 1)),
                    totalAdditions = 1,
                    totalDeletions = 1,
                ),
            )
            val dispatch = msg("dispatch").copy(
                subagentEvent = ArSubagentEvent.Dispatched(listOf(ArAgentDispatchItem("job", "Review", "RESEARCHER"))),
            )
            val report = msg("report").copy(
                subagentEvent = ArSubagentEvent.Reported(ArAgentJob("job", "Review", "RESEARCHER", status = ArAgentStatus.SUCCESS)),
            )
            val source = listOf(tool("toolX"), doc, diff, dispatch, report, tool("toolY"))
            val projected = projectArConversationTimeline(source)
            observations["ST1_CARDS_BOUNDARY"] = projected.joinToString("|") { it.key }
        }

        // ST1_NO_DELIVERY_STILL_FOLDED
        run {
            val source = listOf(msg("u1", isUser = true, content = "你好"), tool("toolA"), msg("tA", content = "中途的话"))
            val projected = projectArConversationTimeline(source)
            observations["ST1_NO_DELIVERY_STILL_FOLDED"] = projected.joinToString("|") { it.key }
        }

        // ST1_REASONING_IN_BLOCK
        run {
            val reason = msg("reason1").copy(isReasoning = true)
            val source = listOf(reason, msg("final", content = "完成"))
            val projected = projectArConversationTimeline(source)
            observations["ST1_REASONING_IN_BLOCK"] = projected.joinToString("|") { it.key }
        }

        // ST1_ORDER_PRESERVED
        run {
            val source = listOf(
                msg("u1", isUser = true, content = "开始"),
                msg("t1", content = "第一段"),
                msg("reason1").copy(isReasoning = true),
                tool("toolA"),
                question("q1"),
                msg("doc").copy(
                    document = ArDocumentRef("proj", "doc-1", "文档卡", "projects/proj/documents/doc-1.md", "text/markdown", 10, 100),
                ),
                msg("dispatch").copy(
                    subagentEvent = ArSubagentEvent.Dispatched(listOf(ArAgentDispatchItem("job", "Review", "RESEARCHER"))),
                ),
                tool("toolB"),
                msg("t2", content = "第二段"),
            )
            val projected = projectArConversationTimeline(source)
            observations["ST1_ORDER_PRESERVED"] = (flatten(projected).map { it.id } == source.map { it.id }).toString()
        }

        println(
            Json.encodeToString(
                MapSerializer(String.serializer(), String.serializer()),
                observations.toMap(),
            ),
        )

        assertEquals("message:u1|message:t1|process:tool1|message:t2|message:final", observations["ST1_ALL_TEXTS_VISIBLE"])
        // 断言改为状态标量：数字串观测改为整型比对
        assertEquals(3, observations["ST1_BLOCKS_SPLIT_BY_VISIBLE"]?.toInt())
        assertEquals("tools:toolA", observations["ST1_TOOL_GROUP_KEPT"])
        assertEquals(2, observations["ST1_TOOL_GROUP_SIZE"]?.toInt())
        assertEquals("process:toolX|message:q1|process:toolY", observations["ST1_INTERACTION_BOUNDARY"])
        assertEquals(
            "process:toolX|message:doc|message:diff|message:dispatch|message:report|process:toolY",
            observations["ST1_CARDS_BOUNDARY"],
        )
        assertEquals("message:u1|process:toolA|message:tA", observations["ST1_NO_DELIVERY_STILL_FOLDED"])
        assertEquals("process:reason1|message:final", observations["ST1_REASONING_IN_BLOCK"])
        assertEquals("true", observations["ST1_ORDER_PRESERVED"])
    }

    private fun msg(
        id: String,
        turnId: String? = "turn",
        content: String = "",
        isUser: Boolean = false,
        isFinalAnswer: Boolean? = null,
    ) = ArMessageItem(
        id = id,
        isUser = isUser,
        authorName = if (isUser) "User" else "Mederi",
        content = content,
        turnId = turnId,
        isFinalAnswer = isFinalAnswer,
    )

    private fun tool(id: String, turnId: String? = "turn") =
        msg(id, turnId).copy(toolCall = ToolCallUi(id, "read_file", ToolCallState.Completed(output = "ok")))

    private fun question(id: String, turnId: String? = "turn") = msg(id, turnId).copy(
        interaction = ArConversationInteraction.Question(
            QuestionRequest(
                id = "q-$id",
                conversationId = "c1",
                questions = listOf(QuestionRequest.Question("k1", "选哪个？", listOf("A", "B"))),
            ),
        ),
    )

    private fun flatten(items: List<ArTimelineItem>): List<ArMessageItem> = items.flatMap { item ->
        when (item) {
            is ArTimelineItem.Message -> listOf(item.message)
            is ArTimelineItem.Tools -> item.messages
            is ArTimelineItem.Process -> flatten(item.items)
            is ArTimelineItem.Artifacts -> emptyList()
        }
    }
}
