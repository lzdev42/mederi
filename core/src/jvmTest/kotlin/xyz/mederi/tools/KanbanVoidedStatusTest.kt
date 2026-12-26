package xyz.mederi.tools

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import org.junit.AfterClass
import org.junit.Assert.assertTrue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import xyz.mederi.api.exception.MederiStateException
import xyz.mederi.domain.model.MederiEvent
import xyz.mederi.domain.model.Requirement
import xyz.mederi.domain.model.RequirementRevision
import xyz.mederi.domain.model.RequirementStatus
import xyz.mederi.domain.model.RequirementType
import xyz.mederi.kanban.RequirementManager
import xyz.mederi.store.RequirementStore

/**
 * VOIDED 看板卡契约：终态、作废原因经 revisionNote 留痕、尾部提示不列。
 *
 * 装配照 [KanbanToolsTest]：内存 RequirementStore + 真 RequirementManager（门禁与生产同一实现）。
 */
class KanbanVoidedStatusTest {

    private val store = VoidedCardStore()
    private val eventBus = MutableSharedFlow<MederiEvent>(extraBufferCapacity = 64)
    private val manager = RequirementManager(store, eventBus, clock = { FIXED_NOW })

    @Test
    fun `voidedStatusAppliesAndRecordsRevisionNote`(): Unit = runBlocking {
        val card = createCard("被否决的需求")
        val note = "已否决：范围与现有能力重复，另开新卡"

        manager.updateStatus(card.id, RequirementStatus.VOIDED, note, "sess-void")

        val detail = requireNotNull(manager.getDetail(card.id))
        assertEquals(RequirementStatus.VOIDED, detail.status, "作废状态必须落库")
        val revisions = manager.listRevisions(card.id)
        assertEquals(2, revisions.size, "作废必须追加一条修订行")
        assertEquals(note, revisions.last().revisionNote, "作废原因必须在修订历史留痕")
        assertTrue("changedFields 必须含 status", "status" in revisions.last().changedFields)
        passed++
    }

    @Test
    fun `blankRevisionNoteIsRejectedWithoutWriting`(): Unit = runBlocking {
        val card = createCard("空白原因卡")
        val before = requireNotNull(manager.getDetail(card.id))
        val beforeRevisions = manager.listRevisions(card.id).size

        assertFailsWith<MederiStateException> {
            manager.updateStatus(card.id, RequirementStatus.VOIDED, "  ", "sess-void")
        }

        assertEquals(before, manager.getDetail(card.id), "空白原因的作废不得落库")
        assertEquals(beforeRevisions, manager.listRevisions(card.id).size, "被拒绝的作废不得追加修订行")
        passed++
    }

    @Test
    fun `voidedIsTerminalAndIrreversible`(): Unit = runBlocking {
        val card = createCard("终态卡")
        manager.updateStatus(card.id, RequirementStatus.VOIDED, "已否决：不再投入", "sess-void")
        val beforeRevisions = manager.listRevisions(card.id).size

        val ex = assertFailsWith<MederiStateException> {
            manager.updateStatus(card.id, RequirementStatus.BACKLOG, "复活", "sess-void")
        }
        assertTrue("拒绝必须说明终态不可流转，got: ${ex.message}", ex.message!!.contains("终态"))
        assertEquals(RequirementStatus.VOIDED, manager.getDetail(card.id)?.status, "作废卡不得复活")
        assertEquals(beforeRevisions, manager.listRevisions(card.id).size, "被拒绝的流转不得追加修订行")
        passed++
    }

    @Test
    fun `tailPromptExcludesVoidedCard`(): Unit = runBlocking {
        val voided = createCard("已作废不应出现在尾部提示")
        manager.updateStatus(voided.id, RequirementStatus.VOIDED, "已否决：需求取消", "sess-void")
        val open = createCard("待处理应出现在尾部提示")

        val prompt = manager.formatOpenKanbanPrompt(PROJECT)

        assertTrue("open 卡标题必须在尾部提示中，got: $prompt", prompt.contains(open.title))
        assertTrue("VOIDED 卡标题不得进入尾部提示，got: $prompt", !prompt.contains(voided.title))
        passed++
    }

    private suspend fun createCard(title: String): Requirement = manager.create(
        projectId = PROJECT,
        type = RequirementType.REQUIREMENT,
        title = title,
        summary = "",
        detail = validPrdDetail(),
        status = RequirementStatus.BACKLOG,
        sessionId = "sess-create",
    )

    private companion object {
        const val PROJECT = "proj-voided"
        const val FIXED_NOW = 1_700_000_000_000L
        var passed = 0

        /** 4 个 core VOIDED 用例全部通过；工具面枚举一致性由 KanbanToolEnumContractTest 记录。 */
        @JvmStatic
        @AfterClass
        fun recordVoidedCoreEnum() {
            check(passed == 4) { "expected 4 voided core cases, got $passed" }
            KanbanVoidedObservations.record("voided-core-enum", passed.toString())
        }

        fun validPrdDetail() = """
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
}

/** 内存 RequirementStore（与 KanbanToolsTest 的 fake 同契约），仅供真 Manager 读写。 */
private class VoidedCardStore : RequirementStore {
    private val items = linkedMapOf<String, Requirement>()
    private val revisions = linkedMapOf<String, MutableList<RequirementRevision>>()

    override suspend fun listByProject(projectId: String): List<Requirement> =
        items.values.filter { it.projectId == projectId }.sortedByDescending { it.updatedAt }

    override suspend fun listDone(projectId: String, page: Int, pageSize: Int): List<Requirement> {
        require(page >= 1 && pageSize >= 1)
        return listByProject(projectId).filter { it.status == RequirementStatus.DONE }
            .drop((page - 1) * pageSize).take(pageSize)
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
}
