package xyz.mederi.tools

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.domain.model.MederiEvent
import xyz.mederi.plan.AcceptanceVerdict
import xyz.mederi.plan.CaseKind
import xyz.mederi.plan.CheckSpec
import xyz.mederi.plan.ContractCase
import xyz.mederi.plan.Expected
import xyz.mederi.plan.Plan
import xyz.mederi.plan.PlanStatus
import xyz.mederi.plan.PlanStore
import xyz.mederi.plan.Subtask
import xyz.mederi.plan.SubtaskStatus
import xyz.mederi.plan.VerifyStatus
import xyz.mederi.plan.VerificationSpec
import xyz.mederi.plan.testPlanStore
import xyz.mederi.tools.sandbox.ExecutionPermissionMode
import xyz.mederi.tools.sandbox.ExecutionPermissions
import xyz.mederi.tools.sandbox.SandboxManager
import xyz.mederi.tools.sandbox.SandboxSettings
import java.util.UUID
import org.junit.Assume.assumeTrue
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * verify_subtask 判定引擎直测（I/O 契约单路径）：
 * 命令无条件执行 → stdout JSON 逐 case 比对 → Exact/Range 决定机器判据；
 * PASS 硬门、exit 三态、存量全 MANUAL 收口、legacy 守卫、machineMismatch 与区间端点全覆盖。
 */
class VerifyContractEngineTest {

    private val exactCase = ContractCase(
        id = "C1", kind = CaseKind.DERIVED, input = "submit m-001",
        observationSource = "checker JSON key C1", expected = Expected.Exact("1"),
        detects = "duplicate insertion"
    )
    private val rangeCase = ContractCase(
        id = "C2", kind = CaseKind.BASELINE, input = "repeat measured flow",
        observationSource = "checker JSON key C2", expected = Expected.Range(1.0, 3.0),
        baselineId = "b1", detects = "latency regression"
    )

    @Test
    fun `declared PASS is stored when every machine case matches`() = runBlocking {
        withHarness { store, tool, planId ->
            val plan = plan(
                planId, listOf(exactCase, rangeCase),
                CheckSpec("""printf '{"C1":"1","C2":"2"}'""")
            )
            store.save(plan)
            val text = tool.execute(VerifyTools.VerifySubtaskArgs(planId, 0, "PASS", "checked both cases"))
            assertTrue(text.contains("C1: PASS"), text)
            assertTrue(text.contains("C2: PASS"), text)
            assertTrue(text.contains("expected=Exact"), text)
            assertTrue(text.contains("expected=Range"), text)
            assertTrue(text.contains("observed=1"), text)
            val saved = assertNotNull(store.loadPlanForDocument("session", planId))
            assertEquals(VerifyStatus.PASS, saved.subtasks.single().verificationResult?.status)
            assertEquals(
                listOf(AcceptanceVerdict.PASS, AcceptanceVerdict.PASS),
                saved.subtasks.single().acceptanceRuns.single().observations.map { it.verdict }
            )
        }
    }

    @Test
    fun `observed mismatch refuses declared PASS and shows per-case comparison`() = runBlocking {
        withHarness { store, tool, planId ->
            val plan = plan(
                planId, listOf(exactCase, rangeCase),
                CheckSpec("""printf '{"C1":"2","C2":"9"}'""")
            )
            store.save(plan)
            val text = tool.execute(VerifyTools.VerifySubtaskArgs(planId, 0, "PASS", "looks fine"))
            assertTrue(text.contains("C1: FAIL"), text)
            assertTrue(text.contains("C2: FAIL"), text)
            assertTrue(text.contains("expected=Exact（严格相等）:1"), text)
            assertTrue(text.contains("observed=2"), text)
            assertTrue(text.contains("do NOT declare PASS"), text)
            val saved = assertNotNull(store.loadPlanForDocument("session", planId))
            // 不存声明的 PASS；机器判 FAIL 留痕，要求主代理带 rootCause 重判。
            assertEquals(VerifyStatus.FAIL, saved.subtasks.single().verificationResult?.status)
            assertEquals(SubtaskStatus.FAILED, saved.subtasks.single().status)
        }
    }

    @Test
    fun `nonzero exit rejects declared PASS`() = runBlocking {
        // Windows 上 Git Bash / cmd 对 printf 与 ; exit 7 的换行（CRLF）及命令链行为不一致，
        // 导致 stdout JSON 与退出码契约无法稳定复现；非零退出拒绝 PASS 由 Unix 平台验证。
        assumeTrue(
            "nonzero exit collector uses a POSIX shell",
            !System.getProperty("os.name").startsWith("Windows", ignoreCase = true),
        )
        withHarness { store, tool, planId ->
            val plan = plan(
                planId, listOf(exactCase, rangeCase),
                CheckSpec("""printf '{"C1":"1","C2":"2"}'; exit 7""")
            )
            store.save(plan)
            val text = tool.execute(VerifyTools.VerifySubtaskArgs(planId, 0, "PASS", "ignored exit code"))
            assertTrue(text.contains("Exit code: 7"), text)
            val saved = assertNotNull(store.loadPlanForDocument("session", planId))
            assertFalse(saved.subtasks.single().verificationResult?.status == VerifyStatus.PASS)
            assertEquals(VerifyStatus.FAIL, saved.subtasks.single().verificationResult?.status)
        }
    }

