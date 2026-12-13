package xyz.mederi.tools

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.domain.model.EventType
import xyz.mederi.domain.model.MederiEvent
import xyz.mederi.plan.CaseKind
import xyz.mederi.plan.CheckSpec
import xyz.mederi.plan.Notebook
import xyz.mederi.plan.PlanApprovalRequester
import xyz.mederi.plan.PlanStatus
import xyz.mederi.plan.PlanStore
import xyz.mederi.plan.testPlanStore
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * validatePlan 命令格式与 I/O 契约字段直测（validatePlan 是 private，经 WritePlanTool.execute 绕道）：
 * - 含 CJK 的 checkCommand（散文描述）→ 拒绝，报错含子任务索引与字段提示
 * - 纯 ASCII 命令 → 通过
 * - SubtaskArg 的 checkCommand/checkCwd/checkTimeoutSeconds → 构造出的 CheckSpec 字段正确
 *
 * 全部用 AUTONOMOUS：execute 校验通过即落盘返回，无需等待人工批准。
 */
class PlanValidationTest {

    private val tmpDir = File.createTempFile("mederi-plan-validation-test", "").apply {
        delete()
        mkdirs()
    }

    private val planStore = testPlanStore(tmpDir)
    private val eventBus = MutableSharedFlow<MederiEvent>(replay = 64)
    private val planApprovalRequester = PlanApprovalRequester("sess_validation", eventBus)

    private fun planTools(mode: AgentMode = AgentMode.AUTONOMOUS) = PlanTools(
        sessionId = "sess_validation",
        agentMode = mode,
        planStore = planStore,
        planApprovalRequester = planApprovalRequester,
        notebook = Notebook(listOf(tmpDir.absolutePath)),
        eventBus = eventBus
    )

    @AfterTest
    fun cleanup() {
        tmpDir.deleteRecursively()
    }

    @Test
    fun `CJK prose checkCommand is rejected`() = runBlocking {
        val result = planTools().WritePlanTool().execute(
            PlanTools.WritePlanArgs(
                title = "test plan",
                summary = "test summary",
                background = "b", problemAnalysis = "p", approach = "a", expectedOutcome = "e", testMethod = "t",
                subtasks = listOf(
                    PlanTools.SubtaskArg(
                        name = "run tests",
                        cases = listOf(contractCase()),
                        checkCommand = "跑 pytest 全部通过"
                    )
                )
            )
        )
        assertTrue(result.startsWith("Error"), "Expected rejection, got: $result")
        assertTrue(result.contains("Subtask 0"), "Error should name subtask index: $result")
        assertTrue(result.contains("checkCommand"), "Error should name checkCommand field: $result")
        assertTrue(result.contains("ASCII"), "Error should explain the ASCII requirement: $result")
    }

    @Test
    fun `missing cases are rejected`() = runBlocking {
        val result = planTools().WritePlanTool().execute(
            validPlanArgs().copy(subtasks = listOf(validPlanArgs().subtasks.single().copy(cases = emptyList())))
        )
        assertTrue(result.contains("cases is empty"), result)
    }

    @Test
    fun `pure ASCII command passes validation`() = runBlocking {
        val result = planTools().WritePlanTool().execute(validPlanArgs())
        assertTrue(result.startsWith("Plan created"), "Expected success, got: $result")
    }

    @Test
    fun `revision requires a non-empty revisionSummary`() = runBlocking {
        val tool = planTools().WritePlanTool()
        tool.execute(validPlanArgs())
        val original = assertNotNull(planStore.loadBySession("sess_validation"))

        val response = tool.execute(validPlanArgs().copy(planId = original.id, title = "Replacement"))
        assertTrue(response.startsWith("Error"), response)
        assertTrue(response.contains("revisionSummary"), response)
        assertEquals(original.version, assertNotNull(planStore.load(original.id)).version)
        assertTrue(eventBus.replayCache.none { it.type == EventType.PLAN_APPROVAL_REQUESTED })
    }

    @Test
    fun `approved plan revision keeps its id and approval is required again`() = runBlocking {
        planTools().WritePlanTool().execute(validPlanArgs())
        val original = assertNotNull(planStore.loadBySession("sess_validation"))
        val args = validPlanArgs().copy(
            planId = original.id, title = "Replacement", revisionSummary = "Verify with a collector"
        )

        val waiting = async(start = CoroutineStart.UNDISPATCHED) {
            planTools(AgentMode.APPROVAL).WritePlanTool().execute(args)
        }
        try {
            val draft = planStore.listBySession("sess_validation").single { it.status == PlanStatus.PENDING_APPROVAL }
            assertEquals(original.id, draft.id, "同 ID 原地修订，不生成新计划")
            assertEquals(2, draft.version)
            assertTrue(eventBus.replayCache.none { it.payload["action"] == "voided" })

            assertTrue(planApprovalRequester.resolve(draft.id, approved = true))
            assertTrue(withTimeout(2_000) { waiting.await() }.contains("approved"))
            val approved = assertNotNull(planStore.loadBySession("sess_validation"))
            assertEquals(original.id, approved.id)
            assertEquals(2, approved.version)
            assertEquals(PlanStatus.APPROVED, approved.status)
            assertEquals(1, planStore.listBySession("sess_validation").size)
        } finally {
            waiting.cancel()
        }
    }

