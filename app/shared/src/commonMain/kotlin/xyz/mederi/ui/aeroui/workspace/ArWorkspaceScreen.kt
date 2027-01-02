package xyz.mederi.ui.aeroui.workspace

import xyz.mederi.core.contract.models.ProviderConfig
import xyz.mederi.ui.aeroui.interaction.ArInteractionUiState
import xyz.mederi.ui.aeroui.interaction.ArConversationRun
import xyz.mederi.ui.aeroui.interaction.ArRollbackDraft
import xyz.mederi.ui.aeroui.mvi.ArAssistantPanelTab
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.mvi.ArWorktreeStatusView
import xyz.mederi.ui.aeroui.mvi.ArSubagentPanel
import xyz.mederi.ui.aeroui.mvi.ArSessionAgentDialogState
import xyz.mederi.ui.aeroui.settings.ArSessionAgentSettingsDialog
import xyz.mederi.ui.aeroui.settings.ArSettingsSystem
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.ChevronLeft
import compose.icons.feathericons.X
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_dock_close_tool
import mederi.app.shared.generated.resources.ar_dock_files
import mederi.app.shared.generated.resources.ar_session_new
import mederi.app.shared.generated.resources.ar_session_new_side_chat
import mederi.app.shared.generated.resources.ar_workspace_collapse_right
import mederi.app.shared.generated.resources.ar_workspace_directory_missing
import mederi.app.shared.generated.resources.ar_workspace_directory_rebind
import mederi.app.shared.generated.resources.ar_workspace_expand_right
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.core.contract.dto.FileAttachment
import xyz.mederi.core.contract.models.ApiKeyOption
import xyz.mederi.core.contract.models.ImageAttachment
import xyz.mederi.core.contract.models.ModelOption
import xyz.mederi.core.contract.models.PastedTextAttachment
import xyz.mederi.ui.aeroui.components.ArIconButton
import xyz.mederi.ui.aeroui.components.ArSessionArchiveConfirmModal
import xyz.mederi.ui.aeroui.components.ArSessionDeleteConfirmModal
import xyz.mederi.ui.aeroui.ArAgentJob
import xyz.mederi.ui.aeroui.ArAgentStatus
import xyz.mederi.ui.aeroui.ArBgTaskItem
import xyz.mederi.ui.aeroui.ArAppMode
import xyz.mederi.ui.aeroui.ArDocCategory
import xyz.mederi.ui.aeroui.ArDocumentItem
import xyz.mederi.ui.aeroui.ArMcpEditDraft
import xyz.mederi.ui.aeroui.ArMcpItem
import xyz.mederi.ui.aeroui.ArTimelineItem
import xyz.mederi.ui.aeroui.ArPlanOverviewItem
import xyz.mederi.ui.aeroui.ArScreenRoute
import xyz.mederi.core.contract.models.ProjectDocCenterItem
import xyz.mederi.core.contract.models.ProjectPlanItem
import xyz.mederi.ui.aeroui.ArRawMessageItem
import xyz.mederi.ui.aeroui.ArRequirementItem
import xyz.mederi.ui.aeroui.ArSessionItem
import xyz.mederi.ui.aeroui.ArSkillItem
import xyz.mederi.ui.aeroui.ArTodoItem
import xyz.mederi.ui.aeroui.ArWorkspaceItem
import xyz.mederi.ui.aeroui.data.ArAssistantMemory
import xyz.mederi.ui.aeroui.data.ArAssistantPersona
import xyz.mederi.ui.aeroui.data.ArAssistantTask
import xyz.mederi.ui.aeroui.data.ArCredentialItem
import xyz.mederi.ui.aeroui.data.ArCredentialSite
import xyz.mederi.ui.aeroui.home.ArLeftPaneExpandTab
import xyz.mederi.ui.aeroui.home.ArLeftSessionRail
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.advanceDragWidth
import xyz.mederi.ui.aeroui.theme.quantizeDockWidth
import xyz.mederi.ui.aeroui.theme.LocalArColors
import xyz.mederi.ui.aeroui.tools.ArDockFileSidebar
import xyz.mederi.ui.aeroui.tools.ArDockResizeHandle
import xyz.mederi.ui.aeroui.tools.ArDockTool
import xyz.mederi.ui.aeroui.tools.ArDockToolPane
import xyz.mederi.ui.aeroui.tools.ArDockUiState
import xyz.mederi.ui.aeroui.tools.ArDrawerSide
import xyz.mederi.ui.aeroui.tools.ArResizableDockPane
import xyz.mederi.ui.aeroui.tools.ArResizableDrawer
import xyz.mederi.ui.aeroui.tools.ArWorkspaceDock

/**
 * Aero UI 三栏响应式工作台整合屏幕
 */
