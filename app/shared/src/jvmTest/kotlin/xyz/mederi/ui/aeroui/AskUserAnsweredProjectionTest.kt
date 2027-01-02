package xyz.mederi.ui.aeroui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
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
import xyz.mederi.ui.common.parseAskItems

/**
 * 已完成 ask_user 的只读问答卡投影：
 * - 有结果（Completed）→ 紧跟该工具条目出「已回答 / 已拒绝」卡，答案按题对齐；
 * - 结果原文是拒绝句 → declined 卡（无答案）；
 * - 结果/入参解析不了 → 不出卡（不造数据），工具条目照旧。
 */
class AskUserAnsweredProjectionTest {

    private companion object {
        const val NOW = 1_700_000_000_000L
        const val QUESTIONS_JSON =
            """[{"id":"q1","prompt":"用哪种方式修？","options":["方案 A","方案 B"],"multiSelect":false},""" +
                """{"id":"q2","prompt":"还有别的要求吗？","options":[],"multiSelect":false}]"""
        const val DECLINED = "User declined to answer the questions."
        const val DECLINED_WITH_REASON =
            """{"answers":[],"declined":true,"declineReason":"不想改"}"""
    }

    @Test
    fun readsDeclineReasonAndKeepsLegacyCompatibility() {
        val declinedCard = projectArMessages(
            snapshot(
                listOf(
                    assistantWithAsk(
                        ToolCallState.Completed(
                            input = mapOf("questions" to QUESTIONS_JSON),
                            output = DECLINED_WITH_REASON,
                        ),
                    ),
                ),
            ),
        ).mapNotNull { it.interaction }.filterIsInstance<ArConversationInteraction.Question>().single()
        val legacyCard = projectArMessages(
            snapshot(listOf(assistantWithAsk(ToolCallState.Completed(mapOf("questions" to QUESTIONS_JSON), DECLINED))))
        ).mapNotNull { it.interaction }.filterIsInstance<ArConversationInteraction.Question>().single()
        val answeredResult = """
            {"answers":[{"questionId":"q2","answers":["尽量别再开新面板"]},{"questionId":"q1","answers":["方案 B"]}]}
        """.trimIndent()
        val answeredCard = projectArMessages(
            snapshot(listOf(assistantWithAsk(ToolCallState.Completed(mapOf("questions" to QUESTIONS_JSON), answeredResult))))
        ).mapNotNull { it.interaction }.filterIsInstance<ArConversationInteraction.Question>().single()
        val badDataCards = projectArMessages(
            snapshot(
                listOf(
                    assistantWithAsk(
                        ToolCallState.Completed(mapOf("questions" to QUESTIONS_JSON), "Error: not available"),
                    ),
                ),
            ),
        ).mapNotNull { it.interaction }.filterIsInstance<ArConversationInteraction.Question>()
        val toolRowDeclined = parseAskItems(
            mapOf("questions" to QUESTIONS_JSON),
            DECLINED_WITH_REASON,
        ).first().isDeclined

        val declinedFlag = declinedCard.declined.toString()
        val reason = declinedCard.declineReason ?: "none"
        val legacyDeclined = legacyCard.declined.toString()
        val legacyNoReason = legacyCard.declineReason ?: "none"
        val answered = answeredCard.answers!!.first().first()
        val badData = badDataCards.size.toString()
        val toolRow = toolRowDeclined.toString()
        println("""{"ST1_DECLINED_FLAG":"$declinedFlag","ST1_DECLINED_REASON":"$reason","ST1_LEGACY_DECLINED":"$legacyDeclined","ST1_LEGACY_NO_REASON":"$legacyNoReason","ST1_ANSWERED":"$answered","ST1_BAD_DATA":"$badData","ST1_TOOLROW_DECLINED":"$toolRow"}""")
    }

