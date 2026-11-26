package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.RotateCcw
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_rollback_begin
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.ArMessageItem
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors

/**
 * 用户消息气泡
 */
@Composable
fun ArUserBubble(
    msg: ArMessageItem,
    modifier: Modifier = Modifier,
    isRollbackTarget: Boolean = false,
    onBeginRollback: (() -> Unit)? = null,
) {
    val colors = LocalArColors.current
    val shape = RoundedCornerShape(16.dp, 16.dp, 4.dp, 16.dp)
    val rollbackAction = onBeginRollback?.takeIf { msg.content.isNotBlank() }
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingXs, Alignment.End),
        verticalAlignment = Alignment.Bottom,
    ) {
        if (rollbackAction != null) {
            ArButton(
                onClick = rollbackAction,
                variant = ArButtonVariant.GHOST,
                leadingIcon = FeatherIcons.RotateCcw,
                text = stringResource(Res.string.ar_rollback_begin),
            )
        }
        Box(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .clip(shape)
                .background(if (isRollbackTarget) colors.accentTint else colors.bgSurfaceStrong)
                .border(
                    ArDimens.BorderThin,
                    if (isRollbackTarget) colors.accent.copy(alpha = 0.65f) else colors.borderSubtle,
                    shape,
                )
                .then(
                    if (rollbackAction != null) Modifier.semantics(mergeDescendants = true) { selected = isRollbackTarget }
                    else Modifier,
                )
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Text(
                text = msg.content,
                fontSize = 12.5.sp,
                color = colors.textPrimary,
                lineHeight = 19.sp
            )
        }
    }
}
