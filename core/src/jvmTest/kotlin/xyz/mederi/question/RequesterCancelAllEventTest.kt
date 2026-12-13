package xyz.mederi.question

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import xyz.mederi.domain.model.EventType
import xyz.mederi.domain.model.MederiEvent
import xyz.mederi.plan.PlanApprovalRequester
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * C2+C3：abort/回滚/turn 结束的 cancelAll 必须给 UI 补终态事件，
 * 否则 QUESTION_RESOLVED / PLAN_APPROVAL_RESOLVED 缺失，交互卡悬挂。
 */
class RequesterCancelAllEventTest {

    @Test
    fun `cancelAll emits terminal events and releases both waiters`() = runBlocking {
        val eventBus = MutableSharedFlow<MederiEvent>(replay = 64)
        val questions = QuestionRequester("sess_question", eventBus)
        val approvals = PlanApprovalRequester("sess_approval", eventBus)
        val question = Question(id = "q1", prompt = "选择一项", options = listOf("A", "B"))

        val asking = async(start = CoroutineStart.UNDISPATCHED) { questions.request(listOf(question)) }
        val requesting = async(start = CoroutineStart.UNDISPATCHED) {
            approvals.request(
                planId = "plan_cancel",
                planPath = "/tmp/plan_cancel/plan.md",
                title = "Cancel test",
                subtaskCount = 0,
                version = 1,
            ) { true }
        }
        try {
            assertTrue(questions.hasPending())
            assertTrue(approvals.hasPending())
            val questionId = eventBus.replayCache.firstOrNull { it.type == EventType.QUESTION_REQUESTED }
                ?.payload?.get("questionId")
            assertNotNull(questionId)

            questions.cancelAll()
            approvals.cancelAll()

            val questionResolved = eventBus.replayCache.lastOrNull {
                it.type == EventType.QUESTION_RESOLVED && it.payload["questionId"] == questionId
            }
            assertNotNull(questionResolved, "cancelAll 必须发 QUESTION_RESOLVED")
            assertEquals("sess_question", questionResolved.sessionId)
            assertEquals("[]", questionResolved.payload["answers"])

            val approvalResolved = eventBus.replayCache.lastOrNull { it.type == EventType.PLAN_APPROVAL_RESOLVED }
            assertNotNull(approvalResolved, "cancelAll 必须发 PLAN_APPROVAL_RESOLVED")
            assertEquals("sess_approval", approvalResolved.sessionId)
            assertEquals("plan_cancel", approvalResolved.payload["planId"])
            assertEquals("false", approvalResolved.payload["approved"])
            assertEquals("1", approvalResolved.payload["version"])

            val questionResult = withTimeout(2000) { asking.await() }
            assertTrue(questionResult.rejected)
            assertTrue(questionResult.answers.isEmpty())
            val approvalResult = withTimeout(2000) { requesting.await() }
            assertTrue(approvalResult.superseded)
            assertFalse(approvalResult.approved)

            assertFalse(questions.hasPending())
            assertFalse(approvals.hasPending())
            assertFalse(withTimeout(2000) { questions.resolve(questionId, listOf(listOf("A"))) })
            assertFalse(withTimeout(2000) { approvals.resolve("plan_cancel", approved = true) })
        } finally {
            asking.cancel()
            requesting.cancel()
        }
    }
}
