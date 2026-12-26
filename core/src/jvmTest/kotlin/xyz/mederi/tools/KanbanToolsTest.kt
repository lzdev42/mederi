package xyz.mederi.tools

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.mederi.domain.model.MederiEvent
import xyz.mederi.domain.model.Requirement
import xyz.mederi.domain.model.RequirementRevision
import xyz.mederi.domain.model.RequirementStatus
import xyz.mederi.domain.model.RequirementSummary
import xyz.mederi.domain.model.RequirementType
import xyz.mederi.kanban.RequirementManager
import xyz.mederi.store.RequirementStore

/**
 * kanban_tool（KanbanTools）契约测试：
 * - list 概要分层（不含 detail）
 * - update 修订门禁（revisionNote 缺失拒绝且不落库 / 带 note 应用并记修订）
 * - 操作枚举无 delete
 * - 尾部注入格式（formatOpenKanbanPrompt：非 DONE 一行摘要 + DONE footer，空看板空串）
 *
 * 内存 RequirementStore fake + 真实 RequirementManager（门禁逻辑与生产同一实现）。
 */
class KanbanToolsTest {

    /** get 输出镜像（与 KanbanTools 私有 DetailOutput 同构）。 */
    @Serializable
    private data class DetailDto(
        val requirement: Requirement,
        val revisions: List<RequirementRevision>,
    )

    @Test
    fun `list_returnsSummariesWithoutDetail`() = runBlocking {
        add(title = "Feature A", summary = "One-line summary")
        val out = call(KanbanTools.KanbanToolArgs(operation = "list"))
        assertTrue("list output should contain the title, got: $out", out.contains("Feature A"))
        assertTrue("list output should contain the status key, got: $out", out.contains("\"status\""))
        assertTrue("list output should contain createdAt, got: $out", out.contains("\"createdAt\""))
        assertTrue("list output must not contain a detail key, got: $out", !out.contains("\"detail\""))
        assertTrue("list output must not contain a summary key, got: $out", !out.contains("\"summary\""))
    }

    @Test
    fun `update_withoutRevisionNote_rejected`() = runBlocking {
        val created = add(title = "Update me")
        val out = call(
            KanbanTools.KanbanToolArgs(
                operation = "update",
                requirementId = created,
                status = "IN_PROGRESS",
            )
        )
        assertTrue("expected a revisionNote error, got: $out", out.contains("revisionNote"))
        // Store 无修订行：仅创建基线 1 行，被拒绝的 update 不得追加
        assertEquals("rejected update must not record a revision row", 1, store.revisionsOf(created).size)
        assertEquals("item status must stay unchanged", RequirementStatus.BACKLOG, store.get(created)?.status)
    }

    @Test
    fun `update_withRevisionNote_appliesAndRecords`() = runBlocking {
        val created = add(title = "Update me")
        val note = "start work: BACKLOG -> IN_PROGRESS, user confirmed scope"
        val out = call(
            KanbanTools.KanbanToolArgs(
                operation = "update",
                requirementId = created,
                status = "IN_PROGRESS",
                revisionNote = note,
            )
        )
        // 成功概要：状态已更新
        val updated = Json.decodeFromString<RequirementSummary>(out)
        assertEquals(RequirementStatus.IN_PROGRESS, updated.status)
        // get 全量：修订记录 note 一致、changedFields 含 status
        val getOut = call(KanbanTools.KanbanToolArgs(operation = "get", requirementId = created))
        val detail = Json.decodeFromString<DetailDto>(getOut)
        assertEquals(RequirementStatus.IN_PROGRESS, detail.requirement.status)
        assertEquals("update must keep the full detail content", validPrdDetail(), detail.requirement.detail)
        val last = detail.revisions.last()
        assertEquals(note, last.revisionNote)
        assertTrue("changedFields must contain status, got: ${last.changedFields}", last.changedFields.contains("status"))
    }

    @Test
    fun `operationEnum_hasNoDelete`() = runBlocking {
        val out = call(KanbanTools.KanbanToolArgs(operation = "delete", requirementId = "req-anything"))
        val valid = "list, get, list_done, add, update"
        assertTrue("error must enumerate the five operations, got: $out", out.contains(valid))
        // delete 只作为被拒绝的输入被引述，不得出现在合法操作枚举里
        assertFalse("valid operations must not include delete, got: $out", out.contains("delete,") || out.contains(", delete"))
    }

