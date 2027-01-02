package xyz.mederi.core.contract

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import xyz.mederi.core.bridge.toContract
import xyz.mederi.core.contract.dto.ConversationSnapshot
import xyz.mederi.core.contract.models.ChatBlock
import xyz.mederi.core.contract.models.ChatMessage
import xyz.mederi.core.contract.models.ChatRole
import xyz.mederi.core.contract.models.Conversation
import xyz.mederi.core.contract.models.ConversationStatus
import xyz.mederi.core.contract.models.CoreEvent
import xyz.mederi.core.contract.models.CoreEventType
import xyz.mederi.core.contract.models.CostSummary
import xyz.mederi.core.contract.models.QuestionRequest
import xyz.mederi.core.contract.models.TokenUsage
import xyz.mederi.core.contract.models.ToolCallState
import xyz.mederi.ui.aeroui.data.projectArMessages
import xyz.mederi.ui.aeroui.interaction.ArConversationInteraction

/** ask_user description 在契约 DTO / 事件解码 / 已答投影 / 桥层映射上的观测用例。 */
class AskUserDescriptionFlowTest {

    @Test
    fun flow_contract_default_empty() {
        val actual = QuestionRequest.Question(id = "q", prompt = "p").description
        val observed = if (actual.isEmpty()) "empty" else actual
        assertEquals("empty", observed)
        emit("flow_contract_default_empty", observed)
    }

    @Test
    fun flow_reducer_event_carries() {
        val event = questionEvent(
            """[{"id":"q1","prompt":"p","description":"desc-alpha","options":[],"multiSelect":false}]"""
        )
        val pq = SnapshotReducer.apply(initialSnapshot(), event).pendingQuestion
        val observed = pq?.questions?.firstOrNull()?.description ?: "no-card"
        assertEquals("desc-alpha", observed)
        emit("flow_reducer_event_carries", observed)
    }

    @Test
    fun flow_reducer_legacy_event() {
        val event = questionEvent(
            """[{"id":"q1","prompt":"p","options":[],"multiSelect":false}]"""
        )
        val pq = SnapshotReducer.apply(initialSnapshot(), event).pendingQuestion
        val observed = when {
            pq == null -> "no-card"
            pq.questions.firstOrNull()?.description?.isEmpty() == true -> "legacy-empty"
            else -> pq.questions[0].description
        }
        assertEquals(true, pq != null, "旧事件无 description 也必须投影出提问卡")
        assertEquals("", pq!!.questions[0].description)
        emit("flow_reducer_legacy_event", observed)
    }

    @Test
    fun flow_projection_answered_carries() {
        val questionsJson =
            """[{"id":"q1","prompt":"p","description":"desc-bravo","options":["A","B"],"multiSelect":false}]"""
        val card = answeredCard(questionsJson)
        val observed = card?.request?.questions?.firstOrNull()?.description ?: "no-card"
        assertEquals("desc-bravo", observed)
        emit("flow_projection_answered_carries", observed)
    }

    @Test
    fun flow_projection_legacy_args() {
        val questionsJson =
            """[{"id":"q1","prompt":"p","options":["A","B"],"multiSelect":false}]"""
        val card = answeredCard(questionsJson)
        val observed = when {
            card == null -> "no-card"
            card.request.questions.firstOrNull()?.description?.isEmpty() == true -> "legacy-empty"
            else -> card.request.questions[0].description
        }
        assertEquals(true, card != null, "旧工具入参无 description 也必须投影出已答卡")
        assertEquals("", card!!.request.questions[0].description)
        emit("flow_projection_legacy_args", observed)
    }

    @Test
    fun flow_bridge_mapping() {
        val request = xyz.mederi.question.PendingQuestion(
            questionId = "q_1",
            questions = listOf(
                xyz.mederi.question.Question(
                    id = "q1",
                    prompt = "p",
                    description = "desc-charlie",
                ),
            ),
        ).toContract("conv-1")
        val observed = request.questions[0].description
        assertEquals("desc-charlie", observed)
        emit("flow_bridge_mapping", observed)
    }

    private fun emit(caseId: String, observed: String) {
        println("ACCEPTANCE_JSON:" + Json.encodeToString(mapOf(caseId to observed)))
    }

    private fun initialSnapshot(): ConversationSnapshot = ConversationSnapshot(
        conversation = Conversation(
            id = "conv-1",
            projectId = "p1",
            title = "任务",
            status = ConversationStatus.Working,
            createdAt = 1000L,
            updatedAt = 1000L,
        ),
        messages = emptyList(),
        tokenUsage = TokenUsage(),
        cost = CostSummary(),
    )

    private fun questionEvent(questionsJson: String): CoreEvent = CoreEvent(
        type = CoreEventType.QUESTION_REQUESTED,
        sessionId = "conv-1",
        payload = mapOf(
            "questionId" to "q1",
            "questions" to questionsJson,
        ),
    )

    private fun answeredCard(questionsJson: String): ArConversationInteraction.Question? {
        val assistant = ChatMessage(
            id = "m-ask",
            conversationId = "conv-1",
            role = ChatRole.Assistant,
            blocks = listOf(
                ChatBlock.ToolCall(
                    "b1",
                    "ask_user",
                    ToolCallState.Completed(
                        input = mapOf("questions" to questionsJson),
                        output = """{"answers":[{"questionId":"q1","answers":["A"]}]}""",
                    ),
                ),
            ),
            createdAt = NOW,
            completedAt = NOW,
            parentMessageId = null,
            model = null,
            agent = null,
        )
        val snapshot = ConversationSnapshot(
            conversation = Conversation(
                id = "conv-1",
                projectId = "p1",
                title = "任务",
                status = ConversationStatus.Idle,
                createdAt = NOW - 86_400_000L,
                updatedAt = NOW,
            ),
            messages = listOf(assistant),
            tokenUsage = TokenUsage(),
            cost = CostSummary(),
        )
        return projectArMessages(snapshot)
            .mapNotNull { it.interaction }
            .filterIsInstance<ArConversationInteraction.Question>()
            .firstOrNull()
    }

    private companion object {
        const val NOW = 1_700_000_000_000L
    }
}
