package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.drop
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.arui_timeline_tool_count
import mederi.app.shared.generated.resources.worktrace_summary_active
import mederi.app.shared.generated.resources.worktrace_summary_title
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.core.contract.models.ToolCallState
import xyz.mederi.ui.aeroui.ArMessageItem
import xyz.mederi.ui.aeroui.ArSubagentEvent
import xyz.mederi.ui.aeroui.ArTimelineItem
import xyz.mederi.ui.aeroui.interaction.ArConversationInteraction
import xyz.mederi.ui.aeroui.interaction.ArInteractionUiState
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.ArType
import xyz.mederi.ui.aeroui.theme.LocalArColors

/**
 * 贴底判定（reverseLayout：firstVisibleItemIndex 0 = 视觉底部）。
 * 内容不足一屏时 canScrollBackward == false，恒视为贴底。
 */
private fun LazyListState.isAtBottom(tolerancePx: Int): Boolean =
    !canScrollBackward || (firstVisibleItemIndex == 0 && firstVisibleItemScrollOffset <= tolerancePx)

/**
 * 对话流滚动跟随状态机（贴底自动跟随 + 上滑停跟随 + 滚回底部恢复 + 发送恢复）。
 *
 * 依赖的两个可观察语义（CMP 1.13.0 实证）：
 * - [LazyListState.isScrollInProgress]：任何滚动路径（触摸拖拽/鼠标滚轮/触控板/惯性 fling/语义滚动）
 *   都会置位该快照状态，桌面滚轮走 NonTouchScrollingLogic.userScroll 同样置位——因此无需按输入
 *   类型分支，也不依赖 interactionSource（桌面鼠标拖拽被 CanDragCalculation 拦截、滚轮不发射
 *   DragInteraction，靠它侦测用户意图在桌面不可靠）。
 * - reverseLayout 布局层「贴底时新内容从底边向上长」只是隐式行为，条目 key 消失（时间线重分组、
 *   流式块替换）时 LazyList 会重锚到邻近条目导致视口漂移——本状态机对「跟随中 + 无滚动进行
 *   却不贴底」的情况用 scrollToItem(0) 显式拉回，作为确定性的兜底。
 * - 切会话/换列表实例时 [LazyListState] 重建，跟随状态随之重置为 true（初始即贴底）。
 */
@Composable
private fun rememberArFollowTheBottom(listState: LazyListState, timeline: List<ArTimelineItem>): Boolean {
    var autoFollow by remember(listState) { mutableStateOf(true) }
    // 用户滚动结束（isScrollInProgress true→false）按是否贴底更新跟随；滚动结束但未贴底 = 用户上滑，停跟随
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }
            .drop(1) // 跳过初值（false）
            .collect { scrolling ->
                if (!scrolling && !listState.isAtBottom(ArDimens.BottomFollowTolerancePx)) {
                    autoFollow = false
                }
            }
    }
    // 滚回底部即恢复跟随（含惯性 fling 到底；snapshotFlow 只在值变化时发射，跳变拉回不会在此抖动）
    LaunchedEffect(listState) {
        snapshotFlow { listState.isAtBottom(ArDimens.BottomFollowTolerancePx) }
            .collect { atBottom ->
                if (atBottom) autoFollow = true
            }
    }
    // 用户发送新消息（时间线出现新的用户消息）→ 恢复跟随，让用户看到自己的消息与后续回复；
    // 从尾部扫最近一条用户消息（AI 回复可能已紧随其后追加，只看末条会漏判）
    var lastUserMessageId by remember(listState) { mutableStateOf<String?>(null) }
    LaunchedEffect(timeline) {
        val lastUser = timeline.lastOrNull { it is ArTimelineItem.Message && it.message.isUser }
            as? ArTimelineItem.Message
        if (lastUser != null && lastUser.message.id != lastUserMessageId) {
            lastUserMessageId = lastUser.message.id
            autoFollow = true
        }
    }
    return autoFollow
}

