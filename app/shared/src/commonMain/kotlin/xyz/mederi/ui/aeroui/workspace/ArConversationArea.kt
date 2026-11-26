package xyz.mederi.ui.aeroui.workspace

import xyz.mederi.ui.aeroui.interaction.ArInteractionUiState
import xyz.mederi.ui.aeroui.interaction.ArConversationRun
import xyz.mederi.ui.aeroui.interaction.ArInteractionKey
import xyz.mederi.ui.aeroui.interaction.ArRollbackDraft
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import xyz.mederi.core.contract.dto.FileAttachment
import xyz.mederi.core.contract.models.ApiKeyOption
import xyz.mederi.core.contract.models.ModelOption
import xyz.mederi.ui.aeroui.ArSkillItem
import xyz.mederi.ui.aeroui.ArTimelineItem
import xyz.mederi.ui.aeroui.ArSessionItem
import xyz.mederi.ui.aeroui.ArWorkspaceItem
import xyz.mederi.ui.aeroui.components.ArMessageStreamList
import xyz.mederi.ui.aeroui.components.ArConversationFeedbackBar
import xyz.mederi.ui.aeroui.components.ArReasoningOptionKeys
import xyz.mederi.ui.aeroui.theme.ArDimens

/**
 * Aero UI 中间对话工作流区域（完全对齐 mederi.html 原型 conversation）
 */
@Composable
fun ArConversationArea(
    workspace: ArWorkspaceItem,
    session: ArSessionItem?,
    timeline: List<ArTimelineItem>,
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
    onSelectBranch: (String) -> Unit,
    onSelectSandbox: (String) -> Unit,
    onSelectApproval: (String) -> Unit,
    onSelectModel: (String) -> Unit,
    onSelectReasoning: (String) -> Unit,
    isAssistantMode: Boolean = false,
    modifier: Modifier = Modifier,
    draftText: String? = null,
    onDraftChange: ((String) -> Unit)? = null,
    models: List<ModelOption> = emptyList(),
    reasoningOptions: List<String> = ArReasoningOptionKeys,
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
    reducedMotion: Boolean = false,
) {
    var localInputText by rememberSaveable { mutableStateOf("") }
    val activeInputText = draftText ?: localInputText
    val setInputText: (String) -> Unit = { text ->
        if (onDraftChange != null) onDraftChange(text) else localInputText = text
    }
    val rollbackKey = session?.id?.let { sessionId ->
        rollbackDraft?.let { ArInteractionKey(sessionId, it.targetMessageId) }
    }
    val listState = rememberLazyListState()

    Box(modifier = modifier.fillMaxHeight()) {
        Column(modifier = Modifier.fillMaxSize()) {
        // 消息滚动列表 (chat-scroll)
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentAlignment = Alignment.TopCenter
        ) {
            ArMessageStreamList(
                timeline = timeline,
                interactions = interactions,
                onInteraction = onInteraction,
                listState = listState,
                sessionId = session?.id,
                showTurnDiff = !isAssistantMode,
                rollbackTargetId = rollbackDraft?.targetMessageId,
                onBeginRollback = if (session != null && !run.isRunning && rollbackDraft == null) {
                    { messageId -> onInteraction(ArWorkspaceIntent.BeginRollback(ArInteractionKey(session.id, messageId))) }
                } else null,
                modifier = Modifier
                    .fillMaxHeight()
                    .arConversationColumnWidth()
                    .padding(vertical = 14.dp)
            )
        }

        // 底部固定输入区与上下文提示 (chat-bottom)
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
                ArConversationRunFeedback(session?.id, run, onInteraction)
                ArChatComposer(
                    workspace = workspace,
                    currentBranch = currentBranch,
                    currentSandbox = currentSandbox,
                    currentPlanApproval = currentPlanApproval,
                    currentModel = currentModel,
                    currentReasoning = currentReasoning,
                    value = rollbackDraft?.text ?: activeInputText,
                    onValueChange = { text ->
                        if (rollbackKey == null) setInputText(text)
                        else onInteraction(ArWorkspaceIntent.EditRollbackDraft(rollbackKey, text))
                    },
                    onSend = {
                        if (rollbackKey != null) {
                            onInteraction(ArWorkspaceIntent.SubmitRollback(rollbackKey))
                        } else if (activeInputText.isNotBlank() || attachments.isNotEmpty()) {
                            onSendMessage(activeInputText)
                            setInputText("")
                        }
                    },
                    onWorkspaceChipClick = onWorkspaceChipClick,
                    onSelectBranch = onSelectBranch,
                    onSelectSandbox = onSelectSandbox,
                    onSelectApproval = onSelectApproval,
                    onSelectModel = onSelectModel,
                    onSelectReasoning = onSelectReasoning,
                    isRunning = run.isRunning,
                    onStop = { session?.id?.let { onInteraction(ArWorkspaceIntent.StopConversation(it)) } },
                    rollbackDraft = rollbackDraft,
                    onCancelRollback = { rollbackKey?.let { onInteraction(ArWorkspaceIntent.CancelRollback(it)) } },
                    isAssistantMode = isAssistantMode,
                    models = models,
                    reasoningOptions = reasoningOptions,
                    apiKeys = apiKeys,
                    currentApiKeyId = currentApiKeyId,
                    currentApiKeyLabel = currentApiKeyLabel,
                    onSelectApiKey = onSelectApiKey,
                    attachments = attachments,
                    availableFiles = availableFiles,
                    skills = skills,
                    onAddAttachment = onAddAttachment,
                    onRemoveAttachment = onRemoveAttachment,
                    onInsertSkill = onInsertSkill,
                    reducedMotion = reducedMotion,
                )
            }
        }
        }
    }
}

internal fun Modifier.arConversationColumnWidth(): Modifier =
    widthIn(max = ArDimens.ChatMaxWidth).fillMaxWidth().padding(horizontal = ArDimens.SpacingXl)
