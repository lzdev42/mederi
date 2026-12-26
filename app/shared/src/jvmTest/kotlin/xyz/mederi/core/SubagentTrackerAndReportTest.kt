package xyz.mederi.core

import xyz.mederi.core.contract.SubagentTracker
import xyz.mederi.core.contract.models.CoreEvent
import xyz.mederi.core.contract.models.CoreEventType
import xyz.mederi.core.contract.models.SubagentBlock
import xyz.mederi.core.contract.models.SubagentState
import xyz.mederi.core.contract.models.ToolCallState
import xyz.mederi.ui.SubagentReportMarkdown
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * P4 ViewModel 层纯逻辑锁定：
 * - SubagentTracker：STARTED 建缓存对象（全量元数据）→ 终态覆盖 status；乱序终态安全跳过
 * - SubagentReportMarkdown：subagent（统一工具名） / wait_agent / agent_status（旧名兼容）
 *   的 COMPLETED 结果 → markdown；其他工具 / 未完成 / 坏 JSON → null
 */
class SubagentTrackerAndReportTest {

    private fun event(type: CoreEventType, agentId: String, vararg payload: Pair<String, String>) =
        CoreEvent(
            type = type,
            sessionId = "sess_parent",
            payload = mapOf("agentId" to agentId, *payload),
            timestamp = "2026-09-19T10:00:00Z"
        )

    @Test
    fun `tracker builds state from started and applies terminal status`() {
        var states: Map<String, SubagentState> = emptyMap()

        states = SubagentTracker.apply(states, event(
            CoreEventType.SUBAGENT_STARTED, "sub_1",
            "role" to "EXECUTOR", "modelId" to "m1", "modelName" to "ModelB",
            "reasoningLevel" to "HIGH", "task" to "implement X", "briefing" to "watch Y"
        ))

        val s = states.getValue("sub_1")
        assertEquals("sess_parent", s.parentSessionId)
        assertEquals("EXECUTOR", s.role)
        assertEquals("ModelB", s.modelName)
        assertEquals("HIGH", s.reasoningLevel)
        assertEquals("implement X", s.task)
        assertEquals("watch Y", s.briefing)
        assertEquals("RUNNING", s.status)

        states = SubagentTracker.apply(states, event(CoreEventType.SUBAGENT_COMPLETED, "sub_1"))
        assertEquals("COMPLETED", states.getValue("sub_1").status)

        // 乱序终态（无 STARTED 的 agentId）安全跳过，不抛错不建条目
        states = SubagentTracker.apply(states, event(CoreEventType.SUBAGENT_STOPPED, "sub_unknown"))
        assertTrue("sub_unknown" !in states)

        // 非子代理事件原样返回
        val unchanged = SubagentTracker.apply(states, CoreEvent(
            type = CoreEventType.MESSAGE_DELTA, sessionId = "sess_parent", timestamp = "t"
        ))
        assertEquals(states, unchanged)
    }

    @Test
    fun `tracker accumulates outputText from message deltas without truncation`() {
        var states: Map<String, SubagentState> = emptyMap()

        // STARTED
        states = SubagentTracker.apply(states, event(
            CoreEventType.SUBAGENT_STARTED, "sub_out",
            "role" to "EXECUTOR", "modelId" to "m1", "modelName" to "ModelA",
            "task" to "test task"
        ))

        // PROGRESS: 正文 delta（isMessage=true）→ 应累积到 outputText
        states = SubagentTracker.apply(states, event(
            CoreEventType.SUBAGENT_PROGRESS, "sub_out",
            "activity" to "OUTPUT", "delta" to "Hello ", "isMessage" to "true"
        ))
        states = SubagentTracker.apply(states, event(
            CoreEventType.SUBAGENT_PROGRESS, "sub_out",
            "activity" to "OUTPUT", "delta" to "world!", "isMessage" to "true"
        ))

        val s = states.getValue("sub_out")
        assertEquals("Hello world!", s.outputText)
    }

    @Test
    fun `tracker does not accumulate non-message deltas into outputText`() {
        var states: Map<String, SubagentState> = emptyMap()

        states = SubagentTracker.apply(states, event(
            CoreEventType.SUBAGENT_STARTED, "sub_nm",
            "role" to "EXECUTOR", "task" to "test"
        ))

        // 推理 delta（isMessage 不为 true）→ 不应累积到 outputText
        states = SubagentTracker.apply(states, event(
            CoreEventType.SUBAGENT_PROGRESS, "sub_nm",
            "activity" to "THINKING", "delta" to "thinking content"
        ))

        val s = states.getValue("sub_nm")
        assertNull(s.outputText)
    }

