package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.File
import compose.icons.feathericons.GitPullRequest
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_dock_turn_diff
import mederi.app.shared.generated.resources.ar_dock_view_diff
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.core.contract.models.TurnDiffSummaryUi
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.ArType
import xyz.mederi.ui.aeroui.theme.LocalArColors

/**
 * 对话流中的本轮文件变更折叠卡片：默认收起，展开显示每个变更文件及其增删行数。
 */
@Composable
internal fun ArTurnDiffCard(
    summary: TurnDiffSummaryUi,
    isExpanded: Boolean,
    onToggle: () -> Unit,
    onReviewAll: () -> Unit,
    onFileClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalArColors.current
    ArAccordionRow(
        title = stringResource(Res.string.ar_dock_turn_diff, summary.files.size),
        isExpanded = isExpanded,
        onToggle = onToggle,
        modifier = modifier,
        titleFontSize = ArType.Body,
        leadingContent = {
            Icon(
                imageVector = FeatherIcons.GitPullRequest,
                contentDescription = null,
                modifier = Modifier.size(14.dp),
                tint = colors.accentStrong,
            )
        },
        summaryContent = {
            DiffLineStats(additions = summary.totalAdditions, deletions = summary.totalDeletions)
        },
        headActionContent = {
            ArChip(
                text = stringResource(Res.string.ar_dock_view_diff),
                onClick = onReviewAll,
            )
        },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(ArDimens.SpacingXs),
        ) {
            HorizontalDivider(thickness = ArDimens.BorderThin, color = colors.borderSubtle)
            Spacer(modifier = Modifier.height(2.dp))
            summary.files.forEach { file ->
                key(file.path) {
                    ArSelectableRow(
                        isSelected = false,
                        onClick = { onFileClick(file.path) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(ArDimens.RadiusSm),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = ArDimens.SpacingSm, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm),
                        ) {
                            Icon(
                                imageVector = FeatherIcons.File,
                                contentDescription = null,
                                modifier = Modifier.size(13.dp),
                                tint = colors.textMuted,
                            )
                            Text(
                                text = file.path,
                                modifier = Modifier.weight(1f),
                                color = colors.textPrimary,
                                fontSize = ArType.Body,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            DiffLineStats(additions = file.additions, deletions = file.deletions)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DiffLineStats(additions: Int, deletions: Int) {
    val colors = LocalArColors.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingXs),
    ) {
        Text(
            text = "+$additions",
            color = colors.diffAddedText,
            fontSize = ArType.Footnote,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
        Text(
            text = "-$deletions",
            color = colors.diffRemovedText,
            fontSize = ArType.Footnote,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}
