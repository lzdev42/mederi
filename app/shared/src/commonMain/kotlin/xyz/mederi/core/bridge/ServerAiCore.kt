package xyz.mederi.core.bridge

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.plugins.sse.SSE
import io.ktor.client.plugins.sse.sse
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpMethod
import io.ktor.http.encodeURLParameter
import io.ktor.http.isSuccess
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlin.time.Duration.Companion.seconds
import xyz.mederi.AppInfo
import xyz.mederi.currentTimeMillis
import xyz.mederi.core.contract.AiCore
import xyz.mederi.core.contract.PendingInteractionTracker
import xyz.mederi.core.contract.SandboxStatusInfo
import xyz.mederi.core.contract.models.SandboxSettings
import xyz.mederi.core.contract.models.ResolveExecutionApprovalInput
import xyz.mederi.core.contract.models.*
import xyz.mederi.core.contract.ConversationStateReducer
import xyz.mederi.core.contract.SnapshotReducer
import xyz.mederi.core.contract.dto.ApiError
import xyz.mederi.core.contract.dto.ChatPromptInput
import xyz.mederi.core.contract.dto.CompactionThresholdDto
import xyz.mederi.core.contract.dto.ConversationSnapshot
import xyz.mederi.core.contract.dto.CreateAssistantConversationInput
import xyz.mederi.core.contract.dto.CreateConversationInput
import xyz.mederi.core.contract.dto.CreateCustomProviderInput
import xyz.mederi.core.contract.dto.CreateProjectInput
import xyz.mederi.core.contract.dto.McpServerJsonResponse
import xyz.mederi.core.contract.dto.InstallMcpServerInput
import xyz.mederi.core.contract.dto.UpdateMcpServerInput
import xyz.mederi.core.contract.dto.SetMcpServerEnabledInput
import xyz.mederi.core.contract.dto.SetWorkingDirectoryInput
import xyz.mederi.core.contract.dto.InstallSkillInput
import xyz.mederi.core.contract.dto.SetSkillEnabledInput
import xyz.mederi.core.contract.dto.WorkingDirectoryResponse
import xyz.mederi.core.contract.dto.UpdateConversationSettingsInput
import xyz.mederi.core.contract.dto.MessagesPage
import xyz.mederi.core.contract.dto.ProviderUpdateInput
import xyz.mederi.core.contract.dto.RawMessageDto
import xyz.mederi.core.contract.dto.ReadyInfo
import xyz.mederi.core.contract.models.AgentOption
import xyz.mederi.core.contract.models.ApiKeyOption
import xyz.mederi.core.contract.models.BackgroundTaskInfo
import xyz.mederi.core.contract.models.ChatMessage
import xyz.mederi.core.contract.models.Conversation
import xyz.mederi.core.contract.models.SubagentConfigItem
import xyz.mederi.core.contract.models.SubagentGlobalSettings
import xyz.mederi.core.contract.models.SubagentReportDto
import xyz.mederi.core.contract.models.UpdateSubagentConfigInput
import xyz.mederi.core.contract.models.UpdateSubagentGlobalSettingsInput
import xyz.mederi.core.contract.models.ConversationStatus
import xyz.mederi.core.contract.models.CoreEvent
import xyz.mederi.core.contract.models.CoreEventType
import xyz.mederi.core.contract.models.FileDiff
import xyz.mederi.core.contract.models.McpServerItem
import xyz.mederi.core.contract.models.SkillItem
import xyz.mederi.core.contract.models.ModelOption
import xyz.mederi.core.contract.models.ProcessStats
import xyz.mederi.core.contract.models.Project
import xyz.mederi.core.contract.models.ProviderConfig
import kotlin.time.Duration.Companion.milliseconds

/**
 * 基于 HTTP + SSE 的 [AiCore] 实现（遥控端：wasmJs 浏览器 / android / ios）。
 *
 * 与 JVM 端 [MederiAiCore] 共享同一契约语义：
 * - 所有状态变更走 REST（server 端由同一个 MederiAiCore 执行）
 * - 会话快照 = GET snapshot 初始状态 + 会话 SSE 事件经 commonMain [SnapshotReducer] 本地聚合
 * - token 统计由 server 计算（契约层 ChatMessage 不含 inputTokens，客户端无法重算）
 *
 * 鉴权：[passwordProvider] 非空时所有请求（REST + SSE）带 `Authorization: Bearer <password>`。
 *
 * @param baseUrl server 根地址（如 "http://127.0.0.1:8081"）；空串表示未配置，initialize 报错
 */
