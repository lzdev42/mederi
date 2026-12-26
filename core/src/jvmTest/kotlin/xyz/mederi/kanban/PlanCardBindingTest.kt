package xyz.mederi.kanban

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.domain.model.MederiEvent
import xyz.mederi.domain.model.Requirement
import xyz.mederi.domain.model.RequirementRevision
import xyz.mederi.domain.model.RequirementStatus
import xyz.mederi.plan.CaseKind
import xyz.mederi.plan.Notebook
import xyz.mederi.plan.testPlanStore
import xyz.mederi.store.RequirementStore
import xyz.mederi.tools.KanbanTools
import xyz.mederi.tools.PlanTools
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * KD0：write_plan 绑定看板卡 + 卡片关联计划查询（含归档/作废）。
 *
 * 卡片由真 KanbanTools.add 创建，cardExists 注入真 RequirementManager.getDetail；
 * PlanStore 用与生产同根的测试夹具。
 */
class PlanCardBindingTest {

    private val tmpDir = File.createTempFile("mederi-plan-card-binding-test", "").apply {
        delete()
        mkdirs()
    }
    private val planStore = testPlanStore(tmpDir)
    private val eventBus = MutableSharedFlow<MederiEvent>(extraBufferCapacity = 64)
    private val store = BindingCardStore()
    private val manager = RequirementManager(store, eventBus, clock = { 1_700_000_000_000L })
    private val kanban = KanbanTools("test-proj", manager)

    @AfterTest
    fun cleanup() {
        tmpDir.deleteRecursively()
    }

    @Test
    fun `write_plan persists card binding and revision keeps it`() = runBlocking {
        val cardId = addCard("卡片 A")
        val tool = planTools().WritePlanTool()

        val created = tool.execute(validPlanArgs(cardId))
        assertTrue(created.startsWith("Plan created"), created)
        val original = assertNotNull(planStore.loadBySession("sess_bind"))
        assertEquals(cardId, original.kanbanCardId)

        val revised = withTimeout(2_000) {
            tool.execute(
                validPlanArgs(null).copy(
                    planId = original.id,
                    title = "Revised plan",
                    revisionSummary = "rename the plan while keeping the card binding",
                )
            )
        }
        assertTrue(revised.contains("Plan updated"), revised)
        val updated = assertNotNull(planStore.load(original.id))
        assertEquals(original.id, updated.id)
        assertEquals(cardId, updated.kanbanCardId, "显式修订不得丢失卡片绑定")
        assertEquals(2, updated.version)
    }

    @Test
    fun `write_plan rejects a card that does not exist`() = runBlocking {
        val missing = "req-not-there"
        val result = planTools().WritePlanTool().execute(validPlanArgs(missing))

        assertTrue(result.startsWith("Error"), result)
        assertTrue(result.contains("not found"), result)
        assertTrue(result.contains(missing), result)
        assertTrue(planStore.allPlansIncludingArchived().isEmpty(), "绑定失败不得落盘")
    }

    @Test
    fun `write_plan without card id creates an unbound plan`() = runBlocking {
        val result = planTools().WritePlanTool().execute(validPlanArgs(null))

        assertTrue(result.startsWith("Plan created"), result)
        val plan = assertNotNull(planStore.loadBySession("sess_bind"))
        assertNull(plan.kanbanCardId)
    }

    @Test
    fun `plansForCard returns all plans of the card including archived ones`() = runBlocking {
        val cardA = addCard("卡片 A")
        val cardB = addCard("卡片 B")
        val tool = planTools().WritePlanTool()

        tool.execute(validPlanArgs(cardA))
        val first = assertNotNull(planStore.loadBySession("sess_bind"))
        planStore.archive(first.id) // plans/ → plans-done/

        tool.execute(validPlanArgs(cardA).copy(title = "Second plan for A"))
        val second = planStore.allPlansIncludingArchived().single { it.title == "Second plan for A" }

        tool.execute(validPlanArgs(cardB).copy(title = "Plan for B"))
        val otherCard = planStore.allPlansIncludingArchived().single { it.title == "Plan for B" }

        val tools = planTools()
        val forA = tools.plansForCard(planStore.projectId, cardA).map { it.id }
        assertEquals(setOf(first.id, second.id), forA.toSet())
        assertEquals(2, forA.size)
        assertEquals(listOf(otherCard.id), tools.plansForCard(planStore.projectId, cardB).map { it.id })
        assertTrue(tools.plansForCard(planStore.projectId, "req-unused").isEmpty())
    }

    private suspend fun addCard(title: String): String {
        val out = kanban.KanbanTool().execute(
            KanbanTools.KanbanToolArgs(operation = "add", title = title, status = "BACKLOG",
                detail = "# 问题定义\n夹具\n# 范围边界\n夹具\n# 需求与场景\n夹具\n# 规则模型\n夹具\n# 验收标准\n夹具")
        )
        return Json.parseToJsonElement(out).jsonObject["id"]!!.jsonPrimitive.content
    }

    private fun planTools(sessionId: String = "sess_bind") = PlanTools(
        sessionId = sessionId,
        agentMode = AgentMode.AUTONOMOUS,
        planStore = planStore,
        planApprovalRequester = null,
        notebook = Notebook(listOf(tmpDir.absolutePath)),
        eventBus = eventBus,
        cardExists = { id -> manager.getDetail(id) != null },
    )

    private fun validPlanArgs(cardId: String? = null) = PlanTools.WritePlanArgs(
        title = "Card-driven plan",
        approach = "Bind the plan to the kanban card and verify it on disk.",
        languageStack = "Kotlin",
        kanbanCardId = cardId,
        keyDecisions = listOf(
            PlanTools.DecisionArg(
                question = "Where is the binding stored?",
                choice = "plan.json kanbanCardId",
                rationale = "The plan file is the single source of truth.",
            )
        ),
        changes = listOf(
            PlanTools.PlannedChangeArg(
                module = "core",
                action = "MODIFY",
                filePath = "Plan.kt",
                description = "Add the optional card binding field.",
                rationale = "A card may have several plans.",
            )
        ),
        subtasks = listOf(
            PlanTools.SubtaskArg(
                name = "verify binding",
                planDetail = "Write the plan and read back its card id.",
                targetFiles = listOf("Plan.kt"),
                checkCommand = "grep -q kanbanCardId Plan.kt",
                cases = listOf(
                    PlanTools.ContractCaseArg(
                        id = "KD0-01",
                        kind = CaseKind.DERIVED.name,
                        input = "create plan with kanbanCardId",
                        observationSource = "plan.json kanbanCardId",
                        detects = "binding lost",
                        expectedExact = "req-12345678",
                    )
                ),
            )
        ),
    )
}

/** 内存看板 Store（与 KanbanToolsTest 的 fake 同契约），仅用于卡片存在性校验。 */
private class BindingCardStore : RequirementStore {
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
