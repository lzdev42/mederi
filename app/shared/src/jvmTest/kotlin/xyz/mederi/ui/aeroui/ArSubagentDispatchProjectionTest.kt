package xyz.mederi.ui.aeroui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import xyz.mederi.core.contract.dto.ConversationSnapshot
import xyz.mederi.core.contract.models.ChatBlock
import xyz.mederi.core.contract.models.ChatMessage
import xyz.mederi.core.contract.models.ChatRole
import xyz.mederi.core.contract.models.Conversation
import xyz.mederi.core.contract.models.ConversationStatus
import xyz.mederi.core.contract.models.CostSummary
import xyz.mederi.core.contract.models.TokenUsage
import xyz.mederi.core.contract.models.ToolCallState
import xyz.mederi.ui.aeroui.data.projectArMessages

/**
 * ArUI 派发卡数据源：core 没有 DISPATCHED 型 event_message，
 * 必须从已完成的 subagent SPAWN 工具调用投影（与老 UI SubagentCallsBlock 同源）。
 */
class ArSubagentDispatchProjectionTest {

    @Test
    fun dispatch_projected_from_spawn_call() {
        val items = project(
            spawnCall("b1", action = "SPAWN", task = "修复登录页", output = SPAWN_OUTPUT_1),
        )
        val dispatches = dispatches(items)
        println("dispatch_projected_from_spawn_call=${dispatches.size}")

        assertEquals(1, dispatches.size)
        assertEquals("sub_1", dispatches.single().agents.single().id)
        assertEquals("EXECUTOR", dispatches.single().agents.single().role)
        // 派发卡紧跟对应工具条目，而不是插在其前面或消息尾部
        val toolIndex = items.indexOfFirst { it.id == "m-spawn_b1" }
        assertTrue(toolIndex >= 0, "工具条目应存在：${items.map { it.id }}")
        assertEquals("m-spawn_b1_dispatch", items.getOrNull(toolIndex + 1)?.id)
    }

    @Test
    fun failed_spawn_not_projected() {
        val items = project(
            spawnCall("b1", action = "SPAWN", task = "修复登录页", output = SPAWN_OUTPUT_1),
            spawnCall("b2", action = "SPAWN", task = "越界任务", output = "Error: subtask index out of range"),
        )
        val failedDispatches = items.filter { it.id == "m-spawn_b2_dispatch" }
            .mapNotNull { it.subagentEvent }
            .filterIsInstance<ArSubagentEvent.Dispatched>()
        println("failed_spawn_not_projected=${failedDispatches.size}")

        assertEquals(0, failedDispatches.size, "Error: 输出的 SPAWN 调用不得产出派发卡")
        assertEquals(1, dispatches(items).size, "成功的 SPAWN 仍应出卡，失败调用不能污染同批投影")
    }

    @Test
    fun dispatch_item_name() {
        val dispatches = dispatches(project(
            spawnCall("b1", action = "SPAWN", task = "修复登录页", output = SPAWN_OUTPUT_1),
        ))
        println("dispatch_item_name=${dispatches.firstOrNull()?.agents?.firstOrNull()?.name.orEmpty()}")

        assertEquals("修复登录页", dispatches.single().agents.single().name)
    }

    @Test
    fun researcher_spawn_projected() {
        val items = project(
            spawnCall("b3", action = "SPAWN_RESEARCHER", task = "调研登录模块", output = SPAWN_OUTPUT_2),
        )
        val dispatches = dispatches(items)
        println("researcher_spawn_projected=${dispatches.size}")

        assertEquals(1, dispatches.size)
        val agent = dispatches.single().agents.single()
        assertEquals("sub_2", agent.id)
        assertEquals("RESEARCHER", agent.role)
        val toolIndex = items.indexOfFirst { it.id == "m-spawn_b3" }
        assertTrue(toolIndex >= 0, "工具条目应存在：${items.map { it.id }}")
        assertEquals("m-spawn_b3_dispatch", items.getOrNull(toolIndex + 1)?.id)
    }

    private companion object {
        const val SPAWN_OUTPUT_1 = """{"agentId":"sub_1","status":"RUNNING","modelName":"m"}"""
        const val SPAWN_OUTPUT_2 = """{"agentId":"sub_2","status":"RUNNING","modelName":"m"}"""
        const val NOW = 1_700_000_000_000L

        fun spawnCall(
            blockId: String,
            action: String,
            output: String,
            task: String = "",
        ) = ChatBlock.ToolCall(
            id = blockId,
            name = "subagent",
            state = ToolCallState.Completed(
                input = buildMap {
                    put("action", action)
                    if (task.isNotEmpty()) put("task", task)
                },
                output = output,
            ),
        )

        fun project(vararg blocks: ChatBlock): List<ArMessageItem> {
            val message = ChatMessage(
                id = "m-spawn",
                conversationId = "conv-1",
                role = ChatRole.Assistant,
                blocks = blocks.toList(),
                createdAt = NOW,
                completedAt = NOW,
                parentMessageId = null,
                model = null,
                agent = null,
                modelName = "模型",
            )
            return projectArMessages(
                ConversationSnapshot(
                    conversation = Conversation(
                        id = "conv-1",
                        projectId = "p1",
                        title = "任务",
                        status = ConversationStatus.Idle,
                        createdAt = NOW,
                        updatedAt = NOW,
                    ),
                    messages = listOf(message),
                    tokenUsage = TokenUsage(),
                    cost = CostSummary(),
                ),
            )
        }

        fun dispatches(items: List<ArMessageItem>) =
            items.mapNotNull { it.subagentEvent }.filterIsInstance<ArSubagentEvent.Dispatched>()
    }
}