class ServerAiCore(
    private val baseUrl: String,
    private val passwordProvider: suspend () -> String? = { null },
) : AiCore {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }
    private val client = HttpClient {
        // 身份头：所有遥控 REST/SSE 请求统一携带 Mederi User-Agent（唯一真理源 = AppInfo.userAgent）
        defaultRequest {
            header(HttpHeaders.UserAgent, AppInfo.userAgent)
        }
        install(ContentNegotiation) { json(json) }
        install(SSE) {
            // 断线自动重连（最多 4 次，间隔 2s），重连期内快照由回查兜底
            maxReconnectionAttempts = 4
            reconnectionTime = 2.seconds
        }
    }

    private val _isReady = MutableStateFlow(false)
    override val isReady: StateFlow<Boolean> = _isReady.asStateFlow()

    // 全局 SSE 事件热流：所有 events() 订阅者共享 1 条 SSE 连接（替代每订阅者一条冷流连接）
    // WhileSubscribed：最后一个订阅者断开后 5 秒（默认 stopTimeout）再关闭 SSE 连接
    // replay = 0：全局事件总线不缓存历史事件，避免新订阅者收到无关残留事件
    private val sharedEvents: Flow<CoreEvent> = sseEvents("/v1/events")
        .shareIn(scope, SharingStarted.WhileSubscribed(), replay = 0)

    private val _projects = MutableStateFlow<List<Project>>(emptyList())
    override val projects: StateFlow<List<Project>> = _projects.asStateFlow()

    // 子代理运行中跟踪（与 MederiAiCore 镜像）：sessionId → 运行中子代理 agentId 集合；
    // copy-on-write 不可变快照（collect 协程内写、refreshProjects 跨协程读，见 withRuntimeLiveness）；
    // mainTurnActive = 主 turn 是否在跑（SESSION_UPDATED 置 true，MESSAGE_COMPLETED/ERROR 置 false）
    private var runningSubagentsBySession: Map<String, Set<String>> = emptyMap()
    private val mainTurnActive = mutableMapOf<String, Boolean>()

    /** 记入运行中子代理（仅 startSessionStatusSync 的 collect 协程内调用）。 */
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

    private val _providers = MutableStateFlow<List<ProviderConfig>>(emptyList())
    override val providers: StateFlow<List<ProviderConfig>> = _providers.asStateFlow()

    private val _availableModels = MutableStateFlow<List<ModelOption>>(emptyList())
    override val availableModels: StateFlow<List<ModelOption>> = _availableModels.asStateFlow()

    private val _availableAgents = MutableStateFlow<List<AgentOption>>(emptyList())
    override val availableAgents: StateFlow<List<AgentOption>> = _availableAgents.asStateFlow()

    override var builtinPresets: List<String> = emptyList()
        private set

    private val _compactionThresholdPercent = MutableStateFlow(70)
    override val compactionThresholdPercent: StateFlow<Int> = _compactionThresholdPercent.asStateFlow()

    override suspend fun setCompactionThresholdPercent(percent: Int) {
        httpCall("/v1/config/compaction-threshold",HttpMethod.Put, CompactionThresholdDto(percent))
        _compactionThresholdPercent.value = percent.coerceIn(1, 100)
    }

    // ------------------------------------------------------------------
    // 软件工作目录（遥控端只经 REST 拿到宿主当前值，宿主侧路径不进 UI）
    // ------------------------------------------------------------------

    /** 本端设置成功后触发重拉 GET；只当通知，当前值仍以宿主 settings 键为准。 */
    private val workingDirectoryChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    override fun observeWorkingDirectory(): Flow<String?> = flow {
        emit(httpGet<WorkingDirectoryResponse>("/v1/working-directory").path)
        workingDirectoryChanges.collect {
            emit(httpGet<WorkingDirectoryResponse>("/v1/working-directory").path)
        }
    }.flowOn(Dispatchers.Default)

    override suspend fun setWorkingDirectory(path: String): Result<Unit> = runCatching {
        httpCall("/v1/working-directory", requestBody = SetWorkingDirectoryInput(path))
        workingDirectoryChanges.tryEmit(Unit)
        Unit
    }

    // ------------------------------------------------------------------
    // HTTP 基础设施
    // ------------------------------------------------------------------

    /** 鉴权 header：request builder 非挂起，密码必须先在挂起上下文取好传入 */
    private fun HttpRequestBuilder.withAuth(password: String?) {
        password?.let { header("Authorization", "Bearer $it") }
    }

    /** 非 2xx → 抛异常（body 是 ApiError 时取 error 文本），由 AiCore 方法边界包装为 Result 失败 */
    private suspend fun check(response: HttpResponse) {
        if (!response.status.isSuccess()) {
            val msg = runCatching { response.body<ApiError>().error }.getOrNull()
                ?: response.status.description
            throw RuntimeException("[${response.status.value}] $msg")
        }
    }

    private suspend inline fun <reified T> httpGet(path: String): T {
        val auth = passwordProvider()
        val response = client.get("$baseUrl$path") { withAuth(auth) }
        check(response)
        return response.body<T>()
    }

    private suspend inline fun <reified T> httpSend(
        path: String,
        method: HttpMethod = HttpMethod.Post,
        requestBody: Any? = null
    ): T {
        val auth = passwordProvider()
        val response = client.request("$baseUrl$path") {
            withAuth(auth)
            this.method = method
            // 通用 request builder 不带 Content-Type，ContentNegotiation 无法推断序列化格式（报
            // "Content-Type: null"），必须显式声明 JSON
            if (requestBody != null) {
                contentType(ContentType.Application.Json)
                setBody(requestBody)
            }
        }
        check(response)
        return response.body<T>()
    }

    /** Unit 返回值的方法调用：丢弃响应体 */
    private suspend inline fun httpCall(
        path: String,
        method: HttpMethod = HttpMethod.Post,
        requestBody: Any? = null
    ) {
        val auth = passwordProvider()
        val response = client.request("$baseUrl$path") {
            withAuth(auth)
            this.method = method
            if (requestBody != null) {
                contentType(ContentType.Application.Json)
                setBody(requestBody)
            }
        }
        check(response)
        response.bodyAsText()
    }

    /** SSE 事件流：官方 SSE 客户端插件，`incoming` 帧的 data 段 → [CoreEvent]；心跳注释帧默认不投递 */
    private fun sseEvents(path: String): Flow<CoreEvent> = flow {
        val auth = passwordProvider()
        while (currentCoroutineContext().isActive) {
            try {
                client.sse(
                    urlString = "$baseUrl$path",
                    request = { withAuth(auth) }
                ) {
                    incoming.collect { event ->
                        event.data?.let { data ->
                            runCatching { json.decodeFromString<CoreEvent>(data) }
                                .getOrNull()
                                ?.let { emit(it) }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is CancellationException) {
                    currentCoroutineContext().ensureActive()
                }
                // SSE 连接断开（Ktor 客户端 4 次重连耗尽后抛出）
                // 等待后重试整个 sse 调用，防止事件流永久死亡
            }
            // 正常结束或异常后都等待 5 秒再重连
            delay(5.seconds)
        }
    }

    /** 项目计划 SSE：每帧是整表快照（ProjectPlanItem 列表），与桥内列表投影同构。 */
    private fun sseProjectPlans(path: String): Flow<List<ProjectPlanItem>> = flow {
        val auth = passwordProvider()
        while (currentCoroutineContext().isActive) {
            try {
                client.sse(
                    urlString = "$baseUrl$path",
                    request = { withAuth(auth) }
                ) {
                    incoming.collect { event ->
                        event.data?.let { data ->
                            runCatching { json.decodeFromString<List<ProjectPlanItem>>(data) }
                                .getOrNull()
                                ?.let { emit(it) }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 与 sseEvents 同策略：连接断开等待后重连，不让观察流永久死亡
            }
            delay(5.seconds)
        }
    }

    // ------------------------------------------------------------------
    // 状态刷新
    // ------------------------------------------------------------------

    private suspend fun refreshProjects() {
        _projects.value = httpGet<List<Project>>("/v1/projects").map { project ->
            project.copy(conversations = project.conversations.map { conversation ->
                conversation.withRuntimeLiveness(
                    // 远端整表重读带回 server DB 真值（阶段交付后为 Idle），子代理仍在跑时必须叠加
                    // Working，否则 startSessionStatusSync 内存 patch 被冲掉、活跃会话误报闲置
                    isWaitingUser = pendingInteractions.isWaiting(conversation.id),
                    hasRunningSubagents = hasRunningSubagents(conversation.id),
                )
            })
        }
    }

    private val pendingInteractions = PendingInteractionTracker()

    override suspend fun getSandboxSettings(projectId: String): Result<SandboxSettings> = runCatching { httpGet("/v1/projects/${projectId.encodeURLParameter()}/sandbox/settings") }

    override suspend fun updateSandboxSettings(projectId: String, settings: SandboxSettings): Result<SandboxSettings> = runCatching {
        httpSend("/v1/projects/${projectId.encodeURLParameter()}/sandbox/settings", requestBody = settings)
    }

    override suspend fun getSandboxStatus(projectId: String): Result<SandboxStatusInfo> = runCatching { httpGet("/v1/projects/${projectId.encodeURLParameter()}/sandbox/status") }

    override suspend fun resolveExecutionApproval(conversationId: String, requestId: String, approved: Boolean): Result<Unit> = runCatching {
        httpCall("/v1/sessions/${conversationId.encodeURLParameter()}/execution-approvals/${requestId.encodeURLParameter()}",
            HttpMethod.Post, ResolveExecutionApprovalInput(approved))
    }

    /** 镜像 MederiAiCore.refreshProvidersAndAgents 语义：provider 变更影响 models + projects 两处派生状态 */
    private suspend fun refreshProvidersAndModels() {
        _providers.value = httpGet("/v1/providers")
        _availableModels.value = httpGet("/v1/models")
        refreshProjects()
    }

    // ------------------------------------------------------------------
    // 生命周期
    // ------------------------------------------------------------------

    override suspend fun initialize(): Result<Unit> = runCatching {
        check(baseUrl.isNotBlank()) { "未配置 Mederi Server 地址，请先在设置中填写遥控服务器" }
        // 轮询 server 就绪（server 启动时同步初始化 core；这里防御冷启动/重启窗口）
        val deadline = currentTimeMillis() + 20_000
        var ready: ReadyInfo? = null
        while (currentTimeMillis() < deadline) {
            ready = runCatching { httpGet<ReadyInfo>("/v1/ready") }.onFailure {
                if (it is CancellationException) {
                    currentCoroutineContext().ensureActive()
                }
            }.getOrNull()
            if (ready?.ready == true) break
            delay(250.milliseconds)
        }
        check(ready?.ready == true) { "Mederi server not ready at $baseUrl" }

        builtinPresets = httpGet("/v1/presets")
        _availableAgents.value = httpGet("/v1/agents")
        _availableModels.value = httpGet("/v1/models")
        _providers.value = httpGet("/v1/providers")
        _projects.value = httpGet("/v1/projects")
        runCatching { httpGet<CompactionThresholdDto>("/v1/config/compaction-threshold") }.onFailure {
            if (it is CancellationException) {
                currentCoroutineContext().ensureActive()
            }
        }
            .getOrNull()?.let { _compactionThresholdPercent.value = it.percent.coerceIn(1, 100) }
        _isReady.value = true
        startSessionStatusSync()
    }

    /**
     * 监听远端 SSE 事件流，实时更新 _projects StateFlow 中对应会话的状态。
     */
    private fun startSessionStatusSync() {
        scope.launch {
            events().collect { event ->
                pendingInteractions.accept(event)
                // 子代理运行中跟踪：STARTED 记入集合并置 Working；终态移出集合，
                // 集合清空且主 turn 不活跃时才回 Idle（主 turn 运行中由 SESSION_UPDATED/MESSAGE_COMPLETED 驱动状态）。
                when (event.type) {
                    CoreEventType.SUBAGENT_STARTED -> {
                        val agentId = event.payload["agentId"]
                        if (agentId != null) {
                            markSubagentRunning(event.sessionId, agentId)
                            updateConversationStatus(event.sessionId, ConversationStatus.Working)
                        }
                    }
                    CoreEventType.SUBAGENT_COMPLETED,
                    CoreEventType.SUBAGENT_ERROR,
                    CoreEventType.SUBAGENT_STOPPED,
                    CoreEventType.SUBAGENT_DISCARDED -> {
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
                    CoreEventType.SESSION_UPDATED -> {
                        // 接收插话不是新 turn，不能把 WaitingUser 或子代理生命周期误翻为 Working。
                        if (event.payload["inputAccepted"] == "true") null else {
                            mainTurnActive[event.sessionId] = true
                            ConversationStatus.Working
                        }
                    }
                    CoreEventType.MESSAGE_COMPLETED -> {
                        // 主 turn 结束：子代理集合非空时保持 Working（子代理仍在跑），否则回 Idle
                        mainTurnActive[event.sessionId] = false
                        if (hasRunningSubagents(event.sessionId)) null else ConversationStatus.Idle
                    }
                    CoreEventType.MESSAGE_ERROR -> {
                        mainTurnActive[event.sessionId] = false
                        // 读 payload["finalStatus"]（TurnExecutor.emit() 注入的权威会话终态），
                        // ERROR→红点，IDLE（transient 可恢复）→蓝点；payload 缺失时保守回退 Error。
                        val fs = event.payload["finalStatus"]
                        when (fs) {
                            "ERROR" -> ConversationStatus.Error
                            "IDLE" -> ConversationStatus.Idle
                            else -> ConversationStatus.Error
                        }
                    }
                    CoreEventType.QUESTION_REQUESTED -> ConversationStatus.WaitingUser
                    CoreEventType.QUESTION_RESOLVED -> ConversationStatus.Working
                    CoreEventType.PLAN_APPROVAL_REQUESTED -> ConversationStatus.WaitingUser
                    CoreEventType.PLAN_APPROVAL_RESOLVED -> ConversationStatus.Working
                    CoreEventType.EXECUTION_APPROVAL_REQUESTED -> ConversationStatus.WaitingUser
                    CoreEventType.EXECUTION_APPROVAL_RESOLVED ->
                        if (mainTurnActive[event.sessionId] == true || hasRunningSubagents(event.sessionId))
                            ConversationStatus.Working else ConversationStatus.Idle
                    else -> null
                }
                if (pendingInteractions.isWaiting(event.sessionId)) {
                    updateConversationStatus(event.sessionId, ConversationStatus.WaitingUser)
                } else if (newStatus != null) {
                    updateConversationStatus(event.sessionId, newStatus)
                }
                // 终端事件：从远端重读全量会话数据（updatedAt/status/title 均为 server DB 真理源），
                // 驱动侧边栏列表重排与相对时间刷新。比内存 patch 更简单可靠。
                when (event.type) {
                    CoreEventType.SESSION_UPDATED,
                    CoreEventType.MESSAGE_COMPLETED,
                    CoreEventType.MESSAGE_ERROR -> refreshProjects()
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

    // ------------------------------------------------------------------
    // Project
    // ------------------------------------------------------------------

    override suspend fun createProject(input: CreateProjectInput): Result<Project> = runCatching {
        val project = httpSend<Project>("/v1/projects", requestBody = input)
        refreshProjects()
        project
    }

    override suspend fun renameProject(projectId: String, name: String): Result<Unit> = runCatching {
        httpCall("/v1/projects/$projectId", HttpMethod.Patch, xyz.mederi.core.contract.dto.RenameProjectInput(name))
        refreshProjects()
    }

    override suspend fun deleteProject(projectId: String): Result<Unit> = runCatching {
        // 与 MederiAiCore 对齐：遍历会话统一走 [deleteConversation]（删除会话的唯一封装入口，
        // 清遥控端本地 Mermaid 缓存 + 经 REST 删服务端会话），最后删项目记录
        projects.value.find { it.id == projectId }?.conversations?.forEach { conv ->
            deleteConversation(conv.id).getOrThrow()
        }
        httpCall("/v1/projects/$projectId", HttpMethod.Delete)
        refreshProjects()
    }

    // ------------------------------------------------------------------
    // Conversation / Session
    // ------------------------------------------------------------------

    override suspend fun createConversation(input: CreateConversationInput): Result<Conversation> = runCatching {
        val conversation = httpSend<Conversation>(
            "/v1/sessions",
            requestBody = input
        )
        refreshProjects()
        conversation
    }

    override suspend fun createConversation(projectId: String, agent: AgentOption?): Result<Conversation> =
        createConversation(CreateConversationInput(projectId, agent))

    override suspend fun deleteConversation(conversationId: String): Result<Unit> = runCatching {
        xyz.emuci.inkcompose.MermaidCacheConfig.clearSessionCache(conversationId)
        httpCall("/v1/sessions/$conversationId", HttpMethod.Delete)
        refreshProjects()
    }

    override suspend fun renameConversation(conversationId: String, title: String): Result<Unit> = runCatching {
        httpCall("/v1/sessions/$conversationId", HttpMethod.Patch, xyz.mederi.core.contract.dto.RenameConversationInput(title))
        refreshProjects()
    }

    override suspend fun updateConversationSettings(
        conversationId: String,
        input: UpdateConversationSettingsInput
    ): Result<Unit> = runCatching {
        httpCall("/v1/sessions/$conversationId/settings", HttpMethod.Patch, input)
    }

    // 线程边界：wasmJs/ios/android 收集者在 UI 主线程，flow body（HTTP 拉取 + reducer 映射）
    // 由 flowOn 移到 Dispatchers.Default（commonMain 无 Dispatchers.IO）。
    override fun observeConversation(conversationId: String): Flow<ConversationSnapshot> = flow {
        var snapshot = httpGet<ConversationSnapshot>("/v1/sessions/$conversationId/snapshot")
        emit(snapshot)
        events().filter { it.sessionId == conversationId }.collect { event ->
            val emissions = ConversationStateReducer.applyWithRefresh(snapshot, event) {
                runCatching { httpGet<MessagesPage>("/v1/sessions/$conversationId/messages") }.onFailure {
                    if (it is CancellationException) {
                        currentCoroutineContext().ensureActive()
                    }
                }.getOrNull()
            }
            emissions.forEach { emit(it) }
            snapshot = emissions.last()
        }
    }.flowOn(Dispatchers.Default)

    override suspend fun getSnapshot(conversationId: String): Result<ConversationSnapshot> = runCatching {
        httpGet("/v1/sessions/$conversationId/snapshot")
    }

    // ------------------------------------------------------------------
    // 助理会话（隐藏项目 assistant；过滤在 server 端 MederiAiCore，本侧只透传 wire）
    // ------------------------------------------------------------------

    /** 首帧拉取一次；此后任一全局事件到达都整表重拉（首版事件驱动重拉，无 server 推送）。 */
    override fun observeAssistantConversations(): Flow<List<Conversation>> = flow {
        suspend fun load(): List<Conversation> = httpGet<List<Conversation>>("/v1/assistant/sessions").map { conversation ->
            // 与工作会话列表同口径：子代理存续期间叠加 Working（远端真值在阶段交付后为 Idle）
            conversation.withRuntimeLiveness(
                isWaitingUser = false, // 助理列表既有语义不改（等待用户态不在本列表表达）
                hasRunningSubagents = hasRunningSubagents(conversation.id),
            )
        }
        emit(load())
        events().collect {
            emit(load())
        }
    }.flowOn(Dispatchers.Default)

    override suspend fun ensureMainAssistantConversation(): Result<Conversation> = runCatching {
        httpSend<Conversation>("/v1/assistant/sessions/main", method = HttpMethod.Post)
    }

    override suspend fun createAssistantConversation(title: String): Result<Conversation> = runCatching {
        httpSend<Conversation>("/v1/assistant/sessions", requestBody = CreateAssistantConversationInput(title))
    }

    // ------------------------------------------------------------------
    // 需求看板（D06 看板域）
    // ------------------------------------------------------------------

    /** 首帧拉一次概要列表；此后任一 REQUIREMENTS_CHANGED（本 projectId）到达整表重拉（照助理会话）。 */
    override fun observeProjectRequirements(projectId: String): Flow<List<RequirementSummaryDto>> = flow {
        emit(httpGet<List<RequirementSummaryDto>>("/v1/projects/$projectId/requirements"))
        events()
            .filter { it.type == CoreEventType.REQUIREMENTS_CHANGED && it.payload["projectId"] == projectId }
            .collect {
                emit(httpGet<List<RequirementSummaryDto>>("/v1/projects/$projectId/requirements"))
            }
    }.flowOn(Dispatchers.Default)

    override suspend fun listRequirementSummaries(
        projectId: String,
        onlyDone: Boolean,
        page: Int,
        pageSize: Int,
    ): Result<List<RequirementSummaryDto>> = runCatching {
        httpGet<List<RequirementSummaryDto>>(
            "/v1/projects/$projectId/requirements?onlyDone=$onlyDone&page=$page&pageSize=$pageSize",
        )
    }

    // 看板详情：DTO 由 kotlinx.serialization 直接解码（含 sessionRecords，旧端无键时为空列表），无需手写映射。
    override suspend fun getRequirementDetail(requirementId: String): Result<RequirementItemDto> = runCatching {
        httpGet("/v1/requirements/$requirementId")
    }

    override suspend fun addRequirement(projectId: String, input: AddRequirementInput): Result<RequirementItemDto> =
        runCatching {
            httpSend<RequirementItemDto>("/v1/projects/$projectId/requirements", requestBody = input)
        }

    override suspend fun updateRequirement(requirementId: String, input: UpdateRequirementInput): Result<Unit> =
        runCatching {
            httpCall("/v1/requirements/$requirementId", HttpMethod.Patch, input)
        }

    override suspend fun updateRequirementStatus(
        requirementId: String,
        newStatus: String,
        revisionNote: String,
    ): Result<Unit> = runCatching {
        httpCall(
            "/v1/requirements/$requirementId/status",
            HttpMethod.Post,
            UpdateRequirementStatusInput(newStatus, revisionNote),
        )
    }

    override suspend fun deleteRequirement(requirementId: String): Result<Unit> = runCatching {
        httpCall("/v1/requirements/$requirementId", HttpMethod.Delete)
    }

    // 人工验收（用户裁决，不进 AI 工具面）：与桌面桥同一契约，服务器校验驳回原因必填（400）。
    override suspend fun approveRequirement(requirementId: String, reviewer: String): Result<RequirementItemDto> =
        runCatching {
            httpSend<RequirementItemDto>(
                "/v1/requirements/$requirementId/approve",
                HttpMethod.Post,
                ReviewRequirementInput(reviewer),
            )
        }

    override suspend fun rejectRequirement(
        requirementId: String,
        reviewer: String,
        reason: String,
    ): Result<RequirementItemDto> = runCatching {
        httpSend<RequirementItemDto>(
            "/v1/requirements/$requirementId/reject",
            HttpMethod.Post,
            ReviewRequirementInput(reviewer, reason),
        )
    }

    // ------------------------------------------------------------------
    // Provider / Model / Key
    // ------------------------------------------------------------------

    override suspend fun configureProvider(providerId: String, input: ProviderUpdateInput): Result<Unit> = runCatching {
        httpCall("/v1/providers/$providerId", HttpMethod.Patch, input)
        refreshProvidersAndModels()
    }

    override suspend fun setProviderRetrySetting(
        providerId: String,
        autoRetryEnabled: Boolean,
        retryMaxDelaySeconds: Int?
    ): Result<Unit> = runCatching {
        httpCall("/v1/providers/$providerId/retry", HttpMethod.Patch,
            xyz.mederi.core.contract.dto.SetProviderRetryInput(autoRetryEnabled, retryMaxDelaySeconds))
        refreshProvidersAndModels()
    }

    override suspend fun addBuiltinProvider(name: String, apiKey: String): Result<ProviderConfig> = runCatching {
        val config = httpSend<ProviderConfig>(
            "/v1/providers/builtin",
            requestBody = xyz.mederi.core.contract.dto.BuiltinProviderInput(name, apiKey)
        )
        refreshProvidersAndModels()
        config
    }

    override suspend fun deleteProvider(providerId: String): Result<Unit> = runCatching {
        httpCall("/v1/providers/$providerId", HttpMethod.Delete)
        refreshProvidersAndModels()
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
        httpCall(
            "/v1/providers/$providerId/models",
            requestBody = xyz.mederi.core.contract.dto.AddModelInput(
                providerModelId = providerModelId,
                name = name,
                supportsThinking = supportsThinking,
                supportsImages = supportsImages,
                contextWindow = contextWindow,
                maxTokens = maxTokens,
                reasoningLevels = reasoningLevels,
                isEnabled = isEnabled
            )
        )
        refreshProvidersAndModels()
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
        httpCall(
            "/v1/providers/$providerId/models/$modelId",
            HttpMethod.Patch,
            xyz.mederi.core.contract.dto.UpdateModelInput(
                name = name,
                supportsThinking = supportsThinking,
                supportsImages = supportsImages,
                contextWindow = contextWindow,
                maxTokens = maxTokens,
                reasoningLevels = reasoningLevels,
                isEnabled = isEnabled,
                optimizeForRequestCount = optimizeForRequestCount,
            )
        )
        refreshProvidersAndModels()
    }

    override suspend fun deleteProviderModel(providerId: String, modelId: String): Result<Unit> = runCatching {
        httpCall("/v1/providers/$providerId/models/$modelId", HttpMethod.Delete)
        refreshProvidersAndModels()
    }

    override suspend fun setModelEnabled(providerId: String, modelId: String, enabled: Boolean): Result<Unit> = runCatching {
        httpCall("/v1/providers/$providerId/models/$modelId/enabled", requestBody = xyz.mederi.core.contract.dto.SetModelEnabledInput(enabled))
        refreshProvidersAndModels()
    }

    override suspend fun refreshProviderModels(providerId: String, overrideExisting: Boolean): Result<List<String>> = runCatching {
        val ids = httpSend<List<String>>(
            "/v1/providers/$providerId/models/refresh",
            requestBody = xyz.mederi.core.contract.dto.RefreshModelsInput(overrideExisting)
        )
        refreshProvidersAndModels()
        ids
    }

    override suspend fun autoSetupProviderModels(providerId: String): Result<Int> = runCatching {
        val updated = httpSend<Int>("/v1/providers/$providerId/models/auto-setup")
        refreshProvidersAndModels()
        updated
    }

    override suspend fun createCustomProvider(input: CreateCustomProviderInput): Result<ProviderConfig> = runCatching {
        val config = httpSend<ProviderConfig>("/v1/providers", requestBody = input)
        refreshProvidersAndModels()
        config
    }

    override suspend fun addProviderApiKey(providerId: String, name: String, key: String, isDefault: Boolean): Result<ApiKeyOption> = runCatching {
        val keyOption = httpSend<ApiKeyOption>(
            "/v1/providers/$providerId/keys",
            requestBody = xyz.mederi.core.contract.dto.AddApiKeyInput(name, key, isDefault)
        )
        refreshProvidersAndModels()
        keyOption
    }

    override suspend fun deleteProviderApiKey(providerId: String, keyId: String): Result<Unit> = runCatching {
        httpCall("/v1/providers/$providerId/keys/$keyId", HttpMethod.Delete)
        refreshProvidersAndModels()
    }

    override suspend fun setDefaultProviderApiKey(providerId: String, keyId: String): Result<Unit> = runCatching {
        httpCall("/v1/providers/$providerId/keys/$keyId/set-default")
        refreshProvidersAndModels()
    }

    // ------------------------------------------------------------------
    // Message
    // ------------------------------------------------------------------

    override suspend fun sendMessage(conversationId: String, input: ChatPromptInput): Result<Unit> = runCatching {
        httpCall("/v1/sessions/$conversationId/messages", requestBody = input)
    }

    override suspend fun steerMessage(conversationId: String, input: ChatPromptInput): Result<Unit> =
        sendMessage(conversationId, input)

    override suspend fun abort(conversationId: String): Result<Unit> = runCatching {
        httpCall("/v1/sessions/$conversationId/abort")
    }

    override suspend fun rollbackToMessage(conversationId: String, messageId: String): Result<Unit> = runCatching {
        httpCall(
            "/v1/sessions/$conversationId/rollback",
            requestBody = xyz.mederi.core.contract.dto.RollbackMessageInput(messageId)
        )
    }

    override suspend fun resolveQuestion(
        conversationId: String,
        questionId: String,
        answers: List<List<String>>,
        declined: Boolean,
        declineReason: String?
    ): Result<Unit> = runCatching {
        httpCall(
            "/v1/sessions/$conversationId/questions/$questionId",
            requestBody = xyz.mederi.core.contract.dto.ResolveQuestionInput(answers, declined, declineReason)
        )
    }

    override suspend fun resolvePlanApproval(
        conversationId: String,
        planId: String,
        approved: Boolean
    ): Result<Unit> = runCatching {
        httpCall(
            "/v1/sessions/$conversationId/plans/$planId/approve",
            requestBody = xyz.mederi.core.contract.dto.ResolvePlanApprovalInput(
                approved = approved
            )
        )
    }

    override suspend fun resolvePlanVoidRequest(
        conversationId: String,
        planId: String,
        approved: Boolean
    ): Result<Unit> = runCatching {
        httpCall(
            "/v1/sessions/$conversationId/plans/$planId/void-request",
            requestBody = xyz.mederi.core.contract.dto.ResolvePlanApprovalInput(
                approved = approved
            )
        )
    }

    override suspend fun getPlanAcceptanceReport(conversationId: String, planId: String): Result<String> = runCatching {
        httpGet("/v1/sessions/${conversationId.encodeURLParameter()}/plans/${planId.encodeURLParameter()}/acceptance-report")
    }

    override suspend fun getProjectPlans(projectId: String): Result<List<ProjectPlanItem>> = runCatching {
        httpGet("/v1/projects/${projectId.encodeURLParameter()}/plans")
    }

    override suspend fun markPlanReportRead(projectId: String, planId: String): Result<Unit> = runCatching {
        httpCall(
            "/v1/projects/${projectId.encodeURLParameter()}/plans/${planId.encodeURLParameter()}/report-read"
        )
    }

    override suspend fun getRequirementPlans(projectId: String, cardId: String): Result<List<ProjectPlanItem>> =
        runCatching {
            httpGet(
                "/v1/projects/${projectId.encodeURLParameter()}/requirements/" +
                    "${cardId.encodeURLParameter()}/plans",
            )
        }

    /** 首帧 REST 拉全量；后续由服务端 SSE 推全量快照（计划进度事件驱动服务端重拉）。 */
    override fun observeProjectPlans(projectId: String): Flow<List<ProjectPlanItem>> = flow {
        emit(getProjectPlans(projectId).getOrThrow())
        sseProjectPlans("/v1/projects/${projectId.encodeURLParameter()}/plans/stream").collect { emit(it) }
    }.flowOn(Dispatchers.Default)

    override suspend fun getPlanDetail(projectId: String, planId: String): Result<PlanDetail> = runCatching {
        httpGet(
            "/v1/projects/${projectId.encodeURLParameter()}/plans/${planId.encodeURLParameter()}/detail"
        )
    }

    override suspend fun getPlanDocument(
        conversationId: String, planId: String, subtaskIndex: Int?
    ): Result<String> = runCatching {
        val path = "/v1/sessions/${conversationId.encodeURLParameter()}/plans/${planId.encodeURLParameter()}/document" +
            if (subtaskIndex != null) "?subtask=$subtaskIndex" else ""
        httpGet(path)
    }

    /** 文档卡 reader 只读通道：只发 docId，不带宿主本地路径。 */
    override suspend fun getProjectDocument(projectId: String, docId: String): Result<String> = runCatching {
        httpGet(
            "/v1/projects/${projectId.encodeURLParameter()}/documents/${docId.encodeURLParameter()}"
        )
    }

    /** 项目文档列表概要：只读通道，与桌面同一契约 DTO。 */
    override suspend fun listProjectDocuments(projectId: String): Result<List<ProjectDocumentSummary>> = runCatching {
        httpGet("/v1/projects/${projectId.encodeURLParameter()}/documents")
    }

    // === 项目文档中心（commonMain：okio/字符串处理，禁 java.io） ===
    override suspend fun listProjectDocCenter(projectId: String): Result<List<ProjectDocCenterItem>> = runCatching {
        httpGet("/v1/projects/${projectId.encodeURLParameter()}/doc-center")
    }

    override suspend fun readProjectDocCenterDoc(projectId: String, docId: String): Result<ProjectDocCenterDoc> = runCatching {
        httpGet("/v1/projects/${projectId.encodeURLParameter()}/doc-center/${docId.encodeURLParameter()}")
    }

    override suspend fun markProjectDocRead(projectId: String, docId: String): Result<Unit> = runCatching {
        httpCall("/v1/projects/${projectId.encodeURLParameter()}/doc-center/${docId.encodeURLParameter()}/read")
    }

    override suspend fun markSessionRead(conversationId: String): Result<Unit> {
        val written = runCatching {
            httpCall("/v1/sessions/${conversationId.encodeURLParameter()}/read")
        }
        // 写成功后整表重读：server 端 last_read_at 推进 → Conversation.lastReadAt 更新 → hasUnread 收敛。
        // 写入失败不重读（未写入不冒充已读）；重读失败不覆盖写入结果。commonMain 无 java.*，refreshProjects 全 KMP。
        @Suppress("UNUSED_VARIABLE")
        val ignoredRefresh = if (written.isSuccess) runCatching { refreshProjects() }.getOrNull() else null
        return written
    }

    override suspend fun compressHistory(conversationId: String): Result<Unit> = runCatching {
        httpCall("/v1/sessions/$conversationId/compress")
    }

    override suspend fun listMessages(conversationId: String): Result<List<ChatMessage>> = runCatching {
        httpGet<MessagesPage>("/v1/sessions/$conversationId/messages").messages
    }

    override suspend fun listMessagesPage(conversationId: String): Result<MessagesPage> = runCatching {
        httpGet("/v1/sessions/$conversationId/messages")
    }

    override suspend fun getMessage(conversationId: String, messageId: String): Result<ChatMessage> = runCatching {
        httpGet("/v1/sessions/$conversationId/messages/$messageId")
    }

    override suspend fun listRawMessages(conversationId: String): Result<List<RawMessageDto>> = runCatching {
        httpGet("/v1/sessions/$conversationId/messages/raw")
    }

    override suspend fun getProcessStats(): Result<ProcessStats> = runCatching {
        httpGet("/v1/system/stats")
    }

    override suspend fun getUsageStatistics(): Result<UsageStatistics> = runCatching {
        httpGet("/v1/usage/statistics")
    }

    override suspend fun getProjectUsageStatistics(projectId: String): Result<UsageStatistics> = runCatching {
        httpGet("/v1/projects/${projectId.encodeURLParameter()}/usage")
    }

    override fun events(): Flow<CoreEvent> = sharedEvents

    // ------------------------------------------------------------------
    // Diff
    // ------------------------------------------------------------------

    override suspend fun getFileDiffs(conversationId: String, messageId: String?): Result<List<FileDiff>> = runCatching {
        val query = messageId?.let { "?messageId=${it.encodeURLParameter()}" } ?: ""
        httpGet("/v1/sessions/$conversationId/diffs$query")
    }

    override suspend fun previewOffice(conversationId: String, path: String): Result<String> = runCatching {
        val encodedPath = path.encodeURLParameter()
        httpGet("/v1/sessions/$conversationId/office-preview?path=$encodedPath")
    }

    // ------------------------------------------------------------------
    // MCP Server 管理（遥控 REST 桥）
    // ------------------------------------------------------------------

    override suspend fun listMcpServers(projectId: String?): Result<List<McpServerItem>> = runCatching {
        val query = projectId?.let { "?projectId=${it.encodeURLParameter()}" }.orEmpty()
        httpGet("/v1/mcp/servers$query")
    }

    override suspend fun setMcpServerEnabledForProject(projectId: String, name: String, enabled: Boolean): Result<Unit> = runCatching {
        httpCall("/v1/mcp/servers/${name.encodeURLParameter()}/enabled", requestBody = SetMcpServerEnabledInput(projectId, enabled))
    }

    override suspend fun installMcpServer(json: String): Result<Unit> = runCatching {
        httpCall("/v1/mcp/servers", requestBody = InstallMcpServerInput(json))
    }

    override suspend fun updateMcpServer(name: String, json: String): Result<Unit> = runCatching {
        httpCall(
            "/v1/mcp/servers/${name.encodeURLParameter()}",
            method = HttpMethod.Patch,
            requestBody = UpdateMcpServerInput(json)
        )
    }

    override suspend fun deleteMcpServer(name: String): Result<Unit> = runCatching {
        httpCall("/v1/mcp/servers/${name.encodeURLParameter()}", method = HttpMethod.Delete)
    }

    override suspend fun verifyMcpServer(name: String): Result<Unit> = runCatching {
        httpCall("/v1/mcp/servers/${name.encodeURLParameter()}/verify")
    }

    override suspend fun getMcpServerJson(name: String): Result<String> = runCatching {
        httpGet<McpServerJsonResponse>("/v1/mcp/servers/${name.encodeURLParameter()}/json").json
    }

    // ------------------------------------------------------------------
    // Skill 管理（遥控 REST 桥）
    // ------------------------------------------------------------------

    override suspend fun listSkills(): Result<List<SkillItem>> = runCatching {
        httpGet("/v1/skills")
    }

    override suspend fun installSkill(url: String): Result<SkillItem> = runCatching {
        httpSend<SkillItem>("/v1/skills/install", requestBody = InstallSkillInput(url))
    }

    override suspend fun setSkillEnabled(name: String, enabled: Boolean): Result<Unit> = runCatching {
        httpCall("/v1/skills/${name.encodeURLParameter()}/enabled", requestBody = SetSkillEnabledInput(enabled))
    }

    override suspend fun uninstallSkill(name: String): Result<Unit> = runCatching {
        httpCall("/v1/skills/${name.encodeURLParameter()}", method = HttpMethod.Delete)
    }

    override suspend fun syncSkills(): Result<Unit> = runCatching {
        httpCall("/v1/skills/sync", method = HttpMethod.Post)
    }

    override suspend fun listActiveSkills(conversationId: String): Result<List<SkillItem>> = runCatching {
        httpGet<List<SkillItem>>("/v1/sessions/$conversationId/skills")
    }
    override suspend fun activateSkill(conversationId: String, skillName: String): Result<SkillItem> = runCatching {
        httpSend<SkillItem>("/v1/sessions/$conversationId/skills/${skillName.encodeURLParameter()}", method = HttpMethod.Post)
    }
    override suspend fun deactivateSkill(conversationId: String, skillName: String): Result<Unit> = runCatching {
        httpCall("/v1/sessions/$conversationId/skills/${skillName.encodeURLParameter()}", method = HttpMethod.Delete)
    }

    // ------------------------------------------------------------------
    // AGENTS.md 生成（遥控 REST 桥）
    // ------------------------------------------------------------------

    override suspend fun generateAgentsFile(projectId: String, modelId: String?): Result<String> = runCatching {
        httpSend<xyz.mederi.core.contract.dto.GenerateAgentsFileResponse>(
            "/v1/projects/${projectId.encodeURLParameter()}/agents-file/generate",
            requestBody = xyz.mederi.core.contract.dto.GenerateAgentsFileInput(modelId)
        ).content
    }

    // ------------------------------------------------------------------
    // 子代理模型配置（遥控 REST 桥）
    // ------------------------------------------------------------------

    override suspend fun listSubagentConfigs(): Result<List<SubagentConfigItem>> = runCatching {
        httpGet("/v1/subagent-configs")
    }

    override suspend fun updateSubagentConfig(role: String, input: UpdateSubagentConfigInput): Result<Unit> = runCatching {
        httpCall(
            "/v1/subagent-configs/${role.encodeURLParameter()}",
            method = HttpMethod.Put,
            requestBody = input
        )
    }

    override suspend fun getSubagentGlobalSettings(): Result<SubagentGlobalSettings> = runCatching {
        httpGet("/v1/subagent-configs/global")
    }

    override suspend fun updateSubagentGlobalSettings(input: UpdateSubagentGlobalSettingsInput): Result<Unit> = runCatching {
        httpCall(
            "/v1/subagent-configs/global",
            method = HttpMethod.Put,
            requestBody = input
        )
    }

    override suspend fun listSessionSubagentConfigs(conversationId: String): Result<List<SubagentConfigItem>> = runCatching {
        httpGet("/v1/sessions/${conversationId.encodeURLParameter()}/subagent-configs")
    }

    override suspend fun updateSessionSubagentConfig(
        conversationId: String, role: String, input: UpdateSubagentConfigInput?
    ): Result<Unit> = runCatching {
        val path = "/v1/sessions/${conversationId.encodeURLParameter()}/subagent-configs/${role.encodeURLParameter()}"
        if (input == null) httpCall(path, method = HttpMethod.Delete)
        else httpCall(path, method = HttpMethod.Put, requestBody = input)
    }

    override suspend fun getSessionSubagentGlobalSettings(conversationId: String): Result<SubagentGlobalSettings> = runCatching {
        httpGet("/v1/sessions/${conversationId.encodeURLParameter()}/subagent-configs/global")
    }

    override suspend fun updateSessionSubagentGlobalSettings(
        conversationId: String, input: UpdateSubagentGlobalSettingsInput?
    ): Result<Unit> = runCatching {
        val path = "/v1/sessions/${conversationId.encodeURLParameter()}/subagent-configs/global"
        if (input == null) httpCall(path, method = HttpMethod.Delete)
        else httpCall(path, method = HttpMethod.Put, requestBody = input)
    }

    override suspend fun getSubagentReport(agentId: String): Result<SubagentReportDto> = runCatching {
        httpGet<SubagentReportDto>("/v1/subagents/${agentId.encodeURLParameter()}/report")
    }

    override suspend fun stopSubagent(agentId: String): Result<Unit> = runCatching {
        httpCall("/v1/subagents/${agentId.encodeURLParameter()}/stop")
    }

    override suspend fun listBackgroundTasks(sessionId: String): Result<List<BackgroundTaskInfo>> = runCatching {
        httpGet<List<BackgroundTaskInfo>>("/v1/sessions/${sessionId.encodeURLParameter()}/background-tasks")
    }

    override suspend fun stopBackgroundTask(taskId: String): Result<Unit> = runCatching {
        httpCall("/v1/background-tasks/${taskId.encodeURLParameter()}/stop")
    }

    override suspend fun stopBrowserTask(taskId: String): Result<Unit> = runCatching {
        httpCall("/v1/browser-tasks/${taskId.encodeURLParameter()}/stop")
    }

    // ==========================================
    // Worktree 工作区管理契约 (D05)
    // ==========================================
    override suspend fun getRepositoryInfo(projectId: String): Result<RepositoryInfo> = runCatching {
        httpGet<RepositoryInfo>("/v1/projects/${projectId.encodeURLParameter()}/repository")
    }

    override suspend fun listWorkspaces(projectId: String): Result<List<WorkspaceInfo>> = runCatching {
        httpGet<List<WorkspaceInfo>>("/v1/projects/${projectId.encodeURLParameter()}/workspaces")
    }

    override suspend fun getConversationWorkspace(sessionId: String): Result<ConversationWorkspaceInfo> = runCatching {
        httpGet<ConversationWorkspaceInfo>("/v1/sessions/${sessionId.encodeURLParameter()}/workspace")
    }

    override suspend fun previewWorkspaceHandoff(sessionId: String, input: HandoffPreviewInput): Result<HandoffPreview> = runCatching {
        httpSend<HandoffPreview>("/v1/sessions/${sessionId.encodeURLParameter()}/workspace/handoff/preview", requestBody = input)
    }

    override suspend fun handoffWorkspace(sessionId: String, input: HandoffInput): Result<WorkspaceOperation> = runCatching {
        httpSend<WorkspaceOperation>("/v1/sessions/${sessionId.encodeURLParameter()}/workspace/handoff", requestBody = input)
    }

    override suspend fun restoreWorkspace(workspaceId: String, input: RestoreWorkspaceInput): Result<WorkspaceOperation> = runCatching {
        httpSend<WorkspaceOperation>("/v1/workspaces/${workspaceId.encodeURLParameter()}/restore", requestBody = input)
    }

    override suspend fun archiveWorkspace(workspaceId: String, input: ArchiveWorkspaceInput): Result<WorkspaceOperation> = runCatching {
        httpSend<WorkspaceOperation>("/v1/workspaces/${workspaceId.encodeURLParameter()}/archive", requestBody = input)
    }

    override suspend fun createWorkspaceBranch(workspaceId: String, input: CreateWorkspaceBranchInput): Result<WorkspaceInfo> = runCatching {
        httpSend<WorkspaceInfo>("/v1/workspaces/${workspaceId.encodeURLParameter()}/branch", requestBody = input)
    }

    override suspend fun getWorkspaceOperation(id: String): Result<WorkspaceOperation> = runCatching {
        httpGet<WorkspaceOperation>("/v1/workspace-operations/${id.encodeURLParameter()}")
    }

    override suspend fun cancelWorkspaceOperation(id: String): Result<WorkspaceOperation> = runCatching {
        httpSend<WorkspaceOperation>("/v1/workspace-operations/${id.encodeURLParameter()}/cancel")
    }

    override suspend fun listWorkspaceOperations(projectId: String): Result<List<WorkspaceOperation>> = runCatching {
        httpGet<List<WorkspaceOperation>>("/v1/projects/${projectId.encodeURLParameter()}/workspace-operations")
    }

    override suspend fun setConversationArchived(sessionId: String, archived: Boolean, requestId: String): Result<Unit> = runCatching {
        httpCall(
            "/v1/sessions/${sessionId.encodeURLParameter()}/archive",
            requestBody = SetConversationArchivedInput(archived, requestId)
        )
        refreshProjects()
    }

    override suspend fun setConversationPinned(sessionId: String, pinned: Boolean): Result<Conversation> = runCatching {
        val conv = httpSend<Conversation>(
            "/v1/sessions/${sessionId.encodeURLParameter()}/pin",
            requestBody = SetConversationPinnedInput(pinned)
        )
        refreshProjects()
        conv
    }

    override suspend fun getWorktreeSettings(): Result<WorktreeSettings> = runCatching {
        httpGet<WorktreeSettings>("/v1/worktree-settings")
    }

    override suspend fun updateWorktreeSettings(settings: WorktreeSettings): Result<WorktreeSettings> = runCatching {
        httpSend<WorktreeSettings>("/v1/worktree-settings", requestBody = settings)
    }

    override suspend fun listProjectEnvironments(projectId: String, workspaceId: String?): Result<List<ProjectEnvironment>> = runCatching {
        val query = if (workspaceId != null) "?workspaceId=${workspaceId.encodeURLParameter()}" else ""
        httpGet<List<ProjectEnvironment>>("/v1/projects/${projectId.encodeURLParameter()}/environments$query")
    }

    override suspend fun saveProjectEnvironment(projectId: String, environment: ProjectEnvironment, expectedVersion: Long, workspaceId: String?): Result<ProjectEnvironment> = runCatching {
        val query = if (workspaceId != null) "?workspaceId=${workspaceId.encodeURLParameter()}" else ""
        httpSend<ProjectEnvironment>(
            "/v1/projects/${projectId.encodeURLParameter()}/environments$query",
            requestBody = SaveProjectEnvironmentInput(environment, expectedVersion)
        )
    }

    override suspend fun runWorkspaceAction(workspaceId: String, input: WorkspaceActionInput): Result<WorkspaceOperation> = runCatching {
        httpSend<WorkspaceOperation>("/v1/workspaces/${workspaceId.encodeURLParameter()}/actions", requestBody = input)
    }

    override suspend fun getWorkspaceOperationLog(id: String, afterOffset: Long, maxBytes: Int): Result<LogChunk> = runCatching {
        httpGet<LogChunk>("/v1/workspace-operations/${id.encodeURLParameter()}/log?afterOffset=$afterOffset&maxBytes=$maxBytes")
    }

    override suspend fun listWorkspaceFiles(workspaceId: String, path: String, area: WorkspaceFileArea): Result<List<WorkspaceFileEntry>> = runCatching {
        httpGet<List<WorkspaceFileEntry>>("/v1/workspaces/${workspaceId.encodeURLParameter()}/files?path=${path.encodeURLParameter()}&area=${area.name}")
    }

    override suspend fun readWorkspaceFile(workspaceId: String, path: String, offset: Long, maxBytes: Int, area: WorkspaceFileArea): Result<WorkspaceFileContent> = runCatching {
        httpGet<WorkspaceFileContent>("/v1/workspaces/${workspaceId.encodeURLParameter()}/file?path=${path.encodeURLParameter()}&offset=$offset&maxBytes=$maxBytes&area=${area.name}")
    }

    override suspend fun retryWorkspacePreparation(sessionId: String, failedOperationId: String, requestId: String): Result<WorkspaceOperation> = runCatching {
        httpSend<WorkspaceOperation>(
            "/v1/sessions/${sessionId.encodeURLParameter()}/workspace/retry",
            requestBody = RetryWorkspacePreparationInput(failedOperationId, requestId)
        )
    }

    override suspend fun retryWorkspaceSetup(workspaceId: String, failedOperationId: String, expectedEnvironmentHash: String, requestId: String): Result<WorkspaceOperation> = runCatching {
        httpSend<WorkspaceOperation>(
            "/v1/workspaces/${workspaceId.encodeURLParameter()}/setup/retry",
            requestBody = RetryWorkspaceSetupInput(failedOperationId, expectedEnvironmentHash, requestId)
        )
    }

    override suspend fun previewWorkspaceRecovery(operationId: String, strategy: RecoveryStrategy, snapshotId: String?, keepWorkspaceId: String?): Result<RecoveryPreview> = runCatching {
        httpSend<RecoveryPreview>(
            "/v1/workspace-operations/${operationId.encodeURLParameter()}/recovery/preview",
            requestBody = PreviewWorkspaceRecoveryInput(strategy, snapshotId, keepWorkspaceId)
        )
    }

    override suspend fun recoverWorkspaceOperation(operationId: String, input: WorkspaceRecoveryInput): Result<WorkspaceOperation> = runCatching {
        httpSend<WorkspaceOperation>("/v1/workspace-operations/${operationId.encodeURLParameter()}/recovery", requestBody = input)
    }
}
