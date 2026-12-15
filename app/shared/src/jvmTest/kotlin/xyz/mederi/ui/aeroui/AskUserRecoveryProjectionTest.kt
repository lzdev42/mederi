package xyz.mederi.ui.aeroui

import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.test.AfterTest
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
import xyz.mederi.ui.aeroui.interaction.ArConversationInteraction

/**
 * ask_user 重启恢复卡判定（2026-12-14 用户拍板）：
 * - 没有结果（未回答/未拒绝）+ 仍是会话最后一条内容 + 无内存挂起 + 不在运行中 → 出卡；
 * - 用户在其后发过消息 → 视为作废，不出卡；
 * - 运行中（Working）→ 只由内存 requester 出卡，恢复卡不出（防双卡）。
 *
 * 观测落档 `app/shared/build/ask-recovery-test.json`（JUnit 每用例新实例，容器放 companion）。
 */
class AskUserRecoveryProjectionTest {

    private companion object {
        const val NOW = 1_700_000_000_000L
        const val QUESTIONS_JSON =
            """[{"id":"q1","prompt":"选哪个","options":["A","B"],"multiSelect":false}]"""
        val observations = ConcurrentHashMap<String, Int>()
        val output = File("build/ask-recovery-test.json")
    }

    @AfterTest
    fun dump() {
        File("build").mkdirs()
        output.writeText(
            observations.toSortedMap().entries.joinToString(prefix = "{", postfix = "}") { "\"${it.key}\": ${it.value}" },
            Charsets.UTF_8
        )
    }

    @Test
    fun `restarted_question_card_answerable`() {
        val assistant = message(
            "m-ask",
            ChatRole.Assistant,
            listOf(ChatBlock.ToolCall("b1", "ask_user", ToolCallState.Pending(mapOf("questions" to QUESTIONS_JSON)))),
        )
        val items = projectArMessages(snapshot(conversation = conversation(ConversationStatus.Idle), messages = listOf(assistant)))

        val cards = items.mapNotNull { it.interaction }.filterIsInstance<ArConversationInteraction.Question>()
        observations["restarted_question_card_answerable"] = cards.size
        assertEquals(1, cards.size, "IDLE 会话 + 最后一条无结果 ask_user → 必须恢复一张答题卡")
        val request = cards.single().request
        assertTrue(request.id.isNotBlank(), "恢复卡 id 必须非空（可提交）")
        assertEquals(1, request.questions.size)
        assertEquals("选哪个", request.questions[0].prompt)
        // 卡紧跟该工具行
        val ids = items.map { it.id }
        assertEquals("question_${request.id}", ids[ids.indexOf("m-ask_b1") + 1])
    }

    @Test
    fun `superseded_question_no_card`() {
        val assistant = message(
            "m-ask",
            ChatRole.Assistant,
            listOf(ChatBlock.ToolCall("b1", "ask_user", ToolCallState.Pending(mapOf("questions" to QUESTIONS_JSON)))),
        )
        // 用户在该 ask_user 之后发了消息 → 提问作废
        val laterUser = message("m-user", ChatRole.User, listOf(ChatBlock.Text("b2", "不用了，我们继续")))
        val items = projectArMessages(
            snapshot(conversation = conversation(ConversationStatus.Idle), messages = listOf(assistant, laterUser))
        )

        val cards = items.mapNotNull { it.interaction }.filterIsInstance<ArConversationInteraction.Question>()
        observations["superseded_question_no_card"] = cards.size
        assertEquals(0, cards.size, "用户在其后发过消息，旧提问视为作废，不得出卡")
    }

    @Test
    fun `working_session_no_recovery_card`() {
        val assistant = message(
            "m-ask",
            ChatRole.Assistant,
            listOf(ChatBlock.ToolCall("b1", "ask_user", ToolCallState.Running(mapOf("questions" to QUESTIONS_JSON)))),
        )
        val items = projectArMessages(
            snapshot(conversation = conversation(ConversationStatus.Working), messages = listOf(assistant))
        )

        val cards = items.mapNotNull { it.interaction }.filterIsInstance<ArConversationInteraction.Question>()
        observations["working_session_no_recovery_card"] = cards.size
        assertEquals(0, cards.size, "运行中由内存 pendingQuestion 驱动，恢复卡不得重复出卡")
    }

    // ─────────────────────────── 构造辅助 ───────────────────────────

    private fun conversation(status: ConversationStatus) = Conversation(
        id = "conv-1",
        projectId = "p1",
        title = "任务",
        status = status,
        createdAt = NOW - 86_400_000L,
        updatedAt = NOW,
    )

    private fun message(
        id: String,
        role: ChatRole,
        blocks: List<ChatBlock>,
    ) = ChatMessage(
        id = id,
        conversationId = "conv-1",
        role = role,
        blocks = blocks,
        createdAt = NOW,
        completedAt = NOW,
        parentMessageId = null,
        model = null,
        agent = null,
        hiddenFromUi = false,
        modelName = "模型",
        providerName = "供应商",
    )

    private fun snapshot(
        conversation: Conversation,
        messages: List<ChatMessage>,
    ) = ConversationSnapshot(
        conversation = conversation,
        messages = messages,
        tokenUsage = TokenUsage(),
        cost = CostSummary(),
    )
}
