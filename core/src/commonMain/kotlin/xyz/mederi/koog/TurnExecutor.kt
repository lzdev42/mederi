package xyz.mederi.infrastructure.koog

import ai.koog.agents.chatMemory.feature.ChatHistoryProvider
import ai.koog.agents.chatMemory.feature.ChatMemory
import ai.koog.agents.chatMemory.feature.ChatMemoryPreProcessor
import ai.koog.prompt.message.RequestMetaInfo
import ai.koog.utils.time.KoogClock
import ai.koog.agents.core.agent.AIAgent
import ai.koog.agents.core.agent.config.AIAgentConfig
import ai.koog.agents.core.tools.ToolRegistry
import ai.koog.agents.ext.agent.HistoryCompressionConfig
import ai.koog.agents.features.eventHandler.feature.EventHandler
import ai.koog.prompt.dsl.prompt
import ai.koog.prompt.executor.model.PromptExecutor
import ai.koog.prompt.executor.model.PromptExecutorBuilder
import ai.koog.prompt.streaming.IncompleteStreamException
import ai.koog.prompt.streaming.StreamFrame
import ai.koog.serialization.kotlinx.toKotlinxJsonElement
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.Serializable
import xyz.mederi.api.AgentConfig
import xyz.mederi.api.SendMessageRequest
import xyz.mederi.api.exception.MederiWorkspaceException
import xyz.mederi.artifact.ArtifactMaterializer
import xyz.mederi.config.MederiIdentity
import xyz.mederi.config.MederiPaths
import xyz.mederi.debug.DebugLog
import xyz.mederi.debug.ErrorCollector
import xyz.mederi.debug.ErrorContext
import xyz.mederi.debug.ErrorSeverity
import xyz.mederi.debug.StreamCloseDiagnostics
import xyz.mederi.debug.StreamTimingLog
import xyz.mederi.debug.StreamTrace
import xyz.mederi.mcp.engine.McpConnector
import xyz.mederi.provider.infrastructure.koog.retry.RetryableLLMClient
import xyz.mederi.provider.infrastructure.koog.retry.resolveProviderRetrySettings
import xyz.mederi.provider.infrastructure.koog.sanitize.MederiOpenAILLMClient
import xyz.mederi.tools.contextUsedTokens
import xyz.mederi.domain.model.AIModel
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.domain.model.EventType
import xyz.mederi.domain.model.MederiEvent
import xyz.mederi.domain.model.Message
import xyz.mederi.domain.model.MessagePart
import xyz.mederi.domain.model.MessageRole
import xyz.mederi.domain.model.MessageStatus
import xyz.mederi.domain.model.PendingWorkspaceInput
import xyz.mederi.domain.model.Session
import xyz.mederi.domain.model.SessionStatus
import xyz.mederi.domain.model.SessionType
import xyz.mederi.domain.model.SubagentRole
import xyz.mederi.question.PendingQuestion
import xyz.mederi.koog.MANUAL_KEEP_LAST_MESSAGES
import xyz.mederi.koog.autoRecentKeepRatio
import xyz.mederi.koog.manualCompactionSkipReason
import xyz.mederi.project.ProjectManager
import xyz.mederi.prompt.EnvironmentInfoProvider
import xyz.mederi.prompt.SystemPrompts
import xyz.mederi.provider.API_KEY_ROTATION_ID
import xyz.mederi.provider.ApiKeyResolver
import xyz.mederi.provider.ProviderManager
import xyz.mederi.provider.domain.model.ProviderType
import xyz.mederi.provider.domain.model.ReasoningLevel
import xyz.mederi.provider.infrastructure.koog.KoogClientFactory
import xyz.mederi.provider.infrastructure.koog.KoogModelBuilder
import xyz.mederi.provider.infrastructure.koog.KoogParamsBuilder
import xyz.mederi.store.DiffStore
import xyz.mederi.tools.diff.FileDiffSummary
import xyz.mederi.tools.diff.TurnDiffSummary
import xyz.mederi.tools.diff.countChanges
import xyz.mederi.store.HistoryStore
import xyz.mederi.store.InMemoryModelRequestStore
import xyz.mederi.store.ModelRequestStore
import xyz.mederi.store.SessionStore
import xyz.mederi.skills.SkillManager
import xyz.mederi.tools.CustomToolRegistry
import xyz.mederi.tools.AgentTools
import xyz.mederi.tools.McpLazyTools
import xyz.mederi.tools.ToolFactory
import xyz.mederi.tools.diff.TurnDiffTracker
import xyz.mederi.tools.subagent.SubagentConfigManager
import xyz.mederi.tools.subagent.SubagentManager
import xyz.mederi.tools.subagent.SubagentProgressBatch
import xyz.mederi.tools.subagent.SubagentRunnerImpl
import xyz.mederi.workspace.WorkspaceErrorCode
import java.net.URI
import java.net.URISyntaxException
import java.time.Instant
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * 工具参数/结果序列化器（AIAgentConfig 用）。
 *
 * Koog JVM 的 AIAgentConfigBuilder 默认 JacksonSerializer()——裸 ObjectMapper 没注册
 * KotlinModule，无法反序列化 Kotlin data class（症状："no Creators, like default
 * constructor, exist"，所有带嵌套参数的工具调用必炸，如 write_plan）。
 * 显式换 KotlinxSerializer：与工具 Args 的 kotlinx @Serializable 同源，且
 * ignoreUnknownKeys=true / explicitNulls=false 对 LLM 生成的参数宽容
 * （多传字段忽略、缺省字段落到默认值）。
 *
 * 不开 coerceInputValues：非法枚举字面量、null 传给非可空字段必须抛 kotlinx
 * SerializationException，由 Koog GenericAgentEnvironment 把原始错误回喂模型自纠——
 * 静默回退字段默认值会让模型永远不知道自己错了。
 */
internal val mederiToolSerializer = ai.koog.serialization.kotlinx.KotlinxSerializer(
    kotlinx.serialization.json.Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }
)

/** 跨轮收答案时只需读取旧 ask_user 入参的 question id，容忍新字段缺失。 */
@Serializable
private data class StoredAskUserArgs(val questions: List<StoredAskUserQuestion> = emptyList())

@Serializable
private data class StoredAskUserQuestion(val id: String = "")

/**
 * 已激活 skill 名与启用名单求交；[enabledSkillNames] 为 null 表示 skills 管理器不可用，
 * 此时原样返回（保持既有行为，不让引擎因管理器缺失丢失已激活正文）。
 */
internal fun enabledActiveSkills(
    activeSkills: List<String>,
    enabledSkillNames: Set<String>?,
): List<String> = if (enabledSkillNames == null) {
    activeSkills
} else {
    activeSkills.filter { it in enabledSkillNames }
}

/**
 * Turn 执行器。
 *
 * 每次 sendMessage 创建一个 Koog AIAgent，跑完销毁。
 * Session 只记录 agentMode 和用户最后一次选择的 aiModel / reasoningLevel。
 * 系统提示词由 agentMode 通过 [SystemPrompts.build] 现算。
 *
 * 使用 AIAgent 的 EventHandler 拦截 LLM 流式输出帧，通过 eventBus 发送 MESSAGE_DELTA。
 * 对话历史通过 ChatMemory + HistoryStoreChatHistoryProvider 按 sessionId 管理。
 * AIAgent 本身无会话状态，跑完即销毁。
 *
 * @param sessionStore Session 存储。
 * @param historyStore 对话历史存储。
 * @param eventBus 事件总线。
 * @param providerManager 供应商管理器。
 * @param projectManager 项目管理器。
 */
