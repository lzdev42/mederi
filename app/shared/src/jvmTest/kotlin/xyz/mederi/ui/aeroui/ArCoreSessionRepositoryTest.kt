package xyz.mederi.ui.aeroui

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import xyz.mederi.api.exception.MederiNotFoundException
import xyz.mederi.core.contract.AiCore
import xyz.mederi.core.contract.dto.ChatPromptInput
import xyz.mederi.core.contract.dto.ConversationSnapshot
import xyz.mederi.core.contract.dto.CreateProjectInput
import xyz.mederi.core.contract.dto.RawMessageDto
import xyz.mederi.core.contract.models.Conversation
import xyz.mederi.core.contract.models.ConversationStatus
import xyz.mederi.core.contract.models.BackgroundTaskInfo
import xyz.mederi.core.contract.models.ChatMessage
import xyz.mederi.core.contract.models.ChatRole
import xyz.mederi.core.contract.models.CoreEvent
import xyz.mederi.core.contract.models.CoreEventType
import xyz.mederi.core.contract.models.CostSummary
import xyz.mederi.core.contract.models.ExecutionPermissionMode
import xyz.mederi.core.contract.models.FileDiff
import xyz.mederi.core.contract.models.McpServerItem
import xyz.mederi.core.contract.models.Project
import xyz.mederi.core.contract.models.SandboxSettings
import xyz.mederi.core.contract.models.SkillItem
import xyz.mederi.core.contract.models.TokenUsage
import xyz.mederi.core.contract.models.UsageStatistics
import xyz.mederi.core.mock.MockAiCore
import xyz.emuci.diff.algorithm.MyersDiffAlgorithm
import xyz.emuci.diff.model.DiffLine
import xyz.mederi.ui.aeroui.data.ArAppPreferencesSource
import xyz.mederi.ui.aeroui.data.ArCompactionOutcome
import xyz.mederi.ui.aeroui.data.ArCoreRepository
import xyz.mederi.ui.aeroui.data.ArCoreSessionRepository
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * [ArCoreSessionRepository] / [ArCoreRepository] 会话、项目、审批与概览（部分）域单元测试：
 * 验证直通透传、改名适配参数序不变、Project→ArWorkspaceItem 映射、错误传播（不吞错、不伪装成功）、
 * 压缩阈值 Unit 包装、MCP/Skill 冷流首版一次性拉取，以及组合入口真域 override 生效 + 未接域仍走 Fake。
 *
 * AiCore 侧复用现成的 [MockAiCore]（内存实现），按需覆写个别成员以构造失败/记录场景。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ArCoreSessionRepositoryTest {

    // ─────────────────────────── 直通透传 ───────────────────────────

    @Test
    fun `direct methods pass through the core result without being swallowed`() = runTest {
        val calls = mutableListOf<String>()
        val core = object : AiCore by MockAiCore(UnconfinedTestDispatcher(testScheduler)) {
            override suspend fun renameProject(projectId: String, name: String): Result<Unit> {
                calls += "renameProject($projectId,$name)"
                return Result.failure(IllegalStateException("rename locked"))
            }

            override suspend fun abort(conversationId: String): Result<Unit> {
                calls += "abort($conversationId)"
                return Result.success(Unit)
            }
        }
        val repository = ArCoreSessionRepository(core)

        val rename = repository.renameProject("p1", "新名字")
        val abort = repository.abort("conv-1")

        assertEquals(listOf("renameProject(p1,新名字)", "abort(conv-1)"), calls)
        assertTrue(rename.isFailure)
        assertEquals("rename locked", rename.exceptionOrNull()?.message)
        assertTrue(abort.isSuccess)
    }

    @Test
    fun `approval and message entry points forward arguments unchanged`() = runTest {
        data class Call(val kind: String, val ids: List<String>, val extra: List<String>)
        val calls = mutableListOf<Call>()
        val core = object : AiCore by MockAiCore(UnconfinedTestDispatcher(testScheduler)) {
            override suspend fun resolveQuestion(conversationId: String, questionId: String, answers: List<List<String>>): Result<Unit> {
                calls += Call("resolveQuestion", listOf(conversationId, questionId), answers.flatten())
                return Result.success(Unit)
            }

            override suspend fun resolvePlanApproval(conversationId: String, planId: String, approved: Boolean): Result<Unit> {
                calls += Call("resolvePlanApproval", listOf(conversationId, planId), listOf(if (approved) "yes" else "no"))
                return Result.success(Unit)
            }

            override suspend fun resolveExecutionApproval(conversationId: String, requestId: String, approved: Boolean): Result<Unit> {
                calls += Call("resolveExecutionApproval", listOf(conversationId, requestId), listOf(if (approved) "yes" else "no"))
                return Result.failure(NoSuchElementException(requestId))
            }

            override suspend fun getPlanDocument(conversationId: String, planId: String, subtaskIndex: Int?): Result<String> {
                calls += Call("getPlanDocument", listOf(conversationId, planId), subtaskIndex?.let { listOf(it.toString()) } ?: emptyList())
                return Result.success("doc")
            }
        }
        val repository = ArCoreSessionRepository(core)

        assertTrue(repository.resolveQuestion("c1", "q1", listOf(listOf("a", "b"))).isSuccess)
        assertTrue(repository.resolvePlanApproval("c1", "plan1", true).isSuccess)
        assertTrue(repository.resolveExecutionApproval("c1", "req1", false).isFailure)
        assertEquals("doc", repository.getPlanDocument("c1", "plan1", subtaskIndex = 2).getOrThrow())

        assertEquals(
            listOf(
                Call("resolveQuestion", listOf("c1", "q1"), listOf("a", "b")),
                Call("resolvePlanApproval", listOf("c1", "plan1"), listOf("yes")),
                Call("resolveExecutionApproval", listOf("c1", "req1"), listOf("no")),
                Call("getPlanDocument", listOf("c1", "plan1"), listOf("2")),
            ),
            calls,
        )
    }

    // ─────────────────────────── 改名适配 ───────────────────────────

    @Test
    fun `renameSession and deleteSession map to renameConversation and deleteConversation`() = runTest {
        val calls = mutableListOf<String>()
        val core = object : AiCore by MockAiCore(UnconfinedTestDispatcher(testScheduler)) {
            override suspend fun renameConversation(conversationId: String, title: String): Result<Unit> {
                calls += "rename($conversationId,$title)"
                return Result.success(Unit)
            }

            override suspend fun deleteConversation(conversationId: String): Result<Unit> {
                calls += "delete($conversationId)"
                return Result.failure(IllegalStateException("conversation busy"))
            }
        }
        val repository = ArCoreSessionRepository(core)

        val rename = repository.renameSession("conv-1", " 新标题 ")
        val delete = repository.deleteSession("conv-2")

        // 仅改名适配：参数序不变、原样透传（不做 trim 等转换）
        assertEquals(listOf("rename(conv-1, 新标题 )", "delete(conv-2)"), calls)
        assertTrue(rename.isSuccess)
        assertTrue(delete.isFailure)
        assertEquals("conversation busy", delete.exceptionOrNull()?.message)
    }

    @Test
    fun `cancelAgentJob maps to stopSubagent`() = runTest {
        var stopped: String? = null
        val core = object : AiCore by MockAiCore(UnconfinedTestDispatcher(testScheduler)) {
            override suspend fun stopSubagent(agentId: String): Result<Unit> {
                stopped = agentId
                return Result.success(Unit)
            }
        }
        val repository = ArCoreSessionRepository(core)

        assertTrue(repository.cancelAgentJob("agent-7").isSuccess)
        assertEquals("agent-7", stopped)
    }

    // ─────────────────────────── 工作区 / 项目 ───────────────────────────

    @Test
    fun `observeWorkspaces maps AiCore projects and re-emits on change`() = runTest {
        val projectsFlow = MutableStateFlow(
            listOf(
                Project(id = "p1", name = "Alpha", directory = "/tmp/alpha", conversations = emptyList()),
            )
        )
        val core = object : AiCore by MockAiCore(UnconfinedTestDispatcher(testScheduler)) {
            override val projects: StateFlow<List<Project>> = projectsFlow.asStateFlow()
        }
        val repository = ArCoreSessionRepository(core)

        val first = repository.observeWorkspaces().first()

        assertEquals(listOf("Alpha"), first.map { it.name })
        assertEquals(listOf("/tmp/alpha"), first.map { it.path })
        // 项目流不携带沙盒数据：sandboxMode 保持数据类默认，不硬编造
        assertEquals("full", first[0].sandboxMode)
        assertEquals("main", first[0].branch)

        projectsFlow.value = projectsFlow.value +
            Project(id = "p2", name = "Beta", directory = "/tmp/beta", conversations = emptyList())
        assertEquals(listOf("Alpha", "Beta"), repository.observeWorkspaces().first().map { it.name })
    }

    @Test
    fun `createProject maps Project to ArWorkspaceItem with sandbox mode derived from settings`() = runTest {
        val core = object : AiCore by MockAiCore(UnconfinedTestDispatcher(testScheduler)) {
            override suspend fun getSandboxSettings(projectId: String): Result<SandboxSettings> =
                Result.success(SandboxSettings(mode = ExecutionPermissionMode.FULL_ACCESS))
        }
        val repository = ArCoreSessionRepository(core)

        val item = repository.createProject(
            CreateProjectInput(name = "Mederi UI", directory = "/tmp/mederi-ui")
        ).getOrThrow()

        assertEquals("Mederi UI", item.name)
        assertEquals("/tmp/mederi-ui", item.path)
        assertEquals("main", item.branch)
        assertEquals("full", item.sandboxMode)
        // Project 无会话级数据：model / reasoning 等保持 ArWorkspaceItem 数据类默认
        assertEquals("nex-n2.6", item.model)
        assertEquals("HIGH", item.reasoning)
        // id 来自真实 core（MockAiCore 的 proj_ 前缀），非 UI 自造
        assertTrue(item.id.startsWith("proj_"))
    }

    @Test
    fun `createProject uses the default sandbox mode when reading settings fails`() = runTest {
        val core = object : AiCore by MockAiCore(UnconfinedTestDispatcher(testScheduler)) {
            override suspend fun getSandboxSettings(projectId: String): Result<SandboxSettings> =
                Result.failure(IllegalStateException("sandbox settings unavailable"))
        }
        val repository = ArCoreSessionRepository(core)

        val item = repository.createProject(CreateProjectInput(name = "X", directory = "/tmp/x"))
            .getOrThrow()

        // 读取失败不掩盖创建成功，sandboxMode 回落数据类默认
        assertEquals("full", item.sandboxMode)
    }

    @Test
    fun `createProject propagates core failures`() = runTest {
        val core = object : AiCore by MockAiCore(UnconfinedTestDispatcher(testScheduler)) {
            override suspend fun createProject(input: CreateProjectInput): Result<Project> =
                Result.failure(IllegalStateException("directory not writable"))
        }
        val repository = ArCoreSessionRepository(core)

        val result = repository.createProject(CreateProjectInput(name = "X", directory = "/bad"))

        assertTrue(result.isFailure)
        assertEquals("directory not writable", result.exceptionOrNull()?.message)
    }

    // ─────────────────────────── 压缩阈值 ───────────────────────────

    @Test
    fun `compaction threshold observes core state and setter wraps Unit as success`() = runTest {
        val core = MockAiCore(UnconfinedTestDispatcher(testScheduler))
        val repository = ArCoreSessionRepository(core)

        assertEquals(70, repository.observeCompactionThresholdPercent().first())

        assertTrue(repository.setCompactionThresholdPercent(45).isSuccess)
        assertEquals(45, core.compactionThresholdPercent.value)
        assertEquals(45, repository.observeCompactionThresholdPercent().first())
    }

    // ─────────────────────────── 概览域冷流 ───────────────────────────

    @Test
    fun `observeMcpServers is a cold flow fetching once per subscription`() = runTest {
        var fetches = 0
        val core = object : AiCore by MockAiCore(UnconfinedTestDispatcher(testScheduler)) {
            override suspend fun listMcpServers(): Result<List<McpServerItem>> {
                fetches++
                return Result.success(
                    listOf(McpServerItem(name = "fs", enabled = true, toolCount = 12, summary = "文件系统"))
                )
            }
        }
        val repository = ArCoreRepository(core, FakePreferences())

        val first = repository.observeMcpServers().first()
        val second = repository.observeMcpServers().first()

        assertEquals(2, fetches)
        assertEquals(listOf("fs"), first.map { it.name })
        assertEquals(12, first[0].toolsCount)
        assertEquals("文件系统", first[0].summary)
        assertTrue(first[0].enabled)
        assertEquals(first, second)
    }

    @Test
    fun `observeSkills and observeSkillsRoot degrade to empty on fetch failure`() = runTest {
        val core = object : AiCore by MockAiCore(UnconfinedTestDispatcher(testScheduler)) {
            override suspend fun listSkills(): Result<List<SkillItem>> =
                Result.failure(IllegalStateException("skills unavailable"))

            override suspend fun getSkillsRoot(): Result<String> =
                Result.failure(IllegalStateException("no root"))
        }
        val repository = ArCoreRepository(core, FakePreferences())

        assertTrue(repository.observeSkills().first().isEmpty())
        assertEquals("", repository.observeSkillsRoot().first())
    }

    // ─────────────────────────── 组合入口 ───────────────────────────

    @Test
    fun `ArCoreRepository serves session and overview domains from AiCore, unconnected domains stay fake`() = runTest {
        val projectsFlow = MutableStateFlow(
            listOf(Project(id = "p1", name = "Alpha", directory = "/tmp/alpha", conversations = emptyList()))
        )
        val core = object : AiCore by MockAiCore(UnconfinedTestDispatcher(testScheduler)) {
            override val projects: StateFlow<List<Project>> = projectsFlow.asStateFlow()
            override suspend fun getUsageStatistics(): Result<UsageStatistics> =
                Result.failure(UnsupportedOperationException("Usage statistics unavailable"))
        }
        val repository = ArCoreRepository(core, FakePreferences())

        // 真域：工作区流来自 core 项目流（不再是 Fake 演示数据），阈值来自 core
        assertEquals(listOf("Alpha"), repository.observeWorkspaces().first().map { it.name })
        assertEquals(70, repository.observeCompactionThresholdPercent().first())
        // 真域：core 失败原样透传（不伪装成功）
        assertTrue(repository.getUsageStatistics().isFailure)
        assertEquals("Usage statistics unavailable", repository.getUsageStatistics().exceptionOrNull()?.message)

        // 助理域已切真：core 未覆写 observeAssistantConversations → 默认空流（宿主不支持助理会话）
        assertTrue(repository.observeAssistantSessions().first().isEmpty())
        // createSession(ASSISTANT_*) 已路由到 createAssistantConversation：MockAiCore 默认 failure（切真后不再回落 Fake）
        val assistantSession = repository.createSession(null, "演示旁聊", ArSessionType.ASSISTANT_SIDE)
        assertTrue(assistantSession.isFailure)
        assertTrue(assistantSession.exceptionOrNull() is UnsupportedOperationException)
    }

    // ─────────────────────────── 会话列表 / 创建 / 观察流 ───────────────────────────

    @Test
    fun `observeWorkSessions projects project conversations from core and is empty for unknown workspace`() = runTest {
        val core = MockAiCore(UnconfinedTestDispatcher(testScheduler))
        val repository = ArCoreSessionRepository(core)
        val project = core.createProject(CreateProjectInput(name = "P", directory = "/tmp/p")).getOrThrow()

        assertTrue(repository.observeWorkSessions(project.id).first().isEmpty())

        core.createConversation(project.id, null).getOrThrow()
        val sessions = repository.observeWorkSessions(project.id).first()
        assertEquals(1, sessions.size)
        assertEquals("Untitled", sessions[0].title)
        // core 新建会话默认 Idle → 非运行中（isRunning 按 status 投影）
        assertFalse(sessions[0].isRunning)
        assertEquals("空闲", sessions[0].statusText)

        // core 改名 → 列表流随之重发新标题
        core.renameConversation(sessions[0].id, "任务 A").getOrThrow()
        assertEquals(listOf("任务 A"), repository.observeWorkSessions(project.id).first().map { it.title })

        assertTrue(repository.observeWorkSessions("no-such-project").first().isEmpty())
    }

    @Test
    fun `createSession WORK creates the core conversation without writing the title via rename`() = runTest {
        val renames = mutableListOf<Pair<String, String>>()
        val core = object : AiCore by MockAiCore(UnconfinedTestDispatcher(testScheduler)) {
            override suspend fun renameConversation(conversationId: String, title: String): Result<Unit> {
                renames += conversationId to title
                return Result.success(Unit)
            }
        }
        val repository = ArCoreSessionRepository(core)
        val project = core.createProject(CreateProjectInput(name = "P", directory = "/tmp/p")).getOrThrow()

        val item = repository.createSession(project.id, "我的任务", ArSessionType.WORK).getOrThrow()

        // core 已真实创建会话（快照可读），标题保持 core 默认——SessionTitleService 才能触发自动命名
        assertTrue(core.getSnapshot(item.id).isSuccess)
        assertEquals(emptyList<Pair<String, String>>(), renames)
        assertEquals("Untitled", item.title)
        assertEquals(project.id, item.projectId)
        assertEquals(ArSessionType.WORK, item.type)
    }

    @Test
    fun `createSession rejects non WORK types and missing workspace`() = runTest {
        val repository = ArCoreSessionRepository(MockAiCore(UnconfinedTestDispatcher(testScheduler)))

        val assistant = repository.createSession("p1", "旁聊", ArSessionType.ASSISTANT_MAIN)
        assertTrue(assistant.isFailure)
        assertTrue(assistant.exceptionOrNull() is UnsupportedOperationException)

        val noWorkspace = repository.createSession(null, "任务", ArSessionType.WORK)
        assertTrue(noWorkspace.isFailure)
        assertTrue(noWorkspace.exceptionOrNull() is IllegalArgumentException)
    }

    @Test
    fun loadTurnDiffs_passesThroughContract() = runTest {
        data class Call(val conversationId: String, val messageId: String?)
        var received: Call? = null
        val diffs = listOf(
            FileDiff(filePath = "src/a.kt", before = "old-a", after = "new-a", additions = 2, deletions = 1),
            FileDiff(filePath = "src/b.kt", before = "old-b", after = "new-b", additions = 1, deletions = 0),
        )
        val core = object : AiCore by MockAiCore(UnconfinedTestDispatcher(testScheduler)) {
            override suspend fun getFileDiffs(conversationId: String, messageId: String?): Result<List<FileDiff>> {
                received = Call(conversationId, messageId)
                return Result.success(diffs)
            }
        }
        val repository = ArCoreSessionRepository(core)

        val result = repository.loadTurnDiffs("s1", "m1")

        assertTrue(result.isSuccess)
        assertEquals(diffs, result.getOrThrow())
        assertEquals(Call("s1", "m1"), received)
        // null messageId（全会话范围）也原样透传
        repository.loadTurnDiffs("s1", null)
        assertEquals(Call("s1", null), received)
    }

    @Test
    fun beforeAfterComputesRenderableDiff() = runTest {
        val diff = MyersDiffAlgorithm.computeDiff("a\nb", "a\nc", filePath = "t.kt")
        val lines = diff.hunks.flatMap { it.lines }
        assertTrue(lines.isNotEmpty(), "hunks must not be empty for changed texts")
        assertTrue(lines.any { it is DiffLine.Added && it.content == "c" }, "must contain added line 'c'")
        assertTrue(lines.any { it is DiffLine.Deleted && it.content == "b" }, "must contain deleted line 'b'")
        // language 由 filePath 推断（渲染链不再需要 detectLanguage 两步）
        assertEquals("kotlin", diff.language)
    }

    @Test
    fun observeAssistantConversations_pinsMainChatFirst() = runTest {
        val now = 1_700_000_000_000L
        fun conversation(id: String, title: String, updatedAt: Long, sessionType: String?) = Conversation(
            id = id,
            projectId = "assistant",
            title = title,
            status = ConversationStatus.Idle,
            createdAt = now - 86_400_000L,
            updatedAt = updatedAt,
            sessionType = sessionType,
        )
        val core = object : AiCore by MockAiCore(UnconfinedTestDispatcher(testScheduler)) {
            // 旁聊乱序 + 主聊不在首位 → 投影后主聊应置顶，旁聊按 updatedAt 倒序
            override fun observeAssistantConversations(): Flow<List<Conversation>> = flowOf(
                listOf(
                    conversation("side-new", "旁聊新", now - 60_000L, "ASSISTANT_SIDE"),
                    conversation("main", "主要聊天", now - 3_600_000L, "ASSISTANT_MAIN"),
                    conversation("side-old", "旁聊旧", now - 7_200_000L, "ASSISTANT_SIDE"),
                )
            )
        }
        val repository = ArCoreSessionRepository(core)

        val sessions = repository.observeAssistantSessions().first()

        assertEquals(listOf("主要聊天", "旁聊新", "旁聊旧"), sessions.map { it.title })
        assertEquals(
            listOf(ArSessionType.ASSISTANT_MAIN, ArSessionType.ASSISTANT_SIDE, ArSessionType.ASSISTANT_SIDE),
            sessions.map { it.type },
        )
    }

    @Test
    fun `ensureMainAssistantSession returns the existing main chat or fails on the core outcome`() = runTest {
        // core 已提供主聊：直接返回该会话（不再重复创建）
        val existing = Conversation(
            id = "main", projectId = "assistant", title = "主要聊天",
            status = ConversationStatus.Idle,
            createdAt = 0L, updatedAt = 0L, sessionType = "ASSISTANT_MAIN",
        )
        val coreWithMain = object : AiCore by MockAiCore(UnconfinedTestDispatcher(testScheduler)) {
            override suspend fun ensureMainAssistantConversation(): Result<Conversation> = Result.success(existing)
        }
        assertEquals("main", ArCoreSessionRepository(coreWithMain).ensureMainAssistantSession().getOrThrow().id)

        // core 拒绝（如宿主不支持）：失败原样透传（不伪装成功）
        val coreRejecting = MockAiCore(UnconfinedTestDispatcher(testScheduler))
        val result = ArCoreSessionRepository(coreRejecting).ensureMainAssistantSession()
        assertTrue(result.isFailure)
    }

    @Test
    fun `observeMessages completes quietly for a missing conversation and emits for an existing one`() = runTest {
        val core = MockAiCore(UnconfinedTestDispatcher(testScheduler))
        val repository = ArCoreSessionRepository(core)

        // 不存在的会话：core 空流 → 订阅正常结束、不抛异常
        var emissions = 0
        repository.observeMessages("nope").collect { emissions++ }
        assertEquals(0, emissions)

        val conversation = core.createConversation("p1", null).getOrThrow()
        val emitted = mutableListOf<List<ArMessageItem>>()
        repository.observeMessages(conversation.id).take(1).collect { emitted += it }
        assertEquals(1, emitted.size)
        assertTrue(emitted[0].isEmpty())
    }

    @Test
    fun conversationFlow_silentlyTerminatesOnWrappedNotFound() = runTest {
        // 真 core JVM 侧：mederiCall 把 "Session not found" 包成 MederiNotFoundException
        // （与旧裸 NoSuchElementException 类型不同，按类型 catch 会漏掉 → 曾炸 UI）。
        // 静默终止 = 流零发射正常结束，collect 不抛（empty-state 契约）。
        val core = object : AiCore by MockAiCore(UnconfinedTestDispatcher(testScheduler)) {
            override fun observeConversation(conversationId: String): Flow<ConversationSnapshot> = flow {
                throw MederiNotFoundException("Session not found: $conversationId")
            }
        }
        var emissions = 0
        ArCoreSessionRepository(core).observeMessages("main_chat").collect { emissions++ }
        assertEquals(0, emissions)

        // 遥控端形态：ServerAiCore check() 对非 2xx 抛 RuntimeException("[404] ...") → 同样静默终止
        val remote = object : AiCore by MockAiCore(UnconfinedTestDispatcher(testScheduler)) {
            override fun observeConversation(conversationId: String): Flow<ConversationSnapshot> = flow {
                throw RuntimeException("[404] Session not found: $conversationId")
            }
        }
        var remoteEmissions = 0
        ArCoreSessionRepository(remote).observeMessages("main_chat").collect { remoteEmissions++ }
        assertEquals(0, remoteEmissions)

        // 对照组：非「会话不存在」异常仍向上抛，不吞错
        val broken = object : AiCore by MockAiCore(UnconfinedTestDispatcher(testScheduler)) {
            override fun observeConversation(conversationId: String): Flow<ConversationSnapshot> = flow {
                throw IllegalArgumentException("bad conversation id")
            }
        }
        assertFailsWith<IllegalArgumentException> {
            ArCoreSessionRepository(broken).observeMessages("main_chat").collect { }
        }
    }

    @Test
    fun `sharedConversationFlowSubscribesUpstreamOnce`() = runTest {
        // 同会话的 4 条观察流（messages / run / agentJobs / overview）共享一条 observeConversation
        // 上游：全量历史快照只建一次，而非每个观察者各读一遍（打开历史会话卡点的修复验证）。
        val mock = MockAiCore(UnconfinedTestDispatcher(testScheduler))
        var observeCalls = 0
        val core = object : AiCore by mock {
            override fun observeConversation(conversationId: String): Flow<ConversationSnapshot> {
                observeCalls++
                return mock.observeConversation(conversationId)
            }
        }
        val conversation = mock.createConversation("p1", null).getOrThrow()
        // backgroundScope：runTest 子作用域（测试调度器，测试结束自动 cancel），驱动共享流
        val repository = ArCoreSessionRepository(core, backgroundScope)

        // 4 个观察者依次订阅（WhileSubscribed 5s 窗口内虚拟时间未推进，上游不会中途停止）
        val messages = repository.observeMessages(conversation.id).first()
        repository.observeConversationRun(conversation.id).first()
        repository.observeAgentJobs(conversation.id).first()
        repository.observeSessionOverview(conversation.id).first()

        // 投影内容不变（共享对投影透明）：新建会话空消息时间线
        assertTrue(messages.isEmpty())
        // 关键断言：上游只建一次（未共享时此处会是 4）
        assertEquals(1, observeCalls)
    }

    @Test
    fun `overview cold requery gate bounds raw and bg requeries during 100 streaming deltas`() = runTest {
        // 回归钉（ac6 / queries-bounded）：旧实现每次快照发射（每 delta）都全量重查
        // listRawMessages（含每条消息 payload JSON 解析）+ listBackgroundTasks；
        // 新门禁：只在 初始 / messages.size 变化 / 相关事件（debounce 合并）时重查。
        var rawCalls = 0
        var bgCalls = 0
        val conversation = Conversation(
            id = "conv-overview-gate", projectId = "p1", title = "gate",
            status = ConversationStatus.Idle, createdAt = 0L, updatedAt = 0L,
        )
        fun snapshot(messageCount: Int) = ConversationSnapshot(
            conversation = conversation,
            messages = List(messageCount) { i ->
                ChatMessage(
                    id = "m$i", conversationId = conversation.id, role = ChatRole.Assistant,
                    blocks = emptyList(), createdAt = i.toLong(), completedAt = null,
                    parentMessageId = null, model = null, agent = null,
                )
            },
            tokenUsage = TokenUsage(), cost = CostSummary(),
        )
        val snapshots = MutableSharedFlow<ConversationSnapshot>(replay = 1, extraBufferCapacity = 256)
        val events = MutableSharedFlow<CoreEvent>(extraBufferCapacity = 256)
        val core = object : AiCore by MockAiCore(UnconfinedTestDispatcher(testScheduler)) {
            override fun observeConversation(conversationId: String): Flow<ConversationSnapshot> = snapshots
            override fun events(): Flow<CoreEvent> = events
            override suspend fun listRawMessages(conversationId: String): Result<List<RawMessageDto>> {
                rawCalls++
                return Result.success(emptyList())
            }
            override suspend fun listBackgroundTasks(sessionId: String): Result<List<BackgroundTaskInfo>> {
                bgCalls++
                return Result.success(emptyList())
            }
        }
        val repository = ArCoreSessionRepository(core, backgroundScope)

        var emissions = 0
        val collectJob = launch(UnconfinedTestDispatcher(testScheduler)) {
            repository.observeSessionOverview(conversation.id).collect { emissions++ }
        }
        // 共享流启动/订阅链需调度器 tick 落地（runTest 体在 unconfined 上，delay(0) 不排空队列；
        // runCurrent 跑尽当前虚拟时间全部任务，直到 fake 上游订阅建立）
        repeat(10) {
            testScheduler.runCurrent()
            if (snapshots.subscriptionCount.value >= 1) return@repeat
        }
        assertTrue(snapshots.subscriptionCount.value >= 1, "共享上游未在有限 tick 内订阅 fake 快照流")

        // 100 个流式 delta：每 delta 触发一次快照发射，但 messages.size 恒定（冷数据不变）
        for (i in 1..100) {
            snapshots.emit(snapshot(1))
            testScheduler.runCurrent()
        }
        assertTrue(rawCalls <= 3, "expected listRawMessages <= 3 during 100 deltas, actual $rawCalls")
        assertEquals(1, rawCalls, "只有初始重查；delta 不应触发重查")
        assertEquals(rawCalls, bgCalls)
        assertTrue(emissions >= 100, "expected >= 100 overview emissions, actual $emissions")

        // 终态：MESSAGE_COMPLETED + messages.size +1（新消息落库）→ 重查必须发生
        val before = rawCalls
        events.emit(CoreEvent(CoreEventType.MESSAGE_COMPLETED, conversation.id))
        snapshots.emit(snapshot(2))
        delay(300) // 跨过 debounce(250ms) 窗口（runTest 虚拟时间）
        assertTrue(rawCalls > before, "expected cold-data requery after MESSAGE_COMPLETED + size change, rawCalls=$rawCalls")
        assertTrue(emissions > 100, "重查后应补发至少一帧 overview")

        collectJob.cancel()
    }

    // ─────────────────────────── 回滚发送 / 压缩 / 反馈下沉 ───────────────────────────

    @Test
    fun `rollbackAndSend skips send when rollback fails`() = runTest {
        val calls = mutableListOf<String>()
        val core = object : AiCore by MockAiCore(UnconfinedTestDispatcher(testScheduler)) {
            override suspend fun rollbackToMessage(conversationId: String, messageId: String): Result<Unit> {
                calls += "rollback($conversationId,$messageId)"
                return Result.failure(IllegalStateException("rollback rejected"))
            }

            override suspend fun sendMessage(conversationId: String, input: ChatPromptInput): Result<Unit> {
                calls += "send($conversationId,${input.text})"
                return Result.success(Unit)
            }
        }
        val repository = ArCoreSessionRepository(core)
        val input = ChatPromptInput(text = "重发", model = null, agent = null, thinkingLevel = null)

        val result = repository.rollbackAndSend("c1", "m1", input)

        assertTrue(result.isFailure)
        assertEquals("rollback rejected", result.exceptionOrNull()?.message)
        // rollback 失败即中止：sendMessage 未被调用，失败原样透传
        assertEquals(listOf("rollback(c1,m1)"), calls)
    }

    @Test
    fun `rollbackAndSend forwards send after successful rollback`() = runTest {
        var sent = 0
        val core = object : AiCore by MockAiCore(UnconfinedTestDispatcher(testScheduler)) {
            override suspend fun rollbackToMessage(conversationId: String, messageId: String): Result<Unit> =
                Result.success(Unit)

            override suspend fun sendMessage(conversationId: String, input: ChatPromptInput): Result<Unit> {
                sent++
                return Result.success(Unit)
            }
        }
        val repository = ArCoreSessionRepository(core)

        val result = repository.rollbackAndSend("c1", "m1", ChatPromptInput(text = "重发", model = null, agent = null, thinkingLevel = null))

        assertTrue(result.isSuccess)
        assertEquals(1, sent)
    }

    @Test
    fun `compressHistory converges a SKIPPED low_tokens event to SKIPPED_LOW_TOKENS`() = runTest {
        val compressCalls = mutableListOf<String>()
        val core = object : AiCore by MockAiCore(UnconfinedTestDispatcher(testScheduler)) {
            override fun events(): Flow<CoreEvent> = flow {
                emit(
                    CoreEvent(
                        type = CoreEventType.STATUS,
                        sessionId = "conv-x",
                        payload = mapOf("scope" to "compaction", "code" to "SKIPPED", "reason" to "low_tokens"),
                    )
                )
            }

            override suspend fun compressHistory(conversationId: String): Result<Unit> {
                compressCalls += conversationId
                return Result.success(Unit)
            }
        }
        val repository = ArCoreSessionRepository(core)

        val result = repository.compressHistory("conv-x")

        assertEquals(listOf("conv-x"), compressCalls)
        assertEquals(ArCompactionOutcome.SKIPPED_LOW_TOKENS, result.getOrThrow())
    }

    @Test
    fun `compressHistory converges a SKIPPED too_few event to SKIPPED_TOO_FEW`() = runTest {
        val core = object : AiCore by MockAiCore(UnconfinedTestDispatcher(testScheduler)) {
            override fun events(): Flow<CoreEvent> = flow {
                emit(
                    CoreEvent(
                        type = CoreEventType.STATUS,
                        sessionId = "conv-x",
                        payload = mapOf("scope" to "compaction", "code" to "SKIPPED", "reason" to "too_few"),
                    )
                )
            }

            override suspend fun compressHistory(conversationId: String): Result<Unit> = Result.success(Unit)
        }
        val repository = ArCoreSessionRepository(core)

        assertEquals(ArCompactionOutcome.SKIPPED_TOO_FEW, repository.compressHistory("conv-x").getOrThrow())
    }

    @Test
    fun `dismissConversationFeedback suppresses the matching error in the run flow`() = runTest {
        val core = MockAiCore(UnconfinedTestDispatcher(testScheduler))
        val repository = ArCoreSessionRepository(core)
        val conversation = core.createConversation("p1", null).getOrThrow()
        core.injectSnapshot(
            conversation.id,
            ConversationSnapshot(
                conversation = conversation.copy(status = ConversationStatus.Error),
                messages = emptyList(),
                tokenUsage = TokenUsage(),
                cost = CostSummary(),
                errorMessage = "boom",
                errorId = "e1",
                errorDiagnostic = "诊断详情",
                errorIsStreamInterrupted = true,
            ),
        )

        val run = repository.observeConversationRun(conversation.id).first()
        assertFalse(run.isRunning)
        assertEquals("e1", run.feedback?.id)
        assertEquals("boom", run.feedback?.summary)
        assertEquals("诊断详情", run.feedback?.diagnostic)
        assertTrue(run.feedback?.isStreamInterrupted == true)

        assertTrue(repository.dismissConversationFeedback(conversation.id, "e1").isSuccess)

        // 记录后 run 流不再出该 feedback
        val after = repository.observeConversationRun(conversation.id).first()
        assertTrue(after.feedback == null)
    }

    // ─────────────────────────── 测试夹具 ───────────────────────────

    @Test
    fun `observeAllWorkSessions merges all project conversations sorted by updatedAt desc with project names`() = runTest {
        val now = 1_700_000_000_000L
        fun conversation(id: String, projectId: String, title: String, updatedAt: Long) = Conversation(
            id = id,
            projectId = projectId,
            title = title,
            status = ConversationStatus.Idle,
            createdAt = now - 86_400_000L,
            updatedAt = updatedAt,
        )
        val projectsFlow = MutableStateFlow(
            listOf(
                Project(
                    id = "p1", name = "Alpha", directory = "/tmp/alpha",
                    // A1（2 小时前）/ A2（30 分钟前）
                    conversations = listOf(
                        conversation("c1", "p1", "A1", now - 2L * 3_600_000L),
                        conversation("c2", "p1", "A2", now - 30L * 60_000L),
                    ),
                ),
                Project(
                    id = "p2", name = "Beta", directory = "/tmp/beta",
                    // B1（1 小时前）——毫秒值与 Alpha 会话交错
                    conversations = listOf(
                        conversation("c3", "p2", "B1", now - 3_600_000L),
                    ),
                ),
            )
        )
        val core = object : AiCore by MockAiCore(UnconfinedTestDispatcher(testScheduler)) {
            override val projects: StateFlow<List<Project>> = projectsFlow.asStateFlow()
        }
        val repository = ArCoreSessionRepository(core)

        val sessions = repository.observeAllWorkSessions().first()

        // 跨项目合并后按 updatedAt 毫秒倒序：A2（30min）> B1（1h）> A1（2h）
        assertEquals(listOf("A2", "B1", "A1"), sessions.map { it.title })
        // projectName 来自所属项目名
        assertEquals(listOf("Alpha", "Beta", "Alpha"), sessions.map { it.projectName })
        // updatedAtMillis 直传 core epoch（跨项目排序依据）
        assertEquals(listOf(now - 30L * 60_000L, now - 3_600_000L, now - 2L * 3_600_000L), sessions.map { it.updatedAtMillis })

        // 项目流更新（新增会话）→ 合并流随之重发，且最新会话排到最前
        val p2 = projectsFlow.value.first { it.id == "p2" }
        projectsFlow.value = projectsFlow.value.map { project ->
            if (project.id != "p2") project else {
                project.copy(conversations = project.conversations + conversation("c4", "p2", "B2", now))
            }
        }
        val after = repository.observeAllWorkSessions().first()
        assertEquals(listOf("B2", "A2", "B1", "A1"), after.map { it.title })
        assertEquals("Beta", after.first { it.id == "c4" }.projectName)
    }

    @Test
    fun `preferences source exposes lastProjectId state and writes through setLastProjectId`() = runTest {
        val prefs = FakePreferences()

        assertNull(prefs.lastProjectId.value)

        prefs.setLastProjectId("p-42")
        assertEquals("p-42", prefs.lastProjectId.value)

        prefs.setLastProjectId(null)
        assertNull(prefs.lastProjectId.value)
    }

    // ─────────────────────────── 测试夹具 ───────────────────────────

    /** 内存版设备级偏好源（ArCoreRepository 构造需要；lastProjectId 读写落内存 StateFlow）。 */
    private class FakePreferences : ArAppPreferencesSource {
        override val theme: StateFlow<ArThemeMode> = MutableStateFlow(ArThemeMode.DARK).asStateFlow()
        override val language: StateFlow<String> = MutableStateFlow("").asStateFlow()
        override val reducedMotion: StateFlow<Boolean> = MutableStateFlow(false).asStateFlow()
        private val _lastProjectId = MutableStateFlow<String?>(null)
        override val lastProjectId: StateFlow<String?> = _lastProjectId.asStateFlow()
        override suspend fun setTheme(theme: ArThemeMode) {}
        override suspend fun setLanguage(language: String) {}
        override suspend fun setReducedMotion(enabled: Boolean) {}
        override suspend fun setLastProjectId(projectId: String?) {
            _lastProjectId.value = projectId
        }
    }
}
