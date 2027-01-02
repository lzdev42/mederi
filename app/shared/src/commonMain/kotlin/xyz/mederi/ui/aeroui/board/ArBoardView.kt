package xyz.mederi.ui.aeroui.board

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import xyz.mederi.core.contract.models.ProjectDocCenterItem
import xyz.mederi.core.contract.models.ProjectPlanItem
import xyz.mederi.core.contract.models.UsageStatistics
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_board_add_requirement
import mederi.app.shared.generated.resources.ar_board_back_to_chat
import mederi.app.shared.generated.resources.ar_board_eyebrow
import mederi.app.shared.generated.resources.ar_board_review_approved
import mederi.app.shared.generated.resources.ar_board_review_pending
import mederi.app.shared.generated.resources.ar_board_review_rejected
import mederi.app.shared.generated.resources.ar_board_title
import mederi.app.shared.generated.resources.ar_turn_artifact_missing
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.ArRequirementItem
import xyz.mederi.ui.aeroui.ArRequirementStatus
import xyz.mederi.ui.aeroui.ArRequirementType
import xyz.mederi.ui.aeroui.ArSessionItem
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
    // 项目中心第四栏数据全部平铺传入，保持本组件纯 Composable 可测；默认值让既有三列调用方无需改动。
    docCenterItems: List<ProjectDocCenterItem> = emptyList(),
    sessions: List<ArSessionItem> = emptyList(),
    plans: List<ProjectPlanItem> = emptyList(),
    projectCenterDashboard: ArProjectCenterDashboard = ArProjectCenterDashboard(emptyList(), emptyList()),
    projectUsage: UsageStatistics? = null,
    projectUsageLoading: Boolean = false,
    projectUsageError: String? = null,
    onOpenDocument: (ProjectDocCenterItem) -> Unit = {},
    onCreateDocument: () -> Unit = {},
    onOpenPlan: (String) -> Unit = {},
    onOpenSession: (ArSessionItem) -> Unit = {},
    onOpenQuestion: (conversationId: String, requestId: String) -> Unit = { _, _ -> },
    onRetryUsage: () -> Unit = {},
    modifier: Modifier = Modifier,
    containerColor: Color = Color.Transparent
) {
    val colors = LocalArColors.current

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(containerColor)
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            // 容器够宽才让位第四栏；窄屏仍只显示三列并横向滚动，行为与改动前一致。
            val showSidePane = maxWidth >= ArDimens.BoardSidePaneMinContainerWidth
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

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) {
                    // 三列沿用固定列宽与横向滚动：窄窗口/小屏仍可左右滑，改动仅限泳道数量与归列口径
                    Row(
                        modifier = Modifier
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
                    if (showSidePane) {
                        Spacer(modifier = Modifier.width(12.dp))
                        ArProjectCenterPane(
                            docCenterItems = docCenterItems,
                            sessions = sessions,
                            plans = plans,
                            dashboard = projectCenterDashboard,
                            projectUsage = projectUsage,
                            projectUsageLoading = projectUsageLoading,
                            projectUsageError = projectUsageError,
                            onOpenDocument = onOpenDocument,
                            onCreateDocument = onCreateDocument,
                            onOpenPlan = onOpenPlan,
                            onOpenSession = onOpenSession,
                            onOpenRequirement = { id ->
                                requirements.firstOrNull { it.id == id }?.let(onOpenRequirementDetail)
                            },
                            onOpenQuestion = onOpenQuestion,
                            onRetryUsage = onRetryUsage,
                            modifier = Modifier.width(ArDimens.BoardSidePaneWidth),
                        )
                    }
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
                    },
                    // 供契约测试按列取像素，钉死列标题圆点与概览进度条同色
                    modifier = Modifier.testTag("ar-board-column-dot-${column.name}"),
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
                ArBoardCard(requirement = req, onClick = { onCardClick(req) })
            }
        }
        }
    }
}

/**
 * 看板卡的可复用主体：看板泳道与会话本轮生成物共用同一套徽标、文案与点击语义。
 * [missing] 只置灰并去掉点击，不改写需求自身的标题或状态；[trailing] 供调用方追加尾部标记。
 */
