package xyz.mederi.ui.aeroui.workspace

import xyz.mederi.ui.aeroui.interaction.ArInteractionUiState
import xyz.mederi.ui.aeroui.interaction.ArConversationRun
import xyz.mederi.ui.aeroui.interaction.ArInteractionKey
import xyz.mederi.ui.aeroui.interaction.ArRollbackDraft
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.mvi.ArWorktreeStatusView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.debounce
import xyz.mederi.core.contract.dto.FileAttachment
import xyz.mederi.core.contract.models.ApiKeyOption
import xyz.mederi.core.contract.models.ImageAttachment
import xyz.mederi.core.contract.models.ModelOption
import xyz.mederi.core.contract.models.PastedTextAttachment
import xyz.mederi.ui.aeroui.ArSkillItem
import xyz.mederi.ui.aeroui.ArTimelineItem
import xyz.mederi.ui.aeroui.ArSessionItem
import xyz.mederi.ui.aeroui.ArWorkspaceItem
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.platform.testTag
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_worktree_restore_session
import mederi.app.shared.generated.resources.ar_worktree_session_archived_banner
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.components.ArMessageStreamList
import xyz.mederi.ui.aeroui.components.ArConversationFeedbackBar
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors
import xyz.mederi.util.ClipboardImage

/**
 * Aero UI 中间对话工作流区域（完全对齐 mederi.html 原型 conversation）
 */