class TurnExecutor(
    private val sessionStore: SessionStore,
    private val historyStore: HistoryStore,
    private val eventBus: MutableSharedFlow<MederiEvent>,
    private val providerManager: ProviderManager,
    private val projectManager: ProjectManager,
    private val sandboxManager: xyz.mederi.tools.sandbox.SandboxManager = xyz.mederi.tools.sandbox.SandboxManager(eventBus = eventBus),
    private val approvalConversationId: String? = null,
    private val diffStore: DiffStore? = null,
    /** 需求看板 Manager（项目级，可空；null = kanban_tool 不注册 + 无看板尾部注入）。 */
    private val requirementManager: xyz.mederi.kanban.RequirementManager? = null,
    private val mcpConnector: McpConnector? = null,
    private val skills: SkillManager? = null,
    private val scope: CoroutineScope = CoroutineScope(
        Dispatchers.IO + SupervisorJob() +
        CoroutineExceptionHandler { _, error ->
            DebugLog.error("TurnExec", "Uncaught background error: ${error.message}", error)
        }
    ),
    /** 执行器子代理的文件写入回调（SubagentRunnerImpl 挂，收集 touched files）。 */
    private val onFileTouched: ((String) -> Unit)? = null,
    /**
     * turn 结束时回传本 turn 的 [xyz.mederi.tools.diff.TurnDiff]（buildDiff 之后调用）。
     * SubagentRunnerImpl 挂此回调，把子代理 turn 的文件改动经 ParentDiffRegistry
     * 合并进父会话当前活跃 turn 的 tracker——修复"turn 改动摘要不含子代理改动"。
     */
    private val onTurnDiff: ((xyz.mederi.tools.diff.TurnDiff) -> Unit)? = null,
    private val subagentConfigManager: SubagentConfigManager? = null,
    private val compactionThresholdPercent: () -> Int = { 20 },
    /**
     * 宿主可注入每项浏览器任务的报告与配方目录。
     */
    private val browserRuntimeProvider: (suspend () -> xyz.mederi.browser.BrowserRuntimeDirs?)? = null,
    private val workspaceResolver: xyz.mederi.workspace.ExecutionWorkspaceResolver? = null,
    private val inheritedWorkspace: xyz.mederi.workspace.ExecutionWorkspace? = null,
    /** LLM 传输实现可注入；运行时调度与测试共用同一真实 Koog 工具循环。 */
    private val llmClientFactory: (xyz.mederi.provider.domain.model.Provider, String) -> ai.koog.prompt.executor.clients.LLMClient = KoogClientFactory::create,
    /** RF-02：会话级工作区准备回调（WorkspaceManager::prepareSessionWorkspace）。resolve 命中非 READY 的 REQUESTED 工作区时，先准备再执行模型工具。 */
    private val workspacePreparer: (suspend (String) -> Boolean)? = null,
    /** RF-07：工作区执行租约（WorkspaceManager.leaseManager 注入）。turn 全程持租约，归档/配额经
     * withManagementIntent 等待活跃执行归零后才快照——快照因此包含执行期间的 late writes，
     * 且租约持有期间不会删除 checkout。acquire 时若归档管理意图正在运行则抛 WORKSPACE_BUSY（正确语义，不抑制）。 */
    private val leaseManager: xyz.mederi.workspace.WorkspaceLeaseManager? = null,
    private val modelRequestStore: ModelRequestStore = InMemoryModelRequestStore(),
    private val usageOwnerSessionId: String? = null,
    private val usageEventBus: MutableSharedFlow<MederiEvent> = eventBus,
    /** 软件工作目录下的项目数据根（由 Mederi.create 从注册表注入）；计划落 projects/<projectId>/plans。 */
    private val projectsDir: java.io.File? = null,
    /** artifact 物化器（持久化模式由 Mederi.create 注入；纯内存/测试为 null，保持原行为）。 */
    private val artifactMaterializer: ArtifactMaterializer? = null,
    /** 影子仓库服务（生产装配单例注入；null = 不建仓/不提交，子代理保持 null 由父 turn 统一提交）。 */
    private val shadowRepoService: xyz.mederi.shadow.ShadowRepoService? = null,
    /** MCP 连接失败回调（装配层接 markUnavailable + 体检重置），透传每 turn 的 [McpLazyTools]。 */
    private val mcpOnConnectionFailure: suspend (String) -> Unit = {},
) {

    /**
     * API Key 统一解析器（唯一真理源）。记忆为进程级静态共享（见 ApiKeyResolver），
     * 故本实例与子代理 TurnExecutor / BrowserLLMHelper 等实例记忆互通。
     * 内部消息轮构造 SendMessageRequest 时用 [ApiKeyResolver.currentKeyId] 填当前选定 key。
     */
    private val apiKeyResolver = ApiKeyResolver(providerManager)

    /** 文档中心 Store：与计划共用 projects 数据根，懒创建 docs/<projectId> 子目录。 */
    private val projectDocStore = projectsDir?.let { xyz.mederi.doccenter.ProjectDocStore(it) }

    private val subagentRunner = SubagentRunnerImpl(
        sandboxManager = sandboxManager,
        providerManager = providerManager,
        projectManager = projectManager,
        mcpConnector = mcpConnector,
        mcpOnConnectionFailure = mcpOnConnectionFailure,
        skills = skills,
        compactionThresholdPercent = compactionThresholdPercent,  // 新增
        // RF-02：子代理继承同一 workspaceResolver，解析父会话绑定的 managed 工作区，
        // 在其实际 checkoutRoot 执行而非回退 project.directory。
        workspaceResolver = workspaceResolver,
        llmClientFactory = llmClientFactory,
        // RF-07：子代理 turn 同样持执行租约——归档的等待窗口覆盖父 turn 与全部活跃子代理。
        leaseManager = leaseManager,
        // 无持久化会话模式：子代理会话经装饰器路由内存（永不落 data.db），其余转发共享存储
        sessionStore = xyz.mederi.store.db.EphemeralSessionStore(sessionStore),
        historyStore = xyz.mederi.store.db.EphemeralHistoryStore(historyStore),
        modelRequestStore = modelRequestStore,
        usageEventBus = usageEventBus,
        usageOwnerSessionId = usageOwnerSessionId,
        projectsDir = projectsDir,
        artifactMaterializer = artifactMaterializer,
    )

    private val subagentManager = SubagentManager(
        subagentRunner = subagentRunner,
        scope = scope,
        // 生命周期事件总线：SUBAGENT_STARTED/COMPLETED/ERROR/STOPPED（UI 子代理面板消费）
        eventBus = eventBus,
        // 单会话并发上限（设置页 Agents 面板配置，默认 2）：每次 spawn 现读设置存储，改设置即时生效
        sessionMaxConcurrentProvider = subagentConfigManager?.let { cfg -> { sessionId -> cfg.getMaxConcurrentSubagents(sessionId) } }
    )

    // 后台任务管理（Command / Timer）：照搬 subagentManager 旁——挂在全局 scope 上，
    // 生命周期事件（BACKGROUND_TASK_STARTED/COMPLETED/ERROR/STOPPED）经 eventBus 发射，
    // 终态时本类组装 <event_message> 唤醒父 turn；abort/rollback 级联收割（stopAllForSession）。
    private val backgroundTaskManager = xyz.mederi.tools.background.BackgroundTaskManager(
        scope = scope,
        eventBus = eventBus
    )

    /** 事件消息等待队列（按 parentSessionId 分组）：子代理终态时暂存，父 turn 空闲时冲刷唤醒新 turn。 */
    private val pendingEventMessages = ConcurrentHashMap<String, MutableList<String>>()
    private val eventMessageLock = Mutex()
    // 子任务状态先变终态、事件稍后才到达；确认事件已入队前不可提前交付。
    private val observedSubagentTerminals = ConcurrentHashMap.newKeySet<String>()
    private val suppressedSubagentTerminals = ConcurrentHashMap.newKeySet<String>()

    private fun hasPendingSubagentWork(sessionId: String): Boolean =
        subagentManager.listForSession(sessionId).any { agent ->
            !agent.isDiscarded && agent.agentId !in suppressedSubagentTerminals &&
                (agent.status == SubagentManager.SubagentStatus.RUNNING || agent.agentId !in observedSubagentTerminals)
        } || !pendingEventMessages[sessionId].isNullOrEmpty()


    /** 引导消息等待队列（按 sessionId 分组）：用户在 turn 运行时插话，工具边界时注入 prompt。 */
    private val inputLocks = ConcurrentHashMap<String, Mutex>()
    private fun inputLockFor(sessionId: String): Mutex = inputLocks.computeIfAbsent(sessionId) { Mutex() }
    private val preparingWorkspaceInputs = ConcurrentHashMap.newKeySet<String>()
    private val activeTurnIds = ConcurrentHashMap<String, String>()
    /**
     * 会话当前工作轮次（activeTurnIds 存活期间）共用的文件变更追踪器。
     * 同一轮里的断流续写、子代理唤醒续跑会重跑 runTurn，必须继续累计此前的改动，
     * 否则最终交付消息上的 Diff 只含最后一段的改动、甚至为空。
     */
    private val turnDiffTrackers = ConcurrentHashMap<String, TurnDiffTracker>()

    /** 工作轮次真正结束（交付且无待续子代理 / 中止 / 异常收尾）时注销 diff 追踪，防止跨轮误归并。 */
    private fun clearTurnDiffTracking(sessionId: String) {
        turnDiffTrackers.remove(sessionId)
        xyz.mederi.tools.diff.ParentDiffRegistry.unregister(sessionId)
    }
    private data class WorkClock(val turnId: String, val startedAt: Long, val completedAt: Long? = null)
    private val workClocks = ConcurrentHashMap<String, WorkClock>()

    private val pendingSteerings = ConcurrentHashMap<String, java.util.concurrent.ConcurrentLinkedQueue<SteeringItem>>()

    /** 当前正在进行上下文压缩的会话集合（排他互斥，防止压缩被新轮次/事件抢占打断）。 */
    private val compactingSessions = ConcurrentHashMap.newKeySet<String>()

    fun isCompacting(sessionId: String): Boolean = compactingSessions.contains(sessionId)

    /** 断流或空交付的恢复信号；保留诊断，交由统一 Continue 循环消费恢复预算。 */
    private class TurnContinuationSignal(
        val errorPayload: Map<String, String>,
        cause: Throwable,
        val continueWithoutOutput: Boolean = false,
    ) : RuntimeException(cause)

    /** 模型响应数据非法：携带脱敏反馈与原始失败，交给外层循环注入反馈并有限重试。 */
    private class TurnModelDataSignal(
        val errorPayload: Map<String, String>,
        val feedback: String,
        val originalFailure: Throwable,
    ) : RuntimeException(originalFailure)

    companion object {
        /** 断流自动续写最大重试次数（主代理与子代理共享此唯一真理源）。 */
        private const val AUTO_CONTINUE_MAX_RETRIES = 1

        /** 模型响应数据非法自动重试次数（主代理与子代理共享）。 */
        private const val MODEL_RESPONSE_DATA_MAX_RETRIES = 1
    }

    init {
        // 监听系统事件总线：当子代理（或未来其他异步任务）产生终态事件时，组装 <event_message> 唤醒父 turn
        if (eventBus != null) {
            scope.launch {
                eventBus.collect { event ->
                    when (event.type) {
                        EventType.QUESTION_REQUESTED,
                        EventType.PLAN_APPROVAL_REQUESTED -> {
                            // 输入可能早于挂起到达，不能等用户再发一次才解除等待。
                            pendingSteerings[event.sessionId]?.peek()?.let { pending ->
                                scope.launch { sendMessage(event.sessionId, pending.request) }
                            }
                        }
                        EventType.SUBAGENT_COMPLETED,
                        EventType.SUBAGENT_ERROR,
                        EventType.SUBAGENT_STOPPED -> {
                            handleSubagentTerminalEvent(event)
                        }
                        EventType.BACKGROUND_TASK_COMPLETED,
                        EventType.BACKGROUND_TASK_ERROR -> {
                            handleBackgroundTaskTerminalEvent(event)
                        }
                        EventType.BROWSER_TASK_COMPLETED,
                        EventType.BROWSER_TASK_ERROR,
                        EventType.BROWSER_TASK_STOPPED -> {
                            handleBrowserTaskTerminalEvent(event)
                        }
                        // BACKGROUND_TASK_STOPPED 不唤醒 AI：用户手动停止任务后
                        // 通常想自己说话，无需 AI 被推过来。停止信息经
                        // EnvironmentInfoProvider 注入下轮 Runtime Environment 段，
                        // AI 在用户下次发消息时自然得知。
                        else -> { /* 其余事件暂不转化为 event_message */ }
                    }
                }
            }
        }
    }

    // 浏览器任务管理：持有 BrowserRegistry（各宿主注册浏览器，启动装配时填充）。
    // 主代理获得 browser 工具（仅当有浏览器注册时）；无浏览器时不注册工具、提示词不提及浏览器。
    private val browserTaskManager: xyz.mederi.browser.BrowserTaskService? =
        xyz.mederi.browser.BrowserTaskManager(
            providerManager = providerManager,
            scope = scope,
            eventBus = eventBus,
            subagentConfigManager = subagentConfigManager,
            runtimeProvider = browserRuntimeProvider
        )

    private val activeJobs = ConcurrentHashMap<String, kotlinx.coroutines.Job>()

    // AGENTS.md 加载器：指令链注入（每轮 turn）+ 子树懒发现（工具访问触发，经 ToolFactory 传入 registry）
    private val agentsFileLoader = xyz.mederi.project.AgentsFileLoader()

    // 会话级懒发现去重：sessionId → 已注入过的 AGENTS.md 绝对路径。v1 内存态，不持久化。
    private val agentsDiscovered = ConcurrentHashMap<String, MutableSet<String>>()

    private val questionRequesters = ConcurrentHashMap<String, xyz.mederi.question.QuestionRequester>()
    private val planApprovalRequesters = ConcurrentHashMap<String, xyz.mederi.plan.PlanApprovalRequester>()

    /**
     * 包装 [HistoryStoreChatHistoryProvider]，记录 turn 期间 [ChatHistoryProvider.store] 是否被调用。
     *
     * durable-first 后用户消息在 turn 启动前已由 [runTurn] 落库，
     * 此包装仅剩观测用途（日志判断回写时机）。
     */
    private class TrackingHistoryProvider(
        private val delegate: HistoryStoreChatHistoryProvider
    ) : ChatHistoryProvider {
        @Volatile
        var storeCalled = false
            private set

        override suspend fun load(conversationId: String): List<ai.koog.prompt.message.Message> =
            delegate.load(conversationId)

        override suspend fun store(conversationId: String, messages: List<ai.koog.prompt.message.Message>) {
            DebugLog.event("TurnExec", "ChatMemory.store: conversationId=$conversationId, messages=${messages.size}")
            delegate.store(conversationId, messages)
            storeCalled = true
        }
    }
    /**
     * 发送消息并触发 Agent 运行。
     *
     * durable-first：用户消息在 Agent 启动前先落库，乐观更新的
     * 持久化兜底——网络/模型失败时用户输入已在 HistoryStore，不会丢失。
     * ChatMemory 回写按内容指纹 reconcile，已落库的消息不会被重复追加。
     * AI 的回复文本/推理通过 [MESSAGE_DELTA] 事件流式输出，
     * 完成后通过 [MESSAGE_COMPLETED] 事件告知。调用方可通过 HistoryStore / listMessages 读取完整历史。
     */
    private class InteractionChanged : RuntimeException()

    /**
     * 唯一输入入口：接收与调度由 Core 决定，客户端无需判断是否正在运行。
     *
     * @param subagentActivePlan 子代理（[subagentRole] 非 null）的 `# Active Plan` 段内容（按角色填充，
     *   当前仅 EXECUTOR 非空；其余角色传 null 不添加内容）。主代理（[subagentRole] == null）忽略此参数，
     *   仍用 PlanStore/Todo 的活跃计划。
     */
    suspend fun sendMessage(
        sessionId: String,
        request: SendMessageRequest,
        subagentRole: SubagentRole? = null,
        subagentActivePlan: String? = null,
    ) {
        val stable = request.copy(messageId = request.messageId ?: "msg_${UUID.randomUUID()}")
        var continuingClock: WorkClock? = null
        while (true) {
            // 已消费的同 ID 重试不应解除正在等待的其他问题或审批。
            val history = historyStore.load(sessionId)
            if (history.any { it.id == stable.messageId && !it.pendingSteering }) return
            if (activeJobs[sessionId]?.isActive != true && history.any { it.pendingWorkspaceInput != null }) {
                throw MederiWorkspaceException(WorkspaceErrorCode.WORKSPACE_BUSY,
                    "Retry workspace preparation to continue the accepted message")
            }
            val waitingQuestion = questionRequesters[sessionId]?.hasPending() == true
            val waitingPlan = planApprovalRequesters[sessionId]?.hasPending() == true
            if (sessionId !in preparingWorkspaceInputs &&
                (waitingQuestion || waitingPlan || sandboxManager.pendingApprovals(sessionId).isNotEmpty())
            ) {
                continuingClock = continuingClock ?: workClocks[sessionId]?.takeIf { it.completedAt == null }
                if (waitingPlan) injectNeutralPlanToolResult(sessionId)
                if (waitingQuestion) injectAskUserDeclinedToolResult(sessionId)
                abortAndJoin(sessionId)
            }
            try {
                val inputLock = inputLockFor(sessionId)
                inputLock.withLock {
                    val existing = historyStore.load(sessionId).firstOrNull { it.id == stable.messageId }
                    if (existing != null && !existing.pendingSteering) return@withLock
                    val session = sessionStore.get(sessionId)
                        ?: throw NoSuchElementException("Session not found: $sessionId")
                    val waiting = questionRequesters[sessionId]?.hasPending() == true ||
                        planApprovalRequesters[sessionId]?.hasPending() == true ||
                        sandboxManager.pendingApprovals(sessionId).isNotEmpty()
                    if (waiting) throw InteractionChanged()
                    val running = activeJobs[sessionId]?.isActive == true || session.status == SessionStatus.RUNNING
                    if (running || compactingSessions.contains(sessionId)) {
                        if (existing != null) return@withLock
                        val message = buildUserMessage(sessionId, stable.parts).copy(
                            id = stable.messageId, pendingSteering = true, turnId = activeTurnIds[sessionId],
                            workStartedAt = workClocks[sessionId]?.startedAt
                        )
                        historyStore.append(sessionId, message)
                        pendingSteerings.computeIfAbsent(sessionId) { java.util.concurrent.ConcurrentLinkedQueue() }
                            .offer(SteeringItem(sessionId,
                                stable.parts.filterIsInstance<MessagePart.Text>().joinToString("\n") { it.text },
                                stable, System.currentTimeMillis(), stable.messageId, message.parts))
                        emit(sessionId, EventType.SESSION_UPDATED, payload = mapOf("inputAccepted" to "true"))
                        return@withLock
                    }
                    if (historyStore.load(sessionId).any { it.pendingWorkspaceInput != null }) {
                        throw MederiWorkspaceException(WorkspaceErrorCode.WORKSPACE_BUSY,
                            "Retry workspace preparation to continue the accepted message")
                    }
                    // 新输入中性解除挂起属于原工作，不能把墙钟起点重置成“再次发请求”。
                    continuingClock?.takeIf { activeTurnIds[sessionId] == null }?.let { clock ->
                        activeTurnIds[sessionId] = clock.turnId
                        workClocks[sessionId] = clock
                        historyStore.updateHistory(sessionId) { messages ->
                            messages.map { if (it.turnId == clock.turnId) it.copy(workCompletedAt = null) else it }
                        }
                    }
                    // 重启/异常后仍保留已接收的输入，下次工作一并读取。
                    historyStore.load(sessionId).filter { it.pendingSteering }.forEach { pending ->
                        historyStore.updateMessage(sessionId, pending.id!!) { it.copy(pendingSteering = false) }
                    }
                    pendingSteerings.remove(sessionId)
                    try {
                        sendMessageInternal(sessionId, inputLock, stable, subagentRole, subagentActivePlan = subagentActivePlan)
                    } catch (e: Throwable) {
                        if (e is InteractionChanged || e is kotlinx.coroutines.CancellationException) throw e
                        val record = ErrorCollector.collect(e, ErrorContext(phase = "send_message", sessionId = sessionId))
                        emit(sessionId, EventType.MESSAGE_ERROR, payload = record.toPayload())
                        // 准备失败只失败在执行阶段。发送已成功接纳，客户端不能恢复成待重发草稿。
                        if (historyStore.load(sessionId).none {
                                it.id == stable.messageId && it.pendingWorkspaceInput != null
                            }) throw e
                    }
                }
                return
            } catch (_: InteractionChanged) {
                // 挂起在检查与加锁之间发生：释放接收锁后解除，禁止持锁 join。
            }
        }
    }

    /** 准备重试成功后，以已接纳的消息启动一次 turn，重复成功回执不会重发。 */
    suspend fun resumeWorkspaceInput(sessionId: String, workspaceId: String) {
        val inputLock = inputLockFor(sessionId)
        inputLock.withLock {
            val message = historyStore.load(sessionId).firstOrNull {
                it.pendingWorkspaceInput?.workspaceId == workspaceId
            } ?: return@withLock
            if (activeJobs[sessionId]?.isActive == true) return@withLock
            val pending = checkNotNull(message.pendingWorkspaceInput)
            val session = sessionStore.get(sessionId)
                ?: throw NoSuchElementException("Session not found: $sessionId")
            if (session.workspaceId != pending.workspaceId) {
                throw MederiWorkspaceException(WorkspaceErrorCode.STALE_GENERATION,
                    "The conversation is no longer bound to the prepared workspace")
            }
            sendMessageInternal(sessionId, inputLock, SendMessageRequest(
                agentConfig = AgentConfig(pending.agentMode, pending.aiModel, pending.reasoningLevel),
                parts = message.parts,
                apiKeyId = pending.apiKeyId,
                messageId = checkNotNull(message.id),
            ), resumingWorkspaceInput = true)
        }
    }

    /** 兼容旧客户端；没有第二种发送/排队模式。 */
    suspend fun steerMessage(sessionId: String, request: SendMessageRequest) = sendMessage(sessionId, request)

    fun pollSteering(sessionId: String): SteeringItem? = pendingSteerings[sessionId]?.poll()

    private suspend fun consumeSteering(sessionId: String, item: SteeringItem) {
        item.messageId?.let { id ->
            historyStore.updateMessage(sessionId, id) { it.copy(pendingSteering = false) }
        }
        emit(sessionId, EventType.SESSION_UPDATED, payload = mapOf("inputAccepted" to "true"))
    }

    private fun checkTurnCanStart(session: Session) {
        val sessionId = session.id
        check(sessionId !in compactingSessions) {
            "Session $sessionId is currently compacting. Wait for it to complete or abort it first."
        }
        if (questionRequesters[sessionId]?.hasPending() == true || planApprovalRequesters[sessionId]?.hasPending() == true) {
            throw InteractionChanged()
        }
        check(activeJobs[sessionId]?.isActive != true) { "Session $sessionId has an active turn in progress." }
        check(session.status != SessionStatus.RUNNING) { "Session $sessionId is already running a turn." }
    }

    /** 调用者持有会话输入锁。启动的 job 捕获同一把锁用于收尾。 */
    private suspend fun sendMessageInternal(
        sessionId: String,
        inputLock: Mutex,
        request: SendMessageRequest,
        subagentRole: SubagentRole? = null,
        resumingWorkspaceInput: Boolean = false,
        hiddenFromUi: Boolean = false,
        /** 子代理 `# Active Plan` 段内容（按角色填充，仅 EXECUTOR 非空）；主代理忽略（用 PlanStore/Todo）。 */
        subagentActivePlan: String? = null,
    ) {
        val session = sessionStore.get(sessionId)
            ?: throw NoSuchElementException("Session not found: $sessionId")

        DebugLog.section("TurnExec", "TurnExecutor.sendMessageInternal")
        DebugLog.data("TurnExec", "sessionId", sessionId)
        DebugLog.data("TurnExec", "session.status", session.status)
        DebugLog.data("TurnExec", "session.agentMode", session.agentMode)
        DebugLog.data("TurnExec", "session.aiModel", "${session.aiModel?.id} (${session.aiModel?.name}), providerModelId=${session.aiModel?.providerModelId}")
        DebugLog.data("TurnExec", "session.reasoningLevel", session.reasoningLevel)

        checkTurnCanStart(session)

        val agentMode = request.agentConfig.agentMode
        // 唯一真理源 = 本次发送携带的 apiKeyId（null = 用该供应商默认 key）；本 turn 全链路继承
        val activeApiKeyId = request.apiKeyId
        val project = projectManager.get(session.projectId)
            ?: throw IllegalStateException("Project not found: ${session.projectId}")
        val execWs = inheritedWorkspace ?: try {
            workspaceResolver?.resolve(sessionId)
        } catch (e: MederiWorkspaceException) {
            val preparer = workspacePreparer
            val workspaceId = session.workspaceId
            val messageId = request.messageId
            if (resumingWorkspaceInput || e.code != WorkspaceErrorCode.WORKSPACE_BUSY ||
                preparer == null || workspaceId == null || messageId == null ||
                workspaceResolver?.isAwaitingPreparation(sessionId) != true
            ) throw e

            preparingWorkspaceInputs.add(sessionId)
            try {
                val pending = PendingWorkspaceInput(workspaceId, agentMode,
                    request.agentConfig.aiModel ?: session.aiModel,
                    request.agentConfig.reasoningLevel ?: session.reasoningLevel, activeApiKeyId)
                val accepted = historyStore.load(sessionId).firstOrNull { it.id == messageId }
                if (accepted == null) {
                    historyStore.append(sessionId, buildUserMessage(sessionId, request.parts, hiddenFromUi).copy(
                        id = messageId, pendingWorkspaceInput = pending))
                } else {
                    historyStore.updateMessage(sessionId, messageId) { it.copy(pendingWorkspaceInput = pending) }
                }
                emit(sessionId, EventType.SESSION_UPDATED, payload = mapOf("inputAccepted" to "true"))
                if (!preparer(sessionId)) throw e
                checkNotNull(workspaceResolver).resolve(sessionId)
            } finally {
                preparingWorkspaceInputs.remove(sessionId)
            }
        }
        val workingDir = execWs?.workingDirectory ?: project.directory
        val artifactDir = execWs?.artifactDirectory ?: java.io.File(project.directory, MederiIdentity.projectWorkdirName).absolutePath
        val projectDirs = listOf(workingDir)
        // RF-02/R03：从 Store 重新读取当前工作区代次构建 VerifiedWorkspaceRoot 凭证。
        // 不捕获发送时的不可变 execWs——工作区可能在 turn 期间被归档/迁移导致 generation 变化。
        // provider 每次 invoke 都重新 resolve → 读当前 generation → verifyIdentity 失败即拒绝写入。
        val verifiedWorkspaceRootProvider: () -> xyz.mederi.workspace.VerifiedWorkspaceRoot? = {
            val resolver = workspaceResolver
            if (resolver != null) {
                // 主 turn：sessionId 在宿主 Store，resolve 成功 → 当前代次凭证。
                // 子代理 turn：sessionId 是临时子会话，宿主 Store 查不到 → 回退到 inheritedWorkspace（父绑定）。
                // 不用 runCatching.getOrNull() 吞错——resolve 失败时用 inheritedWorkspace，仍失败才抛。
                val resolved = try {
                    kotlinx.coroutines.runBlocking { resolver.resolve(sessionId) }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
                if (resolved != null) {
                    buildVerifiedWorkspaceRoot(resolved)
                } else {
                    execWs?.let { buildVerifiedWorkspaceRoot(it) }
                }
            } else {
                execWs?.let { buildVerifiedWorkspaceRoot(it) }
            }
        }
        val sandboxSettings = sandboxManager.getSettings(session.projectId)
        val instructionReadPolicy = xyz.mederi.tools.sandbox.SandboxPaths(emptyList(), emptyList(), emptyList(),
            deniedPaths = sandboxSettings.deniedPaths)
        val planStore = planStoreForProjectOrNull(session.projectId)
        val notebook = xyz.mederi.plan.Notebook(projectDirs, artifactRoot = artifactDir)
        // 内存模式（无项目数据根）：无计划可注入，动态段整段跳过，对话/子代理照常运行。
        val activePlan = planStore?.loadBySession(sessionId)
        val activePlanContent = activePlan?.let { p ->
            // 方案A：activePlan 段只挂"动态状态"——主 agent 每轮编排决策（spawn 下一个/verify/converge）
            // 真正需要的实时信息：进度计数、当前指针、最近一次验证结果。子任务的静态详情
            // （brief/targetFiles/verification 命令/decisions）随 plan.md 落盘在 projects/<projectId>/plans/{planId}/plan.md，
            // 主 agent 需要时 read_file 即可——避免每轮把全量静态骨架重发进 system prompt。
            // 活跃子任务的 spec 仍挂（spawn 前主 agent 确认要用）；其余子任务的 spec 留磁盘。
            buildString {
                appendLine("Title: ${p.title}")
                appendLine("Plan ID: ${p.id}")
                appendLine("Status: ${p.status}")
                if (p.businessLogic.isNotBlank()) {
                    appendLine("Business Logic: ${p.businessLogic}")
                }
                val passed = p.subtasks.count { it.status == xyz.mederi.plan.SubtaskStatus.COMPLETED }
                val failed = p.subtasks.count { it.status == xyz.mederi.plan.SubtaskStatus.FAILED }
                val pending = p.subtasks.count { it.status == xyz.mederi.plan.SubtaskStatus.PENDING }
                val inProgress = p.subtasks.count { it.status == xyz.mederi.plan.SubtaskStatus.IN_PROGRESS }
                appendLine("Progress: $passed passed, $failed failed, $pending pending, $inProgress in-progress")
                // 指针行：给模型 todo 式的焦点（"正在做哪个/下一个做哪个"）
                val activeSubtask = p.currentSubtask ?: p.nextPending
                activeSubtask?.let { appendLine("Current: Subtask ${it.index + 1} [${it.status}]: ${it.name}") }
                // 子任务状态速览：一行一个，只挂 status + name（静态详情见 plan.md）
                p.subtasks.forEach { st ->
                    appendLine("- [${st.status}] Subtask ${st.index + 1}: ${st.name}")
                    // 活跃子任务的 spec 单独挂（spawn 前主 agent 确认要用）；其余子任务 spec 留磁盘
                    when {
                        st.index == activeSubtask?.index && !st.spec.isNullOrBlank() ->
                            appendLine("  Spec (active): ${st.spec}")
                        st.spec.isNullOrBlank() ->
                            appendLine("  Spec: (not generated yet — call generate_spec before spawning)")
                        else ->
                            appendLine("  Spec: (stored on disk; mounted only for the active subtask)")
                    }
                    // 最近一次验证结果：主 agent converge / 追加修订 决策的直接依据
                    st.verificationResult?.let { r ->
                        appendLine("  Last result: ${r.status}" +
                            (r.rootCause?.let { c -> " (root cause: $c)" } ?: "") +
                            (if (r.machineMismatch)
                                " [MACHINE/MODEL CONTRADICTION — abnormal; you must tell the user]"
                            else ""))
                        appendLine("  Evidence: ${r.evidence}")
                    }
                }
                // 静态详情路径指针（read_file 按需取 brief/targetFiles/verification/decisions/spec 全文）
                val planMdPath = planStore?.getPlanRelativePath(p.id)
                if (planMdPath != null) {
                    appendLine("Static details (brief/files/verification/decisions): read_file $planMdPath")
                    appendLine("Research notes (if researcher ran): read_file ${planMdPath.removeSuffix("plan.md")}research.md")
                }
            }
        }
        // todo 列表渲染（初装与请求前刷新共用同一渲染，保证两处字节级一致）
        fun renderTodoContent(todos: List<xyz.mederi.domain.model.TodoItem>): String? {
            if (todos.isEmpty()) return null
            return buildString {
                todos.forEach { item ->
                    appendLine("- [${item.status.name}] ${item.content}")
                    if (item.status == xyz.mederi.domain.model.TodoStatus.IN_PROGRESS && item.detail != null) {
                        val d = item.detail
                        d.background?.let { appendLine("    background: $it") }
                        d.requirement?.let { appendLine("    requirement: $it") }
                        d.approach?.let { appendLine("    approach: $it") }
                        d.scope?.let { appendLine("    scope: $it") }
                        d.done?.let { appendLine("    done: $it") }
                        d.notes?.let { appendLine("    notes: $it") }
                        d.attempts?.let { appendLine("    attempts: $it") }
                    }
                }
                val done = todos.count { it.status == xyz.mederi.domain.model.TodoStatus.COMPLETED }
                appendLine("Progress: $done/${todos.size} completed.")
            }.trimEnd()
        }
        // 无活跃计划且模型维护过 todo 时挂载轻量进度段（有 Plan 时 Plan 即 tracker，不挂第二份）。
        // 初装读 turn 开始时的 session 快照；turn 内 update_todo 落库后由请求前刷新重算。
        val activeTodoContent = if (activePlan == null) renderTodoContent(session.todos) else null
        // 解析最终模型和推理等级
        val effectiveModel = request.agentConfig.aiModel ?: session.aiModel
            ?: throw NoSuchElementException("No AI model selected for session $sessionId")
        val effectiveReasoningLevel = request.agentConfig.reasoningLevel
            ?: session.reasoningLevel
            ?: ReasoningLevel.NONE

        DebugLog.data("TurnExec", "effectiveModel", "${effectiveModel.id} (${effectiveModel.name}), providerModelId=${effectiveModel.providerModelId}")
        DebugLog.data("TurnExec", "effectiveModel.supportsReasoning", effectiveModel.supportsReasoning)
        DebugLog.data("TurnExec", "effectiveModel.contextWindow", "${effectiveModel.contextWindow}, maxTokens = ${effectiveModel.maxTokens}")
        DebugLog.data("TurnExec", "effectiveReasoningLevel", effectiveReasoningLevel)

        val provider = providerManager.listWithoutKeys()
            .firstOrNull { p -> p.models.any { it.id == effectiveModel.id } }
            ?: throw NoSuchElementException("Provider for model ${effectiveModel.id} not found")
        val model = provider.getModel(effectiveModel.id)
            ?: throw NoSuchElementException("Model not found: ${effectiveModel.id}")

        DebugLog.data("TurnExec", "provider", "${provider.id} (${provider.name}), type = ${provider.type}")
        DebugLog.data("TurnExec", "provider.baseUrl", provider.baseUrl)
        DebugLog.data("TurnExec", "provider.responseSanitization", provider.responseSanitization)
        DebugLog.data("TurnExec", "provider.reasoningParameter", provider.reasoningParameter)
        DebugLog.data("TurnExec", "model (from provider)", "${model.id} (${model.name}), providerModelId=${model.providerModelId}")

        // 子代理用专用执行者/研究者/工作者提示词（主代理工作流指令对它全是误导）；
        // 助理主代理（sessionType 由 API 层创建会话时声明，助理模式 D8）用纯聊天委派提示词；
        // 主代理用完整提示词（含工作流段）。
        // 模式切换只读会话声明字段（sessionType），core 不按"属于哪个项目"猜模式（2026-12-09 用户裁定）。
        // skills 目录全员化：主代理 / EXECUTOR / RESEARCHER 一律挂，助理主代理纯聊天面排除；
        // 已激活 skill 的 SKILL.md 正文对所有角色一律注入（仅限仍启用的 skill）——那是 load_skill 的产出本体，
        // 禁用的已激活项直接跳过，不调用 loadFullText、不记错误日志。
        val isAssistantMain = subagentRole == null && session.sessionType != SessionType.WORK
        val isWorkingMain = subagentRole == null && session.sessionType == SessionType.WORK
        val basePrompt = when {
            subagentRole != null -> SystemPrompts.forSubagent(subagentRole, model.optimizeForRequestCount)
            isAssistantMain -> SystemPrompts.forAssistantMain()
            else -> SystemPrompts.build(agentMode, model.optimizeForRequestCount)
        }
        // 目录与激活正文共用同一启用名单；助理主代理不挂目录，但仍按同一名单过滤已激活正文。
        val enabledSkillList = runCatching { skills?.list(onlyEnabled = true) }.getOrElse { e ->
            DebugLog.error("TurnExec", "加载 skills 列表失败（不阻塞 turn）: ${e.message}", e)
            null
        }
        val skillList = if (isAssistantMain) emptyList() else enabledSkillList
        // Skill 中途装卸即时生效（2027-01 用户拍板，方案 A）：load_skill/unload_skill 只写会话
        // 激活列表；这里把「按当前激活列表装配 skills 段」抽成闭包，每次向 LLM 发请求前重算——
        // 同一 turn 内下一请求即携带装卸后的 skill 全文，主代理与子代理（自加载场景）同时受益。
        // 稳态等价性：未装卸时每次重算结果与 turn 开始装配一致（字节级相同），前缀缓存不受影响。
        val enabledSkillNames = enabledSkillList?.map { it.name }?.toSet()
        suspend fun currentActiveSkillNames(): List<String> = enabledActiveSkills(
            sessionStore.get(sessionId)?.activeSkills ?: emptyList(),
            enabledSkillNames,
        )
        suspend fun currentActiveFullTexts(names: List<String>): List<Pair<String, String>> = names.mapNotNull { name ->
            runCatching { skills?.loadFullText(name) }
                .onFailure { e -> DebugLog.error("TurnExec", "加载 skill 全文失败: name=$name, ${e.message}", e) }
                .getOrNull()
                ?.let { name to it }
        }
        // AGENTS.md 指令链注入（代码级自动读取）：git 根 → 项目目录浅→深。
        // 每轮重建（文件可能被用户/模型改过）；读取失败不阻塞 turn。
        // 仅工作主代理注入；助理主代理是纯聊天面，子代理（executor/researcher）由任务/spec 携带约束。
        // turn 内不重读文件（装卸重建只重算 skills 段）：AGENTS.md 每轮 turn 边界刷新已够。
        val agentsFiles = if (isWorkingMain) {
            runCatching {
                agentsFileLoader.loadInstructionChain(project.directory).filter {
                        instructionReadPolicy.allowsRead(java.io.File(it.path).canonicalFile.toPath())
                    }
            }.getOrElse { e ->
                DebugLog.error("TurnExec", "加载 AGENTS.md 失败（不阻塞 turn）: ${e.message}", e)
                emptyList()
            }
        } else emptyList()
        // 「按当前激活 skill 列表装配整个 basePrompt」的单一装配点：turn 开始与每请求刷新共用。
        suspend fun assembleBase(names: List<String>): String {
            val withSkills = SystemPrompts.withSkillsForRole(
                basePrompt, skillList.orEmpty(), currentActiveFullTexts(names), isAssistantMain,
                isSubagent = subagentRole != null,
            )
            return if (agentsFiles.isEmpty()) withSkills
            else SystemPrompts.withProjectRules(withSkills, agentsFiles)
        }
        val activeSkillNames = currentActiveSkillNames()
        val systemPromptBase = assembleBase(activeSkillNames)
        // 装配顺序不变量 = 静态骨架 + 全部动态段，动态段永远在最后（OpenAI 按最长前缀缓存）。
        // 具体顺序由 SystemPrompts.composeSystemPrompt 单点定义并被 TurnExecutorPromptOrderTest 锁定：
        // 主代理 plan/todo → 看板 → 环境；子代理（planLast）看板 → 环境 → plan/todo（Spec 末位）。
        val commandSandbox = xyz.mederi.tools.sandbox.CommandSandbox(projectDirs,
            sandboxSettings.extraWritablePaths, sandboxManager.protectedDirectories, sandboxSettings.deniedPaths)
        // 主代理：活跃计划/当前 todo 来自 PlanStore / session；子代理：经统一 subagentActivePlan
        // 通道按角色填充（当前仅 EXECUTOR 非空，其余角色 null 不添加内容），且子代理不挂 todo。
        // 两者共用 SystemPrompts.dynamicSuffix 入口，保持"动态段永远在静态骨架之后"的缓存不变量；
        // 谁排在动态段末尾由 composeSystemPrompt 的 planLast 决定（子代理把 Spec 压在最后）。
        val effectiveActivePlan = when {
            subagentRole != null -> subagentActivePlan
            isWorkingMain -> activePlanContent
            else -> null
        }
        val effectiveActiveTodo = if (isWorkingMain) activeTodoContent else null
        val planTodoSuffix = SystemPrompts.dynamicSuffix(effectiveActivePlan, effectiveActiveTodo)
        // 看板尾部注入：仅工作主代理（助理主代理是纯聊天面）。非 DONE 条目一行摘要 + DONE 计数 footer，
        // 非空才拼；不注入活跃对话/会话列表（活跃对话是给人看的）。生成失败空串不阻塞 turn
        // （AGENTS.md 加载失败不阻塞先例）。
        val kanbanSuffix = if (isWorkingMain && requirementManager != null) {
            val rm = requirementManager
            runCatching { rm.formatOpenKanbanPrompt(session.projectId) }.getOrElse { e ->
                DebugLog.error("TurnExec", "看板提示词生成失败（不阻塞 turn）: ${e.message}", e)
                ""
            }
        } else ""
        // 跨会话可见性：每轮从项目计划根重读非终态计划，拼在看板之后、环境之前；
        // 内存模式 planStore == null → 空串（诚实跳过，不伪造项目数据）。
        val activePlansSuffix = if (isWorkingMain) xyz.mederi.prompt.ActivePlansSuffix.forProject(planStore) else ""
        // MCP 目录段（状态段）：只读 store，不连接、不列工具；主代理 / EXECUTOR / RESEARCHER 注入，助理排除。
        // 读取失败不阻塞 turn（与 AGENTS.md / 看板同例）。
        val mcpCatalogServers = runCatching { mcpConnector?.catalog(session.projectId) }
            .onFailure { e -> DebugLog.error("TurnExec", "加载 MCP 目录失败（不阻塞 turn）: ${e.message}", e) }
            .getOrNull()
            .orEmpty()
            .map { SystemPrompts.McpCatalogEntry(it.name, it.description) }
        val mcpCatalogSuffix = SystemPrompts.mcpCatalogSuffix(mcpCatalogServers, isAssistantMain)
        val stoppedTasks = backgroundTaskManager.consumeStoppedForSession(sessionId)
        val envSuffix = EnvironmentInfoProvider.build(commandSandbox, projectDirs, stoppedTasks, sandboxSettings, artifactDirectory = artifactDir)
        val systemPrompt = SystemPrompts.composeSystemPrompt(
            base = systemPromptBase,
            kanban = kanbanSuffix,
            environment = envSuffix,
            planTodo = planTodoSuffix,
            activePlans = activePlansSuffix,
            mcpCatalog = mcpCatalogSuffix,
            // 子代理：Spec 是唯一需求来源，排在系统提示词最后；主代理保持 计划/看板/活跃计划 → 环境。
            planLast = subagentRole != null,
        )
        // Skill 中途装卸即时生效 + todo 列表中途刷新（2027-01）：每次向 LLM 发请求前重算
        //   1) activeSkills 段（load_skill/unload_skill 改了会话激活列表）；
        //   2) 主代理的 # Current Todo 列表（update_todo 落了新列表）。
        // 两者都未变时返回 null（不重建 system，前缀缓存字节级不变）。
        // 有活跃计划（activePlan != null，turn 开始判定）时 todo 段恒不挂载，刷新不改这一判据。
        var lastInjectedSkillNames = activeSkillNames
        var lastInjectedTodoContent = effectiveActiveTodo
        val refreshSystemPrompt: (suspend () -> Pair<String, List<String>>?)? =
            if (skills == null && !isWorkingMain) null else {
                suspend {
                    val names = currentActiveSkillNames()
                    val todoNow = if (isWorkingMain && activePlan == null) {
                        val todos = runCatching { sessionStore.get(sessionId)?.todos }
                            .onFailure { e -> DebugLog.error("TurnExec", "todo 刷新读取失败（按空列表处理）: ${e.message}", e) }
                            .getOrNull().orEmpty()
                        renderTodoContent(todos)
                    } else effectiveActiveTodo
                    val skillsChanged = names != lastInjectedSkillNames
                    val todoChanged = todoNow != lastInjectedTodoContent
                    if (!skillsChanged && !todoChanged) null
                    else {
                        val planTodo = SystemPrompts.dynamicSuffix(effectiveActivePlan, todoNow)
                        SystemPrompts.composeSystemPrompt(
                            base = assembleBase(names),
                            kanban = kanbanSuffix,
                            environment = envSuffix,
                            planTodo = planTodo,
                            activePlans = activePlansSuffix,
                            mcpCatalog = mcpCatalogSuffix,
                            planLast = subagentRole != null,
                        ).also {
                            lastInjectedSkillNames = names
                            lastInjectedTodoContent = todoNow
                        } to names
                    }
                }
            }
        // 按轮数触发的 todo 提醒（2027-01）：仅工作主代理；子代理/助理不注入；有活跃计划（turn 开始判定）不提醒。
        val todoReminder: (suspend (List<ai.koog.prompt.message.Message>) -> TodoReminderInjection?)? =
            if (!isWorkingMain) null else {
                { messages -> evaluateTodoReminder(sessionId, messages, activePlan != null) { todos -> renderTodoContent(todos) } }
            }
        DebugLog.data("TurnExec", "agentMode", agentMode)
        DebugLog.data("TurnExec", "activePlan", activePlan?.id ?: "none")
        DebugLog.data("TurnExec", "systemPrompt (first 100)", "${systemPrompt.take(100)}...")

        // 回写 Session 的 Agent 配置（记住用户最后一次选择）：
        // apiKeyId 是 UI 层数据，由 updateComposeState 唯一写入；TurnExecutor 不回写，
        // 避免内部消息轮（计划批准/事件唤醒）用 currentKeyId() 取到的残留值覆盖用户选择。
        sessionStore.updateAgentConfig(
            sessionId,
            agentMode = agentMode,
            aiModel = effectiveModel,
            reasoningLevel = effectiveReasoningLevel,
        )

        val inputText = request.parts.filterIsInstance<MessagePart.Text>()
            .joinToString("") { it.text }

        // ── durable-first：用户消息先落库，再启动 Agent ──
        // 乐观更新的持久化兜底：网络/模型/工具在 turn 任何阶段失败，用户输入都已在
        // HistoryStore，不会丢失。ChatMemory load 时已落库的消息自然进入 prompt；
        // 回写 reconcile 按内容指纹对齐，不会重复追加。append 同步执行且先于
        // SESSION_UPDATED 事件，发送时机的监听者（如自动改名）回查快照必然能看到本条消息。
        // 环境元数据（OS/Shell/沙箱等）已移至系统提示词，不在此落库。
        val turnId = activeTurnIds.computeIfAbsent(sessionId) { "turn_${UUID.randomUUID()}" }
        val workClock = workClocks.compute(sessionId) { _, existing ->
            if (existing?.turnId == turnId) existing else WorkClock(turnId, System.currentTimeMillis())
        }!!
        val existingInput = historyStore.load(sessionId).firstOrNull { it.id == request.messageId }
        val userMessage = existingInput ?: buildUserMessage(sessionId, request.parts, hiddenFromUi).copy(
            id = request.messageId, turnId = turnId, workStartedAt = workClock.startedAt)
        if (existingInput == null) historyStore.append(sessionId, userMessage)
        else if (existingInput.workStartedAt == null || existingInput.turnId != turnId) {
            historyStore.updateMessage(sessionId, existingInput.id!!) {
                it.copy(turnId = turnId, workStartedAt = workClock.startedAt, workCompletedAt = null)
            }
        }

        sessionStore.update(sessionId, SessionStatus.RUNNING)
        emit(sessionId, EventType.SESSION_UPDATED, payload = mapOf("turnStarted" to "true"))

        val planApprovalRequester = xyz.mederi.plan.PlanApprovalRequester(sessionId, eventBus)
        planApprovalRequesters[sessionId] = planApprovalRequester

        val job = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            var autoContinueAttempt = 0
            var modelResponseDataRetryAttempt = 0
            var finalized = false
            var workspaceInputConsumed = userMessage.pendingWorkspaceInput == null
            try {
            while (true) {
                try {
                    if (!workspaceInputConsumed) {
                        historyStore.updateMessage(sessionId, checkNotNull(userMessage.id)) {
                            it.copy(pendingWorkspaceInput = null)
                        }
                        workspaceInputConsumed = true
                    }
                    val outcome = runTurn(
                        sessionId = sessionId,
                        inputText = inputText,
                        userMessage = userMessage,
                        commandSandbox = commandSandbox,
                        provider = provider,
                        model = model,
                        systemPrompt = systemPrompt,
                        reasoningLevel = effectiveReasoningLevel,
                        agentMode = agentMode,
                        directories = projectDirs,
                        planStore = planStore,
                        notebook = notebook,
                        planApprovalRequester = planApprovalRequester,
                        subagentRole = subagentRole,
                        apiKeyId = activeApiKeyId,
                        verifiedWorkspaceRootProvider = verifiedWorkspaceRootProvider,
                        activeSkillNames = activeSkillNames,
                        refreshSystemPrompt = refreshSystemPrompt,
                        todoReminder = todoReminder,
                    )
                    if (outcome == null) break
                    val shouldContinue = inputLock.withLock {
                        val pending = historyStore.load(sessionId).filter { it.pendingSteering }
                        if (pending.isNotEmpty()) {
                            pending.forEach { input ->
                                historyStore.updateMessage(sessionId, input.id!!) { it.copy(pendingSteering = false) }
                            }
                            pendingSteerings.remove(sessionId)
                            true
                        } else {
                            // 正常结束的一轮可正式交付阶段回复；子代理仍在后台工作时，
                            // 只保留工作时钟与工作 ID，不隐藏本轮已完成的整条回复。
                            val finalId = outcome.candidateMessageId
                            if (finalId != null) {
                                historyStore.updateMessage(sessionId, finalId) { it.copy(isFinalAnswer = true) }
                            }
                            // 完成交付前摘出 artifact：失败只记日志，消息保持原文由启动对账重试，
                            // 不能因为文件/索引故障拖住 MESSAGE_COMPLETED。
                            val materializer = artifactMaterializer
                            if (materializer != null) {
                                runCatching {
                                    materializer.materializeTurn(sessionId, turnId, session.projectId)
                                }.onFailure { error ->
                                    DebugLog.error("TurnExec", "Artifact materialization failed (raw text kept): ${error.message}", error)
                                }.getOrNull()?.takeIf { !it.success }?.let { result ->
                                    DebugLog.error(
                                        "TurnExec",
                                        "Artifact materialization failed (raw text kept): ${result.failures.joinToString("; ")}"
                                    )
                                }
                            }
                            sessionStore.update(sessionId, SessionStatus.IDLE)
                            val payload = outcome.payload.toMutableMap()
                            finalId?.let { payload["finalMessageId"] = it }
                            emit(sessionId, EventType.MESSAGE_COMPLETED, payload = payload)
                            activeJobs.remove(sessionId)
                            if (!hasPendingSubagentWork(sessionId)) {
                                activeTurnIds.remove(sessionId)
                                clearTurnDiffTracking(sessionId)
                            }
                            finalized = true
                            false
                        }
                    }
                    if (!shouldContinue) break
                } catch (e: TurnContinuationSignal) {
                    // 断流自愈决策
                    val localIdleTimeout = RetryableLLMClient.isSseIdleTimeout(e)
                    if (autoContinueAttempt < AUTO_CONTINUE_MAX_RETRIES &&
                        (localIdleTimeout || e.continueWithoutOutput || hasEmittedTokens(sessionId))) {
                        autoContinueAttempt++
                        DebugLog.info("TurnExec", "auto-continue: attempt $autoContinueAttempt/$AUTO_CONTINUE_MAX_RETRIES for session $sessionId (localIdleTimeout=$localIdleTimeout, emptyResponse=${e.continueWithoutOutput})")
                        // 追加 "Continue" user 消息到 historyStore——agent 通过 ChatMemory 自然读到
                        val continueMsg = buildUserMessage(sessionId, listOf(MessagePart.Text("Continue")))
                        historyStore.append(sessionId, continueMsg)
                        sessionStore.update(sessionId, SessionStatus.RUNNING)
                        continue // 重跑 runTurn（重建 agent + agent.run，从 history 继续）
                    } else {
                        // 重试耗尽或未吐 token：emit MESSAGE_ERROR(PREMATURE_CLOSE)，UI 手动"继续"兜底
                        DebugLog.info("TurnExec", "auto-continue exhausted for session $sessionId: attempt=$autoContinueAttempt, hasTokens=${hasEmittedTokens(sessionId)}")
                        sessionStore.update(sessionId, SessionStatus.IDLE)
                        emit(sessionId, EventType.MESSAGE_ERROR, payload = e.errorPayload)
                        break
                    }
                } catch (e: TurnModelDataSignal) {
                    if (modelResponseDataRetryAttempt < MODEL_RESPONSE_DATA_MAX_RETRIES) {
                        modelResponseDataRetryAttempt++
                        DebugLog.info("TurnExec", "模型响应数据非法自动重试第 $modelResponseDataRetryAttempt/$MODEL_RESPONSE_DATA_MAX_RETRIES 次 for session $sessionId")
                        // 与断流续写同一机制：反馈作为 user 消息落库，下轮 agent 自然读到。
                        val feedbackMsg = buildUserMessage(sessionId, listOf(MessagePart.Text(e.feedback)))
                        historyStore.append(sessionId, feedbackMsg)
                        sessionStore.update(sessionId, SessionStatus.RUNNING)
                        continue // 重跑 runTurn（从 history 继续，反馈已可见）
                    } else {
                        DebugLog.info("TurnExec", "模型响应数据非法重试耗尽 for session $sessionId: attempt=$modelResponseDataRetryAttempt")
                        sessionStore.update(sessionId, SessionStatus.ERROR)
                        emit(sessionId, EventType.MESSAGE_ERROR, payload = e.errorPayload)
                        break
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e // 协程规范：取消必须重抛
                } catch (e: Throwable) {
                    // 收尾持久化同样可能失败，不能只留后台日志、让 UI 卡在工作中。
                    sessionStore.update(sessionId, SessionStatus.ERROR)
                    val record = ErrorCollector.collect(e, ErrorContext(phase = "turn_completion", sessionId = sessionId))
                    emit(sessionId, EventType.MESSAGE_ERROR, payload = record.toPayload())
                    break
                }
                // 错误由 runTurn 发出；只有正常结果才进入最终交付提交。
            }
            } finally {
                val wasCancelled = kotlin.coroutines.coroutineContext[kotlinx.coroutines.Job]?.isCancelled == true
                var resumeInput: SendMessageRequest? = null
                if (!finalized) withContext(NonCancellable) {
                    inputLock.withLock {
                        activeJobs.remove(sessionId)
                        activeTurnIds.remove(sessionId)
                        clearTurnDiffTracking(sessionId)
                        // 错误收尾窗口中成功接收的新输入仍须处理；用户显式停止则保留但不自动续跑。
                        if (!wasCancelled) resumeInput = pendingSteerings[sessionId]?.peek()?.request
                    }
                }
                scope.launch {
                    resumeInput?.let { sendMessage(sessionId, it) }
                    dispatchPendingEventMessages(sessionId)
                }
            }
        }
        activeJobs[sessionId] = job
        job.start()
    }

    /**
     * 构建待落库的用户消息：原文直接入库，不再拼接隐藏文本标记。
     * 环境元数据（OS/Shell/沙箱/项目目录）由系统提示词动态后缀（EnvironmentInfoProvider）提供。
     */
    private fun buildUserMessage(
        sessionId: String,
        parts: List<MessagePart>,
        hiddenFromUi: Boolean = false,
    ): Message = Message(
        id = "msg_${UUID.randomUUID().toString().take(8)}",
        sessionId = sessionId,
        role = MessageRole.USER,
        parts = parts,
        status = MessageStatus.COMPLETED,
        createdAt = Instant.now().toString(),
        hiddenFromUi = hiddenFromUi,
    )

    /** 推理也是已消费的输出；纯推理断流同样需要续写，不能伪装成完整交付。 */
    private suspend fun hasEmittedTokens(sessionId: String): Boolean {
        return historyStore.load(sessionId)
            .lastOrNull { it.role == MessageRole.ASSISTANT }
            ?.parts
            ?.any { part -> when (part) {
                is MessagePart.Text -> part.text.isNotBlank()
                is MessagePart.Reasoning -> part.content.any { it.isNotBlank() } ||
                    part.summary.orEmpty().any { it.isNotBlank() }
                else -> false
            } }
            ?: false
    }

    /**
     * 中止指定 Session 的当前 turn。
     */
    fun abort(sessionId: String) {
        // peek 而非 remove：entry 由 runTurn 的 finally 自清理。若在这里移除，
        // 紧随其后的 abortAndJoin（rollback 流程）将找不到 dying job 而无法 join。
        val job = activeJobs[sessionId]
        val hasMainTurn = job?.isActive == true
        val hasChildren = subagentManager.runningCountForSession(sessionId) > 0 ||
            backgroundTaskManager.runningCountForSession(sessionId) > 0
        if (!hasMainTurn && !hasChildren) return
        val stoppedTurnId = activeTurnIds[sessionId]
        suppressedSubagentTerminals.addAll(subagentManager.listForSession(sessionId).map { it.agentId })
        activeTurnIds.remove(sessionId)
        clearTurnDiffTracking(sessionId)
        job?.cancel()
        // 级联收割本会话的后台子代理：它们挂在全局 scope 上，不随父 turn job 取消而亡，
        // 不收割就成了继续写文件的孤儿（换模型"继续"后与重 spawn 的新代理并发写同一批文件）
        val stoppedSubagents = subagentManager.stopAllForSession(sessionId)
        if (stoppedSubagents > 0) {
            DebugLog.event("TurnExec", "abort: cascade-stopped $stoppedSubagents subagent(s) of session $sessionId")
        }
        // 后台任务（Command / Timer）同样挂在全局 scope 上，不随父 turn job 取消而亡——一并级联收割
        backgroundTaskManager.stopAllForSession(sessionId)
        questionRequesters[sessionId]?.cancelAll()
        planApprovalRequesters[sessionId]?.cancelAll()
        pendingEventMessages.remove(sessionId)
        if (!hasMainTurn) scope.launch {
            sessionStore.update(sessionId, SessionStatus.IDLE)
            val record = ErrorCollector.collect(kotlinx.coroutines.CancellationException("用户中止了工作"),
                ErrorContext(phase = "abort", sessionId = sessionId))
            emit(sessionId, EventType.MESSAGE_ERROR, payload = record.toPayload() +
                (stoppedTurnId?.let { mapOf("turnId" to it) } ?: emptyMap()))
        }
    }

    /**
     * 中止当前 turn 并**等待其完全终止**（cancel + join）。
     *
     * 回滚（rollbackToMessage）必须用本方法而非 [abort]：abort 只发取消信号不等死，
     * 旧 turn 的收尾落库（ChatMemory store 回写 / 增量持久化）可能在调用方截断历史
     * 之后才执行——被删的旧消息经 reconcile 对齐失败整体"复活"，与重发消息叠加
     * 造成整个会话重复。join 确保历史截断发生时不可能再有旧 turn 的写入。
     */
    suspend fun abortAndJoin(sessionId: String) {
        suppressedSubagentTerminals.addAll(subagentManager.listForSession(sessionId).map { it.agentId })
        activeTurnIds.remove(sessionId)
        activeJobs[sessionId]?.cancelAndJoin()
        clearTurnDiffTracking(sessionId)
        // 与 abort 同语义：回滚 = 撤销到目标消息，其后发生的一切都不该继续——
        // 后台子代理一并收割（幂等，abort 路径已收过的这里是 0）
        subagentManager.stopAllForSession(sessionId)
        // 后台任务一并收割（幂等，abort 路径已收过的这里是 0）
        backgroundTaskManager.stopAllForSession(sessionId)
        sandboxManager.cancelConversation(sessionId)
        questionRequesters[sessionId]?.cancelAll()
        planApprovalRequesters[sessionId]?.cancelAll()
        pendingEventMessages.remove(sessionId)
        pendingSteerings.remove(sessionId)
        // 正常取消路径 runTurn 收尾已写 IDLE；此处对陈旧 RUNNING（进程重启残留等）兜底复位，
        // 避免紧随的 sendMessage 被 RUNNING 检查误拒
        runCatching {
            sessionStore.update(sessionId, SessionStatus.IDLE)
        }.onFailure {
            DebugLog.error("TurnExec", "abortAndJoin: failed to reset session status: ${it.message}", it)
        }
    }

    /**
     * 回滚时中止当前 turn，等待其完全终止，并对在目标回滚点时尚未创立的子代理做无感丢弃。
     *
     * @param sessionId 会话 ID
     * @param keptAgentIds 回滚点之前已经创立的子代理 ID 集合
     */
    suspend fun rollbackAndJoin(sessionId: String, keptAgentIds: Set<String>) {
        suppressedSubagentTerminals.addAll(subagentManager.listForSession(sessionId).map { it.agentId })
        activeTurnIds.remove(sessionId)
        activeJobs[sessionId]?.cancelAndJoin()
        clearTurnDiffTracking(sessionId)
        // 丢弃在回滚目标消息时尚未创立的子 Agent（不发射 SUBAGENT_STOPPED，不进 pendingEventMessages）
        val discarded = subagentManager.rollbackSubagents(sessionId, keptAgentIds)
        if (discarded.isNotEmpty()) {
            DebugLog.event("TurnExec", "rollbackAndJoin: silently discarded ${discarded.size} subagent(s) of session $sessionId: $discarded")
        }
        // 后台任务一并收割（回滚点之后启动的后台命令/定时器不再继续）
        backgroundTaskManager.stopAllForSession(sessionId)
        sandboxManager.cancelConversation(sessionId)
        questionRequesters[sessionId]?.cancelAll()
        planApprovalRequesters[sessionId]?.cancelAll()
        pendingEventMessages.remove(sessionId)
        pendingSteerings.remove(sessionId)
        runCatching {
            sessionStore.update(sessionId, SessionStatus.IDLE)
        }.onFailure {
            DebugLog.error("TurnExec", "rollbackAndJoin: failed to reset session status: ${it.message}", it)
        }
    }

    suspend fun resolveQuestion(
        sessionId: String,
        questionId: String,
        answers: List<List<String>>,
        declined: Boolean = false,
        declineReason: String? = null,
    ): Boolean {
        // 诊断插桩：UI 侧 resolveQuestion 曾经"按钮没反应"（静默 false），此链路原本零日志。
        // hasRequester=false → 会话无挂起问题请求器（会话 ID 不匹配或 turn 已结束）；
        // hasRequester=true 且 resolved=false → questionId 不匹配（问题已被回答/拒绝）。
        val requester = questionRequesters[sessionId]
        val resolved = if (declined) {
            requester?.reject(questionId, declineReason) == true
        } else {
            requester?.resolve(questionId, answers) == true
        }
        DebugLog.event(
            "TurnExec",
            "resolveQuestion sessionId=$sessionId questionId=$questionId hasRequester=${requester != null} resolved=$resolved declined=$declined"
        )
        if (resolved) return true
        // requester 存活但仍挂起 → questionId 不匹配，如实返回 false，绝不跨 turn 兜底。
        if (requester?.hasPending() == true) return false
        // requester 已亡故（旧 turn 结束/进程重启）或无挂起：按历史最新无结果 ask_user 收答案。
        return resolveQuestionAcrossTurns(sessionId, answers, declined, declineReason)
    }

    /**
     * 提问器亡故（重启/跨 turn）时的收答案兜底：按本会话最新一条无 ToolResult 的 ask_user
     * 调用补写真实格式 ToolResult + QUESTION_RESOLVED，再以隐藏内部消息启动新 turn 续跑。
     * 无挂起调用返回 false，不伪造成功。
     *
     * 答案落库即成功：工具结果已让下一轮 AI 视图拿到完整工具循环，续跑失败只记日志不向外抛，
     * 否则会把用户的真实答复伪装成"未提交"，导致 UI 反复提示而历史里答案已存在。
     */
    private suspend fun resolveQuestionAcrossTurns(
        sessionId: String,
        answers: List<List<String>>,
        declined: Boolean = false,
        declineReason: String? = null,
    ): Boolean {
        val session = sessionStore.get(sessionId) ?: return false
        val history = historyStore.load(sessionId)
        val answeredIds = history.flatMap { it.parts }.filterIsInstance<MessagePart.ToolResult>().mapNotNull { it.id }.toSet()
        val call = history.asReversed().firstNotNullOfOrNull { msg ->
            msg.parts.filterIsInstance<MessagePart.ToolCall>()
                .firstOrNull { it.tool == "ask_user" && !it.id.isNullOrBlank() && it.id !in answeredIds }
        } ?: return false
        val callId = requireNotNull(call.id) // 上述过滤已保证非空

        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val answersSerializer = ListSerializer(ListSerializer(String.serializer()))
        val answersJson = json.encodeToString(answersSerializer, answers)
        val resultText = when {
            declined -> json.encodeToString(
                AgentTools.AskUserResult.serializer(),
                AgentTools.AskUserResult(declined = true, declineReason = declineReason?.takeIf { it.isNotBlank() }),
            )
            answers.isEmpty() -> "User declined to answer the questions." // 保持旧行为（无原因拒绝的旧路径）
            else -> runCatching { json.decodeFromString(StoredAskUserArgs.serializer(), call.args) }
                .map { args ->
                    val askUserResult = AgentTools.AskUserResult(
                        answers = args.questions.mapIndexedNotNull { i, q ->
                            answers.getOrNull(i)?.let { AgentTools.AskUserAnswer(questionId = q.id, answers = it) }
                        }
                    )
                    json.encodeToString(AgentTools.AskUserResult.serializer(), askUserResult)
                }
                .getOrElse { answersJson }
        }

        historyStore.append(sessionId, Message(
            id = "msg_" + UUID.randomUUID().toString().take(8),
            sessionId = sessionId,
            role = MessageRole.USER,
            parts = listOf(MessagePart.ToolResult(id = callId, tool = call.tool, output = resultText)),
            status = MessageStatus.COMPLETED,
            createdAt = Instant.now().toString()
        ))
        eventBus.emit(MederiEvent(
            type = EventType.QUESTION_RESOLVED,
            sessionId = sessionId,
            payload = mapOf("questionId" to callId, "answers" to answersJson),
            timestamp = Instant.now().toString()
        ))
        DebugLog.event("TurnExec", "cross-turn question answer resolved (callId=$callId, sessionId=$sessionId)")

        try {
            val inputLock = inputLockFor(sessionId)
            inputLock.withLock {
                val effectiveModel = session.aiModel
                val providerId = effectiveModel?.let { model ->
                    providerManager.listWithoutKeys().firstOrNull { p -> p.models.any { it.id == model.id } }?.id
                }
                sendMessageInternal(
                    sessionId,
                    inputLock,
                    SendMessageRequest(
                        agentConfig = AgentConfig(session.agentMode, session.aiModel, session.reasoningLevel),
                        parts = listOf(MessagePart.Text(
                            "The user has answered the pending questions (see the tool result above). " +
                                "Continue with the task; do not ask the same questions again."
                        )),
                        // 内部消息轮沿用会话当前模型所属供应商记忆中的选定 key（无记忆则 null → 回落默认 key）
                        apiKeyId = providerId?.let { apiKeyResolver.currentKeyId(it) }
                    ),
                    hiddenFromUi = true,
                )
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (t: Throwable) {
            // 续跑失败只记日志：答案与事件已经落库，抛错只会让调用方误判成未答复。
            DebugLog.error("TurnExec", "cross-turn question answer persisted but resume turn failed: ${t.message}", t)
        }
        return true
    }

    /** 会话当前挂起的提问（core 内存真相）；无挂起返回 null。纯内存读，不触发 IO。 */
    fun pendingQuestion(sessionId: String): PendingQuestion? =
        questionRequesters[sessionId]?.pendingQuestion()

    /**
     * 会话是否正等待用户（core 内存真相）：挂起的提问 / 待批计划 / 待批执行批准任一存在即 true。
     * 纯内存读，不触发 IO、不依赖事件送达。
     */
    fun isWaitingOnUser(sessionId: String): Boolean =
        questionRequesters[sessionId]?.hasPending() == true ||
            planApprovalRequesters[sessionId]?.hasPending() == true ||
            sandboxManager.pendingApprovals(sessionId).isNotEmpty()

    fun getSubagentReport(agentId: String): xyz.mederi.tools.subagent.SubagentManager.SubagentReportData? =
        subagentManager.getReport(agentId)

    fun listSubagentsForSession(sessionId: String): List<xyz.mederi.tools.subagent.SubagentManager.BackgroundAgent> =
        subagentManager.listForSession(sessionId)

    fun stopSubagent(agentId: String, reason: String = SubagentManager.REASON_STOPPED_BY_USER): String =
        subagentManager.stop(agentId, reason = reason)

    fun listBackgroundTasksForSession(sessionId: String): List<xyz.mederi.tools.background.BackgroundTaskManager.BackgroundTaskEntry> =
        backgroundTaskManager.listForSession(sessionId)

    fun stopBackgroundTask(taskId: String): String? =
        backgroundTaskManager.stop(taskId)

    /** 停止浏览器任务（UI/契约入口）；返回停止后状态名，taskId 不存在返回 null。 */
    fun stopBrowserTask(taskId: String): String? = browserTaskManager?.stopTask(taskId)

    /** 唯一计划存储装配点：执行链所有 PlanStore 共用同一项目计划根，与 UI 链同源。无项目数据根时返回 null。 */
    private fun planStoreForProjectOrNull(projectId: String): xyz.mederi.plan.PlanStore? {
        val root = projectsDir ?: return null
        return xyz.mederi.plan.PlanStore(projectId, MederiPaths.projectPlansRoot(root, projectId))
    }

    /**
     * 按轮数触发的 todo 提醒评估：仅工作主代理调用（其它角色不传闭包）。
     * 有活跃计划（turn 开始 loadBySession 非空）时不提醒；读会话失败按空列表处理；文案附当前 todo 列表渲染。
     */
    private suspend fun evaluateTodoReminder(
        sessionId: String,
        messages: List<ai.koog.prompt.message.Message>,
        hasActivePlan: Boolean,
        renderTodo: (List<xyz.mederi.domain.model.TodoItem>) -> String?,
    ): TodoReminderInjection? {
        if (hasActivePlan) return null
        val counts = TodoReminder.count(messages)
        if (!TodoReminder.shouldRemind(counts)) return null
        val todos = runCatching { sessionStore.get(sessionId)?.todos }
            .onFailure { e -> DebugLog.error("TurnExec", "todo 提醒读取会话失败（按空列表处理）: ${e.message}", e) }
            .getOrNull().orEmpty()
        return TodoReminderInjection(
            messageId = "msg_${UUID.randomUUID()}",
            text = TodoReminder.text(counts.turnsSinceWrite, renderTodo(todos)),
        )
    }

    private suspend fun sessionPlanStore(sessionId: String): xyz.mederi.plan.PlanStore {
        val session = sessionStore.get(sessionId)
            ?: throw xyz.mederi.api.exception.MederiNotFoundException("Session not found: $sessionId")
        return planStoreForProjectOrNull(session.projectId)
            ?: throw xyz.mederi.api.exception.MederiValidationException(
                xyz.mederi.plan.PLAN_STORAGE_UNAVAILABLE_MESSAGE
            )
    }

    suspend fun getPlanAcceptanceReport(sessionId: String, planId: String): String =
        sessionPlanStore(sessionId).acceptanceReport(sessionId, planId)
            ?: throw xyz.mederi.api.exception.MederiNotFoundException("Plan not found: $planId")

    suspend fun resolvePlanApproval(
        sessionId: String,
        planId: String,
        approved: Boolean
    ): Boolean {
        DebugLog.info("TurnExec", "resolvePlanApproval: sessionId=$sessionId, planId=$planId, approved=$approved")
        if (workspaceResolver != null && !workspaceResolver.isExecutable(sessionId)) {
            DebugLog.info("TurnExec", "resolvePlanApproval: workspace not executable for $sessionId, gated")
            return false
        }
        // 同 turn 批准：requester 存活时走内存 CompletableDeferred 唤醒挂起的 write_plan 工具协程，
        // AI 在同一 turn 内立即收到"已批准、去执行"，不落内部消息。
        val requester = planApprovalRequesters[sessionId]
        if (requester != null && requester.hasPending()) {
            return withContext(Dispatchers.IO) { requester.resolve(planId, approved) }
        }

        // 跨 turn / 重启后批准（"批准与 turn 解耦"）：requester 已随旧 turn 消亡（进程重启后压根不存在），
        // 无法唤醒任何挂起协程。此时把目标计划改 APPROVED 落盘，再以一条内部消息（UI 隐藏、AI 可见）
        // 启动新 turn，让 AI 读到 Active Plan 已是 APPROVED 后自行走执行链（generate_spec → spawn → verify）。
        // 2026-12-12 用户拍板：拒绝=作废+终态事件。跨 turn 拒绝也走闭环：待批计划置 VOIDED、发终态事件，
        // 不启动新 turn；非待批 / 他会话 / 不存在的计划一律 no-op（幂等）。同 turn 拒绝仍在上面的 requester 分支。
        if (!approved) return rejectPendingPlan(sessionId, planId)

        val inputLock = inputLockFor(sessionId)
        return inputLock.withLock { resumeApprovedPlan(sessionId, planId, inputLock) }
    }

    /**
     * APPROVAL 模式下 void_plan 的待批作废请求 resolve 入口（与 [resolvePlanApproval] 同款可执行/会话门禁）。
     * 批准：透传落盘的待批 voidReason 调 voidPlanById，真正作废并留痕；
     * 拒绝：计划保持原状、清掉待批 voidReason，发可区分的终态事件。
     */
    suspend fun resolveVoidRequest(
        sessionId: String,
        planId: String,
        approved: Boolean
    ): Boolean {
        DebugLog.info("TurnExec", "resolveVoidRequest: sessionId=$sessionId, planId=$planId, approved=$approved")
        if (workspaceResolver != null && !workspaceResolver.isExecutable(sessionId)) {
            DebugLog.info("TurnExec", "resolveVoidRequest: workspace not executable for $sessionId, gated")
            return false
        }
        val session = sessionStore.get(sessionId) ?: return false
        val planStore = planStoreForProjectOrNull(session.projectId) ?: return false
        val outcome = withContext(Dispatchers.IO) {
            val pending = planStore.load(planId)?.takeIf {
                it.sessionId == sessionId && !it.isTerminal && !it.voidReason.isNullOrBlank()
            } ?: return@withContext null
            if (approved) {
                val voided = planStore.voidPlanById(planId, pending.voidReason!!) ?: return@withContext null
                Pair(voided.id, pending.voidReason!!)
            } else {
                val kept = planStore.updatePlan(planId) { current ->
                    if (current.sessionId == sessionId && !current.isTerminal && !current.voidReason.isNullOrBlank())
                        current.copy(voidReason = null, voidRequestStatus = xyz.mederi.plan.VoidRequestStatus.REJECTED) else null
                } ?: return@withContext null
                Pair(kept.id, kept.version.toString())
            }
        } ?: return false
        if (approved) {
            eventBus.emit(MederiEvent(
                type = EventType.PLAN_PROGRESS,
                sessionId = sessionId,
                payload = mapOf(
                    "planId" to outcome.first,
                    "action" to "voided",
                    "reason" to outcome.second,
                ),
                timestamp = Instant.now().toString()
            ))
        } else {
            eventBus.emit(MederiEvent(
                type = EventType.PLAN_APPROVAL_RESOLVED,
                sessionId = sessionId,
                payload = mapOf(
                    "planId" to outcome.first,
                    "approved" to "false",
                    "requestKind" to "void",
                    "version" to outcome.second,
                ),
                timestamp = Instant.now().toString()
            ))
        }
        DebugLog.event("TurnExec", "void request resolved (planId=$planId, sessionId=$sessionId, approved=$approved)")
        return true
    }

    private suspend fun rejectPendingPlan(sessionId: String, planId: String): Boolean {
        val session = sessionStore.get(sessionId) ?: return false
        // 内存模式无可恢复的落盘计划：与跨 turn 批准一致，拒绝也直接 no-op。
        val planStore = planStoreForProjectOrNull(session.projectId) ?: return false
        val voided = withContext(Dispatchers.IO) {
            val draft = planStore.load(planId)?.takeIf {
                it.sessionId == sessionId && it.status == xyz.mederi.plan.PlanStatus.PENDING_APPROVAL
            } ?: return@withContext null
            planStore.voidPlan(draft, "用户跨 turn 拒绝：计划未获批准")
        } ?: return false
        xyz.mederi.tools.PlanTools.emitVoidedPlans(eventBus, sessionId, listOf(planId))

        eventBus.emit(MederiEvent(
            type = EventType.PLAN_APPROVAL_RESOLVED,
            sessionId = sessionId,
            payload = mapOf(
                "planId" to planId,
                "approved" to "false",
                "version" to voided.version.toString(),
            ),
            timestamp = java.time.Instant.now().toString()
        ))

        DebugLog.event("TurnExec", "cross-turn plan rejection (planId=$planId, sessionId=$sessionId)")
        return true
    }

    private suspend fun resumeApprovedPlan(sessionId: String, planId: String, inputLock: Mutex): Boolean {
        val session = sessionStore.get(sessionId) ?: return false
        // 内存模式无可恢复的落盘计划：跨 turn 批准直接 no-op，不启动新 turn。
        val planStore = planStoreForProjectOrNull(session.projectId) ?: return false
        val activation = withContext(Dispatchers.IO) {
            val draft = planStore.load(planId)?.takeIf {
                it.sessionId == sessionId && it.status == xyz.mederi.plan.PlanStatus.PENDING_APPROVAL
            } ?: return@withContext null
            checkTurnCanStart(session)
            planStore.approveDraft(draft)
        } ?: return false
        xyz.mederi.tools.PlanTools.emitVoidedPlans(eventBus, sessionId, activation.voidedPlanIds)

        eventBus.emit(MederiEvent(
            type = EventType.PLAN_APPROVAL_RESOLVED,
            sessionId = sessionId,
            payload = mapOf(
                "planId" to planId,
                "approved" to "true",
                "version" to activation.plan.version.toString(),
            ),
            timestamp = java.time.Instant.now().toString()
        ))

        DebugLog.event("TurnExec", "cross-turn plan approval (planId=$planId, sessionId=$sessionId)")

        // 内部消息：以 hiddenFromUi=true 落库，UI 投影清空渲染块（用户不可见），
        // AI 视图看到完整执行指令 + 上下文 Active Plan（APPROVED），据此启动执行。经 sendMessageInternal
        // 落库并启动新 turn（durable-first 由它保证）。
        val internalPrompt =
            "Plan '${activation.plan.title}' (id=$planId) has been approved by the user. " +
                "Execute it now: for each pending subtask, call generate_spec then subagent(SPAWN, planId=$planId, ...), " +
                "then verify_subtask. Do not re-create or re-ask for approval."
        val effectiveModel = session.aiModel
        val providerId = effectiveModel?.let { model ->
            providerManager.listWithoutKeys().firstOrNull { p -> p.models.any { it.id == model.id } }?.id
        }
        sendMessageInternal(
            sessionId,
            inputLock,
            SendMessageRequest(
                agentConfig = xyz.mederi.api.AgentConfig(
                    agentMode = session.agentMode,
                    aiModel = effectiveModel,
                    reasoningLevel = session.reasoningLevel
                ),
                parts = listOf(MessagePart.Text(internalPrompt)),
                // 内部消息轮沿用会话当前模型所属供应商记忆中的选定 key（无记忆则 null → 回落默认 key）
                apiKeyId = providerId?.let { apiKeyResolver.currentKeyId(it) }
            ),
            hiddenFromUi = true,
        )
        return true
    }

    /**
     * 计划待批准时用户直接继续对话：给挂起的 write_plan 工具调用补写一条中性
     * [xyz.mederi.tools.PlanTools.USER_REPLIED_NEUTRAL] ToolResult 落库。
     *
     * 背景：plan 工具悬在 approval requester 时，其 ToolCall 已由增量持久化落库，但结果未写。
     * 若直接 abort，下一轮 Koog 加载历史会看到"无结果的 tool call"而催模型补答；更糟的是
     * 旧路径把批准预置为 false，PlanTools 走"rejected → 问为什么"分支——两者都不是想要的。
     * 这里主动补写中性结果，让下一轮 AI 视图有完整工具循环且语义中立，确定性由主动落库保证
     * （abort 取消 plan 工具协程，其真实返回不会落盘）。
     */
    private suspend fun injectNeutralPlanToolResult(sessionId: String) {
        val history = historyStore.load(sessionId)
        val pendingCall = history.asReversed().firstNotNullOfOrNull { msg ->
            msg.parts.filterIsInstance<xyz.mederi.domain.model.MessagePart.ToolCall>()
                .firstOrNull { it.tool == xyz.mederi.tools.PlanTools.PLAN_TOOL }
        } ?: return
        historyStore.append(sessionId, xyz.mederi.domain.model.Message(
            id = "msg_${java.util.UUID.randomUUID().toString().take(8)}",
            sessionId = sessionId,
            role = xyz.mederi.domain.model.MessageRole.USER,
            parts = listOf(xyz.mederi.domain.model.MessagePart.ToolResult(
                id = pendingCall.id,
                tool = pendingCall.tool,
                output = xyz.mederi.tools.PlanTools.USER_REPLIED_NEUTRAL
            )),
            status = xyz.mederi.domain.model.MessageStatus.COMPLETED,
            createdAt = java.time.Instant.now().toString()
        ))
        DebugLog.event("TurnExec", "injected neutral ToolResult for pending write_plan call id=${pendingCall.id}")
    }

    /**
     * ask_user 挂起时用户直接继续对话：给挂起的 ask_user 工具调用补写一条 declined
     * ToolResult 落库（与 [injectNeutralPlanToolResult] 对称）。
     *
     * 背景：ask_user 工具悬在 QuestionRequester 时，其 ToolCall 已落库但结果未写。
     * 若直接 abort，下一轮 Koog 加载历史会看到"无结果的 tool call"，UI 也会误显"已回答"
     * （Pending 状态被 ToolCallsBlock 当作已回答）。这里主动补写 declined 结果，
     * 让下一轮 AI 视图有完整工具循环，UI 工具行正确显示"已拒绝回答"。
     */
    private suspend fun injectAskUserDeclinedToolResult(sessionId: String) {
        val history = historyStore.load(sessionId)
        val pendingCall = history.asReversed().firstNotNullOfOrNull { msg ->
            msg.parts.filterIsInstance<xyz.mederi.domain.model.MessagePart.ToolCall>()
                .firstOrNull { it.tool == "ask_user" }
        } ?: return
        historyStore.append(sessionId, xyz.mederi.domain.model.Message(
            id = "msg_${java.util.UUID.randomUUID().toString().take(8)}",
            sessionId = sessionId,
            role = xyz.mederi.domain.model.MessageRole.USER,
            parts = listOf(xyz.mederi.domain.model.MessagePart.ToolResult(
                id = pendingCall.id,
                tool = pendingCall.tool,
                output = "User declined to answer the questions."
            )),
            status = xyz.mederi.domain.model.MessageStatus.COMPLETED,
            createdAt = java.time.Instant.now().toString()
        ))
        DebugLog.event("TurnExec", "injected declined ToolResult for pending ask_user call id=${pendingCall.id}")
    }

    /**
     * 手动压缩对话历史。
     *
     * 创建一个 mini agent，只跑一个压缩节点：
     * 1. ChatMemory 从 HistoryStore 加载完整历史
     * 2. replaceHistoryWithTLDR 用 MederiCompressionStrategy 压缩
     * 3. ChatMemory 把压缩后的历史存回 HistoryStore（reconcile：插标记、不删历史）
     */
    suspend fun compressHistory(sessionId: String) {
        val session = sessionStore.get(sessionId)
            ?: throw NoSuchElementException("Session not found: $sessionId")

        if (session.status == SessionStatus.RUNNING) {
            throw IllegalStateException("Session $sessionId is running. Wait for it to complete or abort it first.")
        }

        val effectiveModel = session.aiModel
            ?: throw NoSuchElementException("No AI model selected for session $sessionId")
        val effectiveReasoningLevel = session.reasoningLevel
            ?: ReasoningLevel.NONE

        val provider = providerManager.listWithoutKeys()
            .firstOrNull { p -> p.models.any { it.id == effectiveModel.id } }
            ?: throw NoSuchElementException("Provider for model ${effectiveModel.id} not found")
        val model = provider.getModel(effectiveModel.id)
            ?: throw NoSuchElementException("Model not found: ${effectiveModel.id}")

        // 空转预检：在翻状态机（Working→Idle）之前判定「根本没有值得压的旧消息」。
        // 命中则直接返回——不发 Working 不再回 Idle，UI 不会闪一下，只收到一条 STATUS 事实。
        // 窗口口径与实际压缩一致（图片按当前模型能力剔除），判定逻辑与策略共用 planCompression。
        val window = HistoryStoreChatHistoryProvider.aiViewWindow(historyStore, session.id)
        val koogWindow = KoogMessageMapper.toKoogMessages(window, includeImages = model.supportsImages)
        val skipReason = manualCompactionSkipReason(koogWindow, model.contextWindow)
        if (skipReason != null) {
            DebugLog.event("TurnExec", "manual compaction skipped: reason=$skipReason")
            emit(sessionId, EventType.STATUS, payload = mapOf(
                "scope" to "compaction",
                "code" to "SKIPPED",
                "reason" to skipReason
            ))
            return
        }

        sessionStore.update(sessionId, SessionStatus.RUNNING)
        emit(sessionId, EventType.SESSION_UPDATED)

        var compressionFailure: Throwable? = null
        try {
            compressOnce(
                session = session,
                provider = provider,
                model = model,
                reasoningLevel = effectiveReasoningLevel,
                systemPrompt = SystemPrompts.build(session.agentMode),
                keepLastMessages = MANUAL_KEEP_LAST_MESSAGES
            )
        } catch (e: Throwable) {
            val record = ErrorCollector.collect(e, ErrorContext(
                phase = "compression",
                sessionId = sessionId
            ))
            // 压缩失败是 transient：emit 前更新 sessionStore，保证 emit() 内读到权威终态 IDLE
            sessionStore.update(sessionId, SessionStatus.IDLE)
            emit(sessionId, EventType.MESSAGE_ERROR, payload = record.toPayload())
            compressionFailure = e
        } finally {
            sessionStore.update(sessionId, SessionStatus.IDLE)
        }

        // 通知 UI 刷新消息列表
        if (compressionFailure == null) emit(sessionId, EventType.MESSAGE_COMPLETED, null)
        pendingSteerings[sessionId]?.peek()?.let { pending ->
            scope.launch { sendMessage(sessionId, pending.request) }
        }
        compressionFailure?.let { throw it }
    }

    /**
     * 压缩执行体：mini agent 跑压缩节点，TLDR 以 SUMMARY 标记写回 HistoryStore。
     * 不做 session 状态/事件管理（手动压缩与发送前压缩共用）。
     */
    private suspend fun compressOnce(
        session: xyz.mederi.domain.model.Session,
        provider: xyz.mederi.provider.domain.model.Provider,
        model: AIModel,
        reasoningLevel: ReasoningLevel,
        systemPrompt: String,
        apiKeyId: String? = null,
        keepLastMessages: Int? = null
    ) {
        compactingSessions.add(session.id)
        try {
            val resolvedKey = apiKeyResolver.resolve(provider.id, apiKeyId)
            val apiKey = resolvedKey.value

            // 轮询：resolved value 为 __rotate__ 时走重试换 key（与 runTurn 共用同一计数器）
            val client: ai.koog.prompt.executor.clients.LLMClient =
                if (apiKey == API_KEY_ROTATION_ID) {
                    val keys = providerManager.listKeys(provider.id)
                        .filter { it.id != API_KEY_ROTATION_ID }
                        .mapNotNull { k -> providerManager.getKeyValue(provider.id, k.id) }
                        .filter { it.isNotBlank() }
                    if (keys.isNotEmpty()) {
                        val counter = rotationCounters.computeIfAbsent(session.id) {
                            java.util.concurrent.atomic.AtomicInteger()
                        }
                        retryWrapped(
                            llmClientFactory(provider, keys[counter.getAndIncrement().mod(keys.size)]),
                            session.id,
                            provider,
                            retryDelegateProvider = {
                                llmClientFactory(provider, keys[counter.getAndIncrement().mod(keys.size)])
                            }
                        )
                    } else {
                        retryWrapped(llmClientFactory(provider, apiKey), session.id, provider)
                    }
                } else {
                    retryWrapped(llmClientFactory(provider, apiKey), session.id, provider)
                }
            val executor = PromptExecutorBuilder()
                .addClient(client)
                .build()

            val koogModel = KoogModelBuilder.build(model, provider.type)
            val params = KoogParamsBuilder.build(
                type = provider.type,
                reasoningLevel = reasoningLevel,
                reasoningParameter = provider.reasoningParameter,
                maxTokens = model.maxTokens,
                baseUrl = provider.baseUrl
            )

            val koogPrompt = prompt(session.id, params = params) {
                system(systemPrompt)
            }

            // Koog planner 每执行一个节点 iterations+1，超过 maxAgentIterations 抛
            // AIAgentMaxNumberOfIterationsReachedException。compressOnlyStrategy 要跑
            // nodeStart → nodeCompress → nodeFinish 共 3 个节点，1 必然抛错（压缩根本不会执行）。
            // 给足余量：10。
            val agentConfig = AIAgentConfig.builder()
                .model(koogModel)
                .prompt(koogPrompt)
                .maxAgentIterations(10)
                .serializer(mederiToolSerializer)
                .build()

            // 压缩与实际发送一致：图片按当前模型能力剔除
            val historyProvider = HistoryStoreChatHistoryProvider(historyStore, includeImages = model.supportsImages)

            val agent = AIAgent.builder()
                .promptExecutor(executor)
                .agentConfig(agentConfig)
                .graphStrategy(compressOnlyStrategy(MederiCompressionStrategy(
                    contextWindow = model.contextWindow,
                    keepLastMessages = keepLastMessages,
                    autoRecentKeepRatio = autoRecentKeepRatio(compactionThresholdPercent()),
                    eventBus = eventBus,
                    sessionId = session.id,
                    usagePersister = TurnIncrementalPersister(
                        session.id,
                        historyStore,
                        requestDiagnostics(session, provider, model, reasoningLevel)
                            .copy(apiKeyId = resolvedKey.keyId),
                        modelRequestStore = modelRequestStore,
                        usageOwnerSessionId = usageOwnerSessionId ?: session.id,
                        usageEventBus = usageEventBus,
                    ),
                )))
                .install(ChatMemory.Feature) { config ->
                    config.chatHistoryProvider = historyProvider
                }
                .build()

            agent.run("", sessionId = session.id)
        } finally {
            compactingSessions.remove(session.id)
            scope.launch {
                dispatchPendingEventMessages(session.id)
            }
        }
    }

    private data class TurnOutcome(val payload: Map<String, String>, val candidateMessageId: String?)
    private data class ResponseStreamItem(val messageId: String, val frame: StreamFrame? = null, val started: Boolean? = null,
        val eventType: EventType? = null, val payload: Map<String, String> = emptyMap())

    /** RF-02/R03：从 [ExecutionWorkspace] 构建不可序列化 [VerifiedWorkspaceRoot] 凭证。
     *  不静默降级——身份创建失败应抛异常，不返回 null 让调用方误认为无凭证。 */
    private fun buildVerifiedWorkspaceRoot(ws: xyz.mederi.workspace.ExecutionWorkspace): xyz.mederi.workspace.VerifiedWorkspaceRoot {
        val rel = if (ws.workingDirectory == ws.checkoutRoot) ""
            else java.io.File(ws.checkoutRoot).toPath().relativize(java.io.File(ws.workingDirectory).toPath()).toString()
        return xyz.mederi.workspace.VerifiedWorkspaceRoot.create(
            workspaceId = ws.workspaceId,
            projectId = ws.projectId,
            checkoutRoot = ws.checkoutRoot,
            projectRelativePath = rel,
            artifactDirectory = ws.artifactDirectory,
            gitCommonDirectory = ws.gitCommonDirectory,
            generation = ws.generation,
        )
    }

    private suspend fun runTurn(
        sessionId: String,
        inputText: String,
        userMessage: Message,
        commandSandbox: xyz.mederi.tools.sandbox.CommandSandbox,
        provider: xyz.mederi.provider.domain.model.Provider,
        model: AIModel,
        systemPrompt: String,
        reasoningLevel: ReasoningLevel,
        agentMode: AgentMode,
        verifiedWorkspaceRootProvider: () -> xyz.mederi.workspace.VerifiedWorkspaceRoot? = { null },
        directories: List<String>,
        planStore: xyz.mederi.plan.PlanStore?,
        notebook: xyz.mederi.plan.Notebook,
        planApprovalRequester: xyz.mederi.plan.PlanApprovalRequester,
        subagentRole: SubagentRole? = null,
        apiKeyId: String? = null,
        /** 本轮注入系统提示词的已激活 skill 名单（enabled 过滤后），随落库快照一起写入 assistant 消息。 */
        activeSkillNames: List<String> = emptyList(),
        /** Skill 中途装卸即时生效：每次 LLM 请求前重算系统提示词；null = 本轮 skills 不可变。 */
        refreshSystemPrompt: (suspend () -> Pair<String, List<String>>?)? = null,
        todoReminder: (suspend (List<ai.koog.prompt.message.Message>) -> TodoReminderInjection?)? = null,
    ): TurnOutcome? {
        val newContextWindowFlag = AtomicBoolean(false)
        val turnId = activeTurnIds[sessionId] ?: "turn_${UUID.randomUUID()}"
        val frameChannel = Channel<ResponseStreamItem>(Channel.UNLIMITED)
        // 流式传输异常（静默断流/消费异常）：流消费者写入，turn 收尾时随 MESSAGE_COMPLETED
        // 的 payload 传给 UI。内容不回滚（半截文本已生成/落库），只提示不完整。
        // streamWarning = 人类提示文本；streamWarningRecord = 结构化警告记录（ErrorCollector，走统一错误出口）
        val streamWarning = AtomicReference<String?>(null)
        val streamWarningRecord = AtomicReference<xyz.mederi.debug.ErrorRecord?>(null)

        val session = sessionStore.get(sessionId)
            ?: throw IllegalStateException("Session not found: $sessionId")
        val project = projectManager.get(session.projectId)
            ?: throw IllegalStateException("Project not found: ${session.projectId}")
        val execWs = inheritedWorkspace ?: workspaceResolver?.resolve(sessionId)
        // RF-07：为整个 turn 持有执行租约——归档/配额经 withManagementIntent 等待本租约归零后才
        // 快照（快照因此包含等待期间的 late writes），且租约持有期间不会删除 checkout。
        // 若归档管理意图正在运行，acquireExecutionLease 抛 WORKSPACE_BUSY，turn 无法开始（正确语义，不抑制）。
        val executionLease = execWs?.let { ws ->
            leaseManager?.acquireExecutionLease(ws.checkoutRoot)
        }

        val diffTracker = turnDiffTrackers.compute(sessionId) { _, existing ->
            if (existing != null && existing.workspaceId == execWs?.workspaceId) {
                existing
            } else {
                TurnDiffTracker(
                    sessionId = sessionId,
                    projectDirectories = directories,
                    workspaceId = execWs?.workspaceId,
                    checkoutRoot = execWs?.checkoutRoot,
                    projectRelativePath = null,
                    workspaceGeneration = execWs?.generation
                )
            }
        }!!
        // 注册进会话级注册表：本会话内子代理 turn 结束时把其文件改动合并进本 tracker
        // （子代理 diffStore 为 null，唯一出口就是这里；见 ParentDiffRegistry）。
        // 同一工作轮次的后续 runTurn 继续复用 tracker，注册同时会把父 turn 缺席期间暂存的子代理改动并进来。
        xyz.mederi.tools.diff.ParentDiffRegistry.register(sessionId, diffTracker)

        // clientRef 在 buildTurnAgent 创建 client 后写入，streamConsumer 读 End 帧时取诊断
        val clientRef = AtomicReference<ai.koog.prompt.executor.clients.LLMClient?>(null)
        val diagnosticsProvider: () -> StreamCloseDiagnostics? = {
            val c = clientRef.get()
            when (c) {
                is RetryableLLMClient -> (c.delegate() as? MederiOpenAILLMClient)?.lastStreamDiagnostics
                is MederiOpenAILLMClient -> c.lastStreamDiagnostics
                else -> null
            }
        }

        val streamConsumer = launchStreamConsumer(
            sessionId, frameChannel, streamWarning, streamWarningRecord,
            providerId = provider.id,
            providerName = provider.name,
            modelId = model.id,
            modelName = model.name,
            turnId = turnId,
            diagnosticsProvider = diagnosticsProvider
        )

        val diagnostics = requestDiagnostics(session, provider, model, reasoningLevel).copy(
            agentMode = agentMode.name,
            turnId = turnId,
            workStartedAt = workClocks[sessionId]?.startedAt,
            // 快照与系统提示词同源：直接用本轮 enabled 过滤后的注入名单，不读 session.activeSkills 全量。
            activeSkills = activeSkillNames,
        )
        val toolTimings = TurnToolTimings()
        // 发送链路与实际一致：图片按当前模型能力剔除（与压缩/预检估算一致）
        val historyProvider = TrackingHistoryProvider(
            HistoryStoreChatHistoryProvider(historyStore, diagnostics, toolTimings, includeImages = model.supportsImages)
        )

        // MCP 懒加载后端：每 turn 一个实例，连接按需建立并按服务名缓存，finally 统一关闭。
        // 不再在装配阶段预连所有 MCP server，也不再把 MCP schema 整包并入工具表。
        val mcpLazyTools = McpLazyTools(mcpConnector, mcpOnConnectionFailure)
        try {
            // 统一经 ApiKeyResolver 解析（显式归属命中→写记忆 / 记忆 / 默认 key 三级兜底；
            // 全无则抛 IllegalStateException，不静默伪装成功）
            val resolvedKey = apiKeyResolver.resolve(provider.id, apiKeyId)
            val apiKey = resolvedKey.value
            val ledgerDiagnostics = diagnostics.copy(apiKeyId = resolvedKey.keyId)

            // 轮询：resolved value 为 __rotate__ 时走重试换 key（首次用第一个，重试轮换下一个）
            val llmClient: ai.koog.prompt.executor.clients.LLMClient =
                if (apiKey == API_KEY_ROTATION_ID) {
                    val keys = providerManager.listKeys(provider.id)
                        .filter { it.id != API_KEY_ROTATION_ID }
                        .mapNotNull { k -> providerManager.getKeyValue(provider.id, k.id) }
                        .filter { it.isNotBlank() }
                    if (keys.isNotEmpty()) {
                        val counter = rotationCounters.computeIfAbsent(sessionId) {
                            java.util.concurrent.atomic.AtomicInteger()
                        }
                        retryWrapped(
                            llmClientFactory(provider, keys[counter.getAndIncrement().mod(keys.size)]),
                            sessionId,
                            provider,
                            retryDelegateProvider = {
                                llmClientFactory(provider, keys[counter.getAndIncrement().mod(keys.size)])
                            }
                        )
                    } else {
                        retryWrapped(llmClientFactory(provider, apiKey), sessionId, provider)
                    }
                } else {
                    retryWrapped(llmClientFactory(provider, apiKey), sessionId, provider)
                }

            DebugLog.section("TurnExec", "TurnExecutor.runTurn")
            DebugLog.data("TurnExec", "apiKey", "${apiKey.take(4)}****${apiKey.takeLast(4)}")
            DebugLog.data("TurnExec", "apiKeyId", apiKeyId)
            DebugLog.data("TurnExec", "inputText", "'$inputText'")
            DebugLog.data("TurnExec", "provider.type", provider.type)
            DebugLog.data("TurnExec", "provider.baseUrl", provider.baseUrl)

            preflightCompressionIfNeeded(session, provider, model, reasoningLevel, systemPrompt, apiKeyId)

            val questionRequester = xyz.mederi.question.QuestionRequester(sessionId, eventBus)
            questionRequesters[sessionId] = questionRequester

            // AGENTS.md 子树懒发现：loader 发现 + 会话级去重 registry（v1 内存态，
            // 重启后首个访问会重复注入一次，可接受）。read/list 工具访问触发。
            val executionPermissions = xyz.mederi.tools.sandbox.ExecutionPermissions(
                sandboxManager, directories, approvalConversationId ?: sessionId, sessionId,
                projectId = session.projectId,
                verifiedWorkspaceRootProvider = verifiedWorkspaceRootProvider,
            )
            val agentsDiscovery = xyz.mederi.tools.AgentsSubtreeDiscovery { accessedPath ->
                val found = agentsFileLoader.discoverSubtree(directories.first(), accessedPath)
                    ?: return@AgentsSubtreeDiscovery null
                if (!executionPermissions.readPolicy().allowsRead(java.io.File(found.path).canonicalFile.toPath())) {
                    return@AgentsSubtreeDiscovery null
                }
                val seen = agentsDiscovered.computeIfAbsent(sessionId) { ConcurrentHashMap.newKeySet() }
                if (seen.add(found.path)) found else null
            }

            // 自定义工具：每轮 turn 从全局注册表收集新实例（UI 层启动装配阶段 register 工厂闭包）
            val customTools = CustomToolRegistry.buildAll()

            // 用户拍板：turn 开始建影子仓基线；失败只记日志，绝不阻断 turn 主流程。
            val shadowProjectId = session.projectId
            val shadowService = shadowRepoService
            if (shadowService != null && shadowProjectId != null && directories.isNotEmpty()) {
                runCatching { shadowService.ensureRepo(shadowProjectId, directories.first()) }
                    .onFailure { DebugLog.error("TurnExec", "shadow ensureRepo failed: ${it.message}", it) }
            }

            val toolRegistry = ToolFactory.build(
                executionPermissions = executionPermissions,
                toolNames = ToolFactory.ALL_TOOL_NAMES,
                directories = directories,
                sessionId = sessionId,
                historyStore = historyStore,
                eventBus = eventBus,
                modelContextWindow = model.contextWindow,
                newContextWindowFlag = newContextWindowFlag,
                diffTracker = diffTracker,
                subagentManager = subagentManager,
                browserTaskService = browserTaskManager,
                aiModel = model,
                reasoningLevel = reasoningLevel,
                projectId = session.projectId,
                questionRequester = questionRequester,
                agentMode = agentMode,
                subagentRole = subagentRole,
                // 助理会话（sessionType 由 API 层创建会话时声明，助理模式 D2）纯聊天工具面：仅 SUBAGENT + ASK_USER。
                // 模式只读声明字段，core 不按项目归属猜模式（2026-12-09 用户裁定）；
                // subagentRole!=null（子代理）必须排除。
                isAssistantSession = subagentRole == null && session.sessionType != SessionType.WORK,
                planApprovalRequester = planApprovalRequester,
                planStore = planStore,
                notebook = notebook,
                commandSandbox = commandSandbox,
                sessionStore = sessionStore,
                mcpLazyTools = mcpLazyTools,
                customTools = customTools,
                agentsDiscovery = agentsDiscovery,
                onFileTouched = onFileTouched,
                apiKeyId = apiKeyId,
                subagentConfigManager = subagentConfigManager,
                skills = skills,
                backgroundTaskManager = backgroundTaskManager,
                leaseManager = leaseManager,
                requirementManager = requirementManager,
                projectDocStore = projectDocStore,
                browserOpenDisplaySessionId = approvalConversationId ?: sessionId
            )

            val incrementalPersister = TurnIncrementalPersister(sessionId, historyStore, ledgerDiagnostics, eventBus, toolTimings,
                turnId = turnId,
                includeImages = model.supportsImages,
                workStartedAt = workClocks[sessionId]?.startedAt,
                responseBoundary = { id, started -> frameChannel.trySend(ResponseStreamItem(id, started = started)) },
                consumeInput = { item -> consumeSteering(sessionId, item) },
                modelRequestStore = modelRequestStore,
                usageOwnerSessionId = usageOwnerSessionId ?: sessionId,
                usageEventBus = usageEventBus,
            )

            val agent = buildTurnAgent(
                sessionId = sessionId,
                provider = provider,
                llmClient = llmClient,
                model = model,
                reasoningLevel = reasoningLevel,
                systemPrompt = systemPrompt,
                toolRegistry = toolRegistry,
                historyProvider = historyProvider,
                toolTimings = toolTimings,
                frameChannel = frameChannel,
                streamWarning = streamWarning,
                incrementalPersister = incrementalPersister,
                refreshSystemPrompt = if (refreshSystemPrompt != null) {
                    // 落库诊断快照同步走到最新名单：装卸后随后的消息记录最新 activeSkills
                    {
                        refreshSystemPrompt.invoke()?.also { (_, names) ->
                            incrementalPersister.updateActiveSkills(names)
                        }?.first
                    }
                } else null,
                todoReminder = todoReminder,
                clientRef = clientRef
            )

            DebugLog.event("TurnExec", "agent.run() starting...")
            agent.run(MEDERI_INPUT_PERSISTED, sessionId = sessionId)
            DebugLog.event("TurnExec", "agent.run() completed")
            frameChannel.close()
            streamConsumer.join()

            if (newContextWindowFlag.get()) {
                newContextWindowFlag.set(false)
                // new_context 只截断 AI 视图：插入压缩标记，标记前的历史保留在库里、UI 可见
                HistoryStoreChatHistoryProvider.insertMarker(
                    historyStore,
                    sessionId,
                    "TLDR: 用户开启了新上下文。\n\n此前的对话内容已归档，不再发送给 AI。"
                )
                emit(sessionId, EventType.SESSION_UPDATED)
            }

            // 计算本轮 diff 追踪与变更摘要（严格针对本轮 Turn）
            diffTracker.captureSnapshot()
            DebugLog.event("TurnExec", "diffTracker snapshot captured")
            // 用户拍板：按 turn 边界提交——只有正常完成的 turn 才提交；异常/取消不提交，改动留到下次成功 turn。
            if (shadowService != null && shadowProjectId != null && directories.isNotEmpty()) {
                runCatching {
                    val hash = shadowService.commitTurn(sessionId, subagentRole?.name, directories.first())
                    if (hash != null) DebugLog.event("TurnExec", "shadow commit: $hash")
                }.onFailure { DebugLog.error("TurnExec", "shadow commitTurn failed: ${it.message}", it) }
            }
            val lastMsgId = incrementalPersister.lastAssistantMessageId.get()
                ?: historyStore.load(sessionId).lastOrNull { it.role == MessageRole.ASSISTANT }?.id
            val turnDiff = diffTracker.buildDiff(lastMsgId, Instant.now().toString())
            diffStore?.save(turnDiff)
            DebugLog.event("TurnExec", "diffStore saved with messageId=$lastMsgId, changes=${turnDiff.changes.size}")
            // 子代理 turn：diffStore 为 null，TurnDiff 唯一出口——回传给父级合并进父 turn 的 tracker
            onTurnDiff?.invoke(turnDiff)

            val turnDiffSummary: TurnDiffSummary? = turnDiff.toSummaryOrNull()

            if (turnDiffSummary != null && lastMsgId != null) {
                runCatching {
                    historyStore.updateMessage(sessionId, lastMsgId) { it.copy(turnDiffSummary = turnDiffSummary) }
                    DebugLog.event("TurnExec", "updated last assistant message with turnDiffSummary: ${turnDiffSummary.files.size} files")
                }.onFailure { e ->
                    DebugLog.error("TurnExec", "failed to update last assistant message with turnDiffSummary: ${e.message}", e)
                }
            }

            val warning = streamWarning.get()
            val warningRecord = streamWarningRecord.get()
            val payload = mutableMapOf("turnId" to turnId)
            if (warningRecord != null) {
                val record = warningRecord as xyz.mederi.debug.ErrorRecord
                payload.putAll(record.toPayload())
                payload["warning"] = warning ?: ""
            } else if (warning != null) {
                payload["warning"] = warning
            }
            if (turnDiffSummary != null) {
                payload["turnDiffSummary"] = Json.Default.encodeToString(TurnDiffSummary.serializer(), turnDiffSummary)
                if (lastMsgId != null) {
                    payload["diffMessageId"] = lastMsgId
                }
            }

            val lastResponse = lastMsgId?.let { id -> historyStore.load(sessionId).firstOrNull { it.id == id } }
            val candidate = lastResponse?.takeIf { streamWarning.get() == null && it.isCompleteDeliverable() }?.id
            if (candidate == null && streamWarning.get() == null) {
                // 长度截断/空响应等既不交付，也必须给用户一个可见原因。
                val reason = lastResponse?.finishReason ?: "missing finish reason"
                val textChars = lastResponse?.parts?.filterIsInstance<MessagePart.Text>()?.sumOf { it.text.length } ?: 0
                val reasoningChars = lastResponse?.parts?.filterIsInstance<MessagePart.Reasoning>()
                    ?.sumOf { part -> part.content.sumOf { it.length } + part.summary.orEmpty().sumOf { it.length } } ?: 0
                val toolCalls = lastResponse?.parts?.count { it is MessagePart.ToolCall } ?: 0
                val explanation = if (lastResponse?.needsEmptyResponseContinuation() == true)
                    "供应商已停止生成，但没有有效正文" else "模型未生成完整回复"
                val record = ErrorCollector.collect(
                    IllegalStateException("$explanation（finishReason=$reason, textChars=$textChars, reasoningChars=$reasoningChars, toolCalls=$toolCalls），请补充指令或继续。"),
                    ErrorContext(phase = "response_completion", sessionId = sessionId,
                        providerId = provider.id, providerName = provider.name, modelId = model.id, modelName = model.name)
                )
                payload.putAll(record.toPayload())
            }
            // SSE 正常关闭但缺结束标记也属于断流，必须经过同一个恢复入口。
            if (warningRecord?.failureMode == ErrorCollector.FailureMode.PREMATURE_CLOSE ||
                warningRecord?.failureMode == ErrorCollector.FailureMode.NETWORK_ERROR
            ) {
                throw TurnContinuationSignal(payload, IllegalStateException(warning ?: "Stream interrupted"))
            }
            if (candidate == null && lastResponse?.needsEmptyResponseContinuation() == true) {
                // stop 仅表示本次生成停止；纯推理/空正文不代表交付，允许同会话补发一次 Continue。
                throw TurnContinuationSignal(payload, IllegalStateException("Normal finish without deliverable text"),
                    continueWithoutOutput = true)
            }
            if (candidate == null) {
                sessionStore.update(sessionId, SessionStatus.IDLE)
                emit(sessionId, EventType.MESSAGE_ERROR, payload = payload)
                return null
            }
            return TurnOutcome(payload, candidate)

        } catch (e: kotlinx.coroutines.CancellationException) {
            DebugLog.event("TurnExec", "runTurn cancelled: ${e.message}")
            withContext(NonCancellable) {
                frameChannel.close(e)
                streamConsumer.join()
                sessionStore.update(sessionId, SessionStatus.IDLE)
                // 取消/中止同样要把已经发生的文件改动留进 Diff：
                // 挂到最后一条 assistant 消息并随 MESSAGE_ERROR（UI 回查落库数据）展示。
                diffTracker.captureSnapshot()
                val cancelledLastMsgId = historyStore.load(sessionId)
                    .lastOrNull { it.role == MessageRole.ASSISTANT }?.id
                val cancelledDiff = diffTracker.buildDiff(cancelledLastMsgId, Instant.now().toString())
                val cancelledSummary = cancelledDiff.toSummaryOrNull()
                if (cancelledSummary != null) {
                    runCatching { diffStore?.save(cancelledDiff) }
                        .onFailure { DebugLog.error("TurnExec", "cancelled diff save failed: ${it.message}", it) }
                    onTurnDiff?.invoke(cancelledDiff)
                    if (cancelledLastMsgId != null) {
                        runCatching {
                            historyStore.updateMessage(sessionId, cancelledLastMsgId) {
                                it.copy(turnDiffSummary = cancelledSummary)
                            }
                        }.onFailure { DebugLog.error("TurnExec", "cancelled diff attach failed: ${it.message}", it) }
                    }
                }
                val record = ErrorCollector.collect(
                    kotlinx.coroutines.CancellationException("用户中止了对话"),
                    ErrorContext(phase = "abort", sessionId = sessionId)
                )
                val payload = record.toPayload().toMutableMap()
                if (cancelledSummary != null) {
                    payload["turnDiffSummary"] = Json.Default.encodeToString(TurnDiffSummary.serializer(), cancelledSummary)
                    cancelledLastMsgId?.let { payload["diffMessageId"] = it }
                }
                emit(sessionId, EventType.MESSAGE_ERROR, payload = payload)
            }
            throw e
        } catch (e: TurnContinuationSignal) {
            throw e // 已收集的断流诊断原样交给外层有限续写，避免重新分类丢失原因。
        } catch (e: Throwable) {
            DebugLog.event("TurnExec", "runTurn error: ${e::class.simpleName}: ${e.message}")
            frameChannel.close(e)
            streamConsumer.join()
            val errorContext = ErrorContext(
                phase = "turn_execution",
                sessionId = sessionId,
                providerId = provider.id,
                providerName = provider.name,
                modelId = model.id,
                modelName = model.name
            )
            // 模型响应数据非法：沿 cause 链（有限层 + 引用防环）找标记，先记录首次失败诊断，
            // 再把脱敏反馈与原始失败交给循环自动重试一次；此处不设状态、不 emit MESSAGE_ERROR。
            val visited = ArrayList<Throwable>(8)
            var current: Throwable? = e
            var dataFailure: ModelResponseDataException? = null
            while (current != null && visited.size < 8) {
                val node = current
                if (node is ModelResponseDataException) {
                    dataFailure = node
                    break
                }
                if (visited.any { it === node }) break
                visited.add(node)
                current = node.cause
            }
            if (dataFailure != null) {
                val original = dataFailure.original
                val record = ErrorCollector.collect(original, errorContext)
                val errorPayload = record.toPayload().toMutableMap().apply {
                    streamWarning.get()?.let { put("warning", it) }
                }
                val feedback = ModelResponseFeedback.forInvalidResponse(dataFailure.jsonRecord)
                DebugLog.event("TurnExec", "模型响应数据非法（session $sessionId）：已注入 Harness 反馈并自动重试一次")
                throw TurnModelDataSignal(errorPayload, feedback, original)
            }
            val record = ErrorCollector.collect(e, errorContext)
            val errorPayload = record.toPayload().toMutableMap().apply {
                streamWarning.get()?.let { put("warning", it) }
            }
            // 断流自愈：PREMATURE_CLOSE 不在此 emit MESSAGE_ERROR，重抛给 auto-continue 循环决策
            // （已有半截 token 则追加 "Continue" 续写；清理已在重抛前完成——frameChannel.close + streamConsumer.join）
            if (record.failureMode == ErrorCollector.FailureMode.PREMATURE_CLOSE ||
                record.failureMode == ErrorCollector.FailureMode.NETWORK_ERROR) {
                throw TurnContinuationSignal(
                    errorPayload, e,
                    continueWithoutOutput = record.networkErrorType == IncompleteStreamException::class.simpleName,
                )
            }
            if (RetryableLLMClient.isTransientError(e) || record.severity == ErrorSeverity.RECOVERABLE) {
                // 限流/网关过载/网络中断 = 环境态：重试已耗尽或流中途中断，属于可恢复状态，session 保持 IDLE
                // （用户稍后重发即可），不把会话标成 ERROR
                sessionStore.update(sessionId, SessionStatus.IDLE)
                emit(sessionId, EventType.MESSAGE_ERROR, payload = errorPayload)
            } else {
                sessionStore.update(sessionId, SessionStatus.ERROR)
                emit(sessionId, EventType.MESSAGE_ERROR, payload = errorPayload)
            }
        } finally {
            // RF-07：释放执行租约（必须在所有工具/子代理完成之后、不得早于收尾清理）。
            executionLease?.close()
            sandboxManager.cancelExecution(sessionId)
            questionRequesters.remove(sessionId)?.cancelAll()
            planApprovalRequesters.remove(sessionId)?.cancelAll()
            // diff 追踪注销统一放在工作轮次真正结束处（clearTurnDiffTracking）：
            // 子代理仍在后台时本轮尚未结束，注册必须保留，子代理完成才能把改动合并进本轮 tracker。
            try {
                mcpLazyTools.closeAll()
            } catch (e: Exception) {
                DebugLog.error("TurnExec", "关闭按需 MCP 连接失败: ${e.message}", e)
            }

        }
        return null
    }


    /**
     * 流式帧消费循环：把 Koog StreamFrame 转成 MESSAGE_DELTA 事件推给 UI。
     * 逐帧只计数（StreamTimingLog），每秒打一条 progress、结束时打汇总，
     * 用于判别"渐进到达"还是"瞬间爆发"（duration≈0 即爆发）。
     * 同时把 delta 粒度/类型交错记入 [StreamTrace]（内存 ring，导出即排查，不刷终端）：
     * "一字母一行" = delta 逐字符分片或 reasoning/text 交替，close 时自动给出 suspicion 结论。
     */
    private fun launchStreamConsumer(
        sessionId: String,
        frameChannel: Channel<ResponseStreamItem>,
        streamWarning: AtomicReference<String?>,
        streamWarningRecord: AtomicReference<xyz.mederi.debug.ErrorRecord?>,
        providerId: String,
        providerName: String,
        modelId: String,
        modelName: String,
        turnId: String,
        diagnosticsProvider: () -> StreamCloseDiagnostics? = { null }
    ) = scope.launch {
        val timing = StreamTimingLog("SSE-Timing", "delta frames")
        val traceSession = StreamTrace.beginSession(sessionId)
        // 主 turn 的 MESSAGE_DELTA(text/reasoning) 与子代理流一样经 batcher 120ms 合并再发射，
        // 避免每帧直发事件（30-60/秒）打满下游观察管道；其余事件类型是屏障——
        // 合并器先冲刷 pending 旧文本再原样发出，事件顺序保证不变（见 SubagentProgressBatch）。
        val batcher = SubagentProgressBatch()
        suspend fun emitBatched(type: EventType, messageId: String?, payload: Map<String, String>) {
            val event = MederiEvent(type, sessionId, messageId, payload, Instant.now().toString())
            for (frame in batcher.add(event)) {
                emit(frame.sessionId, frame.type, frame.messageId, frame.payload)
            }
        }
        var exitNote = "drained"
        try {
            for (item in frameChannel) {
                if (item.eventType != null) {
                    emitBatched(item.eventType!!, item.messageId, item.payload + ("turnId" to turnId))
                    continue
                }
                if (item.started != null) {
                    // 响应边界事件带上发出请求的供应商/模型显示名：UI 流式占位消息据此在
                    // response_started 当帧即显示名字，无需等 MESSAGE_COMPLETED 回查落库。
                    emitBatched(EventType.MESSAGE_DELTA, item.messageId,
                        mapOf(
                            "type" to if (item.started) "response_started" else "response_completed",
                            "turnId" to turnId,
                            "providerName" to providerName,
                            "modelName" to modelName,
                        ))
                    continue
                }
                val frame = item.frame ?: continue
                when (frame) {
                    is StreamFrame.TextDelta -> {
                        timing.sample(frame.text.length)
                        frame.text.takeIf { it.isNotEmpty() }?.let {
                            StreamTrace.delta(traceSession, "text", it.length)
                            emitBatched(EventType.MESSAGE_DELTA, item.messageId,
                                mapOf("type" to "text", "content" to it, "turnId" to turnId))
                        }
                    }
                    is StreamFrame.ReasoningDelta -> {
                        timing.sample(frame.text?.length ?: 0)
                        // summary-only delta（Responses API 的 reasoning summary）以前被整体丢弃，
                        // 现在与 text 一样作为 reasoning 内容转发（UI 只关心推理文本流）
                        val reasoning = frame.text?.takeIf { it.isNotEmpty() }
                            ?: frame.summary?.takeIf { it.isNotEmpty() }
                        reasoning?.let {
                            StreamTrace.delta(traceSession, "reasoning", it.length)
                            emitBatched(EventType.MESSAGE_DELTA, item.messageId,
                                mapOf("type" to "reasoning", "content" to it, "turnId" to turnId))
                        }
                    }
                    is StreamFrame.ToolCallDelta -> {
                        // 续片 delta（deepseek 分片：id/name 空只有 args 增量）不发事件，
                        // 避免空壳 TOOL_CALL 污染 UI 流式视图。完整调用由 onToolCallStarting 带 real args 发。
                        if (frame.name.isNullOrBlank()) continue
                        timing.sample(frame.content?.length ?: 0)
                        DebugLog.debug("Frame", "ToolCallDelta: name=${frame.name}, contentLen=${frame.content?.length ?: 0}")
                        emitBatched(EventType.MESSAGE_DELTA, item.messageId,
                            mapOf("type" to "tool_call", "turnId" to turnId, "name" to frame.name!!,
                                "content" to (frame.content ?: ""), "state" to "running"))
                    }
                    is StreamFrame.ToolCallComplete -> {
                        // 碎片续片（id/name 空）是 Koog builder 挤兑 pending 槽的副产品，
                        // 不是真实调用——toAssistantMessageSafe 会合并续片 args 到首个命名调用。
                        if (frame.name.isNullOrBlank()) continue
                        timing.sample()
                        DebugLog.event(
                            "Frame",
                            "ToolCallComplete: name=${frame.name}, argsLen=${frame.content?.length ?: 0}, " +
                                "argsPreview=${frame.content?.take(120)}"
                        )
                        emitBatched(EventType.MESSAGE_DELTA, item.messageId,
                            mapOf("type" to "tool_call", "turnId" to turnId, "name" to frame.name!!,
                                "content" to frame.content, "state" to "completed"))
                    }
                    is StreamFrame.End -> {
                        // End 也是轮次边界（tool loop 每轮一个 End）。finishReason 为空/空白的 End
                        // = 上游没给收尾标记（SSE 连接断开时 lines() flow 正常结束、emitEnd
                        // 无有效 finishReason）→ turn 会"成功"收尾但回复被静默截断。
                        // 生成 WARNING 级 ErrorRecord 走统一错误出口（ErrorBoard），并留人类提示文本。
                        if (frame.finishReason.isNullOrBlank()) {
                            val diag = diagnosticsProvider()
                            val summary = "流式连接提前中断：服务器关闭连接但未发送结束标记" +
                                "（已接收 ${traceSession.deltaCount} 帧 / ${traceSession.charCount} 字符）"
                            streamWarning.compareAndSet(null, summary)
                            streamWarningRecord.compareAndSet(
                                null,
                                ErrorCollector.collectWarning(
                                    message = summary,
                                    detail = diag?.summary(),
                                    context = ErrorContext(
                                        phase = "streaming",
                                        sessionId = sessionId,
                                        providerId = providerId,
                                        providerName = providerName,
                                        modelId = modelId,
                                        modelName = modelName
                                    )
                                )
                            )
                            StreamTrace.record(
                                "Stream.Summary",
                                mapOf("event" to "end-no-finish-reason", "id" to sessionId,
                                    "deltas" to traceSession.deltaCount.toString(),
                                    "chars" to traceSession.charCount.toString())
                            )
                        }
                        DebugLog.event("Frame", "End frame: finishReason=${frame.finishReason}")
                    }
                    else -> {}
                }
            }
            DebugLog.event("Frame", "frameChannel drained (consumer loop exit)")
        } catch (e: kotlinx.coroutines.CancellationException) {
            exitNote = "cancelled: ${e.message}"
            throw e
        } catch (e: Throwable) {
            exitNote = "error: ${e::class.simpleName}: ${e.message}"
            val record = ErrorCollector.collect(e, ErrorContext(
                phase = "streaming",
                sessionId = sessionId,
                providerId = providerId,
                providerName = providerName,
                modelId = modelId,
                modelName = modelName
            ))
            val warning = "流式中断：${record.formatShortMessage()}" +
                "（已接收 ${traceSession.deltaCount} 帧 / ${traceSession.charCount} 字符）"
            streamWarning.compareAndSet(null, warning)
            streamWarningRecord.compareAndSet(null, record)
        } finally {
            // 流结束（drained/异常/取消）冲刷 batcher 里 pending 的合并文本尾，不丢最后一截；
            // emit 内部自捕异常，不会掩盖原始退出路径。
            batcher.flushNow()?.let { tail ->
                emit(tail.sessionId, tail.type, tail.messageId, tail.payload)
            }
            StreamTrace.closeSession(traceSession, note = exitNote)
            timing.close()
        }
    }

    /**
     * 发送前压缩（pre-flight）：已占用上下文 > 阈值（默认 20%）窗口时，
     * 先压缩（生成 TLDR、插标记）再发送。保证到达 AI 的第一个请求就不携带
     * 臃肿历史——压缩发生在请求之前，而不是超限请求发出之后。
     * durable-first 后用户消息已在 [HistoryStoreChatHistoryProvider.aiViewWindow] 窗口内，
     * 直接按窗口估算即可，不再单独累加新消息 token。
     * 自动压缩走 token 预算规划（keepLastMessages = null）。
     * 若压缩失败或压缩后仍超出窗口硬上限，直接抛出异常阻断本轮，由 runTurn 统一上报并停止对话，
     * 严禁带着超限上下文继续发给 LLM。
     */
    private suspend fun preflightCompressionIfNeeded(
        session: xyz.mederi.domain.model.Session,
        provider: xyz.mederi.provider.domain.model.Provider,
        model: AIModel,
        reasoningLevel: ReasoningLevel,
        systemPrompt: String,
        apiKeyId: String? = null
    ) {
        val contextWindow = model.contextWindow ?: return
        // 上下文占用口径（空窗口 / SUMMARY 分支等）统一由唯一真理源给出
        val usedTokens = aiViewContextUsedTokens(historyStore, session.id, model.supportsImages)
        val budget = (contextWindow * (compactionThresholdPercent() / 100.0)).toInt()
        if (usedTokens <= budget) return

        DebugLog.event(
            "TurnExec",
            "pre-flight compression triggered: used=$usedTokens > budget=$budget"
        )
        compressOnce(
            session = session,
            provider = provider,
            model = model,
            reasoningLevel = reasoningLevel,
            systemPrompt = systemPrompt,
            apiKeyId = apiKeyId,
            keepLastMessages = null
        )

        val remainingTokens = aiViewContextUsedTokens(historyStore, session.id, model.supportsImages)
        if (remainingTokens > contextWindow) {
            throw IllegalStateException("Context window exceeded after compression: $remainingTokens > $contextWindow tokens")
        }
    }

    private fun requestDiagnostics(
        session: xyz.mederi.domain.model.Session,
        provider: xyz.mederi.provider.domain.model.Provider,
        model: AIModel,
        reasoningLevel: ReasoningLevel,
    ) = MessageDiagnostics(
        providerId = provider.id,
        providerName = provider.name,
        providerEndpoint = usageProviderEndpoint(provider.baseUrl, provider.type),
        providerModelId = model.providerModelId,
        modelsDevKey = provider.modelsDevKey,
        modelId = model.id,
        modelName = model.name,
        reasoningLevel = reasoningLevel.name,
        agentMode = session.agentMode.name,
        projectId = session.projectId,
    )

    /**
     * 限流/临时故障无限重试包装，由用户停止取消。
     * 按供应商设置（autoRetryEnabled + retryMaxDelaySeconds）实时驱动：
     * 开关关=不重试；null=全局默认区间；0=无延迟立即重试；N≥1=随机 1~N 秒。
     * 设置经 settingsProvider 在每次重试决策时从 ProviderManager（唯一真理源）实时读取——
     * turn 运行中用户改设置立即生效，不等下个 turn 重建 client。
     * [retryDelegateProvider] 非 null 时，重试换 key（用于 API Key 轮询）。
     */
    private fun retryWrapped(
        client: ai.koog.prompt.executor.clients.LLMClient,
        sessionId: String,
        provider: xyz.mederi.provider.domain.model.Provider,
        retryDelegateProvider: (() -> ai.koog.prompt.executor.clients.LLMClient?)? = null
    ): ai.koog.prompt.executor.clients.LLMClient {
        return RetryableLLMClient(
            delegate = client,
            // 每次重试决策实时读唯一真理源（ProviderManager）：turn 运行中改设置立即生效；
            // 供应商被删（get 为 null）或读取失败时回退 turn 启动时的快照值。
            settingsProvider = {
                val current = runCatching { providerManager.get(provider.id) }.getOrNull()
                resolveProviderRetrySettings(
                    autoRetryEnabled = current?.autoRetryEnabled ?: provider.autoRetryEnabled,
                    retryMaxDelaySeconds = current?.retryMaxDelaySeconds ?: provider.retryMaxDelaySeconds,
                )
            },
            statusBus = eventBus,
            sessionIdProvider = { sessionId },
            retryDelegateProvider = retryDelegateProvider
        )
    }

    /** 会话级轮询计数器（内存态，重启归零） */
    private val rotationCounters = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicInteger>()

    /** 组装本轮对话 agent：client/executor/model/params/prompt/config + 工具注册表 + 压缩/流式安装 */
    private fun buildTurnAgent(
        sessionId: String,
        provider: xyz.mederi.provider.domain.model.Provider,
        llmClient: ai.koog.prompt.executor.clients.LLMClient,
        model: AIModel,
        reasoningLevel: ReasoningLevel,
        systemPrompt: String,
        toolRegistry: ToolRegistry,
        historyProvider: TrackingHistoryProvider,
        toolTimings: TurnToolTimings,
        frameChannel: Channel<ResponseStreamItem>,
        streamWarning: AtomicReference<String?>,
        incrementalPersister: TurnIncrementalPersister,
        refreshSystemPrompt: (suspend () -> String?)? = null,
        todoReminder: (suspend (List<ai.koog.prompt.message.Message>) -> TodoReminderInjection?)? = null,
        clientRef: AtomicReference<ai.koog.prompt.executor.clients.LLMClient?> = AtomicReference(null)
    ): AIAgent<String, String> {
        val client = llmClient
        clientRef.set(client)
        DebugLog.data("TurnExec", "client", client::class.simpleName)

        val executor: PromptExecutor = PromptExecutorBuilder()
            .addClient(client)
            .build()

        val koogModel = KoogModelBuilder.build(model, provider.type)
        DebugLog.data("TurnExec", "koogModel.id", koogModel.id)
        DebugLog.data("TurnExec", "koogModel.provider", koogModel.provider)
        DebugLog.data("TurnExec", "koogModel.capabilities", koogModel.capabilities)

        val params = KoogParamsBuilder.build(
            type = provider.type,
            reasoningLevel = reasoningLevel,
            reasoningParameter = provider.reasoningParameter,
            maxTokens = model.maxTokens,
            baseUrl = provider.baseUrl
        )
        DebugLog.data("TurnExec", "params", params::class.simpleName)
        DebugLog.data("TurnExec", "params.temperature", (params as? ai.koog.prompt.params.LLMParams)?.temperature)
        DebugLog.data("TurnExec", "params.maxTokens", params.maxTokens)
        when (params) {
            is ai.koog.prompt.executor.clients.openai.OpenAIChatParams -> {
                DebugLog.data("TurnExec", "params.reasoningEffort", params.reasoningEffort)
                DebugLog.data("TurnExec", "params.additionalProperties", params.additionalProperties)
            }
            is ai.koog.prompt.executor.clients.openai.OpenAIResponsesParams -> {
                DebugLog.data("TurnExec", "params.reasoning", params.reasoning)
                DebugLog.data("TurnExec", "params.additionalProperties", params.additionalProperties)
            }
            is ai.koog.prompt.executor.clients.google.GoogleParams -> {
                DebugLog.data("TurnExec", "params.thinkingConfig", params.thinkingConfig)
            }
        }

        val koogPrompt = prompt(sessionId, params = params) {
            system(systemPrompt)
        }
        DebugLog.data("TurnExec", "koogPrompt messages count", koogPrompt.messages.size)

        val agentConfig = AIAgentConfig.builder()
            .model(koogModel)
            .prompt(koogPrompt)
            .maxAgentIterations(3000)
            .serializer(mederiToolSerializer)
            .build()
        DebugLog.data("TurnExec", "agentConfig.maxAgentIterations", 3000)
        DebugLog.data("TurnExec", "agentConfig.serializer", mederiToolSerializer::class.simpleName)

        // 构建压缩配置（仅当模型有 contextWindow 时启用）
        val compressionConfig = model.contextWindow?.let { contextWindow ->
            HistoryCompressionConfig(
                isHistoryTooBig = { prompt: ai.koog.prompt.Prompt ->
                    // 与 UI 上下文百分比同源：API 报告的真实 prompt tokens 优先，
                    // 端点不报告 inputTokens 时才回退加权估算（统一在 TokenEstimator）
                    val usedTokens = contextUsedTokens(prompt.messages)
                    // 上下文越满注意力越分散，阈值留出发送前压缩的判定余量
                    usedTokens > (contextWindow * (compactionThresholdPercent() / 100.0)).toInt()
                },
                compressionStrategy = MederiCompressionStrategy(
                    contextWindow = contextWindow,
                    autoRecentKeepRatio = autoRecentKeepRatio(compactionThresholdPercent()),
                    eventBus = eventBus,
                    sessionId = sessionId,
                    onCompactionStart = { compactingSessions.add(sessionId) },
                    onCompactionEnd = { compactingSessions.remove(sessionId) },
                    usagePersister = incrementalPersister,
                ),
                retrievalModel = null
            )
        }

        return AIAgent.builder()
            .promptExecutor(executor)
            .agentConfig(agentConfig)
            .toolRegistry(toolRegistry)
            .graphStrategy(
                if (compressionConfig != null) {
                    mederiSingleRunStrategyWithCompression(
                        compressionConfig, incrementalPersister,
                        pollSteering = { pollSteering(sessionId) },
                        refreshSystemPrompt = refreshSystemPrompt,
                        todoReminder = todoReminder,
                    )
                } else {
                    mederiSingleRunStrategy(
                        incrementalPersister,
                        pollSteering = { pollSteering(sessionId) },
                        refreshSystemPrompt = refreshSystemPrompt,
                        todoReminder = todoReminder,
                    )
                }
            )
            .install(ChatMemory.Feature) { config ->
                config.chatHistoryProvider = historyProvider
                // system 提示词不持久化（它是 Prompt 配置，非对话历史），
                // 但每次请求必须把它拼到 messages 最前，否则 ChatMemory 用历史覆盖后会丢失 system，
                // 导致 OpenAI 前缀缓存失效（命中率掉到 0）。
                config.addPreProcessor(object : ChatMemoryPreProcessor {
                    override fun preprocess(messages: List<ai.koog.prompt.message.Message>): List<ai.koog.prompt.message.Message> =
                        if (messages.firstOrNull() is ai.koog.prompt.message.Message.System) messages
                        else listOf(ai.koog.prompt.message.Message.System(systemPrompt, RequestMetaInfo.create(KoogClock.System))) + messages
                })
            }
            .install(EventHandler.Feature) { config ->
                config.onLLMStreamingFrameReceived { eventContext ->
                    // 逐帧只转发给 frameChannel，不逐帧打日志（速率/时间戳由 StreamTimingLog 汇总）
                    incrementalPersister.currentResponseId.get()?.takeUnless { sessionId in compactingSessions }?.let { id ->
                        frameChannel.trySend(ResponseStreamItem(id, frame = eventContext.streamFrame))
                    }
                }
                config.onLLMStreamingFailed { eventContext ->
                    // ErrorCollector 内部完成日志 + 历史记录；agent 会抛错走 runTurn 的 catch（MESSAGE_ERROR）
                    ErrorCollector.collect(eventContext.error, ErrorContext(
                        phase = "streaming_failed",
                        sessionId = sessionId
                    ))
                    frameChannel.close(eventContext.error)
                }
                config.onToolCallStarting { eventContext ->
                    toolTimings.onStarting(eventContext.toolCallId)
                    DebugLog.event("EventHandler", "onToolCallStarting: tool=${eventContext.toolName}, toolCallId=${eventContext.toolCallId}")
                    val responseId = incrementalPersister.currentResponseId.get()
                    if (responseId != null) frameChannel.trySend(ResponseStreamItem(responseId,
                        eventType = EventType.TOOL_CALLED, payload = mapOf(
                            "tool" to eventContext.toolName,
                            "toolCallId" to (eventContext.toolCallId ?: ""),
                            // 必须走标准 JSON 序列化：Koog JSONObject.toString() 是手拼的
                            // （字符串值原样包引号、不转义内部引号/反斜杠），命令里带 " 或 \ 会产出
                            // 非法 JSON，导致 UI 端 ToolArgParser 解析失败、工具目标显示丢失。
                            "args" to Json.Default.encodeToString(eventContext.toolArgs.toKotlinxJsonElement())
                        )))
                }
                config.onToolCallCompleted { eventContext ->
                    toolTimings.onCompleted(eventContext.toolCallId)
                    DebugLog.event("EventHandler", "onToolCallCompleted: tool=${eventContext.toolName}, toolCallId=${eventContext.toolCallId}")
                    val responseId = incrementalPersister.currentResponseId.get()
                    if (responseId != null) frameChannel.trySend(ResponseStreamItem(responseId,
                        eventType = EventType.TOOL_RESULT, payload = mapOf(
                            "tool" to eventContext.toolName,
                            "toolCallId" to (eventContext.toolCallId ?: ""),
                            // 必须走 formatToolResultOutput（与上方 args 的修复同源）：Koog
                            // JSONLiteral.toString() 对字符串字面量包引号且不转义内部引号，
                            // ask_user 返回的 JSON 字符串会产出非法 JSON，UI 端 parseAskItems
                            // 解析失败后回退把整串塞进 Q1（已回答显示错乱）。
                            "output" to formatToolResultOutput(eventContext.toolResult),
                            "isError" to "false"
                        )))
                }
                config.onToolCallFailed { eventContext ->
                    toolTimings.onFailed(eventContext.toolCallId, eventContext.message)
                    ErrorCollector.collect(
                        RuntimeException(eventContext.message),
                        ErrorContext(
                            phase = "tool_call",
                            sessionId = sessionId,
                            toolName = eventContext.toolName
                        )
                    )
                    val responseId = incrementalPersister.currentResponseId.get()
                    if (responseId != null) frameChannel.trySend(ResponseStreamItem(responseId,
                        eventType = EventType.TOOL_RESULT, payload = mapOf(
                            "tool" to eventContext.toolName,
                            "toolCallId" to (eventContext.toolCallId ?: ""),
                            "output" to eventContext.message,
                            "isError" to "true"
                        )))
                }
            }
            .build()
    }

    private suspend fun emit(
        sessionId: String,
        type: EventType,
        messageId: String? = null,
        payload: Map<String, String> = emptyMap()
    ) {
        try {
            val clock = workClocks[sessionId]?.takeIf {
                val requestedTurn = payload["turnId"]
                if (requestedTurn != null) requestedTurn == it.turnId
                else activeTurnIds[sessionId] == it.turnId || activeJobs.containsKey(sessionId)
            }
            val endsWork = clock != null && (type == EventType.MESSAGE_ERROR ||
                type == EventType.MESSAGE_COMPLETED && !hasPendingSubagentWork(sessionId))
            val effectiveClock = if (endsWork) {
                workClocks.computeIfPresent(sessionId) { _, current ->
                    if (current.turnId == clock!!.turnId && current.completedAt == null)
                        current.copy(completedAt = System.currentTimeMillis()) else current
                }
            } else clock
            val clockPayload = if (effectiveClock != null) {
                if (endsWork) historyStore.updateHistory(sessionId) { messages ->
                    messages.map { message ->
                        if (message.turnId == effectiveClock.turnId) message.copy(
                            workStartedAt = effectiveClock.startedAt, workCompletedAt = effectiveClock.completedAt
                        ) else message
                    }
                }
                buildMap {
                    put("turnId", effectiveClock.turnId)
                    put("workStartedAt", effectiveClock.startedAt.toString())
                    effectiveClock.completedAt?.let { put("workCompletedAt", it.toString()) }
                }
            } else emptyMap()
            val timedPayload = payload + clockPayload
            // MESSAGE_ERROR：读 sessionStore 权威终态注入 payload，消费端（MederiAiCore / ServerAiCore /
            // SnapshotReducer）统一读 payload["finalStatus"] 映射，不再各自读 sessionStore 或硬编码。
            val enrichedPayload = if (type == EventType.MESSAGE_ERROR) {
                val ss = try { sessionStore.get(sessionId)?.status } catch (_: Exception) { null }
                if (ss != null) timedPayload + ("finalStatus" to ss.name) else timedPayload
            } else {
                timedPayload
            }
            DebugLog.debug("EventBus", "emit: type=$type, sessionId=$sessionId, messageId=$messageId, payload keys=${enrichedPayload.keys}")
            eventBus.emit(
                MederiEvent(
                    type = type,
                    sessionId = sessionId,
                    messageId = messageId,
                    payload = enrichedPayload,
                    timestamp = Instant.now().toString()
                )
            )
        } catch (e: Throwable) {
            DebugLog.error("EventBus", "Failed to emit event $type for session $sessionId: ${e.message}", e)
        }
    }

    private fun handleSubagentTerminalEvent(event: MederiEvent) {
        val parentSessionId = event.sessionId
        if (parentSessionId.isBlank()) return

        val agentId = event.payload["agentId"]
        if (agentId in suppressedSubagentTerminals) return
        val msgText = formatSubagentEventMessage(event)
        DebugLog.event("TurnExec", "handleSubagentTerminalEvent: session=$parentSessionId, agentId=${event.payload["agentId"]}, type=${event.type}")

        val list = pendingEventMessages.computeIfAbsent(parentSessionId) {
            java.util.Collections.synchronizedList(mutableListOf())
        }
        list.add(msgText)
        agentId?.let(observedSubagentTerminals::add)

        // 异步尝试调度：dispatchPendingEventMessages 内部持锁检查会话是否空闲
        scope.launch {
            dispatchPendingEventMessages(parentSessionId)
        }
    }

    private fun handleBackgroundTaskTerminalEvent(event: MederiEvent) {
        val parentSessionId = event.sessionId
        if (parentSessionId.isBlank()) return

        val msgText = formatBackgroundTaskEventMessage(event)
        DebugLog.event("TurnExec", "handleBackgroundTaskTerminalEvent: session=$parentSessionId, taskId=${event.payload["taskId"]}, type=${event.type}")

        val list = pendingEventMessages.computeIfAbsent(parentSessionId) {
            java.util.Collections.synchronizedList(mutableListOf())
        }
        list.add(msgText)

        scope.launch {
            dispatchPendingEventMessages(parentSessionId)
        }
    }

    private fun handleBrowserTaskTerminalEvent(event: MederiEvent) {
        val parentSessionId = event.sessionId
        if (parentSessionId.isBlank()) return

        val msgText = formatBrowserTaskEventMessage(event)
        DebugLog.event("TurnExec", "handleBrowserTaskTerminalEvent: session=$parentSessionId, taskId=${event.payload["taskId"]}, type=${event.type}")

        val list = pendingEventMessages.computeIfAbsent(parentSessionId) {
            java.util.Collections.synchronizedList(mutableListOf())
        }
        list.add(msgText)

        scope.launch {
            dispatchPendingEventMessages(parentSessionId)
        }
    }

    private fun formatBrowserTaskEventMessage(event: MederiEvent): String {
        val eventTypeStr = when (event.type) {
            EventType.BROWSER_TASK_COMPLETED -> "browser_task_completed"
            EventType.BROWSER_TASK_ERROR -> "browser_task_error"
            EventType.BROWSER_TASK_STOPPED -> "browser_task_stopped"
            else -> "browser_task_event"
        }
        val taskId = event.payload["taskId"] ?: "unknown"
        val status = event.payload["status"] ?: "UNKNOWN"
        val role = event.payload["role"] ?: SubagentRole.BROWSER_OPERATOR.name
        val reportPath = event.payload["reportPath"]
        val summary = event.payload["message"] ?: event.payload["summary"].orEmpty()

        return buildString {
            appendLine("""<event_message type="$eventTypeStr" agentId="$taskId" status="$status">""")
            appendLine("Role: $role")
            if (!reportPath.isNullOrBlank()) {
                appendLine("ReportPath: $reportPath")
            }
            if (summary.isNotBlank()) {
                appendLine("Summary:")
                appendLine(summary)
            }
            append("</event_message>")
        }
    }

    private fun formatSubagentEventMessage(event: MederiEvent): String {
        val eventTypeStr = when (event.type) {
            EventType.SUBAGENT_COMPLETED -> "subagent_completed"
            EventType.SUBAGENT_ERROR -> "subagent_error"
            EventType.SUBAGENT_STOPPED -> "subagent_stopped"
            else -> "subagent_event"
        }
        val agentId = event.payload["agentId"] ?: "unknown"
        val status = event.payload["status"] ?: "UNKNOWN"
        val role = event.payload["role"] ?: "AGENT"
        val reportPath = event.payload["reportPath"]
        val planId = event.payload["planId"]
        val subtaskIndex = event.payload["subtaskIndex"]
        val result = if (event.type == EventType.SUBAGENT_ERROR) {
            xyz.mederi.tools.subagent.subagentErrorReport(event.payload)
        } else event.payload["result"].orEmpty()

        return buildString {
            appendLine("""<event_message type="$eventTypeStr" agentId="$agentId" status="$status">""")
            appendLine("Role: $role")
            if (planId != null && subtaskIndex != null) {
                appendLine("Subtask: Subtask $subtaskIndex (planId: $planId, index: $subtaskIndex)")
            }
            if (!reportPath.isNullOrBlank()) {
                appendLine("ReportPath: $reportPath")
            }
            if (result.isNotBlank()) {
                appendLine("Summary:")
                appendLine(result)
            }
            // 注意：这里只写状态事实（role/reportPath/summary），不得追加任何指令/警告行——
            // 指令统一由静态系统提示词承载，
            // 动态注入只挂状态（AGENTS §5.6）。
            append("</event_message>")
        }
    }

    private fun formatBackgroundTaskEventMessage(event: MederiEvent): String {
        val eventTypeStr = when (event.type) {
            EventType.BACKGROUND_TASK_COMPLETED -> "background_task_completed"
            EventType.BACKGROUND_TASK_ERROR -> "background_task_error"
            EventType.BACKGROUND_TASK_STOPPED -> "background_task_stopped"
            else -> "background_task_event"
        }
        val taskId = event.payload["taskId"] ?: "unknown"
        val taskType = event.payload["taskType"] ?: "unknown"
        val status = event.payload["status"] ?: "UNKNOWN"
        val command = event.payload["command"]
        val description = event.payload["description"]
        val exitCode = event.payload["exitCode"]
        val output = event.payload["output"].orEmpty()

        return buildString {
            appendLine("""<event_message type="$eventTypeStr" taskId="$taskId" taskType="$taskType" status="$status">""")
            if (taskType == "timer") {
                appendLine("⏰ Timer fired: ${description ?: ""}")
            } else {
                appendLine("Background command completed: ${command ?: ""}")
                if (exitCode != null) appendLine("Exit code: $exitCode")
                if (output.isNotBlank()) {
                    appendLine("Output:")
                    appendLine(output)
                }
            }
            append("</event_message>")
        }
    }

    private suspend fun dispatchPendingEventMessages(sessionId: String) {
        eventMessageLock.withLock {
            val list = pendingEventMessages[sessionId]
            if (list.isNullOrEmpty()) return

            val session = sessionStore.get(sessionId) ?: return
            if (compactingSessions.contains(sessionId)) {
                DebugLog.debug("TurnExec", "dispatchPendingEventMessages: session $sessionId is compacting, deferring dispatch")
                return
            }
            if (session.status == SessionStatus.RUNNING || activeJobs[sessionId]?.isActive == true) {
                DebugLog.debug("TurnExec", "dispatchPendingEventMessages: session $sessionId is RUNNING, deferring dispatch")
                return
            }

            // 仍有 RUNNING 子代理时延后派发：等全部终态事件聚合（多个子代理并发完成时，
            // 前面的终态事件会先入队；若此时就冲刷，父代理会被中间状态唤醒多次）。
            // 不加定时器、不轮询——最后一个子代理完成发终态事件 → handleSubagentTerminalEvent
            // → 再次调本方法，此时 runningCount 为 0 才真正派发。
            val runningSubagents = subagentManager.runningCountForSession(sessionId)
            if (runningSubagents > 0) {
                DebugLog.debug("TurnExec", "dispatchPendingEventMessages: $sessionId has $runningSubagents running subagent(s), deferring dispatch")
                return
            }

            // 仍有 RUNNING 后台任务时延后派发：等其终态事件一起聚合（与子代理同语义）
            val runningBackgroundTasks = backgroundTaskManager.runningCountForSession(sessionId)
            if (runningBackgroundTasks > 0) {
                DebugLog.debug("TurnExec", "dispatchPendingEventMessages: $sessionId has $runningBackgroundTasks running background task(s), deferring dispatch")
                return
            }

            // 工作区门禁：迁移中或未就绪时禁止内部续跑，保留在队列中
            if (workspaceResolver != null && !workspaceResolver.isExecutable(sessionId)) {
                DebugLog.debug("TurnExec", "dispatchPendingEventMessages: workspace not executable for $sessionId, deferring dispatch")
                return
            }

            val messagesToDispatch = synchronized(list) {
                val copy = list.toList()
                list.clear()
                copy
            }
            if (messagesToDispatch.isEmpty()) return

            val combinedText = messagesToDispatch.joinToString("\n\n")
            val effectiveModel = session.aiModel
            if (effectiveModel == null) {
                DebugLog.error("TurnExec", "dispatchPendingEventMessages failed: no aiModel configured for session $sessionId")
                return
            }
            val providerId = providerManager.listWithoutKeys()
                .firstOrNull { p -> p.models.any { it.id == effectiveModel.id } }?.id

            val request = SendMessageRequest(
                agentConfig = AgentConfig(
                    agentMode = session.agentMode,
                    aiModel = effectiveModel,
                    reasoningLevel = session.reasoningLevel
                ),
                parts = listOf(MessagePart.Text(combinedText)),
                // 事件唤醒续轮沿用会话当前模型所属供应商记忆中的选定 key（无记忆则 null → 回落默认 key）
                apiKeyId = providerId?.let { apiKeyResolver.currentKeyId(it) }
            )

            try {
                DebugLog.event("TurnExec", "dispatchPendingEventMessages: dispatching ${messagesToDispatch.size} event message(s) to session $sessionId")
                sendMessage(sessionId, request)
            } catch (e: IllegalStateException) {
                DebugLog.info("TurnExec", "dispatchPendingEventMessages busy ($sessionId), requeueing: ${e.message}")
                synchronized(list) {
                    list.addAll(0, messagesToDispatch)
                }
            } catch (e: Throwable) {
                DebugLog.error("TurnExec", "dispatchPendingEventMessages failed for $sessionId: ${e.message}", e)
            }
        }
    }
}

/** 与已落库消息同源的请求统计。供应商未报告的字段保持缺失。 */
internal fun extractUsagePayload(message: Message): Map<String, String> = buildMap {
    message.inputTokens?.let { put("inputTokens", it.toString()) }
    message.outputTokens?.let { put("outputTokens", it.toString()) }
    message.cachedTokens?.let { put("cachedTokens", it.toString()) }
    message.cacheWriteTokens?.let { put("cacheWriteTokens", it.toString()) }
    message.providerId?.let { put("providerId", it) }
    message.providerName?.let { put("providerName", it) }
    message.providerEndpoint?.let { put("providerEndpoint", it) }
    message.modelId?.let { put("modelId", it) }
    message.providerModelId?.let { put("providerModelId", it) }
    message.modelsDevKey?.let { put("modelsDevKey", it) }
    message.modelName?.let { put("modelName", it) }
    message.reasoningLevel?.let { put("reasoningLevel", it) }
    message.apiKeyId?.let { put("apiKeyId", it) }
    message.modelRequestPurpose?.let { put("modelRequestPurpose", it) }
}

/** 仅保存可展示的 API 路由。保留路径大小写，省略 URL 上的认证和查询参数。 */
internal fun usageProviderEndpoint(baseUrl: String, type: ProviderType): String? {
    val url = try {
        URI(baseUrl.trim())
    } catch (_: URISyntaxException) {
        return null
    }
    val scheme = url.scheme?.lowercase(Locale.ROOT)
    if (scheme != "https" && scheme != "http") return null
    val host = url.host?.lowercase(Locale.ROOT) ?: return null
    val port = url.port.takeUnless { it < 0 || it == if (scheme == "https") 443 else 80 }
    val path = url.rawPath.orEmpty().trimEnd('/')
    val route = when (type) {
        ProviderType.OPENAI_CHAT -> "chat/completions"
        ProviderType.OPENAI_RESPONSES -> "responses"
        ProviderType.GOOGLE -> "models"
    }
    return buildString {
        append(scheme)
        append("://")
        append(host)
        port?.let { append(':').append(it) }
        append(path)
        append('/')
        append(route)
    }
}

/** 完整交付以统一完成语义判断；截断/过滤/未知结束不能作为最终答案。 */
internal fun Message.isCompleteDeliverable(): Boolean =
    finishReason?.lowercase() in setOf("stop", "completed", "end_turn") &&
        parts.any { it is MessagePart.Text && it.text.isNotBlank() } &&
        parts.none { it is MessagePart.ToolCall }

/** 正常停止却无可交付正文：与 length/error/待执行工具调用区分，才允许空输出续写。 */
internal fun Message.needsEmptyResponseContinuation(): Boolean =
    finishReason?.lowercase() in setOf("stop", "completed", "end_turn") &&
        parts.none { it is MessagePart.Text && it.text.isNotBlank() } &&
        parts.none { it is MessagePart.ToolCall }

/** 把一次 TurnDiff 归约成 UI 摘要；无任何文件变更时返回 null（不出 Diff 卡）。 */
private fun xyz.mederi.tools.diff.TurnDiff.toSummaryOrNull(): TurnDiffSummary? {
    if (changes.isEmpty()) return null
    val fileSummaries = changes.map { change ->
        val (add, del) = countChanges(change.before, change.after)
        FileDiffSummary(
            path = change.path,
            status = change.status,
            additions = add,
            deletions = del
        )
    }
    return TurnDiffSummary(
        files = fileSummaries,
        totalAdditions = fileSummaries.sumOf { it.additions },
        totalDeletions = fileSummaries.sumOf { it.deletions }
    )
}
