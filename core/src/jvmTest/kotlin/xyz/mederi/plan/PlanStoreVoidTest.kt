package xyz.mederi.plan

import xyz.mederi.domain.model.AgentMode
import java.io.File
import java.util.UUID
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.assertFailsWith

/**
 * 计划作废机制（P2）行为锁定，三条硬规则之二"同一会话只有最新计划可执行"：
 * - voidActivePlans：作废全部非终态计划（含 APPROVED/IN_PROGRESS），双文件移入 plans-voided/，返回 id 列表
 * - 已 COMPLETED 的计划不受作废影响（complete 是凭据，保留）
 * - 作废后 loadBySession/loadActive 只回最新非终态，不再看到作废残本
 * - loadBySession 按 createdAt 取最新（多份并列时不受目录乱序影响）
 */
class PlanStoreVoidTest {

    private val tmpDir = File.createTempFile("mederi-plan-void-test", "").apply {
        delete(); mkdirs()
    }

    private val planStore = testPlanStore(tmpDir)

    private fun makePlan(
        sessionId: String = "sess_test",
        status: PlanStatus = PlanStatus.PENDING_APPROVAL,
        createdAt: String = "2026-09-08T00:00:00Z"
    ): Plan = Plan(
        id = "plan_${UUID.randomUUID().toString().take(8)}",
        projectId = "test-proj",
        title = "t", summary = "s", sessionId = sessionId, background = "b", problemAnalysis = "p", approach = "a", expectedOutcome = "e", testMethod = "t",
        status = status, createdAt = createdAt, agentMode = AgentMode.APPROVAL,
        subtasks = emptyList()
    )

    @AfterTest
    fun cleanup() {
        tmpDir.deleteRecursively()
    }

    @Test
    fun `voidActivePlans voids every non-terminal plan and returns their ids`() {
        val pending = makePlan(status = PlanStatus.PENDING_APPROVAL)
        val approved = makePlan(status = PlanStatus.APPROVED)
        val inProgress = makePlan(status = PlanStatus.IN_PROGRESS)
        planStore.save(pending); planStore.save(approved); planStore.save(inProgress)

        val voided = planStore.voidActivePlans("sess_test")

        assertEquals(setOf(pending.id, approved.id, inProgress.id), voided.toSet())
        // 作废后三份 JSON 已移出 plans/
        listOf(pending.id, approved.id, inProgress.id).forEach { id ->
            assertEquals(null, planStore.load(id), "$id 应从 plans/ 移出（load 不可见）")
        }
    }

    /**
     * 作废留痕（2026-12-12 用户要求：每一次修改都要有记录）：
     * 作废动作必须在 plan.json 落 voidedAt + voidReason 原文，否则「何时、被什么作废」永远不可查。
     */
    @Test
    fun `voiding records voidedAt and voidReason`() {
        val pending = makePlan(status = PlanStatus.PENDING_APPROVAL)
        planStore.save(pending)

        planStore.voidActivePlans("sess_test", "测试原因：被新任务取代")

        val voidedPlan = planStore.listBySession("sess_test").first { it.id == pending.id }
        assertEquals(PlanStatus.VOIDED, voidedPlan.status)
        assertEquals("测试原因：被新任务取代", voidedPlan.voidReason, "作废原因原文必须落盘")
        assertTrue(!voidedPlan.voidedAt.isNullOrBlank(), "作废时间必须落盘")
    }

    @Test
    fun `submitDraft create path records the superseding plan id in voidReason`() {
        val old = makePlan(status = PlanStatus.APPROVED)
        planStore.save(old)
        val draft = makePlan(status = PlanStatus.PENDING_APPROVAL, createdAt = "2026-09-10T00:00:00Z")

        val created = planStore.submitDraft(draft.copy(agentMode = AgentMode.AUTONOMOUS))

        assertNotNull(created)
        val voidedPlan = planStore.listBySession("sess_test").first { it.id == old.id }
        assertEquals(PlanStatus.VOIDED, voidedPlan.status)
        assertTrue(
            voidedPlan.voidReason.orEmpty().contains(created.plan.id),
            "作废原因必须点名取代它的新计划 id，实际=${voidedPlan.voidReason}"
        )
    }

    @Test
    fun `legacy plan json without void fields decodes with null`() {
        val dir = File(File(testProjectPlansRoot(tmpDir), "plans"), "plan_legacy").apply { mkdirs() }
        val legacy = """
            {"id":"plan_legacy","projectId":"test-proj","title":"t","summary":"s","sessionId":"sess_test",
             "background":"b","problemAnalysis":"p","approach":"a","expectedOutcome":"e","testMethod":"t",
             "status":"PENDING_APPROVAL","createdAt":"2026-01-01T00:00:00Z","agentMode":"APPROVAL",
             "version":1,"subtasks":[]}
        """.trimIndent()
        File(dir, "plan.json").writeText(legacy)

        val loaded = planStore.load("plan_legacy")

        assertNotNull(loaded, "旧 plan.json 必须可解码")
        assertNull(loaded.voidedAt, "旧文件无作废字段应解码为 null，不造默认值")
        assertNull(loaded.voidReason)
    }

