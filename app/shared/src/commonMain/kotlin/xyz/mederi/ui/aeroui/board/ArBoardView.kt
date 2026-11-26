package xyz.mederi.ui.aeroui.board

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.MessageSquare
import compose.icons.feathericons.Plus
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_board_add_requirement
import mederi.app.shared.generated.resources.ar_board_back_to_chat
import mederi.app.shared.generated.resources.ar_board_companion_chat
import mederi.app.shared.generated.resources.ar_board_companion_placeholder
import mederi.app.shared.generated.resources.ar_board_eyebrow
import mederi.app.shared.generated.resources.ar_board_title
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.ArTimelineItem
import xyz.mederi.ui.aeroui.components.ArMessageStreamList
import xyz.mederi.ui.aeroui.interaction.ArInteractionUiState
import xyz.mederi.ui.aeroui.interaction.ArConversationRun
import xyz.mederi.ui.aeroui.workspace.ArConversationRunFeedback
import xyz.mederi.ui.aeroui.workspace.ArSendStopButton
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.ArRequirementItem
import xyz.mederi.ui.aeroui.ArRequirementStatus
import xyz.mederi.ui.aeroui.ArWorkspaceItem
import xyz.mederi.ui.aeroui.components.ArBadge
import xyz.mederi.ui.aeroui.components.ArButton
import xyz.mederi.ui.aeroui.components.ArButtonVariant
import xyz.mederi.ui.aeroui.components.ArRequirementStatusDot
import xyz.mederi.ui.aeroui.components.ArSurface
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors

/**
 * Aero UI 四列需求看板视图（完全对齐 mederi.html 原型 boardArea）
 */
@Composable
fun ArBoardView(
    workspace: ArWorkspaceItem,
    requirements: List<ArRequirementItem>,
    timeline: List<ArTimelineItem>,
    sessionId: String?,
    interactions: ArInteractionUiState,
    run: ArConversationRun = ArConversationRun(),
    onInteraction: (ArWorkspaceIntent) -> Unit,
    onBackToChat: () -> Unit,
    onAddRequirement: () -> Unit,
    onStatusChange: (ArRequirementItem, ArRequirementStatus) -> Unit,
    onOpenRequirementDetail: (ArRequirementItem) -> Unit,
    onSendCompanionMessage: (String) -> Unit,
    modifier: Modifier = Modifier,
    containerColor: Color = Color.Transparent
) {
    val colors = LocalArColors.current
    var companionChatInput by remember { mutableStateOf("") }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(containerColor)
    ) {
        Row(modifier = Modifier.fillMaxSize()) {
            // 看板主区域
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .padding(20.dp)
            ) {
                // 看板顶栏 Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = stringResource(Res.string.ar_board_eyebrow, workspace.name),
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textMuted,
                            letterSpacing = 0.5.sp
                        )
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = stringResource(Res.string.ar_board_title),
                            fontSize = 20.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary,
                            letterSpacing = (-0.4).sp
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ArButton(
                            text = stringResource(Res.string.ar_board_back_to_chat),
                            variant = ArButtonVariant.OUTLINE,
                            leadingIcon = FeatherIcons.MessageSquare,
                            onClick = onBackToChat
                        )
                        ArButton(
                            text = stringResource(Res.string.ar_board_add_requirement),
                            variant = ArButtonVariant.PRIMARY,
                            leadingIcon = FeatherIcons.Plus,
                            onClick = onAddRequirement
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                // 四泳道并排
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    ArRequirementStatus.values().forEach { status ->
                        BoardColumn(
                            status = status,
                            requirements = requirements.filter { it.status == status },
                            onCardClick = onOpenRequirementDetail,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // 看板右侧伴随对话 (board-chat) —— 独立 Box 容器隔离样式与内边距
            Box(
                modifier = Modifier
                    .width(300.dp)
                    .fillMaxHeight()
                    .padding(14.dp)
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(Res.string.ar_board_companion_chat),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                ArMessageStreamList(
                    timeline = timeline,
                    listState = rememberLazyListState(),
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    interactions = interactions,
                    onInteraction = onInteraction,
                    sessionId = sessionId,
                )

                Spacer(modifier = Modifier.height(10.dp))

                ArConversationRunFeedback(sessionId, run, onInteraction)

                // 底部伴随输入框
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(colors.bgInput)
                        .border(1.dp, colors.borderStrong, RoundedCornerShape(10.dp))
                        .padding(8.dp)
                ) {
                    Column {
                        BasicTextField(
                            value = companionChatInput,
                            onValueChange = { companionChatInput = it },
                            textStyle = TextStyle(
                                color = colors.textPrimary,
                                fontSize = 11.5.sp,
                                lineHeight = 16.sp
                            ),
                            cursorBrush = SolidColor(colors.accent),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp),
                            decorationBox = { inner ->
                                if (companionChatInput.isEmpty()) {
                                    Text(stringResource(Res.string.ar_board_companion_placeholder), fontSize = 11.5.sp, color = colors.textMuted)
                                }
                                inner()
                            }
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            ArSendStopButton(
                                hasContent = companionChatInput.isNotBlank(),
                                isRunning = run.isRunning,
                                onSend = {
                                    onSendCompanionMessage(companionChatInput)
                                    companionChatInput = ""
                                },
                                onStop = { sessionId?.let { onInteraction(ArWorkspaceIntent.StopConversation(it)) } },
                                size = 26.dp,
                            )
                        }
                    }
                }
            }
            }
        }
    }
}

@Composable
private fun BoardColumn(
    status: ArRequirementStatus,
    requirements: List<ArRequirementItem>,
    onCardClick: (ArRequirementItem) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalArColors.current

    ArSurface(
        modifier = modifier.fillMaxHeight(),
        shape = RoundedCornerShape(12.dp),
        color = colors.bgSubtle,
        borderColor = colors.borderSubtle,
        borderWidth = ArDimens.BorderThin
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(10.dp)
        ) {
        // 列标题
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ArRequirementStatusDot(status = status)
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = status.label,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary
                )
            }
            Text(
                text = "${requirements.size}",
                fontSize = 10.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.textMuted
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        // 卡片垂直滚动列表
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(requirements, key = { it.id }) { req ->
                ArSurface(
                    modifier = Modifier.fillMaxWidth(),
                    color = colors.bgSurfaceStrong,
                    borderColor = colors.borderSubtle,
                    borderWidth = ArDimens.BorderThin,
                    onClick = { onCardClick(req) }
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp)
                    ) {
                        ArBadge(text = req.category)
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = req.title,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.textPrimary,
                            lineHeight = 16.sp
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = req.sessionTitle,
                            fontSize = 9.5.sp,
                            color = colors.textMuted
                        )
                    }
                }
            }
        }
        }
    }
}
