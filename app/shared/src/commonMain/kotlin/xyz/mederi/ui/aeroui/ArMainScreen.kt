package xyz.mederi.ui.aeroui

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
import mederi.app.shared.generated.resources.ar_toast_compact_done
import mederi.app.shared.generated.resources.ar_toast_compact_skipped_low_tokens
import mederi.app.shared.generated.resources.ar_toast_compact_skipped_too_few
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.core.contract.models.ReasoningMenu
import xyz.mederi.isMacPlatform
import xyz.mederi.ui.aeroui.board.ArBoardView
import xyz.mederi.ui.aeroui.board.ArDocDrawer
import xyz.mederi.ui.aeroui.board.ArTaskDrawer
import xyz.mederi.ui.aeroui.components.ArAddTaskModal
import xyz.mederi.ui.aeroui.components.ArAmbientGlow
import xyz.mederi.ui.aeroui.components.ArCompactConfirmModal
import xyz.mederi.ui.aeroui.components.ArConversationDiagnosticDialog
import xyz.mederi.ui.aeroui.components.ArPlanDocumentDialog
import xyz.mederi.ui.aeroui.components.ArReasoningOptionKeys
import xyz.mederi.ui.aeroui.components.ArWorkspaceModal
import xyz.mederi.ui.aeroui.home.ArHomeScreen
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceEffect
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
    viewModel: ArWorkspaceViewModel = remember { ArWorkspaceViewModel() },
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val compactToastText = stringResource(Res.string.ar_toast_compact_done)
    val compactLowTokensText = stringResource(Res.string.ar_toast_compact_skipped_low_tokens)
    val compactTooFewText = stringResource(Res.string.ar_toast_compact_skipped_too_few)
    // 全局一次性提示（Effect 消费：ShowToast）；视觉克制，随 State 驱动出现与消隐
    var toastMessage by remember { mutableStateOf<String?>(null) }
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
    val reasoningOptions = remember(selectedProvider, selectedModelOption) {
        if (selectedModelOption == null) ArReasoningOptionKeys
        else {
            val providerLevels = selectedProvider?.reasoningLevels.orEmpty().ifEmpty {
                selectedModelOption.reasoningLevels.associateWith { it.lowercase() }
            }
            ReasoningMenu.derive(providerLevels, selectedModelOption.reasoningLevels)
                .ifEmpty { ArReasoningOptionKeys }
        }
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
                    onOpenWorkspaceModal = {
                        viewModel.processIntent(ArWorkspaceIntent.OpenWorkspaceModal)
                    },
                    onSelectSession = { s ->
                        viewModel.processIntent(ArWorkspaceIntent.SelectSession(s.id))
                    },
                    onCreateSession = { title ->
                        viewModel.processIntent(ArWorkspaceIntent.CreateSession(title))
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
                                workSessions = uiState.sessions,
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
                                onSelectModel = { model ->
                                    viewModel.processIntent(ArWorkspaceIntent.ChangeModel(model))
                                },
                                onSelectReasoning = { reasoning ->
                                    viewModel.processIntent(ArWorkspaceIntent.ChangeReasoning(reasoning))
                                },
                                draftText = uiState.homeDraft,
                                onDraftChange = { viewModel.processIntent(ArWorkspaceIntent.UpdateComposerDraft(it)) },
                                models = enabledModels,
                                reasoningOptions = reasoningOptions,
                                apiKeys = activeApiKeys,
                                currentApiKeyId = uiState.currentApiKeyId,
                                currentApiKeyLabel = uiState.currentApiKey,
                                onSelectApiKey = { viewModel.processIntent(ArWorkspaceIntent.ChangeApiKey(it)) },
                                attachments = uiState.pendingAttachments,
                                availableFiles = uiState.dock.snapshot.files.map { it.path },
                                skills = uiState.skills,
                                onAddAttachment = { viewModel.processIntent(ArWorkspaceIntent.AddComposerAttachment(it)) },
                                onRemoveAttachment = { viewModel.processIntent(ArWorkspaceIntent.RemoveComposerAttachment(it)) },
                                onInsertSkill = { viewModel.processIntent(ArWorkspaceIntent.InsertSkillCommand(it)) },
                                reducedMotion = uiState.settingsData.reducedMotion,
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
                                dock = uiState.dock,
                                reducedMotion = uiState.settingsData.reducedMotion,
                                interactions = uiState.interactions,
                                run = uiState.run,
                                rollbackDraft = uiState.rollbackDraft,
                                onIntent = viewModel::processIntent,
                                agentJobs = uiState.agentJobs,
                                isLeftPaneVisible = uiState.isLeftPaneVisible,
                                isRightPaneVisible = uiState.isRightPaneVisible,
                                currentBranch = uiState.currentBranch,
                                currentSandbox = uiState.currentSandbox,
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
                                todos = uiState.todos,
                                mcps = uiState.mcps,
                                skills = uiState.skills,
                                skillsRoot = uiState.skillsRoot,
                                rawMessages = uiState.rawMessages,
                                expandedRawSeqs = uiState.expandedRawSeqs,
                                draftText = uiState.composerDraft,
                                models = enabledModels,
                                reasoningOptions = reasoningOptions,
                                apiKeys = activeApiKeys,
                                currentApiKeyId = uiState.currentApiKeyId,
                                currentApiKeyLabel = uiState.currentApiKey,
                                attachments = uiState.pendingAttachments,
                            )
                        }

                        ArScreenRoute.BOARD -> {
                            ArBoardView(
                                workspace = uiState.currentWorkspace,
                                requirements = uiState.requirements,
                                timeline = uiState.timeline,
                                sessionId = uiState.currentSession?.id,
                                interactions = uiState.interactions,
                                run = uiState.run,
                                onInteraction = viewModel::processIntent,
                                onBackToChat = {
                                    viewModel.processIntent(ArWorkspaceIntent.CloseBoard)
                                },
                                onAddRequirement = {
                                    viewModel.processIntent(ArWorkspaceIntent.OpenAddTaskModal)
                                },
                                onStatusChange = { req, newStatus ->
                                    viewModel.processIntent(
                                        ArWorkspaceIntent.ChangeRequirementStatus(req.id, newStatus)
                                    )
                                },
                                onOpenRequirementDetail = { req ->
                                    viewModel.processIntent(ArWorkspaceIntent.OpenRequirementDetail(req))
                                },
                                onSendCompanionMessage = { text ->
                                    viewModel.processIntent(ArWorkspaceIntent.SendBoardMessage(text))
                                }
                            )
                        }
                    }
                }
            }

            // 全局需求详情滑出抽屉
            ArTaskDrawer(
                requirement = uiState.activeRequirementDrawer,
                onClose = {
                    viewModel.processIntent(ArWorkspaceIntent.CloseRequirementDetail)
                },
                onUpdateRequirement = { req ->
                    viewModel.processIntent(ArWorkspaceIntent.UpdateRequirement(req))
                },
                onDeleteRequirement = { id ->
                    viewModel.processIntent(ArWorkspaceIntent.DeleteRequirement(id))
                }
            )

            // 全局文档阅读滑出抽屉
            ArDocDrawer(
                document = uiState.activeDocDrawer,
                onClose = {
                    viewModel.processIntent(ArWorkspaceIntent.CloseDocDetail)
                }
            )

            uiState.interactions.planDocument?.let { document ->
                ArPlanDocumentDialog(
                    title = document.displayTitle,
                    markdown = document.markdown,
                    failed = document.failed,
                    onRetry = {
                        viewModel.processIntent(
                            ArWorkspaceIntent.OpenPlanDocument(
                                request = document.request,
                                subtaskIndex = document.subtaskIndex,
                                isAcceptanceReport = document.isAcceptanceReport,
                                displayTitle = document.displayTitle,
                            )
                        )
                    },
                    onClose = { viewModel.processIntent(ArWorkspaceIntent.ClosePlanDocument) },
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
                onConfirm = { title, desc, status ->
                    viewModel.processIntent(ArWorkspaceIntent.AddNewRequirement(title, desc, status))
                },
                onClose = {
                    viewModel.processIntent(ArWorkspaceIntent.CloseAddTaskModal)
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

            // 环境引导全局模态弹窗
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
                    }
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
        }
    }
}
