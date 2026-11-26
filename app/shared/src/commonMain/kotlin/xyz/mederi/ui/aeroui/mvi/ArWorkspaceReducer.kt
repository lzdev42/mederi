package xyz.mederi.ui.aeroui.mvi

import xyz.mederi.core.contract.models.PlanApprovalRequest
import xyz.mederi.core.contract.models.PlanSubtaskItem
import xyz.mederi.ui.aeroui.ArAppMode
import xyz.mederi.ui.aeroui.ArScreenRoute
import xyz.mederi.ui.aeroui.ArSessionType
import xyz.mederi.ui.aeroui.ArTimelineItem
import xyz.mederi.ui.aeroui.interaction.ArInteractionKey
import xyz.mederi.ui.aeroui.interaction.ArPlanDocumentView
import xyz.mederi.ui.aeroui.interaction.ArRollbackDraft
import xyz.mederi.ui.aeroui.settings.toArSandbox
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.tools.ArDockTool
import xyz.mederi.ui.aeroui.tools.ArDockUiState

/**
 * Aero UI 工作台纯 Reducer
 *
 * MVI 标准化核心：[reduce] 为纯函数——只依据当前状态与意图推导新状态，
 * 不产生任何副作用（不触 Repository、不发 Effect、不启协程）。
 * 需要 Repository 副作用或 Effect 的 Intent 由 ViewModel 在 Reducer 之外处理。
 */
object ArWorkspaceReducer {

