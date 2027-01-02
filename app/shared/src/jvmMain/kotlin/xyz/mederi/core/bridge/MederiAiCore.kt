package xyz.mederi.core.bridge

import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import xyz.mederi.AppInfo
import xyz.mederi.Mederi
import xyz.mederi.api.AgentConfig
import xyz.mederi.api.CreateSessionRequest
import xyz.mederi.api.RenameSessionRequest
import xyz.mederi.api.SendMessageRequest
import xyz.mederi.api.SessionApi
import xyz.mederi.config.MederiIdentity
import xyz.mederi.config.MederiPaths
import xyz.mederi.core.autotitle.SessionTitleService
import xyz.mederi.core.contract.models.ChatGptAuthState
import xyz.mederi.core.contract.models.ChatGptUsage
import xyz.mederi.core.contract.models.CHATGPT_USAGE_API_UNAVAILABLE
import xyz.mederi.core.contract.AiCore
import xyz.mederi.core.contract.SandboxStatusInfo
import xyz.mederi.core.contract.withPendingInteractionStatus
import xyz.mederi.core.contract.models.ExecutionApprovalRequest
import xyz.mederi.core.contract.models.ExecutionPermissionMode
import xyz.mederi.core.contract.models.SandboxSettings
import xyz.mederi.core.contract.dto.ChatPromptInput
import xyz.mederi.core.contract.dto.ConversationSnapshot
import xyz.mederi.core.contract.dto.ConversationState
import xyz.mederi.core.contract.dto.UpdateConversationSettingsInput
import xyz.mederi.core.contract.dto.CreateCustomProviderInput
import xyz.mederi.core.contract.dto.MessagesPage
import xyz.mederi.core.contract.dto.RawMessageDto
import xyz.mederi.core.contract.dto.CreateProjectInput
import xyz.mederi.core.contract.dto.ProviderUpdateInput
import xyz.mederi.core.contract.models.ApiKeyOption
import xyz.mederi.core.contract.models.BackgroundTaskInfo
import xyz.mederi.core.contract.models.ChatMessage
import xyz.mederi.core.contract.models.Conversation
import xyz.mederi.core.contract.models.ConversationStatus
import xyz.mederi.core.contract.models.CoreEvent
import xyz.mederi.core.contract.models.CostSummary
import xyz.mederi.core.contract.models.McpServerItem
import xyz.mederi.core.contract.models.McpServerStatus
import xyz.mederi.core.contract.models.SkillItem
import xyz.mederi.core.contract.models.FileDiff
import xyz.mederi.core.contract.models.ModelOption
import xyz.mederi.core.contract.models.Project
import xyz.mederi.core.contract.models.QuestionRequest
import xyz.mederi.core.contract.models.AddRequirementInput
import xyz.mederi.core.contract.models.RequirementItemDto
import xyz.mederi.core.contract.models.RequirementRevisionDto
import xyz.mederi.core.contract.models.RequirementSummaryDto
import xyz.mederi.core.contract.models.UpdateRequirementInput
import xyz.mederi.core.contract.models.ProviderConfig
import xyz.mederi.core.contract.models.ProtocolType
import xyz.mederi.core.contract.models.AgentOption
import xyz.mederi.core.contract.models.ProcessStats
import xyz.mederi.core.contract.models.TokenUsage
import xyz.mederi.core.contract.models.UsageStatistics
import xyz.mederi.core.contract.models.ProjectDocumentSummary
import xyz.mederi.core.contract.models.ProjectDocCenterDoc
import xyz.mederi.core.contract.models.ProjectDocCenterItem
import xyz.mederi.core.contract.models.ProjectDocRevision
import xyz.mederi.core.contract.models.SubagentConfigItem
import xyz.mederi.core.contract.models.SubagentGlobalSettings
import xyz.mederi.core.contract.models.SubagentReportDto
import xyz.mederi.core.contract.models.UpdateSubagentConfigInput
import xyz.mederi.core.contract.models.UpdateSubagentGlobalSettingsInput
import xyz.mederi.browser.BrowserConstants
import xyz.mederi.browser.BrowserKind
import xyz.mederi.browser.BrowserRegistry
import xyz.mederi.browser.obscura.ObscuraBinaryLocator
import xyz.mederi.browser.obscura.ObscuraCdpClient
import xyz.mederi.browser.obscura.ObscuraCdpControl
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.domain.model.EventType
import xyz.mederi.domain.model.Session
import xyz.mederi.debug.DebugLog
import xyz.mederi.project.ProjectManager
import xyz.mederi.provider.domain.model.Provider
import xyz.mederi.provider.domain.model.ProviderAuthentication
import xyz.mederi.provider.domain.model.ReasoningParameter
import xyz.mederi.provider.infrastructure.koog.retry.LlmRetryConfig

/** 会话最近一次终态错误的瞬态登记（内存态，不持久化；MESSAGE_ERROR 写入，MESSAGE_COMPLETED/新 turn 清除）。 */
data class LastSessionError(
    val errorMessage: String?,
    val errorId: String?,
    val errorDiagnostic: String?,
    val isStreamInterrupted: Boolean,
    val atMs: Long,
)

/** 从 MESSAGE_ERROR 事件 payload 解析 LastSessionError（payload 键与 SnapshotReducer 读取的一致：error/errorId/fullDiagnostic/failureMode）。 */
internal fun lastErrorFromPayload(payload: Map<String, String>): LastSessionError {
    // 与公共 reducer 一致：切会话/遥端重新取快照不能把主动取消重新显示成错误。
    val cancelled = payload["errorCategory"] == "CANCELLED"
    return LastSessionError(
        errorMessage = if (cancelled) null else payload["error"],
        errorId = if (cancelled) null else payload["errorId"],
        errorDiagnostic = if (cancelled) null else payload["fullDiagnostic"],
        isStreamInterrupted = !cancelled && payload["failureMode"] == "PREMATURE_CLOSE",
        atMs = xyz.mederi.currentTimeMillis(),
    )
}

/**
 * MESSAGE_ERROR 事件到达时按权威会话状态决定侧边栏状态点：
 * - sessionStore 状态为 ERROR（非 transient，不可恢复）→ ConversationStatus.Error（红点）
 * - sessionStore 状态为 IDLE（transient 可恢复，如限流重试耗尽）→ ConversationStatus.Idle（蓝点）
 * - 其他/读取失败 → 保守回退 Error（保持可见，不静默）
 */
internal fun mapMessageErrorToStatus(sessionStatus: xyz.mederi.domain.model.SessionStatus): ConversationStatus =
    when (sessionStatus) {
        xyz.mederi.domain.model.SessionStatus.ERROR -> ConversationStatus.Error
        xyz.mederi.domain.model.SessionStatus.IDLE -> ConversationStatus.Idle
        else -> ConversationStatus.Error
    }

/**
 * 按字符串名映射 MESSAGE_ERROR payload 中的 finalStatus 字段（core 侧 SessionStatus.name）。
 * 用于 MederiAiCore 读 payload["finalStatus"] 时的 string→ConversationStatus 映射；
 * ServerAiCore / SnapshotReducer（commonMain）各自用 when(string) 内联。
 */
internal fun mapMessageErrorToStatusByName(statusName: String): ConversationStatus =
    when (statusName) {
        "ERROR" -> ConversationStatus.Error
        "IDLE" -> ConversationStatus.Idle
        else -> ConversationStatus.Error
    }

/**
 * 助理会话列表重查门禁：只放行「会话列表数据可能变化」的生命周期事件。
 * 显式排除 MESSAGE_DELTA / STATUS / SUBAGENT_PROGRESS / BROWSER_* / TOOL_* 等高频事件——
 * 流式期间每个 delta 都触发 sessions.list() 全量 SQL + 分区映射是纯浪费（ac4）。
 */
internal fun isAssistantListRelevantEvent(type: EventType): Boolean = when (type) {
    EventType.SESSION_CREATED,
    EventType.SESSION_UPDATED,
    EventType.MESSAGE_COMPLETED,
    EventType.MESSAGE_ERROR,
    EventType.SUBAGENT_COMPLETED,
    EventType.SUBAGENT_ERROR,
    EventType.SUBAGENT_STOPPED,
    EventType.SUBAGENT_DISCARDED -> true
    else -> false
}

/** 需求看板重查门禁：只有 REQUIREMENTS_CHANGED 才会变更 data.db requirements 表。 */
internal fun isRequirementsRelevantEvent(type: EventType): Boolean =
    type == EventType.REQUIREMENTS_CHANGED

/** 项目计划重查门禁：计划状态/子任务进度变化的三类事件，高频流式事件不触发整表重拉。 */
internal fun isProjectPlansRelevantEvent(type: EventType): Boolean = when (type) {
    EventType.PLAN_PROGRESS,
    EventType.PLAN_APPROVAL_REQUESTED,
    EventType.PLAN_APPROVAL_RESOLVED,
    EventType.PLAN_VOID_REQUESTED -> true
    else -> false
}

/** 水合：error 为 null 时原样返回，否则把错误字段写进快照。 */
internal fun hydrateLastError(snapshot: ConversationSnapshot, error: LastSessionError?): ConversationSnapshot {
    if (error == null) return snapshot
    return snapshot.copy(
        errorMessage = error.errorMessage,
        errorId = error.errorId,
        errorDiagnostic = error.errorDiagnostic,
        errorIsStreamInterrupted = error.isStreamInterrupted,
    )
}

/**
 * 跨会话累计统计的 apiKeyName 回填：账本只存 keyId，展示名取当前供应商配置。
 * 已删 Key / 旧记录无 Key（null）/ 轮询（"__rotate__"）join 不到 → apiKeyName 保持 null，由 UI 回落 keyId。
 */
internal fun joinApiKeyNames(
    statistics: UsageStatistics,
    providers: List<ProviderConfig>,
): UsageStatistics {
    val keyNames = providers.associate { provider -> provider.id to provider.apiKeys.associate { it.id to it.name } }
    return statistics.copy(
        groups = statistics.groups.map { group ->
            group.copy(apiKeyName = group.apiKeyId?.let { id -> keyNames[group.providerId]?.get(id) })
        }
    )
}

/** core 域模型 PendingQuestion → 契约 QuestionRequest（只做字段映射，不补默认值）。 */
internal fun xyz.mederi.question.PendingQuestion.toContract(conversationId: String): QuestionRequest =
    QuestionRequest(
        id = questionId,
        conversationId = conversationId,
        questions = questions.map { q ->
            QuestionRequest.Question(
                id = q.id,
                prompt = q.prompt,
                description = q.description,
                options = q.options,
                multiSelect = q.multiSelect,
            )
        },
    )

/**
 * 基于真实 Mederi core 的 [AiCore] 实现。
 *
 * 负责：
 * - Mederi 实例生命周期管理
 * - core 领域模型 → UI contract 模型的实时转换
 * - Project / Provider / Conversation 的 StateFlow 维护
 * - 会话事件聚合为 [ConversationSnapshot]
 */