    @Test
    fun `legacy manual-only subtask closes as completed with kanban note`() = runBlocking {
        withHarness { store, tool, planId ->
            val manual = exactCase.copy(kind = CaseKind.MANUAL, expected = Expected.Criteria("row count is 1"), manual = true)
            store.save(plan(planId, listOf(manual), check = null))
            val text = tool.execute(VerifyTools.VerifySubtaskArgs(planId, 0, "PASS", "trust me"))
            assertTrue(text.contains("legacy manual subtask"), text)
            assertTrue(text.contains("人工验收归看板"), text)
            val saved = assertNotNull(store.loadPlanForDocument("session", planId))
            assertEquals(PlanStatus.COMPLETED, saved.status)
            assertEquals(SubtaskStatus.COMPLETED, saved.subtasks.single().status)
            val result = assertNotNull(saved.subtasks.single().verificationResult)
            assertTrue(result.evidence.contains("人工验收归看板"), result.evidence)
        }
    }

    @Test
    fun `legacy stdout-literal plan is refused without recording anything`() = runBlocking {
        withHarness { store, tool, planId ->
            store.save(
                Plan(
                    id = planId, projectId = "test-proj", title = "legacy", sessionId = "session", status = PlanStatus.APPROVED,
                    createdAt = "2026-12-09T00:00:00Z", agentMode = AgentMode.AUTONOMOUS,
                    subtasks = listOf(Subtask(
                        index = 0, name = "legacy task", planDetail = "old contract",
                        verification = VerificationSpec(command = "true")
                    ))
                )
            )
            val text = tool.execute(VerifyTools.VerifySubtaskArgs(planId, 0, "PASS", "old plan"))
            assertTrue(text.contains("legacy plan format (stdout-literal contract) is no longer verifiable"), text)
            assertTrue(text.contains("write_plan"), text)
            val saved = assertNotNull(store.loadPlanForDocument("session", planId))
            assertNull(saved.subtasks.single().verificationResult)
            assertTrue(saved.subtasks.single().acceptanceRuns.isEmpty())
        }
    }

    @Test
    fun `machine PASS with declared non-PASS records machineMismatch`() = runBlocking {
        withHarness { store, tool, planId ->
            store.save(
                plan(planId, listOf(exactCase), CheckSpec("""printf '{"C1":"1"}'"""))
            )
            val text = tool.execute(
                VerifyTools.VerifySubtaskArgs(
                    planId, 0, "FAIL", "I still think it failed",
                    rootCause = "IMPLEMENTATION", remediation = "inspect the collector"
                )
            )
            assertTrue(text.contains("MACHINE/MODEL CONTRADICTION"), text)
            assertTrue(text.contains("machineMismatch=true"), text)
            val saved = assertNotNull(store.loadPlanForDocument("session", planId))
            val result = assertNotNull(saved.subtasks.single().verificationResult)
            assertEquals(VerifyStatus.FAIL, result.status)
            assertTrue(result.machineMismatch)
        }
    }

    @Test
    fun `range endpoints are inclusive`() = runBlocking {
        withHarness { store, tool, planId ->
            val low = exactCase.copy(id = "LOW", expected = Expected.Range(min = 1.0))
            val high = exactCase.copy(id = "HIGH", expected = Expected.Range(max = 3.0))
            store.save(plan(planId, listOf(low, high), CheckSpec("""printf '{"LOW":"1","HIGH":"3"}'""")))
            val text = tool.execute(VerifyTools.VerifySubtaskArgs(planId, 0, "PASS", "both endpoints"))
            assertEquals(
                listOf(AcceptanceVerdict.PASS, AcceptanceVerdict.PASS),
                assertNotNull(store.loadPlanForDocument("session", planId))
                    .subtasks.single().acceptanceRuns.single().observations.map { it.verdict }
            )
            assertTrue(text.contains("LOW: PASS") && text.contains("HIGH: PASS"), text)
        }
    }

    private fun plan(planId: String, cases: List<ContractCase>, check: CheckSpec?): Plan = Plan(
        id = planId, projectId = "test-proj", title = "contract verification", sessionId = "session",
        status = PlanStatus.APPROVED, createdAt = "2026-12-09T00:00:00Z", agentMode = AgentMode.AUTONOMOUS,
        baselines = mapOf("b1" to xyz.mederi.plan.BaselineRecord("b1", "measured flow", "2", "2026-12-08T00:00:00Z")),
        subtasks = listOf(Subtask(0, "verify cases", planDetail = "check the I/O contract", cases = cases, check = check))
    )

    /** 真 shell + 已授权完全访问：不引入假接口，命令输出即检验器的真实 stdin。 */
    private fun withHarness(block: suspend (PlanStore, VerifyTools.VerifySubtaskTool, String) -> Unit) = runBlocking {
        val root = createTempDirectory().toFile()
        try {
            val directories = listOf(root.path)
            val store = testPlanStore(root)
            val permissions = SandboxManager().apply {
                updateSettings("project", SandboxSettings(mode = ExecutionPermissionMode.FULL_ACCESS))
            }
            val shell = ShellTools(directories, executionPermissions = ExecutionPermissions(
                permissions, directories, "session", projectId = "project"
            ))
            val tool = VerifyTools("session", store, MutableSharedFlow<MederiEvent>(), shell).VerifySubtaskTool()
            block(store, tool, "plan_${UUID.randomUUID().toString().take(8)}")
        } finally {
            root.deleteRecursively()
        }
    }
}
