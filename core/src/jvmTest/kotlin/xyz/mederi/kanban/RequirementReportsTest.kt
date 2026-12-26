package xyz.mederi.kanban

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import xyz.mederi.domain.model.MederiEvent
import xyz.mederi.domain.model.Requirement
import xyz.mederi.domain.model.RequirementReportEntry
import xyz.mederi.domain.model.RequirementRevision
import xyz.mederi.domain.model.RequirementStatus
import xyz.mederi.store.RequirementStore
import xyz.mederi.tools.KanbanTools

/**
 * KD0：kanban_tool report 把无计划直接改动的汇报留在卡片上（内容 + 修订史 + 事件）。
 * 内存 Store + 真 RequirementManager/KanbanTools，解码验证旧 payload 无 reports 键的兼容性。
 */
class RequirementReportsTest {

    @Serializable
    private data class DetailDto(
        val requirement: Requirement,
        val revisions: List<RequirementRevision>,
    )

    private val store = ReportCardStore()
    private val eventBus = MutableSharedFlow<MederiEvent>(replay = 64)
    private val manager = RequirementManager(store, eventBus, clock = { FIXED_NOW })
    private val tools = KanbanTools("proj-1", manager)

    @Test
    fun `report appends entry and revision history`() = runBlocking {
        val card = addCard("登录改造")
        val title = "修复登录跳转"
        val content = "登录后回首页而不是空白页"

        val out = call(
            KanbanTools.KanbanToolArgs(
                operation = "report", cardId = card, title = title, content = content,
                sessionId = "sess-report",
            )
        )
        assertTrue(out.contains("Revision history"), "successful report must point to revision history, got: $out")

        val updated = requireNotNull(manager.getDetail(card))
        assertEquals(1, updated.reports.size)
        val entry = updated.reports.single()
        assertEquals(title, entry.title)
        assertEquals(content, entry.content)
        assertEquals(java.time.Instant.ofEpochMilli(FIXED_NOW).toString(), entry.createdAt)
        assertEquals("sess-report", entry.sessionId)

        val revision = manager.listRevisions(card).last()
        assertEquals("report added: $title", revision.revisionNote)
        assertTrue("reports" in revision.changedFields, "changedFields must include reports, got: ${revision.changedFields}")
        assertTrue(eventBus.replayCache.any { event ->
            event.type == xyz.mederi.domain.model.EventType.REQUIREMENTS_CHANGED
        }, "REQUIREMENTS_CHANGED must be emitted")
    }

    @Test
    fun `blank title or content is rejected without writing`() = runBlocking {
        val card = addCard("崩溃修复")
        val before = requireNotNull(manager.getDetail(card))

        val blankTitle = call(
            KanbanTools.KanbanToolArgs(operation = "report", cardId = card, title = "   ", content = "content")
        )
        val blankContent = call(
            KanbanTools.KanbanToolArgs(operation = "report", cardId = card, title = "title", content = "  ")
        )
        assertTrue(blankTitle.startsWith("Error"), blankTitle)
        assertTrue(blankTitle.contains("title"), blankTitle)
        assertTrue(blankContent.startsWith("Error"), blankContent)
        assertTrue(blankContent.contains("content"), blankContent)

        assertEquals(before, manager.getDetail(card), "拒绝的汇报不得落库")
        assertEquals(1, manager.listRevisions(card).size, "拒绝的汇报不得追加修订行")
    }

    @Test
    fun `get returns reports and legacy payload decodes to empty list`() = runBlocking {
        val card = addCard("导出失败")
        call(KanbanTools.KanbanToolArgs(operation = "report", cardId = card, title = "已定位", content = "路径拼接错误"))

        val detail = Json.decodeFromString<DetailDto>(
            call(KanbanTools.KanbanToolArgs(operation = "get", requirementId = card))
        )
        assertEquals(1, detail.requirement.reports.size)
        assertEquals("已定位", detail.requirement.reports.single().title)

        // 旧 payload（无 reports 键）必须正常解码为空列表，不崩、不造语义。
        val legacyPayload = """
            {"id":"req-old","projectId":"proj-1","type":"REQUIREMENT","title":"旧卡",
             "summary":"","detail":"","status":"BACKLOG","createdAt":1,"updatedAt":2}
        """.trimIndent()
        val legacy = Json.decodeFromString<Requirement>(legacyPayload)
        assertEquals(emptyList<RequirementReportEntry>(), legacy.reports)
    }

    private suspend fun addCard(title: String): String {
        val out = tools.KanbanTool().execute(
            KanbanTools.KanbanToolArgs(operation = "add", title = title, status = "BACKLOG",
                detail = "# 问题定义\n夹具\n# 范围边界\n夹具\n# 需求与场景\n夹具\n# 规则模型\n夹具\n# 验收标准\n夹具"),
        )
        return Json.parseToJsonElement(out).jsonObject["id"]!!.jsonPrimitive.content
    }

    private suspend fun call(args: KanbanTools.KanbanToolArgs): String =
        tools.KanbanTool().execute(args)

    private companion object {
        const val FIXED_NOW = 1_700_000_000_000L
    }
}

/** 内存看板 Store（与 KanbanToolsTest 的 fake 同契约），仅服务于汇报持久化断言。 */
private class ReportCardStore : RequirementStore {
    private val items = linkedMapOf<String, Requirement>()
    private val revisions = linkedMapOf<String, MutableList<RequirementRevision>>()

    override suspend fun listByProject(projectId: String): List<Requirement> =
        items.values.filter { it.projectId == projectId }.sortedByDescending { it.updatedAt }

    override suspend fun listDone(projectId: String, page: Int, pageSize: Int): List<Requirement> =
        listByProject(projectId).filter { it.status == RequirementStatus.DONE }
            .drop((page - 1) * pageSize).take(pageSize)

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
        items.keys.filter { items.getValue(it).projectId == projectId }.forEach { id ->
            items.remove(id)
            revisions.remove(id)
        }
    }

    override suspend fun insertRevision(requirementId: String, revision: RequirementRevision) {
        revisions.getOrPut(requirementId) { mutableListOf() }.add(revision)
    }

    override suspend fun listRevisions(requirementId: String): List<RequirementRevision> =
        revisions[requirementId]?.toList() ?: emptyList()
}
