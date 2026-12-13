package xyz.mederi.tools

import java.nio.file.Files
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import xyz.mederi.domain.model.AIModel
import xyz.mederi.domain.model.MederiEvent
import xyz.mederi.domain.model.SubagentRole
import xyz.mederi.plan.Notebook
import xyz.mederi.plan.PlanApprovalRequester
import xyz.mederi.plan.PlanStore
import xyz.mederi.plan.testPlanStore
import xyz.mederi.prompt.SystemPrompts
import xyz.mederi.provider.domain.model.ReasoningLevel
import xyz.mederi.question.QuestionRequester
import xyz.mederi.store.InMemoryHistoryStore
import xyz.mederi.store.InMemorySessionStore
import xyz.mederi.tools.subagent.SubagentManager
import xyz.mederi.tools.subagent.SubagentRunner

/**
 * 助理模式（docs/design/assistant-mode-design.md D2/D3/D5/D8）工具面与提示词装配测试。
 *
 * 锁定两条装配分支：
 * - 助理会话（isAssistantSession=true）：工具面 = 仅 SUBAGENT + ASK_USER，无任何工作工具。
 * - WORKER 角色（subagentRole=WORKER）：完整工作模式（写/执行/plan/spawn/todo/verify），无 ask_user。
 *
 * 对照组锁定既有角色零回归：EXECUTOR 无 WRITE_PLAN；主代理（subagentRole=null）工具面集合
 * 与改动前逐名一致（含 ASK_USER）。
 */
class AssistantToolFactoryTest {

    private val tmpDir = Files.createTempDirectory("assistant-tool-face")
    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    @AfterTest
    fun tearDown() {
        scope.cancel()
        tmpDir.toFile().deleteRecursively()
    }

    /** No-op runner：工具面测试不实际执行 spawn（SubagentManager 只需持有 runner 引用）。 */
    private class NoopRunner : SubagentRunner {
        override suspend fun run(
            task: String,
            briefing: String?,
            plan: String?,
            role: SubagentRole,
            directories: List<String>,
            aiModel: AIModel,
            reasoningLevel: ReasoningLevel,
            projectId: String,
            parentSessionId: String,
            apiKeyId: String?,
            planId: String?,
            executorSubtaskIndex: Int?,
            planStore: PlanStore?,
            agentId: String?,
            onProgress: (suspend (MederiEvent) -> Unit)?
        ): String = "ok"
    }

    private fun build(subagentRole: SubagentRole? = null, isAssistantSession: Boolean = false): ai.koog.agents.core.tools.ToolRegistry {
        val dir = tmpDir.toAbsolutePath().toString()
        val bus = MutableSharedFlow<MederiEvent>(extraBufferCapacity = 16)
        val manager = SubagentManager(NoopRunner(), scope)
        return ToolFactory.build(
            directories = listOf(dir),
            sessionId = "assistant-tool-face",
            historyStore = InMemoryHistoryStore(),
            eventBus = bus,
            modelContextWindow = null,
            newContextWindowFlag = AtomicBoolean(false),
            subagentManager = manager,
            aiModel = AIModel(id = "m1", providerModelId = "m1", name = "Model 1"),
            reasoningLevel = ReasoningLevel.NONE,
            projectId = "p1",
            questionRequester = QuestionRequester("assistant-tool-face", bus),
            subagentRole = subagentRole,
            isAssistantSession = isAssistantSession,
            planApprovalRequester = PlanApprovalRequester("assistant-tool-face", bus),
            planStore = testPlanStore(File(dir)),
            notebook = Notebook(listOf(dir)),
            sessionStore = InMemorySessionStore()
        )
    }

    private fun ai.koog.agents.core.tools.ToolRegistry.toolNames(): Set<String> =
        tools.map { it.descriptor.name }.toSet()

    @Test
    fun assistantSession_toolFace_onlySubagentAndAskUser() {
        val names = build(isAssistantSession = true).toolNames()
        // 助理主 agent = 纯聊天：工具面恰好只有 SUBAGENT + ASK_USER
        assertEquals(setOf(ToolName.SUBAGENT.value, ToolName.ASK_USER.value), names)
        // 排除清单：任何工作工具出现即工具面裁剪回归
        listOf(
            ToolName.BASH, ToolName.READ_FILE, ToolName.WRITE_FILE, ToolName.EDIT_FILE,
            ToolName.APPLY_PATCH, ToolName.LIST_DIRECTORY, ToolName.WEB_SEARCH, ToolName.WEB_FETCH,
            ToolName.WRITE_PLAN, ToolName.GENERATE_SPEC, ToolName.WRITE_LOG, ToolName.CONVERGE_PLAN,
            ToolName.QUERY_PLANS,
            ToolName.VERIFY_SUBTASK, ToolName.UPDATE_TODO,
            ToolName.OFFICE_READ, ToolName.OFFICE_WRITE, ToolName.LIST_PROCESSES, ToolName.STOP_PROCESS,
            ToolName.BATCH
        ).forEach {
            assertFalse(it.value in names, "assistant tool face must not contain ${it.value}")
        }
    }

