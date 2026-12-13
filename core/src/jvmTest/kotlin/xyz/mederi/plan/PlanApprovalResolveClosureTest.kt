package xyz.mederi.plan

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.domain.model.EventType
import xyz.mederi.domain.model.MederiEvent
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * C1：审批请求发出后草案被并发改写，resolve 的 commitApproval 失败也必须解除等待并发终态事件。
 * 旧代码早退且不 complete Deferred，等待协程永久挂起，本测试的 withTimeout 必失败。
 */
class PlanApprovalResolveClosureTest {

    private val tmpDir = File.createTempFile("mederi-plan-approval-closure-test", "").apply {
        delete()
        mkdirs()
    }
    private val planStore = testPlanStore(tmpDir)
    private val eventBus = MutableSharedFlow<MederiEvent>(replay = 64)
    private val requester = PlanApprovalRequester("sess_approval_closure", eventBus)

    @AfterTest
    fun cleanup() {
        tmpDir.deleteRecursively()
    }

    @Test
    fun `failed approval commit closes the wait and emits terminal event`() = runBlocking {
        val draft = Plan(
            id = "plan_closure",
            projectId = "test-proj",
            title = "Closure test",
            summary = "s",
            sessionId = "sess_approval_closure",
            approach = "Original approach",
            createdAt = "2026-12-12T00:00:00Z",
            agentMode = AgentMode.APPROVAL,
            subtasks = emptyList(),
        )
        val stored = assertNotNull(planStore.submitDraft(draft, revisionSummary = ""))
        val plan = stored.plan
        assertEquals(1, plan.version)

        val waiting = async(start = CoroutineStart.UNDISPATCHED) {
            requester.request(
                planId = plan.id,
                planPath = stored.path,
                title = plan.title,
                summary = plan.summary,
                subtaskCount = plan.subtasks.size,
                version = plan.version,
            ) { planStore.approveDraft(plan) != null }
        }
        try {
            assertTrue(requester.hasPending(), "审批请求应已挂起")

            // 同 ID 并发修订：version+1 后旧草案的 approveDraft 等值校验必然失败。
            val revised = assertNotNull(
                planStore.submitDraft(plan.copy(approach = "Changed while waiting"), "Concurrent revision")
            )
            assertEquals(plan.version + 1, revised.plan.version)

            val resolved = withTimeout(2000) { requester.resolve(plan.id, approved = true) }
            assertTrue(resolved, "提交失败也必须解除等待并返回 true")

            val result = withTimeout(2000) { waiting.await() }
            assertFalse(result.approved)
            assertTrue(result.failed, "等待应以 failed=true 结束，供工具重读当前版本")
            assertFalse(result.superseded)

            val terminal = eventBus.replayCache.lastOrNull { it.type == EventType.PLAN_APPROVAL_RESOLVED }
            assertNotNull(terminal, "失败分支也要发终态事件")
            assertEquals("sess_approval_closure", terminal.sessionId)
            assertEquals(plan.id, terminal.payload["planId"])
            assertEquals("false", terminal.payload["approved"])
            assertEquals(plan.version.toString(), terminal.payload["version"])

            assertFalse(requester.resolve(plan.id, approved = true), "等待已解除，重复 resolve 应返回 false")
        } finally {
            waiting.cancel()
        }
    }
}
