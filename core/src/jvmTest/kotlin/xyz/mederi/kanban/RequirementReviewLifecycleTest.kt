package xyz.mederi.kanban

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import xyz.mederi.tools.KanbanTools

/**
 * 人工验收生命周期（KD1）：验收=用户裁决，不进 AI 工具面。
 *
 * - 进 DONE 清 review；approve 落裁决 + 修订史；reject 必填原因、回 BACKLOG、原因原文入修订史。
 * - 旧 payload（无 review 键）解码为 null；KanbanTools 对 review 只读暴露。
 *
 * 内存 RequirementStore fake + 真实 RequirementManager / KanbanTools（与生产同一实现）。
 */
class RequirementReviewLifecycleTest {
    private val store = FakeStore()
    private val manager = RequirementManager(store, MutableSharedFlow(extraBufferCapacity = 64), clock = { 1000L })
    private val tools = KanbanTools("proj-1", manager)

    @Test
    fun `doneCardStartsUnapprovedAndEnteringDoneClearsStaleReview`() = runBlocking {
        val done = manager.create("proj-1", xyz.mederi.domain.model.RequirementType.REQUIREMENT, "DONE 卡", "s", PRD_DETAIL,
            xyz.mederi.domain.model.RequirementStatus.DONE, "")
        assertNull(done.review, "新建 DONE 卡必须先未审批")
        assertNull(store.get(done.id)?.review)

        // 模拟旧裁决残留（例如历史数据）：任何进入 DONE 的写路径都强制清空，须重新验收。
        val working = manager.create("proj-1", xyz.mederi.domain.model.RequirementType.REQUIREMENT, "在制卡", "s", PRD_DETAIL,
            xyz.mederi.domain.model.RequirementStatus.IN_PROGRESS, "")
        store.update(working.copy(review = xyz.mederi.domain.model.RequirementReview("APPROVED", "old", "2026-01-01T00:00:00Z")))
        val toDone = manager.updateStatus(working.id, xyz.mederi.domain.model.RequirementStatus.DONE, "进 DONE", "")
        assertNull(toDone.review, "进 DONE 必须重置 review")
        assertNull(store.get(working.id)?.review)
    }

    @Test
    fun `approveRecordsReviewerTimestampAndRevision`() = runBlocking {
        val card = doneCard()
        val before = store.listRevisions(card.id).size
        val approved = manager.approveRequirement(card.id, " alice ")

        assertEquals("APPROVED", approved.review?.status)
        assertEquals("alice", approved.review?.reviewer)
        assertEquals("1970-01-01T00:00:01Z", approved.review?.reviewedAt)
        assertEquals("APPROVED", store.get(card.id)?.review?.status, "裁决必须落盘")
        val revisions = store.listRevisions(card.id)
        assertEquals(before + 1, revisions.size, "approve 必须增一条修订行")
        assertEquals("human review approved", revisions.last().revisionNote)
        assertTrue(revisions.last().changedFields.contains("review"))
    }

    @Test
    fun `rejectWithBlankReasonChangesNothing`() = runBlocking {
        val card = doneCard()
        val beforeStatus = store.get(card.id)?.status
        val beforeRevisions = store.listRevisions(card.id).size
        val beforeReview = store.get(card.id)?.review

        assertFailsWith<xyz.mederi.api.exception.MederiValidationException> {
            manager.rejectRequirement(card.id, "alice", "   ")
        }
        assertEquals(beforeStatus, store.get(card.id)?.status)
        assertEquals(beforeReview, store.get(card.id)?.review)
        assertEquals(beforeRevisions, store.listRevisions(card.id).size, "空原因驳回不得落修订行")
    }

    @Test
    fun `rejectWithReasonReturnsToBacklogAndKeepsFullReasonInRevision`() = runBlocking {
        val card = doneCard()
        val before = store.listRevisions(card.id).size
        val reason = "验收不通过：登录失败\n第二行：复现步骤见附件"
        val rejected = manager.rejectRequirement(card.id, "alice", reason)

        assertEquals(xyz.mederi.domain.model.RequirementStatus.BACKLOG, rejected.status)
        assertEquals("REJECTED", rejected.review?.status)
        assertEquals("alice", rejected.review?.reviewer)
        assertEquals(reason, rejected.review?.rejectionReason, "review 存原因原文")
        assertEquals(xyz.mederi.domain.model.RequirementStatus.BACKLOG, store.get(card.id)?.status)
        assertEquals(reason, store.get(card.id)?.review?.rejectionReason, "驳回结果落盘")
        val revisions = store.listRevisions(card.id)
        assertEquals(before + 1, revisions.size)
        assertEquals("human review rejected: $reason", revisions.last().revisionNote, "修订史含完整原因原文")
        assertTrue(revisions.last().changedFields.contains("status"))
        assertTrue(revisions.last().changedFields.contains("review"))
    }

