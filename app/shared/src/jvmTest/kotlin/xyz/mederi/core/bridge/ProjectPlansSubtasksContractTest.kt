package xyz.mederi.core.bridge

import java.io.File
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.createTempDirectory
import kotlinx.coroutines.delay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.coroutineContext
import xyz.mederi.Mederi
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.core.contract.dto.CreateProjectInput
import xyz.mederi.core.contract.models.ProjectPlanItem
import xyz.mederi.core.contract.models.ProjectPlanSubtaskItem
import xyz.mederi.domain.model.EventType
import xyz.mederi.domain.model.MederiEvent
import xyz.mederi.plan.Plan
import xyz.mederi.plan.PlanStatus
import xyz.mederi.plan.PlanStore
import xyz.mederi.plan.Subtask
import xyz.mederi.plan.SubtaskStatus
import xyz.mederi.plan.VerificationSpec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * ST3 项目计划契约：子任务进度投影 + 事件驱动观察流 + 会话强关联。
 *
 * 装配照抄 [MederiAiCoreCompactionThresholdTest] / ArRealHostTestSupport：真实 MederiAiCore、
 * 临时 user.home / configDir / 工作目录，计划经真实 PlanStore 落盘；事件直接注入真 core 的
 * 会话总线（反射取私有 eventBus，仅测试侧使用，不新增宿主 API）。
 */
class ProjectPlansSubtasksContractTest {

    private companion object {
        const val MAIN_PLAN = "plan-st3-main"
        const val TERMINAL_PLAN = "plan-st3-terminal"

        fun plan(
            id: String,
            projectId: String,
            sessionId: String,
            status: PlanStatus,
            subtaskStatus: SubtaskStatus,
        ) = Plan(
            id = id,
            projectId = projectId,
            sessionId = sessionId,
            title = "ST3 项目计划",
            summary = "真 core 计划摘要",
            subtasks = listOf(
                Subtask(
                    index = 0,
                    name = "契约同步",
                    planDetail = "DTO + 四处同步",
                    status = if (subtaskStatus == SubtaskStatus.PENDING) SubtaskStatus.COMPLETED else subtaskStatus,
                    verification = VerificationSpec(""),
                ),
                Subtask(
                    index = 1,
                    name = "事件重拉",
                    planDetail = "observeProjectPlans",
                    status = subtaskStatus,
                    verification = VerificationSpec(""),
                ),
            ),
            status = status,
            createdAt = "2026-12-10T00:00:00Z",
            agentMode = AgentMode.APPROVAL,
            version = 1,
        )
    }

    private suspend fun until(predicate: () -> Boolean) = withTimeout(10_000) {
        while (!predicate()) delay(10)
    }

    /** 真 core 的会话事件总线：经私有字段注入，模拟 PLAN_PROGRESS(子任务状态变化)。 */
    private suspend fun emitPlanProgress(core: MederiAiCore, sessionId: String, planId: String) {
        val mederiField = MederiAiCore::class.java.getDeclaredField("mederi").apply { isAccessible = true }
        val mederi = mederiField.get(core)
        // sessions 是对外的 SessionApiImpl 包装；事件总线在内部 SessionManagerImpl 上。
        val managerField = mederi.javaClass.getDeclaredField("sessionManager").apply { isAccessible = true }
        val manager = managerField.get(mederi)
        val busField = manager.javaClass.getDeclaredField("eventBus").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val bus = busField.get(manager) as MutableSharedFlow<MederiEvent>
        bus.emit(
            MederiEvent(
                type = EventType.PLAN_PROGRESS,
                sessionId = sessionId,
                payload = mapOf("planId" to planId, "action" to "subtask-updated"),
                timestamp = "2026-12-12T00:00:00Z",
            ),
        )
    }

