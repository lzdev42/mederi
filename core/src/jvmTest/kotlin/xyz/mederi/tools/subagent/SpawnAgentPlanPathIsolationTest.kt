package xyz.mederi.tools.subagent

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import xyz.mederi.domain.model.AIModel
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.domain.model.SubagentRole
import xyz.mederi.plan.Plan
import xyz.mederi.plan.PlanStore
import xyz.mederi.plan.PlanStatus
import xyz.mederi.plan.ProjectContextType
import xyz.mederi.plan.Subtask
import xyz.mederi.plan.SubtaskStatus
import xyz.mederi.plan.VerificationSpec
import xyz.mederi.plan.testPlanStore
import xyz.mederi.provider.domain.model.ReasoningLevel
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * SpawnAgentTool plan 路径派工隔离测试。
 *
 * 验证真实派工链（SpawnAgentTool → SubagentManager → SubagentRunner）：
 * - Plan 路径：显式传入的 args.briefing 透传到 Runner（挂载到执行器 # Active Plan 的 ## Briefing）。
 * - Plan 路径：绝不自动注入 st.planDetail（planDetail 永远不进入 briefing）。
 * - Plan 路径：未传 / 空白 args.briefing 时 Runner 的 briefing 参数仍为 null。
 * - Plan 路径：spec 原样传递到 Runner 的 plan 参数。
 * - Plan 路径：buildExecutorInput 是简洁触发句，不含 task / briefing / spec 全文。
 * - Ad-hoc 路径：args.briefing 传到 Runner 的 briefing 参数。
 */
class SpawnAgentPlanPathIsolationTest {

    private val tmpDir = File.createTempFile("mederi-spawn-isolation-test", "").apply {
        delete()
        mkdirs()
    }

    private val planStore = testPlanStore(tmpDir)
    private val model = AIModel(id = "m1", providerModelId = "m1", name = "TestModel")

    // seedPlan 里的 planDetail——用来验证它绝不自动进入 Runner 的 briefing
    private val planDetailMarker = "processing logic"

    @AfterTest
    fun cleanup() {
        tmpDir.deleteRecursively()
    }

    /** 捕获传给 Runner 的参数 */
    private class CapturingRunner : SubagentRunner {
        @Volatile var capturedTask: String? = null
        @Volatile var capturedBriefing: String? = "UNSET"
        @Volatile var capturedPlan: String? = "UNSET"

        override suspend fun run(
            task: String, briefing: String?, plan: String?, role: SubagentRole,
            directories: List<String>, aiModel: AIModel,
            reasoningLevel: ReasoningLevel, projectId: String, parentSessionId: String,
            apiKeyId: String?, planId: String?, executorSubtaskIndex: Int?,
            planStore: xyz.mederi.plan.PlanStore?,
            agentId: String?, onProgress: (suspend (xyz.mederi.domain.model.MederiEvent) -> Unit)?
        ): String {
            capturedTask = task
            capturedBriefing = briefing
            capturedPlan = plan
            return "done"
        }
    }

    /** 构造一个 APPROVED 计划 + 带 spec 与 planDetail 的子任务 */
    private fun seedPlan(): String {
        val plan = Plan(
            id = "plan_test1",
            projectId = "test-proj",
            title = "test plan",
            summary = "test",
            sessionId = "sess_test",
            projectContext = ProjectContextType.BROWNFIELD,
            languageStack = "Kotlin",
            approach = "approach",
            subtasks = listOf(
                Subtask(
                    index = 0,
                    name = "test subtask",
                    status = SubtaskStatus.PENDING,
                    planDetail = "subtask brief with $planDetailMarker like 'retry on failure'",
                    spec = "1. Do step A\n2. Do step B\nCompile: ./gradlew :core:compileKotlinJvm",
                    targetFiles = listOf("src/Main.kt"),
                    verification = VerificationSpec(
                        command = "echo PASS",
                        expected = "PASS",
                        expectStdoutContains = listOf("PASS")
                    )
                )
            ),
            status = PlanStatus.APPROVED,
            createdAt = "2026-10-27T00:00:00Z",
            agentMode = AgentMode.AUTONOMOUS
        )
        planStore.save(plan)
        return plan.id
    }

