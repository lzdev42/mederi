

package xyz.mederi.ui.aeroui.data

import kotlin.concurrent.Volatile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import xyz.mederi.core.contract.AiCore
import xyz.mederi.core.contract.dto.ChatPromptInput
import xyz.mederi.core.contract.dto.ConversationSnapshot
import xyz.mederi.core.contract.dto.CreateConversationInput
import xyz.mederi.core.contract.dto.CreateProjectInput
import xyz.mederi.core.contract.dto.UpdateConversationSettingsInput
import xyz.mederi.core.contract.dto.RawMessageDto
import xyz.mederi.core.contract.models.Conversation
import xyz.mederi.core.contract.models.BackgroundTaskInfo
import xyz.mederi.core.contract.models.CoreEvent
import xyz.mederi.core.contract.models.CoreEventType
import xyz.mederi.core.contract.models.Project
import xyz.mederi.core.contract.models.QuestionRequest
import xyz.mederi.core.contract.models.SandboxSettings
import xyz.mederi.core.contract.models.FileDiff
import xyz.mederi.ui.aeroui.ArAgentJob
import xyz.mederi.ui.aeroui.ArMessageItem
import xyz.mederi.ui.aeroui.ArSessionItem
import xyz.mederi.ui.aeroui.ArSessionType
import xyz.mederi.ui.aeroui.ArWorkspaceItem
import xyz.mederi.ui.aeroui.interaction.ArConversationRun
import xyz.mederi.ui.aeroui.settings.toArSandbox
import xyz.mederi.core.contract.models.SubagentState

// 快照投影器（同包 ArCoreProjection.kt）：projectArMessages / projectArConversationRun /
// toArSessionItem / toArAgentJob——同包顶层函数直接调用，避免散落全限定名。

/**
 * [Project] → [ArWorkspaceItem] 映射（core 契约模型 → ArUI 数据模型）。
 *
 * 只映射 [Project] 真实拥有的数据：id / name / path(=directory)。
 * - branch：契约无 git 分支数据，固定 "main"（与 [ArWorkspaceItem] 默认一致）；
 * - sandboxMode：[sandbox] 已知时经 [toArSandbox] 推导，未知时保持 [ArWorkspaceItem] 数据类默认
 *   （不硬编造）；
 * - planApprovalMode / apiKey / model / reasoning / 需求计数：会话级或演示级字段，
 *   [Project] 无此数据，保持 [ArWorkspaceItem] 数据类默认值。
 */
internal fun Project.toArWorkspaceItem(sandbox: SandboxSettings? = null): ArWorkspaceItem {
    val item = ArWorkspaceItem(id = id, name = name, path = directory)
    return if (sandbox != null) item.copy(sandboxMode = sandbox.mode.toArSandbox()) else item
}

