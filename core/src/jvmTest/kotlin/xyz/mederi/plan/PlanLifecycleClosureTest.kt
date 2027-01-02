package xyz.mederi.plan

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.domain.model.EventType
import xyz.mederi.domain.model.MederiEvent
import xyz.mederi.tools.PlanTools
import xyz.mederi.tools.ShellTools
import xyz.mederi.tools.VerifyTools
import xyz.mederi.tools.sandbox.ExecutionPermissionMode
import xyz.mederi.tools.sandbox.ExecutionPermissions
import xyz.mederi.tools.sandbox.SandboxManager
import xyz.mederi.tools.sandbox.SandboxSettings
import java.io.File
import java.util.UUID
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 计划生命周期闭环契约用例（ST0 起逐子任务追加）。 */
class PlanLifecycleClosureTest {

    private companion object {
        /** 多个子任务的契约 case 共用此观测文件，写入必须读旧合并，禁止整文件覆盖。 */
        private val observationFile = File("build/plan-lifecycle-test.json")
        private val observationJson = Json { prettyPrint = true; ignoreUnknownKeys = true }
        private val stringMapSerializer = MapSerializer(String.serializer(), String.serializer())

        @Synchronized
        private fun recordObservation(caseId: String, observed: String) {
            val previous = if (observationFile.isFile) {
                runCatching {
                    observationJson.decodeFromString(stringMapSerializer, observationFile.readText())
                }.getOrDefault(emptyMap())
            } else emptyMap()
            val merged = LinkedHashMap(previous)
            merged[caseId] = observed
            observationFile.apply { parentFile?.mkdirs() }.writeText(
                observationJson.encodeToString(stringMapSerializer, merged),
                Charsets.UTF_8,
            )
        }
    }

    private val tmpDir = File.createTempFile("mederi-plan-lifecycle-test", "").apply {
        delete(); mkdirs()
    }

    private val planStore = testPlanStore(tmpDir)

    private val json = Json { ignoreUnknownKeys = true }

    private fun makePlan(status: PlanStatus = PlanStatus.IN_PROGRESS): Plan = Plan(
        id = "plan_${UUID.randomUUID().toString().take(8)}",
        projectId = "test-proj",
        title = "t", summary = "s", sessionId = "sess_test", background = "b", problemAnalysis = "p",
        approach = "a", expectedOutcome = "e", testMethod = "t",
        status = status, createdAt = "2026-09-08T00:00:00Z", agentMode = AgentMode.APPROVAL,
        subtasks = emptyList(),
    )

    private fun decodePlan(file: File): Plan = json.decodeFromString(Plan.serializer(), file.readText())

    private fun voidedPlanFile(planId: String): File =
        File(testProjectPlansRoot(tmpDir), "plans-voided/$planId/plan.json")

    private fun activePlanFile(planId: String): File =
        File(testProjectPlansRoot(tmpDir), "plans/$planId/plan.json")

    private fun donePlanFile(planId: String): File =
        File(testProjectPlansRoot(tmpDir), "plans-done/$planId/plan.json")

    private fun doneWalkthroughFile(planId: String): File =
        File(testProjectPlansRoot(tmpDir), "plans-done/$planId/walkthrough.md")

    private fun planTools(agentMode: AgentMode, bus: MutableSharedFlow<MederiEvent>) = PlanTools(
        sessionId = "sess_test",
        agentMode = agentMode,
        planStore = planStore,
        planApprovalRequester = null,
        notebook = Notebook(listOf(tmpDir.absolutePath)),
        eventBus = bus,
    )

    /** 真 shell + FULL_ACCESS：verify_subtask 实际执行检查命令，不经假接口。 */
    private suspend fun makeVerifyTool(): VerifyTools.VerifySubtaskTool {
        val directories = listOf(tmpDir.absolutePath)
        val permissions = SandboxManager().apply {
            updateSettings("project", SandboxSettings(mode = ExecutionPermissionMode.FULL_ACCESS))
        }
        val shell = ShellTools(
            directories,
            executionPermissions = ExecutionPermissions(
                permissions, directories, "sess_test", projectId = "project"
            )
        )
        return VerifyTools("sess_test", planStore, MutableSharedFlow<MederiEvent>(), shell).VerifySubtaskTool()
    }