class MederiAiCore(
    override val configDir: String,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val retryMinDelayMs: Long? = null,
    private val retryMaxDelayMs: Long? = null,
    private val builtinSkillSource: xyz.mederi.skills.OfficialSkillSource? = null,
    /**
     * 测试传 true：初始化不做启动期网络同步（内置 skill 同步 + models.dev 模型目录拉取），测试不出网。
     * 生产不传（照常同步）。
     */
    private val disableStartupNetwork: Boolean = false,
) : AiCore {

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val stateMutex = Mutex()

    private val _compactionThresholdPercent = MutableStateFlow(20)
    override val compactionThresholdPercent: StateFlow<Int> = _compactionThresholdPercent.asStateFlow()

    /**
     * 自动压缩阈值持久化 key（config.db settings 表；纯内存模式为 [xyz.mederi.store.InMemorySettingsStore]，
     * 同语义不落盘）。key 惯例：owner 持常量（对齐 `app.workingDirectory`）。
     */
    internal companion object {
        const val COMPACTION_THRESHOLD_KEY = "aiCore.compactionThresholdPercent"
    }
    override suspend fun setCompactionThresholdPercent(percent: Int) {
        _compactionThresholdPercent.value = percent.coerceIn(1, 100)
        // 持久化到 config.db settings（重启回填见 initialize）；失败不回滚内存值——
        // 本进程阈值已生效，写库失败只影响下次重启回到旧值，不构成把本次设置判失败的理由
        runCatching { mederi.settingsStore.set(COMPACTION_THRESHOLD_KEY, percent.coerceIn(1, 100).toString()) }
            .onFailure { DebugLog.error("AiCore", "Persist compaction threshold failed: ${it.message}", it) }
    }

    /** 工作目录写入通知：只触发重读 settings 键，不缓存路径副本（真理源唯一）。 */
    private val workingDirectoryChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /**
     * 冷流首帧读 core settings 键，此后本桥每次成功设置后重读（core 的 SettingsStore 无变更流）。
     * 解引用 mederi 推迟到收集期，initialize 前订阅也不会撞 lateinit；IO 全在 flowOn 侧。
     */
    override fun observeWorkingDirectory(): Flow<String?> = flow {
        _isReady.first { it }
        emit(mederi.getWorkingDirectory())
        workingDirectoryChanges.collect {
            emit(mederi.getWorkingDirectory())
        }
    }.flowOn(Dispatchers.IO)

    override suspend fun setWorkingDirectory(path: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            mederi.setWorkingDirectory(path)
            workingDirectoryChanges.tryEmit(Unit)
            Unit
        }
    }

    /** 桌面宿主专用（不进契约）：双根注册表，读应用层槽位如 browserDir，两权分离。 */
    val runtimePaths: MederiPaths? get() = if (::mederi.isInitialized) mederi.paths else null

    /**
     * 桌面宿主专用旧版单根布局残留提示的桥实现（原同名同步方法改名让位给契约 suspend override，
     * 判定逻辑与语义不变；本类之外无调用点）。
     * configRoot 下存在 data/、auth/、debug/、plan-evidence/ 任一目录即 true，ST5 据此提示手动搬移。
     */
    private fun legacyDataDirectoryHintOnBridge(): Boolean {
        val configRoot = runtimePaths?.configRoot ?: return false
        return listOf("data", "auth", MederiPaths.DEBUG_DIR_NAME, MederiPaths.PLAN_EVIDENCE_DIR_NAME)
            .any { File(configRoot, it).isDirectory }
    }

    /** AiCore 契约转调既有桥实现：路径探测走 IO，不进 UI 线程。 */
    override suspend fun legacyDataDirectoryHint(): Boolean = withContext(Dispatchers.IO) {
        legacyDataDirectoryHintOnBridge()
    }

    /** 会话终态错误内存注册表：MESSAGE_ERROR 写入，MESSAGE_COMPLETED/新 turn 清除。跨 re-attach 水合用。 */
    private val lastErrorBySessionId = ConcurrentHashMap<String, LastSessionError>()

    /**
     * 子代理运行中集合（sessionId -> agentId 集合）：SUBAGENT_STARTED 记入、终态移出。
     * MESSAGE_COMPLETED 时若集合非空则保持 Working（主 turn 结束但子代理仍在跑）。
     * copy-on-write 不可变快照：写入在 startSessionStatusSync 的 collect 协程内，读取跨协程
     * （refreshProjects 整表重读时叠加活跃态，见 [withRuntimeLiveness]），故用 @Volatile 快照。
     */
    @Volatile
    private var runningSubagentsBySession: Map<String, Set<String>> = emptyMap()

    /** 记入运行中子代理（仅 collect 协程内调用）。 */
    private fun markSubagentRunning(sessionId: String, agentId: String) {
        runningSubagentsBySession = runningSubagentsBySession +
            (sessionId to (runningSubagentsBySession[sessionId].orEmpty() + agentId))
    }

    /** 移出子代理；返回该会话是否已无运行中子代理（未知会话 / agent 返回 false，不触发状态回落）。 */
    private fun markSubagentFinished(sessionId: String, agentId: String): Boolean {
        val current = runningSubagentsBySession[sessionId] ?: return false
        val remaining = current - agentId
        runningSubagentsBySession = if (remaining.isEmpty()) {
            runningSubagentsBySession - sessionId
        } else {
            runningSubagentsBySession + (sessionId to remaining)
        }
        return remaining.isEmpty()
    }

    /** 该会话是否有运行中子代理（跨协程读取，走 @Volatile 快照）。 */
    private fun hasRunningSubagents(sessionId: String): Boolean =
        runningSubagentsBySession[sessionId]?.isNotEmpty() == true

    /**
     * 主 turn 是否活跃（sessionId -> Boolean）：SESSION_UPDATED 置 true，MESSAGE_COMPLETED/ERROR 置 false。
     * 子代理全部结束后仅在主 turn 不活跃时才回 Idle，避免主 turn 运行中被错误置闲。
     */
    private val mainTurnActive = mutableMapOf<String, Boolean>()

    /** 会话自动命名服务（首条消息发出后生成标题），随 initialize 挂载事件流；依赖 mederi（lateinit），lazy 推迟到 start() 时构造 */
    private val autotitleService by lazy {
        // scope 用桥层 scope：shutdown() 时一并取消，避免关库后事件收集继续访问数据库
        SessionTitleService(mederi, scope = scope, onRenamed = { refreshProjects() }, preferredApiKeyId = lastApiKeyIdByProvider::get)
    }

    /**
     * 供应商 → 该供应商最近一次发送选定的 apiKeyId（仅内存记忆，方案 A 不落库）。
     * 供会话自动命名等"非本 turn"操作跟随用户选定的 key；null = 用默认 key。
     */
    private val lastApiKeyIdByProvider = java.util.concurrent.ConcurrentHashMap<String, String>()

    private lateinit var mederi: Mederi

    /** shutdown 幂等门闩（requestClose 与 JVM shutdown hook 共用，双触发只执行一次）。 */
    private val shutdownOnce = java.util.concurrent.atomic.AtomicBoolean(false)

    /** 可注入的 Obscura 二进制解析器；null = 未找到（不注册，不报错）。internal 供 jvmTest 注入假值。 */
    internal var obscuraBinaryResolver: () -> String? = { ObscuraBinaryLocator.resolve() }

    /**
     * 注册 Obscura 浏览器后端（§1.5 合规：挂 initialize()）。
     * 幂等——Registry.register 同名覆盖。factory 不起进程：每任务由
     * BrowserTaskManager 调 factory 新建轻量 control，start() 才 spawn obscura serve 子进程
     * （CDP WebSocket，固定 --stealth --allow-private-network）。
     * internal 供 jvmTest 直调（真实 initialize() 需完整运行环境，见 ObscuraRegistrationTest 注释）。
     */
    internal fun registerObscuraBackend(resolver: () -> String? = obscuraBinaryResolver) {
        runCatching {
            val binary = resolver()
            if (binary == null) {
                DebugLog.info("AiCore", "Obscura binary not found; browser backend not registered.")
            } else {
                BrowserRegistry.register(
                    BrowserConstants.DEFAULT_BROWSER_OBSCURA,
                    BrowserKind.OBSCURA,
                    factory = { _, _ -> ObscuraCdpControl(ObscuraCdpClient(binary)) }
                )
                BrowserRegistry.defaultName = BrowserConstants.DEFAULT_BROWSER_OBSCURA
            }
        }.onFailure { DebugLog.error("AiCore", "Obscura backend registration failed: ${it.message}", it) }
    }

    override suspend fun getSandboxSettings(projectId: String): Result<SandboxSettings> = runCatching {
        mederi.sandbox.getSettings(projectId).toContract()
    }

    override suspend fun updateSandboxSettings(projectId: String, settings: SandboxSettings): Result<SandboxSettings> = runCatching {
        mederi.sandbox.updateSettings(projectId, xyz.mederi.tools.sandbox.SandboxSettings(
            mode = xyz.mederi.tools.sandbox.ExecutionPermissionMode.valueOf(settings.mode.name),
            extraWritablePaths = settings.extraWritablePaths,
            version = settings.version,
            deniedPaths = settings.deniedPaths,
            allowedCommands = settings.allowedCommands,
            deniedCommands = settings.deniedCommands,
        )).toContract()
    }

    override suspend fun getSandboxStatus(projectId: String): Result<SandboxStatusInfo> = runCatching {
        val status = mederi.sandbox.getStatus(projectId)
        SandboxStatusInfo(status.backend, status.available, status.shell, status.detail)
    }

    override suspend fun resolveExecutionApproval(conversationId: String, requestId: String, approved: Boolean): Result<Unit> = runCatching {
        mederi.sandbox.resolveExecutionApproval(conversationId, requestId, approved)
    }

    private fun xyz.mederi.tools.sandbox.SandboxSettings.toContract() = SandboxSettings(
        mode = ExecutionPermissionMode.valueOf(mode.name), extraWritablePaths = extraWritablePaths, version = version,
        deniedPaths = deniedPaths, allowedCommands = allowedCommands, deniedCommands = deniedCommands,
    )

    private fun liveExecutionApprovals(conversationId: String): List<ExecutionApprovalRequest> =
        mederi.sandbox.pendingApprovals(conversationId).map { request ->
            ExecutionApprovalRequest(request.id, request.conversationId, request.executionSessionId,
                request.toolName, request.command, request.paths, request.cwd, request.access, request.reason)
        }

    // modelId -> providerId，用于 Conversation.modelProvider 回填
    private var modelToProvider: Map<String, String> = emptyMap()

    private val _isReady = MutableStateFlow(false)
    override val isReady: StateFlow<Boolean> = _isReady.asStateFlow()

    private val _projects = MutableStateFlow<List<Project>>(emptyList())
    override val projects: StateFlow<List<Project>> = _projects.asStateFlow()

    private val _providers = MutableStateFlow<List<ProviderConfig>>(emptyList())
    override val providers: StateFlow<List<ProviderConfig>> = _providers.asStateFlow()

    private val _availableModels = MutableStateFlow<List<ModelOption>>(emptyList())
    override val availableModels: StateFlow<List<ModelOption>> = _availableModels.asStateFlow()

    private val _availableAgents = MutableStateFlow<List<AgentOption>>(emptyList())
    override val availableAgents: StateFlow<List<AgentOption>> = _availableAgents.asStateFlow()

    override val builtinPresets: List<String> = BuiltinProviders.allEntries().map { it.name }

    override suspend fun initialize(): Result<Unit> = runCatching {
        withContext(dispatcher) {
            // 宿主注入的限流重试参数写回 core 全局（RetryableLLMClient 在包装时读取）
            retryMinDelayMs?.let { LlmRetryConfig.minDelayMs = it }
            retryMaxDelayMs?.let { LlmRetryConfig.maxDelayMs = it }
            mederi = Mederi.create {
                configDir = this@MederiAiCore.configDir
                // 出站 HTTP User-Agent 唯一注入点：所有 Koog 链路请求带上 Mederi 身份头
                userAgent = AppInfo.userAgent
                // 自动压缩阈值：UI 拖拽写入 MutableStateFlow，core 压缩判定读此 lambda
                compactionThresholdPercent = { _compactionThresholdPercent.value }
                // disableStartupNetwork = true（测试）：关闭内置 skill 同步（不触网）；
                // 否则可覆写 builtinSkillSource；默认沿用 core 默认仓库
                if (disableStartupNetwork) {
                    builtinSkillSource = null
                } else {
                    this@MederiAiCore.builtinSkillSource?.let { builtinSkillSource = it }
                }
            }
            // 内置技能同步：最多等 3s，超时后任务继续在后台跑（不取消、不阻塞 readiness）。
            // 纯内存模式 core 侧 builtinSkills 为 null，syncBuiltinSkills 是 no-op。
            val builtinSyncJob = scope.launch(Dispatchers.IO) {
                runCatching { mederi.syncBuiltinSkills() }
                    .onFailure { DebugLog.error("AiCore", "内置技能同步失败: ${it.message}", it) }
            }
            withTimeoutOrNull(3_000) { builtinSyncJob.join() }
            // 崩溃窗口对账（文件/索引已写但消息正文未替换）：后台执行，失败只记日志，
            // 绝不阻塞 readiness 或用户新消息。先迁移存量 DocumentRef 为紧凑标签，再补做物化；
            // 纯内存模式 materializer / restore 为 null，直接跳过。
            scope.launch(Dispatchers.IO) {
                runCatching { mederi.artifactEnvelopeRestore?.restoreAll() }
                    .onFailure { DebugLog.error("Artifact", "DocumentRef restore failed: ${it.message}", it) }
                runCatching { mederi.artifactMaterializer?.reconcileCompleted() }
                    .onFailure { DebugLog.error("AiCore", "Artifact reconcile failed: ${it.message}", it) }
            }
            cleanupLegacyBuiltinProviders()
            cleanupStaleRunningSessions()
            // R09: 生产初始化门禁——重启后扫描并恢复上次崩溃残留的未完成工作区操作
            // （RUNNING/TRANSFERRING/ARCHIVING 等，含 SUCCEEDED Handoff 的绑定坏账核对）。
            // desktop 与 server 共用本桥，任一宿主初始化都触发同一恢复扫描；必须在 _isReady
            // 放行新执行之前完成，避免 readiness 前的并发执行踩到未归位的工作区。
            runCatching { mederi.workspaceManager.scanAndRecoverPendingOperations() }
                .onFailure { DebugLog.event("AiCore", "Workspace crash recovery scan failed: ${it.message}") }
            syncBuiltinProviders()
            refreshGlobalState()
            // 自动压缩阈值回填：config.db settings 里存过的值优先于内存默认 20
            // （读取/解析失败静默用默认值——首开行为不变，不因坏数据挡启动）
            runCatching { mederi.settingsStore.get(COMPACTION_THRESHOLD_KEY)?.toIntOrNull() }
                .getOrNull()?.let { _compactionThresholdPercent.value = it.coerceIn(1, 100) }
            _isReady.value = true
            // models.dev 元数据目录：启动立即拉取 + 每小时静默刷新（纯内存，不阻塞启动）。
            // 测试（disableStartupNetwork）跳过：测试 JVM 内每个宿主实例都拉一次完整目录会耗尽堆。
            if (!disableStartupNetwork) mederi.modelCatalog.start()
            // 后台刷新内置 Google 供应商的模型列表（不阻塞启动）
            autoRefreshBuiltinGoogleModels()
            // 存量模型元数据回填已移除（2026-09 机制翻转）：系统永不自动纠正存量数据，
            // 目录元数据只在用户点「自动设置」时应用（autoSetupProviderModels）
            // 会话自动命名：挂 core 事件流，首条消息发出后生成标题。
            // 挂在 initialize 而非各宿主 main——desktop / server（headless 遥控端）
            // 共用同一桥实现，谁初始化谁生效，宿主无需各自接线。
            autotitleService.start()
            startSessionStatusSync()
            // Obscura 后端注册：未命中 resolver 时只记日志，不注册不报错
            registerObscuraBackend()
            // SIGTERM（kill 无 -9）/ Ctrl+C 兜底：JVM 退出前 abort 在飞 turn + drain 写队列。
            // 手动关闭（requestClose）走同一 [shutdown]；幂等。
            Runtime.getRuntime().addShutdownHook(Thread {
                runCatching { shutdown() }
                    .onFailure { DebugLog.error("AiCore", "shutdown hook failed: ${it.message}") }
            })
        }
    }

    /**
     * 幂等关闭：abortAndJoin 全部 RUNNING 会话 → drain data.db 写队列（限时 2s）。
     * 关闭时的半截正文由流式取消路径落库（collectAssistantPreservingPartial 的
     * persist-then-rethrow），此处只做 turn 善后与写队列排干。
     */
    fun shutdown() {
        if (!shutdownOnce.compareAndSet(false, true)) return
        kotlinx.coroutines.runBlocking {
            runCatching { cleanupStaleRunningSessions() }
                .onFailure { DebugLog.error("AiCore", "shutdown abort failed: ${it.message}") }
            runCatching { mederi.dataDatabaseManager?.drainAndClose(2000) }
                .onFailure { DebugLog.error("AiCore", "shutdown drain failed: ${it.message}") }
        }
        // 关闭后停掉桥层后台协程（事件收集 / 会话自动命名等）：数据库已关，它们再访问
        // 只会把 SQLITE_CANTOPEN 抛成 uncaught exception（测试里会污染后续用例）。
        scope.cancel()
    }

    /**
     * 监听 core 事件流，实时将会话状态同步至 _projects StateFlow（驱动侧边栏指示灯）。
     */
    private fun startSessionStatusSync() {
        scope.launch {
            mederi.sessions.events().collect { event ->
                // 子代理运行中跟踪：STARTED 记入集合并置 Working；终态移出集合，
                // 集合清空且主 turn 不活跃时才回 Idle（主 turn 运行中由 SESSION_UPDATED/MESSAGE_COMPLETED 驱动状态）。
                when (event.type) {
                    xyz.mederi.domain.model.EventType.SUBAGENT_STARTED -> {
                        val agentId = event.payload["agentId"]
                        if (agentId != null) {
                            markSubagentRunning(event.sessionId, agentId)
                            updateConversationStatus(event.sessionId, ConversationStatus.Working)
                        }
                    }
                    xyz.mederi.domain.model.EventType.SUBAGENT_COMPLETED,
                    xyz.mederi.domain.model.EventType.SUBAGENT_ERROR,
                    xyz.mederi.domain.model.EventType.SUBAGENT_STOPPED,
                    xyz.mederi.domain.model.EventType.SUBAGENT_DISCARDED -> {
                        val agentId = event.payload["agentId"]
                        if (agentId != null) {
                            if (markSubagentFinished(event.sessionId, agentId) &&
                                mainTurnActive[event.sessionId] != true
                            ) {
                                updateConversationStatus(event.sessionId, ConversationStatus.Idle)
                            }
                        }
                    }
                    else -> {}
                }
                val newStatus = when (event.type) {
                    xyz.mederi.domain.model.EventType.SESSION_UPDATED -> {
                        // 接收插话不是新 turn，不能把 WaitingUser 或子代理生命周期误翻为 Working。
                        if (event.payload["inputAccepted"] == "true") null else {
                            mainTurnActive[event.sessionId] = true
                            ConversationStatus.Working
                        }
                    }
                    xyz.mederi.domain.model.EventType.MESSAGE_COMPLETED -> {
                        // 主 turn 结束：子代理集合非空时保持 Working（子代理仍在跑），否则回 Idle
                        mainTurnActive[event.sessionId] = false
                        if (hasRunningSubagents(event.sessionId)) null else ConversationStatus.Idle
                    }
                    xyz.mederi.domain.model.EventType.MESSAGE_ERROR -> {
                        mainTurnActive[event.sessionId] = false
                        // 优先读 payload["finalStatus"]（TurnExecutor.emit() 注入的权威会话终态），
                        // 兜底 sessionStore 读取（过渡期 payload 缺失时）；取不到时保守回退 Error。
                        val finalStatus = event.payload["finalStatus"]
                        if (finalStatus != null) {
                            mapMessageErrorToStatusByName(finalStatus)
                        } else {
                            val ss = runCatching { mederi.sessions.get(event.sessionId).status }.getOrNull()
                                ?: xyz.mederi.domain.model.SessionStatus.ERROR
                            mapMessageErrorToStatus(ss)
                        }
                    }
                    xyz.mederi.domain.model.EventType.QUESTION_REQUESTED -> ConversationStatus.WaitingUser
                    xyz.mederi.domain.model.EventType.QUESTION_RESOLVED -> ConversationStatus.Working
                    xyz.mederi.domain.model.EventType.PLAN_APPROVAL_REQUESTED -> ConversationStatus.WaitingUser
                    xyz.mederi.domain.model.EventType.PLAN_APPROVAL_RESOLVED -> ConversationStatus.Working
                    xyz.mederi.domain.model.EventType.EXECUTION_APPROVAL_REQUESTED -> ConversationStatus.WaitingUser
                    xyz.mederi.domain.model.EventType.EXECUTION_APPROVAL_RESOLVED ->
                        if (mainTurnActive[event.sessionId] == true || hasRunningSubagents(event.sessionId))
                            ConversationStatus.Working else ConversationStatus.Idle
                    else -> null
                }
                if (newStatus != null) {
                    // 等待用户以 core 内存真值为准（挂起提问 / 待批计划 / 待批执行批准），
                    // 不再依赖事件逐条对齐的内存登记表：事件丢失也不会把会话永久钉在 WaitingUser。
                    val waiting = isWaitingOnUser(event.sessionId)
                    updateConversationStatus(
                        event.sessionId,
                        if (waiting) ConversationStatus.WaitingUser else newStatus,
                    )
                }
                // 终态错误内存注册表：MESSAGE_ERROR 与带断流警告的 MESSAGE_COMPLETED 写入，
                // 正常 MESSAGE_COMPLETED 与新 turn SESSION_UPDATED 清除（跨 re-attach 水合用）
                when (event.type) {
                    xyz.mederi.domain.model.EventType.MESSAGE_ERROR ->
                        lastErrorBySessionId[event.sessionId] = lastErrorFromPayload(event.payload)
                    xyz.mederi.domain.model.EventType.MESSAGE_COMPLETED ->
                        if (event.payload["error"] != null) {
                            lastErrorBySessionId[event.sessionId] = lastErrorFromPayload(event.payload)
                        } else {
                            lastErrorBySessionId.remove(event.sessionId)
                        }
                    xyz.mederi.domain.model.EventType.SESSION_UPDATED ->
                        lastErrorBySessionId.remove(event.sessionId)
                    else -> {}
                }
                // 终端事件：从 DB 重读全量会话数据（updatedAt/status/title 均为 DB 真理源），
                // 驱动侧边栏列表重排与相对时间刷新。比内存 patch 更简单可靠。
                when (event.type) {
                    xyz.mederi.domain.model.EventType.SESSION_UPDATED,
                    xyz.mederi.domain.model.EventType.MESSAGE_COMPLETED,
                    xyz.mederi.domain.model.EventType.MESSAGE_ERROR -> refreshProjects()
                    else -> {}
                }
            }
        }
    }

    private fun updateConversationStatus(sessionId: String, status: ConversationStatus) {
        _projects.update { currentProjects ->
            currentProjects.map { project ->
                if (project.conversations.any { it.id == sessionId }) {
                    project.copy(
                        conversations = project.conversations.map { conv ->
                            if (conv.id == sessionId) conv.copy(status = status) else conv
                        }
                    )
                } else {
                    project
                }
            }
        }
    }

    /**
     * 后台刷新内置 Google 供应商的模型列表。
     *
     * Google 不内置模型（原生 models.list 可拉取），添加后每次启动自动同步远端
     * （按远端增删 FETCHED 模型，MANUAL 模型保留，不碰已有模型元数据——机制翻转见 autoSetupProviderModels），
     * 失败静默记录，不打扰启动流程。
     */
    private fun autoRefreshBuiltinGoogleModels() {
        scope.launch {
            try {
                val googleProviders = mederi.providers.list().filter {
                    it.type == xyz.mederi.provider.domain.model.ProviderType.GOOGLE &&
                        BuiltinProviders.isBuiltinName(it.name) &&
                        it.defaultApiKey != null
                }
                for (provider in googleProviders) {
                    runCatching { mederi.providers.refreshModels(provider.id) }
                        .onFailure { DebugLog.event("AiCore", "Google 模型自动刷新失败: ${it.message}") }
                }
                if (googleProviders.isNotEmpty()) refreshGlobalState()
            } catch (e: Exception) {
                DebugLog.event("AiCore", "Google 模型自动刷新异常: ${e.message}")
            }
        }
    }

    /**
     * 启动时清理上次崩溃残留的 RUNNING 状态 session。
     * 上次如果 agent 正在跑时被杀进程，session 状态会卡在 RUNNING，UI 会永远显示"发送中"。
     * 必须用 abortAndJoin 而非 abort：abort 对"无活跃 turn 的残留 RUNNING"整体 no-op
     * （activeJobs 是内存态，新建进程后为空，abort 直接 return），状态永远复位不回来；
     * abortAndJoin 对陈旧 RUNNING 有兜底复位（sessionStore.update(IDLE)），且同步等待完成无竞态。
     */
    private suspend fun cleanupStaleRunningSessions() {
        val runningSessions = mederi.sessions.list().filter { it.status == xyz.mederi.domain.model.SessionStatus.RUNNING }
        for (session in runningSessions) {
            mederi.sessions.abortAndJoin(session.id)
        }
    }

    /**
     * 清理历史 Bug 产生的垃圾数据：内置供应商（预设模板）不允许以"无 API Key"的 Provider 形态存在。
     *
     * 早期实现每次启动都把 OpenAI / Google Gemini / Hetzner AI 自动写入配置，
     * 导致未填 Key 的模型也出现在可选列表。这里把"无 Key 且名字命中内置预设"的 Provider 删除。
     * 用户通过 [addBuiltinProvider] 主动添加时才会重新创建（且必须带 Key）。
     */
    private suspend fun cleanupLegacyBuiltinProviders() {
        val coreProviders = mederi.providers.list().filter { it.authentication == ProviderAuthentication.API_KEY }
        for (entry in BuiltinProviders.allEntries()) {
            val existing = coreProviders.find { it.name.equals(entry.name, ignoreCase = true) }
            if (existing != null && existing.defaultApiKey == null) {
                mederi.providers.delete(existing.id)
            }
        }
    }

    /**
     * 启动时同步内置供应商配置。
     *
     * 对于已存在的内置供应商，将协议类型、地址和推理参数等预设配置写回。
     * 协议类型和推理参数在同一次更新中保存。模型列表由用户从远端拉取或手动添加。
     */
    private suspend fun syncBuiltinProviders() {
        val presets = BuiltinProviders.allEntries()
        val coreProviders = mederi.providers.list().filter { it.authentication == ProviderAuthentication.API_KEY }
        for (existing in coreProviders) {
            val entry = presets.find { it.name.equals(existing.name, ignoreCase = true) } ?: continue

            val expectedReasoningParameter = entry.def.effectiveReasoningParameter

            val needsUpdate = existing.type != entry.def.type ||
                existing.baseUrl != entry.baseUrl ||
                existing.reasoningParameter != expectedReasoningParameter ||
                existing.responseSanitization != entry.def.responseSanitization ||
                existing.modelsDevKey != entry.def.modelsDevKey

            if (needsUpdate) {
                DebugLog.event("AiCore", "同步内置供应商配置: ${entry.name}")
                mederi.providers.update(
                    existing.id,
                    xyz.mederi.api.UpdateProviderRequest(
                        baseUrl = entry.baseUrl,
                        reasoningParameter = expectedReasoningParameter,
                        modelsDevKey = entry.def.modelsDevKey,
                        type = entry.def.type.name
                    )
                )
            }
        }
    }

    /**
     * 按内置预设添加供应商。用户只需选择预设 + 填 API Key。
     *
     * 若同名内置供应商已存在（配过 Key），则只更新 Key 并返回现有配置。
     *
     * @param name 内置供应商完整名（如 "Agnes SG"、"Google Gemini"）。
     * @param apiKey 必填 API Key。
     */
    override suspend fun addBuiltinProvider(name: String, apiKey: String): Result<ProviderConfig> = runCatching {
        require(apiKey.isNotBlank()) { "API Key 不能为空" }
        val entry = BuiltinProviders.allEntries().find { it.name.equals(name, ignoreCase = true) }
            ?: throw IllegalArgumentException("未知的内置供应商: $name")

        val existing = mederi.providers.list().find { it.name.equals(entry.name, ignoreCase = true) }
        val provider = if (existing != null) {
            mederi.providers.addKey(
                existing.id,
                xyz.mederi.api.CreateApiKeyRequest(name = "default", value = apiKey, isDefault = true)
            )
            mederi.providers.get(existing.id)
        } else {
            createBuiltin(entry.def, entry.endpoint, apiKey)
        }
        refreshProvidersAndAgents()
        toProviderConfig(provider)
    }

    private suspend fun createBuiltin(def: BuiltinProviderDef, endpoint: EndpointDef, apiKey: String): xyz.mederi.provider.domain.model.Provider {
        return mederi.providers.create(
            xyz.mederi.api.CreateProviderRequest(
                name = def.displayName(endpoint),
                type = def.type.name,
                baseUrl = endpoint.url,
                apiKeys = listOf(
                    xyz.mederi.api.CreateApiKeyRequest(
                        name = "default",
                        value = apiKey,
                        isDefault = true
                    )
                ),
                models = def.models.map {
                    xyz.mederi.api.CreateModelRequest(
                        providerModelId = it.providerModelId,
                        name = it.name,
                        supportsReasoning = it.supportsReasoning,
                        reasoningLevel = it.reasoningLevel,
                        supportsImages = it.supportsImages,
                        reasoningLevels = it.reasoningLevels
                    )
                },
                reasoningParameter = def.effectiveReasoningParameter,
                responseSanitization = def.responseSanitization,
                // 内置供应商填 key 添加是唯一一次自动刷新：拉端点 /models + models.dev 目录补参数
                fetchModels = true,
                modelsDevKey = def.modelsDevKey,
                // 端点元数据可靠的预设出厂即开「覆盖手动设置」（见 BuiltinProviderDef 注释）
                metadataOverridesManual = def.metadataOverridesManual
            )
        )
    }

    // ------------------------------------------------------------------
    // Project
    // ------------------------------------------------------------------

    override suspend fun createProject(input: CreateProjectInput): Result<Project> = runCatching {
        val coreProject = mederi.projects.create(MederiInputMapper.toCreateProjectRequest(input))
        refreshProjects()
        findUiProject(coreProject.id) ?: error("Project created but not found: ${coreProject.id}")
    }

    override suspend fun renameProject(projectId: String, name: String): Result<Unit> = runCatching {
        mederi.projects.rename(projectId, xyz.mederi.api.RenameProjectRequest(name))
        refreshProjects()
    }

    override suspend fun deleteProject(projectId: String): Result<Unit> = runCatching {
        // 删除项目 = 遍历其下所有会话统一走 [deleteConversation]（删除会话的唯一封装入口）：
        // 内部完成 abortAndJoin 运行中 turn → 删 session/history/diff 表 → 删磁盘 png → 清本地缓存。
        // 循环后只剩项目记录本身和项目目录残留的 .mederi/mermaid 目录需要收尾。
        mederi.sessions.list().filter { it.projectId == projectId }.forEach { session ->
            deleteConversation(session.id).getOrThrow()
        }
        runCatching {
            val project = mederi.projects.get(projectId)
            project.directory.let { dirPath ->
                val mermaidDir = File(dirPath, MederiIdentity.projectWorkdirName + "/mermaid")
                if (mermaidDir.exists()) {
                    mermaidDir.deleteRecursively()
                    DebugLog.event("AiCore", "Cleaned up mermaid cache for deleted project: $dirPath")
                }
            }
        }
        mederi.projects.delete(projectId)
        refreshProjects()
    }

    // ------------------------------------------------------------------
    // Conversation / Session
    // ------------------------------------------------------------------

    override suspend fun createConversation(projectId: String, agent: AgentOption?): Result<Conversation> =
        createConversation(xyz.mederi.core.contract.dto.CreateConversationInput(projectId = projectId, agent = agent))

    override suspend fun createConversation(input: xyz.mederi.core.contract.dto.CreateConversationInput): Result<Conversation> = runCatching {
        if (!::mederi.isInitialized) {
            _isReady.first { it }
        }
        val agentMode = input.agent?.let {
            runCatching { AgentMode.valueOf(it.mode.name) }.getOrNull()
        } ?: AgentMode.AUTONOMOUS
        val session = mederi.sessions.create(
            CreateSessionRequest(
                agentConfig = AgentConfig(
                    agentMode = agentMode
                ),
                projectId = input.projectId,
                title = "",
                workspaceSelection = input.workspaceSelection.toCore()
            )
        )
        // 为会话创建关联的 workspace (REQUESTED)
        val project = mederi.projects.get(input.projectId)
        mederi.workspaceManager.createWorkspace(
            projectId = input.projectId,
            sourceRepoRoot = project.directory,
            selection = input.workspaceSelection.toCore(),
            sessionId = session.id
        )
        refreshProjects()
        val updatedSession = mederi.sessions.get(session.id)
        MederiModelMapper.toConversation(updatedSession, providerId = modelToProvider[updatedSession.aiModel?.id])
    }

    override suspend fun deleteConversation(conversationId: String): Result<Unit> = runCatching {
        // 1. 删除磁盘上的 Mermaid 缓存图片
        runCatching {
            val session = mederi.sessions.get(conversationId)
            val project = mederi.projects.get(session.projectId)
            project.directory.let { dirPath ->
                val mermaidDir = File(dirPath, MederiIdentity.projectWorkdirName + "/mermaid")
                if (mermaidDir.exists() && mermaidDir.isDirectory) {
                    val sanitized = conversationId.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(32)
                    val prefix = "${sanitized}_"
                    mermaidDir.listFiles()?.forEach { file ->
                        if (file.name.startsWith(prefix) && file.name.endsWith(".png")) {
                            file.delete()
                            DebugLog.event("AiCore", "Deleted session mermaid cache: ${file.name}")
                        }
                    }
                }
            }
        }
        // 2. 清理 Inkcompose 客户端缓存
        xyz.emuci.inkcompose.MermaidCacheConfig.clearSessionCache(conversationId)

        mederi.sessions.delete(conversationId)
        refreshProjects()
    }

    override suspend fun renameConversation(conversationId: String, title: String): Result<Unit> = runCatching {
        mederi.sessions.rename(conversationId, RenameSessionRequest(title))
        refreshProjects()
    }

    // ------------------------------------------------------------------
    // 助理会话（隐藏系统项目 assistant：UI 项目流不含它，只经此流与两 API 暴露）
    // ------------------------------------------------------------------

    override fun observeAssistantConversations(): Flow<List<Conversation>> = flow {
        // 冷流门禁：mederi 是 lateinit，本流在 initialize() 完成前就会被 ViewModel 构造期
        // combine 实参求值同步触达（ArWorkspaceViewModel.<init>），必须把解引用挪进收集期。
        _isReady.first { it }
        mederi.sessions.events()
            .filter { isAssistantListRelevantEvent(it.type) }
            .map { Unit }
            .onStart { emit(Unit) }
            .map { loadAssistantConversations() }
            .collect { emit(it) }
    }.flowOn(Dispatchers.IO)

    /** 助理会话列表：主聊置顶，其余旁聊按 updatedAt（ISO 时间戳字符串）倒序。 */
    private suspend fun loadAssistantConversations(): List<Conversation> {
        val sessions = mederi.sessions.list()
            .filter { it.projectId == ProjectManager.ASSISTANT_PROJECT_ID }
        val (main, sides) = sessions.partition { it.sessionType == xyz.mederi.domain.model.SessionType.ASSISTANT_MAIN }
        return (main + sides.sortedByDescending { it.updatedAt }).map { session ->
            // 与工作会话列表同口径：子代理存续期间叠加 Working（DB 真值在阶段交付后为 Idle）
            MederiModelMapper.toConversation(session, providerId = modelToProvider[session.aiModel?.id])
                .withRuntimeLiveness(
                    isWaitingUser = false, // 助理列表既有语义不改（等待用户态不在本列表表达）
                    hasRunningSubagents = hasRunningSubagents(session.id),
                )
        }
    }

    override suspend fun ensureMainAssistantConversation(): Result<Conversation> = runCatching {
        if (!::mederi.isInitialized) {
            _isReady.first { it }
        }
        val session = mederi.sessions.ensureMainAssistantConversation()
        MederiModelMapper.toConversation(session, providerId = modelToProvider[session.aiModel?.id])
    }

    override suspend fun createAssistantConversation(title: String): Result<Conversation> = runCatching {
        if (!::mederi.isInitialized) {
            _isReady.first { it }
        }
        val session = mederi.sessions.createAssistantConversation(title)
        MederiModelMapper.toConversation(session, providerId = modelToProvider[session.aiModel?.id])
    }

    override fun observeConversation(conversationId: String): Flow<ConversationSnapshot> = conversationFlow(
        conversationId = conversationId,
        sessions = mederi.sessions,
        modelToProvider = { modelToProvider[it] },
        initialSnapshot = { buildInitialSnapshot(conversationId) },
    )

    /**
     * 会话流装配（internal 供 jvmTest 注入 fake 依赖验证线程边界）。
     * 线程边界强制点：flow body（initialSnapshot 首帧构建、计划文件扫描、落库回查）一律由 flowOn
     * 移到 [Dispatchers.IO]，收集者（UI 主线程）只接收已算好的快照，不做数据加工。
     */
    internal fun conversationFlow(
        conversationId: String,
        sessions: SessionApi,
        modelToProvider: (String) -> String?,
        initialSnapshot: suspend () -> ConversationState,
    ): Flow<ConversationSnapshot> = MederiEventAggregator.observe(
        conversationId = conversationId,
        sessions = sessions,
        initialSnapshot = initialSnapshot,
        modelToProvider = modelToProvider,
        referencePricing = ::referencePricing,
        providerPricing = ::providerPricing,
    ).flowOn(Dispatchers.IO)

    private fun referencePricing(message: xyz.mederi.domain.model.Message): xyz.mederi.metadata.ModelReferencePricing? {
        val context = pricingContext(message) ?: return null
        return mederi.modelCatalog.referencePricing(context.first, message.modelsDevKey, context.second)
    }

    /**
     * 供应商实际目录价：与 [referencePricing] 完全对称（modelId/baseUrl 解析复用 [pricingContext]），
     * 仅目录查询入口不同——查该供应商自己条目的价格，绝不跨供应商兜底（无价 = null）。
     */
    private fun providerPricing(message: xyz.mederi.domain.model.Message): xyz.mederi.metadata.ModelReferencePricing? {
        val context = pricingContext(message) ?: return null
        return mederi.modelCatalog.providerPricing(context.first, message.modelsDevKey, context.second)
    }

    /** 双价共用解析：provider 回落查找 → modelId 解析（配置回落）→ baseUrl（端点去后缀 ?: 供应商 baseUrl）。返回 modelId to baseUrl。 */
    private fun pricingContext(message: xyz.mederi.domain.model.Message): Pair<String, String?>? {
        if (!::mederi.isInitialized) return null
        val configuredProvider = if (message.providerEndpoint == null) {
            _providers.value.firstOrNull { it.id == message.providerId }
        } else null
        val modelId = message.providerModelId
            ?: configuredProvider?.models?.firstOrNull { it.id == message.modelId }?.providerModelId
            ?: return null
        val baseUrl = message.providerEndpoint
            ?.removeSuffix("/chat/completions")?.removeSuffix("/responses")?.removeSuffix("/models")
            ?: configuredProvider?.baseUrl
        return modelId to baseUrl
    }

    private suspend fun planStoreForSession(conversationId: String): xyz.mederi.plan.PlanStore {
        val session = mederi.sessions.get(conversationId)
        val paths = requireNotNull(mederi.paths) { "未配置工作目录，无法读取计划" }
        return xyz.mederi.plan.PlanStore(session.projectId, paths.projectPlansRoot(session.projectId))
    }

    private fun xyz.mederi.plan.Plan.toApprovalRequest(store: xyz.mederi.plan.PlanStore) =
        xyz.mederi.core.contract.models.PlanApprovalRequest(
            id = id,
            conversationId = sessionId,
            planPath = store.getPlanAbsolutePath(id).orEmpty(),
            title = title,
            summary = summary,
            subtaskCount = subtasks.size,
            status = if (status == xyz.mederi.plan.PlanStatus.PENDING_APPROVAL) "PENDING" else status.name,
            version = version,
            subtasks = subtasks.map { task ->
                xyz.mederi.core.contract.models.PlanSubtaskItem(
                    index = task.index,
                    name = task.name,
                    status = task.status.name,
                    hasSpec = !task.spec.isNullOrBlank(),
                )
            }
        )

    /**
     * 单次计划扫描装配：pending + 全量列表同源（[PlanApprovalHydration] 恰好承载一次扫描）。
     * 同 ID 修订原地覆盖旧版本：待批草案即该 ID 的最新 PENDING_APPROVAL 记录。
     */
    private suspend fun initialPlanHydration(conversationId: String): MederiEventAggregator.PlanApprovalHydration {
        val store = planStoreForSession(conversationId)
        val plans = store.listBySession(conversationId)
        val pending = plans.firstOrNull { it.status == xyz.mederi.plan.PlanStatus.PENDING_APPROVAL }
            ?.toApprovalRequest(store)
        val voidRequests = plans.filter { it.voidRequestStatus != null }.distinctBy { it.id }.map { plan ->
            xyz.mederi.core.contract.models.PlanVoidRequest(
                planId = plan.id,
                conversationId = plan.sessionId,
                title = plan.title,
                reason = plan.voidReason.orEmpty(),
                status = plan.voidRequestStatus!!.name,
                version = plan.version,
            )
        }
        return MederiEventAggregator.PlanApprovalHydration(pending, plans.map { it.toApprovalRequest(store) }, voidRequests)
    }

    /** 生产装配 [MederiEventAggregator.buildInitialSnapshot]：observe 首帧与 getSnapshot 共用同一实现。 */
    private suspend fun buildInitialSnapshot(conversationId: String): ConversationSnapshot {
        // 子代理映射含 progressEvents 回放；buildInitialSnapshot 的 subagents 参数是非挂起 lambda，
        // 须先在协程体内取最终列表再注入（逻辑与旧 getSnapshot :836-852 完全一致）。
        val subagents = mederi.sessions.listSubagentsForSession(conversationId).map { bg ->
            val metadata = xyz.mederi.core.contract.models.SubagentState(
                agentId = bg.agentId,
                parentSessionId = bg.parentSessionId,
                role = bg.role.name,
                modelId = bg.aiModel?.id ?: "",
                modelName = bg.aiModel?.name ?: "",
                reasoningLevel = bg.reasoningLevel?.name,
                task = bg.task,
                briefing = bg.briefing,
                status = bg.status.name,
                startedAt = bg.startedAt,
                completedAt = bg.completedAt,
            )
            val events = synchronized(bg.progressEvents) { bg.progressEvents.toList() }
            xyz.mederi.core.contract.SubagentTracker.replay(metadata, events.map(MederiModelMapper::toCoreEvent))
        }
        return MederiEventAggregator.buildInitialSnapshot(
            conversationId = conversationId,
            sessions = mederi.sessions,
            modelToProvider = { modelToProvider[it] },
            planHydration = { initialPlanHydration(conversationId) },
            executionApprovals = { liveExecutionApprovals(conversationId) },
            // 切换/重连重放与实时相同的标准子事件，不能只水合元数据而丢失推理/工具结果
            // （observe 首帧与 getSnapshot 合一后，两条路径都带 progressEvents 回放）。
            subagents = { subagents },
            lastError = { lastErrorBySessionId[conversationId] },
            // T09：初始快照水合工作区投影（active/associated + 活跃操作）；未绑定工作区的会话返回 null（runCatching 吞未找到异常）。
            workspaceInfo = { runCatching { mederi.workspaceManager.getConversationWorkspace(conversationId).toContract() }.getOrNull() },
            referencePricing = ::referencePricing,
            providerPricing = ::providerPricing,
            pendingQuestion = {
                mederi.sessions.getPendingQuestion(conversationId)?.toContract(conversationId)
            },
        )
    }

    /**
     * 构建会话当前完整快照（不订阅事件流）。
     * server 模式下由 GET /v1/sessions/{id}/snapshot 暴露给 wasmJs 客户端作初始状态。
     */
    override suspend fun getSnapshot(conversationId: String): Result<ConversationSnapshot> = withContext(Dispatchers.IO) {
        runCatching { buildInitialSnapshot(conversationId) }
    }

    // ------------------------------------------------------------------
    // Provider / Model
    // ------------------------------------------------------------------

    private val chatGptModelsSynced = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val chatGptModelSyncErrors = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val chatGptModelSyncLocks = java.util.concurrent.ConcurrentHashMap<String, Mutex>()
    private val chatGptLoginObservers = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.Job>()

    /** 授权成功后由 AiCore 自动同步，不依赖设置页仍在观察。 */
    private fun observeChatGptLogin(providerId: String) {
        chatGptLoginObservers.remove(providerId)?.cancel()
        val observer = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            repeat(600) {
                val state = mederi.chatGptAuth.state(providerId)
                if (state.status != "PENDING") {
                    if (state.status == "CONNECTED") syncChatGptModels(providerId)
                    refreshProvidersAndAgents()
                    return@launch
                }
                kotlinx.coroutines.delay(1000)
            }
        }
        chatGptLoginObservers[providerId] = observer
        observer.start()
    }

    private suspend fun syncChatGptModels(providerId: String) {
        chatGptModelSyncLocks.computeIfAbsent(providerId) { Mutex() }.withLock {
            if (!chatGptModelsSynced.add(providerId)) return@withLock
            // 授权与模型同步是两个结果；目录暂时失败不撤销已经成功的授权。
            try {
                mederi.providers.refreshModels(providerId)
                chatGptModelSyncErrors.remove(providerId)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                chatGptModelsSynced.remove(providerId)
                throw cancelled
            } catch (failure: Exception) {
                chatGptModelSyncErrors[providerId] = failure.message ?: "Model synchronization failed"
            }
            refreshProvidersAndAgents()
        }
    }

    private suspend fun requireChatGptProvider(providerId: String): Provider {
        val provider = mederi.providerManager.require(providerId)
        require(provider.authentication == xyz.mederi.provider.domain.model.ProviderAuthentication.CHATGPT_OAUTH) {
            "Provider does not use ChatGPT authorization"
        }
        return provider
    }

    override val supportsChatGptLogin: Boolean get() = true

    override suspend fun startChatGptLogin(providerId: String?): Result<ChatGptAuthState> = runCatching {
        val provider = if (providerId == null) mederi.providerManager.createChatGptProvider() else requireChatGptProvider(providerId)
        chatGptLoginObservers.remove(provider.id)?.cancel()
        chatGptModelsSynced.remove(provider.id)
        chatGptModelSyncErrors.remove(provider.id)
        val state = mederi.chatGptAuth.start(provider.id)
        observeChatGptLogin(provider.id)
        refreshProvidersAndAgents()
        ChatGptAuthState(state.providerId, state.status, state.authUrl, state.email, state.error)
    }

    override suspend fun getChatGptAuthState(providerId: String): Result<ChatGptAuthState> = runCatching {
        requireChatGptProvider(providerId)
        val state = mederi.chatGptAuth.state(providerId)
        if (state.status == "CONNECTED") syncChatGptModels(providerId)
        ChatGptAuthState(state.providerId, state.status, state.authUrl, state.email, state.error, chatGptModelSyncErrors[providerId])
    }

    override suspend fun cancelChatGptLogin(providerId: String): Result<Unit> = runCatching {
        requireChatGptProvider(providerId)
        chatGptLoginObservers.remove(providerId)?.cancel()
        mederi.chatGptAuth.cancel(providerId)
        refreshProvidersAndAgents()
    }

    override suspend fun disconnectChatGpt(providerId: String): Result<Unit> = runCatching {
        requireChatGptProvider(providerId)
        chatGptLoginObservers.remove(providerId)?.cancel()
        try {
            mederi.chatGptAuth.disconnect(providerId)
        } finally {
            chatGptModelsSynced.remove(providerId)
            chatGptModelSyncErrors.remove(providerId)
            refreshProvidersAndAgents()
        }
    }

    override suspend fun readChatGptUsage(providerId: String): Result<ChatGptUsage> = runCatching {
        requireChatGptProvider(providerId)
        check(mederi.chatGptAuth.isConnected(providerId)) { "ChatGPT is not connected" }
        // 新 SIWC 文档未提供可验证的订阅额度 HTTP 接口；不可用 token 消耗估算套餐额度。
        ChatGptUsage(unavailableReason = CHATGPT_USAGE_API_UNAVAILABLE)
    }

    override suspend fun configureProvider(
        providerId: String,
        input: ProviderUpdateInput
    ): Result<Unit> = runCatching {
        if (input.reasoningParameter != null) {
            val provider = mederi.providers.get(providerId)
            if (provider.authentication == ProviderAuthentication.API_KEY && BuiltinProviders.isBuiltinName(provider.name)) {
                throw xyz.mederi.api.exception.MederiValidationException("Reasoning parameters for built-in providers are set by their preset")
            }
        }
        if (input.baseUrl != null || input.name != null || input.reasoningParameter != null || input.metadataOverridesManual != null) {
            mederi.providers.update(
                providerId,
                MederiInputMapper.toUpdateProviderRequest(input).copy(
                    metadataOverridesManual = input.metadataOverridesManual
                )
            )
        }
        if (!input.apiKey.isNullOrBlank()) {
            mederi.providers.addKey(
                providerId,
                xyz.mederi.api.CreateApiKeyRequest(
                    name = "default",
                    value = input.apiKey,
                    isDefault = true
                )
            )
        }
        refreshProvidersAndAgents()
    }

    override suspend fun setProviderRetrySetting(
        providerId: String,
        autoRetryEnabled: Boolean,
        retryMaxDelaySeconds: Int?
    ): Result<Unit> = runCatching {
        mederi.providers.setRetrySettings(providerId, autoRetryEnabled, retryMaxDelaySeconds)
        refreshProvidersAndAgents()
    }

    override suspend fun deleteProvider(providerId: String): Result<Unit> = runCatching {
        chatGptLoginObservers.remove(providerId)?.cancel()
        chatGptModelsSynced.remove(providerId)
        chatGptModelSyncErrors.remove(providerId)
        mederi.providers.delete(providerId)
        refreshProvidersAndAgents()
    }

    override suspend fun addProviderModel(
        providerId: String,
        providerModelId: String,
        name: String,
        supportsThinking: Boolean,
        supportsImages: Boolean,
        contextWindow: Int?,
        maxTokens: Int?,
        reasoningLevels: List<String>,
        isEnabled: Boolean
    ): Result<Unit> = runCatching {
        val parsedLevels = reasoningLevels.mapNotNull { lvl ->
            runCatching { xyz.mederi.provider.domain.model.ReasoningLevel.valueOf(lvl) }.getOrNull()
        }
        mederi.providers.addModel(
            providerId = providerId,
            request = xyz.mederi.api.CreateModelRequest(
                providerModelId = providerModelId,
                name = name,
                supportsReasoning = supportsThinking,
                reasoningLevel = if (supportsThinking) (parsedLevels.firstOrNull() ?: xyz.mederi.provider.domain.model.ReasoningLevel.MEDIUM) else xyz.mederi.provider.domain.model.ReasoningLevel.NONE,
                contextWindow = contextWindow,
                maxTokens = maxTokens,
                supportsImages = supportsImages,
                reasoningLevels = parsedLevels,
                isEnabled = isEnabled
            )
        )
        refreshProvidersAndAgents()
    }

    override suspend fun deleteProviderModel(providerId: String, modelId: String): Result<Unit> = runCatching {
        mederi.providers.deleteModel(providerId, modelId)
        refreshProvidersAndAgents()
    }

    override suspend fun updateProviderModel(
        providerId: String,
        modelId: String,
        name: String?,
        supportsThinking: Boolean?,
        supportsImages: Boolean?,
        contextWindow: Int?,
        maxTokens: Int?,
        reasoningLevels: List<String>?,
        isEnabled: Boolean?,
        optimizeForRequestCount: Boolean?,
    ): Result<Unit> = runCatching {
        val parsedLevels = reasoningLevels?.mapNotNull { lvl ->
            runCatching { xyz.mederi.provider.domain.model.ReasoningLevel.valueOf(lvl) }.getOrNull()
        }
        mederi.providers.updateModel(
            providerId = providerId,
            modelId = modelId,
            request = xyz.mederi.api.UpdateModelRequest(
                name = name,
                supportsReasoning = supportsThinking,
                supportsImages = supportsImages,
                contextWindow = contextWindow,
                maxTokens = maxTokens,
                reasoningLevels = parsedLevels,
                isEnabled = isEnabled,
                optimizeForRequestCount = optimizeForRequestCount,
            )
        )
        refreshProvidersAndAgents()
    }

    override suspend fun setModelEnabled(providerId: String, modelId: String, enabled: Boolean): Result<Unit> = runCatching {
        mederi.providers.updateModel(
            providerId = providerId,
            modelId = modelId,
            request = xyz.mederi.api.UpdateModelRequest(isEnabled = enabled)
        )
        refreshProvidersAndAgents()
    }

    override suspend fun refreshProviderModels(providerId: String, overrideExisting: Boolean): Result<List<String>> = runCatching {
        // 必须走 ProviderApi.refreshModels（拉取 + 合并落库）；
        // 不能用 providerManager.fetchRemoteModelIds —— 那是只拉取不落库的裸方法
        val ids = mederi.providers.refreshModels(providerId, overrideExisting)
        chatGptModelSyncErrors.remove(providerId)
        // 落库后必须刷新 UI StateFlow，否则设置页模型列表停留在旧数据
        refreshProvidersAndAgents()
        ids
    }

    override suspend fun autoSetupProviderModels(providerId: String): Result<Int> = runCatching {
        val updated = mederi.providers.autoSetupModels(providerId)
        refreshProvidersAndAgents()
        updated
    }

    override suspend fun createCustomProvider(input: CreateCustomProviderInput): Result<ProviderConfig> = runCatching {
        if (input.type !in ProtocolType.CREATABLE) {
            throw xyz.mederi.api.exception.MederiValidationException("Unsupported custom provider protocol: ${input.type.name}")
        }
        val created = mederi.providers.create(MederiInputMapper.toCreateProviderRequest(input))
        refreshProvidersAndAgents()
        // ProviderApi.create 返回的是 key/model 添加前的对象，需要重新 get 才能拿到合并后的 key。
        val provider = mederi.providers.get(created.id)
        toProviderConfig(provider)
    }

    override suspend fun addProviderApiKey(
        providerId: String,
        name: String,
        key: String,
        isDefault: Boolean
    ): Result<ApiKeyOption> = runCatching {
        val apiKey = mederi.providers.addKey(
            providerId,
            xyz.mederi.api.CreateApiKeyRequest(
                name = name,
                value = key,
                isDefault = isDefault
            )
        )
        refreshProvidersAndAgents()
        MederiModelMapper.toApiKeyOption(apiKey)
    }

    override suspend fun deleteProviderApiKey(providerId: String, keyId: String): Result<Unit> = runCatching {
        mederi.providers.deleteKey(providerId, keyId)
        refreshProvidersAndAgents()
    }

    override suspend fun setDefaultProviderApiKey(providerId: String, keyId: String): Result<Unit> = runCatching {
        mederi.providers.setDefaultKey(providerId, keyId)
        refreshProvidersAndAgents()
    }

    // ------------------------------------------------------------------
    // Message
    // ------------------------------------------------------------------

    override suspend fun sendMessage(conversationId: String, input: ChatPromptInput): Result<Unit> = runCatching {
        DebugLog.section("AiCore", "MederiAiCore.sendMessage")
        DebugLog.data("AiCore", "conversationId", conversationId)
        DebugLog.data("AiCore", "input.model", "${input.model?.id} (${input.model?.name})")
        DebugLog.data("AiCore", "input.apiKeyId", input.apiKeyId)
        DebugLog.data("AiCore", "input.agent", "${input.agent?.id} (${input.agent?.name})")
        DebugLog.data("AiCore", "input.thinkingLevel", input.thinkingLevel)
        val model = input.model?.let { findCoreModel(it.id) }
        DebugLog.data("AiCore", "findCoreModel result", "${model?.id} (${model?.name}), providerModelId=${model?.providerModelId}, supportsReasoning=${model?.supportsReasoning}")
        val agentConfig = MederiInputMapper.toAgentConfig(input.agent, model, input.thinkingLevel)
        DebugLog.data("AiCore", "AgentConfig", "agentMode=${agentConfig.agentMode}, aiModel=${agentConfig.aiModel?.id}, reasoningLevel=${agentConfig.reasoningLevel}")
        val parts = MederiInputMapper.toMessageParts(input)
        DebugLog.data("AiCore", "parts count", parts.size)
        DebugLog.data("AiCore", "text", (parts.filterIsInstance<xyz.mederi.domain.model.MessagePart.Text>().firstOrNull()?.text ?: ""))
        val request = SendMessageRequest(
            agentConfig = agentConfig,
            parts = parts,
            apiKeyId = input.apiKeyId,
            messageId = input.messageId
        )
        // 记录该供应商最近一次选定的 key（供自动命名等非 turn 操作跟随；仅内存，不落库）
        if (input.apiKeyId != null) {
            input.model?.let { lastApiKeyIdByProvider[it.provider] = input.apiKeyId }
        }
        // 新 turn 开始：清除陈旧错误，避免 re-attach 水合到上一轮的错误
        lastErrorBySessionId.remove(conversationId)
        mederi.sessions.sendMessage(conversationId, request)
    }

    // 旧调用方兼容入口：发送/插话的状态决策全部由 Core 执行。
    override suspend fun steerMessage(conversationId: String, input: ChatPromptInput): Result<Unit> =
        sendMessage(conversationId, input)

    override suspend fun abort(conversationId: String): Result<Unit> = runCatching {
        mederi.sessions.abort(conversationId)
    }

    override suspend fun rollbackToMessage(conversationId: String, messageId: String): Result<Unit> = runCatching {
        mederi.sessions.rollbackToMessage(conversationId, messageId)
    }

    override suspend fun resolveQuestion(
        conversationId: String,
        questionId: String,
        answers: List<List<String>>,
        declined: Boolean,
        declineReason: String?
    ): Result<Unit> = runCatching {
        DebugLog.event("AiCore", "resolveQuestion conversationId=$conversationId questionId=$questionId answers=${answers.size} declined=$declined")
        mederi.sessions.resolveQuestion(conversationId, questionId, answers, declined, declineReason)
    }

    override suspend fun getPlanAcceptanceReport(conversationId: String, planId: String): Result<String> = runCatching {
        mederi.sessions.getPlanAcceptanceReport(conversationId, planId)
    }

    /**
     * 项目级计划列表：与执行链共用 [MederiPaths.projectPlansRoot]；按该项目各会话聚合同一个
     * [xyz.mederi.plan.PlanStore] 的 listBySession（覆盖 plans / plans-done / plans-voided），
     * 同 ID 只留一份，按 plan.json 最后修改时间降序。文件时间和状态版本号都是真值，不造默认值。
     */
    override suspend fun getProjectPlans(projectId: String): Result<List<xyz.mederi.core.contract.models.ProjectPlanItem>> =
        withContext(Dispatchers.IO) {
            runCatching {
                loadProjectPlansWithCardIds(projectId).map { it.first }
            }
        }

    /**
     * 卡 ↔ 计划查询桥：复用 [getProjectPlans] 的会话枚举路径（含 plans-done / plans-voided），
     * 在映射前按 core Plan 的 kanbanCardId 过滤；不扫描目录、不按标题猜测关联。
     */
    override suspend fun getRequirementPlans(
        projectId: String,
        cardId: String,
    ): Result<List<xyz.mederi.core.contract.models.ProjectPlanItem>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val target = cardId.trim()
                if (target.isEmpty()) emptyList()
                else loadProjectPlansWithCardIds(projectId)
                    .filter { it.second == target }
                    .map { it.first }
            }
        }

    /** 汇报已读 revision：每次成功标记 +1，本地触发计划观察流整表重拉（不新增事件类型）。 */
    private val planReportReadRevision = MutableStateFlow(0L)

    /**
     * 幂等标记计划汇报已读：只写项目级读表（plans-reports-read.json），不改 plan.json/plan.md；
     * 计划不存在时 Result 失败。成功后 revision +1 让 [observeProjectPlans] 立即重拉列表。
     */
    override suspend fun markPlanReportRead(projectId: String, planId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val paths = requireNotNull(mederi.paths) { "未配置工作目录，无法读取计划" }
                val store = xyz.mederi.plan.PlanStore(projectId, paths.projectPlansRoot(projectId))
                if (store.allPlansIncludingArchived().none { it.id == planId }) {
                    error("Plan not found: $planId")
                }
                store.markPlanReportRead(planId)
                planReportReadRevision.value += 1
                Unit
            }
        }

    /** 项目计划 → (契约投影, 绑定卡片 ID)；仅作为两个公开查询的共用读取路径。 */
    private suspend fun loadProjectPlansWithCardIds(
        projectId: String,
    ): List<Pair<xyz.mederi.core.contract.models.ProjectPlanItem, String?>> {
        val paths = requireNotNull(mederi.paths) { "未配置工作目录，无法读取计划" }
        val store = xyz.mederi.plan.PlanStore(projectId, paths.projectPlansRoot(projectId))
        val readReports = store.readPlanReports()
        return mederi.sessions.list()
            .filter { it.projectId == projectId }
            .flatMap { session -> store.listBySession(session.id) }
            .distinctBy { it.id }
            .map { plan ->
                val fileTime = store.getPlanAbsolutePath(plan.id)?.let { path ->
                    File(path).takeIf { it.isFile }?.lastModified()
                }
                val updatedAt = fileTime ?: runCatching {
                    kotlin.time.Instant.parse(plan.createdAt).toEpochMilliseconds()
                }.getOrElse { 0L }
                xyz.mederi.core.contract.models.ProjectPlanItem(
                    id = plan.id,
                    title = plan.title,
                    version = plan.version,
                    status = plan.status.name,
                    summary = plan.summary,
                    updatedAt = updatedAt,
                    subtasks = plan.subtasks.map {
                        xyz.mederi.core.contract.models.ProjectPlanSubtaskItem(
                            index = it.index,
                            name = it.name,
                            status = it.status.name,
                        )
                    },
                    sessionId = plan.sessionId,
                    reportRead = plan.id in readReports,
                    voidRequestPending = plan.hasPendingVoidRequest,
                ) to plan.kanbanCardId
            }
            .sortedByDescending { it.first.updatedAt }
    }

    /**
     * 项目计划全量观察流：首帧 current value，此后计划相关事件（不精确过滤 projectId，
     * 与本桥成功标记汇报已读的 revision 变化；重拉取 [getProjectPlans] 自身按 projectId 聚合）
     * 到达即以 collectLatest 整表重拉。
     * 冷流门禁与看板流一致——mederi 是 lateinit，解引用推迟到收集期。
     */
    override fun observeProjectPlans(projectId: String): Flow<List<xyz.mederi.core.contract.models.ProjectPlanItem>> =
        channelFlow {
            _isReady.first { it }
            merge(
                mederi.sessions.events()
                    .filter { isProjectPlansRelevantEvent(it.type) }
                    .map { Unit },
                planReportReadRevision.drop(1).map { Unit },
            )
                .onStart { emit(Unit) }
                // collectLatest 的变换体运行在子协程，必须用线程安全的 send（flow{emit} 会违反流不变式）
                .collectLatest { send(getProjectPlans(projectId).getOrThrow()) }
        }.flowOn(Dispatchers.IO)

    /**
     * 项目计划详情：与列表共用 [MederiPaths.projectPlansRoot]，从真 plan.json 投影子任务与人工确认项。
     * 优先读活跃目录，归档/作废计划回退到该项目会话的文档读取路径；sessionId 恒取计划自身字段。
     */
    override suspend fun getPlanDetail(
        projectId: String,
        planId: String,
    ): Result<xyz.mederi.core.contract.models.PlanDetail> = withContext(Dispatchers.IO) {
        runCatching {
            val paths = requireNotNull(mederi.paths) { "未配置工作目录，无法读取计划" }
            val store = xyz.mederi.plan.PlanStore(projectId, paths.projectPlansRoot(projectId))
            val plan = store.load(planId)
                ?: mederi.sessions.list()
                    .filter { it.projectId == projectId }
                    .firstNotNullOfOrNull { session -> store.loadPlanForDocument(session.id, planId) }
                ?: throw xyz.mederi.api.exception.MederiNotFoundException("Plan not found: $planId")
            val fileTime = store.getPlanAbsolutePath(plan.id)?.let { File(it).takeIf { it.isFile }?.lastModified() }
            xyz.mederi.core.contract.models.PlanDetail(
                id = plan.id,
                title = plan.title,
                projectId = plan.projectId,
                sessionId = plan.sessionId,
                version = plan.version,
                status = plan.status.name,
                summary = plan.summary,
                updatedAt = fileTime ?: runCatching {
                    kotlin.time.Instant.parse(plan.createdAt).toEpochMilliseconds()
                }.getOrElse { 0L },
                subtasks = plan.subtasks.map { subtask ->
                    xyz.mederi.core.contract.models.PlanDetailSubtask(
                        index = subtask.index,
                        name = subtask.name,
                        status = subtask.status.name,
                        manualCases = subtask.cases
                            .filter { it.manual || it.kind == xyz.mederi.plan.CaseKind.MANUAL }
                            .map { case ->
                                xyz.mederi.core.contract.models.PlanDetailManualCase(
                                    id = case.id,
                                    input = case.input,
                                    expectedCriteria = planDetailExpectedText(case.expected),
                                    observationSource = case.observationSource,
                                )
                            },
                    )
                },
            )
        }
    }

    /**
     * 按需读取计划正文及预览用修订记录，或指定子任务的 Spec 原文。
     * 空/越界子任务与计划不存在同样按 Not Found 语义失败。
     */
    override suspend fun getPlanDocument(
        conversationId: String, planId: String, subtaskIndex: Int?
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val store = planStoreForSession(conversationId)
            val plan = store.loadPlanForDocument(conversationId, planId)
                ?: throw xyz.mederi.api.exception.MederiNotFoundException("Plan not found: $planId")
            if (subtaskIndex == null) {
                store.planDocumentMarkdown(plan)
            } else {
                plan.subtasks.getOrNull(subtaskIndex)?.spec?.takeIf { it.isNotBlank() }
                    ?: throw xyz.mederi.api.exception.MederiNotFoundException(
                        "Spec not found for subtask $subtaskIndex of plan: $planId"
                    )
            }
        }
    }

    /** 项目级文档正文：按 (projectId, docId) 读 documents 表，异常保留 MederiException 语义供 server 映射状态码。 */
    override suspend fun getProjectDocument(projectId: String, docId: String): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching { mederi.readProjectDocument(projectId, docId) }
        }

    /** 项目文档列表：core 侧只出概要（不含正文/内部路径），此处仅做同名 DTO 的跨模块投影。 */
    override suspend fun listProjectDocuments(projectId: String): Result<List<ProjectDocumentSummary>> =
        withContext(Dispatchers.IO) {
            runCatching {
                mederi.listProjectDocuments(projectId).map { doc ->
                    ProjectDocumentSummary(
                        docId = doc.docId,
                        title = doc.title,
                        status = doc.status,
                        mimeType = doc.mimeType,
                        sizeBytes = doc.sizeBytes,
                        lineCount = doc.lineCount,
                        charCount = doc.charCount,
                        createdAt = doc.createdAt,
                    )
                }
            }
        }

    // === 项目文档中心（目录即真理源；已读状态落 data.db） ===

    override suspend fun listProjectDocCenter(projectId: String): Result<List<ProjectDocCenterItem>> =
        withContext(Dispatchers.IO) {
            runCatching {
                mederi.listProjectDocCenter(projectId).map { item ->
                    ProjectDocCenterItem(
                        docId = item.docId,
                        title = item.title,
                        category = item.category,
                        version = item.version,
                        updatedAt = item.updatedAt,
                        author = item.author,
                        description = item.description,
                        unread = item.unread,
                        readOnly = item.readOnly,
                    )
                }
            }
        }

    override suspend fun readProjectDocCenterDoc(projectId: String, docId: String): Result<ProjectDocCenterDoc> =
        withContext(Dispatchers.IO) {
            runCatching {
                val doc = mederi.readProjectDocCenterDoc(projectId, docId)
                ProjectDocCenterDoc(
                    docId = doc.docId,
                    title = doc.title,
                    category = doc.category,
                    description = doc.description,
                    version = doc.version,
                    updatedAt = doc.updatedAt,
                    author = doc.author,
                    content = doc.content,
                    revisions = doc.revisions.map {
                        ProjectDocRevision(it.version, it.time, it.author, it.note)
                    },
                    readOnly = doc.readOnly,
                )
            }
        }

    override suspend fun markProjectDocRead(projectId: String, docId: String): Result<Unit> =
        withContext(Dispatchers.IO) { runCatching { mederi.markProjectDocRead(projectId, docId) } }

    override suspend fun markSessionRead(conversationId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            val written = runCatching { mederi.markSessionRead(conversationId) }
            // 已读时间推进后整表重投影：Conversation.lastReadAt 更新 → 列表 hasUnread 立即收敛为 false。
            // 写入失败不重投影（未写入不冒充已读）；重投影失败不覆盖写入结果（后续事件再刷新）。
            @Suppress("UNUSED_VARIABLE")
            val ignoredRefresh = if (written.isSuccess) runCatching { refreshProjects() }.getOrNull() else null
            written
        }

    override suspend fun resolvePlanApproval(
        conversationId: String,
        planId: String,
        approved: Boolean
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching { mederi.sessions.resolvePlanApproval(conversationId, planId, approved) }
    }

    override suspend fun resolvePlanVoidRequest(
        conversationId: String,
        planId: String,
        approved: Boolean
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching { mederi.sessions.resolvePlanVoidRequest(conversationId, planId, approved) }
    }

    override suspend fun updateConversationSettings(
        conversationId: String,
        input: UpdateConversationSettingsInput
    ): Result<Unit> = runCatching {
        DebugLog.section("AiCore", "MederiAiCore.updateConversationSettings")
        DebugLog.data("AiCore", "conversationId", conversationId)
        DebugLog.data("AiCore", "input.model", "${input.model?.id} (${input.model?.name})")
        DebugLog.data("AiCore", "input.agent", "${input.agent?.id} (${input.agent?.name})")
        DebugLog.data("AiCore", "input.apiKeyId", input.apiKeyId)
        DebugLog.data("AiCore", "input.thinkingLevel", input.thinkingLevel)
        DebugLog.data("AiCore", "input.draftTextLen", input.draftText.length.toString())
        val coreModel = input.model?.let { findCoreModel(it.id) }
        // 全量覆盖写（updateComposeState 做 SET 非 COALESCE）：agentMode 参数非 null，
        // agent 为 null 时兜底 AUTONOMOUS（null 语义由调用方传入的 input 字段表达，agent 空 = 清空态）。
        val agentMode = input.agent?.let {
            runCatching { xyz.mederi.domain.model.AgentMode.valueOf(it.mode.name) }.getOrNull()
        } ?: xyz.mederi.domain.model.AgentMode.AUTONOMOUS
        val reasoningLevel = MederiInputMapper.toReasoningLevel(input.thinkingLevel)
        mederi.sessions.updateComposeState(
            conversationId,
            agentMode = agentMode,
            aiModel = coreModel,
            reasoningLevel = reasoningLevel,
            apiKeyId = input.apiKeyId,
            draftText = input.draftText
        )
        // _projects 投影原地刷新：draftText / 模型 / Agent / API Key / 推理档写库不触发终态事件，
        // 不会走到 refreshProjects（全量 sessions.list() 重读）——只 patch 对应会话的配置字段，
        // 让草稿 / 设置改动实时回流 UI；status / updatedAt 等不动，避免覆盖并发流式驱动的状态。
        // 与 refreshProjects 同锁（stateMutex）：整表重读若在写库前读到旧值、却在本 patch 之后才落回
        // _projects，会把刚写的草稿/设置冲回旧值且无人再刷新（丢更新）。
        stateMutex.withLock {
            _projects.update { projects ->
                projects.map { project ->
                    if (project.conversations.none { it.id == conversationId }) project else {
                        project.copy(
                            conversations = project.conversations.map { conv ->
                                if (conv.id != conversationId) conv else conv.copy(
                                    modelId = input.model?.id,
                                    modelProvider = input.model?.provider,
                                    agent = agentMode.name,
                                    apiKeyId = input.apiKeyId,
                                    thinkingLevel = reasoningLevel?.name,
                                    draftText = input.draftText,
                                )
                            }
                        )
                    }
                }
            }
        }
    }

    override suspend fun compressHistory(conversationId: String): Result<Unit> = runCatching {
        mederi.sessions.compressHistory(conversationId)
    }

    override suspend fun listMessages(conversationId: String): Result<List<ChatMessage>> = runCatching {
        val messages = mederi.sessions.listMessages(conversationId)
        val toolResults = MederiModelMapper.buildToolResultsById(messages)
        messages.map { MederiModelMapper.toChatMessage(it, toolResults) }
    }

    override suspend fun listMessagesPage(conversationId: String): Result<MessagesPage> = withContext(Dispatchers.IO) {
        runCatching {
            val messages = mederi.sessions.listMessages(conversationId)
            val toolResults = MederiModelMapper.buildToolResultsById(messages)
            val usage = MederiModelMapper.toUsageProjection(messages, mederi.sessions.listModelRequests(conversationId), ::referencePricing, ::providerPricing)
            MessagesPage(
                messages = messages.map { MederiModelMapper.toChatMessage(it, toolResults) },
                tokenUsage = usage.tokens,
                contextUsedTokens = mederi.sessions.contextUsedTokens(conversationId).toLong(),
                requestCount = usage.requestCount,
                lastRequestUsage = usage.lastRequest,
                cost = usage.cost,
            )
        }
    }

    override suspend fun getMessage(
        conversationId: String,
        messageId: String
    ): Result<ChatMessage> = runCatching {
        // 单条消息无法拿到与 ToolCall 跨消息配对的 ToolResult（在同会话紧随的 user 消息），保持单条映射
        val msg = mederi.sessions.getMessage(conversationId, messageId)
        MederiModelMapper.toChatMessage(msg)
    }

    override suspend fun listRawMessages(conversationId: String): Result<List<RawMessageDto>> = runCatching {
        mederi.sessions.listRawMessages(conversationId).map { record ->
            val proj = rawMessageProjection(record)
            RawMessageDto(
                seq = record.seq,
                messageId = record.messageId,
                role = record.role,
                payload = record.payload,
                createdAt = record.createdAt,
                // 4 个诊断列：从 core RawMessageRecord 同名透传（HistoryStore 已抽取落库）
                modelId = record.modelId,
                durationMs = record.durationMs,
                finishReason = record.finishReason,
                status = record.status,
                // 投影字段：jvmMain 侧解析 core payload JSON（core schema 在 JVM 侧合法可见）
                summaryLabel = proj.summaryLabel,
                inputTokens = proj.inputTokens,
                outputTokens = proj.outputTokens
            )
        }
    }

    /**
     * 从 core RawMessageRecord 提取投影字段（summaryLabel + token）。
     *
     * 这段逻辑此前在 commonMain RawMessagesViewModel 里手解 JSON key——core 的落库 JSON schema
     * 在 JVM 侧合法可见，移到 jvmMain 桥是合规的。commonMain UI 只读 DTO 字段，不碰 JSON。
     *
     * 解析失败 / 缺字段 → null（不崩，不兜底）。
     */
    private data class RawMessageProjection(
        val summaryLabel: String?,
        val inputTokens: Long?,
        val outputTokens: Long?,
    )

    private fun rawMessageProjection(record: xyz.mederi.api.RawMessageDto): RawMessageProjection {
        val json = runCatching {
            kotlinx.serialization.json.Json.parseToJsonElement(record.payload)
        }.getOrNull() ?: return RawMessageProjection(null, null, null)

        val jsonObj = runCatching { json.jsonObject }.getOrNull()
            ?: return RawMessageProjection(null, null, null)

        // ── token 提取 ──
        val inputTokens = jsonObj["inputTokens"]?.let {
            runCatching { it.jsonPrimitive.content.toLongOrNull() }.getOrNull()
        } ?: jsonObj["tokens"]?.let { tokensObj ->
            runCatching { tokensObj.jsonObject["input"]?.jsonPrimitive?.content?.toLongOrNull() }.getOrNull()
        }
        val outputTokens = jsonObj["outputTokens"]?.let {
            runCatching { it.jsonPrimitive.content.toLongOrNull() }.getOrNull()
        } ?: jsonObj["tokens"]?.let { tokensObj ->
            runCatching { tokensObj.jsonObject["output"]?.jsonPrimitive?.content?.toLongOrNull() }.getOrNull()
        }

        // ── summary label 提取 ──
        val summaryLabel = extractSummaryLabelFromJson(jsonObj, record.role)

        return RawMessageProjection(summaryLabel, inputTokens, outputTokens)
    }

    /**
     * 从 core payload JSON 提取消息摘要标签（如 "text"、"bash"、"user: hello..."）。
     * 逻辑与旧 RawMessagesViewModel.extractSummaryLabel 完全一致，但读的是 core 的 JSON schema。
     */
    private fun extractSummaryLabelFromJson(jsonObj: kotlinx.serialization.json.JsonObject, recordRole: String): String? {
        val role = jsonObj["role"]?.let {
            runCatching { it.jsonPrimitive.content }.getOrNull()
        } ?: recordRole
        val parts = jsonObj["parts"]?.let {
            runCatching { it.jsonArray }.getOrNull()
        }

        if (role.equals("user", ignoreCase = true)) {
            val textPart = parts?.mapNotNull {
                runCatching { it.jsonObject }.getOrNull()
            }?.firstOrNull {
                it["text"] != null ||
                    it["type"]?.let { t ->
                        runCatching { t.jsonPrimitive.content.contains("Text", ignoreCase = true) }.getOrDefault(false)
                    } ?: false
            }
            val text = textPart?.get("text")?.let {
                runCatching { it.jsonPrimitive.content }.getOrNull()
            }
            if (!text.isNullOrBlank()) {
                val clean = xyz.mederi.util.PromptComposer.sanitizeUserVisibleText(text).trim()
                val firstLine = clean.lines().firstOrNull()?.trim().orEmpty()
                return "user: " + (if (firstLine.length > 50) firstLine.take(50) + "..." else firstLine)
            }
            val toolResultPart = parts?.mapNotNull {
                runCatching { it.jsonObject }.getOrNull()
            }?.firstOrNull {
                it["tool"] != null && it["output"] != null
            }
            if (toolResultPart != null) {
                val toolName = toolResultPart["tool"]?.let {
                    runCatching { it.jsonPrimitive.content }.getOrNull()
                } ?: "tool"
                return "$toolName result"
            }
            return "user"
        }

        if (parts != null && parts.isNotEmpty()) {
            val partLabels = mutableListOf<String>()
            for (partElement in parts) {
                val partObj = runCatching { partElement.jsonObject }.getOrNull() ?: continue
                val tool = partObj["tool"]?.let {
                    runCatching { it.jsonPrimitive.content }.getOrNull()
                }
                if (!tool.isNullOrBlank()) {
                    partLabels.add(tool)
                } else if (partObj["content"] != null || partObj["summary"] != null ||
                    partObj["type"]?.let { t ->
                        runCatching { t.jsonPrimitive.content.contains("Reasoning", ignoreCase = true) }.getOrDefault(false)
                    } ?: false
                ) {
                    partLabels.add("reasoning")
                } else if (partObj["text"] != null ||
                    partObj["type"]?.let { t ->
                        runCatching { t.jsonPrimitive.content.contains("Text", ignoreCase = true) }.getOrDefault(false)
                    } ?: false
                ) {
                    partLabels.add("text")
                }
            }
            if (partLabels.isNotEmpty()) {
                val distinctLabels = mutableListOf<String>()
                for (lbl in partLabels) {
                    if (distinctLabels.isEmpty() || distinctLabels.last() != lbl) {
                        distinctLabels.add(lbl)
                    }
                }
                return distinctLabels.joinToString(" + ")
            }
        }

        return role.lowercase()
    }

    override suspend fun getProcessStats(): Result<ProcessStats> = runCatching {
        // 本进程 = desktop/server 宿主进程整体（UI、core、Ktor、GC 全部线程都在口径内）
        val stats = xyz.mederi.debug.ProcessStatsMonitor.snapshot()
        ProcessStats(
            cpuUsage = stats.cpuUsage,
            cpuCores = stats.cpuCores,
            heapUsedBytes = stats.heapUsedBytes,
            heapCommittedBytes = stats.heapCommittedBytes,
            heapMaxBytes = stats.heapMaxBytes,
            rssBytes = stats.rssBytes,
            timestampMillis = stats.timestampMillis
        )
    }

    override suspend fun getUsageStatistics(): Result<UsageStatistics> = withContext(Dispatchers.IO) {
        runCatching {
            // 全库账本（跨 owner/跨会话），按 供应商+Key+模型 聚合；估价双算 referencePricing + providerPricing（与单会话对称）
            val records = mederi.sessions.listAllModelRequests()
            joinApiKeyNames(
                MederiModelMapper.toCumulativeUsageStatistics(records, ::referencePricing, ::providerPricing),
                _providers.value,
            )
        }
    }

    override suspend fun getProjectUsageStatistics(projectId: String): Result<UsageStatistics> =
        withContext(Dispatchers.IO) {
            runCatching {
                // 只换数据源（按 ownerSessionId 限定到项目会话），聚合/双价/join 与全局统计完全同源
                val records = mederi.listModelRequestsForProject(projectId)
                joinApiKeyNames(
                    MederiModelMapper.toCumulativeUsageStatistics(records, ::referencePricing, ::providerPricing),
                    _providers.value,
                )
            }
        }

    override fun events(): Flow<CoreEvent> =
        mederi.sessions.events().map { MederiModelMapper.toCoreEvent(it) }

    // ------------------------------------------------------------------
    // Diff
    // ------------------------------------------------------------------

    override suspend fun getFileDiffs(
        conversationId: String,
        messageId: String?
    ): Result<List<FileDiff>> = runCatching {
        mederi.sessions.getFileDiffs(conversationId, messageId)
            .map { MederiModelMapper.toFileDiff(it) }
    }

    override suspend fun previewOffice(conversationId: String, path: String): Result<String> = runCatching {
        val session = mederi.sessions.get(conversationId)
        val project = mederi.projects.get(session.projectId)
        // 路径解析：相对路径基于项目目录
        val file = java.io.File(path).let { f ->
            if (f.isAbsolute) f else java.io.File(project.directory, path)
        }
        if (!file.exists()) throw IllegalArgumentException("File not found: $path")
        if (!file.isFile) throw IllegalArgumentException("Not a file: $path")
        xyz.mederi.office.OfficeConverter.toHtml(file.absolutePath)
    }

    // ------------------------------------------------------------------
    // 需求看板（D06 看板域）
    // ------------------------------------------------------------------

    /** 看板 Manager：data.db 项目级（纯内存模式无 configDir 时为 null → 看板不可用，fail-fast）。 */
    private fun kanban(): xyz.mederi.kanban.RequirementManager =
        mederi.kanban ?: throw IllegalStateException("看板不可用（纯内存模式无 data.db）")

    override fun observeProjectRequirements(projectId: String): Flow<List<RequirementSummaryDto>> = flow {
        // 冷流门禁：mederi 是 lateinit，本流在 initialize() 完成前会被 ViewModel 构造期 combine
        // 实参求值同步触达（照 observeAssistantConversations），必须把解引用挪进收集期。
        _isReady.first { it }
        mederi.sessions.events()
            .filter { isRequirementsRelevantEvent(it.type) && it.payload["projectId"] == projectId }
            .map { Unit }
            .onStart { emit(Unit) }
            .map { loadRequirementSummaries(projectId) }
            .collect { emit(it) }
    }.flowOn(Dispatchers.IO)

    private suspend fun loadRequirementSummaries(projectId: String): List<RequirementSummaryDto> =
        withContext(Dispatchers.IO) {
            kanban().listSummaries(projectId).map { it.toRequirementSummaryDto() }
        }

    override suspend fun listRequirementSummaries(
        projectId: String,
        onlyDone: Boolean,
        page: Int,
        pageSize: Int,
    ): Result<List<RequirementSummaryDto>> = withContext(Dispatchers.IO) {
        runCatching {
            if (onlyDone) {
                kanban().listDoneSummaries(projectId, page, pageSize)
            } else {
                kanban().listSummaries(projectId)
            }.map { it.toRequirementSummaryDto() }
        }
    }

    override suspend fun getRequirementDetail(requirementId: String): Result<RequirementItemDto> =
        withContext(Dispatchers.IO) {
            runCatching {
                val manager = kanban()
                val requirement = manager.getDetail(requirementId)
                    ?: throw NoSuchElementException("Requirement not found: $requirementId")
                requirement.toRequirementItemDto(manager.listRevisions(requirementId))
            }
        }

    override suspend fun addRequirement(projectId: String, input: AddRequirementInput): Result<RequirementItemDto> =
        withContext(Dispatchers.IO) {
            runCatching {
                val manager = kanban()
                val created = manager.create(
                    projectId = projectId,
                    type = input.type.toCoreRequirementType(),
                    title = input.title,
                    summary = input.summary,
                    detail = input.detail,
                    status = input.status.toCoreRequirementStatus(),
                    sessionId = "",
                )
                created.toRequirementItemDto(manager.listRevisions(created.id))
            }
        }

    override suspend fun updateRequirement(requirementId: String, input: UpdateRequirementInput): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val manager = kanban()
                val existing = manager.getDetail(requirementId)
                    ?: throw NoSuchElementException("Requirement not found: $requirementId")
                manager.update(
                    requirement = existing.copy(
                        title = input.title,
                        summary = input.summary,
                        detail = input.detail,
                        type = input.type.toCoreRequirementType(),
                        status = input.status.toCoreRequirementStatus(),
                    ),
                    revisionNote = input.revisionNote,
                    sessionId = "",
                )
                Unit
            }
        }

    override suspend fun updateRequirementStatus(
        requirementId: String,
        newStatus: String,
        revisionNote: String,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val manager = kanban()
            manager.getDetail(requirementId)
                ?: throw NoSuchElementException("Requirement not found: $requirementId")
            manager.updateStatus(
                requirementId = requirementId,
                newStatus = newStatus.toCoreRequirementStatus(),
                revisionNote = revisionNote,
                sessionId = "",
            )
            Unit
        }
    }

    override suspend fun deleteRequirement(requirementId: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val manager = kanban()
            manager.getDetail(requirementId)
                ?: throw NoSuchElementException("Requirement not found: $requirementId")
            manager.delete(requirementId, sessionId = "")
        }
    }

    // 人工验收（用户裁决，不进 AI 工具面）：只走契约/桌面桥，转调 Manager 并回传带 review 的全量 DTO。
    override suspend fun approveRequirement(requirementId: String, reviewer: String): Result<RequirementItemDto> =
        withContext(Dispatchers.IO) {
            runCatching {
                val manager = kanban()
                val approved = manager.approveRequirement(requirementId, reviewer)
                approved.toRequirementItemDto(manager.listRevisions(requirementId))
            }
        }

    override suspend fun rejectRequirement(
        requirementId: String,
        reviewer: String,
        reason: String,
    ): Result<RequirementItemDto> = withContext(Dispatchers.IO) {
        runCatching {
            val manager = kanban()
            val rejected = manager.rejectRequirement(requirementId, reviewer, reason)
            rejected.toRequirementItemDto(manager.listRevisions(requirementId))
        }
    }

    // ───── 看板域映射：core Requirement* → 契约 DTO（type/status 传枚举名，接收侧解析降级） ─────

    private fun xyz.mederi.domain.model.RequirementSummary.toRequirementSummaryDto(): RequirementSummaryDto =
        RequirementSummaryDto(
            id = id,
            projectId = projectId,
            type = type.name,
            title = title,
            status = status.name,
            createdAt = createdAt,
            updatedAt = updatedAt,
            reviewStatus = review?.status,
            reviewReviewer = review?.reviewer,
            reviewReviewedAt = review?.reviewedAt,
            reviewRejectionReason = review?.rejectionReason,
        )

    private fun xyz.mederi.domain.model.RequirementRevision.toRequirementRevisionDto(): RequirementRevisionDto =
        RequirementRevisionDto(
            requirementId = requirementId,
            revisionNote = revisionNote,
            createdAt = createdAt,
            changedFields = changedFields,
        )

    private fun xyz.mederi.domain.model.Requirement.toRequirementItemDto(
        revisions: List<xyz.mederi.domain.model.RequirementRevision>,
    ): RequirementItemDto = RequirementItemDto(
        id = id,
        projectId = projectId,
        type = type.name,
        title = title,
        summary = summary,
        detail = detail,
        status = status.name,
        createdAt = createdAt,
        updatedAt = updatedAt,
        revisions = revisions.map { it.toRequirementRevisionDto() },
        reports = reports.map { report ->
            xyz.mederi.core.contract.models.RequirementReportDto(
                title = report.title,
                content = report.content,
                createdAt = report.createdAt,
                sessionId = report.sessionId,
            )
        },
        // 会话痕迹随详情出桥：roles 用枚举名列表（排序保证跨端稳定），不镜像 core 枚举类型。
        sessionRecords = sessionRecords.map { record ->
            xyz.mederi.core.contract.models.RequirementSessionRecordDto(
                sessionId = record.sessionId,
                title = record.title,
                roles = record.roles.map { it.name }.sorted(),
                updatedAt = record.updatedAt,
            )
        },
        reviewStatus = review?.status,
        reviewReviewer = review?.reviewer,
        reviewReviewedAt = review?.reviewedAt,
        reviewRejectionReason = review?.rejectionReason,
    )

    private fun String.toCoreRequirementType(): xyz.mederi.domain.model.RequirementType =
        xyz.mederi.domain.model.RequirementType.valueOf(this)

    private fun String.toCoreRequirementStatus(): xyz.mederi.domain.model.RequirementStatus =
        xyz.mederi.domain.model.RequirementStatus.valueOf(this)

    // ------------------------------------------------------------------
    // State refresh
    // ------------------------------------------------------------------

    private suspend fun refreshGlobalState() = stateMutex.withLock {
        refreshProvidersAndModelsLocked()
        refreshProjectsLocked()
    }

    /** 会话是否正等待用户：core 内存真值（挂起提问 / 待批计划 / 待批执行批准），不依赖事件送达。 */
    private suspend fun isWaitingOnUser(sessionId: String): Boolean =
        mederi.sessions.isWaitingOnUser(sessionId)

    private suspend fun refreshProjects() = stateMutex.withLock {
        refreshProjectsLocked()
    }

    private suspend fun refreshProjectsLocked() {
        // 投影层过滤：隐藏系统项目（[ProjectManager.ASSISTANT_PROJECT_ID]）不进 UI 项目列表；
        // core 内部（TurnExecutor/PlanStore/沙盒等）仍按真实项目工作，助理会话经 observeAssistantConversations 暴露
        val coreProjects = mederi.projects.list()
            .filter { it.id != ProjectManager.ASSISTANT_PROJECT_ID }
        val coreSessions = mederi.sessions.list()
        val sessionMap = coreSessions.groupBy { it.projectId }

        _projects.value = coreProjects.map { coreProject ->
            val conversations = sessionMap[coreProject.id].orEmpty().map { session ->
                // 已读时间真值：core sessions.last_read_at（markSessionRead 写入），供 UI 投影 hasUnread；
                // 无 store（纯内存模式）或读失败按 0 = 未读过，不伪造已读。
                val lastReadAt = runCatching { mederi.sessionStore?.lastReadAt(session.id) ?: 0L }.getOrDefault(0L)
                MederiModelMapper.toConversation(session, modelToProvider[session.aiModel?.id], lastReadAt)
                    .withRuntimeLiveness(
                        // 整表重读会把 DB 真值带回（阶段交付后为 Idle），子代理仍在跑时必须叠加 Working，
                        // 否则 startSessionStatusSync 内存 patch 被冲掉、活跃会话误报闲置
                        isWaitingUser = isWaitingOnUser(session.id),
                        hasRunningSubagents = hasRunningSubagents(session.id),
                    )
            }
            MederiModelMapper.toProject(coreProject, conversations)
        }
    }

    private suspend fun refreshProvidersAndAgents() = stateMutex.withLock {
        refreshProvidersAndModelsLocked()
        refreshProjectsLocked()
    }

    /**
     * 重建 providers / models / agents 状态（调用方须已持有 stateMutex）。
     */
    private suspend fun refreshProvidersAndModelsLocked() {
        val coreProviders = mederi.providers.list()
        rebuildModelToProvider(coreProviders)

        _providers.value = coreProviders.map { toProviderConfig(it, mederi.chatGptAuth.isConnected(it.id)) }
        // 只暴露已配置 API Key 的供应商模型，未填 Key 的模型不出现在可选列表；
        // 用户关闭（isEnabled=false）的模型也不出现
        _availableModels.value = coreProviders
            .filter { it.defaultApiKey != null || (it.authentication == xyz.mederi.provider.domain.model.ProviderAuthentication.CHATGPT_OAUTH && mederi.chatGptAuth.isConnected(it.id)) }
            .flatMap { provider ->
                val effectiveReasoningParameter = ReasoningParameter.effective(provider.type, provider.reasoningParameter)
                provider.models
                    .filter { it.isEnabled }
                    .map { MederiModelMapper.toModelOption(it, provider.id, effectiveReasoningParameter) }
            }
        _availableAgents.value = BuiltinAgents.ALL
    }

    /** core Provider → 契约 ProviderConfig，补齐覆盖开关回显。 */
    private fun toProviderConfig(provider: Provider, oauthConnected: Boolean = false): ProviderConfig =
        MederiModelMapper.toProviderConfig(provider, oauthConnected)
            .copy(metadataOverridesManual = provider.metadataOverridesManual)

    private fun rebuildModelToProvider(providers: List<Provider>) {
        modelToProvider = providers.flatMap { provider ->
            provider.models.map { it.id to provider.id }
        }.toMap()
    }

    private suspend fun findUiProject(projectId: String): Project? {
        return _projects.value.find { it.id == projectId }
    }

    private suspend fun findCoreModel(modelId: String): xyz.mederi.domain.model.AIModel? {
        return mederi.models.get(modelId)
    }

    override suspend fun listMcpServers(projectId: String?): Result<List<McpServerItem>> = runCatching {
        if (!::mederi.isInitialized) {
            xyz.mederi.ui.DebugLog.info("MCP", "listMcpServers: mederi not initialized yet, waiting for isReady...")
            _isReady.first { it }
        }
        val rawList = mederi.mcpServers.list()
        val disabled = projectId?.let { mederi.mcpServers.listProjectDisabled(it) }.orEmpty()
        xyz.mederi.ui.DebugLog.info("MCP", "listMcpServers: fetched ${rawList.size} servers from mederi.mcpServers")
        rawList.map {
            McpServerItem(
                name = it.name,
                enabled = !it.unavailable && it.name !in disabled,
                kind = it.kind,
                summary = it.summary,
                status = when (it.status) {
                    xyz.mederi.mcp.servers.domain.McpServerStatus.OK -> McpServerStatus.OK
                    xyz.mederi.mcp.servers.domain.McpServerStatus.FAILED -> McpServerStatus.FAILED
                    else -> McpServerStatus.UNCHECKED
                },
                toolCount = it.toolCount,
                lastError = it.lastError,
                unavailable = it.unavailable
            )
        }
    }

    override suspend fun setMcpServerEnabledForProject(projectId: String, name: String, enabled: Boolean): Result<Unit> = runCatching {
        mederi.mcpServers.setProjectEnabled(projectId, name, enabled)
    }

    override suspend fun installMcpServer(json: String): Result<Unit> = runCatching {
        val res = mederi.mcpServers.install(json)
        if (!res.success) {
            error(res.errors.joinToString("; ").ifEmpty { "安装 MCP 服务失败" })
        }
    }

    override suspend fun updateMcpServer(name: String, json: String): Result<Unit> = runCatching {
        val res = mederi.mcpServers.update(name, json)
        if (!res.success) {
            error(res.errors.joinToString("; ").ifEmpty { "更新 MCP 服务失败" })
        }
    }

    override suspend fun deleteMcpServer(name: String): Result<Unit> = runCatching {
        mederi.mcpServers.delete(name)
    }

    override suspend fun verifyMcpServer(name: String): Result<Unit> = runCatching {
        mederi.mcpServers.verify(name)
    }

    override suspend fun getMcpServerJson(name: String): Result<String> = runCatching {
        mederi.mcpServers.getJson(name)
    }

    // ==========================================
    // Skill 管理（进程内直调 core）
    // ==========================================

    override suspend fun listSkills(): Result<List<SkillItem>> = runCatching {
        if (!::mederi.isInitialized) {
            _isReady.first { it }
        }
        mederi.skills.list().map {
            SkillItem(
                name = it.name,
                description = it.description,
                location = it.location,
                license = it.license,
                compatibility = it.compatibility,
                allowedTools = it.allowedTools,
                enabled = it.enabled,
                builtin = it.builtin,
            )
        }
    }

    override suspend fun installSkill(url: String): Result<SkillItem> = runCatching {
        if (!::mederi.isInitialized) {
            _isReady.first { it }
        }
        mederi.skills.install(url).let {
            SkillItem(
                name = it.name,
                description = it.description,
                location = it.location,
                license = it.license,
                compatibility = it.compatibility,
                allowedTools = it.allowedTools,
                enabled = true,
                builtin = false,
            )
        }
    }

    override suspend fun setSkillEnabled(name: String, enabled: Boolean): Result<Unit> = runCatching {
        if (!::mederi.isInitialized) {
            _isReady.first { it }
        }
        mederi.skills.setEnabled(name, enabled)
    }

    override suspend fun syncSkills(): Result<Unit> = runCatching {
        if (!::mederi.isInitialized) {
            _isReady.first { it }
        }
        // 单通道：skills.json 清单比对 + 整包替换；失败内部隔离（清单拉不到沿用本地，zip 失败保留本地）。
        mederi.syncBuiltinSkills()
    }

    override suspend fun uninstallSkill(name: String): Result<Unit> = runCatching {
        if (!::mederi.isInitialized) {
            _isReady.first { it }
        }
        mederi.skills.uninstall(name)
    }

    override suspend fun listActiveSkills(conversationId: String): Result<List<SkillItem>> = runCatching {
        if (!::mederi.isInitialized) {
            _isReady.first { it }
        }
        mederi.sessions.listActiveSkills(conversationId).map {
            SkillItem(
                name = it.name,
                description = it.description,
                location = it.location,
                license = it.license,
                compatibility = it.compatibility,
                allowedTools = it.allowedTools,
            )
        }
    }

    override suspend fun activateSkill(conversationId: String, skillName: String): Result<SkillItem> = runCatching {
        if (!::mederi.isInitialized) {
            _isReady.first { it }
        }
        mederi.sessions.activateSkill(conversationId, skillName).let {
            SkillItem(
                name = it.name,
                description = it.description,
                location = it.location,
                license = it.license,
                compatibility = it.compatibility,
                allowedTools = it.allowedTools,
            )
        }
    }

    override suspend fun deactivateSkill(conversationId: String, skillName: String): Result<Unit> = runCatching {
        if (!::mederi.isInitialized) {
            _isReady.first { it }
        }
        mederi.sessions.deactivateSkill(conversationId, skillName)
    }

    // ==========================================
    // AGENTS.md 生成（进程内直调 core；读取/注入在 TurnExecutor 代码级完成）
    // ==========================================

    /** 懒构造：依赖 mederi（lateinit），推迟到首次调用（同 autotitleService 模式） */
    private val agentsFileGenerator by lazy {
        xyz.mederi.infrastructure.koog.AgentsFileGenerator(
            projectManager = mederi.projectManager,
            sessionManager = mederi.sessionManager,
            providerManager = mederi.providerManager
        )
    }

    override suspend fun generateAgentsFile(projectId: String, modelId: String?): Result<String> = runCatching {
        if (!::mederi.isInitialized) {
            _isReady.first { it }
        }
        agentsFileGenerator.generate(projectId, modelId).getOrThrow()
    }

    // ==========================================
    // 子代理模型配置
    // ==========================================

    override suspend fun listSubagentConfigs(): Result<List<SubagentConfigItem>> = runCatching {
        if (!::mederi.isInitialized) {
            _isReady.first { it }
        }
        mederi.subagentConfigs.list().map {
            SubagentConfigItem(
                role = it.role.name,
                displayName = it.displayName,
                description = it.description,
                modelId = it.modelId,
                modelName = it.modelName,
                reasoningLevel = it.reasoningLevel?.name,
                apiKeyId = it.apiKeyId,
                isInheriting = it.isInheriting
            )
        }
    }

    override suspend fun updateSubagentConfig(role: String, input: UpdateSubagentConfigInput): Result<Unit> = runCatching {
        if (!::mederi.isInitialized) {
            _isReady.first { it }
        }
        val subagentRole = xyz.mederi.domain.model.SubagentRole.valueOf(role)
        val reasoningLevel = input.reasoningLevel?.let {
            xyz.mederi.provider.domain.model.ReasoningLevel.valueOf(it)
        }
        mederi.subagentConfigs.update(
            subagentRole,
            xyz.mederi.api.UpdateSubagentConfigRequest(
                modelId = input.modelId,
                reasoningLevel = reasoningLevel,
                apiKeyId = input.apiKeyId
            )
        )
    }

    override suspend fun getSubagentGlobalSettings(): Result<SubagentGlobalSettings> = runCatching {
        if (!::mederi.isInitialized) {
            _isReady.first { it }
        }
        val settings = mederi.subagentConfigs.getGlobalSettings()
        SubagentGlobalSettings(maxConcurrentAgents = settings.maxConcurrentAgents)
    }

    override suspend fun updateSubagentGlobalSettings(input: UpdateSubagentGlobalSettingsInput): Result<Unit> = runCatching {
        if (!::mederi.isInitialized) {
            _isReady.first { it }
        }
        mederi.subagentConfigs.updateGlobalSettings(
            xyz.mederi.api.UpdateSubagentGlobalSettingsRequest(maxConcurrentAgents = input.maxConcurrentAgents)
        )
    }

    override suspend fun listSessionSubagentConfigs(conversationId: String): Result<List<SubagentConfigItem>> = runCatching {
        if (!::mederi.isInitialized) _isReady.first { it }
        mederi.subagentConfigs.list(sessionId = conversationId).map {
            SubagentConfigItem(
                role = it.role.name, displayName = it.displayName, description = it.description,
                modelId = it.modelId, modelName = it.modelName, reasoningLevel = it.reasoningLevel?.name,
                apiKeyId = it.apiKeyId, isInheriting = it.isInheriting, usesDefault = it.usesDefault
            )
        }
    }

    override suspend fun updateSessionSubagentConfig(
        conversationId: String, role: String, input: UpdateSubagentConfigInput?
    ): Result<Unit> = runCatching {
        if (!::mederi.isInitialized) _isReady.first { it }
        val subagentRole = xyz.mederi.domain.model.SubagentRole.valueOf(role)
        if (input == null) {
            mederi.subagentConfigs.clear(subagentRole, conversationId)
        } else {
            mederi.subagentConfigs.update(subagentRole, xyz.mederi.api.UpdateSubagentConfigRequest(
                modelId = input.modelId,
                reasoningLevel = input.reasoningLevel?.let { xyz.mederi.provider.domain.model.ReasoningLevel.valueOf(it) },
                apiKeyId = input.apiKeyId
            ), sessionId = conversationId)
        }
    }

    override suspend fun getSessionSubagentGlobalSettings(conversationId: String): Result<SubagentGlobalSettings> = runCatching {
        if (!::mederi.isInitialized) _isReady.first { it }
        val settings = mederi.subagentConfigs.getGlobalSettings(sessionId = conversationId)
        SubagentGlobalSettings(settings.maxConcurrentAgents, usesDefault = settings.usesDefault)
    }

    override suspend fun updateSessionSubagentGlobalSettings(
        conversationId: String, input: UpdateSubagentGlobalSettingsInput?
    ): Result<Unit> = runCatching {
        if (!::mederi.isInitialized) _isReady.first { it }
        if (input == null) mederi.subagentConfigs.clearGlobalSettings(conversationId)
        else mederi.subagentConfigs.updateGlobalSettings(
            xyz.mederi.api.UpdateSubagentGlobalSettingsRequest(input.maxConcurrentAgents), sessionId = conversationId)
    }

    override suspend fun getSubagentReport(agentId: String): Result<SubagentReportDto> = runCatching {
        if (!::mederi.isInitialized) {
            _isReady.first { it }
        }
        val report = mederi.sessions.getSubagentReport(agentId)
            ?: throw xyz.mederi.api.exception.MederiNotFoundException("Subagent report not found for agent: $agentId")
        SubagentReportDto(
            agentId = report.agentId,
            role = report.role.name,
            status = report.status.name,
            reportPath = report.reportPath,
            content = report.content
        )
    }

    override suspend fun stopSubagent(agentId: String): Result<Unit> = runCatching {
        if (!::mederi.isInitialized) {
            _isReady.first { it }
        }
        mederi.sessions.stopSubagent(agentId)
    }

    override suspend fun listBackgroundTasks(sessionId: String): Result<List<BackgroundTaskInfo>> = runCatching {
        if (!::mederi.isInitialized) {
            _isReady.first { it }
        }
        mederi.sessions.listBackgroundTasksForSession(sessionId).map { entry ->
            BackgroundTaskInfo(
                taskId = entry.taskId,
                taskType = entry.type.name.lowercase(),
                status = entry.status.name.lowercase(),
                command = entry.command,
                description = entry.description,
                pid = entry.pid,
                exitCode = entry.exitCode,
                startedAt = entry.startedAt,
                completedAt = entry.completedAt,
                durationSeconds = entry.durationSeconds
            )
        }
    }

    override suspend fun stopBackgroundTask(taskId: String): Result<Unit> = runCatching {
        if (!::mederi.isInitialized) {
            _isReady.first { it }
        }
        mederi.sessions.stopBackgroundTask(taskId) ?: Unit
    }

    override suspend fun stopBrowserTask(taskId: String): Result<Unit> = runCatching {
        if (!::mederi.isInitialized) {
            _isReady.first { it }
        }
        // null = 任务不存在，如实抛错而非伪装成功（调用方/UI 会看到真实失败）
        mederi.sessions.stopBrowserTask(taskId)
            ?: throw NoSuchElementException("Browser task not found: $taskId")
    }

    // ------------------------------------------------------------------
    // Workspace Management
    // ------------------------------------------------------------------

    override suspend fun getRepositoryInfo(projectId: String): Result<xyz.mederi.core.contract.models.RepositoryInfo> = runCatching {
        if (!::mederi.isInitialized) _isReady.first { it }
        val project = mederi.projects.get(projectId)
        mederi.workspaceManager.getRepositoryInfo(project.directory).toContract()
    }

    override suspend fun listWorkspaces(projectId: String): Result<List<xyz.mederi.core.contract.models.WorkspaceInfo>> = runCatching {
        if (!::mederi.isInitialized) _isReady.first { it }
        mederi.workspaceManager.listWorkspaces(projectId).map { it.toContract() }
    }

    override suspend fun getConversationWorkspace(sessionId: String): Result<xyz.mederi.core.contract.models.ConversationWorkspaceInfo> = runCatching {
        if (!::mederi.isInitialized) _isReady.first { it }
        mederi.workspaceManager.getConversationWorkspace(sessionId).toContract()
    }

    override suspend fun previewWorkspaceHandoff(sessionId: String, input: xyz.mederi.core.contract.models.HandoffPreviewInput): Result<xyz.mederi.core.contract.models.HandoffPreview> = runCatching {
        if (!::mederi.isInitialized) _isReady.first { it }
        mederi.workspaceManager.previewHandoff(sessionId, input.toCore()).toContract()
    }

    override suspend fun handoffWorkspace(sessionId: String, input: xyz.mederi.core.contract.models.HandoffInput): Result<xyz.mederi.core.contract.models.WorkspaceOperation> = runCatching {
        if (!::mederi.isInitialized) _isReady.first { it }
        val op = mederi.workspaceManager.executeHandoff(sessionId, input.toCore()).toContract()
        refreshProjects()
        op
    }

    override suspend fun restoreWorkspace(workspaceId: String, input: xyz.mederi.core.contract.models.RestoreWorkspaceInput): Result<xyz.mederi.core.contract.models.WorkspaceOperation> = runCatching {
        if (!::mederi.isInitialized) _isReady.first { it }
        val op = mederi.workspaceManager.restoreWorkspace(workspaceId, input.toCore()).toContract()
        refreshProjects()
        op
    }

    override suspend fun archiveWorkspace(workspaceId: String, input: xyz.mederi.core.contract.models.ArchiveWorkspaceInput): Result<xyz.mederi.core.contract.models.WorkspaceOperation> = runCatching {
        if (!::mederi.isInitialized) _isReady.first { it }
        val op = mederi.workspaceManager.archiveWorkspace(workspaceId, input.toCore()).toContract()
        refreshProjects()
        op
    }

    override suspend fun createWorkspaceBranch(workspaceId: String, input: xyz.mederi.core.contract.models.CreateWorkspaceBranchInput): Result<xyz.mederi.core.contract.models.WorkspaceInfo> = runCatching {
        if (!::mederi.isInitialized) _isReady.first { it }
        mederi.workspaceManager.createWorkspaceBranch(workspaceId, input.toCore()).toContract()
    }

    override suspend fun getWorkspaceOperation(id: String): Result<xyz.mederi.core.contract.models.WorkspaceOperation> = runCatching {
        if (!::mederi.isInitialized) _isReady.first { it }
        mederi.workspaceManager.getOperation(id).toContract()
    }

    override suspend fun cancelWorkspaceOperation(id: String): Result<xyz.mederi.core.contract.models.WorkspaceOperation> = runCatching {
        if (!::mederi.isInitialized) _isReady.first { it }
        mederi.workspaceManager.cancelOperation(id).toContract()
    }

    override suspend fun listWorkspaceOperations(projectId: String): Result<List<xyz.mederi.core.contract.models.WorkspaceOperation>> = runCatching {
        if (!::mederi.isInitialized) _isReady.first { it }
        mederi.workspaceManager.listWorkspaceOperations(projectId).map { it.toContract() }
    }

    override suspend fun setConversationArchived(sessionId: String, archived: Boolean, requestId: String): Result<Unit> = runCatching {
        if (!::mederi.isInitialized) _isReady.first { it }
        mederi.workspaceManager.setConversationArchived(sessionId, archived, requestId)
        refreshProjects()
    }

    override suspend fun setConversationPinned(sessionId: String, pinned: Boolean): Result<Conversation> = runCatching {
        if (!::mederi.isInitialized) _isReady.first { it }
        val session = mederi.workspaceManager.setConversationPinned(sessionId, pinned)
        refreshProjects()
        MederiModelMapper.toConversation(session, providerId = modelToProvider[session.aiModel?.id])
    }

    override suspend fun getWorktreeSettings(): Result<xyz.mederi.core.contract.models.WorktreeSettings> = runCatching {
        if (!::mederi.isInitialized) _isReady.first { it }
        mederi.workspaceManager.getWorktreeSettings().toContract()
    }

    override suspend fun updateWorktreeSettings(settings: xyz.mederi.core.contract.models.WorktreeSettings): Result<xyz.mederi.core.contract.models.WorktreeSettings> = runCatching {
        if (!::mederi.isInitialized) _isReady.first { it }
        mederi.workspaceManager.updateWorktreeSettings(settings.toCore()).toContract()
    }

    override suspend fun listProjectEnvironments(projectId: String, workspaceId: String?): Result<List<xyz.mederi.core.contract.models.ProjectEnvironment>> = runCatching {
        if (!::mederi.isInitialized) _isReady.first { it }
        mederi.workspaceManager.listProjectEnvironments(projectId, workspaceId).map { it.toContract() }
    }

    override suspend fun saveProjectEnvironment(projectId: String, environment: xyz.mederi.core.contract.models.ProjectEnvironment, expectedVersion: Long, workspaceId: String?): Result<xyz.mederi.core.contract.models.ProjectEnvironment> = runCatching {
        if (!::mederi.isInitialized) _isReady.first { it }
        mederi.workspaceManager.saveProjectEnvironment(projectId, environment.toCore(), expectedVersion, workspaceId).toContract()
    }

    override suspend fun runWorkspaceAction(workspaceId: String, input: xyz.mederi.core.contract.models.WorkspaceActionInput): Result<xyz.mederi.core.contract.models.WorkspaceOperation> = runCatching {
        if (!::mederi.isInitialized) _isReady.first { it }
        mederi.workspaceManager.runWorkspaceAction(workspaceId, input.toCore()).toContract()
    }

    override suspend fun getWorkspaceOperationLog(id: String, afterOffset: Long, maxBytes: Int): Result<xyz.mederi.core.contract.models.LogChunk> = runCatching {
        if (!::mederi.isInitialized) _isReady.first { it }
        mederi.workspaceManager.getWorkspaceOperationLog(id, afterOffset, maxBytes).toContract()
    }

    override suspend fun listWorkspaceFiles(workspaceId: String, path: String, area: xyz.mederi.core.contract.models.WorkspaceFileArea): Result<List<xyz.mederi.core.contract.models.WorkspaceFileEntry>> = runCatching {
        if (!::mederi.isInitialized) _isReady.first { it }
        mederi.workspaceManager.listWorkspaceFiles(workspaceId, path, area.toCore()).map { it.toContract() }
    }

    override suspend fun readWorkspaceFile(workspaceId: String, path: String, offset: Long, maxBytes: Int, area: xyz.mederi.core.contract.models.WorkspaceFileArea): Result<xyz.mederi.core.contract.models.WorkspaceFileContent> = runCatching {
        if (!::mederi.isInitialized) _isReady.first { it }
        mederi.workspaceManager.readWorkspaceFile(workspaceId, path, offset, maxBytes, area.toCore()).toContract()
    }

    override suspend fun retryWorkspacePreparation(sessionId: String, failedOperationId: String, requestId: String): Result<xyz.mederi.core.contract.models.WorkspaceOperation> = runCatching {
        if (!::mederi.isInitialized) _isReady.first { it }
        mederi.workspaces.retryWorkspacePreparation(sessionId, failedOperationId, requestId).toContract()
    }

    override suspend fun retryWorkspaceSetup(workspaceId: String, failedOperationId: String, expectedEnvironmentHash: String, requestId: String): Result<xyz.mederi.core.contract.models.WorkspaceOperation> = runCatching {
        if (!::mederi.isInitialized) _isReady.first { it }
        mederi.workspaceManager.retrySetup(workspaceId, failedOperationId, expectedEnvironmentHash, requestId).toContract()
    }

    override suspend fun previewWorkspaceRecovery(operationId: String, strategy: xyz.mederi.core.contract.models.RecoveryStrategy, snapshotId: String?, keepWorkspaceId: String?): Result<xyz.mederi.core.contract.models.RecoveryPreview> = runCatching {
        if (!::mederi.isInitialized) _isReady.first { it }
        mederi.workspaceManager.previewRecovery(operationId, strategy.toCore(), snapshotId, keepWorkspaceId).toContract()
    }

    override suspend fun recoverWorkspaceOperation(operationId: String, input: xyz.mederi.core.contract.models.WorkspaceRecoveryInput): Result<xyz.mederi.core.contract.models.WorkspaceOperation> = runCatching {
        if (!::mederi.isInitialized) _isReady.first { it }
        val op = mederi.workspaceManager.executeRecovery(input.toCore()).toContract()
        refreshProjects()
        op
    }
}

/** 与 core `Expected.asText()` 等价的展示文本（core 内部函数不可跨模块调用）。 */
private fun planDetailExpectedText(expected: xyz.mederi.plan.Expected): String = when (expected) {
    is xyz.mederi.plan.Expected.Criteria -> expected.description
    is xyz.mederi.plan.Expected.Exact -> expected.value
    is xyz.mederi.plan.Expected.Range -> when {
        expected.min != null && expected.max != null -> "${expected.min}..${expected.max}"
        expected.min != null -> ">=${expected.min}"
        expected.max != null -> "<=${expected.max}"
        else -> "(empty range)"
    }
}
