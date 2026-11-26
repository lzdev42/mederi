package xyz.mederi.ui.aeroui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.ChevronDown
import compose.icons.feathericons.ChevronRight
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.worktrace_collapse
import mederi.app.shared.generated.resources.worktrace_expand
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors

/**
 * Aero 通用手风琴行
 */
@Composable
fun ArAccordionRow(
    title: String,
    isExpanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    leadingContent: @Composable (RowScope.() -> Unit)? = null,
    summaryContent: @Composable (RowScope.() -> Unit)? = null,
    headActionContent: @Composable (RowScope.() -> Unit)? = null,
    bodyContent: @Composable () -> Unit
) {
    val colors = LocalArColors.current

    ArSurface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(ArDimens.RadiusMd),
        color = if (isExpanded) colors.bgSurface else Color.Transparent,
        borderColor = if (isExpanded) colors.borderStrong else colors.borderSubtle,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggle)
                    .padding(horizontal = 11.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (leadingContent != null) {
                    leadingContent()
                    Spacer(modifier = Modifier.width(6.dp))
                }
                Text(
                    text = title,
                    modifier = Modifier.weight(1f).padding(end = ArDimens.SpacingSm),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isExpanded) colors.textPrimary else colors.textSecondary
                )

                if (summaryContent != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        summaryContent()
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                }

                if (headActionContent != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        headActionContent()
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                }

                Icon(
                    imageVector = if (isExpanded) FeatherIcons.ChevronDown else FeatherIcons.ChevronRight,
                    contentDescription = stringResource(if (isExpanded) Res.string.worktrace_collapse else Res.string.worktrace_expand),
                    tint = colors.textMuted,
                    modifier = Modifier.size(12.dp)
                )
            }

            AnimatedVisibility(
                visible = isExpanded,
                enter = expandVertically(spring(dampingRatio = 0.85f)) + fadeIn(),
                exit = shrinkVertically(spring(dampingRatio = 0.85f)) + fadeOut()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 11.dp, vertical = 10.dp)
                ) {
                    bodyContent()
                }
            }
        }
    }
}