    private fun passingSubtask(index: Int, remediates: List<Int> = emptyList()): Subtask = Subtask(
        index = index,
        name = "st$index",
        status = SubtaskStatus.PENDING,
        planDetail = "verify via machine-checkable I/O contract",
        cases = listOf(ContractCase(
            id = "C1", kind = CaseKind.DERIVED, input = "remediation",
            observationSource = "checker JSON key C1", expected = Expected.Exact("1"),
            detects = "remediation was not applied"
        )),
        check = CheckSpec(command = """printf '{"C1":"1"}'"""),
        remediates = remediates,
    )

    @AfterTest
    fun cleanup() {
        tmpDir.deleteRecursively()
    }

    @Test
    fun st0_void_active() {
        val plan = makePlan(status = PlanStatus.IN_PROGRESS)
        planStore.save(plan)

        val voided = planStore.voidPlanById(plan.id, "superseded")

        assertNotNull(voided)
        assertEquals(PlanStatus.VOIDED, voided.status)
        // load 只扫 plans/；作废后目录移入 plans-voided/，从 plan.json 取证
        assertTrue(voidedPlanFile(plan.id).isFile)
        val persistedStatus = decodePlan(voidedPlanFile(plan.id)).status
        assertEquals(PlanStatus.VOIDED, persistedStatus)
        assertNull(planStore.load(plan.id))
        assertFalse(activePlanFile(plan.id).exists(), "plans/ 下不应残留 {planId} 目录")
        recordObservation("st0_void_active", persistedStatus.name)
    }

    @Test
    fun st0_void_terminal_rejected() {
        val completed = makePlan(status = PlanStatus.COMPLETED)
        planStore.save(completed)

        val activeRejection = planStore.voidPlanById(completed.id, "superseded")
        assertNull(activeRejection)
        assertTrue(activePlanFile(completed.id).isFile)
        assertEquals(PlanStatus.COMPLETED, decodePlan(activePlanFile(completed.id)).status)
        assertFalse(voidedPlanFile(completed.id).exists(), "终态计划目录不得移动")

        planStore.archive(completed.id)
        val archivedRejection = planStore.voidPlanById(completed.id, "superseded")
        assertNull(archivedRejection)
        assertTrue(donePlanFile(completed.id).isFile, "plans-done/ 文件位置不变")
        assertEquals(PlanStatus.COMPLETED, decodePlan(donePlanFile(completed.id)).status)
        assertFalse(voidedPlanFile(completed.id).exists(), "已归档计划目录不得移动")
        recordObservation(
            "st0_void_terminal_rejected",
            if (activeRejection == null && archivedRejection == null) "REJECTED" else "UNEXPECTED",
        )
    }

    @Test
    fun st0_reason_persisted() {
        val plan = makePlan(status = PlanStatus.APPROVED)
        planStore.save(plan)
        val reason = "被 plan_x 取代"

        val voided = planStore.voidPlanById(plan.id, reason)

        assertNotNull(voided)
        val persisted = decodePlan(voidedPlanFile(plan.id))
        assertEquals(reason, persisted.voidReason, "作废原因原文必须落盘")
        assertFalse(persisted.voidedAt.isNullOrBlank(), "作废时间必须落盘")
        recordObservation("st0_reason_persisted", persisted.voidReason.orEmpty())
    }

    @Test
    fun st1_remicated_not_completed() {
        val failed = Subtask(
            index = 0, name = "st0", status = SubtaskStatus.FAILED, planDetail = "failed"
        )
        val remediation = Subtask(
            index = 1, name = "st1", status = SubtaskStatus.COMPLETED, planDetail = "fixes st0",
            remediates = listOf(0)
        )
        val plan = makePlan().copy(subtasks = listOf(failed, remediation))
        planStore.save(plan)

        val persisted = assertNotNull(planStore.load(plan.id))
        val persistedStatus = persisted.subtasks[0].status
        assertEquals(
            SubtaskStatus.FAILED, persistedStatus,
            "write/converge 不直接把 FAILED 标成 REMEDIATED（转换在 ST2 verify 联动），失败留痕不得改写"
        )
        assertEquals(listOf(0), persisted.subtasks[1].remediates, "补救目标索引必须落盘")
        assertFalse(persisted.isAllCompleted, "未标记 REMEDIATED 的 FAILED 仍阻塞")
        recordObservation("st1_remicated_not_completed", persistedStatus.name)
    }

