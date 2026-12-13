package xyz.mederi.plan

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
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
import java.util.Collections
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Spec 修正契约自检：观测写入 core/build/spec-correction-contract.json。
 *
 * spec 是批准后的执行态 HOW（不是计划正文）：修正只追加 specChanges、不翻版本、不落修订档、
 * 不触发重批；generate_spec 对齐门禁硬拒绝错配到别的 subtaskIndex 的 spec。
 * 基建沿用 PlanReapprovalContractTest（真实 Mederi + write_plan 工具 + 审批请求器 + PlanTools 直调）。
 */
class SpecCorrectionContractTest {

    private val observations = linkedMapOf<String, String>()
    private val output = File("build/spec-correction-contract.json")
    private val prettyJson = Json { prettyPrint = true }
    private val testClass = "xyz.mederi.plan.SpecCorrectionContractTest"

    private fun record(caseId: String, observed: String) {
        observations[caseId] = observed
        output.apply { parentFile.mkdirs() }.writeText(
            prettyJson.encodeToString(buildJsonObject { observations.forEach { (k, v) -> put(k, v) } }),
            Charsets.UTF_8,
        )
    }

    private fun planArgs() = Json { ignoreUnknownKeys = true }.decodeFromString<PlanTools.WritePlanArgs>(
        """
        {
          "title": "Spec correction contract",
          "summary": "Spec corrections stay in execution state and alignment is enforced.",
          "approach": "Generate aligned specs per subtask, correct in place, reject swapped specs.",
          "languageStack": "Kotlin",
          "keyDecisions": [{"question":"spec 分层","choice":"spec 属执行态","rationale":"不给人审批且不翻版本"}],
          "changes": [{"module":"core","action":"MODIFY","filePath":"PlanTools.kt","description":"generate_spec 对齐门禁与执行态修正","rationale":"防止错位 spec 静默入库与修正死锁"}],
          "subtasks": [
            {
              "name": "指纹与修正语义",
              "planDetail": "SubtaskFingerprint 去掉 spec；修正 spec 不重批",
              "targetFiles": ["PlanStore.kt", "PlanTools.kt"],
              "checkCommand": "./gradlew :core:jvmTest --tests '$testClass'",
              "cases": [{"id":"SPEC-CORR-01","kind":"DERIVED","input":"correct an existing spec","observationSource":"plan.json version / specChanges","expectedExact":"1","detects":"spec 修正误翻版本或触发重批"}]
            },
            {
              "name": "对齐门禁",
              "planDetail": "拒绝错配到其他子任务的 spec",
              "targetFiles": ["PlanTools.kt"],
              "checkCommand": "true",
              "cases": [{"id":"SPEC-CORR-02","kind":"DERIVED","input":"submit a spec with another case ID","observationSource":"generate_spec error text","expectedExact":"1","detects":"错位 spec 被静默接受"}]
            },
            {
              "name": "对齐通过",
              "planDetail": "合法 spec 通过并落盘",
              "targetFiles": ["PlanTools.kt"],
              "checkCommand": "./gradlew :core:jvmTest --tests '$testClass'",
              "cases": [{"id":"SPEC-CORR-03","kind":"DERIVED","input":"submit an aligned spec","observationSource":"Subtask.spec","expectedExact":"1","detects":"合法 spec 被误拒"}]
            }
          ]
        }
        """.trimIndent()
    )