    @Test
    fun `answered question renders readonly card right after tool row`() {
        // 答案按 questionId 对齐（故意把 q2 放前面，验证按题对齐而不是按出现顺序）
        val result = """
            {"answers":[{"questionId":"q2","answers":["尽量别再开新面板"]},{"questionId":"q1","answers":["方案 B"]}]}
        """.trimIndent()
        val items = projectArMessages(
            snapshot(
                listOf(
                    assistantWithAsk(
                        ToolCallState.Completed(
                            input = mapOf("questions" to QUESTIONS_JSON),
                            output = result,
                        ),
                    ),
                )
            )
        )

        val cards = items.mapNotNull { it.interaction }.filterIsInstance<ArConversationInteraction.Question>()
        assertEquals(1, cards.size, "已完成的 ask_user 必须出一张只读问答卡")
        val card = cards.single()
        assertEquals(false, card.declined)
        assertEquals(2, card.request.questions.size)
        assertEquals("用哪种方式修？", card.request.questions[0].prompt)
        assertEquals(listOf(listOf("方案 B"), listOf("尽量别再开新面板")), card.answers, "答案必须按题目顺序对齐")
        // 卡紧跟 ask_user 工具条目之后，且工具条目仍在（工具行不删）
        val ids = items.map { it.id }
        val toolIndex = ids.indexOf("m-ask_b1")
        assertTrue(toolIndex >= 0, "ask_user 工具条目必须保留")
        assertEquals("question_answered_b1", ids[toolIndex + 1], "已答卡必须紧跟对应工具条目")
    }

    @Test
    fun `declined question renders declined card without answers`() {
        val items = projectArMessages(
            snapshot(listOf(assistantWithAsk(ToolCallState.Completed(mapOf("questions" to QUESTIONS_JSON), DECLINED))))
        )
        val card = items.mapNotNull { it.interaction }
            .filterIsInstance<ArConversationInteraction.Question>()
            .singleOrNull()
        assertNotNull(card, "拒绝回答也要出一张已拒卡")
        assertEquals(true, card.declined)
        assertEquals(emptyList(), card.answers)
        assertEquals(2, card.request.questions.size)
    }

    @Test
    fun `unparseable result or input produces no card`() {
        // 结果不是拒绝句也不是可解析 JSON（如工具自身报错文案）
        val badResult = projectArMessages(
            snapshot(listOf(assistantWithAsk(ToolCallState.Completed(mapOf("questions" to QUESTIONS_JSON), "Error: not available"))))
        )
        assertEquals(
            0,
            badResult.mapNotNull { it.interaction }.filterIsInstance<ArConversationInteraction.Question>().size,
            "结果解析不了时不得出卡",
        )
        assertTrue(badResult.any { it.id == "m-ask_b1" }, "工具条目仍在")
        // 入参 questions 不是合法 JSON
        val badInput = projectArMessages(
            snapshot(listOf(assistantWithAsk(ToolCallState.Completed(mapOf("questions" to "not-json"), DECLINED))))
        )
        assertEquals(
            0,
            badInput.mapNotNull { it.interaction }.filterIsInstance<ArConversationInteraction.Question>().size,
            "入参解析不了时不得出卡",
        )
    }

    private fun assistantWithAsk(state: ToolCallState) = ChatMessage(
        id = "m-ask",
        conversationId = "conv-1",
        role = ChatRole.Assistant,
        blocks = listOf(ChatBlock.ToolCall("b1", "ask_user", state)),
        createdAt = NOW,
        completedAt = NOW,
        parentMessageId = null,
        model = null,
        agent = null,
    )

    private fun snapshot(messages: List<ChatMessage>) = ConversationSnapshot(
        conversation = Conversation(
            id = "conv-1",
            projectId = "p1",
            title = "任务",
            status = ConversationStatus.Idle,
            createdAt = NOW - 86_400_000L,
            updatedAt = NOW,
        ),
        messages = messages,
        tokenUsage = TokenUsage(),
        cost = CostSummary(),
    )
}
