package xyz.mederi.ui.aeroui.mvi

import okio.ByteString.Companion.toByteString
import xyz.mederi.core.contract.models.ImageAttachment
import xyz.mederi.core.contract.models.PastedTextAttachment
import xyz.mederi.core.contract.models.RecoveryStrategy
import xyz.mederi.core.contract.models.UpdateSubagentGlobalSettingsInput
import xyz.mederi.currentTimeMillis
import xyz.mederi.ui.aeroui.ArAppMode
import xyz.mederi.ui.aeroui.ArTimelineItem
import xyz.mederi.ui.aeroui.interaction.ArInteractionKey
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
                    // 回滚目标只认 core 快照里的消息：乐观气泡尚未落库，指向它只能得到一次必然失败的请求
                    val target = state.sessionTimeline
                        ?.takeIf { it.sessionId == key.conversationId }
                        ?.items
                        .orEmpty()
                        .firstNotNullOfOrNull { row ->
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
            is ArWorkspaceIntent.PostOptimisticUserMessage -> {
                val sessionMessages = state.optimisticUserMessages[intent.sessionId].orEmpty()
                    .filterNot { it.id == intent.message.id } + intent.message
                state.copy(optimisticUserMessages = state.optimisticUserMessages + (intent.sessionId to sessionMessages))
            }
            is ArWorkspaceIntent.SettleOptimisticUserMessage -> {
                val remaining = state.optimisticUserMessages[intent.sessionId].orEmpty()
                    .filterNot { it.id == intent.messageId }
                state.copy(
                    optimisticUserMessages = if (remaining.isEmpty()) {
                        state.optimisticUserMessages - intent.sessionId
                    } else {
                        state.optimisticUserMessages + (intent.sessionId to remaining)
                    },
                )
            }
            is ArWorkspaceIntent.DockReceived -> {
                if (intent.workspaceId != state.currentWorkspace.id) state else
                    state.updateDock { copy(snapshot = intent.snapshot) }
            }
            ArWorkspaceIntent.ToggleDockExplorer -> state.updateDock { copy(explorerOpen = !explorerOpen) }
            ArWorkspaceIntent.ToggleDockBrowser -> state.updateDock {
                val nextTool = if (tool == ArDockTool.BROWSER) null else ArDockTool.BROWSER
                copy(tool = nextTool, explorerOpen = if (nextTool == null) explorerOpen else false)
            }
            is ArWorkspaceIntent.BrowserOpenReceived -> {
                // 仅当前会话的打开请求切 BROWSER 面板；后台会话不抢当前面板
                if (intent.sessionId == state.currentSession?.id) {
                    state.updateDock { copy(tool = ArDockTool.BROWSER, explorerOpen = false) }
                } else state
            }
            ArWorkspaceIntent.CloseDockTool -> state.updateDock { copy(tool = null) }
            ArWorkspaceIntent.ToggleDockTerminal -> state.updateDock {
                copy(terminalOpen = !terminalOpen, explorerOpen = if (terminalOpen) explorerOpen else false)
            }
            is ArWorkspaceIntent.SelectDockFile -> state.updateDock {
                copy(tool = ArDockTool.FILES, selectedPath = intent.path, explorerOpen = false)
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
                        explorerOpen = if (intent.show) false else explorerOpen,
                    )
                }
            }
            is ArWorkspaceIntent.OpenDockDiff -> state.updateDock {
                copy(
                    tool = ArDockTool.FILES,
                    showChanges = true,
                    selectedPath = intent.selectedPath ?: intent.paths.firstOrNull(),
                    reviewPaths = intent.paths,
                    explorerOpen = false,
                )
            }
            is ArWorkspaceIntent.DockFilesReceived -> state.updateDock {
                // 真实 diff 文件并入 snapshot.files（按 path 合并，真数据优先）：
                // Fake observeDock 流持续发 DockReceived 覆写 snapshot，直接整表覆写会被刷回——
                // 合并后真 diff 文件在 Fake 流里没有同 path 项，得以留存
                val merged = intent.files.associateBy { it.path }
                val kept = snapshot.files.filter { it.path !in merged }
                copy(snapshot = snapshot.copy(files = kept + intent.files))
            }
            is ArWorkspaceIntent.OpenArtifact -> state.updateDock {
                copy(
                    tool = ArDockTool.READER,
                    readerArtifact = intent.artifact,
                    readerDocument = null,
                    showChanges = false,
                    explorerOpen = false,
                )
            }
            is ArWorkspaceIntent.OpenDocument -> state.updateDock {
                copy(
                    tool = ArDockTool.READER,
                    readerArtifact = null,
                    readerDocument = ArDocumentReaderState.Loading(intent.document),
                    showChanges = false,
                    explorerOpen = false,
                )
            }
            is ArWorkspaceIntent.DocumentReaderLoaded ->
                state.updateDock {
                    if (readerDocument?.document?.docId == intent.document.docId &&
                        readerDocument?.document?.projectId == intent.document.projectId
                    ) {
                        copy(readerDocument = ArDocumentReaderState.Content(intent.document, intent.markdown))
                    } else this
                }
            is ArWorkspaceIntent.DocumentReaderFailed ->
                state.updateDock {
                    if (readerDocument?.document?.docId == intent.document.docId &&
                        readerDocument?.document?.projectId == intent.document.projectId
                    ) {
                        copy(readerDocument = ArDocumentReaderState.Error(intent.document, intent.message))
                    } else this
                }
            // 子代理面板开合：纯本地态即时切换（数据切片 subagentPanel 由 VM 流刷新，reducer 不动它）；
            // 切会话收起不在此处——SelectSession 无 reducer 分支（VM 切换时同步清 subagentPanelAgentId）
            is ArWorkspaceIntent.OpenSubagentPanel -> state.copy(subagentPanelAgentId = intent.agentId)
            ArWorkspaceIntent.CloseSubagentPanel -> state.copy(subagentPanelAgentId = null)
            // 会话子代理弹窗开/关：本地态即时切换；数据切片由 VM 异步拉取回填（SessionAgentDialogUpdated）
            ArWorkspaceIntent.OpenSessionAgentDialog -> state.copy(
                sessionAgentDialog = ArSessionAgentDialogState(
                    sessionId = state.currentSession?.id ?: "",
                ),
            )
            ArWorkspaceIntent.CloseSessionAgentDialog -> state.copy(sessionAgentDialog = null)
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
                failureReasons = state.interactions.failureReasons - intent.key,
            ))
            is ArWorkspaceIntent.InteractionFinished -> state.copy(interactions = state.interactions.copy(
                submitting = state.interactions.submitting - intent.key,
                failed = if (intent.success) state.interactions.failed - intent.key else state.interactions.failed + intent.key,
                expired = if (intent.success) state.interactions.expired - intent.key else state.interactions.expired,
                failureReasons = when {
                    intent.success -> state.interactions.failureReasons - intent.key
                    intent.reason.isNullOrBlank() -> state.interactions.failureReasons - intent.key
                    else -> state.interactions.failureReasons + (intent.key to intent.reason)
                },
            ))
            is ArWorkspaceIntent.InteractionExpired -> state.copy(interactions = state.interactions.copy(
                submitting = state.interactions.submitting - intent.key,
                failed = state.interactions.failed - intent.key,
                failureReasons = state.interactions.failureReasons - intent.key,
                expired = state.interactions.expired + intent.key,
            ))
            is ArWorkspaceIntent.OpenReader -> state.copy(
                reader = ArReaderUiState(
                    request = intent.request,
                    loading = intent.request !is ArReaderRequest.Inline,
                    markdown = (intent.request as? ArReaderRequest.Inline)?.markdown,
                ),
            )
            is ArWorkspaceIntent.ReaderLoaded -> {
                val reader = state.reader
                if (reader == null || reader.request.key != intent.request.key) state else state.copy(
                    reader = reader.copy(loading = false, markdown = intent.markdown, error = null),
                )
            }
            is ArWorkspaceIntent.ReaderFailed -> {
                val reader = state.reader
                if (reader == null || reader.request.key != intent.request.key) state else state.copy(
                    reader = reader.copy(
                        loading = false,
                        error = intent.message,
                        missing = intent.missing,
                    ),
                )
            }
            ArWorkspaceIntent.RetryReader -> state.reader?.let { reader ->
                state.copy(reader = reader.copy(loading = true, error = null, missing = false))
            } ?: state
            ArWorkspaceIntent.CloseReader -> state.copy(reader = null)

            // OpenPlanDetail / OpenPlanDocument 由 VM 翻译成 OpenReader，Reducer 无状态分支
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

            // 工作目录已接真：真值经 observeWorkingDirectory 回流收敛；本地不抢先改值，杜绝假成功

            // 1. 导航与布局（路由副作用统一上移 VM navigateToScreen；Reducer 只保留非路由字段）
            is ArWorkspaceIntent.NavigateTo -> state
            is ArWorkspaceIntent.SwitchSessionListMode -> state.copy(sessionListMode = intent.mode)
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
            is ArWorkspaceIntent.ChangeAssistantSandbox -> state.copy(assistantSandbox = intent.sandbox)
            is ArWorkspaceIntent.ChangePlanApproval ->
                state.copy(currentPlanApproval = intent.approval).withSessionComposerSnapshot()
            is ArWorkspaceIntent.ChangeApiKey -> {
                // 显式选择：更新 keyId/label，并按当前模型所属供应商写入 per-provider 记忆（解析不出供应商则不写）
                val providers = state.settingsData.providers
                val providerId = providers.firstOrNull { p ->
                    p.models.any {
                        it.id == state.currentModel || it.providerModelId == state.currentModel || it.name == state.currentModel
                    }
                }?.id
                state.copy(
                    currentApiKeyId = intent.apiKeyId,
                    currentApiKey = resolveArApiKeyName(intent.apiKeyId, providers) ?: "",
                    selectedApiKeyIds = if (providerId != null) {
                        state.selectedApiKeyIds + (providerId to intent.apiKeyId)
                    } else {
                        state.selectedApiKeyIds
                    },
                ).withSessionComposerSnapshot()
            }
            is ArWorkspaceIntent.ChangeModel -> {
                state.withModelSelection(intent.model).withSessionComposerSnapshot()
            }
            // 合并选择器：模型 + 档位一次应用（API Key 联动与 ChangeModel 同口径；
            // 档位 null = 该模型无推理档位 → 清空，发送侧按关闭处理，禁止沿用旧模型的档位值）
            is ArWorkspaceIntent.ChangeModelAndReasoning ->
                state.withModelSelection(intent.model)
                    .copy(currentReasoning = intent.reasoning.orEmpty())
                    .withSessionComposerSnapshot()
            is ArWorkspaceIntent.UpdateComposerDraft -> {
                val sid = state.currentSession?.id
                if (sid == null) state.copy(homeDraft = intent.text)
                else state.copy(
                    sessionDrafts = state.sessionDrafts + (sid to intent.text),
                    // 用户写出非空草稿 = 新的用户决定，释放「已清空」标记（空文本不算，防清空窗口被提前打开）
                    clearedDrafts = if (intent.text.isEmpty()) state.clearedDrafts else state.clearedDrafts - sid,
                )
            }
            // 草稿冲刷落库：条件写入（判等不变更则 no-op 引用不变，防无意义重组）；sessionId 显式携带（防切会话竞态）
            is ArWorkspaceIntent.PersistComposerDraft -> {
                val sid = intent.sessionId
                if (sid.isNotEmpty() && state.sessionDrafts[sid] != intent.text) {
                    state.copy(
                        sessionDrafts = state.sessionDrafts + (sid to intent.text),
                        clearedDrafts = if (intent.text.isEmpty()) state.clearedDrafts else state.clearedDrafts - sid,
                    )
                } else state
            }
            // 首页草稿冲刷：条件写入 homeDraft（首页无会话落库目标，MVI 状态即唯一真理源）
            is ArWorkspaceIntent.PersistHomeDraft ->
                if (state.homeDraft != intent.text) state.copy(homeDraft = intent.text) else state
            is ArWorkspaceIntent.AddComposerAttachment -> state.copy(
                pendingAttachments = state.pendingAttachments + intent.attachment,
            )
            is ArWorkspaceIntent.RemoveComposerAttachment -> state.copy(
                pendingAttachments = state.pendingAttachments.filterIndexed { idx, _ -> idx != intent.index },
            )
            ArWorkspaceIntent.ClearComposerAttachments -> state.copy(
                pendingAttachments = emptyList(),
                pendingImages = emptyList(),
                pendingPastedTexts = emptyList(),
            )
            // 剪贴板粘贴大文本卡片化：空文本 no-op；index 从 1 递增
            is ArWorkspaceIntent.AttachPastedText -> {
                val trimmed = intent.text.trim()
                if (trimmed.isEmpty()) state
                else {
                    val idx = state.pendingPastedTexts.size + 1
                    val item = PastedTextAttachment(
                        id = "pasted_${currentTimeMillis()}_$idx",
                        index = idx,
                        text = trimmed,
                        lineCount = trimmed.count { it == '\n' } + 1,
                        charCount = trimmed.length,
                    )
                    state.copy(pendingPastedTexts = state.pendingPastedTexts + item)
                }
            }
            // 移除粘贴文本后按序重排 index
            is ArWorkspaceIntent.RemovePastedText -> state.copy(
                pendingPastedTexts = state.pendingPastedTexts
                    .filter { it.id != intent.id }
                    .mapIndexed { index, item -> item.copy(index = index + 1) },
            )
            // 图片能力门禁（剔除放行）：允许入列，仅当当前模型不支持图片时设一次性轻提示（取模型显示名，回落 currentModel）
            is ArWorkspaceIntent.AttachImage -> {
                val nextIndex = state.pendingImages.size + 1
                val ext = when (intent.mimeType) {
                    "image/jpeg", "image/jpg" -> "jpg"
                    "image/gif" -> "gif"
                    "image/webp" -> "webp"
                    else -> "png"
                }
                val base64 = intent.bytes.toByteString().base64()
                val item = ImageAttachment(
                    id = "img_${currentTimeMillis()}_$nextIndex",
                    name = "clipboard-image-$nextIndex.$ext",
                    mimeType = intent.mimeType,
                    bytes = intent.bytes,
                    base64DataUrl = "data:${intent.mimeType};base64,$base64",
                    width = intent.width,
                    height = intent.height,
                )
                val notice = if (!state.modelSupportsImages) {
                    resolveArModelOption(state.currentModel, state.settingsData.providers)?.name
                        ?: state.currentModel
                } else {
                    state.imageStrippedNotice
                }
                state.copy(pendingImages = state.pendingImages + item, imageStrippedNotice = notice)
            }
            is ArWorkspaceIntent.RemoveImage -> state.copy(
                pendingImages = state.pendingImages.filter { it.id != intent.id },
            )
            ArWorkspaceIntent.DismissImageStrippedNotice -> state.copy(imageStrippedNotice = null)
            is ArWorkspaceIntent.InsertSkillCommand -> {
                val prefix = "/skill ${intent.skillName} "
                val current = intent.baseText
                val next = if (current.startsWith("/skill")) prefix else "$current$prefix"
                val sid = state.currentSession?.id
                if (sid == null) state.copy(homeDraft = next)
                else state.copy(
                    sessionDrafts = state.sessionDrafts + (sid to next),
                    clearedDrafts = state.clearedDrafts - sid,
                )
            }
            ArWorkspaceIntent.OpenWorkspaceModal -> state.copy(isWorkspaceModalOpen = true)
            ArWorkspaceIntent.CloseWorkspaceModal -> state.copy(isWorkspaceModalOpen = false)

            // 3. 会话管理
            is ArWorkspaceIntent.CreateSession ->
                // 用户创建新会话：统一导航至首页（无对话态），由首页 Composer 输入首条指令或选择历史会话
                state.copy(
                    currentSession = null,
                    pendingAttachments = emptyList(),
                    pendingImages = emptyList(),
                    pendingPastedTexts = emptyList(),
                )
            is ArWorkspaceIntent.OpenChat -> {
                val session = state.assistantSessions.find { it.id == intent.chatId }
                    ?: state.assistantSessions.firstOrNull()
                state.copy(
                    appMode = ArAppMode.CHAT,
                    sessionListMode = ArAppMode.CHAT,
                    currentSession = session
                )
            }

            // 4. 需求看板导航与抽屉
            is ArWorkspaceIntent.OpenBoard, is ArWorkspaceIntent.CloseBoard -> state
            // 项目中心「项目消耗」用量：进项目中心页由 VM 派发 Refresh，手动刷新复用同一 Intent。
            is ArWorkspaceIntent.ProjectCenterRefreshUsage -> state.copy(
                projectCenterUsageLoading = true,
                projectCenterUsageError = null,
            )
            is ArWorkspaceIntent.ProjectUsageLoaded ->
                if (intent.workspaceId != state.currentWorkspace.id) state
                else state.copy(
                    projectCenterUsage = intent.stats,
                    projectCenterUsageLoading = false,
                    projectCenterUsageError = null,
                )
            is ArWorkspaceIntent.ProjectUsageFailed ->
                if (intent.workspaceId != state.currentWorkspace.id) state
                else state.copy(projectCenterUsageError = intent.message, projectCenterUsageLoading = false)
            is ArWorkspaceIntent.OpenRequirementDetail ->
                state.copy(activeRequirementDrawer = intent.requirement, activeRequirementDetail = null)
            is ArWorkspaceIntent.CloseRequirementDetail ->
                state.copy(
                    activeRequirementDrawer = null,
                    activeRequirementDetail = null,
                    activeRequirementPlansForId = null,
                    activeRequirementPlans = emptyList(),
                )
            is ArWorkspaceIntent.ApproveRequirement -> state.copy(
                reviewSubmittingRequirementIds = state.reviewSubmittingRequirementIds + intent.requirementId,
            )
            is ArWorkspaceIntent.RejectRequirement -> state.copy(
                reviewSubmittingRequirementIds = state.reviewSubmittingRequirementIds + intent.requirementId,
            )
            is ArWorkspaceIntent.ReviewFinished -> state.copy(
                reviewSubmittingRequirementIds = state.reviewSubmittingRequirementIds - intent.requirementId,
            )
            is ArWorkspaceIntent.LoadRequirementPlans -> if (state.activeRequirementPlansForId == intent.requirementId) {
                state
            } else {
                state.copy(activeRequirementPlansForId = intent.requirementId, activeRequirementPlans = emptyList())
            }
            is ArWorkspaceIntent.RequirementPlansLoaded -> if (state.activeRequirementPlansForId != intent.requirementId) {
                state
            } else {
                state.copy(activeRequirementPlans = intent.plans)
            }
            is ArWorkspaceIntent.OpenAddTaskModal -> state.copy(isAddTaskModalOpen = true)
            is ArWorkspaceIntent.CloseAddTaskModal -> state.copy(isAddTaskModalOpen = false)

            // 5. 文档中心抽屉与新建弹窗
            is ArWorkspaceIntent.OpenDocDetail -> state.copy(activeDocDrawer = intent.doc)
            is ArWorkspaceIntent.CloseDocDetail -> state.copy(activeDocDrawer = null)
            is ArWorkspaceIntent.OpenDocCreateModal -> state.copy(isDocCreateModalOpen = true)
            is ArWorkspaceIntent.CloseDocCreateModal -> state.copy(isDocCreateModalOpen = false)

            // 6. 会话概览手风琴与上下文压缩
            is ArWorkspaceIntent.ToggleOverviewRow -> state.copy(
                overviewExpandedRow = if (state.overviewExpandedRow == intent.rowId) "" else intent.rowId
            )
            is ArWorkspaceIntent.ChangeThresholdPercent -> state.copy(thresholdPercent = intent.percent)
            is ArWorkspaceIntent.OpenCompactModal -> state.copy(isCompactModalOpen = true)
            is ArWorkspaceIntent.CloseCompactModal -> state.copy(isCompactModalOpen = false)
            is ArWorkspaceIntent.ConfirmCompact -> state.copy(isCompactModalOpen = false)
            ArWorkspaceIntent.CloseMcpEdit -> state.copy(mcpEditDraft = null)
            is ArWorkspaceIntent.ToggleRawMessage -> {
                val seqs = state.expandedRawSeqs.toMutableSet()
                if (seqs.contains(intent.seq)) seqs.remove(intent.seq) else seqs.add(intent.seq)
                state.copy(expandedRawSeqs = seqs)
            }

            // 7. 引导/欢迎弹窗
            is ArWorkspaceIntent.OpenWelcomeModal -> state.copy(isWelcomeModalOpen = true)
            is ArWorkspaceIntent.CloseWelcomeModal -> state.copy(isWelcomeModalOpen = false)
            is ArWorkspaceIntent.SkipInstallAndProceed -> state.copy(isWelcomeModalOpen = false)

            // 8. 助理模式右侧面板（纯本地状态：Tab 切换 / 任务详情开合）
            is ArWorkspaceIntent.SelectAssistantPanelTab -> state.copy(assistantPanelTab = intent.tab)
            is ArWorkspaceIntent.ToggleAssistantTaskDetail -> state.copy(
                assistantTaskDetailId = if (state.assistantTaskDetailId == intent.taskId) null else intent.taskId,
            )

            // 9. 托管工作区（worktree）抽屉本地态：Confirm* 弹窗关闭由 VM 在写成功后执行（失败保持打开）
            ArWorkspaceIntent.OpenWorktreeDrawer -> state.copy(
                worktree = state.worktree.copy(drawerOpen = true, tab = ArWorktreeTab.WORKSPACES),
            )
            ArWorkspaceIntent.CloseWorktreeDrawer -> state.copy(
                worktree = state.worktree.copy(drawerOpen = false),
            )
            is ArWorkspaceIntent.SelectWorktreeTab -> state.copy(
                worktree = state.worktree.copy(tab = intent.tab),
            )
            is ArWorkspaceIntent.RequestArchiveWorkspace -> state.copy(
                worktree = state.worktree.copy(pendingArchiveWorkspaceId = intent.workspaceId),
            )
            is ArWorkspaceIntent.RequestRestoreWorkspace -> state.copy(
                worktree = state.worktree.copy(pendingRestoreWorkspaceId = intent.workspaceId),
            )
            ArWorkspaceIntent.DismissWorktreeConfirm -> state.copy(
                worktree = state.worktree.copy(pendingArchiveWorkspaceId = null, pendingRestoreWorkspaceId = null),
            )
            is ArWorkspaceIntent.RequestCreateBranch -> state.copy(
                worktree = state.worktree.copy(branchDialogWorkspaceId = intent.workspaceId, branchDialogName = ""),
            )
            is ArWorkspaceIntent.UpdateBranchName -> state.copy(
                worktree = state.worktree.copy(branchDialogName = intent.name),
            )
            ArWorkspaceIntent.DismissCreateBranch -> state.copy(
                worktree = state.worktree.copy(branchDialogWorkspaceId = null, branchDialogName = ""),
            )
            is ArWorkspaceIntent.EditEnvironmentScript -> state.copy(
                worktree = state.worktree.copy(
                    environmentDraft = intent.text,
                    environmentDraftDirty = true,
                    environmentConflict = false,
                ),
            )
            is ArWorkspaceIntent.EditSettingsMaxManaged -> state.copy(
                worktree = state.worktree.copy(settingsMaxDraft = intent.value),
            )
            is ArWorkspaceIntent.EditSettingsAutoCleanup -> state.copy(
                worktree = state.worktree.copy(settingsAutoCleanupDraft = intent.enabled),
            )
            is ArWorkspaceIntent.UpdateHandoffTarget -> state.copy(
                worktree = state.worktree.copy(
                    handoff = state.worktree.handoff.copy(
                        targetKind = intent.kind,
                        preview = null,
                        previewError = null,
                        expired = false,
                        pendingStopConfirm = false,
                    ),
                ),
            )
            is ArWorkspaceIntent.UpdateHandoffBranchName -> state.copy(
                worktree = state.worktree.copy(
                    handoff = state.worktree.handoff.copy(
                        taskBranchName = intent.name,
                        preview = null,
                        previewError = null,
                        expired = false,
                        pendingStopConfirm = false,
                    ),
                ),
            )
            ArWorkspaceIntent.DismissHandoffPreview -> state.copy(
                worktree = state.worktree.copy(
                    handoff = state.worktree.handoff.copy(
                        preview = null,
                        previewError = null,
                        expired = false,
                        pendingStopConfirm = false,
                    ),
                ),
            )
            is ArWorkspaceIntent.SelectRecoveryOperation -> state.copy(
                worktree = state.worktree.copy(
                    recovery = state.worktree.recovery.copy(
                        operationId = intent.operationId,
                        strategy = RecoveryStrategy.KEEP_VERIFIED_CURRENT,
                        preview = null,
                        previewError = null,
                        selectedSnapshotId = null,
                        expired = false,
                    ),
                ),
            )
            is ArWorkspaceIntent.SelectRecoveryStrategy -> state.copy(
                worktree = state.worktree.copy(
                    recovery = state.worktree.recovery.copy(
                        strategy = intent.strategy,
                        preview = null,
                        previewError = null,
                        selectedSnapshotId = null,
                        expired = false,
                    ),
                ),
            )
            is ArWorkspaceIntent.SelectRecoverySnapshot -> state.copy(
                worktree = state.worktree.copy(
                    recovery = state.worktree.recovery.copy(selectedSnapshotId = intent.snapshotId),
                ),
            )
            ArWorkspaceIntent.DismissRecoveryPreview -> state.copy(
                worktree = state.worktree.copy(
                    recovery = state.worktree.recovery.copy(
                        preview = null,
                        previewError = null,
                        expired = false,
                    ),
                ),
            )

            // 其余含 Repository 副作用 / Effect / 订阅的 Intent 由 ViewModel 处理，Reducer 原样透传
            else -> state
        }
    }

    /**
     * 切模型的 API Key 联动（[ArWorkspaceIntent.ChangeModel] / [ArWorkspaceIntent.ChangeModelAndReasoning] 共用）：
     * 与 hydrate / uiState 聚合同口径（[resolveArApiKeySelection]）——当前 key 归属新模型供应商则保留；
     * 否则 per-provider 记忆 → 供应商默认 key（不写记忆）。
     */
    private fun ArWorkspaceUiState.withModelSelection(model: String): ArWorkspaceUiState {
        val keyId = resolveArApiKeySelection(
            modelIdOrName = model,
            providers = settingsData.providers,
            remembered = selectedApiKeyIds,
            persistedKey = currentApiKeyId,
        )
        return if (keyId == currentApiKeyId) {
            copy(currentModel = model)
        } else {
            copy(
                currentModel = model,
                currentApiKeyId = keyId,
                currentApiKey = resolveArApiKeyName(keyId, settingsData.providers) ?: "",
            )
        }
    }

    /**
     * 写入当前会话的输入框设置快照（无当前会话不记）。必须在各设置分支收敛 current* 之后调用，
     * 保证快照即用户所见；延迟落库据此还原本会话设置，不随全局态切换而串档。
     */
    private fun ArWorkspaceUiState.withSessionComposerSnapshot(): ArWorkspaceUiState {
        val sid = currentSession?.id ?: return this
        return copy(
            sessionComposerSettings = sessionComposerSettings + (
                sid to ArSessionComposerSettings(currentModel, currentReasoning, currentApiKeyId, currentPlanApproval)
            ),
        )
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
