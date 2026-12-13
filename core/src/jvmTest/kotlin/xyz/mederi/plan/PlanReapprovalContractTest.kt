package xyz.mederi.plan

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import xyz.mederi.Mederi
import xyz.mederi.api.AgentConfig
import xyz.mederi.api.CreateSessionRequest
import xyz.mederi.debug.DebugLog
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.domain.model.EventType
import xyz.mederi.domain.model.MederiEvent
import xyz.mederi.domain.model.Project
import xyz.mederi.store.InMemoryProjectStore
import xyz.mederi.tools.PlanTools
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * ST2 修订须重批契约自检：观测写入 core/build/plan-reapproval-observations.json。
 *
 * 用真实 Mederi + write_plan 工具走 APPROVAL 首次批准 → 同 ID 内容修订 → 修订后重批，
 * 钉死三件事：无新 ID/目录且回到 PENDING_APPROVAL、重批后恢复 APPROVED 可执行、
 * plan.json 不再出现 replacesPlanId / revisionReason 旧换版键。
 */
class PlanReapprovalContractTest {

    private val observations = linkedMapOf<String, String>()
    private val output = File("build/plan-reapproval-observations.json")
    private val prettyJson = Json { prettyPrint = true }

    private fun record(caseId: String, observed: String) {
        observations[caseId] = observed
        output.apply { parentFile.mkdirs() }.writeText(
            prettyJson.encodeToString(buildJsonObject { observations.forEach { (k, v) -> put(k, v) } }),
            Charsets.UTF_8,
        )
    }

    private fun planArgs(title: String) = Json { ignoreUnknownKeys = true }.decodeFromString<PlanTools.WritePlanArgs>(
        """
        {
          "title": "$title",
          "summary": "ST2 reapproval contract summary",
          "approach": "Revise the same plan ID in place and require explicit re-approval.",
          "languageStack": "Kotlin",
          "keyDecisions": [{"question":"修订身份","choice":"同 ID version+1","rationale":"修订档可追溯且无旧版残本"}],
          "changes": [{"module":"core","action":"MODIFY","filePath":"PlanStore.kt","description":"原地修订","rationale":"重批状态机"}],
          "subtasks": [{
            "name": "验证重批",
            "planDetail": "修订后核对落盘状态与版本",
            "targetFiles": ["PlanStore.kt"],
            "checkCommand": "true",
            "cases": [{"id":"ST2-01","kind":"DERIVED","input":"write_plan revision","observationSource":"plan.json status","expectedExact":"APPROVED","detects":"修订后未重批即执行"}]
          }]
        }
        """.trimIndent()
    )