@Composable
fun ArConversationArea(
    workspace: ArWorkspaceItem,
    session: ArSessionItem?,
    timeline: List<ArTimelineItem>,
    /** 当前会话历史是否已到达（骨架屏信号）；默认 true 保持既有调用点/测试宿主零影响。 */
    isTimelineLoaded: Boolean = true,
    interactions: ArInteractionUiState,
    run: ArConversationRun = ArConversationRun(),
    rollbackDraft: ArRollbackDraft? = null,
    onInteraction: (ArWorkspaceIntent) -> Unit,
    currentBranch: String,
    currentSandbox: String,
    currentPlanApproval: String,
    currentModel: String,
    currentReasoning: String,
    onSendMessage: (String) -> Unit,
    onWorkspaceChipClick: () -> Unit,
    onBranchChipClick: () -> Unit,
    /** 当前会话工作区状态（null = 尚无真值，不编造） */
    worktreeStatus: ArWorktreeStatusView? = null,
    worktreeStatusFailed: Boolean = false,
    onSelectSandbox: (String) -> Unit,
    /** 助理模式沙盒档（per-project "assistant"，与工作模式 currentSandbox 分离） */
    assistantSandbox: String = "controlled",
    onSelectAssistantSandbox: (String) -> Unit = {},
    onSelectApproval: (String) -> Unit,
    onConfirmModelReasoning: (modelId: String, reasoning: String?) -> Unit,
    isAssistantMode: Boolean = false,
    modifier: Modifier = Modifier,
    draftText: String? = null,
    onDraftChange: ((String) -> Unit)? = null,
    /** 活跃输入快照上抛（关窗 flush 通道）：(sessionId, 当前全文)；null = 离开组合。可选，默认不上抛。 */
    onActiveDraft: ((Pair<String, String>?) -> Unit)? = null,
    models: List<ModelOption> = emptyList(),
    providerNames: Map<String, String> = emptyMap(),
    reasoningMenus: Map<String, List<String>> = emptyMap(),
    apiKeys: List<ApiKeyOption> = emptyList(),
    currentApiKeyId: String? = null,
    currentApiKeyLabel: String = workspace.apiKey,
    onSelectApiKey: (String?) -> Unit = {},
    attachments: List<FileAttachment> = emptyList(),
    availableFiles: List<String> = emptyList(),
    skills: List<ArSkillItem> = emptyList(),
    onAddAttachment: (FileAttachment) -> Unit = {},
    onRemoveAttachment: (Int) -> Unit = {},
    onInsertSkill: (String) -> Unit = {},
    /** 当前会话仍处于运行中的子代理 id 集；派发卡据此决定是否显示轮廓转光。 */
    runningAgentIds: Set<String> = emptySet(),
    // ── 真实剪贴板粘贴 / 结构化附件（图片 + 粘贴大文本）──
    pendingImages: List<ImageAttachment> = emptyList(),
    pendingPastedTexts: List<PastedTextAttachment> = emptyList(),
    modelSupportsImages: Boolean = true,
    imageStrippedNotice: String? = null,
    onAttachImage: (ClipboardImage) -> Unit = {},
    onRemoveImage: (String) -> Unit = {},
    onAttachPastedText: (String) -> Unit = {},
    onRemovePastedText: (String) -> Unit = {},
    onDismissImageStrippedNotice: () -> Unit = {},
    /** 可注入剪贴板读取器（默认真实系统剪贴板；测试注入固定值） */
    clipboard: ArComposerClipboard = DefaultArComposerClipboard,
    /** 会话已归档（session.archivedAt 非空）：隐藏输入框，改为「已归档 · 只读」提示条（带恢复按钮） */
    sessionArchived: Boolean = false,
    /** 已归档会话「恢复会话」按钮回调（发 RestoreArchivedConversation） */
    onRestoreArchived: () -> Unit = {},
) {
    val sessionId = session?.id
    val rollbackTarget = rollbackDraft?.targetMessageId
    // ST1 草稿本地化：输入为 UI 本地态（键为会话，切会话重置/回灌初始 MVI 草稿）；
    // MVI 草稿（draftText）仅作初始种子与 /skill 插入的回流源，不再是每次击键的读写路径。
    var localInputText by remember(sessionId) { mutableStateOf(draftText.orEmpty()) }
    var lastCommitted by remember(sessionId) { mutableStateOf(draftText.orEmpty()) }
    // 非 Compose State 引用（按 sessionId 隔离）：击键零重组，供 DisposableEffect 同步抓旧会话最新未落盘文本
    val latestInputRef = remember(sessionId) { arrayOf(draftText.orEmpty()) }
    val lastCommittedRef = remember(sessionId) { arrayOf(draftText.orEmpty()) }
    var localRollbackText by remember(rollbackTarget) { mutableStateOf(rollbackDraft?.text.orEmpty()) }
    val activeInputText: String = if (rollbackTarget != null) localRollbackText else localInputText
    val setInputText: (String) -> Unit = { text ->
        if (rollbackTarget != null) {
            localRollbackText = text
        } else {
            localInputText = text
            latestInputRef[0] = text
        }
    }
    val rollbackKey = session?.id?.let { sid ->
        rollbackDraft?.let { ArInteractionKey(sid, it.targetMessageId) }
    }
    // /skill 插入经 Reducer 写 sessionDrafts（MVI 草稿外部变更）：回流同步到本地，输入框即时反映
    LaunchedEffect(sessionId, draftText) {
        val synced = draftText.orEmpty()
        if (synced != lastCommitted) {
            localInputText = synced
            lastCommitted = synced
            latestInputRef[0] = synced
            lastCommittedRef[0] = synced
        }
    }
    // 350ms 防抖落库（仅普通模式；回滚编辑为本地态，不进草稿持久化）
    // ST1：防抖发射 PersistComposerDraft(sessionId, text) → Reducer 条件写 sessionDrafts + ViewModel 落 core；
    LaunchedEffect(sessionId, rollbackTarget) {
        if (rollbackTarget != null || sessionId == null) return@LaunchedEffect
        val sid = sessionId
        val committedRef = lastCommittedRef
        snapshotFlow { localInputText }
            .debounce(350L)
            .collect { text ->
                if (text != committedRef[0]) {
                    committedRef[0] = text
                    lastCommitted = text
                    onInteraction(ArWorkspaceIntent.PersistComposerDraft(sid, text))
                }
            }
    }
    // 切会话 / 离开组合即时冲刷：捕获当前 sessionId 及专属 ref，350ms 防抖窗口内快速切会话也不丢字、不串会话
    DisposableEffect(sessionId, rollbackTarget) {
        val sid = sessionId
        val textRef = latestInputRef
        val committedRef = lastCommittedRef
        onDispose {
            if (rollbackTarget == null && sid != null && textRef[0] != committedRef[0]) {
                committedRef[0] = textRef[0]
                onInteraction(ArWorkspaceIntent.PersistComposerDraft(sid, textRef[0]))
            }
        }
    }
    // 活跃输入快照上抛（关窗 flush 通道）：每次输入 / 会话切换推送 (sessionId, 当前全文)；
    // 回调实例随父重组变化时 DisposableEffect 重注册并立即重推当前全文（防重注册后 provider 空窗）；
    // 离开组合时推 null（无活跃会话输入，防 provider 读到已销毁屏幕的旧文本）。
    LaunchedEffect(activeInputText, sessionId) {
        onActiveDraft?.invoke(sessionId?.let { it to activeInputText })
    }
    DisposableEffect(onActiveDraft) {
        onActiveDraft?.invoke(sessionId?.let { it to activeInputText })
        onDispose { onActiveDraft?.invoke(null) }
    }
    // 按会话分键：切会话重建滚动状态，旧会话位置不串扰新会话首开（首开由列表内 effect 滚到底）
    val listState = remember(sessionId) { androidx.compose.foundation.lazy.LazyListState() }
    Box(modifier = modifier.fillMaxSize()) {
        // 对话列锚定测量点：700dp 宽、水平居中的参考列（不绘制不拦事件，中心 x = 对话列中心）
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxHeight()
                .widthIn(max = ArDimens.ChatMaxWidth)
                .fillMaxWidth()
                .testTag("ar-conversation-anchor"),
        )
        Column(modifier = Modifier.fillMaxSize()) {
        // 消息滚动列表 (chat-scroll)：占满内容容器全宽（滚轮热区 = 容器宽），
        // 每条消息的内容列由 ArStreamColumn 收敛到 ChatMaxWidth 并水平居中
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .testTag("ar-scroll-area"),
            contentAlignment = Alignment.TopCenter
        ) {
            ArMessageStreamList(
                timeline = timeline,
                isTimelineLoaded = isTimelineLoaded,
                interactions = interactions,
                onInteraction = onInteraction,
                listState = listState,
                sessionId = session?.id,
                showTurnDiff = !isAssistantMode,
                rollbackTargetId = rollbackDraft?.targetMessageId,
                onBeginRollback = if (session != null && !run.isRunning && rollbackDraft == null && !sessionArchived) {
                    { messageId -> onInteraction(ArWorkspaceIntent.BeginRollback(ArInteractionKey(session.id, messageId))) }
                } else null,
                // 扫光 = 事件驱动两态标签：等待模型首个输出（或发送在途且会话尚未 Working）/ 上下文压缩。
                isWorking = run.isAwaitingResponse || (run.isSending && !run.isRunning),
                isCompacting = run.isCompacting,
                runningAgentIds = runningAgentIds,
                sessionWorking = run.isRunning || run.isSending,
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxSize()
                    .padding(vertical = 14.dp)
            )
        }

        // 底部固定输入区与上下文提示 (chat-bottom)：不在滚动区内，按对话列宽居中
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .arConversationColumnWidth()
                    .padding(vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(ArDimens.SpacingXs),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                ArWorktreeStatusBar(
                    status = worktreeStatus,
                    failed = worktreeStatusFailed,
                    onClick = { onInteraction(ArWorkspaceIntent.OpenWorktreeDrawer) },
                )
                ArConversationRunFeedback(session?.id, run, onInteraction)
                if (sessionArchived && session != null) {
                    // 已归档会话：隐藏输入框，只读回看；提供恢复入口回到正常会话
                    ArArchivedSessionBanner(
                        onRestore = onRestoreArchived,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                ArChatComposer(
                    workspace = workspace,
                    currentBranch = currentBranch,
                    currentSandbox = currentSandbox,
                    currentPlanApproval = currentPlanApproval,
                    currentModel = currentModel,
                    currentReasoning = currentReasoning,
                    value = activeInputText,
                    onValueChange = { text -> setInputText(text) },
                    onSend = {
                        if (rollbackKey != null) {
                            onInteraction(ArWorkspaceIntent.SubmitRollback(rollbackKey, text = activeInputText))
                        } else if (activeInputText.isNotBlank() || attachments.isNotEmpty() ||
                            pendingImages.isNotEmpty() || pendingPastedTexts.isNotEmpty()
                        ) {
                            onSendMessage(activeInputText)
                            localInputText = ""
                            lastCommitted = ""
                            latestInputRef[0] = ""
                            lastCommittedRef[0] = ""
                        }
                    },
                    onWorkspaceChipClick = onWorkspaceChipClick,
                    onBranchChipClick = onBranchChipClick,
                    onSelectSandbox = onSelectSandbox,
                    assistantSandbox = assistantSandbox,
                    onSelectAssistantSandbox = onSelectAssistantSandbox,
                    onSelectApproval = onSelectApproval,
                    onConfirmModelReasoning = onConfirmModelReasoning,
                    isRunning = run.isRunning,
                    onStop = { session?.id?.let { onInteraction(ArWorkspaceIntent.StopConversation(it)) } },
                    rollbackDraft = rollbackDraft,
                    onCancelRollback = { rollbackKey?.let { onInteraction(ArWorkspaceIntent.CancelRollback(it)) } },
                    isAssistantMode = isAssistantMode,
                    models = models,
                    providerNames = providerNames,
                    reasoningMenus = reasoningMenus,
                    apiKeys = apiKeys,
                    currentApiKeyId = currentApiKeyId,
                    currentApiKeyLabel = currentApiKeyLabel,
                    onSelectApiKey = onSelectApiKey,
                    attachments = attachments,
                    availableFiles = availableFiles,
                    skills = skills,
                    onAddAttachment = onAddAttachment,
                    onRemoveAttachment = onRemoveAttachment,
                    pendingImages = pendingImages,
                    pendingPastedTexts = pendingPastedTexts,
                    modelSupportsImages = modelSupportsImages,
                    imageStrippedNotice = imageStrippedNotice,
                    onAttachImage = onAttachImage,
                    onRemoveImage = onRemoveImage,
                    onAttachPastedText = onAttachPastedText,
                    onRemovePastedText = onRemovePastedText,
                    onDismissImageStrippedNotice = onDismissImageStrippedNotice,
                    clipboard = clipboard,
                    onInsertSkill = { name ->
                        val base = activeInputText
                        val baseText = if (base.trimEnd().endsWith("/skill")) base.trimEnd().removeSuffix("/skill") else base
                        onInteraction(ArWorkspaceIntent.InsertSkillCommand(name, baseText = baseText))
                    },
                )
                }
            }
        }
        }
    }
}

/**
 * 已归档会话提示条：替代输入框位置，「已归档 · 只读」+ 恢复按钮。
 * 隐藏发送/草稿等一切输入通道，历史记录仍可正常滚动查看。
 */
@Composable
private fun ArArchivedSessionBanner(
    onRestore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalArColors.current
    val bannerText = stringResource(Res.string.ar_worktree_session_archived_banner)
    val restoreText = stringResource(Res.string.ar_worktree_restore_session)
    Box(
        modifier = modifier
            .padding(horizontal = 12.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(colors.bgSurfaceStrong)
            .border(ArDimens.BorderThin, colors.borderSubtle, RoundedCornerShape(10.dp)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = bannerText,
                fontSize = 12.sp,
                color = colors.textMuted,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = restoreText,
                fontSize = 12.sp,
                color = colors.accentStrong,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onRestore)
                    .padding(horizontal = 10.dp, vertical = 6.dp)
                    .testTag("ar-archived-restore-btn"),
            )
        }
    }
}

internal fun Modifier.arConversationColumnWidth(): Modifier =
    widthIn(max = ArDimens.ChatMaxWidth).fillMaxWidth().padding(horizontal = ArDimens.SpacingXl)