    @Test
    fun `spec corrections never reapprove and misaligned specs are rejected`() = runBlocking {
        val root = Files.createTempDirectory("spec-correction-contract").toFile()
        val previousLogDirectory = DebugLog.logDirectory
        val scope = CoroutineScope(Dispatchers.Default)
        try {
            val configRoot = File(root, "config")
            val workingDir = File(root, "working")
            val projectDir = File(root, "repo").apply { mkdirs() }
            val projectStore = InMemoryProjectStore()
            projectStore.save(Project("test-proj", "Spec correction fixture", projectDir.absolutePath, "now", "now"))

            val mederi = Mederi.create {
                configDir = configRoot.absolutePath
                workingDirectory = workingDir.absolutePath
                this.projectStore = projectStore
            }
            try {
                val paths = requireNotNull(mederi.paths)
                val session = mederi.sessions.create(
                    CreateSessionRequest(AgentConfig(AgentMode.APPROVAL), "test-proj", "spec-contract")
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
                val approvalRequests = Collections.synchronizedList(mutableListOf<MederiEvent>())
                scope.launch {
                    eventBus.collect {
                        if (it.type == EventType.PLAN_APPROVAL_REQUESTED) approvalRequests.add(it)
                    }
                }

                // 首次批准（v1, APPROVED）：审批请求器只在 write_plan 阶段介入。
                val watcherReady = CompletableDeferred<Unit>()
                val firstWatcher = scope.launch {
                    watcherReady.complete(Unit)
                    val requested = eventBus.filter {
                        it.type == EventType.PLAN_APPROVAL_REQUESTED && it.sessionId == session.id
                    }.first()
                    requester.resolve(requireNotNull(requested.payload["planId"]), true)
                }
                withTimeout(5_000) { watcherReady.await() }
                val writeResult = tools.WritePlanTool().execute(planArgs())
                assertFalse(writeResult.startsWith("Error:"), writeResult)
                firstWatcher.join()
                val baseline = assertNotNull(planStore.loadBySession(session.id))
                assertEquals(PlanStatus.APPROVED, baseline.status)
                assertEquals(1, baseline.version)
                assertEquals(3, baseline.subtasks.size)

                // spec_correction_no_reapproval：首次生成 + 修正，版本/修订档/审批链均不动。
                val firstSpec = "1. Update PlanStore and PlanTools for case SPEC-CORR-01. " +
                    "2. Check with ./gradlew :core:jvmTest --tests '$testClass'."
                val firstResult = tools.GenerateSpecTool().execute(
                    PlanTools.GenerateSpecArgs(baseline.id, 0, firstSpec)
                )
                assertFalse(firstResult.startsWith("Error:"), firstResult)
                val correctedSpec = "1. Remove spec from the fingerprint for case SPEC-CORR-01. " +
                    "2. Route corrections through updatePlan; check with ./gradlew :core:jvmTest --tests '$testClass'."
                val correctionResult = tools.GenerateSpecTool().execute(
                    PlanTools.GenerateSpecArgs(
                        planId = baseline.id,
                        subtaskIndex = 0,
                        spec = correctedSpec,
                        reason = "old spec treated spec corrections as plan revisions",
                    )
                )
                assertFalse(correctionResult.startsWith("Error:"), correctionResult)
                val afterCorrection = assertNotNull(planStore.load(baseline.id))
                assertEquals(1, afterCorrection.version)
                assertTrue(
                    afterCorrection.status == PlanStatus.APPROVED ||
                        afterCorrection.status == PlanStatus.IN_PROGRESS,
                    "spec 修正不得把计划翻成 PENDING_APPROVAL：${afterCorrection.status}"
                )
                val changes = afterCorrection.subtasks[0].specChanges
                assertEquals(2, changes.size)
                assertNull(changes[0].oldSpec)
                assertEquals(firstSpec, changes[1].oldSpec)
                assertEquals(correctedSpec, changes[1].newSpec)
                assertEquals("old spec treated spec corrections as plan revisions", changes[1].reason)
                val revisionFiles = File(paths.projectPlansRoot(session.projectId), "plans/${baseline.id}")
                    .listFiles { file -> file.isFile && Regex("^\\d{4}-\\d{2}-\\d{2}-\\d{4}(-\\d+)?\\.md$").matches(file.name) }
                    ?.size ?: 0
                assertEquals(0, revisionFiles, "spec 修正不得落修订档")
                record("spec_correction_no_reapproval", afterCorrection.version.toString())

                // spec_revision_log_visible：再次修正（回退尝试）时，返回值必须带出既有修订日志
                // （AI 抗遗忘锚点：防上下文压缩后 A→B→A 循环修订）。
                val revertResult = tools.GenerateSpecTool().execute(
                    PlanTools.GenerateSpecArgs(
                        planId = baseline.id,
                        subtaskIndex = 0,
                        spec = firstSpec,
                        reason = "revert attempt — must see earlier revision reason",
                    )
                )
                assertFalse(revertResult.startsWith("Error:"), revertResult)
                assertTrue(revertResult.contains("Spec revision log"), revertResult)
                assertTrue(
                    revertResult.contains("old spec treated spec corrections as plan revisions"),
                    "修正返回值必须回显既有修订原因（AI 抗遗忘）：$revertResult"
                )
                record("spec_revision_log_visible", "1")

                // misaligned_spec_rejected：把别的子任务 case ID 的 spec 发给目标子任务，盘上 spec 不变。
                val alignedSecondSpec = "1. Enforce the alignment gate for case SPEC-CORR-02 before writing."
                val secondResult = tools.GenerateSpecTool().execute(
                    PlanTools.GenerateSpecArgs(baseline.id, 1, alignedSecondSpec)
                )
                assertFalse(secondResult.startsWith("Error:"), secondResult)
                val misalignedSpec = "1. Implement the fingerprint change for case SPEC-CORR-01 instead."
                val misalignedResult = tools.GenerateSpecTool().execute(
                    PlanTools.GenerateSpecArgs(
                        planId = baseline.id,
                        subtaskIndex = 1,
                        spec = misalignedSpec,
                        reason = "attempted to swap specs between subtasks",
                        revisionSummary = "swapped spec",
                    )
                )
                assertTrue(misalignedResult.startsWith("Error:"), misalignedResult)
                assertTrue(misalignedResult.contains("does not align"), misalignedResult)
                assertEquals(alignedSecondSpec, assertNotNull(planStore.load(baseline.id)).subtasks[1].spec)
                record("misaligned_spec_rejected", "1")

                // aligned_spec_accepted：对齐 spec 通过并写入目标子任务。
                val alignedThirdSpec = "1. Add the contract test for case SPEC-CORR-03. " +
                    "2. Check with ./gradlew :core:jvmTest --tests '$testClass'."
                val acceptedResult = tools.GenerateSpecTool().execute(
                    PlanTools.GenerateSpecArgs(baseline.id, 2, alignedThirdSpec)
                )
                assertFalse(acceptedResult.startsWith("Error:"), acceptedResult)
                assertEquals(alignedThirdSpec, assertNotNull(planStore.load(baseline.id)).subtasks[2].spec)
                record("aligned_spec_accepted", "1")

                assertEquals(1, approvalRequests.size, "spec 生成/修正不得触发审批请求")
                assertEquals(1, assertNotNull(planStore.load(baseline.id)).version)
                assertEquals(0, revisionFiles)
                assertEquals(
                    mapOf(
                        "spec_correction_no_reapproval" to "1",
                        "spec_revision_log_visible" to "1",
                        "misaligned_spec_rejected" to "1",
                        "aligned_spec_accepted" to "1",
                    ),
                    observations
                )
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