    @Test
    fun `revision requires fresh approval on the same plan id`() = runBlocking {
        val root = Files.createTempDirectory("st2-reapproval-contract").toFile()
        val previousLogDirectory = DebugLog.logDirectory
        val scope = CoroutineScope(Dispatchers.Default)
        try {
            val configRoot = File(root, "config")
            val workingDir = File(root, "working")
            val projectDir = File(root, "repo").apply { mkdirs() }
            val projectStore = InMemoryProjectStore()
            projectStore.save(Project("test-proj", "ST2 fixture", projectDir.absolutePath, "now", "now"))

            val mederi = Mederi.create {
                configDir = configRoot.absolutePath
                workingDirectory = workingDir.absolutePath
                this.projectStore = projectStore
            }
            try {
                val paths = requireNotNull(mederi.paths)
                val session = mederi.sessions.create(
                    CreateSessionRequest(AgentConfig(AgentMode.APPROVAL), "test-proj", "ST2")
                )
                val eventBus = MutableSharedFlow<MederiEvent>(replay = 32)
                val planStore = PlanStore(session.projectId, paths.projectPlansRoot(session.projectId))
                val requester = PlanApprovalRequester(session.id, eventBus)
                val tools = PlanTools(
                    sessionId = session.id,
                    agentMode = AgentMode.APPROVAL,
                    planStore = planStore,
                    planApprovalRequester = requester,
                    notebook = Notebook(listOf(projectDir.absolutePath)),
                    eventBus = eventBus,
                )

                // 首次草案：用户批准一次后才进入 APPROVED。
                val watching = CompletableDeferred<Unit>()
                val firstWatcher = scope.launch {
                    watching.complete(Unit)
                    val requested = eventBus.filter {
                        it.type == EventType.PLAN_APPROVAL_REQUESTED && it.sessionId == session.id
                    }.first()
                    requester.resolve(requireNotNull(requested.payload["planId"]), true)
                }
                withTimeout(5_000) { watching.await() }
                val firstResult = tools.WritePlanTool().execute(planArgs("ST2 approved baseline"))
                assertFalse(firstResult.startsWith("Error:"), firstResult)
                firstWatcher.join()
                val baseline = assertNotNull(planStore.loadBySession(session.id))
                assertEquals(PlanStatus.APPROVED, baseline.status)
                assertEquals(1, baseline.version)

                // 修订提交：同 ID、revisionSummary 非空，审批模式留下待重批草案且不再监听首次批准。
                firstWatcher.cancel()
                val pendingWrite = scope.async {
                    tools.WritePlanTool().execute(
                        planArgs("ST2 revised title").copy(
                            planId = baseline.id,
                            revisionSummary = "ST2-REV-SUMMARY",
                        )
                    )
                }
                try {
                    val revised = withTimeout(5_000) {
                        var current: Plan? = null
                        while (current == null || current.version != 2 || current.status != PlanStatus.PENDING_APPROVAL) {
                            current = planStore.load(baseline.id)
                            delay(20)
                        }
                        current
                    }
                    assertNotNull(revised)
                    assertEquals(baseline.id, revised.id, "修订必须原地保留计划 ID")
                    assertEquals(2, revised.version)
                    val planDirs = listOf("plans", "plans-done", "plans-voided").sumOf { folder ->
                        File(paths.projectPlansRoot(session.projectId), folder)
                            .listFiles { dir -> dir.isDirectory && File(dir, "plan.json").isFile }
                            ?.size ?: 0
                    }
                    assertEquals(1, planDirs, "同 ID 修订不得产生第二个计划目录")
                    assertEquals(1, planStore.listBySession(session.id).size)
                    record("ST2_REVISED_SAME_ID_PENDING", "$planDirs,${revised.status.name}")

                    // 重批：approveDraft 按 planId 直接激活同 ID 的最新草案，跨 turn 恢复走同一路径。
                    val approval = assertNotNull(planStore.approveDraft(revised))
                    assertEquals(PlanStatus.APPROVED, approval.plan.status)
                    val executable = assertNotNull(planStore.loadBySession(session.id))
                    assertEquals(baseline.id, executable.id)
                    assertEquals(2, executable.version)
                    record("ST2_REAPPROVE_RESUMES", executable.status.name)

                    val planJson = File(paths.projectPlansRoot(session.projectId), "plans/${baseline.id}/plan.json").readText()
                    val legacyKeyCount = listOf("replacesPlanId", "revisionReason").sumOf { key ->
                        Regex("\"$key\"\\s*:").findAll(planJson).count()
                    }
                    record("ST2_REPLACES_FIELD_GONE", legacyKeyCount.toString())

                    assertEquals("APPROVED", executable.status.name)
                    assertEquals(0, legacyKeyCount, "plan.json 不得残留旧换版键")
                    assertTrue(planDirs == 1)
                } finally {
                    pendingWrite.cancel()
                }
            } finally {
                scope.cancel()
                mederi.dataDatabaseManager?.driver?.close()
            }
        } finally {
            DebugLog.logDirectory = previousLogDirectory
            root.deleteRecursively()
            assertTrue(output.isFile, "观测文件必须落盘：${output.path}")
        }
    }
}