    @Test
    fun workerRole_toolFace_fullCapabilitiesWithoutAskUser() {
        val worker = build(subagentRole = SubagentRole.WORKER).toolNames()
        // WORKER = 完整工作模式主 agent 化身：写/执行/web/plan/spawn/todo/verify 全有
        listOf(
            ToolName.BASH, ToolName.READ_FILE, ToolName.WRITE_FILE, ToolName.WRITE_PLAN,
            ToolName.SUBAGENT, ToolName.UPDATE_TODO, ToolName.VERIFY_SUBTASK, ToolName.QUERY_PLANS
        ).forEach {
            assertTrue(it.value in worker, "WORKER tool face must contain ${it.value}")
        }
        // D5：WORKER 无 ask_user（澄清是助理的职责）
        assertFalse(ToolName.ASK_USER.value in worker, "WORKER must NOT have ask_user")

        // 对照组：EXECUTOR 无计划/验证工具（既有语义不变）
        val executor = build(subagentRole = SubagentRole.EXECUTOR).toolNames()
        assertFalse(ToolName.WRITE_PLAN.value in executor, "EXECUTOR must NOT have write_plan")
        assertFalse(ToolName.VERIFY_SUBTASK.value in executor, "EXECUTOR must NOT have verify_subtask")
        assertFalse(ToolName.SUBAGENT.value in executor, "EXECUTOR must NOT have subagent")

        // 对照组：主代理（无 role）工具面逐名锁定——ST3 仅新增只读 query_plans，其余零回归
        val main = build(subagentRole = null).toolNames()
        assertEquals(
            setOf(
                "read_file", "list_directory", "write_file", "edit_file", "apply_patch", "bash",
                "web_search", "web_fetch", "list_processes", "stop_process", "update_todo",
                "ask_user", "write_plan", "generate_spec", "write_log", "converge_plan",
                "query_plans",
                "verify_subtask", "subagent", "office_read", "office_write",
                "batch"
            ),
            main,
            "main agent tool face must be unchanged"
        )
    }

    @Test
    fun forAssistantMain_directsDelegationNotExecution() {
        val prompt = SystemPrompts.forAssistantMain()
        // 派活的人不干活：核心是委派（subagent/spawn 三路），无自行读写执行
        assertTrue(prompt.lowercase().contains("delegat"), "must direct delegation")
        assertTrue(prompt.contains("SPAWN"), "must mention SPAWN")
        assertTrue(prompt.contains("SPAWN_RESEARCHER"), "must mention SPAWN_RESEARCHER")
        assertTrue(prompt.contains("SPAWN_WORKER"), "must mention SPAWN_WORKER")
        assertTrue(prompt.lowercase().contains("executor"), "must mention the executor role")
        assertTrue(prompt.lowercase().contains("researcher"), "must mention the researcher role")
        assertTrue(prompt.lowercase().contains("worker"), "must mention the worker role")
        // 含糊先澄清：助理有 ask_user
        assertTrue(prompt.contains("ask_user"), "assistant must clarify via ask_user")
    }

    @Test
    fun forSubagentWorker_declaresAutonomyAndSandboxInheritance() {
        val prompt = SystemPrompts.forSubagent(SubagentRole.WORKER)
        // D3：自治执行 + 沙盒继承 + 计划免审批
        assertTrue(prompt.lowercase().contains("autonomous"), "worker must declare autonomy")
        assertTrue(prompt.contains("andbox"), "worker must declare sandbox")
        assertTrue(
            prompt.lowercase().contains("auto-approved") || prompt.lowercase().contains("no approval"),
            "worker must state plan approval is exempt"
        )
        // D5：WORKER 无 ask_user——不得引导提问
        assertFalse(prompt.contains("use ask_user"), "worker must not steer toward ask_user")
        assertFalse(prompt.lowercase().contains("ask the user"), "worker must not steer toward asking the user")
    }
}