    private fun withBridge(block: suspend (core: MederiAiCore, projectId: String, sessionId: String, store: PlanStore) -> Unit) =
        runBlocking {
            val scratch = Path.of("../../temp").createDirectories()
            val root = createTempDirectory(scratch, "plans-subtasks-").toFile()
            val previousHome = System.getProperty("user.home")
            System.setProperty("user.home", File(root, "home").apply { mkdirs() }.absolutePath)
            val core = MederiAiCore(File(root, "config").path, disableStartupNetwork = true)
            try {
                core.initialize().getOrThrow()
                core.setWorkingDirectory(File(root, "working").apply { mkdirs() }.path).getOrThrow()
                val projectId = core.createProject(
                    CreateProjectInput("PlanSubtasks", File(root, "project").apply { mkdirs() }.path),
                ).getOrThrow().id
                val sessionId = core.createConversation(projectId, null).getOrThrow().id
                val paths = requireNotNull(core.runtimePaths) { "工作目录未生效" }
                val store = PlanStore(projectId, paths.projectPlansRoot(projectId))
                block(core, projectId, sessionId, store)
            } finally {
                core.shutdown()
                if (previousHome == null) System.clearProperty("user.home")
                else System.setProperty("user.home", previousHome)
                root.deleteRecursively()
            }
        }

    @Test
    fun `projectPlansWire_projectsSubtasksObservesEventsAndHonorsSessionLink`() = withBridge { core, projectId, sessionId, store ->
        // 门禁：只有计划相关事件触发整表重拉；流式高频事件不触发。
        assertTrue(isProjectPlansRelevantEvent(EventType.PLAN_PROGRESS))
        assertTrue(isProjectPlansRelevantEvent(EventType.PLAN_APPROVAL_REQUESTED))
        assertTrue(isProjectPlansRelevantEvent(EventType.PLAN_APPROVAL_RESOLVED))
        assertFalse(isProjectPlansRelevantEvent(EventType.MESSAGE_DELTA))

        // 1. 真 PlanStore 造计划：一子任务 COMPLETED、一 PENDING；另造终态计划验证全量语义。
        val main = plan(MAIN_PLAN, projectId, sessionId, PlanStatus.IN_PROGRESS, SubtaskStatus.PENDING)
        store.save(main)
        store.save(plan(TERMINAL_PLAN, projectId, sessionId, PlanStatus.COMPLETED, SubtaskStatus.COMPLETED))

        val items = core.getProjectPlans(projectId).getOrThrow()
        assertEquals(2, items.size, "终态计划仍在全量列表中（执行中过滤属 UI 层）")
        val mainItem = items.single { it.id == MAIN_PLAN }
        assertEquals(sessionId, mainItem.sessionId)
        assertEquals(2, mainItem.subtasks.size)
        assertEquals(ProjectPlanSubtaskItem(0, "契约同步", "COMPLETED"), mainItem.subtasks[0])
        assertEquals(ProjectPlanSubtaskItem(1, "事件重拉", "PENDING"), mainItem.subtasks[1])

        // 2. 观察流首发即含计划；更新子任务状态并注入 PLAN_PROGRESS 后整表重拉可见新进度。
        val frames = MutableStateFlow<List<List<ProjectPlanItem>>>(emptyList())
        val collectJob = CoroutineScope(coroutineContext).launch {
            core.observeProjectPlans(projectId).collect { plans -> frames.update { it + listOf(plans) } }
        }
        try {
            until { frames.value.isNotEmpty() }
            assertEquals(2, frames.value.first().size, "首帧必须是全量列表（含终态计划）")

            store.save(main.copy(subtasks = main.subtasks.map { it.copy(status = SubtaskStatus.COMPLETED) }))
            emitPlanProgress(core, sessionId, MAIN_PLAN)

            until {
                frames.value.size >= 2 &&
                    frames.value[1].singleOrNull { it.id == MAIN_PLAN }?.subtasks
                        ?.all { it.status == "COMPLETED" } == true
            }
            assertEquals(2, frames.value[1].size, "重拉后仍保留终态计划")
            assertEquals(
                listOf("COMPLETED", "COMPLETED"),
                frames.value[1].single { it.id == MAIN_PLAN }.subtasks.map { it.status },
            )
        } finally {
            collectJob.cancel()
        }

        // 4. 删会话后孤儿计划目录不被枚举（枚举仍走 sessions.list().filter{projectId}）。
        core.deleteConversation(sessionId).getOrThrow()
        assertTrue(core.getProjectPlans(projectId).getOrThrow().isEmpty(), "会话删除后其计划不得泄漏到项目列表")
    }
}
