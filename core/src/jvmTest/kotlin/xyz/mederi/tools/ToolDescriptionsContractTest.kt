package xyz.mederi.tools

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.domain.model.MederiEvent
import xyz.mederi.domain.model.Requirement
import xyz.mederi.domain.model.RequirementRevision
import xyz.mederi.domain.model.SubagentRole
import xyz.mederi.kanban.RequirementManager
import xyz.mederi.plan.Notebook
import xyz.mederi.plan.testPlanStore
import xyz.mederi.prompt.SystemPrompts
import xyz.mederi.store.RequirementStore
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 工具描述迁移契约观测：系统提示词瘦身（子任务 0）后，工具用法必须由各工具 description 承载。
 *
 * 五个用例各写 `core/build/tool-descriptions-observations.json` 的固定键：
 * TD1_plan_contract_in_tools / TD2_kanban_timing_literal / TD3_kanban_card_fields /
 * TD4_skeleton_zero_tool_usage / TD5_spec_guide_in_generate_spec。
 */
class ToolDescriptionsContractTest {

    companion object {
        private const val SESSION = "td-desc-session"
        private const val PROJECT = "td-desc-project"
        private val observationFile = File("build/tool-descriptions-observations.json")
        private val observations = linkedMapOf<String, String>()
        private val json = Json { prettyPrint = true }

        private fun record(caseId: String, observed: String) {
            observations[caseId] = observed
            observationFile.apply { parentFile?.mkdirs() }.writeText(
                json.encodeToString(MapSerializer(String.serializer(), String.serializer()), observations.toMap()),
                Charsets.UTF_8,
            )
        }

        private fun countOccurrences(text: String, needle: String): Int =
            if (needle.isEmpty()) 0 else text.windowed(needle.length).count { it == needle }
    }

    /**
     * 描述与装配无关；用最小依赖实例化工具，只读 descriptor.description，不执行任何工具。
     * 2026-12-18 用户拍板「工具描述 = API 文档：只写干什么/参数/返回/限制，不教用法」后，
     * TD2/TD5 锚反转：时机句与判断级方法论必须不在工具描述里（归系统提示词）。
     */
    private fun descriptions(): Descriptions {
        val root = Files.createTempDirectory("td-desc").toFile()
        val eventBus = MutableSharedFlow<MederiEvent>(extraBufferCapacity = 16)
        val store = testPlanStore(root, PROJECT)
        val planTools = PlanTools(
            SESSION, AgentMode.APPROVAL, store, null,
            Notebook(listOf(root.absolutePath)), eventBus,
        )
        val verifyTools = VerifyTools(SESSION, store, eventBus)
        val kanbanTools = KanbanTools(PROJECT, RequirementManager(EmptyRequirementStore(), eventBus))
        return Descriptions(
            writePlan = planTools.WritePlanTool().descriptor.description,
            generateSpec = planTools.GenerateSpecTool().descriptor.description,
            verifySubtask = verifyTools.VerifySubtaskTool().descriptor.description,
            kanban = kanbanTools.KanbanTool().descriptor.description,
        )
    }

    private data class Descriptions(
        val writePlan: String,
        val generateSpec: String,
        val verifySubtask: String,
        val kanban: String,
    )

    @Test
    fun td1PlanContractLivesInToolDescriptions() {
        val d = descriptions()
        val combined = d.writePlan + d.generateSpec + d.verifySubtask
        val count = countOccurrences(combined, "expectedExact")
        assertTrue(count in 1..40, "expectedExact must live in plan-tool descriptions (1..40), got $count")
        record("TD1_plan_contract_in_tools", count.toString())
    }

    @Test
    fun td2KanbanTimingLiteral() {
        // 反转锚（2026-12-18）：kanban 时机句属系统提示词方法论，不得出现在工具描述里。
        val literal = "Before discussing a new requirement, call list"
        val contained = descriptions().kanban.contains(literal)
        assertEquals(false, contained, "kanban_tool description must NOT contain the timing sentence (it is prompt-level discipline)")
        record("TD2_kanban_timing_literal", contained.toString())
    }

    @Test
    fun td3KanbanCardFields() {
        // 反转锚（2026-12-18）：卡片四块模板属系统提示词撰写指南，不在工具描述里。
        val desc = descriptions().kanban
        val sum = countOccurrences(desc, "Business logic") + countOccurrences(desc, "Acceptance criteria")
        assertEquals(0, sum, "kanban_tool description must NOT carry card-field templates: $desc")
        record("TD3_kanban_card_fields", sum.toString())
    }

    @Test
    fun td4SkeletonHasZeroToolUsage() {
        val prompts = AgentMode.entries.map { SystemPrompts.build(it) } +
            SystemPrompts.forSubagent(SubagentRole.EXECUTOR) +
            SystemPrompts.forSubagent(SubagentRole.RESEARCHER)
        val count = prompts.sumOf { countOccurrences(it, "offset is 1-based") }
        assertEquals(0, count, "system-prompt skeleton must carry no tool-usage text")
        record("TD4_skeleton_zero_tool_usage", count.toString())
    }

    @Test
    fun td5SpecGuideInGenerateSpec() {
        // 反转锚（2026-12-18）：spec 撰写方法论（SPEC_WRITING_GUIDE）归系统提示词，
        // generate_spec 描述只留行为契约；'root cause' 方法论字样不得出现在描述里。
        val contained = descriptions().generateSpec.contains("root cause")
        assertEquals(false, contained, "generate_spec description must NOT carry the judgment-level spec guide")
        record("TD5_spec_guide_in_generate_spec", contained.toString())
    }

    /** kanban_tool 只被读取描述；存储实现留空即可，不触发任何真操作。 */
    private class EmptyRequirementStore : RequirementStore {
        override suspend fun listByProject(projectId: String): List<Requirement> = emptyList()
        override suspend fun listDone(projectId: String, page: Int, pageSize: Int): List<Requirement> = emptyList()
        override suspend fun get(id: String): Requirement? = null
        override suspend fun insert(requirement: Requirement) = Unit
        override suspend fun update(requirement: Requirement) = Unit
        override suspend fun delete(id: String) = Unit
        override suspend fun deleteByProject(projectId: String) = Unit
        override suspend fun insertRevision(requirementId: String, revision: RequirementRevision) = Unit
        override suspend fun listRevisions(requirementId: String): List<RequirementRevision> = emptyList()
    }
}