/**
 * 会话流尾「工作中」指示展示判定（纯函数，可单测）：
 * AI 已工作（[isWorking] 来自事件驱动标志：等待模型首个输出 / 发送在途且会话尚未 Working）且末项尚无可见输出时展示——
 * 末项为 AI 消息时：挂交互卡（审批/问答待用户操作）不展示；
 * 正在流式且有可见输出（正文非空 / 推理条）不展示（ArAssistantBubble / ArReasoningRow 已承载）；
 * 末项为工具组 / 工作摘要折叠组时始终展示（折叠态无可见输出）。
 */
internal fun shouldShowArWorkingIndicator(timeline: List<ArTimelineItem>, isWorking: Boolean): Boolean {
    if (!isWorking) return false
    if (timeline.isEmpty()) return true
    val last = timeline.last()
    return when (last) {
        is ArTimelineItem.Message -> {
            if (last.message.interaction != null) false
            else if (!last.message.isUser && last.message.isStreaming &&
                (last.message.content.isNotBlank() || last.message.isReasoningActive)
            ) false
            else true
        }
        is ArTimelineItem.Tools, is ArTimelineItem.Process -> true
        is ArTimelineItem.Artifacts -> true
    }
}

/**
 * 工作台、助理会话与看板使用同一套时间线渲染。
 *
 * [isWorking] / [isCompacting]：流尾挂两态标签 [ArWorkingIndicator]——
 * 压缩态（[isCompacting]）直接显示「正在压缩上下文...」并覆盖等待态；否则 AI 等待首个输出且
 * 流尾无可见输出时显示「等待 AI 回复中...」扫光，出现流式输出即自动收起。
 *
 * [isTimelineLoaded] = false 时（历史消息尚未到达）以 [ArSkeletonList] 盖住空窗且不滚动；
 * 数据到达即撤骨架——列表为底部锚定的反向布局（reverseLayout），天然落在底部，无高度跳变无追赶。
 */
