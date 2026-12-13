package xyz.mederi.core.bridge

import xyz.mederi.core.contract.models.Conversation
import xyz.mederi.core.contract.models.ConversationStatus
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 整表重读活跃叠加的行为钉死：`refreshProjects()` 在阶段交付（主 turn 结束、子代理仍在跑）
 * 后重读 DB/远端真值，必须按子代理存续叠加 Working，否则活跃会话列表误报闲置（回归案例）。
 */
class RuntimeConversationLivenessTest {

    private fun conversation(status: ConversationStatus) = Conversation(
        id = "c1",
        projectId = "p1",
        title = "任务",
        status = status,
        createdAt = 0L,
        updatedAt = 0L,
    )

    @Test
    fun `running subagents keep idle conversation working`() {
        // 回归案例：DB 真值 Idle（阶段交付后 turn 已结束）+ 子代理仍在跑 → 叠加为 Working
        val out = conversation(ConversationStatus.Idle)
            .withRuntimeLiveness(isWaitingUser = false, hasRunningSubagents = true)
        assertEquals(ConversationStatus.Working, out.status)
    }

    @Test
    fun `no running subagents keeps idle`() {
        val out = conversation(ConversationStatus.Idle)
            .withRuntimeLiveness(isWaitingUser = false, hasRunningSubagents = false)
        assertEquals(ConversationStatus.Idle, out.status)
    }

    @Test
    fun `waiting user takes precedence over subagents`() {
        val out = conversation(ConversationStatus.Working)
            .withRuntimeLiveness(isWaitingUser = true, hasRunningSubagents = true)
        assertEquals(ConversationStatus.WaitingUser, out.status)
    }

    @Test
    fun `subagents do not mask error`() {
        val out = conversation(ConversationStatus.Error)
            .withRuntimeLiveness(isWaitingUser = false, hasRunningSubagents = true)
        assertEquals(ConversationStatus.Error, out.status)
    }

    @Test
    fun `working status preserved and other fields untouched`() {
        val origin = conversation(ConversationStatus.Working)
        val out = origin.withRuntimeLiveness(isWaitingUser = false, hasRunningSubagents = true)
        assertEquals(origin, out)
    }
}