    @Test
    fun st1_all_completed_with_remediated() {
        val plan = makePlan().copy(subtasks = listOf(
            Subtask(index = 0, name = "st0", status = SubtaskStatus.COMPLETED, planDetail = "d"),
            Subtask(index = 1, name = "st1", status = SubtaskStatus.REMEDIATED, planDetail = "d"),
            Subtask(index = 2, name = "st2", status = SubtaskStatus.COMPLETED, planDetail = "d"),
        ))

        val allCompleted = plan.isAllCompleted
        assertTrue(allCompleted, "COMPLETED 与 REMEDIATED 均不再阻塞")
        recordObservation("st1_all_completed_with_remediated", allCompleted.toString())
    }

    @Test
    fun st1_unremediated_failed_blocks() {
        val plan = makePlan().copy(subtasks = listOf(
            Subtask(index = 0, name = "st0", status = SubtaskStatus.COMPLETED, planDetail = "d"),
            Subtask(index = 1, name = "st1", status = SubtaskStatus.FAILED, planDetail = "d"),
            Subtask(index = 2, name = "st2", status = SubtaskStatus.COMPLETED, planDetail = "d"),
        ))

        val allCompleted = plan.isAllCompleted
        assertFalse(allCompleted, "未被补救覆盖的 FAILED 仍阻塞")
        recordObservation("st1_unremediated_failed_blocks", allCompleted.toString())
    }

    @Test
    fun st2_remediation_marks_target() = runBlocking {
        val failedResult = VerificationResult(
            status = VerifyStatus.FAIL,
            evidence = "original failure evidence",
            rootCause = RootCause.IMPLEMENTATION,
            remediation = "apply remediation"
        )
        val plan = makePlan().copy(subtasks = listOf(
            Subtask(index = 0, name = "st0", status = SubtaskStatus.COMPLETED, planDetail = "d"),
            Subtask(index = 1, name = "st1", status = SubtaskStatus.FAILED, planDetail = "failed",
                verificationResult = failedResult),
            passingSubtask(2, remediates = listOf(1)),
            passingSubtask(3), // 保留阻塞项，令本 case 聚焦联动标记而非归档
        ))
        planStore.save(plan)

        val output = makeVerifyTool().execute(
            VerifyTools.VerifySubtaskArgs(plan.id, 2, "PASS", "remediation verified")
        )
        assertTrue("PASS" in output, "verify PASS 未通过：$output")

        val persisted = assertNotNull(planStore.load(plan.id))
        val target = persisted.subtasks[1]
        assertEquals(SubtaskStatus.REMEDIATED, target.status, "补救目标必须转为 REMEDIATED")
        assertEquals(failedResult, target.verificationResult, "REMEDIATED 必须保留原失败留痕")
        assertEquals(SubtaskStatus.COMPLETED, persisted.subtasks[2].status)
        recordObservation("st2_remediation_marks_target", target.status.name)
    }

    @Test
    fun st2_plan_completes_after_remediation() = runBlocking {
        val plan = makePlan().copy(subtasks = listOf(
            Subtask(index = 0, name = "st0", status = SubtaskStatus.COMPLETED, planDetail = "d"),
            Subtask(index = 1, name = "st1", status = SubtaskStatus.FAILED, planDetail = "failed"),
            passingSubtask(2, remediates = listOf(1)),
        ))
        planStore.save(plan)

        val output = makeVerifyTool().execute(
            VerifyTools.VerifySubtaskArgs(plan.id, 2, "PASS", "remediation verified")
        )
        assertTrue("archived" in output, "补救 PASS 后应触达既有收尾链路：$output")

        assertTrue(donePlanFile(plan.id).isFile, "计划目录应移入 plans-done/")
        val archivedStatus = decodePlan(donePlanFile(plan.id)).status
        assertEquals(PlanStatus.COMPLETED, archivedStatus)
        recordObservation("st2_plan_completes_after_remediation", archivedStatus.name)
    }

    @Test
    fun st2_walkthrough_written() = runBlocking {
        val plan = makePlan().copy(subtasks = listOf(
            Subtask(index = 0, name = "st0", status = SubtaskStatus.COMPLETED, planDetail = "d"),
            Subtask(index = 1, name = "st1", status = SubtaskStatus.FAILED, planDetail = "failed"),
            passingSubtask(2, remediates = listOf(1)),
        ))
        planStore.save(plan)

        val output = makeVerifyTool().execute(
            VerifyTools.VerifySubtaskArgs(plan.id, 2, "PASS", "remediation verified")
        )
        assertTrue("archived" in output, "补救 PASS 后应触达既有收尾链路：$output")

        val walkthrough = doneWalkthroughFile(plan.id)
        assertTrue(walkthrough.isFile, "收尾链路应写出 plans-done/{planId}/walkthrough.md")
        recordObservation("st2_walkthrough_written", "EXISTS")
    }