/**
 * 会话/项目/审批域真实适配器：把 ArUI 的工作区、会话、消息收发与审批入口
 * 从 Fake 数据源切到真实 [AiCore] 契约。
 *
 * - [observeWorkspaces]：[AiCore.projects] 投影（[Project] → [ArWorkspaceItem]，见 [toArWorkspaceItem]）；
 *   项目列表流不携带沙盒信息，sandboxMode 保持数据类默认（首版限制，后续 core 带出再升级）；
 * - [createProject]：[AiCore.createProject] 成功后读 [AiCore.getSandboxSettings] 推导 sandboxMode
 *   （读失败回落数据类默认，不掩盖创建成功）；
 * - [observeWorkSessions]：[AiCore.projects] 投影（Project.conversations → [ArSessionItem]，
 *   core 事件驱动实时刷新——会话创建/消息收发/标题改名都会推新列表）；
 * - [createSession]：仅 [AiCore.createConversation]，返回 core 原样标题（不 rename，保留默认
 *   "New Session" 以触发 SessionTitleService 自动命名；仅支持 WORK 型——core 会话必须挂项目）；
 * - [observeMessages] / [observeConversationRun] / [observeAgentJobs]：[AiCore.observeConversation]
 *   全量快照流投影（消息按 blocks 拆分成 Ar 条目 / 运行态+错误反馈 / subagents → 子代理卡 /
 *   observeSubagent 按 agentId 索引全量 SubagentState）； 
 * - [rollbackAndSend]：[AiCore.rollbackToMessage] + [AiCore.sendMessage] 两步组合（非原子，
 *   中途失败即中止并回传失败——不伪装成功）；
 * - [dismissConversationFeedback]：core 无显式下沉契约（[Core需改动]），适配器本地维护
 *   已忽略错误 ID 集合投影时过滤；
 * - renameSession / deleteSession / cancelAgentJob：分别对应 [AiCore.renameConversation] /
 *   [AiCore.deleteConversation] / [AiCore.stopSubagent]，仅改名，参数序与语义不变；
 * - observeCompactionThresholdPercent / setCompactionThresholdPercent：压缩阈值直通
 *   [AiCore.compactionThresholdPercent]（core 返回 Unit，包成 Result.success）；
 * - 9 个同签名方法（sendMessage / abort / resolveQuestion / resolvePlanApproval /
 *   resolveExecutionApproval / getPlanDocument / updateConversationSettings /
 *   renameProject / deleteProject）直通 [AiCore]：返回什么就透传什么（成功/失败），不吞错、不伪装成功。
 *
 * 本适配器未覆盖的域（Core 缺口）：文档中心、工作目录、分支切换、dock / runtime 子域。
 * 这些能力不在 [ArRepository] 契约内，UI 调用点标记「实现中」——不再由假仓储兜底。
 * 助理会话（observeAssistantSessions / createSession(ASSISTANT_*)）与需求看板已切真，见下。
 */
