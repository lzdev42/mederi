package xyz.mederi.ui.aeroui.board

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.MessageSquare
import compose.icons.feathericons.Plus
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_board_add_requirement
import mederi.app.shared.generated.resources.ar_board_back_to_chat
import mederi.app.shared.generated.resources.ar_board_eyebrow
import mederi.app.shared.generated.resources.ar_board_review_approved
import mederi.app.shared.generated.resources.ar_board_review_pending
import mederi.app.shared.generated.resources.ar_board_review_rejected
import mederi.app.shared.generated.resources.ar_board_title
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.ArRequirementItem
import xyz.mederi.ui.aeroui.ArRequirementStatus
import xyz.mederi.ui.aeroui.ArRequirementType
import xyz.mederi.ui.aeroui.ArWorkspaceItem
import xyz.mederi.ui.aeroui.components.ArBadge
import xyz.mederi.ui.aeroui.components.ArButton
import xyz.mederi.ui.aeroui.components.ArButtonVariant
import xyz.mederi.ui.aeroui.components.ArRequirementStatusDot
import xyz.mederi.ui.aeroui.components.ArSurface
import xyz.mederi.ui.aeroui.components.localizedLabel
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors

/**
 * Aero UI 三列需求看板（待处理 / 处理中 / 已完成）。
 * 具体状态降为卡片右上角徽章，归列只走 [columnOf]。
 */
@Composable
fun ArBoardView(
    workspace: ArWorkspaceItem,
    requirements: List<ArRequirementItem>,
    onBackToChat: () -> Unit,
    onAddRequirement: () -> Unit,
    onOpenRequirementDetail: (ArRequirementItem) -> Unit,
    modifier: Modifier = Modifier,
    containerColor: Color = Color.Transparent
) {
    val colors = LocalArColors.current

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(containerColor)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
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

            // 三列沿用固定列宽与横向滚动：窄窗口/小屏仍可左右滑，改动仅限泳道数量与归列口径
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                ArBoardColumn.entries.forEach { column ->
                    BoardColumn(
                        column = column,
                        // 不打乱传入顺序：沿用现有排序逻辑（列表自身顺序即列内顺序）
                        requirements = requirements.filter { columnOf(it.status) == column },
                        onCardClick = onOpenRequirementDetail,
                        modifier = Modifier.width(ArDimens.BoardColumnWidth)
                    )
                }
            }
        }
    }
}

@Composable
private fun BoardColumn(
    column: ArBoardColumn,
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
                // 列色借用该列的代表状态圆点，仅作视觉标识，不代表列内卡片状态
                ArRequirementStatusDot(
                    status = when (column) {
                        ArBoardColumn.TODO -> ArRequirementStatus.BACKLOG
                        ArBoardColumn.DOING -> ArRequirementStatus.IN_PROGRESS
                        ArBoardColumn.DONE -> ArRequirementStatus.DONE
                    }
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = column.label,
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
                val isBug = req.type == ArRequirementType.BUG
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
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                ArBadge(
                                    text = req.type.localizedLabel(),
                                    color = if (isBug) colors.redTint else colors.accentTint,
                                    textColor = if (isBug) colors.red else colors.accentStrong
                                )
                                // 人工验收徽标：只认 review 真值，不按状态猜测是否已验收。
                                when {
                                    req.status == ArRequirementStatus.DONE && req.review?.status == "APPROVED" -> ArBadge(
                                        text = stringResource(Res.string.ar_board_review_approved),
                                        color = colors.accentTint,
                                        textColor = colors.dotDone,
                                    )
                                    req.status == ArRequirementStatus.DONE && req.review == null -> ArBadge(
                                        text = stringResource(Res.string.ar_board_review_pending),
                                        color = colors.bgSurface,
                                        textColor = colors.textMuted,
                                    )
                                    req.status == ArRequirementStatus.BACKLOG && req.review?.status == "REJECTED" -> ArBadge(
                                        text = stringResource(Res.string.ar_board_review_rejected),
                                        color = colors.amberTint,
                                        textColor = colors.amber,
                                    )
                                }
                            }
                            // 右上角状态徽章，与左上角类型徽标对称；NONE 表示无状态，不渲染以免误报。
                            if (req.status != ArRequirementStatus.NONE) {
                                val (badgeTint, badgeTextColor) = req.status.badgeColors()
                                ArBadge(
                                    text = req.status.localizedLabel(),
                                    color = badgeTint,
                                    textColor = badgeTextColor,
                                    modifier = Modifier.testTag("ar-board-status-badge"),
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = req.title,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.textPrimary,
                            lineHeight = 16.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (req.summary.isNotBlank()) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = req.summary,
                                fontSize = 10.sp,
                                color = colors.textSecondary,
                                lineHeight = 14.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = req.updatedAtLabel,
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
}

/** 状态徽章语义色：与 [ArRequirementStatusDot] 的圆点色系一致，NONE 分支仅为穷尽，实际不渲染。 */
@Composable
private fun ArRequirementStatus.badgeColors(): Pair<Color, Color> {
    val colors = LocalArColors.current
    return when (this) {
        ArRequirementStatus.NONE -> colors.bgSurface to colors.textMuted
        ArRequirementStatus.BACKLOG -> colors.bgSurface to colors.textSecondary
        ArRequirementStatus.IN_PROGRESS -> colors.blueTint to colors.blue
        ArRequirementStatus.IN_REVIEW -> colors.amberTint to colors.amber
        ArRequirementStatus.BLOCKED -> colors.purpleTint to colors.purple
        ArRequirementStatus.FAILED -> colors.redTint to colors.red
        ArRequirementStatus.DONE -> colors.accentTint to colors.dotDone
    }
}
