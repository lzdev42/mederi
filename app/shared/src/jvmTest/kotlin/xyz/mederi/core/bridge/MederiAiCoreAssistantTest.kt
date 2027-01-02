package xyz.mederi.core.bridge

import java.io.File
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.createTempDirectory
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import xyz.mederi.Mederi
import xyz.mederi.domain.model.EventType
import xyz.mederi.core.contract.dto.CreateProjectInput
import xyz.mederi.project.ProjectManager
import xyz.mederi.theme.MederiMarkdownConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 助理会话 AiCore 桥契约（ac9 / ac10）：
 * - 隐藏系统项目（[ProjectManager.ASSISTANT_PROJECT_ID]）不进 UI 项目流（core 内部照常持有）；
 * - [MederiAiCore.ensureMainAssistantConversation] 幂等（两次同 id、ASSISTANT_MAIN、挂 assistant 项目）；
 * - [MederiAiCore.observeAssistantConversations] 首帧含隐藏项目的助理会话（主聊置顶）。
 *
 * 装配照抄 [BuiltinProviderSyncTest]（真实 Mederi + MederiAiCore，临时 configDir）；
 * 工作目录必须先设置（隐藏助理项目惰性创建在 `<工作目录>/assistant/`，未设置则 ensure 失败）。
 */
class MederiAiCoreAssistantTest {

    private fun withCore(block: suspend (core: MederiAiCore, setup: Mederi, root: File) -> Unit) {
        runBlocking {
            val scratch = Path.of("../../temp").createDirectories()
            val root = createTempDirectory(scratch, "assistant-bridge-").toFile()
            val configDir = File(root, "config")
            val workingDir = File(root, "working")
            val setup = Mederi.create { this.configDir = configDir.path }
            val core = MederiAiCore(configDir.path, disableStartupNetwork = true)
            try {
                setup.setWorkingDirectory(workingDir.path)
                core.initialize().getOrThrow()
                block(core, setup, root)
            } finally {
                core.shutdown()
                setup.dataDatabaseManager?.drainAndClose(2000)
                root.deleteRecursively()
            }
        }
    }

    @Test
    fun projectsFlow_hidesAssistantProject() = withCore { core, setup, root ->
        val project = core.createProject(
            CreateProjectInput("Demo", File(root, "proj").apply { mkdirs() }.path)
        ).getOrThrow()
        val main = core.ensureMainAssistantConversation().getOrThrow()

        // 隐藏项目真实存在于 core 项目库（真理源）——断言的过滤前提成立
        assertTrue(setup.projects.list().any { it.id == ProjectManager.ASSISTANT_PROJECT_ID })

        // 触发 UI 项目流全量重建（此时 assistant 项目已在 core 库中）→ 投影层过滤生效
        core.renameProject(project.id, "Demo2").getOrThrow()
        val visible = core.projects.value
        assertFalse(visible.any { it.id == ProjectManager.ASSISTANT_PROJECT_ID })
        assertTrue(visible.any { it.id == project.id })

        // 助理会话流首帧：只含隐藏项目的会话，主聊置顶，sessionType 透传枚举名
        val assistant = core.observeAssistantConversations().first()
        assertEquals(listOf(main.id), assistant.map { it.id })
        assertEquals(ProjectManager.ASSISTANT_PROJECT_ID, assistant[0].projectId)
        assertEquals("ASSISTANT_MAIN", assistant[0].sessionType)
    }

    @Test
    fun ensureMainAssistantConversation_isIdempotent() = withCore { core, _, _ ->
        val first = core.ensureMainAssistantConversation().getOrThrow()
        val second = core.ensureMainAssistantConversation().getOrThrow()

        assertEquals(first.id, second.id)
        assertEquals("ASSISTANT_MAIN", first.sessionType)
        assertEquals(ProjectManager.ASSISTANT_PROJECT_ID, first.projectId)
    }

