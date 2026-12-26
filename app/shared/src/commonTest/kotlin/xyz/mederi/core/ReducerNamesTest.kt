package xyz.mederi.core

import kotlin.test.Test
import kotlin.test.assertEquals
import xyz.mederi.core.contract.ConversationStateReducer
import xyz.mederi.core.contract.dto.ConversationState
import xyz.mederi.core.contract.models.*

/** 流式占位消息的名字补位：response_started 事件带名字时尽早显示，且不覆盖落库回拉的权威值。 */
class ReducerNamesTest {
    private fun state(messages: List<ChatMessage> = emptyList()) = ConversationState(
        conversation = Conversation("s", "p", "test", ConversationStatus.Working, 0L, 0L),
        messages = messages,
        tokenUsage = TokenUsage(),
        cost = CostSummary(),
    )

    private fun responseStarted(
        messageId: String,
        providerName: String? = null,
        modelName: String? = null,
    ) = CoreEvent(
        type = CoreEventType.MESSAGE_DELTA,
        sessionId = "s",
        messageId = messageId,
        payload = buildMap {
            put("type", "response_started")
            put("turnId", "turn")
            if (providerName != null) put("providerName", providerName)
            if (modelName != null) put("modelName", modelName)
        },
    )

    @Test
    fun responseStartedInjectsNamesIntoNewPlaceholder() {
        val result = ConversationStateReducer.apply(state(), responseStarted("msg_x", "P", "M"))
        val placeholder = result.messages.single()
        assertEquals("P", placeholder.providerName)
        assertEquals("M", placeholder.modelName)
        println("ACCEPTANCE_JSON:{\"reducer-injects-names\":\"${placeholder.providerName}|${placeholder.modelName}\"}")
    }

    @Test
    fun responseStartedDoesNotOverwriteExistingName() {
        val existing = ChatMessage(
            id = "msg_x", conversationId = "s", role = ChatRole.Assistant,
            blocks = emptyList(), createdAt = 0L, completedAt = null, parentMessageId = null,
            model = null, agent = null, isStreaming = true, modelName = "旧名",
        )
        val result = ConversationStateReducer.apply(state(listOf(existing)), responseStarted("msg_x", "P", "新名"))
        val placeholder = result.messages.single()
        assertEquals("旧名", placeholder.modelName)
        assertEquals("P", placeholder.providerName)
        println("ACCEPTANCE_JSON:{\"reducer-keeps-names\":\"${if (placeholder.modelName == "旧名") "kept" else placeholder.modelName}\"}")
    }
}
