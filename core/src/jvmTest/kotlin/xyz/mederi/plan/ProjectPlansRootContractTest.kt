package xyz.mederi.plan

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import xyz.mederi.Mederi
import xyz.mederi.api.AgentConfig
import xyz.mederi.api.CreateSessionRequest
import xyz.mederi.debug.DebugLog
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.domain.model.MederiEvent
import xyz.mederi.domain.model.Project
import xyz.mederi.store.InMemoryProjectStore
import xyz.mederi.tools.PlanTools
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * ST0：计划落盘根与 UI 链同根契约观测。
 *
 * 用真实 Mederi 装配 + 真实 write_plan 工具落盘，断言后写入
 * `core/build/project-plans-observations.json`（UTF-8、键值全字符串），供验收按固定值采集。
 *
 * core jvmTest 不依赖 app:shared，故「UI 链」走等价桥路径：按 MederiAiCore.planStoreForSession
 * 的同一入口 `paths.projectPlansRoot(session.projectId)` 取根，再调
 * loadPlanForDocument + planDocumentMarkdown（即 getPlanDocument 的服务端实现）。
 */
class ProjectPlansRootContractTest {

    companion object {
        private val observationFile = File("build/project-plans-observations.json")
        private val observations = linkedMapOf<String, String>()
        private val json = Json { prettyPrint = true }

        private fun record(caseId: String, observed: String) {
            observations[caseId] = observed
            observationFile.apply { parentFile?.mkdirs() }.writeText(
                json.encodeToString(MapSerializer(String.serializer(), String.serializer()), observations.toMap()),
                Charsets.UTF_8,
            )
        }

        private val planArgs = Json { ignoreUnknownKeys = true }.decodeFromString<PlanTools.WritePlanArgs>(
            """
            {
              "title": "ST0 项目级计划根契约",
              "summary": "ST0 契约正文标记",
              "approach": "把计划写到工作目录的项目计划根，并让 UI 链从同一根读取。",
              "languageStack": "Kotlin",
              "keyDecisions": [{"question":"落盘根","choice":"workingRoot/projects/<projectId>/plans","rationale":"唯一真理源"}],
              "changes": [{"module":"core","action":"MODIFY","filePath":"PlanStore.kt","description":"改计划根","rationale":"去双写"}],
              "subtasks": [{
                "name": "验证计划根",
                "planDetail": "落盘后核对路径与正文",
                "targetFiles": ["PlanStore.kt"],
                "checkCommand": "true",
                "cases": [{"id":"V-01","kind":"DERIVED","input":"write_plan","observationSource":"plan.json 相对路径","expectedExact":"projects/test-proj/plans","detects":"落盘根漂移"}]
              }]
            }
            """.trimIndent()
        )
    }

    @Test
    fun writePlanLandsInProjectRootAndBridgeChainReadsTheSameBody() = runBlocking {
        val root = Files.createTempDirectory("st0-project-plans").toFile()
        val previousLogDirectory = DebugLog.logDirectory
        try {
            val config = File(root, "config")
            val working = File(root, "working")
            val projectDir = File(root, "repo").apply { mkdirs() }
            val projectStore = InMemoryProjectStore()
            projectStore.save(Project("test-proj", "ST0 fixture", projectDir.absolutePath, "now", "now"))

            val mederi = Mederi.create {
                configDir = config.absolutePath
                workingDirectory = working.absolutePath
                this.projectStore = projectStore
            }
            try {
                val paths = requireNotNull(mederi.paths)
                val session = mederi.sessions.create(
                    CreateSessionRequest(AgentConfig(AgentMode.AUTONOMOUS), "test-proj", "ST0")
                )
                assertEquals("test-proj", session.projectId, "工作会话必须绑定项目")

                val planStore = PlanStore(session.projectId, paths.projectPlansRoot(session.projectId))
                val tools = PlanTools(
                    sessionId = session.id,
                    agentMode = AgentMode.AUTONOMOUS,
                    planStore = planStore,
                    planApprovalRequester = null,
                    notebook = Notebook(listOf(projectDir.absolutePath)),
                    eventBus = MutableSharedFlow<MederiEvent>(replay = 16),
                )
                val writeResult = tools.WritePlanTool().execute(planArgs)
                assertFalse(writeResult.startsWith("Error:"), writeResult)

                val plans = planStore.listBySession(session.id)
                assertEquals(1, plans.size, "write_plan 应只落一份计划，无 plan-evidence 双写")
                val plan = plans.single()

                // ① 唯一落盘根：projects/test-proj/plans/<planId>/plan.json
                val planJson = File(paths.projectPlansRoot("test-proj"), "plans/${plan.id}/plan.json")
                assertTrue(planJson.isFile, "plan.json 必须落在新项目计划根")
                val planJsonRel = planJson.relativeTo(paths.workingRoot).path.replace(File.separatorChar, '/')
                assertEquals("projects/test-proj/plans/${plan.id}/plan.json", planJsonRel)
                val rootRel = planJson.parentFile.parentFile.relativeTo(paths.workingRoot).path
                    .replace(File.separatorChar, '/')
                assertEquals("projects/test-proj/plans", rootRel)
                record("ST0_PLAN_NEW_ROOT", rootRel)

                // ② 项目仓库不得出现 .mederi/plans*（Notebook 仅写 notebook.md）
                val repoMederi = File(projectDir, ".mederi")
                val repoPlansDirs = if (repoMederi.isDirectory) {
                    repoMederi.listFiles { dir ->
                        dir.isDirectory && dir.name in setOf("plans", "plans-done", "plans-voided")
                    }?.size ?: 0
                } else 0
                assertEquals(0, repoPlansDirs)
                record("ST0_NO_REPO_MEDERI_PLANS", repoPlansDirs.toString())

                // ③ UI 链等价桥路径：与 MederiAiCore.planStoreForSession 同一根解析入口
                val uiSession = mederi.sessions.get(session.id)
                val uiStore = PlanStore(uiSession.projectId, paths.projectPlansRoot(uiSession.projectId))
                val body = uiStore.loadPlanForDocument(session.id, plan.id)
                    ?.let(uiStore::planDocumentMarkdown).orEmpty()
                val uiReadable = if (body.contains("ST0 契约正文标记")) 1 else 0
                assertEquals(1, uiReadable, "UI 链必须能从同一项目计划根读到正文")
                record("ST0_UI_SAME_ROOT", uiReadable.toString())
            } finally {
                mederi.dataDatabaseManager?.driver?.close()
            }
        } finally {
            DebugLog.logDirectory = previousLogDirectory
            root.deleteRecursively()
        }
    }
}