@Composable
fun ArMessageStreamList(
    timeline: List<ArTimelineItem>,
    listState: LazyListState,
    modifier: Modifier = Modifier,
    interactions: ArInteractionUiState,
    onInteraction: (ArWorkspaceIntent) -> Unit,
    sessionId: String? = null,
    showTurnDiff: Boolean = false,
    rollbackTargetId: String? = null,
    onBeginRollback: ((String) -> Unit)? = null,
    isWorking: Boolean = false,
    isCompacting: Boolean = false,
    isTimelineLoaded: Boolean = true,
    /** 当前会话仍处于运行中的子代理 id 集；派发卡据此决定是否显示轮廓转光。 */
    runningAgentIds: Set<String> = emptySet(),
    /** 会话是否仍处于工作态（运行中或发送在途）：决定时间线尾部过程块标题是否显示「工作中」。 */
    sessionWorking: Boolean = false,
) {
    val showWorking = isCompacting || shouldShowArWorkingIndicator(timeline, isWorking)
    val activeProcessKey = timeline.lastOrNull()
        ?.takeIf { sessionWorking && it is ArTimelineItem.Process }
        ?.key
    val autoFollow = rememberArFollowTheBottom(listState, timeline)
    // 跟随兜底：跟随中、无滚动进行、内容却把视口拽离底部（时间线重分组/流式块替换导致 key 消失重锚）
    // → 无动画拉回底部。scrollToItem 不置位 isScrollInProgress，不会与用户滚动判定打架；
    // key 用 timeline 引用（每次流式更新都是新引用），覆盖 size 不变但 key 更替的重分组漂移。
    // 拉回前等一帧再复核：用户滚动刚结束的瞬间「滚动已停 + 尚未贴底 + autoFollow 仍为 true」的竞态窗口内，
    // 先让滚动结束收集器把 autoFollow 置 false，避免把正在上翻的用户拽回底部。
    LaunchedEffect(listState, autoFollow, timeline) {
        if (autoFollow && !listState.isScrollInProgress && timeline.isNotEmpty() &&
            !listState.isAtBottom(ArDimens.BottomFollowTolerancePx)
        ) {
            withFrameNanos { }
            if (autoFollow && !listState.isScrollInProgress &&
                !listState.isAtBottom(ArDimens.BottomFollowTolerancePx)
            ) {
                listState.scrollToItem(0)
            }
        }
    }
    // 骨架可见性：数据到达前保持盖住（切会话自动重置）；反向布局下数据到达即天然贴底，直接撤
    var skeletonVisible by remember(sessionId) { mutableStateOf(!isTimelineLoaded) }
    if (isTimelineLoaded) skeletonVisible = false
    Box(modifier = modifier) {
        // 底部锚定的消息视口：reverseLayout + 固定 key 底锚。
        // 领域列表仍按时间正序传入，仅在布局层反向投影——首开天然在底、新消息/增高在
        // 本次测量内从底边向上布局，无需任何 scrollToItem 追赶（正序布局首跳会被未测量
        // 条目回退到估算位置，实测停 idx22 且高度收敛期持续漂移，反向布局从根上取消该问题）。
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().testTag("ar-message-stream"),
            reverseLayout = true,
            verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.Top),
        ) {
            // 固定锚点不随最后一条消息 key 变化，否则追加消息会离开底部
            item(key = "ar_bottom_anchor") {
                ArStreamColumn { Spacer(Modifier.height(12.dp)) }
            }
            if (showWorking) {
                item(key = "$sessionId-working-indicator") {
                    ArStreamColumn {
                        ArWorkingIndicator(compacting = isCompacting)
                    }
                }
            }
            items(
                timeline.asReversed(),
                key = { "${sessionId.orEmpty()}:${it.key}" },
            ) { reversedItem ->
                ArStreamColumn {
                    ArTimelineRow(
                        reversedItem, interactions, onInteraction, showTurnDiff, rollbackTargetId, onBeginRollback,
                        runningAgentIds, reversedItem.key == activeProcessKey,
                        sessionWorking = sessionWorking,
                    )
                }
            }
        }
        if (skeletonVisible) {
            ArSkeletonList()
        }
    }
}

/**
 * 滚动热区与消息内容列分离：LazyColumn 占满中间层全宽（滚轮在列两侧留白也生效），
 * 每个 item 的内容经本包装收敛到原 arConversationColumnWidth 的居中列——
 * 即 widthIn(max = ChatMaxWidth) + 左右 SpacingXl 留白，视觉宽度与横向留白前后等价。
 * 判据：滚动容器宽 = 中间层全宽；内容列（ar-stream-column）宽 ≤ ChatMaxWidth - 2*SpacingXl 且居中。
 */
@Composable
private fun ArStreamColumn(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        Box(
            modifier = Modifier
                .widthIn(max = ArDimens.ChatMaxWidth)
                .fillMaxWidth()
                .padding(horizontal = ArDimens.SpacingXl),
        ) {
            Box(Modifier.fillMaxWidth().testTag("ar-stream-column")) { content() }
        }
    }
}