    /**
     * 事故回归（会话 sess_c30c9591「远程控制设置与端口对接」永久卡死）：
     * AUTONOMOUS 下显式 planId 修订已被 submitDraft 直批为 APPROVED；旧实现 UPDATE 分支仍无条件
     * 调 requestApproval，发出一个永远无法 resolve 的批准请求（approveDraft 只接受 PENDING_APPROVAL）
     * → 工具永久挂起、turn 不结束、UI 永远「等待执行」。
     * 修复后必须立刻返回自动批准提示，且不发出任何 PLAN_APPROVAL_REQUESTED。
     */
    @Test
    fun `autonomous revision never waits for approval`() = runBlocking {
        val tool = planTools().WritePlanTool()
        assertTrue(tool.execute(validPlanArgs()).startsWith("Plan created"))
        val original = assertNotNull(planStore.loadBySession("sess_validation"))

        val response = withTimeout(2_000) {
            tool.execute(
                validPlanArgs().copy(
                    planId = original.id,
                    title = "Replacement",
                    revisionSummary = "Revise under autonomous mode"
                )
            )
        }
        assertTrue(response.contains("Plan updated and auto-approved"), response)
        val revised = assertNotNull(planStore.load(original.id))
        assertEquals(2, revised.version)
        assertEquals(PlanStatus.APPROVED, revised.status)
        assertTrue(eventBus.replayCache.none { it.type == EventType.PLAN_APPROVAL_REQUESTED })
    }

    private fun contractCase(id: String = "V-01") = PlanTools.ContractCaseArg(
        id = id,
        kind = CaseKind.DERIVED.name,
        input = "line foo",
        observationSource = "collector stdout JSON",
        detects = "Missing line",
        expectedExact = "foo"
    )

    private fun validPlanArgs() = PlanTools.WritePlanArgs(
        title = "test plan",
        summary = "test summary",
        background = "b", problemAnalysis = "p", approach = "a", expectedOutcome = "e", testMethod = "t",
        businessLogic = "Entry: CLI command; before: no grep check exists; after: runs the grep assertion and reports the result.",
        inScope = listOf("Add grep check"),
        keyDecisions = listOf(
            PlanTools.DecisionArg(
                question = "How to run the check?",
                choice = "Single shell command",
                rationale = "Keeps verification directly executable."
            )
        ),
        changes = listOf(
            PlanTools.PlannedChangeArg(
                module = "cli",
                action = "NEW",
                filePath = "check.sh",
                description = "grep check script",
                rationale = "No existing file fits this purpose."
            )
        ),
        successCriteria = listOf("grep -q foo file.txt exits 0"),
        languageStack = "Shell",
        baselines = listOf(
            PlanTools.BaselineRecordArg("b1", "run grep", "foo", "2026-01-01T00:00:00Z", "local shell")
        ),
        subtasks = listOf(
            PlanTools.SubtaskArg(
                name = "grep check",
                planDetail = "run grep check",
                targetFiles = listOf("check.sh"),
                checkCommand = "grep -q foo file.txt",
                cases = listOf(contractCase())
            )
        )
    )

    @Test
    fun `cwd timeout and baselines flow into CheckSpec and Plan`() = runBlocking {
        val result = planTools().WritePlanTool().execute(
            validPlanArgs().copy(
                subtasks = listOf(
                    validPlanArgs().subtasks.single().copy(
                        name = "compile",
                        checkCwd = "sub/dir",
                        checkTimeoutSeconds = 120
                    )
                )
            )
        )
        assertTrue(result.startsWith("Plan created"), "Expected success, got: $result")

        val planId = Regex("plan_[0-9a-f]{8}").find(result)?.value
        assertNotNull(planId, "Expected plan id in result: $result")
        val plan = assertNotNull(planStore.load(planId))
        assertEquals(1, plan.subtasks.size)
        assertEquals(CheckSpec("grep -q foo file.txt", "sub/dir", 120), plan.subtasks[0].check)
        assertEquals("b1", plan.baselines["b1"]?.id)
        assertEquals("foo", plan.baselines["b1"]?.measured)
        assertFalse(plan.subtasks[0].cases.isEmpty())
    }
}
