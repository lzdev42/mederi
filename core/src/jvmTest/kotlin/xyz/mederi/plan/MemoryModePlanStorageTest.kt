package xyz.mederi.plan

import ai.koog.agents.core.tools.SimpleTool
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import xyz.mederi.Mederi
import xyz.mederi.debug.DebugLog
import xyz.mederi.domain.model.MederiEvent
import xyz.mederi.prompt.SystemPrompts
import xyz.mederi.tools.PlanTools
import xyz.mederi.tools.ToolFactory
import xyz.mederi.tools.ToolName
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * ST2a：纯内存模式（无 configDir）计划不可用但对话管线照常的契约观测。
 *
 * 断言后写入 `core/build/memmode-plan-observations.json`（与 WorkdirBootstrapContractTest 同模式），
 * 供父代理按固定期望值验收。
 */
class MemoryModePlanStorageTest {

    companion object {
        private val observationFile = File("build/memmode-plan-observations.json")
        private val observations = linkedMapOf<String, String>()
        private val json = Json { prettyPrint = true }

        private fun record(caseId: String, observed: String) {
            observations[caseId] = observed
            observationFile.apply { parentFile?.mkdirs() }
                .writeText(
                    json.encodeToString(MapSerializer(String.serializer(), String.serializer()), observations.toMap()),
                    Charsets.UTF_8,
                )
        }
    }

    @Test
    fun memoryModePlanToolReturnsHonestErrorAndPipelineStillAssembles() = runBlocking {
        val previousLogDirectory = DebugLog.logDirectory
        try {
            val mederi = Mederi.create {}
            try {
                // 内存模式由 Mederi 真实装配给出：无工作目录注册表 → 执行链无项目数据根。
                assertNull(mederi.paths, "纯内存模式不得构造持久化路径注册表")
                val dir = Files.createTempDirectory("memmode-plan").toFile()
                val bus = MutableSharedFlow<MederiEvent>(extraBufferCapacity = 16)
                val sessionId = "memmode-plan-session"
                val registry = ToolFactory.build(
                    directories = listOf(dir.absolutePath),
                    sessionId = sessionId,
                    historyStore = mederi.historyStore!!,
                    eventBus = bus,
                    modelContextWindow = null,
                    newContextWindowFlag = AtomicBoolean(false),
                    projectId = "project",
                    planApprovalRequester = xyz.mederi.plan.PlanApprovalRequester(sessionId, bus),
                    // 这就是内存模式下 TurnExecutor.planStoreForProjectOrNull 的返回值。
                    planStore = null,
                    notebook = Notebook(listOf(dir.absolutePath)),
                    sessionStore = mederi.sessionStore!!,
                )

                // 普通对话的提示词组装（无活跃计划段）不抛异常。
                val prompt = SystemPrompts.composeSystemPrompt(
                    base = "base",
                    kanban = "",
                    environment = "env",
                    planTodo = SystemPrompts.dynamicSuffix(null, null),
                    planLast = false,
                )
                assertTrue(prompt.contains("base") && prompt.contains("env"))

                @Suppress("UNCHECKED_CAST")
                val writePlan = registry.getTool(ToolName.WRITE_PLAN.value) as SimpleTool<PlanTools.WritePlanArgs>
                val result = writePlan.execute(PlanTools.WritePlanArgs(title = "Memory mode probe"))
                val honest = result.startsWith("Error: ") && result.contains(PLAN_STORAGE_UNAVAILABLE_MESSAGE)
                assertTrue(honest, "内存模式 write_plan 必须返回诚实错误，实际: $result")
                record("MEMORY_PLAN_TOOL_HONEST_ERROR", if (honest) "1" else "0")

                // 不产生任何计划落盘副作用。
                assertEquals(emptyList<File>(), dir.listFiles()?.toList().orEmpty().filter { it.name == "projects" })
                dir.deleteRecursively()
                Unit
            } finally {
                mederi.dataDatabaseManager?.driver?.close()
            }
        } finally {
            DebugLog.logDirectory = previousLogDirectory
        }
    }
}
