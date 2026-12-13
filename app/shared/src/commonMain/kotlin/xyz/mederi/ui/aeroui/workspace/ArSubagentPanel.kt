package xyz.mederi.ui.aeroui.workspace

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.X
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_common_close
import mederi.app.shared.generated.resources.subagentui_status_completed
import mederi.app.shared.generated.resources.subagentui_status_error
import mederi.app.shared.generated.resources.subagentui_status_running
import mederi.app.shared.generated.resources.subagentui_status_stopped
import mederi.app.shared.generated.resources.subagentui_stop_task
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.components.ArButton
import xyz.mederi.ui.aeroui.components.ArButtonVariant
import xyz.mederi.ui.aeroui.components.ArCompactConfirmModal
import xyz.mederi.ui.aeroui.components.ArIconButton
import xyz.mederi.ui.aeroui.components.ArMessageStreamList
import xyz.mederi.ui.aeroui.components.arSubagentRoleLabel
import xyz.mederi.ui.aeroui.interaction.ArInteractionUiState
import xyz.mederi.ui.aeroui.mvi.ArSubagentPanel
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors
import xyz.mederi.ui.aeroui.tools.ArDrawerSide
import xyz.mederi.ui.aeroui.tools.ArResizableDrawer

/**
 * 子代理详情面板：全屏遮罩 + 右缘可拖拽抽屉（容器 [ArResizableDrawer]，结构同 [xyz.mederi.ui.aeroui.board.ArTaskDrawer]），
 * 头部展示角色 / 模型 / 状态与停止入口，内容区**原样复用**主对话渲染器
 * [ArMessageStreamList]（不 fork 消息行渲染）。
 *
 * 只读视图：interactions 传空实例、onInteraction 空 lambda、onBeginRollback = null、
 * showTurnDiff = false——子代理不能提问 / 审批 / 回滚。停止经既有全局确认弹窗
 * [ArCompactConfirmModal] 二次确认后再回调 [onStop]（宿主映射为 CancelAgentJob 意图）。
 *
 * @param panel ST2 数据切片（完整 SubagentState + 投影时间线）；null = 收起（不渲染）。
 */
@Composable
fun ArSubagentPanel(
    panel: ArSubagentPanel?,
    onClose: () -> Unit,
    onStop: (String) -> Unit,
    reducedMotion: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val colors = LocalArColors.current

    if (panel == null) return
    val subagent = panel.subagent
    val isRunning = subagent.status.equals("RUNNING", ignoreCase = true)

    // 停止确认随目标切换复位；面板转终态（非 RUNNING）时同步收起确认弹窗
    var showStopConfirm by remember(panel.agentId) { mutableStateOf(false) }
    LaunchedEffect(isRunning) {
        if (!isRunning) showStopConfirm = false
    }

    val statusUpper = subagent.status.uppercase()
    val statusLabel = when (statusUpper) {
        "RUNNING" -> stringResource(Res.string.subagentui_status_running)
        "COMPLETED" -> stringResource(Res.string.subagentui_status_completed)
        "ERROR" -> stringResource(Res.string.subagentui_status_error)
        "STOPPED" -> stringResource(Res.string.subagentui_status_stopped)
        else -> subagent.status
    }
    val statusColor = when (statusUpper) {
        "RUNNING" -> colors.accentStrong
        "ERROR" -> colors.red
        else -> colors.textSecondary
    }
    val roleLabel = arSubagentRoleLabel(subagent.role)
    val modelLabel = buildString {
        append(subagent.modelName.ifBlank { subagent.modelId })
        if (!subagent.reasoningLevel.isNullOrBlank()) append(" (${subagent.reasoningLevel})")
    }

    Box(modifier = modifier.fillMaxSize()) {
        ArResizableDrawer(
            visible = true,
            onClose = onClose,
            side = ArDrawerSide.END,
            initialWidth = ArDimens.TaskDrawerWidth,
            widthKey = "ar-subagent-panel",
            reducedMotion = reducedMotion,
            scrim = true,
            modifier = Modifier.fillMaxSize(),
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // 头部：角色 + 状态 / 模型行，右侧停止（仅运行中）+ 关闭
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = roleLabel,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.textPrimary
                            )
                            Text(
                                text = statusLabel,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = statusColor
                            )
                        }
                        if (modelLabel.isNotBlank()) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = modelLabel,
                                fontSize = 11.sp,
                                color = colors.textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    if (isRunning) {
                        ArButton(
                            text = stringResource(Res.string.subagentui_stop_task),
                            variant = ArButtonVariant.OUTLINE,
                            onClick = { showStopConfirm = true },
                            modifier = Modifier.testTag("ar-subagent-panel-stop")
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    ArIconButton(
                        icon = FeatherIcons.X,
                        onClick = onClose,
                        contentDescription = stringResource(Res.string.ar_common_close),
                        size = 26.dp,
                        modifier = Modifier.testTag("ar-subagent-panel-close")
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                // 状态提示行（限流重试等过程态文案，头部下小字展示）
                subagent.statusHint?.takeIf { it.isNotBlank() }?.let { hint ->
                    Text(
                        text = hint,
                        fontSize = 11.sp,
                        color = colors.textSecondary,
                        lineHeight = 16.sp
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                }

                // 错误条（终态失败简报：红字 + 浅红底）
                subagent.errorMessage?.takeIf { it.isNotBlank() }?.let { error ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(ArDimens.RadiusSm))
                            .background(colors.redTint)
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = error,
                            fontSize = 11.5.sp,
                            color = colors.red,
                            lineHeight = 16.sp
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                }

                HorizontalDivider(thickness = ArDimens.BorderThin, color = colors.borderSubtle)
                Spacer(modifier = Modifier.height(12.dp))

                // 内容区：主对话渲染器原样复用，只读接线（空 interactions + 空回调 + 无回滚）
                ArMessageStreamList(
                    timeline = panel.timeline,
                    listState = remember(panel.agentId) { LazyListState() },
                    interactions = ArInteractionUiState(),
                    onInteraction = {},
                    sessionId = panel.agentId,
                    showTurnDiff = false,
                    rollbackTargetId = null,
                    onBeginRollback = null,
                    isWorking = isRunning,
                    reducedMotion = reducedMotion,
                    isTimelineLoaded = true,
                    modifier = Modifier.fillMaxWidth().weight(1f)
                )
            }
        }

        // 停止二次确认（沿用 ArCompactConfirmModal 自带文案，不新增字符串资源）
        ArCompactConfirmModal(
            isOpen = showStopConfirm,
            onConfirm = {
                onStop(panel.agentId)
                showStopConfirm = false
            },
            onClose = { showStopConfirm = false }
        )
    }
}
