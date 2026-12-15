package xyz.mederi.ui.aeroui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_delete_session_message
import mederi.app.shared.generated.resources.ar_delete_session_title
import mederi.app.shared.generated.resources.ar_delete_workspace_message
import mederi.app.shared.generated.resources.ar_delete_workspace_title
import mederi.app.shared.generated.resources.ar_toast_compact_done
import mederi.app.shared.generated.resources.ar_toast_compact_skipped_low_tokens
import mederi.app.shared.generated.resources.ar_toast_compact_skipped_too_few
import mederi.app.shared.generated.resources.ar_session_rename
import mederi.app.shared.generated.resources.ar_workspace_rename
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.core.contract.models.SubagentGlobalSettings
import xyz.mederi.isMacPlatform
import xyz.mederi.ui.aeroui.board.ArBoardView
import xyz.mederi.ui.aeroui.board.ArDocCreateModal
import xyz.mederi.ui.aeroui.board.ArDocDrawer
import xyz.mederi.ui.aeroui.board.ArRequirementDetailPage
import xyz.mederi.ui.aeroui.components.ArAddTaskModal
import xyz.mederi.ui.aeroui.components.ArAmbientGlow
import xyz.mederi.ui.aeroui.components.ArCompactConfirmModal
import xyz.mederi.ui.aeroui.components.ArItemActionKind
import xyz.mederi.ui.aeroui.components.ArItemActionModals
import xyz.mederi.ui.aeroui.settings.ArSessionAgentSettingsDialog
import xyz.mederi.ui.aeroui.components.ArConversationDiagnosticDialog
import xyz.mederi.ui.aeroui.components.ArPlanDetailDialog
import xyz.mederi.ui.aeroui.components.ArReaderDialog
import xyz.mederi.ui.aeroui.components.ArReaderDrawer
import xyz.mederi.ui.aeroui.components.ArWorkspaceModal
import xyz.mederi.ui.aeroui.components.arSessionDisplayTitle
import xyz.mederi.ui.aeroui.data.AppStateArPreferencesSource
import xyz.mederi.ui.aeroui.data.ArCoreRepository
import xyz.mederi.ui.aeroui.data.AppStateArRemoteHost
import xyz.mederi.ui.aeroui.home.ArHomeScreen
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceEffect
import xyz.mederi.ui.aeroui.mvi.ArReaderShell
import xyz.mederi.ui.aeroui.mvi.ArReaderRequest
import xyz.mederi.ui.aeroui.mvi.resolveArReasoningMenus
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.settings.ArSettingsScreen
import xyz.mederi.ui.aeroui.settings.ArSettingsTab
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.LocalArColors
import xyz.mederi.ui.aeroui.topbar.ArTopBar
import xyz.mederi.ui.aeroui.viewmodel.ArWorkspaceViewModel
import xyz.mederi.ui.aeroui.welcome.ArWelcomeModal
import xyz.mederi.ui.aeroui.workspace.ArWorkspaceScreen
import xyz.mederi.ui.appstate.AppState
import xyz.mederi.ui.appstate.LocalAppState

/** 顶栏当前项目/会话名旁 ⋮ 的瞬态动作（只活在本 Composable，不进 VM 状态）。 */
private data class ArPendingTopBarAction(
    val kind: ArItemActionKind,
    val workspace: ArWorkspaceItem? = null,
    val session: ArSessionItem? = null,
)

/**
 * Aero UI 顶层总入口屏幕
 *
 * 严格遵循 MVI 架构范式：
 * - 业务状态唯一由 [ArWorkspaceViewModel] 单一真理源驱动；
 * - 交互动作统一封装为 [ArWorkspaceIntent] 单向回传；
 * - 全局统一 Sage Green 视觉与平滑双态顶栏切换。
 */
@Composable
fun ArMainScreen(
    viewModel: ArWorkspaceViewModel? = null,
    modifier: Modifier = Modifier,
    // Windows 多盘提示开关（宿主按真实磁盘检测结果传入；UI 不做文件系统探测）；
    // settingsData.system?.platform 含 "Windows" 时亦自动开启。
    suggestNonSystemDrive: Boolean = false,
) {
    // 恒直连真仓储：依赖宿主 AppState（LocalAppState 为 static local，未提供时读取即抛）。
    // 注入 viewModel 的重载保留给测试宿主，此时不读取 LocalAppState。
    val appState: AppState? = if (viewModel == null) LocalAppState.current else null
    val resolvedViewModel: ArWorkspaceViewModel = viewModel ?: remember(appState) {
        val state = appState ?: error("ArMainScreen 需要 LocalAppState 或注入的 viewModel")
        ArWorkspaceViewModel(
            ArCoreRepository(state.aiCore, AppStateArPreferencesSource(state), AppStateArRemoteHost(state)),
        )
    }
    ArMainScreenContent(resolvedViewModel, modifier, suggestNonSystemDrive, appState)
}