    @Test
    fun `tracker accumulates reasoning tool and text blocks from progress events`() {
        var states: Map<String, SubagentState> = emptyMap()
        states = SubagentTracker.apply(states, event(
            CoreEventType.SUBAGENT_STARTED, "sub_blk",
            "role" to "EXECUTOR", "task" to "do work"
        ))
        // 推理 delta
        states = SubagentTracker.apply(states, event(
            CoreEventType.SUBAGENT_PROGRESS, "sub_blk",
            "activity" to "THINKING", "delta" to "reasoning "
        ))
        states = SubagentTracker.apply(states, event(
            CoreEventType.SUBAGENT_PROGRESS, "sub_blk",
            "activity" to "THINKING", "delta" to "more"
        ))
        // 工具调用
        states = SubagentTracker.apply(states, event(
            CoreEventType.SUBAGENT_PROGRESS, "sub_blk",
            "activity" to "TOOL_CALL", "tool" to "read_file"
        ))
        // 正文
        states = SubagentTracker.apply(states, event(
            CoreEventType.SUBAGENT_PROGRESS, "sub_blk",
            "activity" to "OUTPUT", "delta" to "Hello", "isMessage" to "true"
        ))

        val blocks = states.getValue("sub_blk").blocks
        assertEquals(3, blocks.size)
        assertTrue(blocks[0] is SubagentBlock.Reasoning)
        assertEquals("reasoning more", (blocks[0] as SubagentBlock.Reasoning).text)
        assertTrue(blocks[1] is SubagentBlock.ToolCall)
        assertEquals("read_file", (blocks[1] as SubagentBlock.ToolCall).name)
        assertTrue((blocks[1] as SubagentBlock.ToolCall).state is ToolCallState.Running)
        assertTrue(blocks[2] is SubagentBlock.Text)
        assertEquals("Hello", (blocks[2] as SubagentBlock.Text).text)
    }

    @Test
    fun `tracker converges running toolcall to completed on terminal event`() {
        var states: Map<String, SubagentState> = emptyMap()
        states = SubagentTracker.apply(states, event(
            CoreEventType.SUBAGENT_STARTED, "sub_term",
            "role" to "EXECUTOR", "task" to "x"
        ))
        states = SubagentTracker.apply(states, event(
            CoreEventType.SUBAGENT_PROGRESS, "sub_term",
            "activity" to "TOOL_CALL", "tool" to "bash"
        ))
        // 终态前：ToolCall 块为 Running
        assertTrue((states.getValue("sub_term").blocks.last() as SubagentBlock.ToolCall).state is ToolCallState.Running)
        // 终态：收敛为 Completed
        states = SubagentTracker.apply(states, event(CoreEventType.SUBAGENT_COMPLETED, "sub_term"))
        val tc = states.getValue("sub_term").blocks.last() as SubagentBlock.ToolCall
        assertTrue(tc.state is ToolCallState.Completed)
    }

    @Test
    fun `tracker outputText stays in sync with text blocks`() {
        var states: Map<String, SubagentState> = emptyMap()
        states = SubagentTracker.apply(states, event(
            CoreEventType.SUBAGENT_STARTED, "sub_sync",
            "role" to "EXECUTOR", "task" to "x"
        ))
        states = SubagentTracker.apply(states, event(
            CoreEventType.SUBAGENT_PROGRESS, "sub_sync",
            "activity" to "OUTPUT", "delta" to "A", "isMessage" to "true"
        ))
        states = SubagentTracker.apply(states, event(
            CoreEventType.SUBAGENT_PROGRESS, "sub_sync",
            "activity" to "OUTPUT", "delta" to "B", "isMessage" to "true"
        ))
        val s = states.getValue("sub_sync")
        assertEquals("AB", s.outputText)
        assertEquals(1, s.blocks.size)
        assertTrue(s.blocks[0] is SubagentBlock.Text)
        assertEquals("AB", (s.blocks[0] as SubagentBlock.Text).text)
    }

}