    @Test
    fun st3_void_tool_autonomous() = runBlocking {
        val plan = makePlan(status = PlanStatus.IN_PROGRESS)
        planStore.save(plan)
        val bus = MutableSharedFlow<MederiEvent>(replay = 16)
        val reason = "superseded by a newer plan"

        val result = planTools(AgentMode.AUTONOMOUS, bus).VoidPlanTool().execute(
            PlanTools.VoidPlanArgs(planId = plan.id, reason = reason)
        )

        assertTrue(result.startsWith("Plan voided"), "expected void confirmation, got $result")
        assertTrue(result.contains(plan.id))
        assertTrue(voidedPlanFile(plan.id).isFile)
        val persisted = decodePlan(voidedPlanFile(plan.id))
        assertEquals(PlanStatus.VOIDED, persisted.status)
        assertEquals(reason, persisted.voidReason)
        recordObservation("st3_void_tool_autonomous", persisted.status.name)
    }

    @Test
    fun st3_void_tool_terminal_error() = runBlocking {
        val completed = makePlan(status = PlanStatus.COMPLETED)
        planStore.save(completed)
        planStore.archive(completed.id)
        val before = donePlanFile(completed.id).readText()
        val bus = MutableSharedFlow<MederiEvent>(replay = 16)

        val result = planTools(AgentMode.AUTONOMOUS, bus).VoidPlanTool().execute(
            PlanTools.VoidPlanArgs(planId = completed.id, reason = "duplicate")
        )

        assertTrue(result.startsWith("Error"), "terminal void must be rejected, got $result")
        assertEquals(before, donePlanFile(completed.id).readText(), "plans-done/ must not be touched")
        assertFalse(voidedPlanFile(completed.id).exists())
        recordObservation("st3_void_tool_terminal_error", "ERROR")
    }

    @Test
    fun st3_approval_gated() = runBlocking {
        val plan = makePlan(status = PlanStatus.IN_PROGRESS)
        planStore.save(plan)
        val bus = MutableSharedFlow<MederiEvent>(replay = 16)
        val reason = "obsolete plan"

        val result = planTools(AgentMode.APPROVAL, bus).VoidPlanTool().execute(
            PlanTools.VoidPlanArgs(planId = plan.id, reason = reason)
        )

        assertTrue(result.contains("awaiting user approval"), "expected pending approval reply, got $result")
        val persisted = assertNotNull(planStore.load(plan.id))
        assertEquals(PlanStatus.IN_PROGRESS, persisted.status, "APPROVAL 下作废不得立即生效")
        assertEquals(reason, persisted.voidReason, "待批作废理由必须落盘")
        val requested = assertNotNull(bus.replayCache.singleOrNull { it.type == EventType.PLAN_VOID_REQUESTED })
        assertEquals(plan.id, requested.payload["planId"])
        assertEquals(reason, requested.payload["reason"])
        assertEquals("true", requested.payload["awaitingApproval"])
        assertFalse(voidedPlanFile(plan.id).exists())
        recordObservation("st3_approval_gated", persisted.status.name)
    }

    @Test
    fun st3_event_emitted() = runBlocking {
        val plan = makePlan(status = PlanStatus.IN_PROGRESS)
        planStore.save(plan)
        val bus = MutableSharedFlow<MederiEvent>(replay = 16)
        val reason = "superseded by a newer plan"

        val result = planTools(AgentMode.AUTONOMOUS, bus).VoidPlanTool().execute(
            PlanTools.VoidPlanArgs(planId = plan.id, reason = reason)
        )

        assertTrue(result.startsWith("Plan voided"), "expected void confirmation, got $result")
        val event = assertNotNull(
            bus.replayCache.firstOrNull {
                it.type == EventType.PLAN_PROGRESS &&
                    it.payload["action"] == "voided" &&
                    it.payload["planId"] == plan.id &&
                    it.payload["reason"] == reason
            },
            "AUTONOMOUS 作废必须发 PLAN_PROGRESS(action=voided) 事件且 planId / reason 匹配"
        )
        assertEquals(plan.id, event.payload["planId"])
        recordObservation("st3_event_emitted", "EMITTED")
    }
}