internal class ArCoreSessionRepository(
    private val aiCore: AiCore,
    /**
     * 会话共享快照流宿主作用域：默认真实线程 Default（commonMain 禁 IO）。
     * Repository 随 ViewModel 存续不主动 cancel，[SharingStarted.WhileSubscribed] 保证
     * 全部观察者走光后 5s 停流（不泄漏）。测试可注入测试调度器作用域驱动共享流。
     */
    private val repositoryScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {

    // ── 工作区 / 项目 ──

    /** 工作区列表流：[AiCore.projects] 逐项映射（随 core 项目流响应式重发）。 */
    fun observeWorkspaces(): Flow<List<ArWorkspaceItem>> =
        aiCore.projects.map { projects -> projects.map { it.toArWorkspaceItem() } }

    /** 工作会话列表流：[AiCore.projects] 内 [Project.conversations] 投影（事件驱动实时刷新）。 */
    fun observeWorkSessions(workspaceId: String): Flow<List<ArSessionItem>> =
        aiCore.projects.map { projects ->
            projects.firstOrNull { it.id == workspaceId }
                ?.conversations.orEmpty()
                .map { it.toArSessionItem() }
        }

    /**
     * 跨项目全量会话流（首页「最近会话」/ 全部会话弹窗数据源）：
     * [AiCore.projects] 全部项目的 [Project.conversations] 合并投影，
     * 填充 [ArSessionItem.projectName]（所属项目名），按 [ArSessionItem.updatedAtMillis] 倒序
     * （事件驱动实时刷新）。
     */
    fun observeAllWorkSessions(): Flow<List<ArSessionItem>> =
        aiCore.projects.map { projects ->
            projects.flatMap { project ->
                project.conversations.map { it.toArSessionItem(projectName = project.name) }
            }.sortedByDescending { it.updatedAtMillis }
        }

    /**
     * 助理会话列表流（助理模式左侧主聊 + 旁聊）：[AiCore.observeAssistantConversations] 投影
     * 隐藏系统项目 assistant 的全部会话。
     *
     * 主聊置顶：[ArSessionType.ASSISTANT_MAIN] 恒占首位（其余按 [ArSessionItem.updatedAtMillis] 倒序）——
     * 主聊固定项是助理模式 UI 的锚点，不随活跃时间漂移。
     */
    fun observeAssistantSessions(): Flow<List<ArSessionItem>> =
        aiCore.observeAssistantConversations().map { conversations ->
            val items = conversations.map { it.toArSessionItem() }
            val mains = items.filter { it.type == ArSessionType.ASSISTANT_MAIN }
            val rest = items
                .filter { it.type != ArSessionType.ASSISTANT_MAIN }
                .sortedByDescending { it.updatedAtMillis }
            mains + rest
        }

    /** 创建项目：core 创建成功后映射为 [ArWorkspaceItem]（sandboxMode 实时读取，读失败用默认）。 */
    suspend fun createProject(input: CreateProjectInput): Result<ArWorkspaceItem> =
        aiCore.createProject(input).map { project ->
            val sandbox = aiCore.getSandboxSettings(project.id).getOrNull()
            project.toArWorkspaceItem(sandbox)
        }

    suspend fun renameProject(projectId: String, name: String): Result<Unit> =
        aiCore.renameProject(projectId, name)

    suspend fun deleteProject(projectId: String): Result<Unit> =
        aiCore.deleteProject(projectId)

    // ── 会话（仅改名适配） ──

    /**
     * 创建工作会话（仅 [ArSessionType.WORK]；core 会话必须挂项目）。
     *
     * 不再写死标题：直接返回 [AiCore.createConversation] 返回的 core 原标题（新建即 "New Session"），
     * 不调用 [AiCore.renameConversation]——首条消息发出后 `SessionTitleService` 才能命中默认标题
     * 并生成 AI 标题，改名结果经 projects 流回传到 UI。
     * [title] 仅保留契约入参形状，WORK 分支忽略；助理主聊/旁聊由组合仓储走 ensureMainAssistantSession /
     * createAssistantSession（core 要求非空标题），不经过本方法。
     */
    suspend fun createSession(workspaceId: String?, title: String, type: ArSessionType): Result<ArSessionItem> {
        if (type != ArSessionType.WORK) {
            return Result.failure(UnsupportedOperationException("Core 会话必须挂载项目，助理会话未接真（Core 缺口）"))
        }
        val projectId = workspaceId ?: return Result.failure(IllegalArgumentException("工作会话必须挂载工作区"))
        return aiCore.createConversation(CreateConversationInput(projectId = projectId))
            .map { it.toArSessionItem() }
    }

    /** 助理主聊幂等入口：透传 [AiCore.ensureMainAssistantConversation]（已存在直接返回，工作目录未设置以错误返回）。 */
    suspend fun ensureMainAssistantSession(): Result<Conversation> =
        aiCore.ensureMainAssistantConversation()

    /** 创建助理旁聊：透传 [AiCore.createAssistantConversation]（挂隐藏系统项目 assistant）。 */
    suspend fun createAssistantSession(title: String): Result<Conversation> =
        aiCore.createAssistantConversation(title)

    /** 对应 [AiCore.renameConversation]（conversationId = ArUI sessionId）。 */
    suspend fun renameSession(sessionId: String, title: String): Result<Unit> =
        aiCore.renameConversation(sessionId, title)

    /** 对应 [AiCore.deleteConversation]（core 删除会话的唯一封装入口）。 */
    suspend fun deleteSession(sessionId: String): Result<Unit> =
        aiCore.deleteConversation(sessionId)

    // ── 会话观察流（observeConversation 快照投影） ──

    /**
     * 单会话共享流（conversationId 维度一条）：
     * - [snapshots]：[SharedFlow] 快照广播（replay=1，后加入的观察者立即拿最新快照）；
     * - [terminal]：终止信号。**SharedFlow 契约上永不完全、不能表达失败**（上游空完成/异常都不会
     *   唤醒订阅者，collect 会永久挂起——kotlinx.coroutines 1.11 文档明载），故「会话消失 / 出错」
     *   的终止语义必须经独立信号传递：`null` = 会话已消失（静默空态），非 null = 需上抛的错误。
     */
    private class ConversationSharing(
        val snapshots: SharedFlow<ConversationSnapshot>,
        val terminal: CompletableDeferred<Throwable?>,
    )

    // 每会话共享流缓存（conversationId → [ConversationSharing]）。
    // copy-on-write（commonMain 无 ConcurrentHashMap）：每次更新整体替换不可变映射 + [Volatile] 写，
    // 无锁并发安全。
    @Volatile
    private var conversationSharings: Map<String, ConversationSharing> = emptyMap()

    /**
     * 建（并缓存）单会话共享流：一条 `aiCore.observeConversation` 上游服务全部观察流。
     *
     * 上游终止归一化：空完成 / 「会话不存在」语义（[isSessionNotFound]）→ terminal = null（静默）；
     * 其余异常 → terminal = 该异常（上抛，不吞错）。[CancellationException]（WhileSubscribed 空闲
     * 停止 / scope 取消）不是终止语义，直接上抛保持取消传播。terminal 到达后本实例从缓存逐出
     * ——下一个观察者重建新上游（与旧冷流「每次订阅重查」语义对齐）。
     */
    private fun cachedConversationSharing(conversationId: String): ConversationSharing {
        conversationSharings[conversationId]?.let { return it }
        val terminal = CompletableDeferred<Throwable?>()
        val upstream = flow<ConversationSnapshot> {
            try {
                aiCore.observeConversation(conversationId).collect { emit(it) }
                // 空完成 = 会话已消失（Mock 形态；真 core 会先 emit 初始快照再长驻流，实际不会空完成）
                terminal.complete(null)
            } catch (t: CancellationException) {
                throw t // 取消（空闲停止 / scope 取消）不记为终止
            } catch (t: Throwable) {
                // 终止语义记入 terminal 后**正常结束**本上游（不再上抛）：
                // 上抛会让 sharing coroutine 以异常失败，未捕获异常会外泄（测试作用域记账/生产崩溃日志），
                // 而订阅者端早已按 terminal 收敛，sharing coroutine 静默结束即可。
                terminal.complete(if (isSessionNotFound(t)) null else t)
            }
        }
        val sharing = ConversationSharing(
            snapshots = upstream.shareIn(repositoryScope, SharingStarted.WhileSubscribed(5_000), replay = 1),
            terminal = terminal,
        )
        sharing.terminal.invokeOnCompletion {
            // 终态后逐出缓存（仅当仍是本实例，避免误逐并发新建的实例）
            val current = conversationSharings
            if (current[conversationId] === sharing) conversationSharings = current - conversationId
        }
        val updated = conversationSharings + (conversationId to sharing)
        conversationSharings = updated
        // 同会话并发首建的竞态下最多多建一条共享流（无订阅者，WhileSubscribed 不启动，无害）；
        // 返回以 map 实际持有者为准，避免同一会话长期持有两条实例。
        return conversationSharings[conversationId] ?: updated[conversationId]!!
    }

    /**
     * 会话快照观察流（订阅入口）：会话不存在时静默终止流（UI 显示空态），不抛异常炸 UI；
     * 其余异常向上抛（不吞错）。
     *
     * 「会话不存在」按语义判（[isSessionNotFound]）而非按异常类型：
     * 契约层 commonMain 无法 import core 的 JVM 类 `MederiNotFoundException`
     * （本地 MederiAiCore 的 `mederiCall` 把 core 的 not-found 包装成它），
     * 遥控端 ServerAiCore 的 `check()` 对非 2xx 抛 `RuntimeException("[404] ...")`——
     * 双端兼容必须按异常类型 + 消息判语义（归一化在 [cachedConversationSharing] 上游完成）。
     *
     * **同会话共享**：[observeMessages] / [observeConversationRun] / [observeAgentJobs] /
     * [observeSubagent] / [observeSessionOverview] 观察流订阅同一 [ConversationSharing]（[conversationSharings]）——
     * 全量历史快照（buildInitialSnapshot：DB 全量加载 + Koog 转换 + 计划扫描 + 子代理回放）
     * 每会话只建一次上游，而非每个观察者各读一遍。[SharingStarted.WhileSubscribed(5s)]：
     * 最后一个观察者走光后 5s 停流（会话再打开时重建，历史可能已变化，重建正确）。
     *
     * 实现：SharedFlow 永不完全，故用 [channelFlow]：主行等 [ConversationSharing.terminal] 终止
     * 信号，子协程转接快照流（[replay = 1] 保证后加入者立即拿最新快照，首帧时序与冷流一致）；
     * terminal 为 null → 通道正常关闭（流静默完成，UI 空态）；非 null → [close] 带异常（上抛，不吞错）。
     * 转接侧的异常只停转接、不越权（终止语义唯一来源是 terminal，避免共享流失败信号抢先短路）。
     * 投影层对共享透明（各观察流各自 [map]，互不影响）。
     */
    private fun conversationFlow(conversationId: String): Flow<ConversationSnapshot> {
        val sharing = cachedConversationSharing(conversationId)
        return channelFlow {
            // 终止已到达（本实例生命周期已结束）：直接给出终止语义（缓存已逐出，下次订阅重查）
            if (sharing.terminal.isCompleted) {
                val cause = sharing.terminal.getCompleted()
                if (cause != null) throw cause
                return@channelFlow
            }
            val relay = launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    sharing.snapshots.collect { channel.send(it) }
                } catch (t: CancellationException) {
                    throw t
                } catch (t: Throwable) {
                    // 防御：共享流端异常只停转接，终止语义唯一来源是 terminal
                }
            }
            val cause = sharing.terminal.await()
            relay.cancel()
            close(cause) // null = 静默完成；非 null = 通道以该异常失败
        }
    }

    /**
     * 「会话不存在」语义判据：core 的裸 `NoSuchElementException`，
     * 或消息含 "Session not found"（core JVM 侧 `MederiNotFoundException`）/ "[404]"（遥控端 check()）。
     * 非「会话不存在」的异常返回 false → 向上抛，不吞。
     */
    private fun isSessionNotFound(t: Throwable): Boolean =
        t is NoSuchElementException ||
            t.message?.let { msg -> msg.contains("Session not found") || msg.contains("[404]") } == true

    /** 会话消息时间线流（ChatMessage+blocks → Ar 条目拆分投影，见 [ArCoreProjection]）。 */
    fun observeMessages(sessionId: String): Flow<List<ArMessageItem>> =
        conversationFlow(sessionId).map { projectArMessages(it) }

    /** BROWSER_OPENED 事件流（当前会话限定）：browser 工具 action=OPEN 的 UI 消费入口。 */
    fun observeBrowserOpenRequests(sessionId: String): Flow<CoreEvent> =
        aiCore.events().filter { it.sessionId == sessionId && it.type == CoreEventType.BROWSER_OPENED }

    /** 拉取会话（可选按 messageId 限定 turn）真实文件 diff：契约模型直用不映射。 */
    suspend fun loadTurnDiffs(sessionId: String, messageId: String?): Result<List<FileDiff>> =
        aiCore.getFileDiffs(sessionId, messageId)

    /**
     * 会话运行状态/错误反馈流（status/errorMessage/statusHint 投影）。
     *
     * 已忽略错误经 [dismissedFeedbackIds]（[dismissConversationFeedback] 写入）响应式过滤：
     * 关条后无需等待新快照，run 流立即重发（feedback 收敛为 null）——
     * 原实现按快照 map 读取 `dismissedFeedback`，关条时若快照不动则不重发，
     * 关条动作要等下一次快照回流才生效（本地发送失败关条在 turn 空闲期因此不消失）。
     */
    fun observeConversationRun(conversationId: String): Flow<ArConversationRun> =
        combine(
            conversationFlow(conversationId),
            dismissedFeedbackIds.map { it[conversationId].orEmpty() }.distinctUntilChanged(),
        ) { snapshot, dismissed ->
            projectArConversationRun(snapshot, dismissed)
        }

    /** 会话子代理列表流（ConversationState.subagents → ArAgentJob 投影）。 */
    fun observeAgentJobs(sessionId: String): Flow<List<ArAgentJob>> =
        conversationFlow(sessionId).map { snapshot ->
            snapshot.subagents.filter { it.parentSessionId == sessionId }.map { it.toArAgentJob() }
        }

    /** 会话单个子代理完整状态流（ConversationState.subagents 按 agentId 索引；无此 agent 发 null——面板空态/关闭信号）。 */
    fun observeSubagent(sessionId: String, agentId: String): Flow<SubagentState?> =
        conversationFlow(sessionId).map { snapshot ->
            snapshot.subagents.firstOrNull { it.agentId == agentId }
        }

    /**
     * 已忽略错误反馈 ID（会话 → 集合）；core 无显式下沉契约，本地抑制（[Core需改动]）。
     * 单一不可变映射 StateFlow（copy-on-write 天然线程安全，免 Mutex）：
     * [observeConversationRun] combine 本流，关条即重发，不必等下一次快照回流。
     */
    private val dismissedFeedbackIds = MutableStateFlow<Map<String, Set<String>>>(emptyMap())

    /** 关闭当前会话错误/断流提示：记录已忽略 ID，投影时过滤（会话重启后错误自然清零）。 */
    suspend fun dismissConversationFeedback(conversationId: String, feedbackId: String): Result<Unit> = runCatching {
        dismissedFeedbackIds.update { map ->
            map + (conversationId to (map[conversationId].orEmpty() + feedbackId))
        }
    }

    /** 对应 [AiCore.stopSubagent]（jobId = agentId）。 */
    suspend fun cancelAgentJob(jobId: String): Result<Unit> =
        aiCore.stopSubagent(jobId)

    // ── 消息 / 审批（与 AiCore 同签名直通） ──

    suspend fun sendMessage(conversationId: String, input: ChatPromptInput): Result<Unit> =
        aiCore.sendMessage(conversationId, input)

    suspend fun abort(conversationId: String): Result<Unit> =
        aiCore.abort(conversationId)

    /**
     * 回滚到指定用户消息并发送新输入：[AiCore.rollbackToMessage] + [AiCore.sendMessage] 两步组合。
     *
     * **非原子**（[Core需改动] 建议合并为单原子契约）：rollback 成功后 send 失败时历史已截断，
     * 新输入未发出——失败原样透传，由 UI 提示用户重发；不回滚也不伪装成功。
     */
    suspend fun rollbackAndSend(conversationId: String, targetMessageId: String, input: ChatPromptInput): Result<Unit> {
        aiCore.rollbackToMessage(conversationId, targetMessageId)
            .onFailure { return Result.failure(it) }
        return aiCore.sendMessage(conversationId, input)
    }

    suspend fun resolveQuestion(
        conversationId: String,
        questionId: String,
        answers: List<List<String>>,
        declined: Boolean = false,
        declineReason: String? = null,
    ): Result<Unit> =
        aiCore.resolveQuestion(conversationId, questionId, answers, declined, declineReason)

    /**
     * core 内存真相：经一次快照读取当前挂起提问；无挂起返回 null。
     * 快照读取失败向上抛——上层必须区分「读到 null」与「读失败」，后者按可重试保留原错误。
     */
    suspend fun getPendingQuestion(conversationId: String): QuestionRequest? =
        aiCore.getSnapshot(conversationId).getOrThrow().pendingQuestion

    suspend fun resolvePlanApproval(conversationId: String, planId: String, approved: Boolean): Result<Unit> =
        aiCore.resolvePlanApproval(conversationId, planId, approved)

    suspend fun resolvePlanVoidRequest(conversationId: String, planId: String, approved: Boolean): Result<Unit> =
        aiCore.resolvePlanVoidRequest(conversationId, planId, approved)

    suspend fun resolveExecutionApproval(conversationId: String, requestId: String, approved: Boolean): Result<Unit> =
        aiCore.resolveExecutionApproval(conversationId, requestId, approved)

    suspend fun getPlanDocument(conversationId: String, planId: String, subtaskIndex: Int? = null): Result<String> =
        aiCore.getPlanDocument(conversationId, planId, subtaskIndex)

    suspend fun updateConversationSettings(conversationId: String, input: UpdateConversationSettingsInput): Result<Unit> =
        aiCore.updateConversationSettings(conversationId, input)

    // ── 上下文压缩阈值 ──

    /** 直通 [AiCore.compactionThresholdPercent]（StateFlow 即 Flow）。 */
    fun observeCompactionThresholdPercent(): Flow<Int> = aiCore.compactionThresholdPercent

    /** core 端即时生效返回 Unit，包成 Result.success（失败场景由 core 抛异常，不伪装成功）。 */
    suspend fun setCompactionThresholdPercent(percent: Int): Result<Unit> {
        aiCore.setCompactionThresholdPercent(percent)
        return Result.success(Unit)
    }

    // ── 会话概览（真数据组合流） ──

    /**
     * 会话级概览观察流：[AiCore.observeConversation]（token / 请求次数 / 计划 / 待办）+
     * [AiCore.listRawMessages]（原始消息审计）+ [AiCore.listBackgroundTasks]（后台任务）组合。
     *
     * **冷数据（raw / bgTasks）重查门禁**：流式期间 delta 不落库，这两个查询结果根本不变，
     * 旧实现每次快照发射（= 每 delta）都全量重查（含每条消息 payload JSON 解析）。
     * 现只在三类时机重查：
     * 1. 初始快照（首帧）；
     * 2. messages.size 变化（新消息落库）；
     * 3. 相关事件（[OVERVIEW_REQUERY_EVENT_TYPES]，sessionId 匹配，[conflate] + 250ms [debounce]
     *    兜底「事件先于消息落库完成」的窗口）——即使快照未动也按最新快照重查一次。
     *
     * 投影逻辑 [projectArSessionOverview] 不变；流完成/错误语义与旧实现一致
     * （会话流终止 → 本流正常结束；其余异常上抛不吞）。
     */
    fun observeSessionOverview(
        sessionId: String,
    ): Flow<ArSessionOverviewSnapshot> = channelFlow {
        var lastMessageCount = -1
        var cachedRaw: List<RawMessageDto> = emptyList()
        var cachedBgTasks: List<BackgroundTaskInfo> = emptyList()
        var latest: ConversationSnapshot? = null

        suspend fun refetchColdData() {
            cachedRaw = aiCore.listRawMessages(sessionId).getOrDefault(emptyList())
            cachedBgTasks = aiCore.listBackgroundTasks(sessionId).getOrDefault(emptyList())
        }

        // 会话流终止 → Done（本流随之结束，语义对齐旧实现）；相关事件 → Requery（debounce 合并）
        val signals = Channel<OverviewColdDataSignal>(Channel.UNLIMITED)
        launch {
            conversationFlow(sessionId).collect { signals.send(OverviewColdDataSignal.Snapshot(it)) }
            signals.send(OverviewColdDataSignal.Done)
        }
        launch {
            aiCore.events()
                .filter { it.sessionId == sessionId && it.type in OVERVIEW_REQUERY_EVENT_TYPES }
                .conflate()
                .debounce(250L)
                .collect { signals.send(OverviewColdDataSignal.Requery) }
        }
        while (true) {
            when (val signal = signals.receive()) {
                is OverviewColdDataSignal.Snapshot -> {
                    latest = signal.snapshot
                    // 门禁 1/2：首帧（-1 哨兵）或消息数变化（新消息落库）才重查
                    if (signal.snapshot.messages.size != lastMessageCount) {
                        lastMessageCount = signal.snapshot.messages.size
                        refetchColdData()
                    }
                    channel.send(projectArSessionOverview(signal.snapshot, cachedRaw, cachedBgTasks))
                }
                is OverviewColdDataSignal.Requery -> {
                    // 门禁 3：相关事件（可能尚无新快照）→ 按最新快照重查冷数据并补发一帧
                    latest?.let { snapshot ->
                        refetchColdData()
                        channel.send(projectArSessionOverview(snapshot, cachedRaw, cachedBgTasks))
                    }
                }
                is OverviewColdDataSignal.Done -> break
            }
        }
    }

    /**
     * 手动压缩：直通 [AiCore.compressHistory]；跳过原因经 STATUS{scope=compaction, code=SKIPPED,
     * reason=low_tokens|too_few} 事件通知（core 无显式返回值），适配层监听事件流收敛
     * [ArCompactionOutcome]。压缩真正执行时 core 另发 STATUS{code=RUNNING→IDLE}。
     */
    suspend fun compressHistory(conversationId: String): Result<ArCompactionOutcome> = coroutineScope {
        // 先挂事件监听再触发压缩：跳过事件在 compress 判定前同步发射，都能捕获
        var skipReason: String? = null
        val eventJob = launch {
            aiCore.events().collect { event: CoreEvent ->
                if (event.sessionId == conversationId &&
                    event.type == CoreEventType.STATUS &&
                    event.payload["scope"] == "compaction" &&
                    event.payload["code"] == "SKIPPED"
                ) {
                    skipReason = event.payload["reason"]
                }
            }
        }
        val result = aiCore.compressHistory(conversationId)
        if (result.isFailure) return@coroutineScope result.map { ArCompactionOutcome.COMPACTED }
        // 等一小段窗口收 SKIPPED 事件（压缩真正执行时无 SKIPPED，超时即按 COMPACTED 收敛）
        withTimeoutOrNull(500L) {
            while (skipReason == null) delay(50L)
        }
        eventJob.cancel()
        Result.success(
            when (skipReason) {
                "low_tokens" -> ArCompactionOutcome.SKIPPED_LOW_TOKENS
                "too_few" -> ArCompactionOutcome.SKIPPED_TOO_FEW
                else -> ArCompactionOutcome.COMPACTED
            },
        )
    }
}

/** 概览冷数据重查门禁事件集：消息/工具终态 + 后台任务生命周期（core BACKGROUND_TASK_* 镜像）。 */
private val OVERVIEW_REQUERY_EVENT_TYPES: Set<CoreEventType> = setOf(
    CoreEventType.MESSAGE_COMPLETED,
    CoreEventType.MESSAGE_ERROR,
    CoreEventType.TOOL_CALLED,
    CoreEventType.TOOL_RESULT,
    CoreEventType.BACKGROUND_TASK_STARTED,
    CoreEventType.BACKGROUND_TASK_COMPLETED,
    CoreEventType.BACKGROUND_TASK_ERROR,
    CoreEventType.BACKGROUND_TASK_STOPPED,
)

/** [ArCoreSessionRepository.observeSessionOverview] 冷数据重查信号：快照推进 / 事件触发重查 / 会话终止。 */
private sealed class OverviewColdDataSignal {
    data class Snapshot(val snapshot: ConversationSnapshot) : OverviewColdDataSignal()
    object Requery : OverviewColdDataSignal()
    object Done : OverviewColdDataSignal()
}
