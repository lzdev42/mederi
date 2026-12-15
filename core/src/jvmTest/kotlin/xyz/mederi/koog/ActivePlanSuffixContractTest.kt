package xyz.mederi.koog

import ai.koog.agents.core.tools.SimpleTool
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import xyz.mederi.config.MederiPaths
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.domain.model.MederiEvent
import xyz.mederi.plan.PLAN_STORAGE_UNAVAILABLE_MESSAGE
import xyz.mederi.plan.Plan
import xyz.mederi.plan.PlanStatus
import xyz.mederi.plan.PlanStore
import xyz.mederi.plan.Subtask
import xyz.mederi.prompt.ActivePlansSuffix
import xyz.mederi.prompt.SystemPrompts
import xyz.mederi.store.InMemoryHistoryStore
import xyz.mederi.tools.QueryPlansTool
import xyz.mederi.tools.ToolFactory
import xyz.mederi.tools.ToolName
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * ST3：项目级活跃计划尾部注入 + 只读计划查询的契约观测。
 *
 * 两个用例分别写 `core/build/plan-suffix-observations.json` 的固定键：
 * ST3_SUFFIX_CROSS_SESSION / ST3_QUERY_ALL_STATUSES。
 */
class ActivePlanSuffixContractTest {

    companion object {
        private const val PROJECT_ID = "st3_project"
        private val observationFile = File("build/plan-suffix-observations.json")
        private val observations = linkedMapOf<String, String>()
        private val json = Json { prettyPrint = true }

        private fun record(caseId: String, observed: String) {
            observations[caseId] = observed
            observationFile.apply { parentFile?.mkdirs() }.writeText(
                json.encodeToString(MapSerializer(String.serializer(), String.serializer()), observations.toMap()),
                Charsets.UTF_8,
            )
        }

        private fun newStore(root: File): PlanStore =
            PlanStore(PROJECT_ID, MederiPaths.projectPlansRoot(File(root, "projects"), PROJECT_ID))

        private fun plan(
            id: String,
            sessionId: String,
            status: PlanStatus,
            title: String,
            summary: String,
            version: Int = 1,
            createdAt: String = "2026-12-10T00:00:00Z",
        ): Plan = Plan(
            id = id,
            projectId = PROJECT_ID,
            title = title,
            summary = summary,
            sessionId = sessionId,
            subtasks = listOf(Subtask(index = 0, name = "Inspect", planDetail = "Inspect the stored plan")),
            status = status,
            createdAt = createdAt,
            agentMode = AgentMode.AUTONOMOUS,
            version = version,
        )
    }

    @Test
    fun crossSessionSuffixContainsOtherSessionsActivePlan() {
        val root = Files.createTempDirectory("st3-suffix").toFile()
        try {
            val storeA = newStore(root)
            storeA.save(
                plan(
                    id = "plan_a",
                    sessionId = "session_A",
                    status = PlanStatus.APPROVED,
                    title = "Alpha from session A",
                    summary = "Session A summary marker",
                )
            )

            // 会话 B 用同一项目根、独立 PlanStore 实例组装系统提示词。
            val storeB = newStore(root)
            val suffix = ActivePlansSuffix.forProject(storeB)
            val expectedLine = "Alpha from session A (#plan_a) | APPROVED | Session A summary marker"
            val dynamicSuffix = SystemPrompts.dynamicSuffix(null, null) + suffix
            val prompt = SystemPrompts.composeSystemPrompt(
                base = "base",
                kanban = "\n\n# Open Kanban\n- item",
                environment = "\n\n# Runtime Environment\nProject dir: /p",
                planTodo = SystemPrompts.dynamicSuffix(null, null),
                activePlans = suffix,
                planLast = false,
            )
            val kanbanIdx = prompt.indexOf("# Open Kanban")
            val activeIdx = prompt.indexOf("# Active Plans in This Project")
            val envIdx = prompt.indexOf("# Runtime Environment")
            val okay = dynamicSuffix.contains(expectedLine) &&
                kanbanIdx in 0..activeIdx && activeIdx in 0..envIdx
            assertTrue(
                okay,
                "B 的动态段必须含 A 的活跃计划行，且新段在看板之后、环境之前；实际提示词: $prompt"
            )
            record("ST3_SUFFIX_CROSS_SESSION", if (okay) "1" else "0")
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun queryToolReturnsAllStatusesAndMemoryModeIsHonest() = runBlocking {
        val root = Files.createTempDirectory("st3-query").toFile()
        try {
            val store = newStore(root)
            store.save(
                plan(
                    id = "plan_active", sessionId = "s_active", status = PlanStatus.IN_PROGRESS,
                    title = "Active", summary = "Active summary",
                )
            )
            store.save(
                plan(
                    id = "plan_done", sessionId = "s_done", status = PlanStatus.COMPLETED,
                    title = "Archived", summary = "Completed summary",
                )
            )
            store.archive("plan_done")
            store.save(
                plan(
                    id = "plan_void", sessionId = "s_void", status = PlanStatus.APPROVED,
                    title = "Voided", summary = "Voided summary",
                )
            )
            store.voidActivePlans("s_void")

            val registry = ToolFactory.build(
                directories = listOf(root.absolutePath),
                sessionId = "s_active",
                historyStore = InMemoryHistoryStore(),
                eventBus = MutableSharedFlow<MederiEvent>(extraBufferCapacity = 16),
                modelContextWindow = null,
                newContextWindowFlag = AtomicBoolean(false),
                projectId = PROJECT_ID,
                planStore = store,
            )
            @Suppress("UNCHECKED_CAST")
            val query = registry.getTool(ToolName.QUERY_PLANS.value) as SimpleTool<QueryPlansTool.QueryPlansArgs>
            val result = query.execute(QueryPlansTool.QueryPlansArgs())
            val count = result.lineSequence().count { it.contains("(#plan_") }
            assertEquals(3, count, "查询工具必须返回活跃/归档/作废三条计划，实际: $result")
            assertTrue(result.contains("| COMPLETED | v1 |"), "归档计划状态与版本必须如实呈现: $result")
            assertTrue(result.contains("| VOIDED | v1 |"), "作废计划状态与版本必须如实呈现: $result")
            record("ST3_QUERY_ALL_STATUSES", count.toString())

            // 内存模式：保留工具名与 schema，但调用返回统一诚实错误，不返回空列表冒充"没有计划"。
            val memoryRegistry = ToolFactory.build(
                directories = listOf(root.absolutePath),
                sessionId = "s_active",
                historyStore = InMemoryHistoryStore(),
                eventBus = MutableSharedFlow<MederiEvent>(extraBufferCapacity = 16),
                modelContextWindow = null,
                newContextWindowFlag = AtomicBoolean(false),
                projectId = PROJECT_ID,
                planStore = null,
            )
            @Suppress("UNCHECKED_CAST")
            val memoryQuery = memoryRegistry.getTool(ToolName.QUERY_PLANS.value) as SimpleTool<QueryPlansTool.QueryPlansArgs>
            val memoryResult = memoryQuery.execute(QueryPlansTool.QueryPlansArgs())
            assertTrue(
                memoryResult.startsWith("Error: ") && memoryResult.contains(PLAN_STORAGE_UNAVAILABLE_MESSAGE),
                "内存模式 query_plans 必须返回诚实错误，实际: $memoryResult"
            )
        } finally {
            root.deleteRecursively()
        }
    }
}
