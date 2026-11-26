package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
 * 工作台、助理会话与看板使用同一套时间线渲染。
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
) {
    val lastItemKey = timeline.lastOrNull()?.key
    var lastScrolledKey by rememberSaveable(sessionId) { mutableStateOf<String?>(null) }
    LaunchedEffect(sessionId, lastItemKey) {
        if (lastItemKey != null && lastItemKey != lastScrolledKey) {
            listState.animateScrollToItem(timeline.lastIndex)
            lastScrolledKey = lastItemKey
        }
    }
    LazyColumn(
        state = listState,
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        items(timeline, key = { "${sessionId.orEmpty()}:${it.key}" }) { item ->
            ArTimelineRow(item, interactions, onInteraction, showTurnDiff, rollbackTargetId, onBeginRollback)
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
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    item.items.forEach { child ->
                        key(child.key) {
                            ArTimelineRow(child, interactions, onInteraction, showTurnDiff, rollbackTargetId, onBeginRollback)
                        }
                    }
                }
            }
        }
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
    when (val card = msg.interaction) {
        is ArConversationInteraction.Question -> ArQuestionCard(
            request = card.request, answers = card.answers, declined = card.declined,
            submitting = card.key in interactions.submitting, failed = card.key in interactions.failed,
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
            is ArSubagentEvent.Dispatched -> ArSubagentDispatchCard(event.agents)
            is ArSubagentEvent.Reported -> ArSubagentReportCard(event.agent)
            null -> when {
                msg.isUser -> ArUserBubble(
                    msg = msg,
                    isRollbackTarget = msg.id == rollbackTargetId,
                    onBeginRollback = onBeginRollback?.let { begin -> { begin(msg.id) } },
                )
                toolCall != null -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (msg.content.isNotBlank()) ArAssistantBubble(msg)
                    ArTimelineToolRow(toolCall)
                }
                else -> {
                    val turnSummary = msg.turnDiffSummary
                    if (showTurnDiff && turnSummary != null && turnSummary.files.isNotEmpty()) {
                        var diffExpanded by rememberSaveable(msg.id) { mutableStateOf(false) }
                        val changedPaths = remember(turnSummary.files) { turnSummary.files.map { it.path } }
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            ArAssistantBubble(msg)
                            ArTurnDiffCard(
                                summary = turnSummary,
                                isExpanded = diffExpanded,
                                onToggle = { diffExpanded = !diffExpanded },
                                onReviewAll = { onInteraction(ArWorkspaceIntent.OpenDockDiff(changedPaths)) },
                                onFileClick = { path ->
                                    onInteraction(ArWorkspaceIntent.OpenDockDiff(changedPaths, selectedPath = path))
                                },
                            )
                        }
                    } else {
                        ArAssistantBubble(msg)
                    }
                }
            }
        }
    }
}
