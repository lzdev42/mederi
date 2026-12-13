package xyz.mederi.plan

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.domain.model.MederiEvent
import xyz.mederi.tools.ShellTools
import xyz.mederi.tools.VerifyTools
import xyz.mederi.tools.sandbox.CommandSandbox
import xyz.mederi.tools.sandbox.ExecutionPermissionMode
import xyz.mederi.tools.sandbox.ExecutionPermissions
import xyz.mederi.tools.sandbox.SandboxManager
import xyz.mederi.tools.sandbox.SandboxSettings
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AcceptanceEvidenceTest {
    private val case = ContractCase(
        id = "V-01", kind = CaseKind.DERIVED, input = "id=m-001",
        observationSource = "Database row count", expected = Expected.Exact("1"),
        detects = "Duplicate insertion"
    )

    @Test
    fun `exact range and criteria expectations are compared as declared`() {
        assertEquals(AcceptanceVerdict.INSUFFICIENT_EVIDENCE,
            AcceptanceRun.evaluate(listOf(case), "PASS", 0).observations.single().verdict)
        val wrong = AcceptanceRun.evaluate(listOf(case), """{"V-01":2}""", 0)
        assertEquals("2", wrong.observations.single().actual)
        assertFalse(wrong.passed)
        assertTrue(AcceptanceRun.evaluate(listOf(case), """{"V-01":1}""", 0).passed)

        val ranged = case.copy(expected = Expected.Range(min = 1.0, max = 3.0))
        assertTrue(AcceptanceRun.evaluate(listOf(ranged), """{"V-01":1}""", 0).passed)
        assertTrue(AcceptanceRun.evaluate(listOf(ranged), """{"V-01":3}""", 0).passed)
        assertFalse(AcceptanceRun.evaluate(listOf(ranged), """{"V-01":3.1}""", 0).passed)
        assertFalse(AcceptanceRun.evaluate(listOf(ranged), """{"V-01":"abc"}""", 0).passed)
        assertTrue(case.copy(expected = Expected.Range(max = 3.0)).let {
            AcceptanceRun.evaluate(listOf(it), """{"V-01":-100}""", 0).passed
        })
        assertEquals(AcceptanceVerdict.BLOCKED,
            AcceptanceRun.evaluate(listOf(case), "", null, "collector missing").observations.single().verdict)
        assertEquals(AcceptanceVerdict.INSUFFICIENT_EVIDENCE,
            AcceptanceRun.evaluate(
                listOf(case.copy(kind = CaseKind.MANUAL, expected = Expected.Criteria("stable"), manual = true)),
                """{"V-01":"stable"}""", 0
            ).observations.single().verdict)
    }

    @Test
    fun `report reads project plan records and shows failed attempts and observed values`() {
        val root = createTempDirectory().toFile()
        try {
            val store = testPlanStore(root)
            val wrong = AcceptanceRun.evaluate(listOf(case), """{"V-01":2}""", 0)
            val right = AcceptanceRun.evaluate(listOf(case), """{"V-01":1}""", 0)
            val task = task(0).copy(cases = listOf(case), acceptanceRuns = listOf(wrong, right))
            store.save(plan(task))
            val report = assertNotNull(store.acceptanceReport("session", "plan_test"))
            val verdict = report.substringAfter("### V-01").substringBefore("### 运行历史（acceptanceRuns）")
            assertTrue(verdict.contains("**预期值**　Exact（严格相等）·1"), verdict)
            assertTrue(verdict.contains("**实测值**　\"1\""), verdict)
            assertTrue(verdict.contains("**判定**　**PASS**"), verdict)
            assertTrue(verdict.contains("**参照来源**　DERIVED（需求推导）"), verdict)
            assertTrue(verdict.contains("第 2 次运行 [^run-${right.id}]"), verdict)
            assertTrue(report.contains("实测值满足批准的 I/O 契约预期。"))
            assertTrue(report.contains("实测 \"2\""))
            assertTrue(report.contains(right.id))
            assertTrue(report.contains(wrong.id))
            assertNull(store.acceptanceReport("another-session", "plan_test"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `actual collector mismatch is retained and retry with corrected data passes`() = runBlocking {
        val root = createTempDirectory().toFile()
        try {
            val store = testPlanStore(root)
            val data = File(root, "result.json").apply { writeText("""{"V-0":2}""") }
            val directories = listOf(root.path)
            val sandbox = CommandSandbox(directories, emptyList())
            val command = if (sandbox.shell == "cmd") "type result.json" else "cat result.json"
            val task = task(0).copy(check = CheckSpec(command), targetFiles = listOf("result.json"))
            store.save(plan(task))
            val events = MutableSharedFlow<MederiEvent>(extraBufferCapacity = 8)
            val permissions = SandboxManager().apply {
                updateSettings("project", SandboxSettings(mode = ExecutionPermissionMode.FULL_ACCESS))
            }
            val shell = ShellTools(directories, executionPermissions = ExecutionPermissions(
                permissions, directories, "session", projectId = "project"))
            val tool = VerifyTools("session", store, events, shell).VerifySubtaskTool()
            val args = VerifyTools.VerifySubtaskArgs("plan_test", 0, "PASS", "")
            assertTrue(tool.execute(args).contains("observed=2"))
            assertEquals(SubtaskStatus.FAILED, store.load("plan_test")?.subtasks?.single()?.status)
            data.writeText("""{"V-0":1}""")
            assertTrue(tool.execute(args).contains("observed=1"))
            val archived = store.listBySession("session").single()
            assertEquals(PlanStatus.COMPLETED, archived.status)
            assertEquals(listOf(AcceptanceVerdict.FAIL, AcceptanceVerdict.PASS),
                archived.subtasks.single().acceptanceRuns.map { it.observations.single().verdict })
            assertTrue(File(testProjectPlansRoot(root), "plans-done/plan_test/acceptance-report.md").isFile)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `legacy manual acceptance data decodes but no longer renders a signoff channel`() {
        val root = createTempDirectory().toFile()
        try {
            val store = testPlanStore(root)
            val manualCase = case.copy(
                kind = CaseKind.MANUAL, expected = Expected.Criteria("row count is 1"), manual = true
            )
            val manual = task(0).copy(cases = listOf(manualCase), check = null)
            val legacyRun = AcceptanceRun(
                id = "legacy-run-1", timestamp = "2026-12-10T00:00:00Z", exitCode = null,
                detail = "Operator attestation", output = "query 1", confirmedBy = "Reviewer",
                observations = listOf(
                    AcceptanceObservation(manualCase.id, "row count is 1", "1", AcceptanceVerdict.PASS)
                )
            )
            store.save(plan(manual.copy(acceptanceRuns = listOf(legacyRun))))
            val decoded = assertNotNull(store.load("plan_test"))
            assertEquals("Reviewer", decoded.subtasks.single().acceptanceRuns.single().confirmedBy)
            val report = assertNotNull(store.acceptanceReport("session", "plan_test"))
            assertTrue(report.contains("query 1"))
            assertTrue(report.contains("签认已退役"))
            assertFalse(report.contains("人工签认"))
            assertFalse(report.contains("待人工签认"))
        } finally {
            root.deleteRecursively()
        }
    }

    private fun task(index: Int) = Subtask(
        index, "Task $index", planDetail = "Inspect persisted data",
        cases = listOf(case.copy(id = "V-$index")),
        check = CheckSpec(command = "echo PASS")
    )

    private fun plan(vararg tasks: Subtask) = Plan(
        id = "plan_test", projectId = "test-proj", title = "Acceptance", summary = "", sessionId = "session",
        status = PlanStatus.APPROVED, createdAt = "2026-11-06T00:00:00Z",
        agentMode = AgentMode.AUTONOMOUS, subtasks = tasks.toList()
    )
}