    @Test
    fun `completed plans are preserved (not voided)`() {
        val done = makePlan(status = PlanStatus.COMPLETED)
        val pending = makePlan(status = PlanStatus.PENDING_APPROVAL, createdAt = "2026-09-09T00:00:00Z")
        planStore.save(done); planStore.save(pending)

        val voided = planStore.voidActivePlans("sess_test")

        assertEquals(listOf(pending.id), voided)
        // 已完成计划留在 plans/ 且仍可 load
        val loaded = planStore.load(done.id)
        assertNotNull(loaded)
        assertEquals(PlanStatus.COMPLETED, loaded.status)
    }

    @Test
    fun `loadBySession returns latest non-terminal plan only`() {
        val older = makePlan(createdAt = "2026-09-08T00:00:00Z")
        val newer = makePlan(createdAt = "2026-09-10T00:00:00Z")
        planStore.save(older); planStore.save(newer)

        val active = planStore.loadBySession("sess_test")
        assertNotNull(active)
        assertEquals(newer.id, active.id, "应取 createdAt 最新的一份")
    }

    @Test
    fun `revision updates the same plan in place and only activates after approval`() {
        val original = makePlan(status = PlanStatus.IN_PROGRESS)
        planStore.save(original)
        val first = assertNotNull(planStore.submitDraft(
            original.copy(approach = "First revision"), "First proposal"
        ))
        val latest = assertNotNull(planStore.submitDraft(
            first.plan.copy(approach = "Second revision"), "Second proposal"
        ))

        assertEquals(listOf(original.id), listOf(latest.plan.id))
        assertEquals(3, latest.plan.version)
        assertEquals(PlanStatus.PENDING_APPROVAL, latest.plan.status)
        assertEquals(latest.plan.id, planStore.loadBySession(original.sessionId)?.id)
        assertNull(planStore.approveDraft(first.plan))

        val approval = assertNotNull(planStore.approveDraft(latest.plan))
        assertTrue(approval.voidedPlanIds.isEmpty())
        assertEquals(PlanStatus.APPROVED, planStore.loadBySession(original.sessionId)?.status)
        assertEquals(latest.plan.id, planStore.loadBySession(original.sessionId)?.id)
    }

    @Test
    fun `revision files carry the change list and only the document preview assembles the history`() {
        val task = Subtask(0, "Retry", planDetail = "Implement the retry policy.", verification = VerificationSpec("true"))
        val original = makePlan(status = PlanStatus.IN_PROGRESS).copy(
            approach = "Retry three times.",
            subtasks = listOf(task.copy(spec = "Legacy execution details")),
        )
        val other = makePlan(sessionId = "other", status = PlanStatus.APPROVED)
        planStore.save(original)
        planStore.save(other)
        val replacement = original.copy(
            approach = "Retry twice.",
            subtasks = listOf(task),
        )
        assertFailsWith<IllegalArgumentException> { planStore.submitDraft(replacement) }
        val draft = assertNotNull(planStore.submitDraft(replacement, "Limit the wait.")).plan
        assertEquals(original.id, draft.id)
        assertEquals(2, draft.version)
        assertEquals(original.id, planStore.loadBySession(original.sessionId)?.id)
        assertEquals(other.id, planStore.loadBySession(other.sessionId)?.id)
        val pendingPreview = planStore.planDocumentMarkdown(draft)
        assertTrue(pendingPreview.contains("## 修订历史"))
        assertTrue(pendingPreview.substringAfter("## 修订历史").contains("Limit the wait"))
        assertTrue(pendingPreview.contains("（v2）"))
        val docDir = File(assertNotNull(planStore.getPlanAbsolutePath(draft.id))).parentFile
        val revisionDoc = assertNotNull(docDir.listFiles { f -> f.name.matches(Regex("\\d{4}-\\d{2}-\\d{2}-\\d{4}\\.md")) }?.single())
        val docText = revisionDoc.readText()
        assertTrue(docText.startsWith("Limit the wait"))
        assertTrue(docText.contains("Retry three times"))
        assertTrue(docText.contains("Retry twice"))
        assertTrue(docText.contains("Legacy execution details"))
        assertFalse(docText.contains("修订原因"))

        val approved = assertNotNull(planStore.approveDraft(draft)).plan
        assertEquals(approved.id, planStore.loadBySession(original.sessionId)?.id)
        assertEquals(original.id, planStore.loadPlanForDocument(original.sessionId, original.id)?.id)
        assertNull(planStore.loadPlanForDocument(other.sessionId, original.id))
        val bodyPath = assertNotNull(planStore.getPlanAbsolutePath(approved.id))
        assertFalse(File(bodyPath).readText().contains("## 修订历史"))

        val docBeforeStatusWrite = revisionDoc.readText()
        val updated = assertNotNull(planStore.updatePlan(approved.id) {
            it.copy(
                status = PlanStatus.COMPLETED,
                subtasks = listOf(task.copy(spec = "Current execution details", status = SubtaskStatus.COMPLETED)),
            )
        })
        assertEquals(docBeforeStatusWrite, revisionDoc.readText(), "纯状态写入不得产生新修订档")
        assertEquals(2, assertNotNull(planStore.load(updated.id)).version)
        planStore.archive(updated.id)
        val archivedPreview = planStore.planDocumentMarkdown(
            assertNotNull(planStore.loadPlanForDocument(updated.sessionId, updated.id))
        )
        assertTrue(archivedPreview.substringBefore("## 修订历史").contains("Current execution details"))
        assertEquals(pendingPreview.substringAfter("## 修订历史"), archivedPreview.substringAfter("## 修订历史"))
    }