/** ArMainScreen 的内容 Composable（原实现体；拆出私有层以便入口统一处理数据源切换，行为不变）。 */
@Composable
private fun ArMainScreenContent(
    viewModel: ArWorkspaceViewModel,
    modifier: Modifier,
    suggestNonSystemDrive: Boolean = false,
    appState: AppState? = null,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    // ST1 草稿关窗 flush 通道：活跃会话输入 (sessionId, 当前全文) 由 ArConversationArea 上抛；
    // 不在组合内读取此 State（provider 闭包仅在 flush 时读），键击零重组。
    val activeComposerDraft = remember { mutableStateOf<Pair<String, String>?>(null) }
    if (appState != null) {
        // 关窗 flush 注册：flushAll 先冲刷活跃输入草稿（落 core），再落盘偏好；
        // DisposableEffect 对称注销（防重注册累积 / 回调长期持有已销毁 VM）。
        DisposableEffect(appState, viewModel) {
            val flushCallback: suspend () -> Unit = { viewModel.flushPendingDraft() }
            appState.registerFlushCallback(flushCallback)
            viewModel.setActiveDraftProvider { activeComposerDraft.value }
            onDispose {
                appState.deregisterFlushCallback(flushCallback)
                viewModel.setActiveDraftProvider(null)
            }
        }
    }
    val compactToastText = stringResource(Res.string.ar_toast_compact_done)
    val compactLowTokensText = stringResource(Res.string.ar_toast_compact_skipped_low_tokens)
    val compactTooFewText = stringResource(Res.string.ar_toast_compact_skipped_too_few)
    // 全局一次性提示（Effect 消费：ShowToast）；视觉克制，随 State 驱动出现与消隐
    var toastMessage by remember { mutableStateOf<String?>(null) }
    var topBarAction by remember { mutableStateOf<ArPendingTopBarAction?>(null) }
    LaunchedEffect(viewModel, compactToastText, compactLowTokensText, compactTooFewText) {
        viewModel.effects.collect { effect ->
            if (effect is ArWorkspaceEffect.ShowToast) {
                val resolved = when (effect.message) {
                    ArWorkspaceEffect.COMPACT_DONE_KEY -> compactToastText
                    ArWorkspaceEffect.COMPACT_SKIPPED_LOW_TOKENS_KEY -> compactLowTokensText
                    ArWorkspaceEffect.COMPACT_SKIPPED_TOO_FEW_KEY -> compactTooFewText
                    else -> effect.message
                }
                toastMessage = resolved
                delay(2600)
                if (toastMessage == resolved) toastMessage = null
            }
        }
    }

    val enabledModels = remember(uiState.settingsData.providers) {
        uiState.settingsData.providers
            .filter { it.isConnected }
            .flatMap { it.models }
            .filter { it.isEnabled }
    }
    // 供应商 ID → 显示名映射（模型下拉分组头用，与 enabledModels 同周期现推；真路径 ModelOption.provider 为 ID）
    val providerNames = remember(uiState.settingsData.providers) {
        uiState.settingsData.providers.associate { it.id to it.name }
    }
    val selectedProvider = remember(uiState.currentModel, uiState.settingsData.providers) {
        uiState.settingsData.providers.firstOrNull { provider ->
            provider.models.any {
                it.id == uiState.currentModel || it.providerModelId == uiState.currentModel || it.name == uiState.currentModel
            }
        }
    }
    val selectedModelOption = remember(uiState.currentModel, selectedProvider) {
        selectedProvider?.models?.firstOrNull {
            it.id == uiState.currentModel || it.providerModelId == uiState.currentModel || it.name == uiState.currentModel
        }
    }
    // 全部启用模型的推理档位菜单（合并选择器右列数据源；与发送侧 resolveReasoningForModel 同口径）
    val reasoningMenus = remember(uiState.settingsData.providers) {
        resolveArReasoningMenus(uiState.settingsData.providers)
    }
    val activeApiKeys = selectedProvider?.apiKeys.orEmpty()
    val missingToolsCount = remember(uiState.runtimeTools) {
        uiState.runtimeTools.count { it.status != ArToolInstallStatus.READY }
    }

    ArTheme(mode = uiState.themeMode) {
        val colors = LocalArColors.current

        Box(
            modifier = modifier
                .fillMaxSize()
                .background(colors.bgBase)
        ) {
            // 全屏最底层环境漫反射光晕（自顶向底贯穿 TopBar 与主内容区）
            ArAmbientGlow()

            // 工作台/看板态全屏半透明遮罩层（独立背景叠层，不耦合进线性 Column）
            val isHome = uiState.activeRoute == ArScreenRoute.HOME || uiState.activeRoute == ArScreenRoute.WELCOME
            if (!isHome) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(colors.bgPanel.copy(alpha = 0.5f))
                )
            }

            // macOS 原生标题栏避让安全区以 padding 体现在业务容器外缘，不用空 Spacer 占位
            val titleBarInset = if (isMacPlatform) ArDimens.MacTitleBarInset else 0.dp

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = titleBarInset)
            ) {
                // 1. 全局极简顶栏（Logo 自然处于左侧红黄绿按钮正下方）
                ArTopBar(
                    route = uiState.activeRoute,
                    appMode = uiState.appMode,
                    themeMode = uiState.themeMode,
                    currentWorkspace = uiState.currentWorkspace,
                    workspaces = uiState.workspaces,
                    currentSession = uiState.currentSession,
                    sessions = uiState.sessions,
                    isLeftPaneVisible = uiState.isLeftPaneVisible,
                    isRightPaneVisible = uiState.isRightPaneVisible,
                    system = uiState.settingsData.system,
                    notification = uiState.settingsData.notification,
                    onOpenSettings = { viewModel.processIntent(ArWorkspaceIntent.OpenSettings()) },
                    onOpenSystem = { viewModel.processIntent(ArWorkspaceIntent.OpenSettings(ArSettingsTab.SYSTEM)) },
                    onDismissNotification = {
                        uiState.settingsData.notification?.let {
                            viewModel.processIntent(ArWorkspaceIntent.DismissNotification(it.id))
                        }
                    },
                    reducedMotion = uiState.settingsData.reducedMotion,
                    missingRuntimeToolsCount = missingToolsCount,
                    onOpenWelcomeModal = { viewModel.processIntent(ArWorkspaceIntent.OpenWelcomeModal) },
                    onNavigateHome = {
                        viewModel.processIntent(ArWorkspaceIntent.NavigateTo(ArScreenRoute.HOME))
                    },
                    onSwitchAppMode = { mode ->
                        viewModel.processIntent(ArWorkspaceIntent.SwitchAppMode(mode))
                    },
                    onThemeToggle = {
                        viewModel.processIntent(ArWorkspaceIntent.ToggleTheme)
                    },
                    onToggleLeftPane = {
                        viewModel.processIntent(ArWorkspaceIntent.ToggleLeftPane)
                    },
                    onToggleRightPane = {
                        viewModel.processIntent(ArWorkspaceIntent.ToggleRightPane)
                    },
                    onSelectWorkspace = { ws ->
                        viewModel.processIntent(ArWorkspaceIntent.SelectWorkspace(ws.id))
                    },
                    onWorkspaceAction = { ws, kind ->
                        topBarAction = ArPendingTopBarAction(kind, workspace = ws)
                    },
                    onOpenWorkspaceModal = {
                        viewModel.processIntent(ArWorkspaceIntent.OpenWorkspaceModal)
                    },
                    onSelectSession = { s ->
                        viewModel.processIntent(ArWorkspaceIntent.SelectSession(s.id))
                    },
                    onCreateSession = { title ->
                        viewModel.processIntent(ArWorkspaceIntent.CreateSession(title))
                    },
                    onSessionAction = { s, kind ->
                        topBarAction = ArPendingTopBarAction(kind, session = s)
                    }
                )

                // 2. 核心路由视图
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    when (uiState.activeRoute) {
                        ArScreenRoute.WELCOME, ArScreenRoute.HOME -> {
                            ArHomeScreen(
                                appMode = uiState.appMode,
                                workspaces = uiState.workspaces,
                                currentWorkspace = uiState.currentWorkspace,
                                assistantSessions = uiState.assistantSessions,
                                recentSessions = uiState.recentSessions,
                                allWorkSessions = uiState.allWorkSessions,
                                currentBranch = uiState.currentBranch,
                                currentSandbox = uiState.currentSandbox,
                                currentPlanApproval = uiState.currentPlanApproval,
                                currentModel = uiState.currentModel,
                                currentReasoning = uiState.currentReasoning,
                                onSubmitPrompt = { prompt ->
                                    viewModel.processIntent(ArWorkspaceIntent.SubmitHomePrompt(prompt))
                                },
                                onSelectSession = { session ->
                                    viewModel.processIntent(ArWorkspaceIntent.SelectSession(session.id))
                                },
                                onWorkspaceChipClick = {
                                    viewModel.processIntent(ArWorkspaceIntent.OpenWorkspaceModal)
                                },
                                onSelectBranch = { branch ->
                                    viewModel.processIntent(ArWorkspaceIntent.ChangeBranch(branch))
                                },
                                onSelectSandbox = { sandbox ->
                                    viewModel.processIntent(ArWorkspaceIntent.ChangeSandbox(sandbox))
                                },
                                onSelectApproval = { approval ->
                                    viewModel.processIntent(ArWorkspaceIntent.ChangePlanApproval(approval))
                                },
                                onConfirmModelReasoning = { model, reasoning ->
                                    viewModel.processIntent(ArWorkspaceIntent.ChangeModelAndReasoning(model, reasoning))
                                },
                                draftText = uiState.homeDraft,
                                onPersistHomeDraft = {
                                    viewModel.processIntent(ArWorkspaceIntent.PersistHomeDraft(it))
                                },
                                models = enabledModels,
                                providerNames = providerNames,
                                reasoningMenus = reasoningMenus,
                                apiKeys = activeApiKeys,
                                currentApiKeyId = uiState.currentApiKeyId,
                                currentApiKeyLabel = uiState.currentApiKey,
                                onSelectApiKey = { viewModel.processIntent(ArWorkspaceIntent.ChangeApiKey(it)) },
                                attachments = uiState.pendingAttachments,
                                availableFiles = uiState.dock.snapshot.files.map { it.path },
                                skills = uiState.skills,
                                onAddAttachment = { viewModel.processIntent(ArWorkspaceIntent.AddComposerAttachment(it)) },
                                onRemoveAttachment = { viewModel.processIntent(ArWorkspaceIntent.RemoveComposerAttachment(it)) },
                                onInsertSkill = { name, baseText ->
                                    viewModel.processIntent(ArWorkspaceIntent.InsertSkillCommand(name, baseText = baseText))
                                },
                                reducedMotion = uiState.settingsData.reducedMotion,
                                pendingImages = uiState.pendingImages,
                                pendingPastedTexts = uiState.pendingPastedTexts,
                                modelSupportsImages = uiState.modelSupportsImages,
                                imageStrippedNotice = uiState.imageStrippedNotice,
                                onAttachImage = { viewModel.processIntent(ArWorkspaceIntent.AttachImage(it.bytes, it.mimeType, it.width, it.height)) },
                                onRemoveImage = { viewModel.processIntent(ArWorkspaceIntent.RemoveImage(it)) },
                                onAttachPastedText = { viewModel.processIntent(ArWorkspaceIntent.AttachPastedText(it)) },
                                onRemovePastedText = { viewModel.processIntent(ArWorkspaceIntent.RemovePastedText(it)) },
                                onDismissImageStrippedNotice = { viewModel.processIntent(ArWorkspaceIntent.DismissImageStrippedNotice) },
                            )
                        }

                        ArScreenRoute.WORKSPACE -> {
                            ArWorkspaceScreen(
                                appMode = uiState.appMode,
                                assistantSessions = uiState.assistantSessions,
                                currentWorkspace = uiState.currentWorkspace,
                                currentSession = uiState.currentSession,
                                requirements = uiState.requirements,
                                documents = uiState.documents,
                                sessions = uiState.sessions,
                                timeline = uiState.timeline,
                                isTimelineLoaded = uiState.isTimelineLoaded,
                                dock = uiState.dock,
                                reducedMotion = uiState.settingsData.reducedMotion,
                                interactions = uiState.interactions,
                                run = uiState.run,
                                rollbackDraft = uiState.rollbackDraft,
                                onIntent = viewModel::processIntent,
                                onRebindDirectory = { workspaceId ->
                                    viewModel.processIntent(ArWorkspaceIntent.RebindProjectDirectory(workspaceId))
                                },
                                agentJobs = uiState.agentJobs,
                                isLeftPaneVisible = uiState.isLeftPaneVisible,
                                isRightPaneVisible = uiState.isRightPaneVisible,
                                currentBranch = uiState.currentBranch,
                                currentSandbox = uiState.currentSandbox,
                                assistantSandbox = uiState.assistantSandbox,
                                currentPlanApproval = uiState.currentPlanApproval,
                                currentModel = uiState.currentModel,
                                currentReasoning = uiState.currentReasoning,
                                overviewExpandedRow = uiState.overviewExpandedRow,
                                usedTokens = uiState.usedTokens,
                                maxTokens = uiState.maxTokens,
                                thresholdPercent = uiState.thresholdPercent,
                                requestCount = uiState.requestCount,
                                cacheHitPercent = uiState.cacheHitPercent,
                                inputTokensSummary = uiState.inputTokensSummary,
                                cacheHitSummary = uiState.cacheHitSummary,
                                outputTokensSummary = uiState.outputTokensSummary,
                                bgTasks = uiState.bgTasks,
                                plans = uiState.plans,
                                 projectPlans = uiState.projectPlans,
                                 onOpenPlanReport = { plan ->
                                     viewModel.processIntent(
                                         ArWorkspaceIntent.OpenReader(
                                             ArReaderRequest.PlanReport(
                                                 projectId = uiState.currentWorkspace.id,
                                                 planId = plan.id,
                                                 sessionId = plan.sessionId,
                                                 title = plan.title,
                                             ),
                                             ArReaderShell.MODAL,
                                         ),
                                     )
                                 },
                                todos = uiState.todos,
                                mcps = uiState.mcps,
                                skills = uiState.skills,
                                rawMessages = uiState.rawMessages,
                                expandedRawSeqs = uiState.expandedRawSeqs,
                                // ST1R：composer 草稿种子只取当前会话草稿（不再经 composerDraft 兜底 homeDraft，防跨域串草稿）
                                draftText = uiState.currentSession?.id?.let { uiState.sessionDrafts[it] },
                                onActiveDraft = { activeComposerDraft.value = it },
                                models = enabledModels,
                                providerNames = providerNames,
                                reasoningMenus = reasoningMenus,
                                apiKeys = activeApiKeys,
                                currentApiKeyId = uiState.currentApiKeyId,
                                currentApiKeyLabel = uiState.currentApiKey,
                                attachments = uiState.pendingAttachments,
                                pendingImages = uiState.pendingImages,
                                pendingPastedTexts = uiState.pendingPastedTexts,
                                modelSupportsImages = uiState.modelSupportsImages,
                                imageStrippedNotice = uiState.imageStrippedNotice,
                                // 助理模式右侧三 Tab 面板（任务 / 身份 / 密码）
                                assistantPanelTab = uiState.assistantPanelTab,
                                assistantTaskDetailId = uiState.assistantTaskDetailId,
                                assistantTasks = uiState.assistantTasks,
                                assistantPersona = uiState.assistantPersona,
                                assistantMemories = uiState.assistantMemories,
                                assistantCredentialSites = uiState.assistantCredentialSites,
                                assistantCredentials = uiState.assistantCredentials,
                                // ST3：子代理详情面板数据切片（开合/停止经下方 onIntent 转发 CloseSubagentPanel / CancelAgentJob）
                                subagentPanel = uiState.subagentPanel,
                                sessionAgentDialog = uiState.sessionAgentDialog,
                                settingsProviders = uiState.settingsData.providers,
                            )
                        }

                        ArScreenRoute.BOARD -> {
                            ArBoardView(
                                workspace = uiState.currentWorkspace,
                                requirements = uiState.requirements,
                                onBackToChat = {
                                    viewModel.processIntent(ArWorkspaceIntent.CloseBoard)
                                },
                                onAddRequirement = {
                                    viewModel.processIntent(ArWorkspaceIntent.OpenAddTaskModal)
                                },
                                onOpenRequirementDetail = { req ->
                                    viewModel.processIntent(ArWorkspaceIntent.OpenRequirementDetail(req))
                                }
                            )
                        }
                    }
                }
            }

            // 全局需求详情整窗推入页：保留上一张卡作为退出动画帧
            var detailPageCard by remember { mutableStateOf<ArRequirementItem?>(null) }
            val openCard = uiState.activeRequirementDrawer
            if (openCard != null) detailPageCard = openCard
            if (uiState.settingsData.reducedMotion) {
                if (openCard != null) {
                    ArRequirementDetailPage(
                        requirement = openCard,
                        detail = uiState.activeRequirementDetail,
                        onClose = {
                            viewModel.processIntent(ArWorkspaceIntent.CloseRequirementDetail)
                        },
                        onDeleteRequirement = { id ->
                            viewModel.processIntent(ArWorkspaceIntent.DeleteRequirement(id))
                        },
                        onLoadDetail = { id ->
                            viewModel.processIntent(ArWorkspaceIntent.LoadRequirementDetail(id))
                        },
                        reviewSubmitting = uiState.activeRequirementDrawer?.id?.let { id ->
                            id in uiState.reviewSubmittingRequirementIds
                        } ?: false,
                        requirementPlans = uiState.activeRequirementPlans.takeIf {
                            uiState.activeRequirementPlansForId == uiState.activeRequirementDrawer?.id
                        }.orEmpty(),
                        // 当前项目工作会话流：页面内「正在处理」由 RUNNING 实时派生，不落库
                        sessions = uiState.sessions,
                        onSaveChanges = { staged, note, decision ->
                            viewModel.processIntent(
                                ArWorkspaceIntent.SaveRequirementChanges(
                                    requirementId = openCard.id,
                                    staged = staged,
                                    revisionNote = note,
                                    reviewDecision = decision,
                                ),
                            )
                        },
                        onLoadRequirementPlans = { id ->
                            viewModel.processIntent(ArWorkspaceIntent.LoadRequirementPlans(id))
                        },
                        onOpenPlanDocument = { plan ->
                            viewModel.processIntent(
                                ArWorkspaceIntent.OpenReader(
                                    ArReaderRequest.PlanDocument(
                                        projectId = uiState.currentWorkspace.id,
                                        planId = plan.id,
                                        sessionId = plan.sessionId,
                                        title = plan.title,
                                    ),
                                    ArReaderShell.DRAWER,
                                ),
                            )
                        },
                        onOpenPlanReport = { plan ->
                            viewModel.processIntent(
                                ArWorkspaceIntent.OpenReader(
                                    ArReaderRequest.PlanReport(
                                        projectId = uiState.currentWorkspace.id,
                                        planId = plan.id,
                                        sessionId = plan.sessionId,
                                        title = plan.title,
                                    ),
                                    ArReaderShell.DRAWER,
                                ),
                            )
                        },
                        onOpenInlineReport = { report ->
                            viewModel.processIntent(
                                ArWorkspaceIntent.OpenReader(
                                    ArReaderRequest.Inline(
                                        id = "req-report:${report.createdAt}:${report.title}",
                                        title = report.title,
                                        markdown = report.content,
                                    ),
                                    ArReaderShell.DRAWER,
                                ),
                            )
                        },
                        topInset = titleBarInset,
                    )
                }
            } else {
                AnimatedVisibility(
                    visible = openCard != null,
                    enter = slideInHorizontally(initialOffsetX = { it }) + fadeIn(),
                    exit = slideOutHorizontally(targetOffsetX = { it }) + fadeOut(),
                ) {
                    detailPageCard?.let { card ->
                        ArRequirementDetailPage(
                            requirement = card,
                            detail = uiState.activeRequirementDetail,
                            onClose = {
                                viewModel.processIntent(ArWorkspaceIntent.CloseRequirementDetail)
                            },
                            onDeleteRequirement = { id ->
                                viewModel.processIntent(ArWorkspaceIntent.DeleteRequirement(id))
                            },
                            onLoadDetail = { id ->
                                viewModel.processIntent(ArWorkspaceIntent.LoadRequirementDetail(id))
                            },
                            reviewSubmitting = uiState.activeRequirementDrawer?.id?.let { id ->
                                id in uiState.reviewSubmittingRequirementIds
                            } ?: false,
                            requirementPlans = uiState.activeRequirementPlans.takeIf {
                                uiState.activeRequirementPlansForId == uiState.activeRequirementDrawer?.id
                            }.orEmpty(),
                            // 当前项目工作会话流：页面内「正在处理」由 RUNNING 实时派生，不落库
                            sessions = uiState.sessions,
                            onSaveChanges = { staged, note, decision ->
                                viewModel.processIntent(
                                    ArWorkspaceIntent.SaveRequirementChanges(
                                        requirementId = card.id,
                                        staged = staged,
                                        revisionNote = note,
                                        reviewDecision = decision,
                                    ),
                                )
                            },
                            onLoadRequirementPlans = { id ->
                                viewModel.processIntent(ArWorkspaceIntent.LoadRequirementPlans(id))
                            },
                            onOpenPlanDocument = { plan ->
                                viewModel.processIntent(
                                    ArWorkspaceIntent.OpenReader(
                                        ArReaderRequest.PlanDocument(
                                            projectId = uiState.currentWorkspace.id,
                                            planId = plan.id,
                                            sessionId = plan.sessionId,
                                            title = plan.title,
                                        ),
                                        ArReaderShell.DRAWER,
                                    ),
                                )
                            },
                            onOpenPlanReport = { plan ->
                                viewModel.processIntent(
                                    ArWorkspaceIntent.OpenReader(
                                        ArReaderRequest.PlanReport(
                                            projectId = uiState.currentWorkspace.id,
                                            planId = plan.id,
                                            sessionId = plan.sessionId,
                                            title = plan.title,
                                        ),
                                        ArReaderShell.DRAWER,
                                    ),
                                )
                            },
                            onOpenInlineReport = { report ->
                                viewModel.processIntent(
                                    ArWorkspaceIntent.OpenReader(
                                        ArReaderRequest.Inline(
                                            id = "req-report:${report.createdAt}:${report.title}",
                                            title = report.title,
                                            markdown = report.content,
                                        ),
                                        ArReaderShell.DRAWER,
                                    ),
                                )
                            },
                            topInset = titleBarInset,
                        )
                    }
                }
            }

            // 全局文档阅读滑出抽屉（顶栏：删除 / 关闭；正文 + 修订记录 + 修订编辑 + 附录）
            ArDocDrawer(
                document = uiState.activeDocDrawer,
                onClose = {
                    viewModel.processIntent(ArWorkspaceIntent.CloseDocDetail)
                },
                onDelete = { doc ->
                    viewModel.processIntent(ArWorkspaceIntent.DeleteDocument(doc))
                },
                onReviseDocument = { docId, content, note ->
                    viewModel.processIntent(ArWorkspaceIntent.ReviseDocument(docId, content, note))
                }
            )

            // 统一阅读外壳：抽屉位于需求详情页之后（绘制在其上），模态位置不限
            uiState.reader?.let { reader ->
                val close = { viewModel.processIntent(ArWorkspaceIntent.CloseReader) }
                val retry = { viewModel.processIntent(ArWorkspaceIntent.RetryReader) }
                val openSession: ((String) -> Unit)? = { sid ->
                    viewModel.processIntent(ArWorkspaceIntent.CloseReader)
                    viewModel.processIntent(ArWorkspaceIntent.SelectSession(sid))
                }
                when (reader.shell) {
                    ArReaderShell.MODAL -> ArReaderDialog(reader, close, retry, openSession)
                    ArReaderShell.DRAWER -> ArReaderDrawer(reader, close, retry, openSession)
                }
            }

            uiState.planDetail?.let { detail ->
                ArPlanDetailDialog(
                    detail = detail,
                    onClose = { viewModel.processIntent(ArWorkspaceIntent.ClosePlanDetail) },
                    onOpenFull = { viewModel.processIntent(ArWorkspaceIntent.OpenPlanDetailDocument) },
                    onOpenReport = {
                        uiState.planDetail?.let { d ->
                            viewModel.processIntent(
                                ArWorkspaceIntent.OpenReader(
                                    ArReaderRequest.PlanReport(
                                        projectId = d.projectId,
                                        planId = d.planId,
                                        sessionId = d.sessionId,
                                        title = d.title,
                                    ),
                                    ArReaderShell.MODAL,
                                ),
                            )
                        }
                    },
                )
            }

            val diagnostic = uiState.openDiagnostic
            uiState.run.feedback?.takeIf {
                diagnostic?.conversationId == uiState.currentSession?.id && diagnostic?.requestId == it.id
            }?.let { feedback ->
                ArConversationDiagnosticDialog(feedback) {
                    viewModel.processIntent(ArWorkspaceIntent.CloseConversationDiagnostic)
                }
            }

            ArSettingsScreen(uiState.toSettingsScreenState(), viewModel::processIntent)

            // 工作区选择/新建/重命名/删除全局模态弹窗
            ArWorkspaceModal(
                isOpen = uiState.isWorkspaceModalOpen,
                workspaces = uiState.workspaces,
                currentWorkspaceId = uiState.currentWorkspace.id,
                onSelectWorkspace = { ws ->
                    viewModel.processIntent(ArWorkspaceIntent.SelectWorkspace(ws.id))
                },
                onClose = {
                    viewModel.processIntent(ArWorkspaceIntent.CloseWorkspaceModal)
                },
                onCreateWorkspace = { name, dir ->
                    viewModel.processIntent(ArWorkspaceIntent.CreateWorkspace(name, dir))
                },
                onRenameWorkspace = { id, name ->
                    viewModel.processIntent(ArWorkspaceIntent.RenameWorkspace(id, name))
                },
                onDeleteWorkspace = { id ->
                    viewModel.processIntent(ArWorkspaceIntent.DeleteWorkspace(id))
                },
            )

            // 记录需求全局模态弹窗
            ArAddTaskModal(
                isOpen = uiState.isAddTaskModalOpen,
                onConfirm = { type, title, summary, detail, status ->
                    viewModel.processIntent(
                        ArWorkspaceIntent.AddNewRequirement(
                            title = title,
                            type = type,
                            summary = summary,
                            detail = detail,
                            status = status,
                        )
                    )
                },
                onClose = {
                    viewModel.processIntent(ArWorkspaceIntent.CloseAddTaskModal)
                }
            )

            // 新增文档全局模态弹窗
            ArDocCreateModal(
                isOpen = uiState.isDocCreateModalOpen,
                onConfirm = { title, category, description, content ->
                    viewModel.processIntent(
                        ArWorkspaceIntent.AddDocument(title, category, description, content)
                    )
                },
                onClose = {
                    viewModel.processIntent(ArWorkspaceIntent.CloseDocCreateModal)
                }
            )

            // 上下文压缩确认弹窗
            ArCompactConfirmModal(
                isOpen = uiState.isCompactModalOpen,
                onConfirm = {
                    viewModel.processIntent(ArWorkspaceIntent.ConfirmCompact)
                },
                onClose = {
                    viewModel.processIntent(ArWorkspaceIntent.CloseCompactModal)
                }
            )


            // 环境引导全局模态弹窗：工作目录阶段已接真（可跳过，确认经 SetWorkingDirectory 落盘）
            if (uiState.isWelcomeModalOpen) {
                ArWelcomeModal(
                    runtimeTools = uiState.runtimeTools,
                    installStage = uiState.installStage,
                    terminalLogs = uiState.terminalLogs,
                    isInstalling = uiState.isInstallingTools,
                    onStartInstall = {
                        viewModel.processIntent(ArWorkspaceIntent.StartInstallTools)
                    },
                    onCheckEnvironment = {
                        viewModel.processIntent(ArWorkspaceIntent.CheckRuntimeEnvironment)
                    },
                    onClose = {
                        viewModel.processIntent(ArWorkspaceIntent.CloseWelcomeModal)
                    },
                    onOpenWorkspace = {
                        viewModel.processIntent(ArWorkspaceIntent.CloseWelcomeModal)
                        viewModel.processIntent(ArWorkspaceIntent.NavigateTo(ArScreenRoute.WORKSPACE))
                    },
                    workingDirectory = uiState.workingDirectory,
                    legacyDataDirectoryHint = uiState.legacyDataDirectoryHint,
                    onBrowseWorkingDirectory = { path ->
                        // 宿主原生目录选择器后续接线；当前「浏览」等同按输入框当前值确认
                        viewModel.processIntent(ArWorkspaceIntent.SetWorkingDirectory(path))
                    },
                    onSetWorkingDirectory = { path ->
                        viewModel.processIntent(ArWorkspaceIntent.SetWorkingDirectory(path))
                    },
                    suggestNonSystemDrive = suggestNonSystemDrive ||
                        uiState.settingsData.system?.platform?.contains("Windows", ignoreCase = true) == true,
                )
            }

            // 底部居中轻量 Toast 浮层（消费 ShowToast Effect，不破坏既有布局与样式）
            toastMessage?.let { message ->
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 34.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(colors.bgSurfaceStrong.copy(alpha = 0.96f))
                        .border(1.dp, colors.borderSubtle, RoundedCornerShape(10.dp))
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    Text(
                        text = message,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.textPrimary
                    )
                }
            }

            // 顶栏当前项目/会话名旁 ⋮ 的确认与改名弹窗：挂在全屏根容器，避免被顶栏高度裁剪
            val pendingWorkspace = topBarAction?.workspace
            val pendingSession = topBarAction?.session
            ArItemActionModals(
                action = topBarAction?.kind,
                currentName = pendingWorkspace?.name ?: pendingSession?.title.orEmpty(),
                deleteTitle = stringResource(
                    if (pendingWorkspace != null) Res.string.ar_delete_workspace_title
                    else Res.string.ar_delete_session_title
                ),
                deleteMessage = when {
                    pendingWorkspace != null -> stringResource(
                        Res.string.ar_delete_workspace_message,
                        pendingWorkspace.name
                    )
                    pendingSession != null -> stringResource(
                        Res.string.ar_delete_session_message,
                        arSessionDisplayTitle(pendingSession.title)
                    )
                    else -> ""
                },
                renameTitle = stringResource(
                    if (pendingWorkspace != null) Res.string.ar_workspace_rename
                    else Res.string.ar_session_rename
                ),
                onDelete = {
                    when {
                        pendingWorkspace != null ->
                            viewModel.processIntent(ArWorkspaceIntent.DeleteWorkspace(pendingWorkspace.id))
                        pendingSession != null ->
                            viewModel.processIntent(ArWorkspaceIntent.DeleteSession(pendingSession.id))
                    }
                },
                onRename = { name ->
                    when {
                        pendingWorkspace != null ->
                            viewModel.processIntent(ArWorkspaceIntent.RenameWorkspace(pendingWorkspace.id, name))
                        pendingSession != null ->
                            viewModel.processIntent(ArWorkspaceIntent.RenameSession(pendingSession.id, name))
                    }
                },
                onClose = { topBarAction = null },
            )
        }
    }
}
