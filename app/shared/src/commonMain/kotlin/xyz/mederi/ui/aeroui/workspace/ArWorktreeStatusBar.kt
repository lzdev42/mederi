package xyz.mederi.ui.aeroui.workspace

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.ChevronRight
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_worktree_manage
import mederi.app.shared.generated.resources.ar_worktree_status_archived
import mederi.app.shared.generated.resources.ar_worktree_status_archiving
import mederi.app.shared.generated.resources.ar_worktree_status_failed
import mederi.app.shared.generated.resources.ar_worktree_status_missing
import mederi.app.shared.generated.resources.ar_worktree_status_needs_recovery
import mederi.app.shared.generated.resources.ar_worktree_status_preparing
import mederi.app.shared.generated.resources.ar_worktree_status_ready
import mederi.app.shared.generated.resources.ar_worktree_status_restoring
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.mvi.ArWorktreeStatusView
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.ArColors
import xyz.mederi.ui.aeroui.theme.LocalArColors

/** 托管工作区状态条：只呈现 [status] 真值或 [failed] 失败态，点击打开工作区管理抽屉。 */
@Composable
fun ArWorktreeStatusBar(
    status: ArWorktreeStatusView?,
    failed: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalArColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(ArDimens.RadiusSm))
            .background(colors.bgSubtle)
            .clickable(onClick = onClick)
            .testTag("ar-wt-status-bar")
            .padding(horizontal = ArDimens.SpacingSm, vertical = ArDimens.SpacingXs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when {
            failed -> {
                Box(
                    Modifier.size(8.dp)
                        .clip(CircleShape)
                        .background(colors.red)
                        .testTag("ar-wt-status-dot-failed"),
                )
                Spacer(Modifier.width(ArDimens.SpacingSm))
                Text(
                    text = stringResource(Res.string.ar_worktree_status_failed),
                    color = colors.textSecondary,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            status != null -> {
                Box(
                    Modifier.size(8.dp)
                        .clip(CircleShape)
                        .background(status.kind.dotColor(colors))
                        .testTag("ar-wt-status-dot-${status.tag.name}"),
                )
                Spacer(Modifier.width(ArDimens.SpacingSm))
                Text(
                    text = status.branch,
                    color = colors.textPrimary,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.width(ArDimens.SpacingSm))
                Text(
                    text = arWorktreeStatusLabel(status.tag),
                    color = colors.textSecondary,
                    fontSize = 11.sp,
                    maxLines = 1,
                )
                Spacer(Modifier.width(ArDimens.SpacingSm))
                Text(
                    text = status.checkoutRoot,
                    color = colors.textMuted,
                    fontSize = 10.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            else -> {
                // 无数据且无失败：空占位，不显示任何假值。
                Box(Modifier.height(16.dp).weight(1f))
            }
        }
        if (status != null || failed) {
            Spacer(Modifier.width(ArDimens.SpacingSm))
            Text(
                text = stringResource(Res.string.ar_worktree_manage),
                color = colors.accent,
                fontSize = 11.sp,
                maxLines = 1,
            )
            Icon(
                imageVector = FeatherIcons.ChevronRight,
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(12.dp),
            )
        }
    }
}

internal fun ArWorktreeStateKind.dotColor(colors: ArColors): Color = when (this) {
    ArWorktreeStateKind.READY -> colors.accent
    ArWorktreeStateKind.BUSY -> colors.accent
    ArWorktreeStateKind.RECOVERY -> colors.amber
    ArWorktreeStateKind.ARCHIVED -> colors.textMuted
}

@Composable
internal fun arWorktreeStatusLabel(tag: ArWorktreeStateTag): String = when (tag) {
    ArWorktreeStateTag.READY -> stringResource(Res.string.ar_worktree_status_ready)
    ArWorktreeStateTag.PREPARING -> stringResource(Res.string.ar_worktree_status_preparing)
    ArWorktreeStateTag.ARCHIVING -> stringResource(Res.string.ar_worktree_status_archiving)
    ArWorktreeStateTag.RESTORING -> stringResource(Res.string.ar_worktree_status_restoring)
    ArWorktreeStateTag.NEEDS_RECOVERY -> stringResource(Res.string.ar_worktree_status_needs_recovery)
    ArWorktreeStateTag.MISSING -> stringResource(Res.string.ar_worktree_status_missing)
    ArWorktreeStateTag.ARCHIVED -> stringResource(Res.string.ar_worktree_status_archived)
}