    @Test
    fun `legacyPayloadWithoutReviewKeyDecodesToNull`() {
        val legacy = """{"id":"req-old","projectId":"proj-1","type":"BUG","title":"旧卡","summary":"s","detail":"d","status":"DONE","createdAt":1,"updatedAt":2}"""
        val decoded = Json.decodeFromString<xyz.mederi.domain.model.Requirement>(legacy)
        assertNull(decoded.review, "旧 payload 无 review 键必须解码为 null 不崩")
        assertEquals(xyz.mederi.domain.model.RequirementStatus.DONE, decoded.status)
    }

    @Test
    fun `kanbanToolsGetIsReadOnlyAndShowsReviewAndReason`() = runBlocking {
        val card = doneCard()
        val reason = "拒绝原因第一行\n完整原因第二行"
        manager.rejectRequirement(card.id, "alice", reason)

        val out = tools.KanbanTool().execute(xyz.mederi.tools.KanbanTools.KanbanToolArgs(operation = "get", requirementId = card.id))
        val review = Json.parseToJsonElement(out).jsonObject["requirement"]!!.jsonObject["review"]!!.jsonObject
        assertEquals("REJECTED", review["status"]!!.jsonPrimitive.content)
        assertEquals("alice", review["reviewer"]!!.jsonPrimitive.content)
        assertEquals(reason, review["rejectionReason"]!!.jsonPrimitive.content, "get 详情带驳回原因原文")

        val list = tools.KanbanTool().execute(xyz.mederi.tools.KanbanTools.KanbanToolArgs(operation = "list"))
        assertTrue(list.contains("已驳回"), "list 摘要带中文审批标签，got: $list")
        assertTrue(list.contains("拒绝原因第一行"), "list 摘要带驳回原因首行，got: $list")

        // 验收动作不进 AI 工具面：approve/reject 不是合法 operation。
        val denied = tools.KanbanTool().execute(xyz.mederi.tools.KanbanTools.KanbanToolArgs(operation = "approve", requirementId = card.id))
        assertTrue(denied.contains("unknown kanban operation"), "AI 不得调用 approve，got: $denied")
    }

    private suspend fun doneCard() = manager.create(
        projectId = "proj-1",
        type = xyz.mederi.domain.model.RequirementType.REQUIREMENT,
        title = "待验收卡",
        summary = "s",
        detail = PRD_DETAIL,
        status = xyz.mederi.domain.model.RequirementStatus.DONE,
        sessionId = "",
    )
}

/** 内存 Store（只实现 review 生命周期所需读写，接口与生产一致）。 */
private val PRD_DETAIL = "# 问题定义\n夹具\n# 范围边界\n夹具\n# 需求与场景\n夹具\n# 规则模型\n夹具\n# 验收标准\n夹具"

private class FakeStore : xyz.mederi.store.RequirementStore {
    private val items = linkedMapOf<String, xyz.mederi.domain.model.Requirement>()
    private val revisions = linkedMapOf<String, MutableList<xyz.mederi.domain.model.RequirementRevision>>()

    override suspend fun listByProject(projectId: String) =
        items.values.filter { it.projectId == projectId }.sortedByDescending { it.updatedAt }
    override suspend fun listDone(projectId: String, page: Int, pageSize: Int) =
        listByProject(projectId).filter { it.status == xyz.mederi.domain.model.RequirementStatus.DONE }
            .drop((page - 1) * pageSize).take(pageSize)
    override suspend fun get(id: String) = items[id]
    override suspend fun insert(requirement: xyz.mederi.domain.model.Requirement) { items[requirement.id] = requirement }
    override suspend fun update(requirement: xyz.mederi.domain.model.Requirement) { items[requirement.id] = requirement }
    override suspend fun delete(id: String) { items.remove(id); revisions.remove(id) }
    override suspend fun deleteByProject(projectId: String) {
        items.keys.filter { items.getValue(it).projectId == projectId }.forEach { items.remove(it); revisions.remove(it) }
    }
    override suspend fun insertRevision(requirementId: String, revision: xyz.mederi.domain.model.RequirementRevision) {
        revisions.getOrPut(requirementId) { mutableListOf() }.add(revision)
    }
    override suspend fun listRevisions(requirementId: String) = revisions[requirementId]?.toList() ?: emptyList()
}