    @Test
    fun `tailInjection_formatOpenKanbanPrompt`() = runBlocking {
        // 空看板：空串
        assertEquals("", manager.formatOpenKanbanPrompt("proj-none"))
        // 非空：一个进行中（带摘要）+ 一个 BUG 进行中 + 一个 DONE
        val a = manager.create("proj-1", RequirementType.REQUIREMENT, "登录改造", "登录改造摘要", validPrdDetail(), RequirementStatus.IN_PROGRESS, "")
        manager.create("proj-1", RequirementType.BUG, "崩溃修复", "", "detail b", RequirementStatus.IN_PROGRESS, "")
        manager.create("proj-1", RequirementType.REQUIREMENT, "已完成条目", "done", validPrdDetail(), RequirementStatus.DONE, "")

        val prompt = manager.formatOpenKanbanPrompt("proj-1")
        assertTrue(
            "open item line format '- [类型] #id 标题 | 状态 | 摘要' missing, got: $prompt",
            prompt.contains("- [需求] 登录改造(${a.id}) | 进行中 | 登录改造摘要")
        )
        assertTrue("BUG label line missing, got: $prompt", prompt.contains("- [缺陷]"))
        assertTrue("DONE footer missing, got: $prompt", prompt.contains("另有 1 个已完成条目"))
        // detail 永不进入提示词
        assertFalse("detail content must never enter the prompt", prompt.contains("问题定义"))
    }

    // ==================== 装配 ====================

    private val store = FakeRequirementStore()
    private val eventBus = MutableSharedFlow<MederiEvent>(extraBufferCapacity = 64)
    private val manager = RequirementManager(store, eventBus)
    private val tools = KanbanTools("proj-1", manager)

    private fun call(args: KanbanTools.KanbanToolArgs): String =
        runBlocking { tools.KanbanTool().execute(args) }

    /** add 一条并返回其 id（显式给 status=BACKLOG：add 状态必填，不再静默缺省）。 */
    private suspend fun add(
        title: String,
        summary: String = "One-line summary",
        detail: String = validPrdDetail(),
    ): String {
        val out = runBlocking {
            tools.KanbanTool().execute(
                KanbanTools.KanbanToolArgs(
                    operation = "add", title = title, summary = summary, detail = detail, status = "BACKLOG",
                )
            )
        }
        return Json.parseToJsonElement(out).jsonObject["id"]!!.jsonPrimitive.content
    }

    /** 合规五章 detail（2026-12 PRD 门禁后 REQUIREMENT 卡 create 必须五章齐全）。 */
    private fun validPrdDetail() = """
        # 问题定义
        夹具
        # 范围边界
        夹具
        # 需求与场景
        夹具
        # 规则模型
        夹具
        # 验收标准
        夹具
    """.trimIndent()
}

/** 内存 RequirementStore fake（listByProject / listDone 保持 updated_at 降序契约）。 */
private class FakeRequirementStore : RequirementStore {

    private val items = linkedMapOf<String, Requirement>()
    private val revisions = linkedMapOf<String, MutableList<RequirementRevision>>()

    override suspend fun listByProject(projectId: String): List<Requirement> =
        items.values.filter { it.projectId == projectId }.sortedByDescending { it.updatedAt }.toList()

    override suspend fun listDone(projectId: String, page: Int, pageSize: Int): List<Requirement> {
        require(page >= 1) { "page must be >= 1" }
        require(pageSize >= 1) { "pageSize must be >= 1" }
        return listByProject(projectId).filter { it.status == RequirementStatus.DONE }
            .drop((page - 1) * pageSize)
            .take(pageSize)
    }

    override suspend fun get(id: String): Requirement? = items[id]

    override suspend fun insert(requirement: Requirement) {
        items[requirement.id] = requirement
    }

    override suspend fun update(requirement: Requirement) {
        items[requirement.id] = requirement
    }

    override suspend fun delete(id: String) {
        items.remove(id)
        revisions.remove(id)
    }

    override suspend fun deleteByProject(projectId: String) {
        items.keys.filter { items.getValue(it).projectId == projectId }.forEach {
            items.remove(it)
            revisions.remove(it)
        }
    }

    override suspend fun insertRevision(requirementId: String, revision: RequirementRevision) {
        revisions.getOrPut(requirementId) { mutableListOf() }.add(revision)
    }

    override suspend fun listRevisions(requirementId: String): List<RequirementRevision> =
        revisions[requirementId]?.sortedBy { it.createdAt }?.toList() ?: emptyList()

    fun revisionsOf(requirementId: String): List<RequirementRevision> =
        revisions[requirementId]?.toList() ?: emptyList()
}
