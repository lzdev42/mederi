package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.arui_timeline_tool_count
import mederi.app.shared.generated.resources.worktrace_summary_title
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.ArMessageItem
import xyz.mederi.ui.aeroui.ArSubagentEvent
import xyz.mederi.ui.aeroui.ArTimelineItem
import xyz.mederi.ui.aeroui.interaction.ArConversationInteraction
import xyz.mederi.ui.aeroui.interaction.ArInteractionUiState
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent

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
 * [isWorking] / [isCompacting] / [reducedMotion]：流尾挂两态标签 [ArWorkingIndicator]——
 * 压缩态（[isCompacting]）直接显示「正在压缩上下文...」并覆盖等待态；否则 AI 等待首个输出且
 * 流尾无可见输出时显示「工作中...」扫光 / 静态文本，出现流式输出即自动收起。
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
    reducedMotion: Boolean = false,
    isTimelineLoaded: Boolean = true,
) {
    val showWorking = isCompacting || shouldShowArWorkingIndicator(timeline, isWorking)
    // 骨架可见性：数据到达前保持盖住（切会话自动重置）；反向布局下数据到达即天然贴底，直接撤
    var skeletonVisible by remember(sessionId) { mutableStateOf(!isTimelineLoaded) }
    if (isTimelineLoaded) skeletonVisible = false
    Box(modifier = modifier) {
        // 底部锚定的消息视口（老 UI ChatScrollLayout 同款模式）：reverseLayout + 固定 key 底锚。
        // 领域列表仍按时间正序传入，仅在布局层反向投影——首开天然在底、新消息/增高在
        // 本次测量内从底边向上布局，无需任何 scrollToItem 追赶（正序布局首跳会被未测量
        // 条目回退到估算位置，实测停 idx22 且高度收敛期持续漂移，反向布局从根上取消该问题）。
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            reverseLayout = true,
            verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.Top),
        ) {
            // 固定锚点不随最后一条消息 key 变化，否则追加消息会离开底部
            item(key = "ar_bottom_anchor") { Spacer(Modifier.height(12.dp)) }
            if (showWorking) {
                item(key = "$sessionId-working-indicator") {
                    ArWorkingIndicator(reducedMotion = reducedMotion, compacting = isCompacting)
                }
            }
            items(
                timeline.asReversed(),
                key = { "${sessionId.orEmpty()}:${it.key}" },
            ) { reversedItem ->
                ArTimelineRow(reversedItem, interactions, onInteraction, showTurnDiff, rollbackTargetId, onBeginRollback)
            }
        }
        if (skeletonVisible) {
            ArSkeletonList(reducedMotion = reducedMotion)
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
) {
    when (item) {
        is ArTimelineItem.Message ->
            ArMessageRow(item.message, interactions, onInteraction, showTurnDiff, rollbackTargetId, onBeginRollback)
        is ArTimelineItem.Tools -> {
            var expanded by rememberSaveable { mutableStateOf(false) }
            ArAccordionRow(
                title = stringResource(Res.string.arui_timeline_tool_count, item.messages.size),
                isExpanded = expanded,
                onToggle = { expanded = !expanded },
                headPadding = 4.dp,
                bodyPadding = 6.dp,
                borderless = true,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    item.messages.forEach { msg ->
                        key(msg.id) { ArMessageRow(msg, interactions, onInteraction, showTurnDiff) }
                    }
                }
            }
        }
        is ArTimelineItem.Process -> {
            var expanded by rememberSaveable { mutableStateOf(false) }
            ArAccordionRow(
                title = stringResource(Res.string.worktrace_summary_title),
                isExpanded = expanded,
                onToggle = { expanded = !expanded },
                headPadding = 4.dp,
                bodyPadding = 6.dp,
                borderless = true,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item.items.forEach { child ->
                        key(child.key) {
                            ArTimelineRow(child, interactions, onInteraction, showTurnDiff, rollbackTargetId, onBeginRollback)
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
) {
    val toolCall = msg.toolCall
    val artifact = msg.artifact
    val document = msg.document
    when (val card = msg.interaction) {
        is ArConversationInteraction.Question -> ArQuestionCard(
            request = card.request, answers = card.answers, declined = card.declined,
            submitting = card.key in interactions.submitting, failed = card.key in interactions.failed,
            expired = card.key in interactions.expired,
            failureReason = interactions.failureReasons[card.key],
            onSubmit = { onInteraction(ArWorkspaceIntent.AnswerQuestion(card.key, it)) },
            onDecline = { onInteraction(ArWorkspaceIntent.AnswerQuestion(card.key, emptyList())) },
        )
        is ArConversationInteraction.Plan -> ArPlanApprovalCard(
            request = card.request, submitting = card.key in interactions.submitting, failed = card.key in interactions.failed,
            onView = { onInteraction(ArWorkspaceIntent.OpenPlanDocument(card.request)) },
            onDecision = { onInteraction(ArWorkspaceIntent.DecidePlan(card.key, it)) },
        )
        is ArConversationInteraction.Execution -> ArExecutionApprovalCard(
            request = card.request,
            decision = card.decision,
            submitting = card.key in interactions.submitting,
            failed = card.key in interactions.failed,
            onDecision = { onInteraction(ArWorkspaceIntent.DecideExecution(card.key, it)) },
        )
        null -> when (val event = msg.subagentEvent) {
            is ArSubagentEvent.Dispatched -> ArSubagentDispatchCard(event.agents, onOpenAgent = { onInteraction(ArWorkspaceIntent.OpenSubagentPanel(it)) })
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
                        ArTimelineToolRow(toolCall)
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