@Composable
fun ArWorkspaceScreen(
    currentWorkspace: ArWorkspaceItem,
    currentSession: ArSessionItem?,
    requirements: List<ArRequirementItem>,
    documents: List<ArDocumentItem>,
    sessions: List<ArSessionItem>,
    /** 跨全部项目的工作会话（按 updatedAtMillis 倒序）；为空时退回当前项目 [sessions] */
    allWorkSessions: List<ArSessionItem> = emptyList(),
    timeline: List<ArTimelineItem>,
    /** 当前会话历史是否已到达（骨架屏信号）；默认 true 保持既有调用点/测试宿主零影响。 */
    isTimelineLoaded: Boolean = true,
    dock: ArDockUiState,
    interactions: ArInteractionUiState,
    /** 系统资源读数（settingsData.system）：对话列底部 dock 栏左侧显示，为空则不显示 */
    system: ArSettingsSystem? = null,
    run: ArConversationRun = ArConversationRun(),
    rollbackDraft: ArRollbackDraft? = null,
    onIntent: (ArWorkspaceIntent) -> Unit,
    /** 目录守卫：项目绑定目录缺失时改绑目录（默认空实现，ArMainScreen 接线 RebindProjectDirectory） */
    onRebindDirectory: (String) -> Unit = {},
    agentJobs: List<ArAgentJob>,
    isLeftPaneVisible: Boolean,
    isRightPaneVisible: Boolean,
    currentBranch: String,
    currentSandbox: String,
    /** 助理模式沙盒档（per-project "assistant"，与工作模式 currentSandbox 分离，不串档） */
    assistantSandbox: String = "controlled",
    currentPlanApproval: String,
    currentModel: String,
    currentReasoning: String,
    overviewExpandedRow: String,
    usedTokens: Long,
    maxTokens: Long,
    thresholdPercent: Int,
    bgTasks: List<ArBgTaskItem>,
    plans: List<ArPlanOverviewItem>,
    /** 当前项目级计划（活跃 + 归档，status/version 为 core 原值） */
    projectPlans: List<ProjectPlanItem> = emptyList(),
    /** 左栏概览「最近文档」数据源（文档中心，含未读标记）；与 BOARD 第四栏同源 */
    docCenterItems: List<ProjectDocCenterItem> = emptyList(),
    /** 概览「有汇报未读」徽章 → 验收汇报（列表位置 → 全文抽屉） */
    onOpenPlanReport: (ProjectPlanItem) -> Unit = {},
    todos: List<ArTodoItem>,
    mcps: List<ArMcpItem>,
    mcpEditDraft: ArMcpEditDraft? = null,
    skills: List<ArSkillItem>,
    rawMessages: List<ArRawMessageItem>,
    expandedRawSeqs: Set<Int>,
    appMode: ArAppMode = ArAppMode.AGENT,
    /** 左栏 segment 当前显示的会话列表类型（仅决定左栏列表与新建按钮，不改本页布局） */
    sessionListMode: ArAppMode = ArAppMode.AGENT,
    assistantSessions: List<ArSessionItem>,
    modifier: Modifier = Modifier,
    requestCount: Int? = null,
    cacheHitPercent: Int? = null,
    inputTokensSummary: String? = null,
    cacheHitSummary: String? = null,
    outputTokensSummary: String? = null,
    draftText: String? = null,
    /** 活跃输入快照上抛（关窗 flush 通道）：(sessionId, 当前全文)；null = 离开组合。可选，默认不上抛。 */
    onActiveDraft: ((Pair<String, String>?) -> Unit)? = null,
    models: List<ModelOption> = emptyList(),
    providerNames: Map<String, String> = emptyMap(),
    reasoningMenus: Map<String, List<String>> = emptyMap(),
    apiKeys: List<ApiKeyOption> = emptyList(),
    currentApiKeyId: String? = null,
    currentApiKeyLabel: String = currentWorkspace.apiKey,
    attachments: List<FileAttachment> = emptyList(),
    // ── 真实剪贴板粘贴 / 结构化附件（图片 + 粘贴大文本）──
    pendingImages: List<ImageAttachment> = emptyList(),
    pendingPastedTexts: List<PastedTextAttachment> = emptyList(),
    modelSupportsImages: Boolean = true,
    imageStrippedNotice: String? = null,
    // 助理模式右侧三 Tab 面板（任务 / 身份 / 密码），数据经 MVI 链路由 ArAssistantRepository 驱动
    assistantPanelTab: ArAssistantPanelTab = ArAssistantPanelTab.TASKS,
    assistantTaskDetailId: String? = null,
    assistantTasks: List<ArAssistantTask> = emptyList(),
    assistantPersona: ArAssistantPersona = ArAssistantPersona("", ""),
    assistantMemories: List<ArAssistantMemory> = emptyList(),
    assistantCredentialSites: List<ArCredentialSite> = emptyList(),
    assistantCredentials: List<ArCredentialItem> = emptyList(),
    /** 子代理详情面板数据切片（null = 收起；默认 null 不破坏既有调用/测试） */
    subagentPanel: ArSubagentPanel? = null,
    /** 会话子代理设置弹窗状态（null = 关闭） */
    sessionAgentDialog: ArSessionAgentDialogState? = null,
    /** 供应商配置（会话子代理弹窗的模型/Key 选择数据源） */
    settingsProviders: List<ProviderConfig> = emptyList(),
    /** 停止子代理（确认后 agentId 上抛；默认映射 CancelAgentJob 意图，宿主可覆盖） */
    onStopSubagent: (String) -> Unit = { onIntent(ArWorkspaceIntent.CancelAgentJob(it)) },
    railFooter: @Composable () -> Unit = {},
    /** 当前项目的已归档会话（左栏底部折叠区） */
    archivedSessions: List<ArSessionItem> = emptyList(),
    /** 当前会话工作区状态（挂 ArConversationArea 输入框上方状态条） */
    worktreeStatus: ArWorktreeStatusView? = null,
    worktreeStatusFailed: Boolean = false,
) {
    val colors = LocalArColors.current
    val isAssistant = appMode == ArAppMode.CHAT
    val workSessionSource = allWorkSessions.ifEmpty { sessions }
    val newSessionTitle = stringResource(Res.string.ar_session_new)
    val newSideChatTitle = stringResource(Res.string.ar_session_new_side_chat)

    // 概览「会话文档」：从当前会话时间线 artifact 投影（替代 Fake 演示数据），按 identifier 去重保序
    val (sessionDocs, docIdToArtifact) = remember(timeline) {
            val artifacts = timeline
                .filterIsInstance<ArTimelineItem.Message>()
                .mapNotNull { it.message.artifact }
                .distinctBy { it.identifier }
            artifacts.map { artifact ->
                ArDocumentItem(
                    id = artifact.identifier,
                    title = artifact.title,
                    category = ArDocCategory.DELIVERABLE,
                    content = artifact.content,
                    docId = artifact.identifier,
                )
            } to artifacts.associateBy { it.identifier }
        }

    BoxWithConstraints(
        modifier = modifier.fillMaxSize()
    ) {
        val screenWidth = maxWidth
        val activeDock = dock.takeIf { !isAssistant && it.workspaceId == currentWorkspace.id } ?: ArDockUiState()
        val dockTool = activeDock.tool
        val canDockRight = screenWidth >= 1080.dp
        val showFilesSidebar = activeDock.explorerOpen && canDockRight
        val showExplorerOverlay = activeDock.explorerOpen && !canDockRight && dockTool == null
        val showToolOverlay = dockTool != null && !canDockRight
        val dockedTool = dockTool.takeIf { canDockRight }

        // 柔和微弱的面板发丝边框颜色（约 5.5% 不透明度，克制细腻，绝不突兀刺眼）
        val panelBorderColor = colors.panelHairline

        // 左侧文件边栏宽托管一份（停靠边栏与紧凑抽屉共用 requestedLeftFilesWidth，窗口断点切换不丢偏好）：
        // 上限按形态分口径——停靠 45%（与右栏对称，max 560dp），紧凑 90%（沿用原固定宽抽屉口径，
        // 45% 在 390dp 窄屏会退化为 175.5dp < min 令 quantizeDockWidth 返回 max、无变宽空间）。
        // min 经 minOf(screen,240) 守卫防退化区间（与 toolMinWidth 同法），
        // coerceIn 改用 quantizeDockWidth（min>max 时 max 优先）避免退化区间抛异常。
        var requestedLeftFilesWidth by rememberSaveable(currentWorkspace.id) { mutableStateOf<Float?>(null) }
        var resizingLeftFiles by remember { mutableStateOf(false) }
        // 拖动期原始宽度（未量化）：拖动中只跟指针走，松手才量化提交（每帧量化会吞掉亚步进 delta → 不跟手/飘逸）。
        var dragLeftFilesWidth by remember { mutableStateOf<Dp?>(null) }
        val leftFilesMax = if (canDockRight) {
            minOf(screenWidth * 0.45f, 560.dp)
        } else {
            minOf(screenWidth * 0.9f, 560.dp)
        }
        val leftFilesMin = minOf(screenWidth, 240.dp)
        val committedLeftFilesWidth = quantizeDockWidth(
            requestedLeftFilesWidth?.dp ?: ArDimens.ProjectPaneWidth,
            0.dp,
            leftFilesMin,
            leftFilesMax,
        )
        val leftFilesWidth = dragLeftFilesWidth ?: committedLeftFilesWidth
        val resizeLeftFiles: (Dp) -> Unit = { change ->
            val activeDragWidth = dragLeftFilesWidth
            if (activeDragWidth != null) {
                dragLeftFilesWidth = advanceDragWidth(activeDragWidth, change, leftFilesMin, leftFilesMax)
            } else {
                requestedLeftFilesWidth = quantizeDockWidth(
                    committedLeftFilesWidth, change, leftFilesMin, leftFilesMax,
                ).value
            }
        }
        val onLeftFilesDragState: (Boolean) -> Unit = { isDragging ->
            if (isDragging) {
                if (dragLeftFilesWidth == null) dragLeftFilesWidth = committedLeftFilesWidth
            } else {
                dragLeftFilesWidth?.let { raw ->
                    requestedLeftFilesWidth =
                        quantizeDockWidth(raw, 0.dp, leftFilesMin, leftFilesMax).value
                }
                dragLeftFilesWidth = null
            }
            resizingLeftFiles = isDragging
        }

        var requestedToolWidth by rememberSaveable(currentWorkspace.id) { mutableStateOf<Float?>(null) }
        var resizingTool by remember { mutableStateOf(false) }
        var dragToolWidth by remember { mutableStateOf<Dp?>(null) }
        val toolMaxWidth = if (canDockRight) {
            (screenWidth - 360.dp).coerceAtLeast(0.dp)
        } else {
            screenWidth * 0.95f
        }
        val toolMinWidth = minOf(if (canDockRight) 320.dp else 260.dp, toolMaxWidth)
        val defaultToolWidth = if (canDockRight) {
            minOf(screenWidth * 0.45f, 640.dp)
        } else {
            minOf(screenWidth * 0.9f, 560.dp)
        }
        val committedToolWidth = (requestedToolWidth?.dp ?: defaultToolWidth).coerceIn(toolMinWidth, toolMaxWidth)
        val toolWidth = dragToolWidth ?: committedToolWidth
        val resizeTool: (Dp) -> Unit = { change ->
            val activeDragWidth = dragToolWidth
            if (activeDragWidth != null) {
                dragToolWidth = advanceDragWidth(activeDragWidth, change, toolMinWidth, toolMaxWidth)
            } else {
                requestedToolWidth = quantizeDockWidth(
                    committedToolWidth, change, toolMinWidth, toolMaxWidth,
                ).value
            }
        }
        val onToolDragState: (Boolean) -> Unit = { isDragging ->
            if (isDragging) {
                if (dragToolWidth == null) dragToolWidth = committedToolWidth
            } else {
                dragToolWidth?.let { raw ->
                    requestedToolWidth = quantizeDockWidth(raw, 0.dp, toolMinWidth, toolMaxWidth).value
                }
                dragToolWidth = null
            }
            resizingTool = isDragging
        }

        // 目录守卫：工作模式且当前工作区目录缺失时，禁用发送并在 composer 区显式提示 + 提供改绑入口
        val directoryMissing = !isAssistant && currentWorkspace.directoryMissing
        // 子代理运行态：派发卡轮廓转光与概览状态点呼吸共用同一份实时状态源（agentJobs）
        val runningAgentIds = remember(agentJobs) {
            agentJobs.filter { it.status == ArAgentStatus.RUNNING }.map { it.id }.toSet()
        }
        val conversation: @Composable (Modifier) -> Unit = { conversationModifier ->
            Box(modifier = conversationModifier) {
                ArConversationArea(
                    workspace = currentWorkspace,
                session = currentSession,
                timeline = timeline,
                isTimelineLoaded = isTimelineLoaded,
                interactions = interactions,
                run = run,
                rollbackDraft = rollbackDraft,
                onInteraction = onIntent,
                currentBranch = currentBranch,
                currentSandbox = currentSandbox,
                currentPlanApproval = currentPlanApproval,
                currentModel = currentModel,
                currentReasoning = currentReasoning,
                onSendMessage = { text -> if (!directoryMissing) onIntent(ArWorkspaceIntent.SendMessage(text)) },
                onWorkspaceChipClick = { onIntent(ArWorkspaceIntent.OpenWorkspaceModal) },
                onBranchChipClick = { onIntent(ArWorkspaceIntent.OpenWorktreeDrawer) },
                worktreeStatus = worktreeStatus,
                worktreeStatusFailed = worktreeStatusFailed,
                onSelectSandbox = { onIntent(ArWorkspaceIntent.ChangeSandbox(it)) },
                assistantSandbox = assistantSandbox,
                onSelectAssistantSandbox = { onIntent(ArWorkspaceIntent.ChangeAssistantSandbox(it)) },
                onSelectApproval = { onIntent(ArWorkspaceIntent.ChangePlanApproval(it)) },
                onConfirmModelReasoning = { model, reasoning ->
                    onIntent(ArWorkspaceIntent.ChangeModelAndReasoning(model, reasoning))
                },
                isAssistantMode = isAssistant,
                modifier = conversationModifier,
                draftText = draftText,
                onDraftChange = { onIntent(ArWorkspaceIntent.UpdateComposerDraft(it)) },
                onActiveDraft = onActiveDraft,
                models = models,
                providerNames = providerNames,
                reasoningMenus = reasoningMenus,
                apiKeys = apiKeys,
                currentApiKeyId = currentApiKeyId,
                currentApiKeyLabel = currentApiKeyLabel,
                onSelectApiKey = { onIntent(ArWorkspaceIntent.ChangeApiKey(it)) },
                attachments = attachments,
                availableFiles = activeDock.snapshot.files.map { it.path },
                skills = skills,
                onAddAttachment = { onIntent(ArWorkspaceIntent.AddComposerAttachment(it)) },
                onRemoveAttachment = { onIntent(ArWorkspaceIntent.RemoveComposerAttachment(it)) },
                pendingImages = pendingImages,
                pendingPastedTexts = pendingPastedTexts,
                modelSupportsImages = modelSupportsImages,
                imageStrippedNotice = imageStrippedNotice,
                onAttachImage = { onIntent(ArWorkspaceIntent.AttachImage(it.bytes, it.mimeType, it.width, it.height)) },
                onRemoveImage = { onIntent(ArWorkspaceIntent.RemoveImage(it)) },
                onAttachPastedText = { onIntent(ArWorkspaceIntent.AttachPastedText(it)) },
                onRemovePastedText = { onIntent(ArWorkspaceIntent.RemovePastedText(it)) },
                onDismissImageStrippedNotice = { onIntent(ArWorkspaceIntent.DismissImageStrippedNotice) },
                onInsertSkill = { onIntent(ArWorkspaceIntent.InsertSkillCommand(it)) },
                runningAgentIds = runningAgentIds,
                sessionArchived = currentSession?.archivedAt != null,
                onRestoreArchived = {
                    currentSession?.let { onIntent(ArWorkspaceIntent.RestoreArchivedConversation(it.id)) }
                },
                )

                if (directoryMissing) {
                    ArDirectoryMissingBanner(
                        modifier = Modifier.align(Alignment.BottomCenter),
                        onRebind = { onRebindDirectory(currentWorkspace.id) },
                    )
                }
            }
        }

        // 手风琴临时浮层（窄屏留白不足时由边沿把手打开；仅当前界面会话有效，不持久化）
        var leftOverlay by remember { mutableStateOf(false) }
        var rightOverlay by remember { mutableStateOf(false) }
        // 删除会话确认弹窗：待确认会话（null = 弹窗关闭）；瞬态交互留局部态，不进 MVI
        var pendingDeleteSession by remember { mutableStateOf<ArSessionItem?>(null) }
        // 归档会话确认弹窗：待确认会话（null = 弹窗关闭）；瞬态交互留局部态，不进 MVI
        var pendingArchiveSession by remember { mutableStateOf<ArSessionItem?>(null) }

        val workLeftInset = if (showFilesSidebar) leftFilesWidth else 0.dp
        val workRightPopup = if (dockedTool != null) toolWidth else 0.dp
        // 留白判定：与手动收起/浮层无关（sideMargin 只看内容容器与对话列宽）
        val workSideMargin = computeArShellGeometry(
            windowWidth = screenWidth,
            leftInsetWidth = workLeftInset,
            rightPopupWidth = workRightPopup,
            conversationMaxWidth = ArDimens.ChatMaxWidth,
        ).sideMargin
        val leftAutoAllowed = workSideMargin >= ArDimens.ProjectPaneWidth + ArShellAccordionGap
        val rightAutoAllowed = dockedTool == null &&
            workSideMargin >= ArDimens.SessionOverviewWidth + ArShellAccordionGap
        // 临时浮层只在「自动规则不显示、且这一侧没被别的工具占着」时生效
        val leftOverlayActive = leftOverlay && !leftAutoAllowed && !showFilesSidebar && !showExplorerOverlay
        val rightOverlayActive = rightOverlay && !rightAutoAllowed && dockedTool == null
        // 留白变够（或这一侧被工具占用）后清掉临时浮层状态：窗口再缩窄时面板按自动规则隐去，不会自己弹出来
        LaunchedEffect(leftAutoAllowed, showFilesSidebar, showExplorerOverlay) {
            if (leftOverlay && (leftAutoAllowed || showFilesSidebar || showExplorerOverlay)) leftOverlay = false
        }
        LaunchedEffect(rightAutoAllowed, dockedTool) {
            if (rightOverlay && (rightAutoAllowed || dockedTool != null)) rightOverlay = false
        }
        val workBaseGeometry = computeArShellGeometry(
            windowWidth = screenWidth,
            leftInsetWidth = workLeftInset,
            rightPopupWidth = workRightPopup,
            conversationMaxWidth = ArDimens.ChatMaxWidth,
            leftManualCollapsed = !isLeftPaneVisible,
            rightManualCollapsed = !isRightPaneVisible,
            leftOverlay = leftOverlayActive,
            rightOverlay = rightOverlayActive,
        )
        // 文件边栏（显式工具）占左侧时，会话列表手风琴不再显示
        val workGeometry = if (showFilesSidebar) {
            workBaseGeometry.copy(leftAccordionVisible = false)
        } else {
            workBaseGeometry
        }

        if (isAssistant) {
            ArShellLayout(
                geometry = workGeometry,
                leftAccordionWidth = ArDimens.ProjectPaneWidth,
                rightAccordionWidth = ArDimens.SessionOverviewWidth,
                contentFillsContainer = true,
                modifier = Modifier.fillMaxSize(),
                leftAccordion = {
                    Box(modifier = Modifier.fillMaxHeight().testTag("ar-pane-content-left")) {
                        ArLeftSessionRail(
                            listMode = sessionListMode,
                            workspaceName = currentWorkspace.name,
                            currentWorkspaceId = currentWorkspace.id,
                            workSessions = workSessionSource,
                            assistantSessions = assistantSessions,
                            currentSession = currentSession,
                            onSelectSession = { onIntent(ArWorkspaceIntent.SelectSession(it.id)) },
                            onCreateWorkSession = { onIntent(ArWorkspaceIntent.CreateSession(newSessionTitle)) },
                            onCreateSideChat = { onIntent(ArWorkspaceIntent.CreateSession(newSideChatTitle)) },
                            onRenameSession = { s, title -> onIntent(ArWorkspaceIntent.RenameSession(s.id, title)) },
                            onDeleteSession = { s -> pendingDeleteSession = s },
                            archivedSessions = archivedSessions,
                            onTogglePin = { s -> onIntent(ArWorkspaceIntent.ToggleConversationPinned(s.id)) },
                            onArchive = { s -> pendingArchiveSession = s },
                            onRestoreArchived = { s -> onIntent(ArWorkspaceIntent.RestoreArchivedConversation(s.id)) },
                            onEnsureMainChat = { onIntent(ArWorkspaceIntent.EnsureMainChat) },
                            onSelectListMode = { onIntent(ArWorkspaceIntent.SwitchSessionListMode(it)) },
                            onCollapse = {
                                if (leftOverlayActive) {
                                    leftOverlay = false
                                } else {
                                    onIntent(ArWorkspaceIntent.ToggleLeftPane)
                                }
                            },
                            modifier = Modifier.width(ArDimens.ProjectPaneWidth),
                            footer = railFooter,
                        )
                        ArLeftPanelBorder(
                            color = panelBorderColor,
                            radius = 12.dp,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                },
                rightAccordion = {
                    Box(modifier = Modifier.fillMaxHeight().testTag("ar-pane-content-right")) {
                        ArAssistantPanel(
                            tasks = assistantTasks,
                            persona = assistantPersona,
                            memories = assistantMemories,
                            sites = assistantCredentialSites,
                            credentials = assistantCredentials,
                            tab = assistantPanelTab,
                            taskDetailId = assistantTaskDetailId,
                            onIntent = onIntent,
                            modifier = Modifier.width(ArDimens.SessionOverviewWidth),
                        )
                        ArRightPanelBorder(
                            color = panelBorderColor,
                            radius = 12.dp,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                },
                content = {
                    conversation(Modifier.fillMaxSize())
                },
                scrim = {
                    ArAccordionScrim(
                        onDismiss = {
                            leftOverlay = false
                            rightOverlay = false
                        },
                    )
                },
            )
        } else {
            ArShellLayout(
                geometry = workGeometry,
                leftAccordionWidth = ArDimens.ProjectPaneWidth,
                rightAccordionWidth = ArDimens.SessionOverviewWidth,
                contentFillsContainer = true,
                modifier = Modifier.fillMaxSize(),
                leftInset = {
                    if (showFilesSidebar) {
                        Box(
                            modifier = Modifier.fillMaxSize().testTag("ar-pane-content-left"),
                        ) {
                            ArDockFileSidebar(
                                dock = activeDock,
                                onIntent = onIntent,
                                modifier = Modifier.fillMaxSize(),
                                containerColor = colors.bgPanel,
                            )
                            ArDockResizeHandle(
                                side = ArDrawerSide.START,
                                dragging = resizingLeftFiles,
                                onDragState = onLeftFilesDragState,
                                onResize = resizeLeftFiles,
                                modifier = Modifier.align(Alignment.CenterEnd),
                            )
                        }
                    }
                },
                rightPopup = {
                    if (dockedTool != null) {
                        ArResizableDockPane(
                            width = toolWidth,
                            side = ArDrawerSide.END,
                            showHandle = true,
                            dragging = resizingTool,
                            onDraggingChange = onToolDragState,
                            onResize = resizeTool,
                            borderColor = panelBorderColor,
                            modifier = Modifier.testTag("ar-pane-slot-right"),
                        ) {
                            ArDockToolPane(
                                dock = activeDock.copy(tool = dockedTool),
                                sessionId = currentSession?.id.orEmpty(),
                                onIntent = onIntent,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                },
                leftAccordion = {
                    Box(modifier = Modifier.fillMaxHeight().testTag("ar-pane-content-left")) {
                        ArLeftSessionRail(
                            listMode = sessionListMode,
                            workspaceName = currentWorkspace.name,
                            currentWorkspaceId = currentWorkspace.id,
                            workSessions = workSessionSource,
                            assistantSessions = assistantSessions,
                            currentSession = currentSession,
                            onSelectSession = { onIntent(ArWorkspaceIntent.SelectSession(it.id)) },
                            onCreateWorkSession = { onIntent(ArWorkspaceIntent.CreateSession(newSessionTitle)) },
                            onCreateSideChat = { onIntent(ArWorkspaceIntent.CreateSession(newSideChatTitle)) },
                            onRenameSession = { s, title -> onIntent(ArWorkspaceIntent.RenameSession(s.id, title)) },
                            onDeleteSession = { s -> pendingDeleteSession = s },
                            archivedSessions = archivedSessions,
                            onTogglePin = { s -> onIntent(ArWorkspaceIntent.ToggleConversationPinned(s.id)) },
                            onArchive = { s -> pendingArchiveSession = s },
                            onRestoreArchived = { s -> onIntent(ArWorkspaceIntent.RestoreArchivedConversation(s.id)) },
                            onEnsureMainChat = { onIntent(ArWorkspaceIntent.EnsureMainChat) },
                            onSelectListMode = { onIntent(ArWorkspaceIntent.SwitchSessionListMode(it)) },
                            onCollapse = {
                                if (leftOverlayActive) {
                                    leftOverlay = false
                                } else {
                                    onIntent(ArWorkspaceIntent.ToggleLeftPane)
                                }
                            },
                            modifier = Modifier.width(ArDimens.ProjectPaneWidth),
                            footer = railFooter,
                        )
                        ArLeftPanelBorder(
                            color = panelBorderColor,
                            radius = 12.dp,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                },
                rightAccordion = {
                    Box(modifier = Modifier.fillMaxHeight().testTag("ar-pane-content-right")) {
                        ArSessionOverviewPane(
                            session = currentSession,
                            agentJobs = agentJobs,
                            expandedRowId = overviewExpandedRow,
                            usedTokens = usedTokens,
                            maxTokens = maxTokens,
                            thresholdPercent = thresholdPercent,
                            currentModel = currentModel,
                            requestCount = requestCount,
                            cacheHitPercent = cacheHitPercent,
                            inputTokensSummary = inputTokensSummary,
                            cacheHitSummary = cacheHitSummary,
                            outputTokensSummary = outputTokensSummary,
                            bgTasks = bgTasks,
                            documents = sessionDocs,
                            todos = todos,
                            mcps = mcps,
                            skills = skills,
                            rawMessages = rawMessages,
                            expandedRawSeqs = expandedRawSeqs,
                            onToggleRow = { onIntent(ArWorkspaceIntent.ToggleOverviewRow(it)) },
                            onChangeThreshold = { onIntent(ArWorkspaceIntent.ChangeThresholdPercent(it)) },
                            onOpenCompact = { onIntent(ArWorkspaceIntent.OpenCompactModal) },
                            isCompacting = run.isCompacting,
                            onToggleMcp = { onIntent(ArWorkspaceIntent.ToggleMcp(it)) },
                            onRemoveSkill = { onIntent(ArWorkspaceIntent.RemoveSkill(it)) },
                            onSetSkillEnabled = { name, enabled ->
                                onIntent(ArWorkspaceIntent.SetSkillEnabled(name, enabled))
                            },
                            onInstallSkill = { onIntent(ArWorkspaceIntent.InstallSkill(it)) },
                            onRefreshSkills = { onIntent(ArWorkspaceIntent.RefreshSkills) },
                            onAddMcp = { onIntent(ArWorkspaceIntent.AddMcp(it)) },
                            onRefreshMcps = { onIntent(ArWorkspaceIntent.RefreshMcps) },
                            onOpenMcpEdit = { onIntent(ArWorkspaceIntent.OpenMcpEdit(it)) },
                            onSubmitMcpEdit = { name, json ->
                                onIntent(ArWorkspaceIntent.UpdateMcp(name, json))
                            },
                            onDeleteMcp = { onIntent(ArWorkspaceIntent.DeleteMcp(it)) },
                            onVerifyMcp = { onIntent(ArWorkspaceIntent.VerifyMcp(it)) },
                            mcpEditDraft = mcpEditDraft,
                            onCloseMcpEdit = { onIntent(ArWorkspaceIntent.CloseMcpEdit) },
                            onToggleRaw = { onIntent(ArWorkspaceIntent.ToggleRawMessage(it)) },
                            onStopBgTask = { onIntent(ArWorkspaceIntent.StopBgTask(it)) },
                            onCancelAgentJob = { onIntent(ArWorkspaceIntent.CancelAgentJob(it)) },
                            onOpenAgentJob = { onIntent(ArWorkspaceIntent.OpenSubagentPanel(it)) },
                            onConfigureSubagents = { onIntent(ArWorkspaceIntent.OpenSessionAgentDialog) },
                            workspace = currentWorkspace,
                            requirements = requirements,
                            projectPlans = projectPlans,
                            onOpenBoard = { onIntent(ArWorkspaceIntent.OpenBoard) },
                            onOpenPlanDetail = { plan ->
                                onIntent(ArWorkspaceIntent.OpenPlanDetail(currentWorkspace.id, plan.id))
                            },
                            onOpenPlanReport = onOpenPlanReport,
                            // 概览文档来自时间线 artifact：点选打开只读阅读器（OpenArtifact → READER）
                            onSelectDoc = { doc ->
                                docIdToArtifact[doc.docId]?.let { artifact ->
                                    onIntent(ArWorkspaceIntent.OpenArtifact(artifact))
                                }
                            },
                            onCollapse = {
                                if (rightOverlayActive) {
                                    rightOverlay = false
                                } else {
                                    onIntent(ArWorkspaceIntent.ToggleRightPane)
                                }
                            },
                            modifier = Modifier.width(ArDimens.SessionOverviewWidth),
                        )
                        ArRightPanelBorder(
                            color = panelBorderColor,
                            radius = 12.dp,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                },
                content = {
                    ArWorkspaceDock(
                        dock = activeDock,
                        onIntent = onIntent,
                        modifier = Modifier.fillMaxSize(),
                        system = system,
                        conversation = conversation,
                    )
                },
                scrim = {
                    ArAccordionScrim(
                        onDismiss = {
                            leftOverlay = false
                            rightOverlay = false
                        },
                    )
                },
            )
        }

        ArResizableDrawer(
            visible = showToolOverlay,
            onClose = { onIntent(ArWorkspaceIntent.CloseDockTool) },
            side = ArDrawerSide.END,
            hostedWidth = toolWidth,
            onWidthChange = { requestedToolWidth = it.value },
            dragging = resizingTool,
            onDraggingChange = { resizingTool = it },
            scrim = true,
            // ArDockToolPane 自带 ArSurface 背景与 SpacingMd 内边距，容器不再叠加旧抽屉内边距
            contentPadding = 0.dp,
            modifier = Modifier.fillMaxSize(),
        ) {
            // key(dockTool)：抽屉开着切换工具时内容以 dockTool 重组（原 AnimatedContent 时序等价）
            key(dockTool) {
                ArDockToolPane(
                    dock = activeDock.copy(tool = dockTool),
                    sessionId = currentSession?.id.orEmpty(),
                    onIntent = onIntent,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        // 紧凑左侧文件抽屉进容器（scrim=true）：遮罩由容器接管（点遮罩 onClose=ToggleDockExplorer，
        // 语义与原共享遮罩一致）；宽与停靠边栏共享 requestedLeftFilesWidth 一份托管宽。
        ArResizableDrawer(
            visible = showExplorerOverlay,
            onClose = { onIntent(ArWorkspaceIntent.ToggleDockExplorer) },
            side = ArDrawerSide.START,
            hostedWidth = leftFilesWidth,
            onWidthChange = { requestedLeftFilesWidth = it.value },
            dragging = resizingLeftFiles,
            onDraggingChange = { resizingLeftFiles = it },
            scrim = true,
            // ArDockFileSidebar 自带 ArSurface 背景与 SpacingMd 内边距，容器不再叠加默认内边距
            contentPadding = 0.dp,
            modifier = Modifier.fillMaxSize(),
        ) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = ArDimens.SpacingMd),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(Res.string.ar_dock_files), modifier = Modifier.weight(1f), color = colors.textPrimary)
                    ArIconButton(
                        icon = FeatherIcons.X,
                        contentDescription = stringResource(Res.string.ar_dock_close_tool),
                        onClick = { onIntent(ArWorkspaceIntent.ToggleDockExplorer) },
                    )
                }
                ArDockFileSidebar(activeDock, onIntent, Modifier.fillMaxSize())
            }
        }

        // 左栏收起时贴在窗口左边沿的展开标签（与首页共用；展开态折叠按钮在左栏头部）
        if (!workGeometry.leftAccordionVisible && !showFilesSidebar && !showExplorerOverlay) {
            ArLeftPaneExpandTab(
                onClick = {
                    if (leftAutoAllowed) {
                        onIntent(ArWorkspaceIntent.ToggleLeftPane)
                    } else {
                        leftOverlay = true
                        rightOverlay = false
                    }
                },
                modifier = Modifier.align(Alignment.TopStart).offset(y = 14.dp),
            )
        }

        // 右侧折叠/展开联动标签按钮（工作模式的概览面板与助理模式的三 Tab 面板共用；
        // 收起时贴在右边沿像标签，展开时平滑位移至面板左上角（标题左侧）并旋转）
        if (!showExplorerOverlay && dockTool == null) {
            val rightProgress by animateFloatAsState(
                targetValue = if (workGeometry.rightAccordionVisible) 1f else 0f,
                animationSpec = spring(
                    stiffness = Spring.StiffnessMediumLow,
                    dampingRatio = Spring.DampingRatioNoBouncy,
                ),
                label = "ar-right-accordion-handle-progress",
            )

            val rightBtnWidth = lerp(20.dp, 24.dp, rightProgress)
            val rightBtnHeight = lerp(32.dp, 24.dp, rightProgress)
            val rightCornerEnd = (rightProgress * 6).dp
            val rightBgColor = if (rightProgress < 0.2f) colors.bgSurfaceStrong else Color.Transparent
            val rightBorderColor = if (rightProgress < 0.2f) panelBorderColor else Color.Transparent

            // 收起时贴在屏幕最右边缘（偏移 0dp）；展开时移动到右侧面板的左侧内边缘（距离屏幕右边缘 304 - 12 - 24 = 268dp）
            val rightInsetFromEnd = lerp(0.dp, ArDimens.SessionOverviewWidth - 12.dp - 24.dp, rightProgress)

            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset { IntOffset(x = -rightInsetFromEnd.roundToPx(), y = 14.dp.roundToPx()) }
                    .size(width = rightBtnWidth, height = rightBtnHeight)
                    .clip(RoundedCornerShape(topStart = 6.dp, bottomStart = 6.dp, topEnd = rightCornerEnd, bottomEnd = rightCornerEnd))
                    .background(rightBgColor)
                    .border(1.dp, rightBorderColor, RoundedCornerShape(topStart = 6.dp, bottomStart = 6.dp, topEnd = rightCornerEnd, bottomEnd = rightCornerEnd))
                    .testTag("ar-right-accordion-handle")
                    .clickable {
                        when {
                            rightOverlayActive -> rightOverlay = false
                            rightAutoAllowed -> onIntent(ArWorkspaceIntent.ToggleRightPane)
                            else -> {
                                rightOverlay = true
                                leftOverlay = false
                            }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = FeatherIcons.ChevronLeft,
                    contentDescription = stringResource(
                        if (rightProgress > 0.5f) Res.string.ar_workspace_collapse_right else Res.string.ar_workspace_expand_right
                    ),
                    tint = if (rightProgress > 0.5f) colors.textSecondary else colors.accentStrong,
                    modifier = Modifier
                        .size(13.dp)
                        .graphicsLayer {
                            rotationZ = rightProgress * 180f
                        }
                )
            }
        }

        // 子代理详情面板（最外层挂载，遮罩覆盖全部三栏）
        ArSubagentPanel(
            panel = subagentPanel,
            onClose = { onIntent(ArWorkspaceIntent.CloseSubagentPanel) },
            onStop = { agentId -> onStopSubagent(agentId) },
        )

        // 会话子代理设置弹窗（概览子 Agent 行齿轮入口）
        ArSessionAgentSettingsDialog(
            state = sessionAgentDialog,
            providers = settingsProviders,
            parentModel = settingsProviders
                .asSequence().flatMap { it.models.asSequence() }
                .firstOrNull { it.id == currentModel || it.providerModelId == currentModel || it.name == currentModel },
            onSetConcurrency = { onIntent(ArWorkspaceIntent.SetSessionAgentConcurrency(it)) },
            onRestoreConcurrencyDefault = { onIntent(ArWorkspaceIntent.RestoreSessionAgentConcurrencyDefault) },
            onReloadConfigs = { onIntent(ArWorkspaceIntent.ReloadSessionAgentConfigs) },
            onReloadGlobal = { onIntent(ArWorkspaceIntent.ReloadSessionAgentGlobal) },
            onSetRole = { role, input -> onIntent(ArWorkspaceIntent.SetSessionAgentRole(role, input)) },
            onSetModel = { role, modelId -> onIntent(ArWorkspaceIntent.SetSessionAgentModel(role, modelId)) },
            onRestoreRoleDefault = { role -> onIntent(ArWorkspaceIntent.RestoreSessionAgentRoleDefault(role)) },
            onClose = { onIntent(ArWorkspaceIntent.CloseSessionAgentDialog) },
        )

        // 会话删除二次确认：确认才发 DeleteSession（左栏槽仅 360dp，弹窗必须挂全屏宿主）
        ArSessionDeleteConfirmModal(
            session = pendingDeleteSession,
            onConfirm = { onIntent(ArWorkspaceIntent.DeleteSession(it.id)) },
            onClose = { pendingDeleteSession = null },
        )
        // 会话归档二次确认（恢复不确认直接执行，见左栏 onRestoreArchived 接线）
        ArSessionArchiveConfirmModal(
            session = pendingArchiveSession,
            onConfirm = { onIntent(ArWorkspaceIntent.ArchiveConversation(it.id)) },
            onClose = { pendingArchiveSession = null },
        )
    }
}

/**
 * 左面板圆角边框（顶部横线 + 右上角圆角 + 右边缘竖线）
 */
@Composable
private fun ArLeftPanelBorder(
    color: Color,
    radius: Dp = 12.dp,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val stroke = 1.dp.toPx()
        val r = radius.toPx().coerceAtMost(size.width).coerceAtMost(size.height)
        val halfStroke = stroke / 2
        val path = Path().apply {
            moveTo(0f, halfStroke)
            lineTo(size.width - r, halfStroke)
            arcTo(
                rect = Rect(
                    left = size.width - 2 * r + halfStroke,
                    top = halfStroke,
                    right = size.width - halfStroke,
                    bottom = 2 * r - halfStroke
                ),
                startAngleDegrees = -90f,
                sweepAngleDegrees = 90f,
                forceMoveTo = false
            )
            lineTo(size.width - halfStroke, size.height)
        }
        drawPath(path = path, color = color, style = Stroke(width = stroke))
    }
}

/**
 * 右面板圆角边框（顶部横线 + 左上角圆角 + 左边缘竖线）
 */
@Composable
private fun ArRightPanelBorder(
    color: Color,
    radius: Dp = 12.dp,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val stroke = 1.dp.toPx()
        val r = radius.toPx().coerceAtMost(size.width).coerceAtMost(size.height)
        val halfStroke = stroke / 2
        val path = Path().apply {
            moveTo(size.width, halfStroke)
            lineTo(r, halfStroke)
            arcTo(
                rect = Rect(
                    left = halfStroke,
                    top = halfStroke,
                    right = 2 * r - halfStroke,
                    bottom = 2 * r - halfStroke
                ),
                startAngleDegrees = -90f,
                sweepAngleDegrees = -90f,
                forceMoveTo = false
            )
            lineTo(halfStroke, size.height)
        }
        drawPath(path = path, color = color, style = Stroke(width = stroke))
    }
}

/**
 * 目录守卫提示条：项目绑定目录缺失时覆盖在 composer 区底部，显式提示而非静默降级，
 * 并提供「重新指定目录」改绑入口（颜色经 [LocalArColors]，文案经 stringResource 双语）。
 */
@Composable
private fun ArDirectoryMissingBanner(
    onRebind: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalArColors.current
    val hintText = stringResource(Res.string.ar_workspace_directory_missing)
    val rebindText = stringResource(Res.string.ar_workspace_directory_rebind)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(12.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(colors.amberTint)
            .border(1.dp, colors.amber, RoundedCornerShape(10.dp)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = hintText,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = colors.textPrimary,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = rebindText,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.amber,
                modifier = Modifier
                    .padding(start = 12.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onRebind)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
    }
}
