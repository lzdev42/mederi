package xyz.mederi.ui.aeroui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_plan_detail_load_failed
import mederi.app.shared.generated.resources.ar_plan_detail_status_completed
import mederi.app.shared.generated.resources.ar_plan_detail_status_failed
import mederi.app.shared.generated.resources.ar_plan_detail_status_in_progress
import mederi.app.shared.generated.resources.ar_plan_detail_status_pending
import mederi.app.shared.generated.resources.ar_plan_detail_summary
import mederi.app.shared.generated.resources.ar_project_center_revision_title
import mederi.app.shared.generated.resources.ar_task_drawer_plan_message
import mederi.app.shared.generated.resources.ar_task_drawer_reject_reason_required
import mederi.app.shared.generated.resources.settings_agents_load_failed
import mederi.app.shared.generated.resources.settings_agents_save_failed
import mederi.app.shared.generated.resources.ar_error_send_failed
import org.jetbrains.compose.resources.getString
import xyz.mederi.core.contract.dto.ChatPromptInput
import xyz.mederi.core.contract.dto.CreateProjectInput
import xyz.mederi.core.contract.dto.FileAttachment
import xyz.mederi.core.contract.dto.UpdateConversationSettingsInput
import xyz.mederi.core.contract.models.ArchiveWorkspaceInput
import xyz.mederi.core.contract.models.CreateWorkspaceBranchInput
import xyz.mederi.core.contract.models.HandoffInput
import xyz.mederi.core.contract.models.HandoffPreview
import xyz.mederi.core.contract.models.HandoffPreviewInput
import xyz.mederi.core.contract.models.ImageAttachment
import xyz.mederi.core.contract.models.ModelOption
import xyz.mederi.core.contract.models.PastedTextAttachment
import xyz.mederi.core.contract.models.PlatformScript
import xyz.mederi.core.contract.models.ProviderConfig
import xyz.mederi.core.contract.models.ReasoningMenu
import xyz.mederi.core.contract.models.RecoveryStrategy
import xyz.mederi.core.contract.models.RestoreWorkspaceInput
import xyz.mederi.core.contract.models.ProjectPlanItem
import xyz.mederi.core.contract.models.ProjectDocCenterItem
import xyz.mederi.core.contract.models.ProjectDocCenterDoc
import xyz.mederi.core.contract.models.SandboxSettings
import xyz.mederi.core.contract.models.UpdateSubagentGlobalSettingsInput
import xyz.mederi.core.contract.models.WorkspaceActionInput
import xyz.mederi.core.contract.models.WorkspaceKind
import xyz.mederi.core.contract.models.WorkspaceOperationKind
import xyz.mederi.core.contract.models.WorkspaceOperationState
import xyz.mederi.core.contract.models.WorkspaceRecoveryInput
import xyz.mederi.currentTimeMillis
import xyz.mederi.ui.aeroui.ArAgentJob
import xyz.mederi.ui.aeroui.ArAppMode
import xyz.mederi.ui.aeroui.ArDocumentItem
import xyz.mederi.ui.aeroui.ArMcpEditDraft
import xyz.mederi.ui.aeroui.ArMcpItem
import xyz.mederi.ui.aeroui.ArMessageItem
import xyz.mederi.ui.aeroui.ArRequirementItem
import xyz.mederi.ui.aeroui.ArScreenRoute
import xyz.mederi.ui.aeroui.ArSessionItem
import xyz.mederi.ui.aeroui.ArSessionType
import xyz.mederi.ui.aeroui.ArSkillItem
import xyz.mederi.ui.aeroui.ArUserImageAttachment
import xyz.mederi.ui.aeroui.ArWorkspaceItem
import xyz.mederi.ui.aeroui.components.ArConversationFeedback
import xyz.mederi.ui.aeroui.data.ArAssistantMemory
import xyz.mederi.ui.aeroui.data.ArAssistantPersona
import xyz.mederi.ui.aeroui.data.ArAssistantTask
import xyz.mederi.ui.aeroui.data.ArCompactionOutcome
import xyz.mederi.ui.aeroui.data.ArCredentialItem
import xyz.mederi.ui.aeroui.data.ArCredentialSite
import xyz.mederi.ui.aeroui.data.ArDockSnapshot
import xyz.mederi.ui.aeroui.data.ArRepository
import xyz.mederi.ui.aeroui.data.ArRuntimeEnvironmentState
import xyz.mederi.ui.aeroui.data.ArSessionOverviewSnapshot
import xyz.mederi.ui.aeroui.data.ArSidebarCollapsed
import xyz.mederi.ui.aeroui.data.projectArSubagentTimeline
import xyz.mederi.ui.aeroui.interaction.ArConversationRun
import xyz.mederi.ui.aeroui.interaction.ArInteractionKey
import xyz.mederi.ui.aeroui.interaction.ArQuestionFailureOutcome
import xyz.mederi.ui.aeroui.interaction.ArQuestionFailureTriage
import xyz.mederi.ui.aeroui.mvi.ArSessionRun
import xyz.mederi.ui.aeroui.mvi.ArSessionAgentDialogState
import xyz.mederi.ui.aeroui.mvi.ArSessionComposerSettings
import xyz.mederi.ui.aeroui.mvi.ArSessionTimeline
import xyz.mederi.ui.aeroui.mvi.ArWorktreeHandoffState
import xyz.mederi.ui.aeroui.mvi.ArReaderRequest
import xyz.mederi.ui.aeroui.mvi.ArReviewDecision
import xyz.mederi.ui.aeroui.mvi.ArWorktreeStatusView
import xyz.mederi.ui.aeroui.mvi.ArWorktreeTab
import xyz.mederi.ui.aeroui.mvi.ArWorktreeUiState
import xyz.mederi.ui.aeroui.mvi.UiMessage
import xyz.mederi.ui.aeroui.mvi.ArSubagentPanel
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceEffect
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceReducer
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceUiState
import xyz.mederi.ui.aeroui.mvi.resolveArApiKeyName
import xyz.mederi.ui.aeroui.mvi.resolveArApiKeySelection
import xyz.mederi.ui.aeroui.mvi.resolveArEffectiveModel
import xyz.mederi.ui.aeroui.mvi.resolveArModelOption
import xyz.mederi.ui.aeroui.mvi.resolveArReasoningMenus
import xyz.mederi.ui.aeroui.navigation.ArBoardKey
import xyz.mederi.ui.aeroui.navigation.ArDiagnosticOverlayKey
import xyz.mederi.ui.aeroui.navigation.ArDocDrawerOverlayKey
import xyz.mederi.ui.aeroui.navigation.ArHomeKey
import xyz.mederi.ui.aeroui.navigation.ArNavKey
import xyz.mederi.ui.aeroui.navigation.ArOverlayKey
import xyz.mederi.ui.aeroui.navigation.ArReaderOverlayKey
import xyz.mederi.ui.aeroui.navigation.ArRequirementDetailOverlayKey
import xyz.mederi.ui.aeroui.navigation.ArSettingsOverlayKey
import xyz.mederi.ui.aeroui.navigation.ArWorkspaceKey
import xyz.mederi.ui.aeroui.mvi.settledOptimisticIds
import xyz.mederi.ui.aeroui.projectArConversationTimeline
import xyz.mederi.ui.aeroui.settings.ArSettingsCommand
import xyz.mederi.ui.aeroui.settings.ArSettingsData
import xyz.mederi.ui.aeroui.settings.ArSettingsTab
import xyz.mederi.ui.aeroui.settings.toArSandbox
import xyz.mederi.ui.aeroui.settings.toCoreAgentOption
import xyz.mederi.ui.aeroui.settings.toExecutionPermissionMode
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.tools.ArDockFile
import xyz.mederi.ui.aeroui.workspace.arWorktreeStateView
import xyz.mederi.ui.aeroui.workspace.isTerminal
import xyz.mederi.util.PromptComposer
import xyz.mederi.util.TimeFormatter
import kotlin.concurrent.Volatile
import kotlin.time.Instant
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * Aero UI 核心工作台 ViewModel
 *
 * 严格遵循 MVI 单向数据流：
 * 1. 上游 Repository 流经切片去重与 [combine] 纯响应式派生 [uiState]（[stateIn]）；
 * 2. 唯一意图分发入口 [processIntent]：纯状态转换委托 [ArWorkspaceReducer]，
 *    含 Repository 副作用的 Intent 按领域拆分并在 viewModelScope 中处理；
 * 3. 依赖契约 [ArRepository]，由调用方注入真仓储（[xyz.mederi.ui.aeroui.data.ArCoreRepository]）。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ArWorkspaceViewModel(
    private val repository: ArRepository,
    /** 发送成功后等待 core run 快照确认的最长时间；超时无条件撤 isSending（测试可注入短超时）。 */
    private val runConfirmationTimeoutMs: Long = 10_000L,
) : ViewModel() {

    // 实现中: 项目列表（ArUI Fake 退役，待接真）——空占位不触发 core 调用，待真项目流回填
    private val placeholderWorkspace = ArWorkspaceItem(id = "", name = "", path = "")

    private val initialState = ArWorkspaceUiState(
        currentWorkspace = placeholderWorkspace,
        currentSession = null,
        activeRoute = ArScreenRoute.HOME,
        themeMode = ArThemeMode.DARK,
        appMode = ArAppMode.CHAT,
        sessionListMode = ArAppMode.CHAT,
        currentBranch = placeholderWorkspace.branch,
        currentSandbox = placeholderWorkspace.sandboxMode,
        currentPlanApproval = placeholderWorkspace.planApprovalMode,
        currentModel = placeholderWorkspace.model,
        currentReasoning = placeholderWorkspace.reasoning,
        // overviewExpandedRow 取状态类默认（"context"）：子 Agent 行默认折叠，不再由初值顶开
    )

    private val _localState = MutableStateFlow(initialState)

    /**
     * Nav3 导航栈单一真理源：主屏平级切换（整栈替换）；批次 2 起覆盖层以 [主屏key, 覆盖层key...]
     * 形态追加在栈尾，仅承载覆盖层开闭顺序，不参与路由投影。
     * UiState.activeRoute 只由 navigateToScreen 同步投影（覆盖层开闭不触碰），消费方签名不变。
     */
    private val navBackStack = MutableStateFlow<List<ArNavKey>>(listOf(ArHomeKey))

    /** 供 ArNavHost 订阅渲染；NavDisplay 不持有/修改导航状态。 */
    val arBackStack: StateFlow<List<ArNavKey>> = navBackStack.asStateFlow()

    /** 唯一导航出口：主屏平级切换（幂等，目标已是栈尾则 no-op）。 */
    private fun navigateToScreen(key: ArNavKey) {
        if (navBackStack.value.lastOrNull() == key) return
        navBackStack.value = listOf(key)
        // 同步投影：与写栈在同一调用帧完成，避免 docCenterItemsFlow 捕获「栈已切、投影未跟上」中间帧。
        val route = routeFromNavKey(key)
        _localState.update { local ->
            if (local.activeRoute == route) local else local.copy(activeRoute = route)
        }
    }

    private fun ArScreenRoute.toNavKey(): ArNavKey = when (this) {
        ArScreenRoute.HOME, ArScreenRoute.WELCOME -> ArHomeKey
        ArScreenRoute.WORKSPACE -> ArWorkspaceKey
        ArScreenRoute.BOARD -> ArBoardKey
    }

    private fun routeFromNavKey(key: ArNavKey): ArScreenRoute = when (key) {
        ArHomeKey -> ArScreenRoute.HOME
        ArWorkspaceKey -> ArScreenRoute.WORKSPACE
        ArBoardKey -> ArScreenRoute.BOARD
        // 覆盖层不改变路由。投影只在 navigateToScreen 中以主屏 key 调用，此分支仅为 when 穷尽。
        is ArOverlayKey -> ArScreenRoute.HOME
    }

    /**
     * 覆盖层打开：把对应 key 追加到主屏 key 之上（不替换栈底，不改 activeRoute）。
     *
     * 关键：绝不在这里投影路由——docCenterItemsFlow 依赖 activeRoute，若被覆盖层污染，
     * BOARD 开 Reader 后会立刻停止拉文档中心数据。栈尾已是同一 key 时幂等（RetryReader/
     * 二次点击不重复压栈）。覆盖层字段的真实写入仍在 Reducer 的 Open 分支，此处只动栈。
     */
    private fun openOverlay(key: ArOverlayKey) {
        val stack = navBackStack.value
        if (stack.lastOrNull() == key) return
        navBackStack.value = stack + key
    }

    /**
     * 覆盖层关闭：弹掉栈尾覆盖层 key，并只清该 key 对应的 UiState 字段（照抄 Reducer 各 Close 分支）。
     *
     * 显式 Close Intent 下 Reducer 已先清一次字段，这里再清是幂等的；系统返回没有 Close Intent，
     * 字段清理完全依赖本出口。非覆盖层栈尾（主屏）时 no-op——主屏平级切换无栈可弹。
     *
     * 现状覆盖层字段可并存（ArMainScreen 各 `?.let {}` 独立渲染、Open 分支互不清字段），
     * 因此栈允许多层 [主屏, reader...]，关闭只作用于栈顶，不误清并存的下层覆盖层。
     */
    private fun closeOverlay() {
        val stack = navBackStack.value
        val tail = stack.lastOrNull() as? ArOverlayKey ?: return
        navBackStack.value = stack.dropLast(1)
        _localState.update { local ->
            when (tail) {
                ArReaderOverlayKey -> local.copy(reader = null)
                ArDocDrawerOverlayKey -> local.copy(activeDocDrawer = null)
                ArSettingsOverlayKey -> local.copy(
                    settingsTab = null,
                    settingsProviderId = null,
                    settingsSandboxProjectId = null,
                    settingsSaveFailed = false,
                )
                ArDiagnosticOverlayKey -> local.copy(openDiagnostic = null)
                ArRequirementDetailOverlayKey -> local.copy(
                    activeRequirementDrawer = null,
                    activeRequirementDetail = null,
                    activeRequirementPlansForId = null,
                    activeRequirementPlans = emptyList(),
                )
                else -> local // 已退役的计划详情弹窗键，残留栈顶不再清字段
            }
        }
    }

    /** NavDisplay onBack 接线：只有栈顶是覆盖层时才收口，主屏时 no-op（不额外弹主屏栈）。 */
    fun onSystemBack() = closeOverlay()

    /**
     * 覆盖层 Open/Close Intent 的栈副作用（VM 分发处，Reducer 保持纯函数）。
     * OpenPlanDocument / OpenPlanDetail / BoardPaneOpenDoc / RetryReader 都会递归翻译成
     * OpenReader，故统一在 OpenReader 分支压 reader key，一处覆盖所有阅读入口。
     */
    private fun syncOverlayStack(intent: ArWorkspaceIntent) {
        when (intent) {
            is ArWorkspaceIntent.OpenReader -> openOverlay(ArReaderOverlayKey)
            ArWorkspaceIntent.CloseReader -> closeOverlay()
            is ArWorkspaceIntent.OpenDocDetail -> openOverlay(ArDocDrawerOverlayKey)
            ArWorkspaceIntent.CloseDocDetail -> closeOverlay()
            is ArWorkspaceIntent.OpenSettings -> openOverlay(ArSettingsOverlayKey)
            ArWorkspaceIntent.CloseSettings -> closeOverlay()
            is ArWorkspaceIntent.ShowConversationDiagnostic -> openOverlay(ArDiagnosticOverlayKey)
            ArWorkspaceIntent.CloseConversationDiagnostic -> closeOverlay()
            is ArWorkspaceIntent.OpenRequirementDetail -> openOverlay(ArRequirementDetailOverlayKey)
            ArWorkspaceIntent.CloseRequirementDetail -> closeOverlay()
            else -> Unit
        }
    }

    private val workspaceIdFlow = _localState
        .map { it.currentWorkspace.id }
        .distinctUntilChanged()

    private val selectedSessionIdFlow = _localState
        .map { it.currentSession?.id }
        .distinctUntilChanged()

    private val workspaceSliceFlow = combine(
        repository.observeWorkspaces().guardedRead().distinctUntilChanged(),
        workspaceIdFlow.flatMapLatest { repository.observeWorkSessions(it).guardedRead() }.distinctUntilChanged(),
        repository.observeAssistantSessions().guardedRead().distinctUntilChanged(),
        // 空 ID 守卫（同 projectPlansFlow 口径）：占位工作区（id="")不发无效请求——
        // 遥控端冷启动时 REST 会 404 且 guardedRead 无限退避重试，把整个 workspaceSliceFlow
        // 冻结在 combine 等待中（uiState 停在初始值 → UI 渲染但所有交互失效）
        workspaceIdFlow.flatMapLatest { id ->
            if (id.isBlank()) flowOf(emptyList()) else repository.observeRequirements(id).guardedRead()
        }.distinctUntilChanged(),
        // 实现中: 文档中心（ArUI Fake 退役，待接真）
        workspaceIdFlow.flatMapLatest { flowOf(emptyList<ArDocumentItem>()) }.distinctUntilChanged(),
    ) { workspaces, workSessions, assistantSessions, requirements, documents ->
        WorkspaceSlice(workspaces, workSessions, assistantSessions, requirements, documents)
    }

    // 子代理面板数据切片流：(当前会话, 打开中 agentId) 双键驱动 observeSubagent（切会话/关闭即切流清空）；
    // 投影在 Default 线程执行（与 timeline 流同口径），distinctUntilChanged 去重防重复投影重组
    private val subagentPanelFlow: Flow<ArSubagentPanel?> =
        combine(selectedSessionIdFlow, _localState.map { it.subagentPanelAgentId }.distinctUntilChanged()) { sid, aid -> sid to aid }
            .flatMapLatest { (sessionId, agentId) ->
                if (sessionId == null || agentId == null) flowOf(null)
                else repository.observeSubagent(sessionId, agentId).guardedRead()
                    .map { sub -> sub?.let { ArSubagentPanel(sessionId, agentId, it, projectArSubagentTimeline(it)) } }
            }
            .flowOn(Dispatchers.Default)
            .distinctUntilChanged()

    private val sessionSliceFlow = combine(
        // 实现中: dock 域（ArUI Fake 退役，待接真）
        workspaceIdFlow.flatMapLatest { id -> flowOf(id to ArDockSnapshot()) }.distinctUntilChanged(),
        selectedSessionIdFlow.flatMapLatest { id ->
            if (id == null) flowOf(emptyList()) else repository.observeAgentJobs(id).guardedRead()
        }.distinctUntilChanged(),
        selectedSessionIdFlow.flatMapLatest { id ->
            if (id == null) flowOf(null)
            else repository.observeMessages(id).guardedRead()
                .map(::projectArConversationTimeline)
                .flowOn(Dispatchers.Default)
                .map { ArSessionTimeline(id, it) }
        }.distinctUntilChanged(),
        selectedSessionIdFlow.flatMapLatest { id ->
            if (id == null) flowOf(null)
            else repository.observeConversationRun(id).guardedRead().map { ArSessionRun(id, it) }
        }.distinctUntilChanged(),
        // 第 5 路与 subagentPanelFlow 二段 combine（combine 五路上限内并入面板切片）
        combine(repository.observeSettings().guardedRead().distinctUntilChanged(), subagentPanelFlow) { settings, panel ->
            settings to panel
        },
    ) { dockPair, agentJobs, timeline, run, settingsPanel ->
        SessionSlice(dockPair, agentJobs, timeline, run, settingsPanel.first, settingsPanel.second)
    }

    private val overviewSliceFlow = combine(
        selectedSessionIdFlow.flatMapLatest { id ->
            if (id == null) flowOf(ArSessionOverviewSnapshot())
            else repository.observeSessionOverview(id).guardedRead()
        }.distinctUntilChanged(),
        repository.observeCompactionThresholdPercent().guardedRead().distinctUntilChanged(),
        workspaceIdFlow.flatMapLatest { id ->
            repository.observeMcpServers(id.takeIf { it.isNotBlank() }).guardedRead().distinctUntilChanged()
        }.distinctUntilChanged(),
        repository.observeSkills().guardedRead().distinctUntilChanged(),
    ) { overview, thresholdPercent, mcps, skills ->
        OverviewSlice(overview, thresholdPercent, mcps, skills)
    }

    private val environmentSliceFlow = combine(
        // 实现中: 运行时工具链（ArUI Fake 退役，待接真）
        flowOf(ArRuntimeEnvironmentState()),
        // 工作目录真值经契约 Flow 回流；"-" 仅在首值到达前作为缺数据占位，-core 未设置时同理保持诚实空态
        repository.observeWorkingDirectory().guardedRead().distinctUntilChanged().map { it ?: "-" },
    ) { runtime, workingDir ->
        EnvironmentSlice(runtime, workingDir)
    }

    private val assistantSliceFlow = combine(
        // 实现中: 助理任务/身份/密码域（ArUI Fake 退役，待接真）
        flowOf(emptyList<ArAssistantTask>()),
        flowOf(ArAssistantPersona("", "")),
        flowOf(emptyList<ArAssistantMemory>()),
        flowOf(emptyList<ArCredentialSite>()),
        flowOf(emptyList<ArCredentialItem>()),
    ) { tasks, persona, memories, sites, credentials ->
        AssistantSlice(tasks, persona, memories, sites, credentials)
    }

    /** 跨项目全量工作会话流（左栏手风琴工作模式数据源；按 updatedAt 倒序，条目携带 projectName） */
    private val recentSessionsFlow: Flow<List<ArSessionItem>> =
        repository.observeAllWorkSessions().guardedRead().distinctUntilChanged()

    /** 上次打开项目：Eagerly 共享设备级偏好流（启动「恢复上次工作区」用；null = 无记录） */
    private val lastProjectIdFlow: StateFlow<String?> =
        repository.observeLastProjectId().guardedRead().stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /**
     * 计划流的有效 projectId：与 uiState 的工作区同步同口径（本地显式选择 > 上次打开项目 > 列表首项），
     * 避免冷启动 "@/local" 占位 ID 或进入页面时项目面板计划区停留在空态。
     */
    private val effectiveWorkspaceIdFlow: Flow<String> = combine(
        workspaceIdFlow,
        workspaceSliceFlow.map { it.workspaces },
    ) { localId, workspaces ->
        workspaces.firstOrNull { it.id == localId }?.id
            ?: workspaces.firstOrNull { it.id == lastProjectIdFlow.value }?.id
            ?: workspaces.firstOrNull()?.id
            ?: localId
    }.distinctUntilChanged()

    /**
     * 当前项目计划：按有效 projectId 拉取（冷流），异常由 guardedRead 上浮并重订阅；空 ID 不发无效请求。
     * 一次性冷流首读失败时 guardedRead 不会发值，故 onStart 先给 combine 一份「尚未取到」的空态，
     * 避免整页 uiState 首帧被单域读取阻塞；失败仍走 Toast + 退避重订阅，成功后真实值替换。
     */
    private val projectPlansFlow: Flow<List<ProjectPlanItem>> =
        effectiveWorkspaceIdFlow.flatMapLatest { id ->
            if (id.isBlank()) flowOf(emptyList()) else repository.observeProjectPlans(id).guardedRead()
        }.distinctUntilChanged().onStart { emit(emptyList()) }

    /** 标记已读后触发文档中心重订阅，让未读点即时收敛；extraBufferCapacity 防止快速连点丢刷新信号。 */
    private val docCenterRefresh = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /**
     * 文档中心流：activeRoute == BOARD（项目中心第四栏）或 WORKSPACE（左栏概览「最近文档」）
     * 且项目 ID 非空时订阅（切出两页即停止拉取）。空 ID 守卫与 requirements / plans 同口径；
     * 读取异常统一走 guardedRead（Toast + 退避重订阅）。
     * docCenterRefresh 任一发射触发同项目重新订阅（标记已读后刷新未读态）。
     */
    private val docCenterItemsFlow: Flow<List<ProjectDocCenterItem>> = combine(
        _localState.map { it.activeRoute }.distinctUntilChanged(),
        workspaceIdFlow,
        // 计数化刷新信号：发射即改变 key，避免被下方 distinctUntilChanged 吞掉导致标记已读后不重订阅。
        docCenterRefresh.onStart { emit(Unit) }.scan(0) { count, _ -> count + 1 },
    ) { route, id, refreshCount -> Triple(route, id, refreshCount) }
        .distinctUntilChanged()
        .flatMapLatest { (route, id, _) ->
            if ((route != ArScreenRoute.BOARD && route != ArScreenRoute.WORKSPACE) || id.isBlank()) {
                flowOf(emptyList())
            } else repository.observeProjectDocCenter(id).guardedRead()
        }
        .distinctUntilChanged()
        .onStart { emit(emptyList()) }

    // combine 最多支持 5 路 Flow：五个领域切片先收敛为单一 Bundle 流，跨项目会话流再二段 combine 并入
    // （避免五路 combine 上限），最后与 _localState 双路 combine
    private val slicesFlow = combine(
        workspaceSliceFlow,
        sessionSliceFlow,
        overviewSliceFlow,
        environmentSliceFlow,
        assistantSliceFlow,
    ) { ws, sess, ov, env, assistant ->
        SlicesBundle(ws, sess, ov, env, assistant, emptyList())
    }
        .combine(recentSessionsFlow) { bundle, allWorkSessions ->
            bundle.copy(allWorkSessions = allWorkSessions)
        }
        .combine(projectPlansFlow) { bundle, projectPlans ->
            bundle.copy(projectPlans = projectPlans)
        }
        .combine(docCenterItemsFlow) { bundle, docCenterItems ->
            bundle.copy(docCenterItems = docCenterItems)
        }

    /** combine 派生的完整状态；由 [uiState] 的收集器持续同步到公开 StateFlow。 */
    private val combinedUiState: StateFlow<ArWorkspaceUiState> = combine(
        _localState,
        slicesFlow,
    ) { local, slices ->
        val ws = slices.ws
        val sess = slices.sess
        val ov = slices.ov
        val env = slices.env
        val assistant = slices.assistant
        // 工作区恢复优先级：当前 ID 精确匹配 > 持久化 lastProjectId（恢复上次工作区）> 列表首项兜底
        val syncedWorkspace = ws.workspaces.firstOrNull { it.id == local.currentWorkspace.id }
            ?: ws.workspaces.firstOrNull { it.id == lastProjectIdFlow.value }
            ?: ws.workspaces.firstOrNull()
            ?: local.currentWorkspace
        val allSessions = ws.workSessions + ws.assistantSessions
        val syncedSession = local.currentSession?.let { cur ->
            allSessions.firstOrNull { it.id == cur.id } ?: cur
        }
        val activeSessionId = syncedSession?.id
        val activeTimeline = sess.timeline?.takeIf { it.sessionId == activeSessionId }
        // 发送在途 / 本地发送失败反馈并入 run（_localState 本地态 + core 快照态的并集）：
        // isSending 覆盖「已提交、turn 未开始」空窗（驱动会话流尾「工作中」）；
        // core feedback 优先，本地发送失败条仅在 core 无 feedback 时补位
        val activeRun = activeSessionId?.let { sid ->
            val base = sess.run?.takeIf { it.sessionId == sid }
            val merged = (base?.run ?: ArConversationRun()).copy(
                isSending = sid in local.sendingSessionIds,
                feedback = base?.run?.feedback ?: local.localSendFeedbacks[sid],
            )
            if (base != null || merged.isSending || merged.feedback != null) {
                ArSessionRun(sid, merged)
            } else null
        }
        val activeDock = local.dock.let { dock ->
            if (sess.dockPair.first != syncedWorkspace.id) {
                dock
            } else {
                // 上游 dock snapshot 只补位：真 diff 文件（DockFilesReceived 注入，before 非空）优先留存，
                // 其余按上游后续流刷新——OpenDockDiff 拉到的真数据不被 dock 空态流刷掉
                val realFiles = dock.snapshot.files.filter { it.before != null }
                if (realFiles.isEmpty()) {
                    dock.copy(snapshot = sess.dockPair.second)
                } else {
                    val realPaths = realFiles.map { it.path }.toSet()
                    dock.copy(
                        snapshot = sess.dockPair.second.copy(
                            files = sess.dockPair.second.files.filter { it.path !in realPaths } + realFiles,
                        ),
                    )
                }
            }
        }
        // 标签与切模型联动 / hydrate 同源（resolveArApiKeySelection）：解析不到 key → 空串，显示层回落「默认密钥」
        val effectiveModel = resolveArEffectiveModel(local.currentModel, sess.settings.providers)
        val resolvedApiKeyLabel = resolveArApiKeySelection(
            modelIdOrName = effectiveModel,
            providers = sess.settings.providers,
            remembered = local.selectedApiKeyIds,
            persistedKey = local.currentApiKeyId,
        )?.let { keyId -> resolveArApiKeyName(keyId, sess.settings.providers) } ?: ""
        // 归档会话不进普通列表；置顶会话在同组内排最前（按 updatedAt 倒序）
        val visibleSessions = ws.workSessions
            .filter { it.archivedAt == null }
            .sortedWith(compareByDescending<ArSessionItem> { it.pinned }.thenByDescending { it.updatedAtMillis })
        val visibleAllSessions = slices.allWorkSessions
            .filter { it.archivedAt == null }
            .sortedWith(compareByDescending<ArSessionItem> { it.pinned }.thenByDescending { it.updatedAtMillis })

        local.copy(
            // 归档列表与 visibleSessions 同源（projects 流投影），同帧派生：启动即有数据，无需手动刷新
            worktree = local.worktree.copy(
                archivedSessions = ws.workSessions
                    .filter { it.archivedAt != null }
                    .sortedByDescending { it.updatedAtMillis },
            ),
            currentModel = effectiveModel,
            currentWorkspace = syncedWorkspace,
            currentBranch = syncedWorkspace.branch,
            currentSession = syncedSession,
            workspaces = ws.workspaces,
            sessions = visibleSessions,
            assistantSessions = ws.assistantSessions,
            allWorkSessions = visibleAllSessions,
            requirements = ws.requirements,
            docCenterItems = slices.docCenterItems,
            projectPlans = slices.projectPlans,
            // 打开中的需求抽屉与上游 requirements 流保持同源：状态变更即时反映到抽屉
            activeRequirementDrawer = local.activeRequirementDrawer?.let { drawer ->
                ws.requirements.firstOrNull { it.id == drawer.id }
            } ?: local.activeRequirementDrawer,
            // 打开中的文档抽屉与上游 documents 流保持同源：修订保存成功后正文 / 版本推进即时反映到抽屉
            activeDocDrawer = local.activeDocDrawer?.let { drawer ->
                ws.documents.firstOrNull { it.id == drawer.id }
            } ?: local.activeDocDrawer,
            documents = ws.documents,
            dock = activeDock,
            agentJobs = sess.agentJobs,
            sessionTimeline = activeTimeline,
            sessionRun = activeRun,
            settingsData = sess.settings,
            // 子代理面板切片：(sessionId, agentId) 双匹配本地打开态才展示，防切会话/换开时的陈旧切片闪现
            subagentPanel = sess.subagentPanel?.takeIf { it.sessionId == activeSessionId && it.agentId == local.subagentPanelAgentId },
            themeMode = sess.settings.theme,
            // 模型图片能力派生（唯一真理源）：随 currentModel + providers 收敛，未匹配/空回落 true
            modelSupportsImages = resolveArModelOption(effectiveModel, sess.settings.providers)?.supportsImages ?: true,
            currentSandbox = sess.settings.sandboxes[syncedWorkspace.id]?.mode?.toArSandbox()
                ?: local.currentSandbox,
            assistantSandbox = sess.settings.sandboxes["assistant"]?.mode?.toArSandbox()
                ?: local.assistantSandbox,
            currentApiKey = resolvedApiKeyLabel,
            settingsProviderId = local.settingsProviderId?.takeIf { id ->
                sess.settings.providers.any { it.id == id }
            },
            openDiagnostic = local.openDiagnostic?.takeIf {
                it.conversationId == activeRun?.sessionId && it.requestId == activeRun.run.feedback?.id
            },
            usedTokens = ov.overview.usedTokens,
            // maxTokens 派生自当前模型 contextWindow（core 概览快照恒 0，不可用）；未匹配回落 0（面板显示现状）
            maxTokens = resolveArModelOption(effectiveModel, sess.settings.providers)?.contextWindow?.toLong() ?: 0L,
            thresholdPercent = ov.thresholdPercent,
            requestCount = ov.overview.requestCount,
            cacheHitPercent = ov.overview.cacheHitPercent,
            inputTokensSummary = ov.overview.inputTokensSummary,
            cacheHitSummary = ov.overview.cacheHitSummary,
            outputTokensSummary = ov.overview.outputTokensSummary,
            bgTasks = ov.overview.bgTasks,
            plans = ov.overview.plans,
            todos = ov.overview.todos,
            rawMessages = ov.overview.rawMessages,
            mcps = ov.mcps,
            skills = ov.skills,
            runtimeTools = env.runtime.tools,
            installStage = env.runtime.installStage,
            terminalLogs = env.runtime.terminalLogs,
            isInstallingTools = env.runtime.isInstalling,
            workingDirectory = env.workingDirectory,
            assistantTasks = assistant.tasks,
            assistantPersona = assistant.persona,
            assistantMemories = assistant.memories,
            assistantCredentialSites = assistant.sites,
            assistantCredentials = assistant.credentials,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = initialState,
    )

    private val _uiState = MutableStateFlow(initialState)
    val uiState: StateFlow<ArWorkspaceUiState> = _uiState.asStateFlow()

    private val _effects = Channel<ArWorkspaceEffect>(Channel.BUFFERED)
    val effects: Flow<ArWorkspaceEffect> = _effects.receiveAsFlow()

    /** 统一阅读外壳当前读取 Job：重开 / 重试 / 关闭取消在飞请求，防旧结果覆盖新请求。 */
    private var readerJob: Job? = null
    /** 文档 reader 当前读取 Job：重开/切卡取消在飞请求，防旧结果覆盖新卡。 */
    private var documentReaderJob: Job? = null
    private var draftPersistJob: Job? = null

    /** 工作区异步请求的代次：每次发起请求 / 关抽屉 / 切会话 / 切项目自增，回调写状态前比对，不一致丢弃。 */
    private var worktreeGeneration = 0
    /** 工作区操作轮询 Job */
    private var worktreePollJob: Job? = null
    /** 工作区操作日志增量 Job */
    private var worktreeLogJob: Job? = null
    /** 日志已读偏移 */
    private var worktreeLogOffset = 0L
    /** 写操作在途标记（同步置位，防同一帧重复确认） */
    private var worktreeWriteInFlight = false
    private var worktreeRequestSeq = 0
    private fun nextWorktreeRequestId(): String = "arui-wt-${++worktreeRequestSeq}-${currentTimeMillis()}"

    /**
     * 活跃输入草稿冲刷 provider（ArMainScreen 写入，源头为 ArConversationArea UI 本地输入态）：
     * 返回当前活跃会话输入的 (sessionId, 输入框当前全文)；null = 无活跃会话输入（首页 / 无会话 / 离开屏幕）。
     * 窗口关闭 flush 时经 [flushPendingDraft] 取最新输入做最终写。
     */
    @Volatile
    private var activeDraftProvider: (() -> Pair<String, String>?)? = null

    /** 写入 / 清除活跃输入草稿 provider（ArMainScreen DisposableEffect 注册与清理）。 */
    fun setActiveDraftProvider(provider: (() -> Pair<String, String>?)?) {
        activeDraftProvider = provider
    }

    /**
     * 活跃输入草稿最终写（关窗 flush 入口，ArMainScreen 经 AppState.registerFlushCallback 注册）：
     * 取消在飞 350ms 防抖 Job，取 [activeDraftProvider] 最新非空输入，立即 [persistConversationSettings] 落库。
     * ViewModel.clear() 后安全 no-op（viewModelScope 已取消：不抛、不产生新写入）。
     * 在调用方协程内同步执行（关窗 runBlocking 上下文），保证写入先进 core DB 队列、早于 shutdown drain。
     */
    suspend fun flushPendingDraft() {
        if (!viewModelScope.isActive) return
        draftPersistJob?.cancel()
        val (sessionId, text) = runCatching { activeDraftProvider?.invoke() }.getOrNull() ?: return
        if (sessionId.isEmpty() || text.isEmpty()) return
        _localState.update { local ->
            if (local.sessionDrafts[sessionId] == text) local
            else local.copy(
                sessionDrafts = local.sessionDrafts + (sessionId to text),
                // 关窗冲刷写出的是用户真实未提交草稿（text 非空），释放「已清空」标记
                clearedDrafts = local.clearedDrafts - sessionId,
            )
        }
        persistConversationSettings(sessionId, _localState.value, text)
    }
    /** 助理主聊幂等引导 Job（防重入：在飞时不重复发起 ensureMain；见 [init] 与 [handleAssistantIntent]）。 */
    private var ensureMainChatJob: Job? = null

    init {
        viewModelScope.launch {
            combinedUiState.collect { combined ->
                _uiState.value = combined.copy(
                    worktree = _localState.value.worktree.copy(
                        archivedSessions = combined.worktree.archivedSessions,
                    ),
                )
            }
        }

        // 冷启动工作区同步：_localState 初始为占位 ID（""），而 uiState.currentWorkspace 已按
        // lastProjectId > 列表首项解析出真实工作区；把解析结果回填本地态，令 observeWorkSessions
        // 订阅真实项目流，归档列表与会话列表在启动首帧即有数据（不依赖任何 Intent）。
        viewModelScope.launch {
            combinedUiState.map { it.currentWorkspace }.distinctUntilChanged().collect { workspace ->
                if (_localState.value.currentWorkspace.id.isBlank() && workspace.id.isNotBlank()) {
                    _localState.update { it.copy(currentWorkspace = workspace) }
                }
            }
        }

        // BROWSER_OPENED 事件接线（会话作用域）：仅消费当前会话的 browser 工具打开请求。
        // 每次读取经 guardedRead（Toast + 退避重订阅，收集器不随上游异常死亡）。
        viewModelScope.launch {
            selectedSessionIdFlow.flatMapLatest { sessionId ->
                if (sessionId == null) emptyFlow()
                else repository.observeBrowserOpenRequests(sessionId).guardedRead()
            }.collect { event ->
                val url = event.payload["url"].orEmpty()
                processIntent(ArWorkspaceIntent.BrowserOpenReceived(event.sessionId, url))
            }
        }

        // 助理主聊幂等引导：首个列表无 ASSISTANT_MAIN 项（或列表空）时确保主聊存在。
        // 无主聊时静默保持空列表直至真会话流回流（UI 欢迎模态已解除工作目录强制前置）；
        // 防重入：引导 Job 在飞时不重复发起。
        viewModelScope.launch {
            repository.observeAssistantSessions().guardedRead().collect { sessions ->
                if (sessions.none { it.type == ArSessionType.ASSISTANT_MAIN } &&
                    ensureMainChatJob?.isActive != true
                ) {
                    ensureMainChatJob = viewModelScope.launch {
                        repository.createSession(null, "主要聊天", ArSessionType.ASSISTANT_MAIN)
                    }
                }
            }
        }

        // 旧数据残留提示：桌面宿主一次性探测（经 ArSettingsRepository 透传契约）；遥控端默认 false。
        // 失败保持 false（无提示），不伪造真值；下一 VM 生命周期会重新探测。
        viewModelScope.launch {
            val hint = runCatching { repository.legacyDataDirectoryHint() }
                .onFailure { if (it is CancellationException) throw it else emitErrorToast(it) }
                .getOrElse { false }
            _localState.update { it.copy(legacyDataDirectoryHint = hint) }
        }

        // 两侧手风琴手动收起状态恢复（设备级偏好，跨重启保留；工作台/助理模式/首页共用同一份）
        viewModelScope.launch {
            repository.observeSidebarCollapsed().guardedRead().collect { collapsed ->
                _localState.update {
                    it.copy(isLeftPaneVisible = !collapsed.left, isRightPaneVisible = !collapsed.right)
                }
            }
        }

        // 沙盒读侧回填：切工作区 / 恢复上次工作区（含启动自动同步）时，按需去重拉取该项目的沙盒设置。
        // 成功后写入 settings 层 sandboxes 投影 → observeSettings 重发 → currentSandbox 收敛到 core 真值。
        // 去重键 = 工作区 ID（每工作区每 ViewModel 生命周期只拉一次，避免重复 core 调用）；
        // 仅对真实存在的工作区发起（占位工作区不在 workspaces 列表内，跳过，不触发无意义 core 调用）。
        viewModelScope.launch {
            val fetchedSandboxIds = mutableSetOf<String>()
            uiState.guardedRead()
                .map { it.currentWorkspace.id }
                .distinctUntilChanged()
                .collect { workspaceId ->
                    val workspaces = uiState.value.workspaces
                    if (workspaceId.isNotEmpty() && workspaceId !in fetchedSandboxIds && workspaces.any { it.id == workspaceId }) {
                        fetchedSandboxIds += workspaceId
                        repository.getSandboxSettings(workspaceId)
                    }
                }
        }

        // 乐观气泡对齐：首页首发的用户气泡一旦在 core 快照里出现同一消息 ID，就从本地态撤下。
        // 显示层已按 ID 去重（同一 ID 不会出现两次），这里负责清残留——否则用户回滚掉该消息后，
        // 陈旧本地态会把气泡"复活"成一条 core 并不存在的消息。
        viewModelScope.launch {
            uiState.collect { state ->
                val sessionId = state.currentSession?.id ?: return@collect
                val settled = state.settledOptimisticIds()
                if (settled.isEmpty()) return@collect
                _localState.update { local ->
                    settled.fold(local) { acc, messageId ->
                        ArWorkspaceReducer.reduce(
                            acc,
                            ArWorkspaceIntent.SettleOptimisticUserMessage(sessionId, messageId),
                        )
                    }
                }
            }
        }

        // 启动恢复上次打开的会话 + 之后持久化当前活跃会话（设备级偏好，与 AppState.selectedConversationId 同源）。
        // 关键顺序：恢复尝试（含找不到时清记录）彻底结束前绝不启动持久化收集，
        // 否则初始 HOME / null 会立刻把刚读到的记录抹掉。
        viewModelScope.launch {
            val lastId = runCatching { repository.observeLastSessionId().first() }
                .onFailure { if (it is CancellationException) throw it else emitErrorToast(it) }
                .getOrNull()
            // 已归档会话不自动恢复打开（归档 = 收起）：视为未找到，清记录留在首页
            val found = if (!lastId.isNullOrBlank()) {
                withTimeoutOrNull(5_000L) {
                    uiState.firstOrNull { state ->
                        (state.allWorkSessions.any { it.id == lastId } ||
                            state.assistantSessions.any { it.id == lastId } ||
                            state.sessions.any { it.id == lastId }) &&
                            state.worktree.archivedSessions.none { it.id == lastId }
                    }
                } != null
            } else {
                false
            }
            if (found && !lastId.isNullOrBlank()) {
                processIntent(ArWorkspaceIntent.SelectSession(lastId))
                // 恢复选中要经一轮 combine 才落到 uiState：等它到位再启动下面的持久化收集，
                // 否则收集器首帧仍读到「HOME / 无会话」的旧状态，会把刚恢复的记录抹成 null 再写回来。
                withTimeoutOrNull(5_000L) {
                    uiState.first { it.activeRoute == ArScreenRoute.WORKSPACE && it.currentSession?.id == lastId }
                }
            } else if (!lastId.isNullOrBlank()) {
                // 记录为空或会话已被删：清掉记录，留在首页
                runCatching { repository.setLastSessionId(null) }
                    .onFailure { if (it is CancellationException) throw it else emitErrorToast(it) }
            }
            var lastPersisted: String? = if (found) lastId else null
            uiState.collect { state ->
                val next = if (state.activeRoute == ArScreenRoute.WORKSPACE) state.currentSession?.id else null
                if (next != lastPersisted) {
                    runCatching { repository.setLastSessionId(next) }
                        .onFailure { if (it is CancellationException) throw it else emitErrorToast(it) }
                    lastPersisted = next
                }
            }
        }
    }

    fun processIntent(intent: ArWorkspaceIntent) {
        val snapshot = uiState.value

        // 1) 纯状态转换：委托 Reducer（无副作用）
        _localState.update { local ->
            val merged = local.copy(
                // 工作区回填只做「冷启动占位 ID 修正」与「同项目取新值」两件事，绝不把本地刚切到/刚建的项目
                // 回退成快照旧值：uiState 是异步派生流，同一次点击连发多个 Intent（弹窗点选 =
                // SelectWorkspace + CloseWorkspaceModal）时 snapshot 仍停在切换前的项目，无条件回写会把切换抹掉。
                currentWorkspace = when {
                    // 同一项目：采纳切片里较新的那份（改名/设置刷新不落后）
                    local.currentWorkspace.id == snapshot.currentWorkspace.id -> snapshot.currentWorkspace
                    // 冷启动占位 ID（空）：采纳派生状态已解析出的工作区
                    local.currentWorkspace.id.isBlank() -> snapshot.currentWorkspace
                    // 本地已选中/新建另一个项目：保留本地选择
                    else -> local.currentWorkspace
                },
                workspaces = snapshot.workspaces,
                sessions = snapshot.sessions,
                assistantSessions = snapshot.assistantSessions,
                sessionTimeline = snapshot.sessionTimeline,
                sessionRun = snapshot.sessionRun,
                settingsData = snapshot.settingsData,
                themeMode = snapshot.themeMode,
                // 图片门禁派生值随 snapshot（uiState combine 已依 currentModel+providers 算准）带入，
                // 保证 Reducer（AttachImage 门禁提示）读到的是最新能力而非 _localState 的陈旧值
                modelSupportsImages = snapshot.modelSupportsImages,
                mcps = snapshot.mcps,
                skills = snapshot.skills,
                bgTasks = snapshot.bgTasks,
                projectPlans = snapshot.projectPlans,
                assistantTasks = snapshot.assistantTasks,
                assistantPersona = snapshot.assistantPersona,
                assistantMemories = snapshot.assistantMemories,
                assistantCredentialSites = snapshot.assistantCredentialSites,
                assistantCredentials = snapshot.assistantCredentials,
            )
            ArWorkspaceReducer.reduce(merged, intent)
        }
        // worktree 仅由本地态驱动，combine 不覆写；本帧同步折射 Reducer 结果，
        // 避免 combine 异步派发导致同一同步块里读 uiState 仍是旧的确认 / 对话框态
        _uiState.value = _uiState.value.copy(
            worktree = _localState.value.worktree.copy(
                archivedSessions = _uiState.value.worktree.archivedSessions,
            ),
        )

        // 1.5) 覆盖层开闭的栈副作用（只动 Nav3 栈与栈顶对应字段；Reducer 上列非路由字段转换原样保留）
        syncOverlayStack(intent)

        // 2) 含 Repository 副作用 / Effect 的 Intent 按领域分发
        when {
            handleConversationIntent(intent, snapshot) -> Unit
            handleInteractionIntent(intent) -> Unit
            handleReaderIntent(intent) -> Unit
            handlePlanDetailIntent(intent, snapshot) -> Unit
            handleWorktreeIntent(intent, snapshot) -> Unit
            handleWorktreeHandoffRecoveryIntent(intent, snapshot) -> Unit
            handleWorkspaceAndSessionIntent(intent, snapshot) -> Unit
            handleOverviewIntent(intent, snapshot) -> Unit
            handleSettingsIntent(intent, snapshot) -> Unit
            handleDockIntent(intent, snapshot) -> Unit
            handleBoardIntent(intent, snapshot) -> Unit
            handleRuntimeIntent(intent) -> Unit
            handleAssistantIntent(intent) -> Unit
        }
    }

    private fun handleConversationIntent(intent: ArWorkspaceIntent, snapshot: ArWorkspaceUiState): Boolean {
        when (intent) {
            is ArWorkspaceIntent.SendMessage -> {
                val sessionId = snapshot.currentSession?.id ?: return true
                val attachments = snapshot.pendingAttachments
                val pastedTexts = snapshot.pendingPastedTexts
                val images = snapshot.pendingImages
                _localState.update {
                    it.copy(
                        pendingAttachments = emptyList(),
                        pendingImages = emptyList(),
                        pendingPastedTexts = emptyList(),
                        sessionDrafts = it.sessionDrafts - sessionId,
                        // 发送即清草稿：MVI 立即删除并打「已清空」标记，切回该会话时不再按 core 旧草稿回填
                        clearedDrafts = it.clearedDrafts + sessionId,
                    )
                }
                viewModelScope.launch {
                    // 清空 core 草稿必须排在发送之前且与发送解耦（原实现排在 sendConversationMessage 之后）：
                    // 发送链路（历史读取 / 工作区解析 / 输入锁 / DB 队列）未返回前 core 仍持已发送原文，
                    // 该窗口内切走再切回会被 hydrateFromSession 回填；发送异常 / 取消时清空也不会被跳过。
                    // 写入用的是发送那一刻的会话设置（updateConversationSettings 整列覆盖写的既有契约）。
                    persistConversationSettings(sessionId, snapshot, draftTextOverride = "")
                        .onFailure { failure ->
                            if (failure is CancellationException) throw failure else emitErrorToast(failure)
                        }
                    sendConversationMessage(sessionId, intent.text, snapshot, attachments, pastedTexts, images)
                }
            }
            is ArWorkspaceIntent.SubmitHomePrompt -> submitHomePrompt(intent.prompt, snapshot)
            is ArWorkspaceIntent.StopConversation -> {
                if (snapshot.currentSession?.id == intent.sessionId) {
                    launchWithFailureToast { repository.abort(intent.sessionId) }
                }
            }
            is ArWorkspaceIntent.DismissConversationFeedback -> {
                val key = intent.key
                // 本地发送失败条（core 侧无对应 feedback）先按 ID 匹配清除；core 快照错误条由
                // dismissConversationFeedback 响应式过滤（run 流立即重发，不等新快照）
                _localState.update { local ->
                    local.localSendFeedbacks[key.conversationId]
                        ?.takeIf { it.id == key.requestId }
                        ?.let { local.copy(localSendFeedbacks = local.localSendFeedbacks - key.conversationId) }
                        ?: local
                }
                launchWithFailureToast { repository.dismissConversationFeedback(key.conversationId, key.requestId) }
            }
            is ArWorkspaceIntent.ContinueConversation -> {
                val key = intent.key
                if (key.conversationId == snapshot.currentSession?.id && !snapshot.run.isRunning &&
                    snapshot.run.feedback?.let { it.id == key.requestId && it.isStreamInterrupted } == true &&
                    key !in snapshot.resuming
                ) {
                    _localState.update { ArWorkspaceReducer.reduce(it, ArWorkspaceIntent.ResumeStarted(key)) }
                    viewModelScope.launch {
                        try {
                            sendConversationMessage(key.conversationId, "Continue", snapshot)
                        } finally {
                            _localState.update { ArWorkspaceReducer.reduce(it, ArWorkspaceIntent.ResumeFinished(key)) }
                        }
                    }
                }
            }
            is ArWorkspaceIntent.SubmitRollback -> submitRollback(intent.key, intent.text)
            is ArWorkspaceIntent.UpdateComposerDraft -> {
                val sessionId = snapshot.currentSession?.id ?: return true
                draftPersistJob?.cancel()
                draftPersistJob = viewModelScope.launch {
                    delay(350)
                    persistConversationSettings(sessionId, _localState.value.copy(settingsData = snapshot.settingsData), intent.text)
                }
            }
            // 草稿冲刷落库：sessionId 显式携带（intent 自有会话，防 flush 时 snapshot.currentSession 已切走的竞态）；
            // Reducer 已条件写 sessionDrafts（状态收敛），此处取消在飞防抖 Job 并立即落 core
            is ArWorkspaceIntent.PersistComposerDraft -> {
                val sessionId = intent.sessionId
                if (sessionId.isNotEmpty()) {
                    draftPersistJob?.cancel()
                    viewModelScope.launch {
                        persistConversationSettings(sessionId, _localState.value.copy(settingsData = snapshot.settingsData), intent.text)
                    }
                }
            }
            // 首页草稿冲刷：Reducer 写 homeDraft（MVI 唯一真理源）；首页无会话落库目标，无副作用
            is ArWorkspaceIntent.PersistHomeDraft -> Unit
            else -> return false
        }
        return true
    }

    private fun handleInteractionIntent(intent: ArWorkspaceIntent): Boolean {
        when (intent) {
            is ArWorkspaceIntent.AnswerQuestion -> submitInteraction(intent.key, triageAsQuestion = true) {
                repository.resolveQuestion(intent.key.conversationId, intent.key.requestId, intent.answers)
            }
            is ArWorkspaceIntent.DeclineQuestion -> submitInteraction(intent.key, triageAsQuestion = true) {
                repository.resolveQuestion(
                    intent.key.conversationId, intent.key.requestId, emptyList(),
                    declined = true, declineReason = intent.reason,
                )
            }
            is ArWorkspaceIntent.DecidePlan -> submitInteraction(intent.key) {
                repository.resolvePlanApproval(intent.key.conversationId, intent.key.requestId, intent.approved)
            }
            is ArWorkspaceIntent.DecidePlanVoid -> submitInteraction(
                intent.key,
                onFailure = { error ->
                    // 失败但计划已不是待批（core 侧状态已推进）：标为已失效，不留在卡上反复重试；
                    // 待批真相不可判定时返回 false，按可重试 + 原始原因处理（与提问 triage 同口径）。
                    if (isPlanVoidStillPending(intent.key)) false else {
                        _localState.update {
                            ArWorkspaceReducer.reduce(it, ArWorkspaceIntent.InteractionExpired(intent.key))
                        }
                        true
                    }
                },
            ) {
                repository.resolvePlanVoidRequest(intent.key.conversationId, intent.key.requestId, intent.approved)
            }
            is ArWorkspaceIntent.DecideExecution -> submitInteraction(intent.key) {
                repository.resolveExecutionApproval(intent.key.conversationId, intent.key.requestId, intent.approved)
            }
            is ArWorkspaceIntent.OpenPlanDocument -> {
                // 旧审批卡入口只做翻译：正文/错误全走统一 reader，不再写旧计划文档视图
                val request = if (intent.isAcceptanceReport) {
                    ArReaderRequest.PlanReport(
                        projectId = uiState.value.currentWorkspace.id,
                        planId = intent.request.id,
                        sessionId = intent.request.conversationId,
                        title = intent.displayTitle,
                    )
                } else {
                    ArReaderRequest.PlanDocument(
                        projectId = uiState.value.currentWorkspace.id,
                        planId = intent.request.id,
                        sessionId = intent.request.conversationId,
                        title = intent.displayTitle,
                    )
                }
                processIntent(ArWorkspaceIntent.OpenReader(request))
            }
            else -> return false
        }
        return true
    }

    /** 统一阅读取数：按请求 kind 选仓储，回包按 request.key 交给 Reducer 防陈旧。 */
    private fun handleReaderIntent(intent: ArWorkspaceIntent): Boolean {
        when (intent) {
            is ArWorkspaceIntent.OpenReader -> {
                readerJob?.cancel()
                val request = intent.request
                // Inline 自带正文，Reducer 已写入 loading=false 状态，无取数副作用
                if (request is ArReaderRequest.Inline) return true
                readerJob = viewModelScope.launch {
                    val result = runCatching {
                        when (request) {
                            is ArReaderRequest.PlanDocument ->
                                repository.getPlanDocument(request.sessionId, request.planId).getOrThrow()
                            is ArReaderRequest.PlanReport ->
                                repository.getPlanAcceptanceReport(request.sessionId, request.planId).getOrThrow()
                            is ArReaderRequest.Document ->
                                repository.readProjectDocument(request.projectId, request.docId).getOrThrow()
                            is ArReaderRequest.DocCenter -> {
                                val doc = repository.readProjectDocCenterDoc(request.projectId, request.docId)
                                    .getOrThrow()
                                // 已读只写读表：失败上浮 Toast，但不吞正文；成功重订阅刷新未读点。
                                repository.markProjectDocRead(request.projectId, request.docId)
                                    .onFailure { emitErrorToast(it) }
                                docCenterRefresh.tryEmit(Unit)
                                buildDocCenterMarkdown(doc)
                            }
                            is ArReaderRequest.Inline -> return@launch
                        }
                    }
                    result.fold(
                        onSuccess = { markdown ->
                            // 走 processIntent：ReaderLoaded 的已读副作用只在汇报真正加载成功时触发
                            processIntent(ArWorkspaceIntent.ReaderLoaded(request, markdown))
                        },
                        onFailure = { failure ->
                            if (failure is CancellationException) throw failure
                            val message = failure.message.orEmpty()
                            val missing = message.contains("404") ||
                                message.contains("NotFound", ignoreCase = true)
                            _localState.update {
                                ArWorkspaceReducer.reduce(it, ArWorkspaceIntent.ReaderFailed(request, message, missing))
                            }
                            if (!missing) emitErrorToast(failure)
                        },
                    )
                }
            }
            is ArWorkspaceIntent.ReaderLoaded -> markPlanReportReadOnLoaded(intent.request)
            is ArWorkspaceIntent.ReaderFailed -> Unit // VM 内部回写，Reducer 已处理
            ArWorkspaceIntent.RetryReader -> {
                val current = uiState.value.reader ?: return true
                // 等价再发一次 OpenReader：Reducer 先清错置 loading，这里重新取数
                processIntent(ArWorkspaceIntent.OpenReader(current.request))
            }
            ArWorkspaceIntent.CloseReader -> readerJob?.cancel()
            else -> return false
        }
        return true
    }

    /** 文档中心正文拼接修订记录（展示层组装；无修订则原样返回正文，不伪造章节）。 */
    private suspend fun buildDocCenterMarkdown(doc: ProjectDocCenterDoc): String {
        if (doc.revisions.isEmpty()) return doc.content
        val heading = getString(Res.string.ar_project_center_revision_title)
        return buildString {
            append(doc.content)
            append("\n\n---\n\n## ").append(heading).append("\n\n")
            doc.revisions.forEach { revision ->
                append("### v").append(revision.version).append(" · ").append(revision.author).append('\n')
                append(revision.note).append("\n\n")
            }
        }
    }

    /**
     * 已读唯一触发点：验收汇报加载成功。摘要 / 失败 / 空态均不标记；
     * 只有项目计划列表里已完成且本机未读的计划写项目级读表，写失败只 Toast、不写本地假已读。
     */
    private fun markPlanReportReadOnLoaded(request: ArReaderRequest) {
        if (request !is ArReaderRequest.PlanReport) return
        val plan = uiState.value.projectPlans.firstOrNull { it.id == request.planId } ?: return
        if (!plan.status.equals("COMPLETED", ignoreCase = true) || plan.reportRead) return
        viewModelScope.launch {
            repository.markPlanReportRead(request.projectId, request.planId)
                .onFailure { emitErrorToast(it) }
        }
    }

    /** 计划入口统一打开全文阅读抽屉；会话与标题由计划列表解析，找不到计划时只提示。 */
    private fun handlePlanDetailIntent(intent: ArWorkspaceIntent, snapshot: ArWorkspaceUiState): Boolean {
        when (intent) {
            is ArWorkspaceIntent.OpenPlanDetail -> {
                val plan = snapshot.projectPlans.firstOrNull { it.id == intent.planId }
                if (plan == null) {
                    // 计划列表里找不到（刚被删/未加载）：不打开阅读器，只提示。
                    viewModelScope.launch {
                        _effects.send(ArWorkspaceEffect.ShowToast(getString(Res.string.ar_plan_detail_load_failed)))
                    }
                } else {
                    processIntent(
                        ArWorkspaceIntent.OpenReader(
                            ArReaderRequest.PlanDocument(
                                projectId = intent.projectId.ifBlank { snapshot.currentWorkspace.id },
                                planId = plan.id,
                                sessionId = plan.sessionId,
                                title = plan.title,
                            ),
                        ),
                    )
                }
            }
            else -> return false
        }
        return true
    }

    /** 作废请求失败分流用：按项目计划的待批标记判定计划是否仍是待批（未找到不误判失效）。 */
    private fun isPlanVoidStillPending(key: ArInteractionKey): Boolean {
        val plan = uiState.value.projectPlans.firstOrNull { it.id == key.requestId } ?: return true
        return plan.voidRequestPending &&
            plan.status.trim().uppercase() !in setOf("COMPLETED", "VOIDED")
    }

    private fun handleWorkspaceAndSessionIntent(intent: ArWorkspaceIntent, snapshot: ArWorkspaceUiState): Boolean {
        when (intent) {
            is ArWorkspaceIntent.NavigateTo -> navigateToScreen(intent.route.toNavKey())
            is ArWorkspaceIntent.CloseBoard -> navigateToScreen(ArWorkspaceKey)
            is ArWorkspaceIntent.CreateSession -> navigateToScreen(ArHomeKey)
            is ArWorkspaceIntent.OpenChat -> {
                val session = snapshot.currentSession ?: snapshot.assistantSessions.firstOrNull()
                if (session != null) {
                    _localState.update {
                        hydrateFromSession(it.copy(currentSession = session), session, snapshot.currentWorkspace, snapshot.settingsData)
                    }
                }
                navigateToScreen(ArWorkspaceKey)
            }
            is ArWorkspaceIntent.SelectWorkspace -> {
                val target = snapshot.workspaces.find { it.id == intent.workspaceId } ?: return true
                val isCurrentlyHome = snapshot.activeRoute == ArScreenRoute.HOME
                val nextSession = if (isCurrentlyHome) null else snapshot.sessions.firstOrNull { it.projectId == target.id }
                val effectiveTargetModel = resolveArEffectiveModel(target.model, snapshot.settingsData.providers)
                _localState.update { local ->
                    val base = local.copy(
                        currentWorkspace = target,
                        currentSession = nextSession,
                        currentBranch = target.branch,
                        currentSandbox = snapshot.settingsData.sandboxes[target.id]?.mode?.toArSandbox()
                            ?: target.sandboxMode,
                        currentPlanApproval = target.planApprovalMode,
                        currentModel = effectiveTargetModel,
                        currentReasoning = resolveReasoningForModel(effectiveTargetModel, target.reasoning, snapshot.settingsData.providers),
                        isWorkspaceModalOpen = false,
                        appMode = ArAppMode.AGENT,
                        sessionListMode = ArAppMode.AGENT,
                        pendingAttachments = emptyList(),
                    )
                    if (nextSession != null) hydrateFromSession(base, nextSession, target, snapshot.settingsData) else base
                }
                // 切项目收尾：旧的在途工作区回调失效，清空旧项目状态条后重新拉取
                cancelWorktreeWork()
                _localState.update {
                    it.copy(worktree = it.worktree.copy(status = null, statusError = null))
                }
                if (nextSession != null) loadConversationWorkspace(nextSession.id)
                if (!isCurrentlyHome) navigateToScreen(ArWorkspaceKey)
                // 持久化上次打开项目（fire-and-forget：偏好写失败不阻断切换，见 ArRepository.setLastProjectId KDoc）
                viewModelScope.launch {
                    runCatching { repository.setLastProjectId(target.id) }
                        .onFailure { if (it is CancellationException) throw it else emitErrorToast(it) }
                }
            }
            is ArWorkspaceIntent.CreateWorkspace -> {
                viewModelScope.launch {
                    repository.createProject(CreateProjectInput(intent.name, intent.directory))
                        .onSuccess { created ->
                            _localState.update {
                                it.copy(
                                    currentWorkspace = created,
                                    currentSession = null,
                                    currentBranch = created.branch,
                                    currentSandbox = created.sandboxMode,
                                    currentPlanApproval = created.planApprovalMode,
                                    currentModel = created.model,
                                    currentReasoning = created.reasoning,
                                    isWorkspaceModalOpen = false,
                                )
                            }
                            cancelWorktreeWork()
                            _localState.update {
                                it.copy(worktree = it.worktree.copy(status = null, statusError = null))
                            }
                        }
                        .onFailure { emitErrorToast(it) }
                }
            }
            is ArWorkspaceIntent.RenameWorkspace -> launchWithFailureToast {
                repository.renameProject(intent.workspaceId, intent.name)
            }
            is ArWorkspaceIntent.DeleteWorkspace -> {
                viewModelScope.launch {
                    repository.deleteProject(intent.workspaceId)
                        .onSuccess {
                            if (snapshot.currentWorkspace.id == intent.workspaceId) {
                                val next = snapshot.workspaces.firstOrNull { it.id != intent.workspaceId }
                                if (next != null) {
                                    _localState.update {
                                        it.copy(currentWorkspace = next, currentSession = null)
                                    }
                                    navigateToScreen(ArHomeKey)
                                }
                            }
                        }
                        .onFailure { emitErrorToast(it) }
                }
            }
            is ArWorkspaceIntent.SelectSession -> {
                val isAssistant = snapshot.assistantSessions.any { it.id == intent.sessionId }
                // 查找顺序：助理会话 → 跨项目全量工作会话（含其他工作区）→ 当前工作区会话
                // → 已归档会话（左栏已归档行点开回看，输入框由 UI 层按 archivedAt 隐藏）
                val session = snapshot.assistantSessions.find { it.id == intent.sessionId }
                    ?: snapshot.allWorkSessions.find { it.id == intent.sessionId }
                    ?: snapshot.sessions.find { it.id == intent.sessionId }
                    ?: snapshot.worktree.archivedSessions.find { it.id == intent.sessionId }
                    ?: return true
                // 跨项目联动：目标会话不属于当前工作区时先切工作区（currentBranch / currentSandbox 等
                // 参照 SelectWorkspace 分支处理），再 hydrate；同工作区会话保持原有行为
                val targetWorkspace = if (session.projectId != snapshot.currentWorkspace.id) {
                    snapshot.workspaces.firstOrNull { it.id == session.projectId } ?: snapshot.currentWorkspace
                } else {
                    snapshot.currentWorkspace
                }
                val effectiveTargetModel = resolveArEffectiveModel(targetWorkspace.model, snapshot.settingsData.providers)
                _localState.update { state ->
                    val switched = targetWorkspace.id != snapshot.currentWorkspace.id
                    val next = state.copy(
                        currentWorkspace = targetWorkspace,
                        currentSession = session,
                        subagentPanelAgentId = null,
                        appMode = if (isAssistant) ArAppMode.CHAT else ArAppMode.AGENT,
                        sessionListMode = if (isAssistant) ArAppMode.CHAT else ArAppMode.AGENT,
                        pendingAttachments = emptyList(),
                        // 仅联动切工作区时同步目标工作区配置（同 SelectWorkspace 分支）；同工作区选择不动
                        currentBranch = if (switched) targetWorkspace.branch else state.currentBranch,
                        currentSandbox = if (switched) {
                            snapshot.settingsData.sandboxes[targetWorkspace.id]?.mode?.toArSandbox()
                                ?: targetWorkspace.sandboxMode
                        } else {
                            state.currentSandbox
                        },
                        currentPlanApproval = if (switched) targetWorkspace.planApprovalMode else state.currentPlanApproval,
                        currentModel = if (switched) effectiveTargetModel else state.currentModel,
                        currentReasoning = if (switched) {
                            resolveReasoningForModel(effectiveTargetModel, targetWorkspace.reasoning, snapshot.settingsData.providers)
                        } else {
                            state.currentReasoning
                        },
                    )
                    hydrateFromSession(next, session, targetWorkspace, snapshot.settingsData)
                }
                navigateToScreen(ArWorkspaceKey)
                // 未读接真：打开会话即推进 sessions.last_read_at，列表 hasUnread 随之收敛；
                // 走 Result 上浮（写失败 Toast），不新建 UI 交互。
                launchWithFailureToast { repository.markSessionRead(intent.sessionId) }
                // 切会话让旧工作区在途回调失效，并按新会话刷新状态条
                cancelWorktreeWork()
                loadConversationWorkspace(intent.sessionId)
            }
            is ArWorkspaceIntent.RenameSession -> launchWithFailureToast {
                repository.renameSession(intent.sessionId, intent.title)
            }
            is ArWorkspaceIntent.DeleteSession -> {
                viewModelScope.launch {
                    repository.deleteSession(intent.sessionId)
                        .onSuccess {
                            if (snapshot.currentSession?.id == intent.sessionId) {
                                exitCurrentSessionToHome(intent.sessionId)
                            }
                        }
                        .onFailure { emitErrorToast(it) }
                }
            }
            is ArWorkspaceIntent.RebindProjectDirectory -> {
                // 实现中: 项目目录（ArUI Fake 退役，待接真）——真契约为 rebindProjectDirectory 改绑目录
            }
            is ArWorkspaceIntent.ChangeBranch -> {
                // 实现中: 分支切换（ArUI Fake 退役，待接真）
            }
            is ArWorkspaceIntent.ChangeSandbox -> {
                val projectId = snapshot.currentWorkspace.id
                launchWithFailureToast {
                    val base = snapshot.settingsData.sandboxes[projectId] ?: SandboxSettings()
                    repository.updateSandboxSettings(projectId, base.copy(mode = intent.sandbox.toExecutionPermissionMode()))
                }
            }
            // 助理沙盒（per-project "assistant"，与工作模式 currentSandbox 分离，不串档）
            is ArWorkspaceIntent.ChangeAssistantSandbox -> {
                launchWithFailureToast {
                    val base = snapshot.settingsData.sandboxes["assistant"] ?: SandboxSettings()
                    repository.updateSandboxSettings("assistant", base.copy(mode = intent.sandbox.toExecutionPermissionMode()))
                }
            }
            // 计划审批切换：走 persistConversationSettings 全字段落库（model + agent + apiKey + thinking + draft），
            // 而非 updateSessionPlanApproval 的部分写——后者在 Core 整列覆盖写语义下会清掉模型/Key/推理档/草稿。
            // 用 _localState.value（Reducer 已把 currentPlanApproval 更新为 intent.approval），settingsData 取 snapshot 同源
            is ArWorkspaceIntent.ChangePlanApproval -> {
                val sessionId = snapshot.currentSession?.id ?: return true
                viewModelScope.launch {
                    persistConversationSettings(sessionId, _localState.value.copy(settingsData = snapshot.settingsData))
                }
            }

            is ArWorkspaceIntent.ChangeModel -> {
                val resolvedLevel = resolveReasoningForModel(intent.model, _localState.value.currentReasoning, snapshot.settingsData.providers)
                updateResolvedReasoning(snapshot.currentSession?.id, resolvedLevel)
                val sessionId = snapshot.currentSession?.id ?: return true
                viewModelScope.launch {
                    persistConversationSettings(sessionId, _localState.value.copy(settingsData = snapshot.settingsData))
                }
            }

            // 合并选择器：模型 + 档位一次应用一次落库。Reducer 已写入两者；
            // 显式档位仍需按目标模型菜单校验（配置变更后可能失效 → 回落默认档），
            // null = 该模型无推理档位 → 空白档位（发送侧解析为关闭，不沿用旧模型档位）。
            is ArWorkspaceIntent.ChangeModelAndReasoning -> {
                val targetMenu = resolveArReasoningMenus(snapshot.settingsData.providers)[
                    resolveArModelOption(intent.model, snapshot.settingsData.providers)?.id ?: intent.model
                ].orEmpty()
                val level = intent.reasoning
                    ?.takeIf { picked -> targetMenu.any { it.equals(picked, ignoreCase = true) } }
                    ?: ReasoningMenu.resolve(null, targetMenu)
                    ?: ""
                if (level != _localState.value.currentReasoning) {
                    updateResolvedReasoning(snapshot.currentSession?.id, level)
                }

                val sessionId = snapshot.currentSession?.id ?: return true
                viewModelScope.launch {
                    persistConversationSettings(sessionId, _localState.value.copy(settingsData = snapshot.settingsData))
                }
            }
            is ArWorkspaceIntent.ChangeApiKey -> {
                val sessionId = snapshot.currentSession?.id ?: return true
                viewModelScope.launch {
                    persistConversationSettings(sessionId, _localState.value.copy(settingsData = snapshot.settingsData))
                }
            }
            is ArWorkspaceIntent.ToggleLeftPane -> persistSidebarCollapsed(
                leftCollapsed = snapshot.isLeftPaneVisible,   // 切换后左侧可见 = !snapshot.isLeftPaneVisible → 收起 = snapshot.isLeftPaneVisible
                rightCollapsed = !snapshot.isRightPaneVisible,
            )
            is ArWorkspaceIntent.ToggleRightPane -> persistSidebarCollapsed(
                leftCollapsed = !snapshot.isLeftPaneVisible,
                rightCollapsed = snapshot.isRightPaneVisible,
            )
            else -> return false
        }
        return true
    }

    private fun persistSidebarCollapsed(leftCollapsed: Boolean, rightCollapsed: Boolean) {
        viewModelScope.launch {
            repository.setSidebarCollapsed(ArSidebarCollapsed(left = leftCollapsed, right = rightCollapsed))
                .onFailure { if (it is CancellationException) throw it else emitErrorToast(it) }
        }
    }

    /**
     * Reducer 快照后的档位收敛补写：ChangeModel / ChangeModelAndReasoning 在 Reducer 写入快照后
     * 仍需按目标模型菜单校准档位（配置变更后旧值可能失效），全局 currentReasoning 与本会话
     * [ArSessionComposerSettings.reasoning] 必须同步更新——否则延迟落库读快照会写进旧模型档位。
     */
    private fun updateResolvedReasoning(sessionId: String?, level: String) {
        _localState.update { local ->
            val patched = sessionId?.let { sid ->
                local.sessionComposerSettings[sid]?.let { cur ->
                    local.sessionComposerSettings + (sid to cur.copy(reasoning = level))
                }
            } ?: local.sessionComposerSettings
            local.copy(currentReasoning = level, sessionComposerSettings = patched)
        }
    }

    private fun handleOverviewIntent(intent: ArWorkspaceIntent, snapshot: ArWorkspaceUiState): Boolean {
        when (intent) {
            is ArWorkspaceIntent.ChangeThresholdPercent -> launchWithFailureToast {
                repository.setCompactionThresholdPercent(intent.percent)
            }
            is ArWorkspaceIntent.ConfirmCompact -> {
                val sessionId = snapshot.currentSession?.id ?: return true
                // 压缩进行中不重复触发（概览按钮已禁用；这里兜住残留弹窗/双击）
                if (snapshot.run.isCompacting) return true
                viewModelScope.launch {
                    repository.compressHistory(sessionId)
                        .onSuccess { outcome ->
                            val key = when (outcome) {
                                ArCompactionOutcome.COMPACTED -> ArWorkspaceEffect.COMPACT_DONE_KEY
                                ArCompactionOutcome.SKIPPED_LOW_TOKENS -> ArWorkspaceEffect.COMPACT_SKIPPED_LOW_TOKENS_KEY
                                ArCompactionOutcome.SKIPPED_TOO_FEW -> ArWorkspaceEffect.COMPACT_SKIPPED_TOO_FEW_KEY
                            }
                            _effects.send(ArWorkspaceEffect.ShowToast(key))
                        }
                        .onFailure { emitErrorToast(it) }
                }
            }
            is ArWorkspaceIntent.ToggleMcp -> {
                val mcp = snapshot.mcps.getOrNull(intent.index) ?: return true
                val projectId = snapshot.currentWorkspace.id
                launchWithFailureToast { repository.setMcpServerEnabled(projectId, mcp.name, !mcp.enabled) }
            }
            is ArWorkspaceIntent.AddMcp -> launchWithFailureToast { repository.installMcpServer(intent.json) }
            is ArWorkspaceIntent.UpdateMcp -> launchWithFailureToast {
                repository.updateMcpServer(intent.name, intent.json)
            }
            is ArWorkspaceIntent.DeleteMcp -> launchWithFailureToast { repository.deleteMcpServer(intent.name) }
            is ArWorkspaceIntent.VerifyMcp -> launchWithFailureToast { repository.verifyMcpServer(intent.name) }
            ArWorkspaceIntent.RefreshMcps -> repository.refreshMcpServers()
            is ArWorkspaceIntent.OpenMcpEdit -> {
                viewModelScope.launch {
                    repository.getMcpServerJson(intent.name)
                        .onSuccess { json ->
                            _localState.update { it.copy(mcpEditDraft = ArMcpEditDraft(intent.name, json)) }
                        }
                        .onFailure { emitErrorToast(it) }
                }
            }
            ArWorkspaceIntent.CloseMcpEdit -> return false // Reducer 本地态已处理
            is ArWorkspaceIntent.RemoveSkill -> {
                val skill = snapshot.skills.getOrNull(intent.index) ?: return true
                launchWithFailureToast { repository.uninstallSkill(skill.name) }
            }
            is ArWorkspaceIntent.SetSkillEnabled -> launchWithFailureToast {
                repository.setSkillEnabled(intent.name, intent.enabled)
            }
            is ArWorkspaceIntent.InstallSkill -> launchWithFailureToast {
                repository.installSkill(intent.url)
            }
            ArWorkspaceIntent.RefreshSkills -> repository.refreshSkills()
            is ArWorkspaceIntent.StopBgTask -> launchWithFailureToast {
                repository.stopBackgroundTask(intent.taskId)
            }
            is ArWorkspaceIntent.CancelAgentJob -> launchWithFailureToast {
                repository.cancelAgentJob(intent.jobId)
            }
            // ── 会话子代理设置弹窗（概览子 Agent 行齿轮）──
            ArWorkspaceIntent.OpenSessionAgentDialog -> {
                val sessionId = snapshot.currentSession?.id
                if (sessionId == null) return true
                viewModelScope.launch {
                    readSessionAgentConfigs(sessionId)
                    readSessionAgentGlobal(sessionId)
                }
            }
            ArWorkspaceIntent.CloseSessionAgentDialog -> return false // Reducer 本地态已处理
            is ArWorkspaceIntent.SetSessionAgentConcurrency -> {
                val sessionId = snapshot.sessionAgentDialog?.sessionId ?: return true
                val dialog = snapshot.sessionAgentDialog
                val current = dialog?.global?.maxConcurrentAgents
                // 守卫：非法值/保存中/加载失败（global=null）不写；>16 只能减不能加
                if (current == null || !dialog.concurrencyEnabled || intent.count < 1 ||
                    intent.count == current || (intent.count > 16 && intent.count != current - 1)
                ) return true
                viewModelScope.launch {
                    writeSessionAgentDialog(sessionId, savingGlobal = true)
                    repository.updateSessionSubagentGlobalSettings(sessionId, UpdateSubagentGlobalSettingsInput(intent.count))
                        .onSuccess { readSessionAgentGlobal(sessionId) }
                        .onFailure {
                            writeSessionAgentDialog(sessionId) { d ->
                                d.copy(globalError = UiMessage(Res.string.settings_agents_save_failed, listOf(it.message.orEmpty())))
                            }
                        }
                    writeSessionAgentDialog(sessionId, savingGlobal = false)
                }
            }
            ArWorkspaceIntent.RestoreSessionAgentConcurrencyDefault -> {
                val sessionId = snapshot.sessionAgentDialog?.sessionId ?: return true
                val dialog = snapshot.sessionAgentDialog
                if (dialog?.concurrencyEnabled != true) return true
                viewModelScope.launch {
                    writeSessionAgentDialog(sessionId, savingGlobal = true)
                    // null input = 清除会话覆盖（恢复继承全局默认）
                    repository.updateSessionSubagentGlobalSettings(sessionId, null)
                        .onSuccess { readSessionAgentGlobal(sessionId) }
                        .onFailure {
                            writeSessionAgentDialog(sessionId) { d ->
                                d.copy(globalError = UiMessage(Res.string.settings_agents_save_failed, listOf(it.message.orEmpty())))
                            }
                        }
                    writeSessionAgentDialog(sessionId, savingGlobal = false)
                }
            }
            is ArWorkspaceIntent.SetSessionAgentRole -> {
                val sessionId = snapshot.sessionAgentDialog?.sessionId ?: return true
                val dialog = snapshot.sessionAgentDialog
                if (dialog?.rolesEnabled != true) return true
                viewModelScope.launch {
                    // 同一角色三字段一次全量提交，回读前不接受下一次写
                    writeSessionAgentDialog(sessionId) { it.copy(savingRole = intent.role) }
                    repository.updateSessionSubagentConfig(sessionId, intent.role, intent.input)
                        .onSuccess { readSessionAgentConfigs(sessionId) }
                        .onFailure {
                            writeSessionAgentDialog(sessionId) { d ->
                                d.copy(configsError = UiMessage(Res.string.settings_agents_save_failed, listOf(it.message.orEmpty())))
                            }
                        }
                    writeSessionAgentDialog(sessionId) { it.copy(savingRole = null) }
                }
            }
            is ArWorkspaceIntent.SetSessionAgentModel -> {
                val sessionId = snapshot.sessionAgentDialog?.sessionId ?: return true
                val dialog = snapshot.sessionAgentDialog
                if (dialog?.rolesEnabled != true) return true
                // 切换模型时保留仍在合法档位内的推理级别，否则丢弃；Key 保留
                val item = dialog.agents.find { it.role == intent.role } ?: return true
                val models = snapshot.settingsData.providers.flatMap { it.models }
                val newModel = intent.modelId?.let { id -> models.find { it.id == id } }
                val reasoning = item.reasoningLevel
                    ?.takeIf { newModel?.supportsThinking == true && it in newModel.reasoningLevels }
                val input = if (newModel == null) {
                    xyz.mederi.core.contract.models.UpdateSubagentConfigInput()
                } else {
                    xyz.mederi.core.contract.models.UpdateSubagentConfigInput(newModel.id, reasoning, item.apiKeyId)
                }
                viewModelScope.launch {
                    writeSessionAgentDialog(sessionId) { it.copy(savingRole = intent.role) }
                    repository.updateSessionSubagentConfig(sessionId, intent.role, input)
                        .onSuccess { readSessionAgentConfigs(sessionId) }
                        .onFailure {
                            writeSessionAgentDialog(sessionId) { d ->
                                d.copy(configsError = UiMessage(Res.string.settings_agents_save_failed, listOf(it.message.orEmpty())))
                            }
                        }
                    writeSessionAgentDialog(sessionId) { it.copy(savingRole = null) }
                }
            }
            is ArWorkspaceIntent.RestoreSessionAgentRoleDefault -> {
                val sessionId = snapshot.sessionAgentDialog?.sessionId ?: return true
                val dialog = snapshot.sessionAgentDialog
                if (dialog?.rolesEnabled != true) return true
                viewModelScope.launch {
                    writeSessionAgentDialog(sessionId) { it.copy(savingRole = intent.role) }
                    repository.updateSessionSubagentConfig(sessionId, intent.role, null)
                        .onSuccess { readSessionAgentConfigs(sessionId) }
                        .onFailure {
                            writeSessionAgentDialog(sessionId) { d ->
                                d.copy(configsError = UiMessage(Res.string.settings_agents_save_failed, listOf(it.message.orEmpty())))
                            }
                        }
                    writeSessionAgentDialog(sessionId) { it.copy(savingRole = null) }
                }
            }
            ArWorkspaceIntent.ReloadSessionAgentConfigs -> {
                val sessionId = snapshot.sessionAgentDialog?.sessionId ?: return true
                if (snapshot.sessionAgentDialog?.savingRole != null) return true
                viewModelScope.launch { readSessionAgentConfigs(sessionId) }
            }
            ArWorkspaceIntent.ReloadSessionAgentGlobal -> {
                val sessionId = snapshot.sessionAgentDialog?.sessionId ?: return true
                if (snapshot.sessionAgentDialog?.savingGlobal == true) return true
                viewModelScope.launch { readSessionAgentGlobal(sessionId) }
            }
            else -> return false
        }
        return true
    }


    private fun handleSettingsIntent(intent: ArWorkspaceIntent, snapshot: ArWorkspaceUiState): Boolean {
        when (intent) {
            is ArWorkspaceIntent.OpenSettings -> {
                if (intent.tab == ArSettingsTab.SANDBOX) {
                    val projectId = snapshot.settingsSandboxProjectId ?: snapshot.currentWorkspace.id
                    launchWithFailureToast { repository.getSandboxStatus(projectId) }
                } else if (intent.tab == ArSettingsTab.SYSTEM) {
                    loadUsageStatistics()
                }
            }
            is ArWorkspaceIntent.SelectSettingsSandboxProject -> launchWithFailureToast {
                repository.getSandboxStatus(intent.projectId)
            }
            is ArWorkspaceIntent.ChangeSettings -> {
                viewModelScope.launch {
                    repository.executeSettingsCommand(intent.command)
                        .onSuccess { providerId ->
                            if (providerId != null && _localState.value.settingsTab == ArSettingsTab.PROVIDERS) {
                                _localState.update {
                                    ArWorkspaceReducer.reduce(it, ArWorkspaceIntent.SelectSettingsProvider(providerId))
                                }
                            }
                        }
                        .onFailure {
                            _localState.update { state ->
                                ArWorkspaceReducer.reduce(state, ArWorkspaceIntent.SettingsSaveFailed)
                            }
                        }
                }
            }
            is ArWorkspaceIntent.DismissNotification -> launchWithFailureToast {
                repository.dismissNotification(intent.id)
            }
            ArWorkspaceIntent.ToggleTheme -> {
                val nextTheme = ArWorkspaceReducer.reduce(snapshot, ArWorkspaceIntent.ToggleTheme).themeMode
                launchWithFailureToast { repository.executeSettingsCommand(ArSettingsCommand.SetTheme(nextTheme)) }
            }
            ArWorkspaceIntent.LoadUsageStatistics -> loadUsageStatistics()
            is ArWorkspaceIntent.SetWorkingDirectory -> {
                // 真值由 observeWorkingDirectory 回流；失败走统一错误提示通道，Reducer 不抢先改值
                launchWithFailureToast { repository.setWorkingDirectory(intent.path) }
            }
            else -> return false
        }
        return true
    }

    /** 弹窗状态写入守卫：sessionId 双匹配（陈旧回读不写入另一会话的编辑器）。 */
    private fun writeSessionAgentDialog(
        sessionId: String,
        savingGlobal: Boolean? = null,
        transform: (ArSessionAgentDialogState) -> ArSessionAgentDialogState = { it },
    ) {
        _localState.update { state ->
            val dialog = state.sessionAgentDialog ?: return@update state
            if (dialog.sessionId != sessionId) state
            else state.copy(sessionAgentDialog = transform(
                dialog.copy(savingGlobal = savingGlobal ?: dialog.savingGlobal),
            ))
        }
    }

    /** 读会话角色配置：成功回填 + configsReady；失败不造默认值（保留旧列表但置错误，角色卡不可交互）。 */
    private suspend fun readSessionAgentConfigs(sessionId: String) {
        writeSessionAgentDialog(sessionId) { it.copy(loadingConfigs = true, configsError = null) }
        repository.listSessionSubagentConfigs(sessionId).fold(
            onSuccess = { configs ->
                writeSessionAgentDialog(sessionId) {
                    it.copy(agents = configs, loadingConfigs = false, configsReady = true)
                }
            },
            onFailure = { error ->
                writeSessionAgentDialog(sessionId) {
                    it.copy(
                        loadingConfigs = false, configsReady = false,
                        configsError = UiMessage(Res.string.settings_agents_load_failed, listOf(error.message.orEmpty())),
                    )
                }
            },
        )
    }

    /** 读会话并发：成功回填；失败置 null（保存成功但回读失败时不允许沿用旧值继续覆盖）。 */
    private suspend fun readSessionAgentGlobal(sessionId: String) {
        writeSessionAgentDialog(sessionId) { it.copy(loadingGlobal = true, globalError = null) }
        repository.getSessionSubagentGlobalSettings(sessionId).fold(
            onSuccess = { global ->
                writeSessionAgentDialog(sessionId) { it.copy(global = global, loadingGlobal = false) }
            },
            onFailure = { error ->
                writeSessionAgentDialog(sessionId) {
                    it.copy(
                        global = null, loadingGlobal = false,
                        globalError = UiMessage(Res.string.settings_agents_load_failed, listOf(error.message.orEmpty())),
                    )
                }
            },
        )
    }

    private fun handleDockIntent(intent: ArWorkspaceIntent, snapshot: ArWorkspaceUiState): Boolean {
        when (intent) {
            is ArWorkspaceIntent.OpenDocument -> {
                documentReaderJob?.cancel()
                documentReaderJob = viewModelScope.launch {
                    val doc = intent.document
                    val result = runCatching {
                        repository.readProjectDocument(doc.projectId, doc.docId).getOrThrow()
                    }
                    result.fold(
                        onSuccess = { markdown ->
                            _localState.update {
                                ArWorkspaceReducer.reduce(it, ArWorkspaceIntent.DocumentReaderLoaded(doc, markdown))
                            }
                        },
                        onFailure = { failure ->
                            if (failure is CancellationException) throw failure
                            val isNotFound = failure::class.simpleName?.contains("NotFound") == true ||
                                failure.message?.contains("404") == true
                            val message = if (isNotFound) {
                                "文档已删除/不存在"
                            } else {
                                "文档加载失败：${failure.message.orEmpty()}"
                            }
                            _localState.update {
                                ArWorkspaceReducer.reduce(it, ArWorkspaceIntent.DocumentReaderFailed(doc, message))
                            }
                            if (!isNotFound) emitErrorToast(failure)
                        },
                    )
                }
            }
            is ArWorkspaceIntent.DocumentReaderLoaded,
            is ArWorkspaceIntent.DocumentReaderFailed -> Unit // VM 内部回写，Reducer 已处理
            is ArWorkspaceIntent.BrowserOpenReceived -> {
                // url 非空才发一次性宿主加载命令；空 url 只走 Reducer 切面板不加载
                if (intent.url.isNotEmpty()) {
                    viewModelScope.launch {
                        _effects.send(ArWorkspaceEffect.OpenBrowserInHost(intent.sessionId, intent.url))
                    }
                }
            }
            // 实现中: dock 域终端命令暂不执行（浏览器已接 BROWSER_OPENED → UiBrowserHost）
            is ArWorkspaceIntent.SubmitDockCommand,
            -> Unit
            is ArWorkspaceIntent.OpenDockDiff -> {
                // 真数据链：OpenDockDiff reducer 先行置面板态（面板立即开），此处拉真 diff
                // 成功后 DockFilesReceived 覆写 dock snapshot files；失败静默（空态兜底，不打断用户）
                val sessionId = snapshot.currentSession?.id
                if (sessionId != null) {
                    viewModelScope.launch {
                        repository.loadTurnDiffs(sessionId, intent.messageId)
                            .onSuccess { diffs ->
                                _localState.update {
                                    ArWorkspaceReducer.reduce(
                                        it,
                                        ArWorkspaceIntent.DockFilesReceived(
                                            diffs.map { d ->
                                                ArDockFile(
                                                    path = d.filePath,
                                                    content = d.after,
                                                    before = d.before,
                                                    after = d.after,
                                                )
                                            },
                                        ),
                                    )
                                }
                            }
                    }
                }
            }
            else -> return false
        }
        return true
    }

    private fun handleBoardIntent(intent: ArWorkspaceIntent, snapshot: ArWorkspaceUiState): Boolean {
        when (intent) {
            is ArWorkspaceIntent.OpenBoard -> {
                navigateToScreen(ArBoardKey)
                loadProjectCenterUsage(snapshot.currentWorkspace)
            }
            is ArWorkspaceIntent.ProjectCenterRefreshUsage ->
                if (intent.workspaceId == snapshot.currentWorkspace.id) {
                    loadProjectCenterUsage(snapshot.currentWorkspace)
                } else Unit
            // 文档中心行点击：翻译为统一阅读壳请求，读正文 + 标记已读的副作用在 handleReaderIntent。
            is ArWorkspaceIntent.BoardPaneOpenDoc -> {
                processIntent(
                    ArWorkspaceIntent.OpenReader(
                        ArReaderRequest.DocCenter(
                            projectId = snapshot.currentWorkspace.id,
                            docId = intent.item.docId,
                            title = intent.item.title,
                        ),
                    )
                )
            }
            is ArWorkspaceIntent.AddNewRequirement -> launchWithFailureToast {
                repository.addRequirement(
                    snapshot.currentWorkspace.id,
                    title = intent.title,
                    summary = intent.summary,
                    detail = intent.detail,
                    status = intent.status,
                    type = intent.type,
                )
            }
            is ArWorkspaceIntent.UpdateRequirement -> {
                viewModelScope.launch {
                    repository.updateRequirement(intent.requirement, intent.revisionNote)
                        .onSuccess {
                            _localState.update {
                                if (it.activeRequirementDrawer?.id == intent.requirement.id) {
                                    it.copy(activeRequirementDrawer = intent.requirement)
                                } else it
                            }
                            // 保存成功后重拉全量详情（推进修订记录 + 刷新长文；观察流回流也会按新 updatedAt 触发）
                            loadRequirementDetail(intent.requirement.id)
                        }
                        .onFailure { emitErrorToast(it) }
                }
            }
            is ArWorkspaceIntent.SaveRequirementChanges -> {
                viewModelScope.launch {
                    // ① 字段修订：只有字段草稿非空才提交；此时才要求修订说明。失败即中止，不继续验收。
                    if (intent.staged != null) {
                        repository.updateRequirement(intent.staged, intent.revisionNote)
                            .onSuccess {
                                _localState.update { state ->
                                    if (state.activeRequirementDrawer?.id == intent.staged.id) {
                                        state.copy(activeRequirementDrawer = intent.staged)
                                    } else state
                                }
                                loadRequirementDetail(intent.staged.id)
                            }
                            .onFailure {
                                emitErrorToast(it)
                                return@launch
                            }
                    }
                    // ② 验收决定：必须在字段落库之后提交，卡此时才处于 DONE；core 自带修订行，不需要用户说明。
                    when (val decision = intent.reviewDecision) {
                        null -> Unit
                        is ArReviewDecision.Approved ->
                            repository.approveRequirement(intent.requirementId, LOCAL_REVIEWER)
                                .onSuccess { applyReviewResult(it) }
                                .onFailure { emitErrorToast(it) }
                        is ArReviewDecision.Rejected -> {
                            if (decision.reason.isBlank()) {
                                // VM 防御层：UI 弹窗已禁空提交，这里仍拦一次，绝不发无原因驳回。
                                emitErrorToast(
                                    IllegalArgumentException(getString(Res.string.ar_task_drawer_reject_reason_required)),
                                )
                            } else {
                                repository.rejectRequirement(intent.requirementId, LOCAL_REVIEWER, decision.reason.trim())
                                    .onSuccess { applyReviewResult(it) }
                                    .onFailure { emitErrorToast(it) }
                            }
                        }
                    }
                }
            }
            is ArWorkspaceIntent.LoadRequirementDetail -> {
                loadRequirementDetail(intent.requirementId)
            }
            is ArWorkspaceIntent.StartRequirementPlanning -> {
                viewModelScope.launch {
                    runCatching {
                        getString(Res.string.ar_task_drawer_plan_message, intent.title, intent.requirementId)
                    }.onSuccess { message ->
                        // 关闭详情页覆盖层：会话即将接管视口，留在原地会盖住新建会话（还得手动返回）
                        _localState.update {
                            it.copy(activeRequirementDrawer = null)
                        }
                        submitNewWorkSessionPrompt(message, snapshot)
                    }.onFailure { emitErrorToast(it) }
                }
            }
            is ArWorkspaceIntent.ApproveRequirement -> {
                viewModelScope.launch {
                    val result = repository.approveRequirement(intent.requirementId, LOCAL_REVIEWER)
                    result.onSuccess { applyReviewResult(it) }.onFailure { emitErrorToast(it) }
                    _localState.update {
                        ArWorkspaceReducer.reduce(it, ArWorkspaceIntent.ReviewFinished(intent.requirementId, result.isSuccess))
                    }
                }
            }
            is ArWorkspaceIntent.RejectRequirement -> {
                if (intent.reason.isBlank()) {
                    // VM 守卫：空原因绝不发请求（UI 弹窗也已禁提交）；Reducer 已置的在途标记立即复位。
                    _localState.update {
                        ArWorkspaceReducer.reduce(it, ArWorkspaceIntent.ReviewFinished(intent.requirementId, false))
                    }
                    viewModelScope.launch {
                        emitErrorToast(IllegalArgumentException(getString(Res.string.ar_task_drawer_reject_reason_required)))
                    }
                    return true
                }
                viewModelScope.launch {
                    val result = repository.rejectRequirement(intent.requirementId, LOCAL_REVIEWER, intent.reason.trim())
                    result.onSuccess { applyReviewResult(it) }.onFailure { emitErrorToast(it) }
                    _localState.update {
                        ArWorkspaceReducer.reduce(it, ArWorkspaceIntent.ReviewFinished(intent.requirementId, result.isSuccess))
                    }
                }
            }
            is ArWorkspaceIntent.LoadRequirementPlans -> {
                viewModelScope.launch {
                    val result = repository.getRequirementPlans(snapshot.currentWorkspace.id, intent.requirementId)
                    _localState.update {
                        ArWorkspaceReducer.reduce(
                            it,
                            ArWorkspaceIntent.RequirementPlansLoaded(intent.requirementId, result.getOrDefault(emptyList())),
                        )
                    }
                    result.onFailure { emitErrorToast(it) }
                }
            }
            is ArWorkspaceIntent.DeleteRequirement -> {
                viewModelScope.launch {
                    repository.deleteRequirement(intent.requirementId)
                        .onSuccess {
                            _localState.update {
                                if (it.activeRequirementDrawer?.id == intent.requirementId) {
                                    it.copy(activeRequirementDrawer = null)
                                } else it
                            }
                        }
                        .onFailure { emitErrorToast(it) }
                }
            }
            // 实现中: 文档中心（ArUI Fake 退役，待接真）
            is ArWorkspaceIntent.AddDocument,
            is ArWorkspaceIntent.DeleteDocument,
            is ArWorkspaceIntent.ReviseDocument -> Unit
            else -> return false
        }
        return true
    }

    /**
     * 按需拉取需求全量详情（含修订记录 / 长文），供抽屉编辑与修订区渲染。
     * 拉取失败静默降级：抽屉沿用观察流概要，修订区留空、长文为空。
     */
    private fun loadRequirementDetail(requirementId: String) {
        viewModelScope.launch {
            repository.getRequirementDetail(requirementId)
                .onSuccess { detail ->
                    _localState.update {
                        if (it.activeRequirementDrawer?.id == requirementId) {
                            it.copy(activeRequirementDetail = detail)
                        } else it
                    }
                }
                // 详情页要等这份完整内容才能保存（缺失时禁止保存以免覆盖长文）：读取失败必须说清楚，
                // 否则用户面对「正在读取完整内容」的常驻提示只会一直重试。
                .onFailure { emitErrorToast(it) }
        }
    }

    /** 验收结果回填抽屉（观察流随后按 REQUIREMENTS_CHANGED 整表刷新，此处消除刷新前的空窗）。 */
    private fun applyReviewResult(result: ArRequirementItem) {
        _localState.update { state ->
            state.copy(
                activeRequirementDrawer = state.activeRequirementDrawer?.takeIf { it.id == result.id }?.let { current ->
                    current.copy(status = result.status, review = result.review, updatedAt = result.updatedAt)
                } ?: state.activeRequirementDrawer,
                activeRequirementDetail = state.activeRequirementDetail?.takeIf { it.id == result.id }?.let { current ->
                    current.copy(
                        status = result.status,
                        review = result.review,
                        reports = result.reports,
                        updatedAt = result.updatedAt,
                    )
                } ?: state.activeRequirementDetail,
            )
        }
    }

    private fun handleRuntimeIntent(intent: ArWorkspaceIntent): Boolean {
        when (intent) {
            // 实现中: 运行时工具链（ArUI Fake 退役，待接真）
            ArWorkspaceIntent.CheckRuntimeEnvironment,
            ArWorkspaceIntent.StartInstallTools,
            ArWorkspaceIntent.RetryInstallTools -> Unit
            else -> return false
        }
        return true
    }

    /** 助理模式三域（任务 / 身份 / 密码）副作用：人设与「站点 → 凭证」层级 CRUD（Tab 切换 / 任务详情为 Reducer 纯状态） */
    private fun handleAssistantIntent(intent: ArWorkspaceIntent): Boolean {
        when (intent) {
            // 占位主聊点击：幂等确保主聊存在并选中（防重入复用 [ensureMainChatJob]）
            ArWorkspaceIntent.EnsureMainChat -> {
                if (ensureMainChatJob?.isActive == true) return true
                ensureMainChatJob = viewModelScope.launch {
                    repository.createSession(null, "主要聊天", ArSessionType.ASSISTANT_MAIN)
                        .onSuccess { main ->
                            _localState.update {
                                it.copy(
                                    currentSession = main,
                                    appMode = ArAppMode.CHAT,
                                    sessionListMode = ArAppMode.CHAT,
                                )
                            }
                            navigateToScreen(ArWorkspaceKey)
                        }
                        .onFailure { emitErrorToast(it) }
                }
            }
            // 实现中: 助理人设/密码域（ArUI Fake 退役，待接真）
            is ArWorkspaceIntent.UpdateAssistantPersona,
            is ArWorkspaceIntent.AddAssistantCredentialSite,
            is ArWorkspaceIntent.UpdateAssistantCredentialSite,
            is ArWorkspaceIntent.DeleteAssistantCredentialSite,
            is ArWorkspaceIntent.AddAssistantCredential,
            is ArWorkspaceIntent.UpdateAssistantCredential,
            is ArWorkspaceIntent.DeleteAssistantCredential -> Unit
            else -> return false
        }
        return true
    }

    @OptIn(ExperimentalUuidApi::class)
    private fun submitHomePrompt(prompt: String, snapshot: ArWorkspaceUiState) {
        val promptText = prompt.trim()
        val pastedTexts = snapshot.pendingPastedTexts
        val images = snapshot.pendingImages
        val attachments = snapshot.pendingAttachments
        // 修复：空文本但带粘贴大文本 / 图片 / 文件附件时同样允许发送
        // （原 promptText.isEmpty() 直接 return 会丢弃仅贴图 / 仅贴大文本的提交）
        if (promptText.isEmpty() && pastedTexts.isEmpty() && images.isEmpty() && attachments.isEmpty()) return
        _localState.update {
            it.copy(
                homeDraft = "",
                pendingAttachments = emptyList(),
                pendingImages = emptyList(),
                pendingPastedTexts = emptyList(),
            )
        }
        val listMode = snapshot.sessionListMode
        // 首发乐观回显：稳定消息 ID 发送时即定（core 落库沿用该 ID），发送链路（建会话 → 工作区解析
        // → 落库 → 快照回查）未返回前气泡已在界面上；core 快照出现同 ID 后由对齐器撤下本地副本。
        val messageId = "msg_${Uuid.random()}"
        if (listMode == ArAppMode.CHAT) {
            // 助理旁聊：core createAssistantConversation 要求非空标题，沿用回退链
            // 正文前 18 字 → 首条粘贴文本首行前 18 字 → 首图名 → 会话标题/工作区名
            val firstPastedLine = pastedTexts.firstOrNull()?.text?.lineSequence()?.firstOrNull()?.take(18)
            val firstImageName = images.firstOrNull()?.name
            val title = promptText.take(18)
                .ifBlank { firstPastedLine.orEmpty() }
                .ifBlank { firstImageName.orEmpty() }
                .ifBlank { snapshot.currentSession?.title.orEmpty() }
            viewModelScope.launch {
                repository.createSession(null, title, ArSessionType.ASSISTANT_SIDE)
                    .onSuccess { newSideChat ->
                        _localState.update {
                            it.copy(
                                currentSession = newSideChat,
                                appMode = ArAppMode.CHAT,
                                sessionListMode = ArAppMode.CHAT,
                            )
                        }
                        navigateToScreen(ArWorkspaceKey)
                        postOptimisticUserMessage(newSideChat.id, messageId, promptText, pastedTexts, images)
                        sendConversationMessage(
                            newSideChat.id, promptText, snapshot, attachments, pastedTexts, images,
                            messageId = messageId,
                        )
                    }
                    .onFailure { emitErrorToast(it) }
            }
        } else {
            submitNewWorkSessionPrompt(promptText, snapshot, attachments, pastedTexts, images, messageId)
        }
    }

    /**
     * 新建工作会话并发首条消息：首页 WORK 首发与详情页「制定开发计划」共用。
     *
     * 只负责「建会话 → 乐观用户气泡 → 发送 → 切 WORKSPACE」核心段，首页草稿清理 / 附件草稿读取
     * 仍留在 [submitHomePrompt]；[messageId] 由调用方给定（首页沿用既有稳定 ID），新入口缺省时生成。
     */
    @OptIn(ExperimentalUuidApi::class)
    private fun submitNewWorkSessionPrompt(
        promptText: String,
        snapshot: ArWorkspaceUiState,
        attachments: List<FileAttachment> = emptyList(),
        pastedTexts: List<PastedTextAttachment> = emptyList(),
        images: List<ImageAttachment> = emptyList(),
        messageId: String = "msg_${Uuid.random()}",
    ) {
        val currentWs = snapshot.currentWorkspace
        // WORK 传空标题：仓储保留 core 默认标题，首条消息后由 SessionTitleService 自动命名
        viewModelScope.launch {
            repository.createSession(currentWs.id, "", ArSessionType.WORK)
                .onSuccess { newSession ->
                    _localState.update {
                        it.copy(
                            currentSession = newSession,
                            appMode = ArAppMode.AGENT,
                            sessionListMode = ArAppMode.AGENT,
                        )
                    }
                    navigateToScreen(ArWorkspaceKey)
                    postOptimisticUserMessage(newSession.id, messageId, promptText, pastedTexts, images)
                    sendConversationMessage(
                        newSession.id, promptText, snapshot, attachments, pastedTexts, images,
                        messageId = messageId,
                    )
                }
                .onFailure { emitErrorToast(it) }
        }
    }

    /**
     * 首页首发乐观气泡：与 core 落库后 `projectUserMessage` 的投影口径一致——
     * 正文取 `PromptComposer.parse(compose(text, pastedTexts))` 的主指令（卡片化粘贴文本原样回填），
     * 图片走缩略图模型。只做显示，不参与任何持久化（[messageId] 是 core 的落库 ID）。
     */
    private fun postOptimisticUserMessage(
        sessionId: String,
        messageId: String,
        text: String,
        pastedTexts: List<PastedTextAttachment>,
        images: List<ImageAttachment>,
    ) {
        val parsed = PromptComposer.parse(PromptComposer.compose(text, pastedTexts))
        val optimistic = ArMessageItem(
            id = messageId,
            isUser = true,
            authorName = "You",
            content = parsed.instruction,
            timestamp = TimeFormatter.formatShortTime(currentTimeMillis()),
            messageId = messageId,
            userImages = images.map { ArUserImageAttachment(name = it.name, url = it.base64DataUrl) },
            userPastedTexts = parsed.pastedTexts,
        )
        _localState.update {
            ArWorkspaceReducer.reduce(it, ArWorkspaceIntent.PostOptimisticUserMessage(sessionId, optimistic))
        }
    }


    private fun loadUsageStatistics() {
        viewModelScope.launch {
            repository.getUsageStatistics()
                .onSuccess { stats -> _localState.update { it.copy(usageStatistics = stats) } }
                .onFailure { emitErrorToast(it) }
        }
    }

    /**
     * 项目中心「项目消耗」：进项目中心页 / 手动刷新共用。Reducer 先置 loading 清 error，
     * 回包带 workspaceId 防陈旧；失败写 projectCenterUsageError 并经统一 Toast 通道上浮。
     *
     * 冷启动时 uiState 的 currentWorkspace 由 workspaces 流投影同步，_localState 仍留占位 ID；
     * 刷新时把已解析工作区带入 _localState，Reducer 的 workspaceId 防陈旧校验才不会误丢真回包。
     */
    private fun loadProjectCenterUsage(workspace: ArWorkspaceItem) {
        val workspaceId = workspace.id
        if (workspaceId.isBlank()) return
        _localState.update {
            ArWorkspaceReducer.reduce(
                it.copy(currentWorkspace = workspace),
                ArWorkspaceIntent.ProjectCenterRefreshUsage(workspaceId),
            )
        }
        viewModelScope.launch {
            repository.getProjectUsageStatistics(workspaceId)
                .onSuccess { stats ->
                    _localState.update {
                        ArWorkspaceReducer.reduce(it, ArWorkspaceIntent.ProjectUsageLoaded(workspaceId, stats))
                    }
                }
                .onFailure { error ->
                    _localState.update {
                        ArWorkspaceReducer.reduce(
                            it,
                            ArWorkspaceIntent.ProjectUsageFailed(workspaceId, error.message ?: "操作失败"),
                        )
                    }
                    emitErrorToast(error)
                }
        }
    }

    private suspend fun sendConversationMessage(
        conversationId: String,
        text: String,
        state: ArWorkspaceUiState,
        attachments: List<FileAttachment> = emptyList(),
        pastedTexts: List<PastedTextAttachment> = emptyList(),
        images: List<ImageAttachment> = emptyList(),
        messageId: String? = null,
    ) {
        val input = text.trim()
        if (input.isEmpty() && attachments.isEmpty() && pastedTexts.isEmpty() && images.isEmpty()) return
        // 图片能力门禁（剔除放行）：模型不支持图片时剔除图片附件（不拒发、不崩溃），给一次性轻提示；
        // 支持图片或无图片时清空提示条。文本（含粘贴大文本标签）与其他文件附件照常发送。
        val model = findModelOption(
            resolveArEffectiveModel(state.currentModel, state.settingsData.providers),
            state.settingsData.providers,
        )
        val stripped = images.isNotEmpty() && model != null && !model.supportsImages
        val keptImages = if (stripped) emptyList<ImageAttachment>() else images
        _localState.update { cur ->
            when {
                stripped && model != null -> cur.copy(imageStrippedNotice = model.name)
                cur.imageStrippedNotice != null -> cur.copy(imageStrippedNotice = null)
                else -> cur
            }
        }
        val promptInput = buildPromptInput(input, state, attachments, pastedTexts, keptImages, messageId)
        // ST4 发送在途：置位 isSending（会话流尾「工作中」指示覆盖「已提交、turn 未开始」空窗）。
        // sendMessage 返回≠turnStarted 快照到达：成功路径粘住到 core run 快照确认再撤，
        // 失败 / 异常路径仍立即撤（turn 级运行态由 core 快照接棒，两者并集驱动指示）。
        _localState.update { it.copy(sendingSessionIds = it.sendingSessionIds + conversationId) }
        var awaitingConfirmation = false
        try {
            repository.sendMessage(conversationId, promptInput)
                .onSuccess { awaitingConfirmation = true }
                .onFailure { failure ->
                    emitErrorToast(failure)
                    // 首发乐观气泡在发送失败时必须撤下：core 没有接纳这条消息，留着就是假成功
                    // （错误条 + toast 已给出失败反馈，气泡只剩误导）。
                    messageId?.let { failedId ->
                        _localState.update {
                            ArWorkspaceReducer.reduce(it, ArWorkspaceIntent.SettleOptimisticUserMessage(conversationId, failedId))
                        }
                    }
                    // 直发失败：core 快照无 errorMessage（turn 未启动），本地补一条输入框上方可关错误条
                    // （与 toast 并存，可经 DismissConversationFeedback 清除；会话重启 / 重发成功自然清零）
                    _localState.update { cur ->
                        cur.copy(
                            localSendFeedbacks = cur.localSendFeedbacks + (
                                conversationId to ArConversationFeedback(
                                    id = "local-send-$conversationId",
                                    summary = failure.message ?: getString(Res.string.ar_error_send_failed),
                                    diagnostic = failure.stackTraceToString(),
                                )
                            ),
                        )
                    }
                }
            if (awaitingConfirmation) awaitRunConfirmation(conversationId)
        } finally {
            // 成功路径由 awaitRunConfirmation 收尾；失败 / 异常保持现状即时撤下
            if (!awaitingConfirmation) {
                _localState.update { it.copy(sendingSessionIds = it.sendingSessionIds - conversationId) }
            }
        }
    }

    /**
     * 发送成功后等 core run 快照接棒撤 isSending：isRunning==true（turnStarted）或 feedback!=null（错误快照）算确认。
     * 共享流 replay=1，重复订阅开销可接受；会话删除导致流静默完成 / core 异常 / 超时都按未确认收尾，
     * 保证不会永久卡在「工作中」（确认流异常不另报 Toast：发送结果本身已处理）。
     */
    private suspend fun awaitRunConfirmation(conversationId: String) {
        try {
            withTimeout(runConfirmationTimeoutMs) {
                repository.observeConversationRun(conversationId)
                    .map { it.isRunning || it.feedback != null }
                    .firstOrNull { it }
            }
        } catch (failure: TimeoutCancellationException) {
            // 10s 兜底：core 无快照也要撤
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Throwable) {
            // 观察流异常等同未确认：照常撤下，不冒泡覆盖发送结果
        } finally {
            _localState.update { it.copy(sendingSessionIds = it.sendingSessionIds - conversationId) }
        }
    }

    private fun buildPromptInput(
        text: String,
        state: ArWorkspaceUiState,
        attachments: List<FileAttachment>,
        pastedTexts: List<PastedTextAttachment> = emptyList(),
        images: List<ImageAttachment> = emptyList(),
        messageId: String? = null,
    ): ChatPromptInput {
        val effectiveModel = resolveArEffectiveModel(state.currentModel, state.settingsData.providers)
        val modelOption = findModelOption(effectiveModel, state.settingsData.providers)
        val thinkingLevel = resolveReasoningForModel(effectiveModel, state.currentReasoning, state.settingsData.providers)
            .takeIf { it.isNotBlank() }
        // 用户主指令在前，粘贴大文本以 <pasted_text> 标签追加在后
        val finalText = PromptComposer.compose(text, pastedTexts)
        // 图片 → FileAttachment 并入 attachments（core 侧统一按文件块下发）
        val imageAttachments = images.map { FileAttachment(name = it.name, mimeType = it.mimeType, bytes = it.bytes) }
        return ChatPromptInput(
            text = finalText,
            model = modelOption,
            // 写侧：下发当前计划审批档位（manual→APPROVAL），杜绝 agent=null 被 Core 兜底 AUTONOMOUS 静默重置人工审批态
            agent = state.currentPlanApproval.toCoreAgentOption(),
            thinkingLevel = thinkingLevel,
            attachments = attachments + imageAttachments,
            apiKeyId = state.currentApiKeyId,
            messageId = messageId,
        )
    }

    private suspend fun persistConversationSettings(
        sessionId: String,
        state: ArWorkspaceUiState,
        draftTextOverride: String? = null,
    ): Result<Unit> {
        // 延迟落库（草稿防抖 / 切会话冲刷）执行时全局 current* 可能已属于别的会话：
        // 读本会话快照，避免 core 整列覆盖写把别的会话模型 / Key / 档位串写进来。
        // 快照缺失（如新会话首条消息）才回落全局 current*，维持原行为。
        val settings = state.sessionComposerSettings[sessionId]
        val effectiveModel = resolveArEffectiveModel(settings?.model ?: state.currentModel, state.settingsData.providers)
        val modelOption = findModelOption(effectiveModel, state.settingsData.providers)
        val draft = draftTextOverride ?: state.sessionDrafts[sessionId] ?: ""
        return repository.updateConversationSettings(
            sessionId,
            UpdateConversationSettingsInput(
                model = modelOption,
                // 写侧：下发当前计划审批档位（manual→APPROVAL）。updateConversationSettings 是整列覆盖写，
                // agent=null 会把会话静默重置为 AUTONOMOUS，故此处与 model/apiKey/thinking/draft 一同落库
                agent = (settings?.planApproval ?: state.currentPlanApproval).toCoreAgentOption(),
                apiKeyId = settings?.apiKeyId ?: state.currentApiKeyId,
                thinkingLevel = (settings?.reasoning ?: state.currentReasoning).takeIf { it.isNotBlank() },
                draftText = draft,
            ),
        )
    }

    private fun hydrateFromSession(
        local: ArWorkspaceUiState,
        session: ArSessionItem,
        workspace: ArWorkspaceItem,
        settings: ArSettingsData,
    ): ArWorkspaceUiState {
        val model = resolveArEffectiveModel(
            session.modelId ?: local.currentModel.ifBlank { workspace.model },
            settings.providers,
        )
        val reasoning = resolveReasoningForModel(
            modelId = model,
            memoryLevel = session.thinkingLevel ?: local.currentReasoning.ifBlank { workspace.reasoning },
            providers = settings.providers,
        )
        // 会话落库 key 须归属当前模型供应商才优先（跨供应商 key 会被 core 归属校验回落，UI 提前对齐）；
        // 不属于则忽略，走联动口径（per-provider 记忆 → 供应商默认 key）
        val keyId = resolveArApiKeySelection(
            modelIdOrName = model,
            providers = settings.providers,
            remembered = local.selectedApiKeyIds,
            persistedKey = session.apiKeyId,
        )
        // 草稿回填守卫：MVI 已显式清空（发送过）的会话一律不采用 core 的 draftText——
        // 发送瞬间 core 投影可能仍是已发送原文（清空写与发送链路并行），无条件回填会把原文灌回输入框。
        // 只有 core 投影确认该会话草稿为空后，标记才释放、恢复正常回填语义。
        val draftCleared = session.id in local.clearedDrafts
        val nextDrafts = when {
            draftCleared -> local.sessionDrafts
            session.draftText.isNotEmpty() && session.id !in local.sessionDrafts ->
                local.sessionDrafts + (session.id to session.draftText)
            else -> local.sessionDrafts
        }
        val nextClearedDrafts = if (draftCleared && session.draftText.isEmpty()) {
            local.clearedDrafts - session.id
        } else {
            local.clearedDrafts
        }
        return local.copy(
            currentModel = model,
            currentReasoning = reasoning,
            currentApiKeyId = keyId,
            currentApiKey = resolveArApiKeyName(keyId, settings.providers) ?: "",
            currentPlanApproval = session.planApprovalMode ?: workspace.planApprovalMode,
            sessionDrafts = nextDrafts,
            clearedDrafts = nextClearedDrafts,
            sessionComposerSettings = local.sessionComposerSettings + (
                session.id to ArSessionComposerSettings(
                    model,
                    reasoning,
                    keyId,
                    session.planApprovalMode ?: workspace.planApprovalMode,
                )
            ),
        )
    }

    private fun findModelOption(modelIdOrName: String, providers: List<ProviderConfig>): ModelOption? =
        providers.asSequence()
            .flatMap { it.models.asSequence() }
            .firstOrNull { it.id == modelIdOrName || it.providerModelId == modelIdOrName || it.name == modelIdOrName }

    private fun resolveReasoningForModel(
        modelId: String,
        memoryLevel: String?,
        providers: List<ProviderConfig>,
    ): String {
        val provider = providers.firstOrNull { p ->
            p.models.any { it.id == modelId || it.providerModelId == modelId || it.name == modelId }
        }
        val model = provider?.models?.firstOrNull {
            it.id == modelId || it.providerModelId == modelId || it.name == modelId
        }
        if (model == null) return memoryLevel ?: "MEDIUM"
        val providerLevels = provider.reasoningLevels.ifEmpty {
            model.reasoningLevels.associateWith { it.lowercase() }
        }
        val menu = ReasoningMenu.derive(providerLevels, model.reasoningLevels)
        // 该模型没有推理档位 → 返回空白：发送侧 omit reasoning（不把上一个模型的档位名字带过去，
        // 也不编造 "NONE" 作为假档位；会话落库 thinkingLevel 随之为 null）
        if (menu.isEmpty()) return ""
        return ReasoningMenu.resolve(memoryLevel, menu) ?: memoryLevel ?: "NONE"
    }

    @OptIn(ExperimentalUuidApi::class)
    private fun submitRollback(key: ArInteractionKey, text: String? = null) {
        val state = uiState.value
        val draft = state.rollbackDraft ?: return
        if (state.currentSession?.id != key.conversationId || draft.targetMessageId != key.requestId ||
            state.run.isRunning || draft.submitting || draft.text.isBlank()
        ) return
        val draftText = text ?: draft.text
        val messageId = draft.inputMessageId ?: Uuid.random().toString()
        val started = ArWorkspaceIntent.RollbackStarted(key, messageId)
        _localState.update { ArWorkspaceReducer.reduce(it, started) }
        viewModelScope.launch {
            var accepted = false
            try {
                val input = buildPromptInput(draftText.trim(), state, emptyList(), messageId = messageId)
                accepted = repository.rollbackAndSend(key.conversationId, key.requestId, input).isSuccess
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
            } finally {
                val finished = ArWorkspaceIntent.RollbackFinished(key, messageId, accepted)
                _localState.update { ArWorkspaceReducer.reduce(it, finished) }
            }
        }
    }

    private fun submitInteraction(
        key: ArInteractionKey,
        triageAsQuestion: Boolean = false,
        /** 失败分流钩子：返回 true 表示已自行处理（如标记失效），不再写可重试失败态。 */
        onFailure: ((Throwable?) -> Boolean)? = null,
        submit: suspend () -> Result<Unit>,
    ) {
        if (key in _localState.value.interactions.submitting) return
        _localState.update { ArWorkspaceReducer.reduce(it, ArWorkspaceIntent.InteractionStarted(key)) }
        viewModelScope.launch {
            val result = submit()
            if (result.isSuccess) {
                _localState.update {
                    ArWorkspaceReducer.reduce(it, ArWorkspaceIntent.InteractionFinished(key, success = true))
                }
                return@launch
            }
            val error = result.exceptionOrNull()
            if (onFailure?.invoke(error) == true) return@launch
            if (!triageAsQuestion) {
                _localState.update {
                    ArWorkspaceReducer.reduce(
                        it,
                        ArWorkspaceIntent.InteractionFinished(key, success = false, reason = error?.message),
                    )
                }
                return@launch
            }
            // 提问失败：先问 core 是否仍有挂起，再决定「已失效」还是「可重试」
            val readResult = runCatching { repository.getPendingQuestion(key.conversationId) }
            if (readResult.isFailure) {
                // 真相不可判定：按可重试处理，显示原始错误，绝不误撤卡
                _localState.update {
                    ArWorkspaceReducer.reduce(it, ArWorkspaceIntent.InteractionFinished(key, false, error?.message))
                }
                return@launch
            }
            when (val outcome = ArQuestionFailureTriage.decide(readResult.getOrNull(), error)) {
                is ArQuestionFailureOutcome.Expired ->
                    _localState.update { ArWorkspaceReducer.reduce(it, ArWorkspaceIntent.InteractionExpired(key)) }
                is ArQuestionFailureOutcome.Retained ->
                    _localState.update {
                        ArWorkspaceReducer.reduce(
                            it,
                            ArWorkspaceIntent.InteractionFinished(key, success = false, reason = outcome.reason),
                        )
                    }
            }
        }
    }

    // ───── 托管工作区（worktree）抽屉与写操作副作用 ─────

    private fun handleWorktreeIntent(intent: ArWorkspaceIntent, snapshot: ArWorkspaceUiState): Boolean {
        when (intent) {
            ArWorkspaceIntent.OpenWorktreeDrawer,
            ArWorkspaceIntent.RefreshWorktreeData -> loadWorktreeData(_localState.value.currentWorkspace.id)
            ArWorkspaceIntent.CloseWorktreeDrawer -> cancelWorktreeWork()
            is ArWorkspaceIntent.SelectWorktreeTab,
            is ArWorkspaceIntent.RequestArchiveWorkspace,
            is ArWorkspaceIntent.RequestRestoreWorkspace,
            ArWorkspaceIntent.DismissWorktreeConfirm,
            is ArWorkspaceIntent.RequestCreateBranch,
            is ArWorkspaceIntent.UpdateBranchName,
            ArWorkspaceIntent.DismissCreateBranch -> Unit // Reducer 纯状态转换已处理
            ArWorkspaceIntent.ConfirmArchiveWorkspace -> {
                val wsId = _localState.value.worktree.pendingArchiveWorkspaceId ?: return true
                if (worktreeWriteInFlight) return true
                worktreeWriteInFlight = true
                viewModelScope.launch {
                    try {
                        repository.archiveWorkspace(
                            wsId,
                            ArchiveWorkspaceInput(requestId = nextWorktreeRequestId(), confirmDiscardIgnored = false),
                        ).onSuccess { op ->
                            _localState.update { it.copy(worktree = it.worktree.copy(pendingArchiveWorkspaceId = null)) }
                            startTrackingOperation(op.id)
                        }.onFailure { e ->
                            if (e is CancellationException) throw e
                            emitErrorToast(e)
                        }
                    } finally {
                        worktreeWriteInFlight = false
                    }
                }
            }
            ArWorkspaceIntent.ConfirmRestoreWorkspace -> {
                val wsId = _localState.value.worktree.pendingRestoreWorkspaceId ?: return true
                if (worktreeWriteInFlight) return true
                worktreeWriteInFlight = true
                viewModelScope.launch {
                    try {
                        repository.restoreWorkspace(wsId, RestoreWorkspaceInput(requestId = nextWorktreeRequestId()))
                            .onSuccess { op ->
                                _localState.update { it.copy(worktree = it.worktree.copy(pendingRestoreWorkspaceId = null)) }
                                startTrackingOperation(op.id)
                            }
                            .onFailure { e ->
                                if (e is CancellationException) throw e
                                emitErrorToast(e)
                            }
                    } finally {
                        worktreeWriteInFlight = false
                    }
                }
            }
            ArWorkspaceIntent.ConfirmCreateBranch -> {
                val wt = _localState.value.worktree
                val wsId = wt.branchDialogWorkspaceId ?: return true
                val name = wt.branchDialogName.trim()
                if (name.isEmpty()) return true
                if (worktreeWriteInFlight) return true
                val info = wt.workspaces.firstOrNull { it.workspace.id == wsId } ?: return true
                val head = info.headOid
                    ?: return true // 无 headOid 不发起调用
                worktreeWriteInFlight = true
                viewModelScope.launch {
                    try {
                        repository.createWorkspaceBranch(
                            wsId,
                            CreateWorkspaceBranchInput(
                                name = name,
                                expectedHead = head,
                                expectedGeneration = info.workspace.generation,
                            ),
                        ).onSuccess {
                            _localState.update {
                                it.copy(worktree = it.worktree.copy(branchDialogWorkspaceId = null, branchDialogName = ""))
                            }
                            val gen = worktreeGeneration
                            val workspacesJob = loadWorktreeWorkspaces(_localState.value.currentWorkspace.id, gen)
                            // 等列表刷新写回后再刷新状态条（后者会自增代次，避免作废刚发起的列表刷新）
                            workspacesJob.join()
                            if (gen == worktreeGeneration) {
                                _localState.value.currentSession?.id?.let(::loadConversationWorkspace)
                            }
                        }.onFailure { e ->
                            if (e is CancellationException) throw e
                            emitErrorToast(e)
                        }
                    } finally {
                        worktreeWriteInFlight = false
                    }
                }
            }
            is ArWorkspaceIntent.CancelWorktreeOperation -> {
                if (worktreeWriteInFlight) return true
                worktreeWriteInFlight = true
                viewModelScope.launch {
                    try {
                        repository.cancelWorkspaceOperation(intent.operationId)
                            .onSuccess { loadWorktreeOperations(_localState.value.currentWorkspace.id, worktreeGeneration) }
                            .onFailure { e ->
                                if (e is CancellationException) throw e
                                emitErrorToast(e)
                            }
                    } finally {
                        worktreeWriteInFlight = false
                    }
                }
            }
            is ArWorkspaceIntent.ToggleOperationLog -> handleOperationLog(intent.operationId)
            is ArWorkspaceIntent.RetryWorkspaceOperation -> handleRetryOperation(intent.operationId)
            ArWorkspaceIntent.SaveEnvironment -> handleSaveEnvironment(snapshot)
            is ArWorkspaceIntent.RunEnvironmentAction -> handleRunEnvironmentAction(intent.actionId)
            ArWorkspaceIntent.SaveWorktreeSettings -> handleSaveWorktreeSettings()
            is ArWorkspaceIntent.ToggleConversationPinned -> {
                val item = snapshot.sessions.firstOrNull { it.id == intent.sessionId }
                    ?: snapshot.allWorkSessions.firstOrNull { it.id == intent.sessionId }
                    ?: return true
                launchWithFailureToast { repository.setConversationPinned(intent.sessionId, !item.pinned) }
            }
            is ArWorkspaceIntent.ArchiveConversation -> {
                viewModelScope.launch {
                    repository.setConversationArchived(intent.sessionId, true, nextWorktreeRequestId())
                        .onSuccess {
                            if (intent.sessionId == _localState.value.currentSession?.id) {
                                exitCurrentSessionToHome(intent.sessionId)
                            }
                        }
                        .onFailure { e ->
                            if (e is CancellationException) throw e
                            emitErrorToast(e)
                        }
                }
            }
            is ArWorkspaceIntent.RestoreArchivedConversation -> {
                viewModelScope.launch {
                    repository.setConversationArchived(intent.sessionId, false, nextWorktreeRequestId())
                        .onFailure { e ->
                            if (e is CancellationException) throw e
                            emitErrorToast(e)
                        }
                }
            }
            else -> return false
        }
        return true
    }

    /** 保存当前环境的默认安装脚本；版本冲突时保留草稿、刷新最新列表并标记冲突，不自动重试。 */
    private fun handleSaveEnvironment(snapshot: ArWorkspaceUiState) {
        if (worktreeWriteInFlight) return
        val projectId = snapshot.currentWorkspace.id
        val env = _localState.value.worktree.environments.firstOrNull() ?: return
        val workspaceId = _localState.value.worktree.status?.workspaceId
        val updated = env.copy(
            setup = (env.setup ?: PlatformScript()).copy(default = _localState.value.worktree.environmentDraft),
        )
        val gen = worktreeGeneration
        worktreeWriteInFlight = true
        viewModelScope.launch {
            try {
                repository.saveProjectEnvironment(
                    projectId,
                    updated,
                    expectedVersion = env.version,
                    workspaceId = workspaceId,
                ).onSuccess { saved ->
                    updateWorktree(gen) {
                        copy(
                            environments = environments.map { if (it.id == saved.id) saved else it },
                            environmentConflict = false,
                            environmentDraftDirty = false,
                        )
                    }
                }.onFailure { e ->
                    if (e is CancellationException) throw e
                    emitErrorToast(e)
                    repository.listProjectEnvironments(projectId, workspaceId = workspaceId)
                        .onSuccess { envs ->
                            val current = envs.firstOrNull { it.id == env.id } ?: envs.firstOrNull()
                            updateWorktree(gen) {
                                copy(
                                    environments = envs,
                                    environmentsError = null,
                                    environmentConflict = current?.version != env.version,
                                    environmentDraftDirty = true,
                                )
                            }
                        }.onFailure { readError ->
                            if (readError is CancellationException) throw readError
                            updateWorktree(gen) {
                                copy(
                                    environmentsError = readError.message ?: "环境列表读取失败",
                                    environmentDraftDirty = true,
                                )
                            }
                            emitErrorToast(readError)
                        }
                }
            } finally {
                worktreeWriteInFlight = false
            }
        }
    }

    /** 运行当前环境的自定义动作（不跑 setup 脚本）；动作到终态后由统一轮询刷新。 */
    private fun handleRunEnvironmentAction(actionId: String) {
        if (worktreeWriteInFlight) return
        val env = _localState.value.worktree.environments.firstOrNull() ?: return
        if (env.actions.none { it.id == actionId }) return
        val wsId = _localState.value.worktree.status?.workspaceId ?: return
        worktreeWriteInFlight = true
        viewModelScope.launch {
            try {
                repository.runWorkspaceAction(
                    wsId,
                    WorkspaceActionInput(
                        environmentId = env.id,
                        actionId = actionId,
                        environmentVersion = env.version,
                        requestId = nextWorktreeRequestId(),
                        conversationId = _localState.value.currentSession?.id,
                    ),
                ).onSuccess { op ->
                    startTrackingOperation(op.id)
                }.onFailure { e ->
                    if (e is CancellationException) throw e
                    emitErrorToast(e)
                }
            } finally {
                worktreeWriteInFlight = false
            }
        }
    }

    /** 保存宿主工作树设置；最大托管数量本地校验不通过时绝不发起调用。 */
    private fun handleSaveWorktreeSettings() {
        if (worktreeWriteInFlight) return
        val settings = _localState.value.worktree.settings ?: return
        val max = _localState.value.worktree.settingsMaxDraft.trim().toIntOrNull()
        if (max == null || max <= 0) return
        val autoCleanup = _localState.value.worktree.settingsAutoCleanupDraft
        val gen = worktreeGeneration
        worktreeWriteInFlight = true
        viewModelScope.launch {
            try {
                repository.updateWorktreeSettings(
                    settings.copy(maxManagedWorktrees = max, automaticCleanup = autoCleanup),
                ).onSuccess { saved ->
                    updateWorktree(gen) {
                        copy(
                            settings = saved,
                            settingsMaxDraft = saved.maxManagedWorktrees.toString(),
                            settingsAutoCleanupDraft = saved.automaticCleanup,
                            settingsError = null,
                        )
                    }
                }.onFailure { e ->
                    if (e is CancellationException) throw e
                    emitErrorToast(e)
                    repository.getWorktreeSettings()
                        .onSuccess { fresh ->
                            updateWorktree(gen) { copy(settings = fresh, settingsError = null) }
                        }.onFailure { readError ->
                            if (readError is CancellationException) throw readError
                            updateWorktree(gen) { copy(settingsError = readError.message ?: "工作区设置读取失败") }
                            emitErrorToast(readError)
                        }
                }
            } finally {
                worktreeWriteInFlight = false
            }
        }
    }

    // ───── 交接与灾难恢复：预览 / 执行副作用 ─────

    private fun handleWorktreeHandoffRecoveryIntent(
        intent: ArWorkspaceIntent,
        snapshot: ArWorkspaceUiState,
    ): Boolean {
        when (intent) {
            is ArWorkspaceIntent.UpdateHandoffTarget,
            is ArWorkspaceIntent.UpdateHandoffBranchName,
            ArWorkspaceIntent.DismissHandoffPreview,
            is ArWorkspaceIntent.SelectRecoveryOperation,
            is ArWorkspaceIntent.SelectRecoveryStrategy,
            is ArWorkspaceIntent.SelectRecoverySnapshot,
            ArWorkspaceIntent.DismissRecoveryPreview -> Unit // Reducer 纯状态转换已处理
            ArWorkspaceIntent.PreviewHandoff -> {
                val sessionId = snapshot.currentSession?.id ?: return true
                val h = _localState.value.worktree.handoff
                if (h.targetKind == WorkspaceKind.MANAGED_WORKTREE && h.taskBranchName.isBlank()) return true
                val targetKind = h.targetKind
                val branchName = h.taskBranchName.trim().takeIf { it.isNotEmpty() }
                val gen = worktreeGeneration
                viewModelScope.launch {
                    repository.previewWorkspaceHandoff(
                        sessionId,
                        HandoffPreviewInput(targetKind = targetKind, taskBranchName = branchName),
                    ).onSuccess { preview ->
                        val current = _localState.value.worktree.handoff
                        if (gen == worktreeGeneration &&
                            current.targetKind == targetKind &&
                            current.taskBranchName.trim().takeIf { it.isNotEmpty() } == branchName
                        ) {
                            updateWorktree(gen) {
                                copy(handoff = handoff.copy(
                                    preview = preview,
                                    previewError = null,
                                    expired = isExpired(preview.expiresAt),
                                    pendingStopConfirm = false,
                                ))
                            }
                        }
                    }.onFailure { e ->
                        if (e is CancellationException) throw e
                        updateWorktree(gen) {
                            copy(handoff = handoff.copy(previewError = e.message ?: "交接预览失败"))
                        }
                        emitErrorToast(e)
                    }
                }
            }
            ArWorkspaceIntent.ExecuteHandoff -> {
                val h = _localState.value.worktree.handoff
                val p = h.preview ?: return true
                if (h.expired || isExpired(p.expiresAt)) {
                    _localState.update {
                        it.copy(worktree = it.worktree.copy(handoff = it.worktree.handoff.copy(expired = true)))
                    }
                    return true
                }
                if (p.affectedSessions.any { it.running } && !h.pendingStopConfirm) {
                    _localState.update {
                        it.copy(worktree = it.worktree.copy(handoff = it.worktree.handoff.copy(pendingStopConfirm = true)))
                    }
                    return true
                }
                executeHandoff(h, p, stopAffectedSessions = false)
            }
            ArWorkspaceIntent.ConfirmStopAffectedSessions -> {
                val h = _localState.value.worktree.handoff
                val p = h.preview ?: return true
                if (h.expired || isExpired(p.expiresAt)) {
                    _localState.update {
                        it.copy(worktree = it.worktree.copy(handoff = it.worktree.handoff.copy(expired = true)))
                    }
                    return true
                }
                executeHandoff(h, p, stopAffectedSessions = true)
            }
            ArWorkspaceIntent.PreviewRecovery -> {
                val r = _localState.value.worktree.recovery
                val opId = r.operationId ?: return true
                val strategy = r.strategy
                val snapshotId = r.selectedSnapshotId
                val gen = worktreeGeneration
                viewModelScope.launch {
                    repository.previewWorkspaceRecovery(opId, strategy, snapshotId, null)
                        .onSuccess { preview ->
                            val current = _localState.value.worktree.recovery
                            if (gen == worktreeGeneration &&
                                current.operationId == opId &&
                                current.strategy == strategy
                            ) {
                                updateWorktree(gen) {
                                    copy(recovery = recovery.copy(
                                        preview = preview,
                                        previewError = null,
                                        expired = isExpired(preview.expiresAt),
                                    ))
                                }
                            }
                        }.onFailure { e ->
                            if (e is CancellationException) throw e
                            updateWorktree(gen) {
                                copy(recovery = recovery.copy(previewError = e.message ?: "恢复预览失败"))
                            }
                            emitErrorToast(e)
                        }
                }
            }
            ArWorkspaceIntent.ExecuteRecovery -> {
                val r = _localState.value.worktree.recovery
                val opId = r.operationId ?: return true
                val p = r.preview ?: return true
                if (r.expired || isExpired(p.expiresAt)) {
                    _localState.update {
                        it.copy(worktree = it.worktree.copy(recovery = it.worktree.recovery.copy(expired = true)))
                    }
                    return true
                }
                if (r.strategy == RecoveryStrategy.RESTORE_TO_NEW_MANAGED && r.selectedSnapshotId == null) return true
                if (worktreeWriteInFlight) return true
                worktreeWriteInFlight = true
                viewModelScope.launch {
                    try {
                        repository.recoverWorkspaceOperation(
                            opId,
                            WorkspaceRecoveryInput(
                                strategy = r.strategy,
                                snapshotId = r.selectedSnapshotId,
                                keepWorkspaceId = null,
                                expectedOperationVersion = p.operationVersion,
                                previewToken = p.token,
                                requestId = nextWorktreeRequestId(),
                            ),
                        ).onSuccess {
                            _localState.update {
                                it.copy(worktree = it.worktree.copy(
                                    recovery = it.worktree.recovery.copy(preview = null, previewError = null, expired = false),
                                ))
                            }
                            startTrackingOperation(opId)
                        }.onFailure { e ->
                            if (e is CancellationException) throw e
                            emitErrorToast(e)
                        }
                    } finally {
                        worktreeWriteInFlight = false
                    }
                }
            }
            else -> return false
        }
        return true
    }

    /** 交接写操作：在途判定与置位必须在 launch 之前同步完成，失败保留 pendingStopConfirm 供重试。 */
    private fun executeHandoff(h: ArWorktreeHandoffState, p: HandoffPreview, stopAffectedSessions: Boolean) {
        val sessionId = _localState.value.currentSession?.id ?: return
        if (worktreeWriteInFlight) return
        worktreeWriteInFlight = true
        val taskBranch = h.taskBranchName.trim().takeIf { it.isNotEmpty() } ?: p.taskBranch
        viewModelScope.launch {
            try {
                repository.handoffWorkspace(
                    sessionId,
                    HandoffInput(
                        targetKind = h.targetKind,
                        previewToken = p.token,
                        requestId = nextWorktreeRequestId(),
                        stopAffectedSessions = stopAffectedSessions,
                        taskBranchName = taskBranch,
                    ),
                ).onSuccess { op ->
                    _localState.update {
                        it.copy(worktree = it.worktree.copy(
                            handoff = it.worktree.handoff.copy(
                                preview = null,
                                previewError = null,
                                expired = false,
                                pendingStopConfirm = false,
                            ),
                        ))
                    }
                    startTrackingOperation(op.id)
                }.onFailure { e ->
                    if (e is CancellationException) throw e
                    emitErrorToast(e)
                }
            } finally {
                worktreeWriteInFlight = false
            }
        }
    }

    private fun isExpired(expiresAt: String): Boolean =
        runCatching { Instant.parse(expiresAt).toEpochMilliseconds() <= currentTimeMillis() }.getOrDefault(true)

    private fun cancelWorktreeWork() {
        worktreeGeneration++
        worktreePollJob?.cancel()
        worktreePollJob = null
        worktreeLogJob?.cancel()
        worktreeLogJob = null
        worktreeLogOffset = 0L
        _localState.update {
            it.copy(worktree = it.worktree.copy(
                activeOperationId = null,
                logOperationId = null,
                logText = "",
                logEof = false,
                logError = null,
            ))
        }
    }

    /**
     * 退出当前会话回首页：复用 DeleteSession 的会话关联态清理与 SelectSession 的切会话清态，
     * 供删除当前会话 / 归档当前会话共用，避免只改 currentSession + activeRoute 留下陈旧面板与草稿。
     */
    private fun exitCurrentSessionToHome(sessionId: String) {
        _localState.update {
            it.copy(
                currentSession = null,
                subagentPanelAgentId = null,
                sessionDrafts = it.sessionDrafts - sessionId,
                clearedDrafts = it.clearedDrafts - sessionId,
                pendingAttachments = emptyList(),
                pendingImages = emptyList(),
                pendingPastedTexts = emptyList(),
                imageStrippedNotice = null,
            )
        }
        cancelWorktreeWork()
        navigateToScreen(ArHomeKey)
    }

    /** 代次匹配的 worktree 状态写入；在挂起点前后双重校验，旧回调永不污染新会话/新项目。 */
    private fun updateWorktree(gen: Int, update: ArWorktreeUiState.() -> ArWorktreeUiState) {
        if (gen != worktreeGeneration) return
        _localState.update { local ->
            if (gen != worktreeGeneration) local
            else local.copy(worktree = local.worktree.update())
        }
    }

    private suspend fun reportWorktreeError(
        gen: Int,
        error: Throwable,
        update: ArWorktreeUiState.() -> ArWorktreeUiState,
    ) {
        if (error is CancellationException) throw error
        if (gen == worktreeGeneration) {
            updateWorktree(gen, update)
            emitErrorToast(error)
        }
    }

    /** 抽屉打开 / 手动刷新：五路独立冷读，任一路失败只影响自己那一路。 */
    private fun loadWorktreeData(projectId: String) {
        worktreeGeneration++
        val gen = worktreeGeneration
        loadWorktreeRepository(projectId, gen)
        loadWorktreeWorkspaces(projectId, gen)
        loadWorktreeOperations(projectId, gen)
        loadWorktreeSettings(gen)
        loadWorktreeEnvironments(projectId, gen)
    }

    private fun loadWorktreeRepository(projectId: String, gen: Int): Job = viewModelScope.launch {
        repository.getRepositoryInfo(projectId)
            .onSuccess { info -> updateWorktree(gen) { copy(repository = info, repositoryError = null) } }
            .onFailure { e -> reportWorktreeError(gen, e) { copy(repositoryError = e.message ?: "仓库信息读取失败") } }
    }

    private fun loadWorktreeWorkspaces(projectId: String, gen: Int): Job = viewModelScope.launch {
        repository.listWorkspaces(projectId)
            .onSuccess { list -> updateWorktree(gen) { copy(workspaces = list, workspacesError = null) } }
            .onFailure { e -> reportWorktreeError(gen, e) { copy(workspacesError = e.message ?: "工作区列表读取失败") } }
    }

    private fun loadWorktreeOperations(projectId: String, gen: Int, autoTrack: Boolean = true): Job = viewModelScope.launch {
        repository.listWorkspaceOperations(projectId)
            .onSuccess { ops ->
                updateWorktree(gen) { copy(operations = ops, operationsError = null) }
                if (autoTrack && gen == worktreeGeneration && _localState.value.worktree.activeOperationId == null) {
                    ops.filter { !it.state.isTerminal() }
                        .maxByOrNull { it.updatedAt }
                        ?.let { startTrackingOperation(it.id) }
                }
            }
            .onFailure { e -> reportWorktreeError(gen, e) { copy(operationsError = e.message ?: "操作列表读取失败") } }
    }

    private fun loadWorktreeSettings(gen: Int): Job = viewModelScope.launch {
        repository.getWorktreeSettings()
            .onSuccess { s -> updateWorktree(gen) {
                copy(
                    settings = s,
                    settingsMaxDraft = s.maxManagedWorktrees.toString(),
                    settingsAutoCleanupDraft = s.automaticCleanup,
                    settingsError = null,
                )
            } }
            .onFailure { e -> reportWorktreeError(gen, e) { copy(settingsError = e.message ?: "工作区设置读取失败") } }
    }

    private fun loadWorktreeEnvironments(projectId: String, gen: Int): Job {
        val workspaceId = _localState.value.worktree.status?.workspaceId
        return viewModelScope.launch {
            repository.listProjectEnvironments(projectId, workspaceId = workspaceId)
                .onSuccess { envs -> updateWorktree(gen) {
                    copy(
                        environments = envs,
                        environmentsError = null,
                        environmentDraft = if (!environmentDraftDirty) envs.firstOrNull()?.setup?.default.orEmpty() else environmentDraft,
                    )
                } }
                .onFailure { e -> reportWorktreeError(gen, e) { copy(environmentsError = e.message ?: "环境列表读取失败") } }
        }
    }

    private fun loadConversationWorkspace(sessionId: String) {
        worktreeGeneration++
        val gen = worktreeGeneration
        _localState.update { it.copy(worktree = it.worktree.copy(status = null, statusError = null)) }
        viewModelScope.launch {
            repository.getConversationWorkspace(sessionId)
                .onSuccess { info ->
                    val active = info.active
                    val view = arWorktreeStateView(active.workspace.state)
                    updateWorktree(gen) {
                        copy(
                            status = ArWorktreeStatusView(
                                workspaceId = active.workspace.id,
                                branch = active.branch?.takeIf { it.isNotBlank() } ?: "-",
                                checkoutRoot = active.workspace.checkoutRoot.ifBlank { "-" },
                                kind = view.kind,
                                tag = view.tag,
                            ),
                            statusError = null,
                        )
                    }
                    val local = _localState.value
                    if (gen == worktreeGeneration && sessionId == local.currentSession?.id && local.worktree.drawerOpen) {
                        loadWorktreeEnvironments(local.currentWorkspace.id, gen)
                    }
                }
                .onFailure { e ->
                    if (e is CancellationException) throw e
                    if (gen == worktreeGeneration && sessionId == _localState.value.currentSession?.id) {
                        reportWorktreeError(gen, e) { copy(status = null, statusError = e.message ?: "工作区状态读取失败") }
                    }
                }
        }
    }

    /** 跟踪操作到终态：首轮立即查一次，1 秒一轮；终态刷新后停止轮询。 */
    private fun startTrackingOperation(opId: String) {
        _localState.update { it.copy(worktree = it.worktree.copy(activeOperationId = opId)) }
        worktreePollJob?.cancel()
        val gen = worktreeGeneration
        worktreePollJob = viewModelScope.launch {
            while (isActive) {
                val result = repository.getWorkspaceOperation(opId)
                if (gen != worktreeGeneration) break
                val op = result.getOrNull()
                if (result.isFailure) {
                    emitErrorToast(result.exceptionOrNull()!!)
                    break
                }
                if (op == null) break
                if (op.state.isTerminal()) {
                    updateWorktree(gen) { copy(activeOperationId = null) }
                    when (op.state) {
                        WorkspaceOperationState.FAILED -> {
                            val message = op.error?.message
                            if (!message.isNullOrBlank()) emitErrorToast(IllegalStateException(message))
                        }
                        WorkspaceOperationState.RECOVERY_REQUIRED ->
                            emitErrorToast(IllegalStateException(op.error?.message ?: "工作区操作需要恢复"))
                        else -> Unit
                    }
                    refreshWorktreeAfterTerminal(gen)
                    break
                }
                delay(1_000)
            }
        }
    }

    private fun refreshWorktreeAfterTerminal(gen: Int) {
        val projectId = _localState.value.currentWorkspace.id
        viewModelScope.launch {
            // 等四路刷新全部写回再刷新状态条（后者会自增代次，避免作废本轮刷新）
            listOf(
                loadWorktreeWorkspaces(projectId, gen),
                loadWorktreeOperations(projectId, gen, autoTrack = false),
                loadWorktreeEnvironments(projectId, gen),
            ).joinAll()
            if (gen == worktreeGeneration) {
                _localState.value.currentSession?.id?.let(::loadConversationWorkspace)
            }
        }
    }

    private fun handleOperationLog(opId: String) {
        worktreeLogJob?.cancel()
        if (_localState.value.worktree.logOperationId == opId) {
            worktreeLogOffset = 0L
            _localState.update {
                it.copy(worktree = it.worktree.copy(logOperationId = null, logText = "", logEof = false, logError = null))
            }
            return
        }
        worktreeLogOffset = 0L
        _localState.update {
            it.copy(worktree = it.worktree.copy(logOperationId = opId, logText = "", logEof = false, logError = null))
        }
        val gen = worktreeGeneration
        worktreeLogJob = viewModelScope.launch {
            while (isActive) {
                val result = repository.getWorkspaceOperationLog(opId, afterOffset = worktreeLogOffset)
                if (gen != worktreeGeneration || _localState.value.worktree.logOperationId != opId) break
                result.onSuccess { chunk ->
                    worktreeLogOffset = chunk.nextOffset
                    _localState.update { s ->
                        if (gen != worktreeGeneration || s.worktree.logOperationId != opId) s
                        else s.copy(worktree = s.worktree.copy(
                            logText = s.worktree.logText + chunk.bytesUtf8,
                            logEof = chunk.eof,
                        ))
                    }
                    if (chunk.eof) break
                }.onFailure { e ->
                    if (e is CancellationException) throw e
                    if (gen == worktreeGeneration) {
                        updateWorktree(gen) { copy(logError = e.message ?: "日志读取失败") }
                        emitErrorToast(e)
                    }
                    break
                }
                delay(1_000)
            }
        }
    }

    private fun handleRetryOperation(opId: String) {
        if (worktreeWriteInFlight) return
        val wt = _localState.value.worktree
        val op = wt.operations.firstOrNull { it.id == opId } ?: return
        if (op.state != WorkspaceOperationState.FAILED) return
        when (op.kind) {
            WorkspaceOperationKind.CREATE -> {
                val sessionId = op.sessionId ?: return
                worktreeWriteInFlight = true
                viewModelScope.launch {
                    try {
                        repository.retryWorkspacePreparation(sessionId, op.id, nextWorktreeRequestId())
                            .onSuccess { newOp -> startTrackingOperation(newOp.id) }
                            .onFailure { e ->
                                if (e is CancellationException) throw e
                                emitErrorToast(e)
                            }
                    } finally {
                        worktreeWriteInFlight = false
                    }
                }
            }
            WorkspaceOperationKind.SETUP -> {
                val hash = wt.workspaces.firstOrNull { it.workspace.id == op.workspaceId }
                    ?.workspace?.pendingSelection?.environmentHash?.takeIf { it.isNotEmpty() } ?: return
                worktreeWriteInFlight = true
                viewModelScope.launch {
                    try {
                        repository.retryWorkspaceSetup(op.workspaceId, op.id, hash, nextWorktreeRequestId())
                            .onSuccess { newOp -> startTrackingOperation(newOp.id) }
                            .onFailure { e ->
                                if (e is CancellationException) throw e
                                emitErrorToast(e)
                            }
                    } finally {
                        worktreeWriteInFlight = false
                    }
                }
            }
            else -> Unit // ARCHIVE / HANDOFF / RESTORE / ACTION 按条件不重试
        }
    }

    /**
     * 读取路径守卫：只拦上游读取异常（catch 放在 collect 之前，不吞下游变换异常），
     * 失败经统一 Toast 通道上浮并退避重订阅——收集器不随上游异常死亡，旧值保留等恢复。
     * 同一异常 key 连续失败只报一次，避免故障期 Toast 风暴；协程取消与正常结束直接透传/收尾。
     */
    private fun <T> Flow<T>.guardedRead(): Flow<T> = flow {
        var lastReportedKey: String? = null
        while (true) {
            var upstreamFailed = false
            catch { failure ->
                if (failure is CancellationException) throw failure
                upstreamFailed = true
                val key = "${failure::class.simpleName}:${failure.message}"
                if (key != lastReportedKey) {
                    lastReportedKey = key
                    emitErrorToast(failure)
                }
            }.collect { emit(it) }
            if (!upstreamFailed) break
            delay(GUARD_RETRY_DELAY_MS)
        }
    }

    private fun launchWithFailureToast(block: suspend () -> Result<*>) {
        viewModelScope.launch {
            block().onFailure { emitErrorToast(it) }
        }
    }

    private suspend fun emitErrorToast(error: Throwable) {
        _effects.send(ArWorkspaceEffect.ShowToast(error.message ?: "操作失败"))
    }
}

private data class WorkspaceSlice(
    val workspaces: List<ArWorkspaceItem>,
    val workSessions: List<ArSessionItem>,
    val assistantSessions: List<ArSessionItem>,
    val requirements: List<ArRequirementItem>,
    val documents: List<ArDocumentItem>,
)

private data class SessionSlice(
    val dockPair: Pair<String, ArDockSnapshot>,
    val agentJobs: List<ArAgentJob>,
    val timeline: ArSessionTimeline?,
    val run: ArSessionRun?,
    val settings: ArSettingsData,
    val subagentPanel: ArSubagentPanel? = null,
)

private data class OverviewSlice(
    val overview: ArSessionOverviewSnapshot,
    val thresholdPercent: Int,
    val mcps: List<ArMcpItem>,
    val skills: List<ArSkillItem>,
)

private data class EnvironmentSlice(
    val runtime: ArRuntimeEnvironmentState,
    val workingDirectory: String?,
)

private data class SlicesBundle(
    val ws: WorkspaceSlice,
    val sess: SessionSlice,
    val ov: OverviewSlice,
    val env: EnvironmentSlice,
    val assistant: AssistantSlice,
    val allWorkSessions: List<ArSessionItem> = emptyList(),
    val projectPlans: List<ProjectPlanItem> = emptyList(),
    val docCenterItems: List<ProjectDocCenterItem> = emptyList(),
)

private data class AssistantSlice(
    val tasks: List<ArAssistantTask>,
    val persona: ArAssistantPersona,
    val memories: List<ArAssistantMemory>,
    val sites: List<ArCredentialSite>,
    val credentials: List<ArCredentialItem>,
)

/** 读取失败后重订阅的退避间隔（毫秒）：防止上游持续抛异常时忙循环刷屏。 */
private const val GUARD_RETRY_DELAY_MS = 250L
/** 本地桌面单用户无账户体系；人工验收 reviewer 固定标识 "user"，不发明用户系统。 */
private const val LOCAL_REVIEWER = "user"