@Composable
private fun ArTimelineRow(
    item: ArTimelineItem,
    interactions: ArInteractionUiState,
    onInteraction: (ArWorkspaceIntent) -> Unit,
    showTurnDiff: Boolean,
    rollbackTargetId: String?,
    onBeginRollback: ((String) -> Unit)?,
    runningAgentIds: Set<String>,
    isActiveProcess: Boolean = false,
    sessionWorking: Boolean = false,
) {
    when (item) {
        is ArTimelineItem.Message ->
            ArMessageRow(
                item.message, interactions, onInteraction, showTurnDiff, rollbackTargetId, onBeginRollback,
                runningAgentIds, sessionWorking,
            )
        is ArTimelineItem.Tools -> {
            val colors = LocalArColors.current
            var expanded by rememberSaveable { mutableStateOf(false) }
            // 组里还有没跑完的调用（且会话仍在工作）→ 与工具行同规则：标题扫光，跑完即静止。
            val active = sessionWorking && item.messages.any { msg ->
                val state = msg.toolCall?.state
                state is ToolCallState.Running || state is ToolCallState.Pending
            }
            ArAccordionRow(
                title = stringResource(Res.string.arui_timeline_tool_count, item.messages.size),
                isExpanded = expanded,
                onToggle = { expanded = !expanded },
                headPadding = 4.dp,
                bodyPadding = 6.dp,
                borderless = true,
                titleFontSize = ArType.Body,
                titleSweep = active,
                titleColor = if (expanded) null else colors.textMuted,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    item.messages.forEach { msg ->
                        key(msg.id) {
                            ArMessageRow(
                                msg, interactions, onInteraction, showTurnDiff,
                                runningAgentIds = runningAgentIds,
                                sessionWorking = sessionWorking,
                            )
                        }
                    }
                }
            }
        }
        is ArTimelineItem.Process -> {
            val colors = LocalArColors.current
            var expanded by rememberSaveable { mutableStateOf(false) }
            ArAccordionRow(
                title = stringResource(
                    if (isActiveProcess) Res.string.worktrace_summary_active else Res.string.worktrace_summary_title,
                ),
                isExpanded = expanded,
                onToggle = { expanded = !expanded },
                headPadding = 4.dp,
                bodyPadding = 6.dp,
                borderless = true,
                titleFontSize = ArType.Body,
                titleSweep = isActiveProcess,
                titleColor = if (expanded) null else colors.textMuted,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    item.items.forEach { child ->
                        key(child.key) {
                            ArTimelineRow(
                                child, interactions, onInteraction, showTurnDiff, rollbackTargetId, onBeginRollback,
                                runningAgentIds, sessionWorking = sessionWorking,
                            )
                        }
                    }
                }
            }
        }
        is ArTimelineItem.Artifacts -> ArTurnArtifactsGroup(
            artifacts = item.artifacts,
            onOpenKanban = { onInteraction(ArWorkspaceIntent.OpenRequirementDetail(it)) },
            onOpenPlan = { onInteraction(ArWorkspaceIntent.OpenPlanDetail(it.projectId, it.planId)) },
            onOpenDocument = { onInteraction(ArWorkspaceIntent.OpenDocument(it)) },
        )
    }
}