    private inline fun waitFor(timeoutMs: Long = 5_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition()) {
            assertTrue(System.currentTimeMillis() < deadline, "condition not met within timeout")
            Thread.sleep(20)
        }
    }

    private fun buildTool(manager: SubagentManager) = SpawnAgentTool(
        subagentManager = manager,
        directories = listOf(tmpDir.absolutePath),
        aiModel = model,
        reasoningLevel = ReasoningLevel.NONE,
        projectId = "p1",
        parentSessionId = "sess_test",
        planStore = planStore
    )

    @Test
    fun `plan path passes explicit args briefing to runner and never auto-injects planDetail`() = runBlocking {
        val runner = CapturingRunner()
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        try {
            val manager = SubagentManager(runner, scope)
            val planId = seedPlan()
            val tool = buildTool(manager)
            val explicitBriefing = "Explicit parent constraint: keep the retry budget at 3"

            tool.execute(
                SpawnAgentArgs(
                    task = "Execute subtask 0: test subtask",
                    briefing = explicitBriefing,
                    planId = planId,
                    subtaskIndex = 0
                )
            )

            waitFor { runner.capturedBriefing != "UNSET" }
            assertEquals(explicitBriefing, runner.capturedBriefing,
                "Plan path must pass the explicitly provided args.briefing to Runner verbatim")
            assertFalse(runner.capturedBriefing.orEmpty().contains(planDetailMarker),
                "st.planDetail must NEVER be auto-injected into the Runner briefing")
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `plan path without args briefing leaves runner briefing null`() = runBlocking {
        val runner = CapturingRunner()
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        try {
            val manager = SubagentManager(runner, scope)
            val planId = seedPlan()
            val tool = buildTool(manager)

            tool.execute(
                SpawnAgentArgs(
                    task = "Execute subtask 0: test subtask"
                    // no briefing → blank
                    , planId = planId,
                    subtaskIndex = 0
                )
            )

            waitFor { runner.capturedBriefing != "UNSET" }
            assertNull(runner.capturedBriefing,
                "blank args.briefing must stay null — planDetail is not auto-injected")
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `plan path passes spec verbatim to runner plan parameter`() = runBlocking {
        val runner = CapturingRunner()
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        try {
            val manager = SubagentManager(runner, scope)
            val planId = seedPlan()
            val tool = buildTool(manager)

            tool.execute(
                SpawnAgentArgs(
                    task = "Execute subtask 0",
                    briefing = "extra explicit context",
                    planId = planId,
                    subtaskIndex = 0
                )
            )

            waitFor { runner.capturedPlan != "UNSET" }
            assertNotNull(runner.capturedPlan, "Plan path must pass spec to Runner")
            assertTrue(runner.capturedPlan!!.contains("Do step A"), "spec content must be verbatim")
            assertTrue(runner.capturedPlan!!.contains("compileKotlinJvm"), "spec compile command must be present")
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `plan path executor input is a concise trigger not task briefing or spec`() = runBlocking {
        val runner = CapturingRunner()
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        try {
            val manager = SubagentManager(runner, scope)
            val planId = seedPlan()
            val tool = buildTool(manager)

            val taskText = "Execute subtask 0: test subtask"
            val briefingText = "Explicit parent constraint: keep the retry budget at 3"

            tool.execute(
                SpawnAgentArgs(
                    task = taskText,
                    briefing = briefingText,
                    planId = planId,
                    subtaskIndex = 0
                )
            )

            waitFor { runner.capturedTask != null && runner.capturedBriefing != "UNSET" }

            // task 与显式 briefing 传到 Runner（用于挂载 # Active Plan + 日志/元数据）
            assertEquals(taskText, runner.capturedTask, "task is passed to Runner for # Active Plan / logging")
            assertEquals(briefingText, runner.capturedBriefing, "explicit briefing is passed to Runner")

            // buildExecutorInput 现在是简洁触发句：指向 # Active Plan，不重复 task/briefing/spec 全文
            val executorInput = SubagentRunnerImpl.buildExecutorInput(
                runner.capturedTask!!,
                runner.capturedBriefing,
                runner.capturedPlan
            )
            assertTrue(executorInput.contains("# Active Plan"), "trigger must point to # Active Plan")
            assertFalse(executorInput.contains(taskText), "trigger must NOT re-embed the task")
            assertFalse(executorInput.contains(briefingText), "trigger must NOT re-embed the briefing")
            assertFalse(executorInput.contains("Do step A"), "trigger must NOT re-embed the spec")
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `ad-hoc path passes args briefing to runner`() = runBlocking {
        val runner = CapturingRunner()
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        try {
            val manager = SubagentManager(runner, scope)
            val tool = buildTool(manager)

            tool.execute(
                SpawnAgentArgs(
                    task = "Fix typo in README.md",
                    briefing = "The word 'recieve' should be 'receive'"
                    // no planId → ad-hoc path
                )
            )

            waitFor { runner.capturedBriefing != "UNSET" }
            assertEquals("The word 'recieve' should be 'receive'", runner.capturedBriefing,
                "Ad-hoc path must pass args.briefing to Runner")
            assertNull(runner.capturedPlan, "Ad-hoc path must not have a plan/spec")
        } finally {
            scope.cancel()
        }
    }
}
