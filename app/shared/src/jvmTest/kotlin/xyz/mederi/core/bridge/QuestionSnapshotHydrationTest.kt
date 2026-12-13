package xyz.mederi.core.bridge

import java.lang.reflect.Proxy
import kotlinx.coroutines.test.runTest
import xyz.mederi.api.SessionApi
import xyz.mederi.core.contract.models.ConversationStatus
import xyz.mederi.core.contract.models.QuestionRequest
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.domain.model.Message
import xyz.mederi.domain.model.MessagePart
import xyz.mederi.domain.model.MessageRole
import xyz.mederi.domain.model.Session
import xyz.mederi.domain.model.SessionStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * 切走再切回重建快照时，挂起提问必须直接取 core 内存真相（注入的 pendingQuestion）：
 * - core 无挂起 → 即便消息里有 ask_user Pending，也不得伪造 QuestionRequest（旧水合的红/绿自检点）；
 * - core 有挂起 → id/questions 原样透传，卡片可直接 resolve（真 id q_xxxxxxxx，非 pending_<callId>）；
 * - 有挂起 → 快照会话状态 WaitingUser。
 */
class QuestionSnapshotHydrationTest {

    private val timestamp = "2026-12-11T00:00:00Z"

    private fun fakeApi(session: Session, messages: List<Message>): SessionApi = Proxy.newProxyInstance(
        SessionApi::class.java.classLoader,
        arrayOf(SessionApi::class.java)
    ) { _, method, _ ->
        when (method.name) {
            "get" -> session
            "listMessages" -> messages
            "listModelRequests" -> emptyList<Any>()
            "contextUsedTokens" -> 0
            else -> error("Unexpected API ${method.name}")
        }
    } as SessionApi

    @Test
    fun pendingQuestionComesFromCoreRatherThanMessageHydration() = runTest {
        val session = Session(
            id = "s",
            projectId = "p",
            title = "test",
            status = SessionStatus.RUNNING,
            agentMode = AgentMode.AUTONOMOUS,
            aiModel = null,
            reasoningLevel = null,
            createdAt = timestamp,
            updatedAt = timestamp,
        )
        // 旧实现会命中水合分支：最后一条 ask_user 工具调用 Pending（无 ToolResult），
        // questions 可从 args 解析出来，但只能伪造 id = "pending_<callId>"。
        val messages = listOf(
            Message(
                id = "m1",
                sessionId = "s",
                role = MessageRole.ASSISTANT,
                parts = listOf(
                    MessagePart.ToolCall(
                        id = "call1",
                        tool = "ask_user",
                        args = """{"questions":[{"id":"q1","prompt":"第一问","options":["A"]},{"id":"q2","prompt":"第二问"}]}""",
                    ),
                ),
                createdAt = timestamp,
                turnId = "turn",
            ),
        )
        val api = fakeApi(session, messages)

        suspend fun build(pendingQuestion: suspend () -> QuestionRequest?) = MederiEventAggregator.buildInitialSnapshot(
            conversationId = "s",
            sessions = api,
            modelToProvider = { null },
            planHydration = { MederiEventAggregator.PlanApprovalHydration(null, emptyList()) },
            executionApprovals = { emptyList() },
            subagents = { emptyList() },
            lastError = { null },
            workspaceInfo = { null },
            pendingQuestion = pendingQuestion,
        )

        val coreEmpty = build { null }
        val corePending = build {
            QuestionRequest(
                id = "q_realtest",
                conversationId = "s",
                questions = listOf(
                    QuestionRequest.Question(id = "q1", prompt = "第一问", options = listOf("A")),
                    QuestionRequest.Question(id = "q2", prompt = "第二问"),
                ),
            )
        }

        val noFab = if (coreEmpty.pendingQuestion == null) 1 else 0
        val idOk = if (corePending.pendingQuestion?.id == "q_realtest") 1 else 0
        val statusName = corePending.conversation.status.name

        println("MEDERI_CASES:{\"CASE_NO_FABRICATION_WHEN_CORE_EMPTY\":$noFab,\"CASE_REAL_ID_PASSTHROUGH\":$idOk,\"CASE_STATUS_WAITING_USER\":\"$statusName\"}")

        assertNull(coreEmpty.pendingQuestion, "core 无挂起提问时不得从消息伪造 QuestionRequest")
        assertEquals("q_realtest", corePending.pendingQuestion?.id, "挂起提问 id 必须是 core 真值")
        assertEquals(ConversationStatus.WaitingUser.name, statusName, "有挂起提问时会话状态为 WaitingUser")
    }
}
