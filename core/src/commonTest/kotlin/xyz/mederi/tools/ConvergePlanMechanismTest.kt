package xyz.mederi.tools

import xyz.mederi.plan.testPlanStore
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.domain.model.MederiEvent
import xyz.mederi.plan.Notebook
import xyz.mederi.plan.Plan
import xyz.mederi.plan.PlanApprovalRequester
import xyz.mederi.plan.PlanStore
import xyz.mederi.plan.PlanStatus
import xyz.mederi.plan.CaseKind
import xyz.mederi.plan.CheckSpec
import xyz.mederi.plan.ContractCase
import xyz.mederi.plan.Expected
import xyz.mederi.plan.Subtask
import xyz.mederi.plan.SubtaskStatus
import xyz.mederi.plan.VerificationSpec
import xyz.mederi.tools.PlanTools
import xyz.mederi.tools.sandbox.CommandSandbox
import xyz.mederi.tools.sandbox.ExecutionPermissionMode
import xyz.mederi.tools.sandbox.ExecutionPermissions
import xyz.mederi.tools.sandbox.SandboxManager
import xyz.mederi.tools.sandbox.SandboxSettings
import java.io.File
import java.util.UUID
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * converge_plan 机制直测——不依赖模型行为（端到端测试 flaky：agnes 有时不调
 * converge_plan 而直接自己修）。本测试直接构造已批准计划 + 已 FAIL 的子任务，
 * 调 converge_plan，断言补救子任务被追加到 plan JSON。
 *
 * 同时测 verify_subtask PASS 归档机制（不经过模型，直接调工具）。
 */
class ConvergePlanMechanismTest {

    private val tmpDir = File.createTempFile("mederi-conv-test", "").apply {
        delete(); mkdirs()
    }

    private val planStore = testPlanStore(tmpDir)

    private val eventBus = MutableSharedFlow<MederiEvent>(replay = 64)

    private val planApprovalRequester = PlanApprovalRequester("sess_test", eventBus)

    private val planTools = PlanTools(
        sessionId = "sess_test",
        agentMode = AgentMode.AUTONOMOUS,
        planStore = planStore,
        planApprovalRequester = planApprovalRequester,
        notebook = Notebook(listOf(tmpDir.absolutePath)),
        eventBus = eventBus
    )

    private fun makePlan(
        subtaskStatus: SubtaskStatus = SubtaskStatus.FAILED,
        verificationCommand: String = "test -f file.txt"
    ): Plan {
        val plan = Plan(
            id = "plan_${UUID.randomUUID().toString().take(8)}",
            projectId = "test-proj",
            title = "test plan",
            summary = "test",
            sessionId = "sess_test",
            background = "b", problemAnalysis = "p", approach = "a", expectedOutcome = "e", testMethod = "t",
            status = PlanStatus.IN_PROGRESS,
            createdAt = "2026-09-08T00:00:00Z",
            agentMode = AgentMode.AUTONOMOUS,
            subtasks = listOf(
                Subtask(
                    index = 0,
                    name = "subtask 0",
                    status = subtaskStatus,
                    planDetail = "do something",
                    spec = "spec content",
                    targetFiles = listOf("file.txt"),
                    verification = VerificationSpec(command = verificationCommand),
                    // executor 完成时记录了改动文件（仅作变更留痕，判定只看 I/O 契约）
                    executorTouchedFiles = listOf("file.txt"),
                    dependsOn = emptyList(),
                    parallelizable = false
                )
            )
        )
        planStore.save(plan)
        return plan
    }

    @AfterTest
    fun cleanup() {
        tmpDir.deleteRecursively()
    }