    /**
     * 冷流门禁回归（启动白屏根因）：observeAssistantConversations 在 initialize() 完成前
     * 就被 ArWorkspaceViewModel 构造期 combine 实参求值同步触达（原实现方法体急切解引用
     * lateinit mederi → UninitializedPropertyAccessException → 首帧组合炸 → 白屏）。
     * 构建 Flow 不崩 + 收集挂到就绪后正常出首帧，两者都必须成立。
     */
    @Test
    fun observeAssistantConversations_safeBeforeInitialize() {
        runBlocking {
            val scratch = Path.of("../../temp").createDirectories()
            val root = createTempDirectory(scratch, "assistant-bridge-").toFile()
            val configDir = File(root, "config")
            val workingDir = File(root, "working")
            val setup = Mederi.create { this.configDir = configDir.path }
            val core = MederiAiCore(configDir.path, disableStartupNetwork = true)
            try {
                // 修复前：此行方法体立即解引用 lateinit mederi，同步抛异常
                val flow = core.observeAssistantConversations()
                // 收集先挂起在门禁上，与 initialize 并发（模拟首帧组合 vs 异步初始化竞态）
                val firstFrame = async { flow.first() }
                setup.setWorkingDirectory(workingDir.path)
                core.initialize().getOrThrow()
                assertEquals(emptyList(), firstFrame.await())
            } finally {
                core.shutdown()
                setup.dataDatabaseManager?.drainAndClose(2000)
                root.deleteRecursively()
            }
        }
    }

    // ── 事件过滤纯函数（ac4）：流式高频事件不得触发助理列表 / 看板全量重查 ──

    @Test
    fun assistantListEventFilterExcludesHighFrequencyTypes() {
        // 流式期间每个 delta 都到达：若放行 → 每字符一次 sessions.list() 全量 SQL
        assertFalse(isAssistantListRelevantEvent(EventType.MESSAGE_DELTA))
        assertFalse(isAssistantListRelevantEvent(EventType.STATUS))
        assertFalse(isAssistantListRelevantEvent(EventType.SUBAGENT_PROGRESS))
        assertFalse(isAssistantListRelevantEvent(EventType.BROWSER_TASK_STEP))
        assertFalse(isRequirementsRelevantEvent(EventType.MESSAGE_DELTA))
        assertFalse(isRequirementsRelevantEvent(EventType.STATUS))
        assertFalse(isRequirementsRelevantEvent(EventType.SUBAGENT_PROGRESS))
        assertFalse(isRequirementsRelevantEvent(EventType.BROWSER_TASK_STEP))
    }

    @Test
    fun assistantListEventFilterIncludesLifecycleTypes() {
        // 会话列表数据真正可能变化的生命周期事件全部放行
        assertTrue(isAssistantListRelevantEvent(EventType.SESSION_CREATED))
        assertTrue(isAssistantListRelevantEvent(EventType.SESSION_UPDATED))
        assertTrue(isAssistantListRelevantEvent(EventType.MESSAGE_COMPLETED))
        assertTrue(isAssistantListRelevantEvent(EventType.MESSAGE_ERROR))
        assertTrue(isAssistantListRelevantEvent(EventType.SUBAGENT_COMPLETED))
        assertTrue(isAssistantListRelevantEvent(EventType.SUBAGENT_ERROR))
        assertTrue(isAssistantListRelevantEvent(EventType.SUBAGENT_STOPPED))
        assertTrue(isAssistantListRelevantEvent(EventType.SUBAGENT_DISCARDED))
        // 看板：仅 REQUIREMENTS_CHANGED 变更 data.db requirements 表
        assertTrue(isRequirementsRelevantEvent(EventType.REQUIREMENTS_CHANGED))
    }

    // ── Markdown 配置回归钉（ac5）：流式 append 合并阈值必须为 16 ──

    @Test
    fun markdownconfig_appendCoalesceThreshold_pinned_to_16() {
        assertEquals(16, MederiMarkdownConfig.appendCoalesceThreshold)
    }
}