    /**
     * 纯状态转换入口。
     *
     * @param state 当前不可变状态
     * @param intent 待处理意图
     * @return 转换后的新状态；本 Reducer 不认识的 Intent 原样返回。
     */
    fun reduce(state: ArWorkspaceUiState, intent: ArWorkspaceIntent): ArWorkspaceUiState {
        return when (intent) {
            is ArWorkspaceIntent.BeginRollback -> {
                val key = intent.key
                if (key.conversationId != state.currentSession?.id || state.run.isRunning || state.rollbackDraft != null) {
                    state
                } else {
                    val target = state.timeline.firstNotNullOfOrNull { row ->
                        (row as? ArTimelineItem.Message)?.message?.takeIf {
                            it.id == key.requestId && it.isUser && it.content.isNotBlank()
                        }
                    }
                    if (target == null) state else state.copy(
                        rollbackDrafts = state.rollbackDrafts + (key.conversationId to ArRollbackDraft(target.id, target.content)),
                    )
                }
            }
            is ArWorkspaceIntent.EditRollbackDraft -> state.updateRollbackDraft(intent.key) {
                if (submitting || text == intent.text) this else copy(text = intent.text, failed = false, inputMessageId = null)
            }
            is ArWorkspaceIntent.CancelRollback -> state.updateRollbackDraft(intent.key) { if (submitting) this else null }
            is ArWorkspaceIntent.RollbackStarted -> state.updateRollbackDraft(intent.key) {
                copy(submitting = true, failed = false, inputMessageId = intent.inputMessageId)
            }
            is ArWorkspaceIntent.RollbackFinished -> state.updateRollbackDraft(intent.key) {
                if (inputMessageId != intent.inputMessageId || !submitting) this
                else if (intent.success) null else copy(submitting = false, failed = true)
            }
            is ArWorkspaceIntent.ConversationRunReceived -> {
                val snapshot = intent.snapshot
                if (snapshot.sessionId != state.currentSession?.id) state else state.copy(
                    sessionRun = snapshot,
                    openDiagnostic = state.openDiagnostic?.takeIf {
                        it.conversationId == snapshot.sessionId && it.requestId == snapshot.run.feedback?.id
                    },
                )
            }
            is ArWorkspaceIntent.ShowConversationDiagnostic -> {
                val key = intent.key
                if (key.conversationId == state.currentSession?.id && key.requestId == state.run.feedback?.id) {
                    state.copy(openDiagnostic = key)
                } else state
            }
            ArWorkspaceIntent.CloseConversationDiagnostic -> state.copy(openDiagnostic = null)
            is ArWorkspaceIntent.DismissConversationFeedback ->
                if (state.openDiagnostic == intent.key) state.copy(openDiagnostic = null) else state
            is ArWorkspaceIntent.ResumeStarted -> state.copy(resuming = state.resuming + intent.key)
            is ArWorkspaceIntent.ResumeFinished -> state.copy(resuming = state.resuming - intent.key)
            is ArWorkspaceIntent.DockReceived -> {
                if (intent.workspaceId != state.currentWorkspace.id) state else
                    state.updateDock { copy(snapshot = intent.snapshot) }
            }
            ArWorkspaceIntent.ToggleDockExplorer -> state.updateDock { copy(explorerOpen = !explorerOpen) }
            ArWorkspaceIntent.ToggleDockBrowser -> state.updateDock {
                copy(tool = if (tool == ArDockTool.BROWSER) null else ArDockTool.BROWSER)
            }
            ArWorkspaceIntent.CloseDockTool -> state.updateDock { copy(tool = null) }
            ArWorkspaceIntent.ToggleDockTerminal -> state.updateDock { copy(terminalOpen = !terminalOpen) }
            is ArWorkspaceIntent.SelectDockFile -> state.updateDock {
                copy(tool = ArDockTool.FILES, selectedPath = intent.path)
            }
            is ArWorkspaceIntent.ShowDockChanges -> state.updateDock {
                if (intent.show == showChanges) {
                    copy(reviewPaths = null)
                } else {
                    copy(
                        tool = tool.takeUnless { it == ArDockTool.FILES },
                        selectedPath = null,
                        showChanges = intent.show,
                        reviewPaths = null,
                    )
                }
            }
            is ArWorkspaceIntent.OpenDockDiff -> state.updateDock {
                copy(
                    tool = ArDockTool.FILES,
                    showChanges = true,
                    selectedPath = intent.selectedPath ?: intent.paths.firstOrNull(),
                    reviewPaths = intent.paths,
                )
            }
            is ArWorkspaceIntent.TimelineReceived -> {
                if (state.currentSession?.id == intent.timeline.sessionId) {
                    state.copy(sessionTimeline = intent.timeline)
                } else {
                    state
                }
            }
            is ArWorkspaceIntent.InteractionStarted -> state.copy(interactions = state.interactions.copy(
                submitting = state.interactions.submitting + intent.key,
                failed = state.interactions.failed - intent.key,
            ))
            is ArWorkspaceIntent.InteractionFinished -> state.copy(interactions = state.interactions.copy(
                submitting = state.interactions.submitting - intent.key,
                failed = if (intent.success) state.interactions.failed - intent.key else state.interactions.failed + intent.key,
            ))
            is ArWorkspaceIntent.OpenPlanDocument -> state.copy(interactions = state.interactions.copy(
                planDocument = ArPlanDocumentView(
                    request = intent.request,
                    subtaskIndex = intent.subtaskIndex,
                    isAcceptanceReport = intent.isAcceptanceReport,
                    displayTitle = intent.displayTitle,
                ),
            ))
            is ArWorkspaceIntent.OpenOverviewPlanDocument -> {
                val sessionId = state.currentSession?.id ?: return state
                val syntheticRequest = PlanApprovalRequest(
                    id = intent.plan.id,
                    conversationId = sessionId,
                    planPath = ".mederi/plans/${intent.plan.id}/plan.md",
                    title = intent.plan.title,
                    status = intent.plan.status.uppercase(),
                    subtaskCount = intent.plan.subtasks.size,
                    subtasks = intent.plan.subtasks.map {
                        PlanSubtaskItem(it.index, it.name, it.status.uppercase(), it.hasSpec)
                    },
                )
                val title = when {
                    intent.isAcceptanceReport -> "${intent.plan.title} · 验收报告"
                    intent.subtaskName != null -> "${intent.plan.title} · ${intent.subtaskName}"
                    else -> intent.plan.title
                }
                state.copy(
                    interactions = state.interactions.copy(
                        planDocument = ArPlanDocumentView(
                            request = syntheticRequest,
                            subtaskIndex = intent.subtaskIndex,
                            isAcceptanceReport = intent.isAcceptanceReport,
                            displayTitle = title,
                        ),
                    ),
                )
            }
            ArWorkspaceIntent.ClosePlanDocument -> state.copy(interactions = state.interactions.copy(planDocument = null))
            is ArWorkspaceIntent.PlanDocumentLoaded -> {
                val openDocument = state.interactions.planDocument
                if (openDocument?.key != intent.key) state else state.copy(interactions = state.interactions.copy(
                    planDocument = openDocument.copy(markdown = intent.markdown, failed = intent.markdown == null),
                ))
            }

            is ArWorkspaceIntent.OpenSettings -> state.copy(
                settingsTab = intent.tab, settingsProviderId = null, settingsSaveFailed = false,
            )
            ArWorkspaceIntent.CloseSettings -> state.copy(
                settingsTab = null, settingsProviderId = null, settingsSandboxProjectId = null, settingsSaveFailed = false,
            )
            is ArWorkspaceIntent.SelectSettingsProvider -> state.copy(
                settingsProviderId = intent.providerId, settingsSaveFailed = false,
            )
            is ArWorkspaceIntent.SelectSettingsSandboxProject -> state.copy(
                settingsSandboxProjectId = intent.projectId, settingsSaveFailed = false,
            )
            is ArWorkspaceIntent.ChangeSettings -> state.copy(settingsSaveFailed = false)
            is ArWorkspaceIntent.SettingsReceived -> state.copy(
                settingsData = intent.data,
                themeMode = intent.data.theme,
                currentSandbox = intent.data.sandboxes[state.currentWorkspace.id]?.mode?.toArSandbox() ?: state.currentSandbox,
                settingsProviderId = state.settingsProviderId?.takeIf { id -> intent.data.providers.any { it.id == id } },
            )
            ArWorkspaceIntent.SettingsSaveFailed -> state.copy(settingsSaveFailed = true)

            // 1. 导航与布局
            is ArWorkspaceIntent.NavigateTo -> state.copy(activeRoute = intent.route)
            is ArWorkspaceIntent.SwitchAppMode -> {
                if (intent.mode == ArAppMode.CHAT) {
                    val chatSession = state.assistantSessions.firstOrNull { it.type == ArSessionType.ASSISTANT_MAIN }
                        ?: state.assistantSessions.firstOrNull()
                    state.copy(
                        appMode = intent.mode,
                        currentSession = chatSession ?: state.currentSession
                    )
                } else {
                    val workSession = state.sessions.firstOrNull()
                    state.copy(
                        appMode = intent.mode,
                        currentSession = workSession
                    )
                }
            }
            is ArWorkspaceIntent.ToggleTheme -> {
                val nextMode = when (state.themeMode) {
                    ArThemeMode.DARK -> ArThemeMode.LIGHT
                    ArThemeMode.LIGHT -> ArThemeMode.BLACK
                    ArThemeMode.BLACK -> ArThemeMode.DARK
                }
                state.copy(themeMode = nextMode)
            }
            is ArWorkspaceIntent.ToggleLeftPane -> state.copy(isLeftPaneVisible = !state.isLeftPaneVisible)
            is ArWorkspaceIntent.ToggleRightPane -> state.copy(isRightPaneVisible = !state.isRightPaneVisible)

            // 2. 工作区与输入配置
            is ArWorkspaceIntent.ChangeBranch -> state.copy(currentBranch = intent.branch)
            is ArWorkspaceIntent.ChangeSandbox -> state.copy(currentSandbox = intent.sandbox)
            is ArWorkspaceIntent.ChangePlanApproval -> state.copy(currentPlanApproval = intent.approval)
            is ArWorkspaceIntent.ChangeApiKey -> {
                val keyName = intent.apiKeyId?.let { id ->
                    state.settingsData.providers.firstNotNullOfOrNull { p ->
                        p.apiKeys.firstOrNull { it.id == id }?.name
                    }
                } ?: "default"
                state.copy(currentApiKeyId = intent.apiKeyId, currentApiKey = keyName)
            }
            is ArWorkspaceIntent.ChangeModel -> state.copy(currentModel = intent.model)
            is ArWorkspaceIntent.ChangeReasoning -> state.copy(currentReasoning = intent.reasoning)
            is ArWorkspaceIntent.UpdateComposerDraft -> {
                val sid = state.currentSession?.id
                if (sid == null) state.copy(homeDraft = intent.text)
                else state.copy(sessionDrafts = state.sessionDrafts + (sid to intent.text))
            }
            is ArWorkspaceIntent.AddComposerAttachment -> state.copy(
                pendingAttachments = state.pendingAttachments + intent.attachment,
            )
            is ArWorkspaceIntent.RemoveComposerAttachment -> state.copy(
                pendingAttachments = state.pendingAttachments.filterIndexed { idx, _ -> idx != intent.index },
            )
            ArWorkspaceIntent.ClearComposerAttachments -> state.copy(pendingAttachments = emptyList())
            is ArWorkspaceIntent.InsertSkillCommand -> {
                val prefix = "/skill ${intent.skillName} "
                val current = state.composerDraft
                val next = if (current.startsWith("/skill")) prefix else "$current$prefix"
                val sid = state.currentSession?.id
                if (sid == null) state.copy(homeDraft = next)
                else state.copy(sessionDrafts = state.sessionDrafts + (sid to next))
            }
            ArWorkspaceIntent.OpenWorkspaceModal -> state.copy(isWorkspaceModalOpen = true)
            ArWorkspaceIntent.CloseWorkspaceModal -> state.copy(isWorkspaceModalOpen = false)

            // 3. 会话管理
            is ArWorkspaceIntent.CreateSession ->
                // 用户创建新会话：统一导航至首页（无对话态），由首页 Composer 输入首条指令或选择历史会话
                state.copy(
                    currentSession = null,
                    activeRoute = ArScreenRoute.HOME,
                    pendingAttachments = emptyList(),
                )
            is ArWorkspaceIntent.OpenChat -> {
                val session = state.assistantSessions.find { it.id == intent.chatId }
                    ?: state.assistantSessions.firstOrNull()
                state.copy(
                    activeRoute = ArScreenRoute.WORKSPACE,
                    appMode = ArAppMode.CHAT,
                    currentSession = session
                )
            }

            // 4. 需求看板导航与抽屉
            is ArWorkspaceIntent.OpenBoard -> state.copy(activeRoute = ArScreenRoute.BOARD)
            is ArWorkspaceIntent.CloseBoard -> state.copy(activeRoute = ArScreenRoute.WORKSPACE)
            is ArWorkspaceIntent.OpenRequirementDetail -> state.copy(activeRequirementDrawer = intent.requirement)
            is ArWorkspaceIntent.CloseRequirementDetail -> state.copy(activeRequirementDrawer = null)
            is ArWorkspaceIntent.OpenAddTaskModal -> state.copy(isAddTaskModalOpen = true)
            is ArWorkspaceIntent.CloseAddTaskModal -> state.copy(isAddTaskModalOpen = false)

            // 5. 文档中心抽屉
            is ArWorkspaceIntent.OpenDocDetail -> state.copy(activeDocDrawer = intent.doc)
            is ArWorkspaceIntent.CloseDocDetail -> state.copy(activeDocDrawer = null)

            // 6. 会话概览手风琴与上下文压缩
            is ArWorkspaceIntent.ToggleOverviewRow -> state.copy(
                overviewExpandedRow = if (state.overviewExpandedRow == intent.rowId) "" else intent.rowId
            )
            is ArWorkspaceIntent.ChangeThresholdPercent -> state.copy(thresholdPercent = intent.percent)
            is ArWorkspaceIntent.OpenCompactModal -> state.copy(isCompactModalOpen = true)
            is ArWorkspaceIntent.CloseCompactModal -> state.copy(isCompactModalOpen = false)
            is ArWorkspaceIntent.ConfirmCompact -> state.copy(isCompactModalOpen = false)
            is ArWorkspaceIntent.ToggleRawMessage -> {
                val seqs = state.expandedRawSeqs.toMutableSet()
                if (seqs.contains(intent.seq)) seqs.remove(intent.seq) else seqs.add(intent.seq)
                state.copy(expandedRawSeqs = seqs)
            }

            // 7. 引导/欢迎弹窗
            is ArWorkspaceIntent.OpenWelcomeModal -> state.copy(isWelcomeModalOpen = true)
            is ArWorkspaceIntent.CloseWelcomeModal -> state.copy(isWelcomeModalOpen = false)
            is ArWorkspaceIntent.SkipInstallAndProceed -> state.copy(isWelcomeModalOpen = false)

            // 其余含 Repository 副作用 / Effect / 订阅的 Intent 由 ViewModel 处理，Reducer 原样透传
            else -> state
        }
    }

    private fun ArWorkspaceUiState.updateRollbackDraft(
        key: ArInteractionKey,
        update: ArRollbackDraft.() -> ArRollbackDraft?,
    ): ArWorkspaceUiState {
        val draft = rollbackDrafts[key.conversationId]?.takeIf { it.targetMessageId == key.requestId } ?: return this
        val edited = draft.update()
        return copy(
            rollbackDrafts = if (edited == null) rollbackDrafts - key.conversationId
            else rollbackDrafts + (key.conversationId to edited),
        )
    }

    private fun ArWorkspaceUiState.updateDock(update: ArDockUiState.() -> ArDockUiState): ArWorkspaceUiState {
        val activeDock = dock.takeIf { it.workspaceId == currentWorkspace.id }
            ?: ArDockUiState(workspaceId = currentWorkspace.id)
        return copy(dock = activeDock.update())
    }
}
