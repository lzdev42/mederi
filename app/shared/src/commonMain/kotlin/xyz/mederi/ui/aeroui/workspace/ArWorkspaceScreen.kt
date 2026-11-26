package xyz.mederi.ui.aeroui.workspace

import xyz.mederi.ui.aeroui.interaction.ArInteractionUiState
import xyz.mederi.ui.aeroui.interaction.ArConversationRun
import xyz.mederi.ui.aeroui.interaction.ArRollbackDraft
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import compose.icons.FeatherIcons
import compose.icons.feathericons.ChevronLeft
import compose.icons.feathericons.ChevronRight
import compose.icons.feathericons.X
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_dock_close_tool
import mederi.app.shared.generated.resources.ar_dock_files
import mederi.app.shared.generated.resources.ar_session_new_side_chat
import mederi.app.shared.generated.resources.ar_workspace_collapse_left
import mederi.app.shared.generated.resources.ar_workspace_collapse_right
import mederi.app.shared.generated.resources.ar_workspace_expand_left
import mederi.app.shared.generated.resources.ar_workspace_expand_right
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.core.contract.dto.FileAttachment
import xyz.mederi.core.contract.models.ApiKeyOption
import xyz.mederi.core.contract.models.ModelOption
import xyz.mederi.ui.aeroui.components.ArIconButton
import xyz.mederi.ui.aeroui.components.ArReasoningOptionKeys
import xyz.mederi.ui.aeroui.components.ArSurface
import xyz.mederi.ui.aeroui.ArAgentJob
import xyz.mederi.ui.aeroui.ArBgTaskItem
import xyz.mederi.ui.aeroui.ArAppMode
import xyz.mederi.ui.aeroui.ArDocumentItem
import xyz.mederi.ui.aeroui.ArMcpItem
import xyz.mederi.ui.aeroui.ArTimelineItem
import xyz.mederi.ui.aeroui.ArPlanOverviewItem
import xyz.mederi.ui.aeroui.ArRawMessageItem
import xyz.mederi.ui.aeroui.ArRequirementItem
import xyz.mederi.ui.aeroui.ArSessionItem
import xyz.mederi.ui.aeroui.ArSkillItem
import xyz.mederi.ui.aeroui.ArTodoItem
import xyz.mederi.ui.aeroui.ArWorkspaceItem
import xyz.mederi.ui.aeroui.home.ArSessionListPane
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors
import xyz.mederi.ui.aeroui.tools.ArDockFileSidebar
import xyz.mederi.ui.aeroui.tools.ArDockResizeHandle
import xyz.mederi.ui.aeroui.tools.ArDockTool
import xyz.mederi.ui.aeroui.tools.ArDockToolPane
import xyz.mederi.ui.aeroui.tools.ArDockUiState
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
    timeline: List<ArTimelineItem>,
    dock: ArDockUiState,
    reducedMotion: Boolean,
    interactions: ArInteractionUiState,
    run: ArConversationRun = ArConversationRun(),
    rollbackDraft: ArRollbackDraft? = null,
    onIntent: (ArWorkspaceIntent) -> Unit,
    agentJobs: List<ArAgentJob>,
    isLeftPaneVisible: Boolean,
    isRightPaneVisible: Boolean,
    currentBranch: String,
    currentSandbox: String,
    currentPlanApproval: String,
    currentModel: String,
    currentReasoning: String,
    overviewExpandedRow: String,
    usedTokens: Long,
    maxTokens: Long,
    thresholdPercent: Int,
    bgTasks: List<ArBgTaskItem>,
    plans: List<ArPlanOverviewItem>,
    todos: List<ArTodoItem>,
    mcps: List<ArMcpItem>,
    skills: List<ArSkillItem>,
    skillsRoot: String,
    rawMessages: List<ArRawMessageItem>,
    expandedRawSeqs: Set<Int>,
    appMode: ArAppMode = ArAppMode.AGENT,
    assistantSessions: List<ArSessionItem>,
    modifier: Modifier = Modifier,
    requestCount: Int? = null,
    cacheHitPercent: Int? = null,
    inputTokensSummary: String? = null,
    cacheHitSummary: String? = null,
    outputTokensSummary: String? = null,
    draftText: String? = null,
    models: List<ModelOption> = emptyList(),
    reasoningOptions: List<String> = ArReasoningOptionKeys,
    apiKeys: List<ApiKeyOption> = emptyList(),
    currentApiKeyId: String? = null,
    currentApiKeyLabel: String = currentWorkspace.apiKey,
    attachments: List<FileAttachment> = emptyList(),
) {
    val colors = LocalArColors.current
    val isAssistant = appMode == ArAppMode.CHAT

    BoxWithConstraints(
        modifier = modifier.fillMaxSize()
    ) {
        val screenWidth = maxWidth
        val activeDock = dock.takeIf { !isAssistant && it.workspaceId == currentWorkspace.id } ?: ArDockUiState()
        val dockTool = activeDock.tool
        val canDockRight = screenWidth >= 1080.dp
        val showFilesSidebar = activeDock.explorerOpen && canDockRight
        val canShowLeft = showFilesSidebar || (screenWidth >= 680.dp && isLeftPaneVisible)
        val showExplorerOverlay = activeDock.explorerOpen && !canDockRight && dockTool == null
        val canShowOverview = screenWidth >= 960.dp && isRightPaneVisible && !isAssistant
        val showToolOverlay = dockTool != null && !canDockRight
        val dockedTool = dockTool.takeIf { canDockRight }

        // 柔和微弱的面板发丝边框颜色（约 5.5% 不透明度，克制细腻，绝不突兀刺眼）
        val panelBorderColor = colors.panelHairline

        val targetLeftWidth = if (canShowLeft) ArDimens.ProjectPaneWidth else 0.dp
        val animatedLeftWidth by animateDpAsState(
            targetValue = targetLeftWidth,
            animationSpec = if (reducedMotion) snap() else spring(
                stiffness = Spring.StiffnessMediumLow,
                dampingRatio = Spring.DampingRatioNoBouncy
            )
        )

        var requestedToolWidth by rememberSaveable(currentWorkspace.id) { mutableStateOf<Float?>(null) }
        var resizingTool by remember { mutableStateOf(false) }
        val toolMaxWidth = if (canDockRight) {
            screenWidth - targetLeftWidth - 360.dp
        } else {
            screenWidth * 0.95f
        }
        val toolMinWidth = minOf(if (canDockRight) 320.dp else 260.dp, toolMaxWidth)
        val defaultToolWidth = if (canDockRight) minOf(screenWidth * 0.39f, 560.dp) else minOf(screenWidth * 0.9f, 560.dp)
        val toolWidth = (requestedToolWidth?.dp ?: defaultToolWidth).coerceIn(toolMinWidth, toolMaxWidth)
        val resizeTool: (Dp) -> Unit = { change ->
            val currentWidth = (requestedToolWidth?.dp ?: defaultToolWidth).coerceIn(toolMinWidth, toolMaxWidth)
            requestedToolWidth = (currentWidth + change).coerceIn(toolMinWidth, toolMaxWidth).value
        }
        val targetRightWidth = when {
            dockedTool != null -> toolWidth
            canShowOverview && !showToolOverlay -> ArDimens.SessionOverviewWidth
            else -> 0.dp
        }
        val animatedRightWidth by animateDpAsState(
            targetValue = targetRightWidth,
            animationSpec = if (reducedMotion || resizingTool) snap() else spring(
                stiffness = Spring.StiffnessMediumLow,
                dampingRatio = Spring.DampingRatioNoBouncy
            )
        )

        val conversation: @Composable (Modifier) -> Unit = { conversationModifier ->
            ArConversationArea(
                workspace = currentWorkspace,
                session = currentSession,
                timeline = timeline,
                interactions = interactions,
                run = run,
                rollbackDraft = rollbackDraft,
                onInteraction = onIntent,
                currentBranch = currentBranch,
                currentSandbox = currentSandbox,
                currentPlanApproval = currentPlanApproval,
                currentModel = currentModel,
                currentReasoning = currentReasoning,
                onSendMessage = { onIntent(ArWorkspaceIntent.SendMessage(it)) },
                onWorkspaceChipClick = { onIntent(ArWorkspaceIntent.OpenWorkspaceModal) },
                onSelectBranch = { onIntent(ArWorkspaceIntent.ChangeBranch(it)) },
                onSelectSandbox = { onIntent(ArWorkspaceIntent.ChangeSandbox(it)) },
                onSelectApproval = { onIntent(ArWorkspaceIntent.ChangePlanApproval(it)) },
                onSelectModel = { onIntent(ArWorkspaceIntent.ChangeModel(it)) },
                onSelectReasoning = { onIntent(ArWorkspaceIntent.ChangeReasoning(it)) },
                isAssistantMode = isAssistant,
                modifier = conversationModifier,
                draftText = draftText,
                onDraftChange = { onIntent(ArWorkspaceIntent.UpdateComposerDraft(it)) },
                models = models,
                reasoningOptions = reasoningOptions,
                apiKeys = apiKeys,
                currentApiKeyId = currentApiKeyId,
                currentApiKeyLabel = currentApiKeyLabel,
                onSelectApiKey = { onIntent(ArWorkspaceIntent.ChangeApiKey(it)) },
                attachments = attachments,
                availableFiles = activeDock.snapshot.files.map { it.path },
                skills = skills,
                onAddAttachment = { onIntent(ArWorkspaceIntent.AddComposerAttachment(it)) },
                onRemoveAttachment = { onIntent(ArWorkspaceIntent.RemoveComposerAttachment(it)) },
                onInsertSkill = { onIntent(ArWorkspaceIntent.InsertSkillCommand(it)) },
                reducedMotion = reducedMotion,
            )
        }

        if (isAssistant) {
            // 助理模式：使用自定义 Layout 测量左侧抽屉与几何中心，宽屏真居中、窄屏仅单侧避让，不用对称 padding
            ArAssistantCenteredLayout(
                drawerWidth = animatedLeftWidth,
                maxContentWidth = ArDimens.ChatMaxWidth,
                modifier = Modifier.fillMaxSize(),
                drawer = {
                    if (animatedLeftWidth > 0.dp) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(topEnd = 12.dp))
                                .clipToBounds()
                        ) {
                            val newSideChatTitle = stringResource(Res.string.ar_session_new_side_chat)
                            ArSessionListPane(
                                sessions = assistantSessions,
                                currentSessionId = currentSession?.id ?: "main_chat",
                                onSelectSession = { onIntent(ArWorkspaceIntent.SelectSession(it.id)) },
                                onCreateSideChat = { onIntent(ArWorkspaceIntent.CreateSession(newSideChatTitle)) },
                                modifier = Modifier.width(ArDimens.ProjectPaneWidth),
                                onRenameSession = { s, title -> onIntent(ArWorkspaceIntent.RenameSession(s.id, title)) },
                                onDeleteSession = { s -> onIntent(ArWorkspaceIntent.DeleteSession(s.id)) },
                            )
                            ArLeftPanelBorder(
                                color = panelBorderColor,
                                radius = 12.dp,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                },
                content = {
                    conversation(Modifier.fillMaxSize())
                },
            )
        } else {
            Row(modifier = Modifier.fillMaxSize()) {
                // 左侧：项目面板或文件浏览器（抽屉式平滑滑动与裁切）
                if (animatedLeftWidth > 0.dp) {
                    Box(
                        modifier = Modifier
                            .width(animatedLeftWidth)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(topEnd = 12.dp))
                            .clipToBounds()
                    ) {
                        Crossfade(
                            targetState = showFilesSidebar,
                            animationSpec = if (reducedMotion) snap() else tween(180),
                            label = "Workspace left panel",
                        ) { showFiles ->
                            if (showFiles) {
                                ArDockFileSidebar(
                                    dock = activeDock,
                                    onIntent = onIntent,
                                    modifier = Modifier.width(ArDimens.ProjectPaneWidth).fillMaxHeight(),
                                    containerColor = colors.bgPanel,
                                )
                            } else {
                                Box(Modifier.fillMaxSize()) {
                                    ArProjectPane(
                                        workspace = currentWorkspace,
                                        currentSessionId = currentSession?.id,
                                        requirements = requirements,
                                        documents = documents,
                                        sessions = sessions,
                                        onOpenBoard = { onIntent(ArWorkspaceIntent.OpenBoard) },
                                        onSelectDoc = { onIntent(ArWorkspaceIntent.OpenDocDetail(it)) },
                                        onSelectSession = { onIntent(ArWorkspaceIntent.SelectSession(it.id)) },
                                        onCollapse = { onIntent(ArWorkspaceIntent.ToggleLeftPane) },
                                        modifier = Modifier.width(ArDimens.ProjectPaneWidth),
                                    )
                                    ArLeftPanelBorder(
                                        color = panelBorderColor,
                                        radius = 12.dp,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                            }
                        }
                    }
                }

                ArWorkspaceDock(
                    dock = activeDock,
                    reducedMotion = reducedMotion,
                    onIntent = onIntent,
                    modifier = Modifier.weight(1f),
                    conversation = conversation,
                )

                // 右侧：工具预览面板或会话概览 10 项手风琴面板
                if (animatedRightWidth > 0.dp) {
                    val rightWidth = if (resizingTool && dockedTool != null) toolWidth else animatedRightWidth
                    Box(
                        modifier = Modifier
                            .width(rightWidth)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(topStart = 12.dp))
                            .clipToBounds()
                    ) {
                        Crossfade(
                            targetState = dockedTool,
                            animationSpec = if (reducedMotion) snap() else tween(180),
                            label = "Workspace right panel",
                        ) { shownTool ->
                            if (shownTool != null) {
                                ArDockToolPane(
                                    dock = activeDock.copy(tool = shownTool),
                                    reducedMotion = reducedMotion,
                                    onIntent = onIntent,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else {
                                Box(Modifier.fillMaxSize()) {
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
                                        plans = plans,
                                        documents = documents,
                                        todos = todos,
                                        mcps = mcps,
                                        skills = skills,
                                        skillsRoot = skillsRoot,
                                        rawMessages = rawMessages,
                                        expandedRawSeqs = expandedRawSeqs,
                                        onToggleRow = { onIntent(ArWorkspaceIntent.ToggleOverviewRow(it)) },
                                        onChangeThreshold = { onIntent(ArWorkspaceIntent.ChangeThresholdPercent(it)) },
                                        onOpenCompact = { onIntent(ArWorkspaceIntent.OpenCompactModal) },
                                        onToggleMcp = { onIntent(ArWorkspaceIntent.ToggleMcp(it)) },
                                        onRemoveSkill = { onIntent(ArWorkspaceIntent.RemoveSkill(it)) },
                                        onToggleRaw = { onIntent(ArWorkspaceIntent.ToggleRawMessage(it)) },
                                        onStopBgTask = { onIntent(ArWorkspaceIntent.StopBgTask(it)) },
                                        onCancelAgentJob = { onIntent(ArWorkspaceIntent.CancelAgentJob(it)) },
                                        onSelectDoc = { onIntent(ArWorkspaceIntent.OpenDocDetail(it)) },
                                        onCollapse = { onIntent(ArWorkspaceIntent.ToggleRightPane) },
                                        modifier = Modifier.width(ArDimens.SessionOverviewWidth),
                                        onOpenPlan = { plan -> onIntent(ArWorkspaceIntent.OpenOverviewPlanDocument(plan)) },
                                        onOpenSpec = { plan, idx, name ->
                                            onIntent(ArWorkspaceIntent.OpenOverviewPlanDocument(plan, subtaskIndex = idx, subtaskName = name))
                                        },
                                        onOpenReport = { plan ->
                                            onIntent(ArWorkspaceIntent.OpenOverviewPlanDocument(plan, isAcceptanceReport = true))
                                        },
                                    )
                                    ArRightPanelBorder(
                                        color = panelBorderColor,
                                        radius = 12.dp,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                            }
                        }
                        if (dockedTool != null) {
                            ArDockResizeHandle(
                                dragging = resizingTool,
                                onDragState = { resizingTool = it },
                                onResize = resizeTool,
                                modifier = Modifier.align(Alignment.CenterStart),
                            )
                        }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = showToolOverlay || showExplorerOverlay,
            enter = if (reducedMotion) EnterTransition.None else fadeIn(tween(180)),
            exit = if (reducedMotion) ExitTransition.None else fadeOut(tween(150)),
        ) {
            Box(
                Modifier.fillMaxSize().background(colors.scrimLight)
                    .clickable {
                        onIntent(if (showExplorerOverlay) ArWorkspaceIntent.ToggleDockExplorer else ArWorkspaceIntent.CloseDockTool)
                    }
            )
        }
        AnimatedContent(
            targetState = dockTool.takeIf { showToolOverlay },
            modifier = Modifier.align(Alignment.CenterEnd)
                .width(toolWidth)
                .fillMaxHeight(),
            transitionSpec = {
                if (reducedMotion) EnterTransition.None togetherWith ExitTransition.None
                else (slideInHorizontally(tween(220)) { it } + fadeIn(tween(180))) togetherWith
                    (slideOutHorizontally(tween(190)) { it } + fadeOut(tween(150)))
            },
            label = "Workspace tool drawer",
        ) { tool ->
            if (tool != null) {
                Box(Modifier.fillMaxSize()) {
                    ArDockToolPane(
                        dock = activeDock.copy(tool = tool),
                        reducedMotion = reducedMotion,
                        onIntent = onIntent,
                        modifier = Modifier.fillMaxSize(),
                    )
                    ArDockResizeHandle(
                        dragging = resizingTool,
                        onDragState = { resizingTool = it },
                        onResize = resizeTool,
                        modifier = Modifier.align(Alignment.CenterStart),
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = showExplorerOverlay,
            modifier = Modifier.align(Alignment.CenterStart),
            enter = if (reducedMotion) EnterTransition.None else slideInHorizontally(tween(220)) { -it },
            exit = if (reducedMotion) ExitTransition.None else slideOutHorizontally(tween(190)) { -it },
        ) {
            ArSurface(Modifier.width(minOf(ArDimens.ProjectPaneWidth, screenWidth * 0.9f)).fillMaxHeight()) {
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
        }

        // 左侧折叠/展开联动标签按钮（仅工作模式展示；收起时贴在左边沿像标签，展开时平滑位移至面板右上角并旋转）
        if (!isAssistant && !showFilesSidebar && !showToolOverlay && !showExplorerOverlay) {
            val leftProgress = if (ArDimens.ProjectPaneWidth > 0.dp) {
                (animatedLeftWidth / ArDimens.ProjectPaneWidth).coerceIn(0f, 1f)
            } else 0f

            val leftBtnX = lerp(0.dp, ArDimens.ProjectPaneWidth - 14.dp - 24.dp, leftProgress)
            val leftBtnWidth = lerp(20.dp, 24.dp, leftProgress)
            val leftBtnHeight = lerp(32.dp, 24.dp, leftProgress)
            val leftCornerStart = (leftProgress * 6).dp
            val leftBgColor = if (leftProgress < 0.2f) colors.bgSurfaceStrong else Color.Transparent
            val leftBorderColor = if (leftProgress < 0.2f) panelBorderColor else Color.Transparent

            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .offset { IntOffset(x = leftBtnX.roundToPx(), y = 14.dp.roundToPx()) }
                    .size(width = leftBtnWidth, height = leftBtnHeight)
                    .clip(RoundedCornerShape(topStart = leftCornerStart, bottomStart = leftCornerStart, topEnd = 6.dp, bottomEnd = 6.dp))
                    .background(leftBgColor)
                    .border(1.dp, leftBorderColor, RoundedCornerShape(topStart = leftCornerStart, bottomStart = leftCornerStart, topEnd = 6.dp, bottomEnd = 6.dp))
                    .clickable { onIntent(ArWorkspaceIntent.ToggleLeftPane) },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = FeatherIcons.ChevronRight,
                    contentDescription = stringResource(
                        if (leftProgress > 0.5f) Res.string.ar_workspace_collapse_left else Res.string.ar_workspace_expand_left
                    ),
                    tint = if (leftProgress > 0.5f) colors.textSecondary else colors.accentStrong,
                    modifier = Modifier
                        .size(13.dp)
                        .graphicsLayer {
                            rotationZ = leftProgress * 180f
                        }
                )
            }
        }

        // 右侧折叠/展开联动标签按钮（仅工作模式展示；收起时贴在右边沿像标签，展开时平滑位移至面板左上角（标题左侧）并旋转）
        if (!isAssistant && dockTool == null && !showExplorerOverlay) {
            val rightProgress = if (ArDimens.SessionOverviewWidth > 0.dp) {
                (animatedRightWidth / ArDimens.SessionOverviewWidth).coerceIn(0f, 1f)
            } else 0f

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
                    .clickable { onIntent(ArWorkspaceIntent.ToggleRightPane) },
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
    }
}

@Composable
private fun ArAssistantCenteredLayout(
    drawerWidth: Dp,
    maxContentWidth: Dp,
    modifier: Modifier = Modifier,
    drawer: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    Layout(
        modifier = modifier,
        content = {
            Box { drawer() }
            Box { content() }
        },
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val drawerPx = drawerWidth.roundToPx().coerceIn(0, width)
        val drawerPlaceable = measurables[0].measure(Constraints.fixed(drawerPx, height))
        val availableWidth = (width - drawerPx).coerceAtLeast(0)
        val targetContentWidth = minOf(maxContentWidth.roundToPx(), availableWidth)
        val contentPlaceable = measurables[1].measure(Constraints.fixed(targetContentWidth, height))
        val contentX = ((width - contentPlaceable.width) / 2).coerceAtLeast(drawerPx)
        layout(width, height) {
            contentPlaceable.placeRelative(contentX, 0)
            drawerPlaceable.placeRelative(0, 0)
        }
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