    @Test
    fun `converge_plan appends remediation subtask to plan`() = runBlocking {
        val plan = makePlan()
        val convergeTool = planTools.ConvergePlanTool()

        val result = convergeTool.execute(PlanTools.ConvergePlanArgs(
            planId = plan.id,
            revisionSummary = "Append permission fix",
            remediationSubtasks = listOf(PlanTools.SubtaskArg(
                name = "fix permission",
                planDetail = "chmod u+w then rewrite",
                targetFiles = listOf("file.txt"),
                cases = listOf(PlanTools.ContractCaseArg(
                    id = "C1", kind = CaseKind.DERIVED.name, input = "chmod u+w file.txt",
                    observationSource = "shell exit status", expectedExact = "0",
                    detects = "permission still broken"
                )),
                checkCommand = "test -w file.txt",
                dependsOn = listOf(0)
            ))
        ))

        assertTrue(result.contains("appended", ignoreCase = true), "Expected 'appended': $result")

        val updated = planStore.load(plan.id)
        assertNotNull(updated)
        assertEquals(2, updated.subtasks.size)
        // 原子任务仍 FAILED
        assertEquals(SubtaskStatus.FAILED, updated.subtasks[0].status)
        // 补救子任务在 index 1，PENDING
        val remediation = updated.subtasks[1]
        assertEquals(SubtaskStatus.PENDING, remediation.status)
        assertEquals("fix permission", remediation.name)
        assertEquals(listOf(0), remediation.dependsOn)
    }

    @Test
    fun `converge_plan appends remediation to I-O contract plan`() = runBlocking {
        // 新格式计划（cases 非空）同样允许 converge——补救回路对契约计划开放（2026-12-09）
        val plan = Plan(
            id = "plan_${UUID.randomUUID().toString().take(8)}",
            projectId = "test-proj",
            title = "contract plan",
            summary = "s",
            sessionId = "sess_test",
            status = PlanStatus.IN_PROGRESS,
            createdAt = "2026-12-09T00:00:00Z",
            agentMode = AgentMode.AUTONOMOUS,
            subtasks = listOf(
                Subtask(
                    index = 0,
                    name = "subtask 0",
                    status = SubtaskStatus.FAILED,
                    planDetail = "do something",
                    targetFiles = listOf("file.txt"),
                    cases = listOf(
                        ContractCase(
                            id = "orig", kind = CaseKind.DERIVED, input = "read file.txt",
                            observationSource = "file content", expected = Expected.Exact("v2"),
                            detects = "content wrong"
                        )
                    ),
                    check = CheckSpec(command = "cat file.txt"),
                    dependsOn = emptyList()
                )
            )
        )
        planStore.save(plan)

        val result = planTools.ConvergePlanTool().execute(PlanTools.ConvergePlanArgs(
            planId = plan.id,
            revisionSummary = "Append content fix",
            remediationSubtasks = listOf(PlanTools.SubtaskArg(
                name = "fix content",
                planDetail = "rewrite file",
                targetFiles = listOf("file.txt"),
                cases = listOf(PlanTools.ContractCaseArg(
                    id = "R1", kind = CaseKind.DERIVED.name, input = "read file.txt",
                    observationSource = "file content", expectedExact = "v2",
                    detects = "content still wrong"
                )),
                checkCommand = "cat file.txt",
                dependsOn = listOf(0)
            ))
        ))

        assertTrue(result.contains("appended", ignoreCase = true), "Expected 'appended': $result")

        val updated = planStore.load(plan.id)
        assertNotNull(updated)
        assertEquals(2, updated.subtasks.size)
        val remediation = updated.subtasks[1]
        assertEquals(SubtaskStatus.PENDING, remediation.status)
        assertEquals(1, remediation.cases.size)
        assertEquals("v2", (remediation.cases[0].expected as Expected.Exact).value)
        assertEquals("cat file.txt", remediation.check?.command)
    }

    @Test
    fun `converge_plan rejects empty remediation`() = runBlocking {
        val plan = makePlan()
        val result = planTools.ConvergePlanTool().execute(PlanTools.ConvergePlanArgs(
            planId = plan.id,
            revisionSummary = "Append a remediation",
            remediationSubtasks = emptyList()
        ))
        assertTrue(result.startsWith("Error"), "Expected error: $result")
    }

