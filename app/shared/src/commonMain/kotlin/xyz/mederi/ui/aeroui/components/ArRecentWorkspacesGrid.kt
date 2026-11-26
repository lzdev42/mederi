package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.ArrowRight
import compose.icons.feathericons.Folder
import compose.icons.feathericons.Plus
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_popup_new_project
import mederi.app.shared.generated.resources.ar_popup_new_project_subtitle
import mederi.app.shared.generated.resources.ar_popup_recent_projects
import mederi.app.shared.generated.resources.ar_popup_view_all
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.ArWorkspaceItem
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors

/**
 * 最近项目 2 行 × 3 列网格组件
 *
 * 规格约束：
 * - 排布为 2 行，每行 3 个格子；
 * - 第 1 位永远固定为「新建项目」操作卡片；
 * - 紧随其后最多展示 5 个最近工作区项目；
 * - 纯数据与回调驱动，高度通用复用。
 */
@Composable
fun ArRecentWorkspacesGrid(
    workspaces: List<ArWorkspaceItem>,
    onSelectWorkspace: (ArWorkspaceItem) -> Unit,
    onNewWorkspace: () -> Unit,
    onViewAllWorkspaces: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalArColors.current

    // 构建 6 个格子的内容项，第 1 项为新建按钮，后 5 项为已有项目
    val remainingWorkspaces = workspaces.take(5)

    Column(modifier = modifier.fillMaxWidth()) {
        // 1. 顶栏标题与查看全部
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(Res.string.ar_popup_recent_projects),
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.muted,
                letterSpacing = 0.6.sp
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(onClick = onViewAllWorkspaces)
                    .padding(horizontal = 6.dp, vertical = 3.dp)
            ) {
                Text(
                    text = stringResource(Res.string.ar_popup_view_all),
                    fontSize = 11.sp,
                    color = colors.muted
                )
                Spacer(modifier = Modifier.width(4.dp))
                Icon(
                    imageVector = FeatherIcons.ArrowRight,
                    contentDescription = null,
                    tint = colors.muted,
                    modifier = Modifier.size(12.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // 2. 最多 2 行 × 3 列网格（按容器宽度等分列宽，不用空 Spacer 占位）
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val gap = 10.dp
            val colWidth = ((maxWidth - gap * 2) / 3).coerceAtLeast(0.dp)
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(gap)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(gap)
                ) {
                    NewWorkspaceCard(
                        onClick = onNewWorkspace,
                        modifier = Modifier.width(colWidth)
                    )
                    remainingWorkspaces.take(2).forEachIndexed { idx, item ->
                        WorkspaceItemCard(
                            workspace = item,
                            index = idx,
                            onClick = { onSelectWorkspace(item) },
                            modifier = Modifier.width(colWidth)
                        )
                    }
                }

                if (remainingWorkspaces.size > 2) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(gap)
                    ) {
                        remainingWorkspaces.drop(2).take(3).forEachIndexed { idx, item ->
                            WorkspaceItemCard(
                                workspace = item,
                                index = idx + 2,
                                onClick = { onSelectWorkspace(item) },
                                modifier = Modifier.width(colWidth)
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 第 1 位的「新建项目」固定操作卡片
 */
@Composable
private fun NewWorkspaceCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalArColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    val bg = if (isHovered) colors.surface else colors.panel
    val borderColor = if (isHovered) colors.accentStrong else colors.line

    Box(
        modifier = modifier
            .height(86.dp)
            .clip(RoundedCornerShape(ArDimens.RadiusLg))
            .background(bg)
            .border(1.dp, borderColor, RoundedCornerShape(ArDimens.RadiusLg))
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .padding(12.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.tint),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = FeatherIcons.Plus,
                    contentDescription = stringResource(Res.string.ar_popup_new_project),
                    tint = colors.accentStrong,
                    modifier = Modifier.size(16.dp)
                )
            }

            Spacer(modifier = Modifier.width(10.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(Res.string.ar_popup_new_project),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                    maxLines = 1
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = stringResource(Res.string.ar_popup_new_project_subtitle),
                    fontSize = 11.sp,
                    color = colors.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * 最近项目单项卡片
 */
@Composable
private fun WorkspaceItemCard(
    workspace: ArWorkspaceItem,
    index: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalArColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    val bg = if (isHovered) colors.surface else colors.panel
    val borderColor = if (isHovered) colors.lineStrong else colors.line

    val (iconBg, iconTint) = when (index % 3) {
        0 -> colors.tint to colors.accentStrong
        1 -> colors.warm to colors.purple
        else -> colors.soft to colors.muted
    }

    Box(
        modifier = modifier
            .height(86.dp)
            .clip(RoundedCornerShape(ArDimens.RadiusLg))
            .background(bg)
            .border(1.dp, borderColor, RoundedCornerShape(ArDimens.RadiusLg))
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .padding(12.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(iconBg),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = FeatherIcons.Folder,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(16.dp)
                )
            }

            Spacer(modifier = Modifier.width(10.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = workspace.name,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = workspace.hint.ifEmpty { workspace.path },
                    fontSize = 11.sp,
                    color = colors.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
