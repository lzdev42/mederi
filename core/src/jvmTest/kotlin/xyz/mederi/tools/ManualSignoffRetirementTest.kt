package xyz.mederi.tools

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.plan.CaseKind
import xyz.mederi.plan.ContractCase
import xyz.mederi.plan.Expected
import xyz.mederi.plan.Notebook
import xyz.mederi.plan.Plan
import xyz.mederi.plan.PlanStatus
import xyz.mederi.plan.Subtask
import xyz.mederi.plan.SubtaskStatus
import xyz.mederi.plan.VerifyStatus
import xyz.mederi.plan.testPlanStore
import xyz.mederi.plan.testProjectPlansRoot
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * 2026-12-12 用户终裁：计划层签认彻底退役，人工验收归看板。
 * 钉死三件事：新计划拒绝 MANUAL case；存量全 MANUAL 子任务 verify 直接收口；存量 plan.json 解码容错。
 */
class ManualSignoffRetirementTest {

    @Test
    fun `write plan rejects a MANUAL case with retired message`() = runBlocking {
        val root = createTempDirectory().toFile()
        try {
            val store = testPlanStore(root)
            val tool = PlanTools(
                "session", AgentMode.APPROVAL, store, null,
                Notebook(emptyList()), MutableSharedFlow()
            ).WritePlanTool()
            val args = PlanTools.WritePlanArgs(
                title = "retired manual", approach = "n/a", languageStack = "Kotlin",
                keyDecisions = listOf(PlanTools.DecisionArg("d", "c", "r")),
                changes = listOf(PlanTools.PlannedChangeArg("core", "MODIFY", "a.kt", "change", "reason")),
                subtasks = listOf(
                    PlanTools.SubtaskArg(
                        name = "legacy case",
                        planDetail = "brief",
                        targetFiles = listOf("a.kt"),
                        cases = listOf(
                            PlanTools.ContractCaseArg(
                                id = "M1", kind = "MANUAL", input = "in",
                                observationSource = "operator inspection", detects = "visual regression",
                                expectedCriteria = "layout stable", manual = true,
                            )
                        ),
                        checkCommand = "printf '{}'",
                    )
                ),
            )
            val result = tool.execute(args)
            assertTrue(result.startsWith("Error:"), result)
            assertTrue(result.contains("MANUAL cases are retired"), result)
            assertTrue(result.contains("2026-12-12"), result)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `legacy all-manual subtask is completed with kanban note after verify`() = runBlocking {
        val root = createTempDirectory().toFile()
        try {
            val store = testPlanStore(root)
            val manual = ContractCase(
                id = "M1", kind = CaseKind.MANUAL, input = "in",
                observationSource = "operator inspection", expected = Expected.Criteria("layout stable"),
                detects = "visual regression", manual = true,
            )
            // 绕过 validatePlan 直接落盘：模拟签认退役前的存量计划（无 check 命令）。
            store.save(
                Plan(
                    id = "plan_legacy_verify", projectId = "test-proj", sessionId = "session",
                    title = "legacy", status = PlanStatus.APPROVED,
                    createdAt = "2026-12-10T00:00:00Z", agentMode = AgentMode.AUTONOMOUS,
                    subtasks = listOf(
                        Subtask(index = 0, name = "legacy", planDetail = "legacy subtask", cases = listOf(manual))
                    ),
                )
            )
            val tool = VerifyTools("session", store, MutableSharedFlow()).VerifySubtaskTool()
            val result = tool.execute(
                VerifyTools.VerifySubtaskArgs("plan_legacy_verify", 0, "PASS", "legacy manual work done")
            )
            assertTrue(result.contains("legacy manual subtask"), result)
            assertTrue(result.contains("人工验收归看板"), result)
            val saved = assertNotNull(store.loadPlanForDocument("session", "plan_legacy_verify"))
            assertEquals(PlanStatus.COMPLETED, saved.status)
            assertEquals(SubtaskStatus.COMPLETED, saved.subtasks.single().status)
            assertEquals(VerifyStatus.PASS, saved.subtasks.single().verificationResult?.status)
            assertTrue(saved.subtasks.single().verificationResult!!.evidence.contains("人工验收归看板"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `stored legacy plan json with manual case and manual run decodes`() {
        val root = createTempDirectory().toFile()
        try {
            val store = testPlanStore(root)
            val planId = "plan_legacy_json"
            val payload = """
                {
                  "id": "$planId", "projectId": "test-proj", "sessionId": "session",
                  "title": "legacy", "status": "COMPLETED", "createdAt": "2026-12-10T00:00:00Z",
                  "agentMode": "AUTONOMOUS", "version": 1,
                  "subtasks": [
                    {
                      "index": 0, "name": "legacy", "planDetail": "legacy subtask",
                      "status": "COMPLETED",
                      "cases": [
                        {
                          "id": "M1", "kind": "MANUAL", "input": "in",
                          "observationSource": "operator inspection", "detects": "visual regression",
                          "expected": {"type": "Criteria", "description": "layout stable"}, "manual": true
                        }
                      ],
                      "acceptanceRuns": [
                        {
                          "id": "run-1", "timestamp": "2026-12-10T01:00:00Z", "exitCode": null,
                          "detail": "Operator attestation", "output": "reviewed",
                          "confirmedBy": "Reviewer",
                          "observations": [
                            {"caseId": "M1", "expected": "layout stable", "actual": "stable", "verdict": "PASS"}
                          ]
                        }
                      ]
                    }
                  ]
                }
            """.trimIndent()
            File(testProjectPlansRoot(root), "plans/$planId").apply { mkdirs() }
                .resolve("plan.json").writeText(payload, Charsets.UTF_8)
            val decoded = assertNotNull(store.load(planId))
            val task = decoded.subtasks.single()
            assertEquals(CaseKind.MANUAL, task.cases.single().kind)
            assertEquals("Reviewer", task.acceptanceRuns.single().confirmedBy)
        } finally {
            root.deleteRecursively()
        }
    }
}
