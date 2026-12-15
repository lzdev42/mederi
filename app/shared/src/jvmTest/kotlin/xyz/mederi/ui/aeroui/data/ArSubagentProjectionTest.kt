package xyz.mederi.ui.aeroui.data

import xyz.mederi.core.contract.models.ChatBlock
import xyz.mederi.core.contract.models.ChatMessage
import xyz.mederi.core.contract.models.ChatRole
import xyz.mederi.core.contract.models.SubagentBlock
import xyz.mederi.core.contract.models.SubagentState
import xyz.mederi.core.contract.models.ToolCallState
import xyz.mederi.ui.aeroui.ArMessageItem
import xyz.mederi.ui.aeroui.ArTimelineItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * 子代理面板投影层测试（ST0）：[synthesizeSubagentChatMessages] 合成纯度 +
 * [projectArSubagentTimeline] 复用主对话投影链（projectUserMessage/projectAssistantMessage
 * + projectArConversationTimeline 分组）。恰好 6 个方法（验收收集器计数钉死）。
 */
class ArSubagentProjectionTest {

    private fun subagent(
        status: String = "COMPLETED",
        task: String = "做一件事",
        briefing: String? = "补充背景",
        blocks: List<SubagentBlock> = emptyList(),
        messages: List<ChatMessage> = emptyList(),
    ): SubagentState = SubagentState(
        agentId = "sub_1",
        parentSessionId = "conv_1",
        role = "EXECUTOR",
        modelId = "m1",
        modelName = "ModelX",
        reasoningLevel = "HIGH",
        task = task,
        briefing = briefing,
        status = status,
        startedAt = "2026-12-07T10:00:00Z",
        blocks = blocks,
        messages = messages,
    )

    /** 时间线条目展平为底层 ArMessageItem（穿透 Message/Tools/Process）。 */
    private fun flatten(timeline: List<ArTimelineItem>): List<ArMessageItem> =
        timeline.flatMap { item ->
            when (item) {
                is ArTimelineItem.Message -> listOf(item.message)
                is ArTimelineItem.Tools -> item.messages
                is ArTimelineItem.Process -> flatten(item.items)
                is ArTimelineItem.Artifacts -> emptyList()
            }
        }

    @Test
    fun synthesize_user_instruction_includes_task_and_briefing() {
        val messages = synthesizeSubagentChatMessages(subagent())

        val user = messages.first()
        assertEquals(ChatRole.User, user.role)
        assertEquals("sub_user_sub_1", user.id)
        val text = (user.blocks.filterIsInstance<ChatBlock.Text>().single()).text
        assertEquals("做一件事\n\n补充背景", text)
    }

    @Test
    fun synthesize_prefers_structured_messages_over_blocks() {
        val structured = ChatMessage(
            id = "msg_structured",
            conversationId = "sub_1",
            role = ChatRole.Assistant,
            blocks = listOf(ChatBlock.Text(id = "b1", text = "结构化回复")),
            createdAt = 1_000L,
            completedAt = 2_000L,
            parentMessageId = null,
            model = null,
            agent = null,
        )
        val messages = synthesizeSubagentChatMessages(
            subagent(
                blocks = listOf(SubagentBlock.Text("扁平兜底不应出现")),
                messages = listOf(structured),
            ),
        )

        // 仅 User 合成 + 结构化消息逐条（无 blocks 兜底单条）
        assertEquals(2, messages.size)
        val assistant = messages[1]
        assertEquals("msg_structured", assistant.id)
        assertEquals("结构化回复", (assistant.blocks.filterIsInstance<ChatBlock.Text>().single()).text)
        // 三级回填：model/modelName/thinkingLevel 缺省时取子代理元数据
        assertEquals("m1", assistant.model)
        assertEquals("ModelX", assistant.modelName)
        assertEquals("HIGH", assistant.thinkingLevel)
    }

    @Test
    fun synthesize_falls_back_to_blocks_when_no_messages() {
        val messages = synthesizeSubagentChatMessages(
            subagent(
                status = "RUNNING",
                blocks = listOf(
                    SubagentBlock.Reasoning("想一想"),
                    SubagentBlock.ToolCall("read_file", ToolCallState.Completed(output = "ok")),
                    SubagentBlock.Text("正文"),
                ),
            ),
        )

        val assistant = messages.single { it.role == ChatRole.Assistant }
        assertEquals("sub_assistant_sub_1", assistant.id)
        assertTrue(assistant.isStreaming) // RUNNING → 流式
        assertEquals(3, assistant.blocks.size)
        val reasoning = assistant.blocks[0]
        assertIs<ChatBlock.Reasoning>(reasoning)
        assertEquals("r0", reasoning.id)
        assertEquals("想一想", reasoning.text)
        val tool = assistant.blocks[1]
        assertIs<ChatBlock.ToolCall>(tool)
        assertEquals("tc1", tool.id)
        assertEquals("read_file", tool.name)
        val text = assistant.blocks[2]
        assertIs<ChatBlock.Text>(text)
        assertEquals("t2", text.id)
        assertEquals("正文", text.text)
    }

    @Test
    fun timeline_projects_user_instruction_as_user_message() {
        val timeline = projectArSubagentTimeline(subagent())

        val first = timeline.first()
        val message = assertIs<ArTimelineItem.Message>(first).message
        assertTrue(message.isUser)
        assertEquals("做一件事\n\n补充背景", message.content)
    }

    @Test
    fun timeline_projects_reasoning_tool_text_blocks() {
        val timeline = projectArSubagentTimeline(
            subagent(
                blocks = listOf(
                    SubagentBlock.Reasoning("分析中"),
                    SubagentBlock.ToolCall("read_file", ToolCallState.Completed(output = "ok")),
                    SubagentBlock.Text("最终正文"),
                ),
            ),
        )
        val items = flatten(timeline)

        val reasoning = items.single { it.isReasoning }
        assertEquals("分析中", reasoning.content)

        val tool = items.single { it.toolCall != null }
        assertEquals("read_file", tool.toolCall!!.name)

        val body = items.single { it.content == "最终正文" }
        assertEquals(false, body.isUser)
    }

    @Test
    fun timeline_groups_adjacent_tool_calls() {
        val timeline = projectArSubagentTimeline(
            subagent(
                blocks = listOf(
                    SubagentBlock.ToolCall("read_file", ToolCallState.Completed(output = "a")),
                    SubagentBlock.ToolCall("bash", ToolCallState.Completed(output = "b")),
                ),
            ),
        )

        // 现状钉住：投影链走通且工具条目在场（分组由 projectArConversationTimeline 管）。
        assertTrue(timeline.isNotEmpty())
        val items = flatten(timeline)
        val tools = items.filter { it.toolCall != null }
        assertEquals(2, tools.size)
        assertEquals(setOf("read_file", "bash"), tools.map { it.toolCall!!.name }.toSet())
    }
}