@Composable
private fun ArMessageRow(
    msg: ArMessageItem,
    interactions: ArInteractionUiState,
    onInteraction: (ArWorkspaceIntent) -> Unit,
    showTurnDiff: Boolean,
    rollbackTargetId: String? = null,
    onBeginRollback: ((String) -> Unit)? = null,
    runningAgentIds: Set<String> = emptySet(),
    sessionWorking: Boolean = false,
) {
    val toolCall = msg.toolCall
    val artifact = msg.artifact
    val document = msg.document
    when (val card = msg.interaction) {
        is ArConversationInteraction.Question -> ArQuestionCard(
            request = card.request, answers = card.answers, declined = card.declined,
            declineReason = card.declineReason,
            submitting = card.key in interactions.submitting, failed = card.key in interactions.failed,
            expired = card.key in interactions.expired,
            failureReason = interactions.failureReasons[card.key],
            onSubmit = { onInteraction(ArWorkspaceIntent.AnswerQuestion(card.key, it)) },
            onDecline = { reason -> onInteraction(ArWorkspaceIntent.DeclineQuestion(card.key, reason)) },
        )
        is ArConversationInteraction.Plan -> ArPlanApprovalCard(
            request = card.request, submitting = card.key in interactions.submitting, failed = card.key in interactions.failed,
            onView = { onInteraction(ArWorkspaceIntent.OpenPlanDocument(card.request)) },
            onDecision = { onInteraction(ArWorkspaceIntent.DecidePlan(card.key, it)) },
        )
        is ArConversationInteraction.PlanVoid -> ArPlanVoidCard(
            planId = card.request.planId,
            title = card.request.title,
            reason = card.request.reason,
            version = card.request.version,
            outcome = card.outcome,
            submitting = card.key in interactions.submitting,
            failed = card.key in interactions.failed,
            failureReason = interactions.failureReasons[card.key],
            onView = { onInteraction(ArWorkspaceIntent.OpenPlanDetail(projectId = "", planId = card.request.planId)) },
            onDecision = { onInteraction(ArWorkspaceIntent.DecidePlanVoid(card.key, it)) },
        )
        is ArConversationInteraction.Execution -> ArExecutionApprovalCard(
            request = card.request,
            decision = card.decision,
            submitting = card.key in interactions.submitting,
            failed = card.key in interactions.failed,
            onDecision = { onInteraction(ArWorkspaceIntent.DecideExecution(card.key, it)) },
        )
        null -> when (val event = msg.subagentEvent) {
            is ArSubagentEvent.Dispatched -> ArSubagentDispatchCard(
                agents = event.agents,
                runningAgentIds = runningAgentIds,
                onOpenAgent = { onInteraction(ArWorkspaceIntent.OpenSubagentPanel(it)) },
            )
            is ArSubagentEvent.Reported -> ArSubagentReportCard(event.agent, onOpenAgent = { onInteraction(ArWorkspaceIntent.OpenSubagentPanel(event.agent.id)) })
            null -> when {
                msg.isUser -> ArUserBubble(
                    msg = msg,
                    isRollbackTarget = msg.id == rollbackTargetId,
                    onBeginRollback = onBeginRollback?.let { begin -> { begin(msg.id) } },
                )
                toolCall != null -> ArWithTurnDiff(msg, showTurnDiff, onInteraction) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (msg.content.isNotBlank()) ArAssistantBubble(msg)
                        ArTimelineToolRow(toolCall, sessionWorking)
                    }
                }
                artifact != null -> ArWithTurnDiff(msg, showTurnDiff, onInteraction) {
                    ArArtifactCard(
                        artifact = artifact,
                        isStreaming = msg.isStreaming,
                        onClick = { onInteraction(ArWorkspaceIntent.OpenArtifact(artifact)) },
                    )
                }
                document != null -> ArWithTurnDiff(msg, showTurnDiff, onInteraction) {
                    ArDocumentCard(
                        document = document,
                        streaming = msg.isStreaming,
                        onClick = { onInteraction(ArWorkspaceIntent.OpenDocument(document)) },
                    )
                }
                msg.isReasoning -> ArReasoningRow(msg)
                else -> ArWithTurnDiff(msg, showTurnDiff, onInteraction) {
                    ArAssistantBubble(msg)
                }
            }
        }
    }
}

/**
 * 消息内容 + 本轮 Diff 卡。Diff 摘要可能挂在正文、文档卡或工具行所在的最后一个条目上，
 * 所以不能只写在纯正文气泡分支里——否则交付消息以文档/工具结尾时 Diff 卡会整张丢失。
 */
@Composable
private fun ArWithTurnDiff(
    msg: ArMessageItem,
    showTurnDiff: Boolean,
    onInteraction: (ArWorkspaceIntent) -> Unit,
    content: @Composable () -> Unit,
) {
    val turnSummary = msg.turnDiffSummary
    if (!showTurnDiff || turnSummary == null || turnSummary.files.isEmpty()) {
        content()
        return
    }
    var diffExpanded by rememberSaveable(msg.id) { mutableStateOf(false) }
    val changedPaths = remember(turnSummary.files) { turnSummary.files.map { it.path } }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        content()
        ArTurnDiffCard(
            summary = turnSummary,
            isExpanded = diffExpanded,
            onToggle = { diffExpanded = !diffExpanded },
            onReviewAll = { onInteraction(ArWorkspaceIntent.OpenDockDiff(changedPaths, msg.messageId)) },
            onFileClick = { path ->
                onInteraction(ArWorkspaceIntent.OpenDockDiff(changedPaths, msg.messageId, selectedPath = path))
            },
        )
    }
}