    @Test
    fun `voided plans no longer surfaced by loadBySession loadActive`() {
        val p1 = makePlan(createdAt = "2026-09-08T00:00:00Z")
        val p2 = makePlan(createdAt = "2026-09-09T00:00:00Z")
        planStore.save(p1); planStore.save(p2)

        planStore.voidActivePlans("sess_test")

        assertNull(planStore.loadBySession("sess_test"), "作废后无活跃计划")
        assertNull(planStore.loadActive(), "作废后无全局活跃计划")
    }

    @Test
    fun `new-plan submit never hijacks the session active plan`() {
        // req-804a375c 回归钉：无 planId（新随机 id）提交时，绝不隐式改道去修订会话活跃计划。
        // 曾因此把 APPROVED 计划正文静默顶掉（AUTONOMOUS 下直批，无人工关卡）。
        val active = makePlan(status = PlanStatus.APPROVED, createdAt = "2026-12-11T00:00:00Z")
        planStore.save(active)

        val unrelated = makePlan(status = PlanStatus.PENDING_APPROVAL, createdAt = "2026-12-11T00:01:00Z")

        // 新 id 盘上不存在 → 一律新建独立计划，活跃计划原样保留
        val created = assertNotNull(planStore.submitDraft(unrelated))
        assertNotEquals(active.id, created.plan.id, "新建不得顶掉活跃计划的 id")
        assertEquals(1, created.plan.version, "新建计划版本号从 1 起")

        // 修订 summary 不再对新计划有要求（隐式命中已删除）
        val activeOnDisk = assertNotNull(planStore.load(active.id))
        assertEquals(PlanStatus.APPROVED, activeOnDisk.status, "活跃计划状态不得被新建触碰")
        assertEquals(active.version, activeOnDisk.version, "活跃计划版本不得被新建递增")
        assertEquals("a", activeOnDisk.approach, "活跃计划正文不得被新建覆盖")

        // 显式修订：报错必须指名目标计划（planId + 标题 + 状态），让 AI 当场发现改写对象
        val ex = assertFailsWith<IllegalArgumentException> {
            planStore.submitDraft(active.copy(approach = "overwritten"), "")
        }
        assertTrue(ex.message!!.contains(active.id), "报错必须指名 planId: ${ex.message}")
        assertTrue(ex.message!!.contains("current status: APPROVED"), "报错必须携带当前状态: ${ex.message}")
    }

    @Test
    fun `voided plan json status is VOIDED and files moved to plans-voided`() {
        val plan = makePlan(status = PlanStatus.APPROVED)
        planStore.save(plan)

        planStore.voidActivePlans("sess_test")

        val voidDir = File(testProjectPlansRoot(tmpDir), "plans-voided")
        // 新结构：一个计划一个目录，下挂 plan.json + plan.md
        val planVoidDir = File(voidDir, plan.id)
        assertTrue(planVoidDir.isDirectory, "作废计划目录应入 plans-voided/{planId}/")
        // 落盘的 json 状态应为 VOIDED
        val jsonFile = File(planVoidDir, "plan.json")
        val persisted = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
            .decodeFromString(Plan.serializer(), jsonFile.readText())
        assertEquals(PlanStatus.VOIDED, persisted.status)
        // plans/ 下无残留目录
        val plansDir = File(testProjectPlansRoot(tmpDir), "plans")
        assertFalse(File(plansDir, plan.id).exists(), "plans/ 下不应残留 {planId} 目录")
    }
}
