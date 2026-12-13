package xyz.mederi.plan

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import xyz.mederi.domain.model.AgentMode
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * ST1 计划修订机制契约自检：观测写入 core/build/plan-revision-observations.json。
 *
 * 钉死五件事：修订档唯一、版本号递增、简述+自动改动清单成对、执行态写入不触发修订、
 * 修订历史只在展示期拼装而不落盘。
 */
class PlanRevisionContractTest {

    private val tmpDir = File.createTempFile("mederi-plan-revision-contract", "").apply {
        delete(); mkdirs()
    }
    private val planStore = testPlanStore(tmpDir)
    private val sessionId = "sess_revision_contract"

    private val revisionFileName = Regex("^\\d{4}-\\d{2}-\\d{2}-\\d{4}\\.md$")

    @AfterTest
    fun cleanup() {
        tmpDir.deleteRecursively()
    }

    @Test
    fun `revision mechanism observations`() {
        val task = Subtask(
            index = 0,
            name = "alpha",
            planDetail = "Keep the behavior unchanged.",
            targetFiles = listOf("src/Main.kt"),
        )
        val original = Plan(
            id = "plan_revision_contract",
            projectId = "test-proj",
            title = "Revision contract",
            summary = "Revision contract summary",
            sessionId = sessionId,
            background = "Baseline behavior",
            approach = "Keep the original approach",
            status = PlanStatus.APPROVED,
            createdAt = "2026-12-10T00:00:00Z",
            // APPROVAL 模式：修订后必须回待批（人工重批口径；AUTONOMOUS 的自动批准由下方独立用例钉死）
            agentMode = AgentMode.APPROVAL,
            subtasks = listOf(task),
        )
        planStore.save(original)

        val revision = assertNotNull(
            planStore.submitDraft(original.copy(subtasks = listOf(task.copy(name = "beta"))), "TEST-REV-SUMMARY")
        )
        assertEquals(original.id, revision.plan.id)
        assertEquals(2, revision.plan.version)
        assertEquals(PlanStatus.PENDING_APPROVAL, revision.plan.status)

        val planDir = File(assertNotNull(planStore.getPlanAbsolutePath(original.id))).parentFile
        val revisionFiles = planDir.listFiles { f -> f.isFile && revisionFileName.matches(f.name) }?.toList().orEmpty()
        val revisionDoc = assertNotNull(revisionFiles.singleOrNull()).readText()

        val summaryOccurrences = revisionDoc.windowed("TEST-REV-SUMMARY".length)
            .count { it == "TEST-REV-SUMMARY" }
        val alphaOccurrences = revisionDoc.windowed("alpha".length).count { it == "alpha" }
        val betaOccurrences = revisionDoc.windowed("beta".length).count { it == "beta" }
        val alphaBetaPairs = minOf(alphaOccurrences, betaOccurrences)

        // 纯执行态写入：子任务状态 + 验证结果，走 updatePlan 路径。
        val afterStatusWrite = assertNotNull(planStore.updatePlan(original.id) { plan ->
            plan.copy(
                subtasks = plan.subtasks.map { st ->
                    st.copy(
                        status = SubtaskStatus.COMPLETED,
                        verificationResult = VerificationResult(status = VerifyStatus.PASS, evidence = "executed"),
                    )
                },
            )
        })
        val filesAfterStatusWrite = planDir.listFiles { f -> f.isFile && revisionFileName.matches(f.name) }
            ?.size ?: 0

        val preview = planStore.planDocumentMarkdown(afterStatusWrite)
        val diskMarkdown = File(planDir, "plan.md").readText()
        val appendixAssembled =
            preview.substringAfter("## 修订历史", "").contains("TEST-REV-SUMMARY") &&
                Regex("\\d{4}-\\d{2}-\\d{2}-\\d{4} —— ").containsMatchIn(preview) &&
                !diskMarkdown.contains("## 修订历史")

        val observations = buildJsonObject {
            put("ST1_REVISION_FILE_COUNT", revisionFiles.size)
            put("ST1_VERSION_INCREMENT", revision.plan.version)
            put("ST1_REVISION_DOC_CONTENT", summaryOccurrences + alphaBetaPairs)
            put("ST1_STATUS_WRITE_NO_REVISION", "$filesAfterStatusWrite,${afterStatusWrite.version}")
            put("ST1_APPENDIX_ASSEMBLED", if (appendixAssembled) 1 else 0)
        }
        val output = File("build/plan-revision-observations.json").apply { parentFile.mkdirs() }
        output.writeText(kotlinx.serialization.json.Json { prettyPrint = true }.encodeToString(observations))

        assertEquals(1, revisionFiles.size)
        assertEquals(2, revision.plan.version)
        assertEquals(2, summaryOccurrences + alphaBetaPairs)
        assertEquals("1,2", "$filesAfterStatusWrite,${afterStatusWrite.version}")
        assertTrue(appendixAssembled)
        assertFalse(diskMarkdown.contains("## 修订历史"))
    }

    @Test
    fun `autonomous revision auto approves`() {
        val task = Subtask(index = 0, name = "gamma", planDetail = "Keep behavior.", targetFiles = listOf("src/Main.kt"))
        val original = Plan(
            id = "plan_revision_autonomous",
            projectId = "test-proj",
            title = "Autonomous revision",
            summary = "Autonomous revision summary",
            sessionId = sessionId,
            approach = "Keep the original approach",
            status = PlanStatus.APPROVED,
            createdAt = "2026-12-10T00:00:00Z",
            agentMode = AgentMode.AUTONOMOUS,
            subtasks = listOf(task),
        )
        planStore.save(original)

        val revision = assertNotNull(
            planStore.submitDraft(original.copy(subtasks = listOf(task.copy(name = "omega"))), "AUTO-REV-SUMMARY")
        )
        assertEquals(original.id, revision.plan.id)
        assertEquals(2, revision.plan.version)
        // 自主模式：修订即自动批准立即执行（设计定案）；不产生待批悬挂
        assertEquals(PlanStatus.APPROVED, revision.plan.status)
    }
}