    @Test
    fun `converge_plan rejects nonexistent plan`() = runBlocking {
        val result = planTools.ConvergePlanTool().execute(PlanTools.ConvergePlanArgs(
            planId = "plan_nonexistent",
            revisionSummary = "Append a remediation",
            remediationSubtasks = listOf(PlanTools.SubtaskArg(
                name = "x"
            ))
        ))
        assertTrue(result.startsWith("Error"), "Expected error: $result")
    }

    @Test
    fun `verify_subtask PASS archives plan when all complete`() = runBlocking {
        val directories = listOf(tmpDir.absolutePath)
        val sandbox = CommandSandbox(directories, emptyList())
        // 新的 I/O 契约计划：check stdout 用一个 JSON 标量证明文件已创建。
        val command = if (sandbox.shell == "cmd") """echo {"C1":"1"}""" else """printf '{"C1":"1"}'"""
        val legacyPlan = makePlan(SubtaskStatus.PENDING)
        val plan = legacyPlan.copy(subtasks = legacyPlan.subtasks.map { st ->
            st.copy(
                verification = null,
                cases = listOf(ContractCase(
                    id = "C1", kind = CaseKind.DERIVED, input = "create file.txt",
                    observationSource = "checker JSON key C1", expected = Expected.Exact("1"),
                    detects = "file was not created"
                )),
                check = CheckSpec(command = command)
            )
        })
        planStore.save(plan)
        File(tmpDir, "file.txt").writeText("created by test")
        // 验证计划归档，保留真实命令执行而无需宿主提供受限沙盒。
        val manager = SandboxManager().apply {
            updateSettings("project", SandboxSettings(mode = ExecutionPermissionMode.FULL_ACCESS))
        }
        val verifyTools = VerifyTools(
            sessionId = "sess_test",
            planStore = planStore,
            eventBus = eventBus,
            shellTools = ShellTools(directories, executionPermissions = ExecutionPermissions(
                manager, directories, "sess_test", projectId = "project"))
        )
        val result = verifyTools.VerifySubtaskTool().execute(
            xyz.mederi.tools.VerifyTools.VerifySubtaskArgs(
                planId = plan.id,
                subtaskIndex = 0,
                status = "PASS",
                evidence = "test passed"
            )
        )

        assertTrue(result.contains("archived"), "Expected 'archived': $result")
        // 归档后 plan 从 plans/ 移到 plans-done/——planStore.load 只查 plans/，归档后返回 null
        assertTrue(File(tmpDir, "projects/test-proj/plans-done/${plan.id}/plan.json").exists(),
            "Plan not in plans-done/{planId}/")
        // 从 plans-done/ 直接读 JSON 验证状态
        val archivedJson = File(tmpDir, "projects/test-proj/plans-done/${plan.id}/plan.json").readText()
        assertTrue(archivedJson.contains("\"COMPLETED\""), "Plan status not COMPLETED in archived JSON")
        assertTrue(archivedJson.contains("\"COMPLETED\"") && archivedJson.contains("subtask 0"),
            "Subtask not COMPLETED in archived JSON")
    }

    @Test
    fun `generate_spec transitions subtask and plan to IN_PROGRESS`() = runBlocking {
        val plan = makePlan(SubtaskStatus.PENDING).let { p ->
            val approved = p.copy(
                status = PlanStatus.APPROVED,
                subtasks = p.subtasks.map { it.copy(spec = null) }
            )
            planStore.save(approved)
            approved
        }
        val specTool = planTools.GenerateSpecTool()
        val result = specTool.execute(
            PlanTools.GenerateSpecArgs(
                planId = plan.id,
                subtaskIndex = 0,
                spec = "1. do something\n2. verify it"
            )
        )
        assertTrue(result.contains("Spec saved for Subtask 0"), result)
        val reloaded = planStore.load(plan.id)
        assertNotNull(reloaded)
        assertEquals(PlanStatus.IN_PROGRESS, reloaded.status)
        assertEquals(SubtaskStatus.IN_PROGRESS, reloaded.subtasks[0].status)
    }
}