@Composable
internal fun ArBoardCard(
    requirement: ArRequirementItem,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    missing: Boolean = false,
    trailing: @Composable (() -> Unit)? = null,
) {
    val colors = LocalArColors.current
    val isBug = requirement.type == ArRequirementType.BUG
    ArSurface(
        modifier = modifier.fillMaxWidth(),
        color = colors.bgSurfaceStrong,
        borderColor = colors.borderSubtle,
        borderWidth = ArDimens.BorderThin,
        onClick = if (missing) null else onClick,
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
                        text = requirement.type.localizedLabel(),
                        color = if (isBug) colors.redTint else colors.accentTint,
                        textColor = if (isBug) colors.red else colors.accentStrong
                    )
                    // 人工验收徽标：只认 review 真值，不按状态猜测是否已验收。
                    when {
                        requirement.status == ArRequirementStatus.DONE &&
                            requirement.review?.status == "APPROVED" -> ArBadge(
                            text = stringResource(Res.string.ar_board_review_approved),
                            color = colors.accentTint,
                            textColor = colors.dotDone,
                            modifier = Modifier.testTag("ar-board-review-status-badge"),
                        )
                        requirement.status == ArRequirementStatus.DONE &&
                            requirement.review == null -> ArBadge(
                            text = stringResource(Res.string.ar_board_review_pending),
                            color = colors.bgSurface,
                            textColor = colors.textMuted,
                        )
                        requirement.status == ArRequirementStatus.BACKLOG &&
                            requirement.review?.status == "REJECTED" -> ArBadge(
                            text = stringResource(Res.string.ar_board_review_rejected),
                            color = colors.amberTint,
                            textColor = colors.amber,
                        )
                    }
                }
                // 右上角状态徽章，与左上角类型徽标对称；NONE 表示无状态，不渲染以免误报。
                if (requirement.status != ArRequirementStatus.NONE) {
                    val (badgeTint, badgeTextColor) = requirement.status.badgeColors()
                    ArBadge(
                        text = requirement.status.localizedLabel(),
                        color = badgeTint,
                        textColor = badgeTextColor,
                        modifier = Modifier.testTag("ar-board-status-badge"),
                    )
                }
                if (missing) {
                    ArBadge(
                        text = stringResource(Res.string.ar_turn_artifact_missing),
                        color = colors.bgSurface,
                        textColor = colors.textMuted,
                    )
                }
                if (trailing != null) trailing()
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = requirement.title,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                color = colors.textPrimary,
                lineHeight = 16.sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
            if (requirement.summary.isNotBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = requirement.summary,
                    fontSize = 10.sp,
                    color = colors.textSecondary,
                    lineHeight = 14.sp,
                    maxLines = 3,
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
                    text = requirement.updatedAtLabel,
                    fontSize = 9.5.sp,
                    color = colors.textMuted
                )
            }
        }
    }
}

/**
 * 状态徽章语义色：与 [ArRequirementStatusDot] 的圆点色系一致，NONE 分支仅为穷尽，实际不渲染。
 *
 * 待处理类（BACKLOG / NONE）统一取 [xyz.mederi.ui.aeroui.theme.ArColors.dotTodo]——与看板列标题圆点、
 * 概览进度条的待处理段同色，且不再借 textMuted（压在徽章底上只有 3 点几，属于看不见的灰）。
 * VOIDED 是生命周期终态（停在已完成列），继续用弱化的 textMuted，不与待处理同色。
 */
@Composable
private fun ArRequirementStatus.badgeColors(): Pair<Color, Color> {
    val colors = LocalArColors.current
    return when (this) {
        ArRequirementStatus.NONE -> colors.bgSurface to colors.dotTodo
        ArRequirementStatus.BACKLOG -> colors.bgSurface to colors.dotTodo
        ArRequirementStatus.IN_PROGRESS -> colors.blueTint to colors.blue
        ArRequirementStatus.IN_REVIEW -> colors.amberTint to colors.amber
        ArRequirementStatus.BLOCKED -> colors.purpleTint to colors.purple
        ArRequirementStatus.FAILED -> colors.redTint to colors.red
        ArRequirementStatus.DONE -> colors.accentTint to colors.dotDone
        ArRequirementStatus.VOIDED -> colors.bgSurface to colors.textMuted
    }
}
