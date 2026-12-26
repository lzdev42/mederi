package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.Plus
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_popup_session_list
import mederi.app.shared.generated.resources.ar_session_new
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.ArSessionItem
import xyz.mederi.ui.aeroui.theme.LocalArColors

/**
 * 顶栏会话下拉选择菜单
 */
@Composable
fun ArSessionDropdownPopup(
    sessions: List<ArSessionItem>,
    currentSessionId: String,
    isOpen: Boolean,
    onSelectSession: (ArSessionItem) -> Unit,
    onNewSession: () -> Unit,
    onActionRequest: (ArSessionItem, ArItemActionKind) -> Unit,
    onClose: () -> Unit,
    /** false 时隐藏行尾的删除/改名入口（概览「更多」菜单只需选择 + 新建） */
    showInlineActions: Boolean = true,
    modifier: Modifier = Modifier
) {
    val colors = LocalArColors.current

    DropdownMenu(
        expanded = isOpen,
        onDismissRequest = onClose,
        offset = DpOffset(0.dp, 6.dp),
        modifier = modifier
            .width(256.dp)
            .background(colors.bgSurfaceStrong),
        shape = RoundedCornerShape(12.dp),
        containerColor = colors.bgSurfaceStrong,
        tonalElevation = 0.dp,
        shadowElevation = 8.dp,
        border = BorderStroke(1.dp, colors.borderStrong)
    ) {
        Text(
            text = stringResource(Res.string.ar_popup_session_list),
            fontSize = 10.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = colors.textMuted,
            letterSpacing = 0.5.sp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp)
                .padding(top = 0.dp, bottom = 2.dp)
        )

        ArMenuItem(
            isSelected = false,
            onClick = {
                onClose()
                onNewSession()
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp)
        ) {
            Icon(
                imageVector = FeatherIcons.Plus,
                contentDescription = null,
                tint = colors.textSecondary,
                modifier = Modifier.size(13.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = stringResource(Res.string.ar_session_new),
                fontSize = 12.5.sp,
                color = colors.textPrimary,
                modifier = Modifier.weight(1f)
            )
        }

        HorizontalDivider(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            color = colors.borderSubtle,
        )

        sessions.forEach { s ->
            val isSelected = s.id == currentSessionId
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ArMenuItem(
                    isSelected = isSelected,
                    onClick = {
                        onClose()
                        onSelectSession(s)
                    },
                    modifier = Modifier.weight(1f).testTag("ar-session-dropdown-${s.id}")
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(
                                if (s.isRunning) colors.accent
                                else if (isSelected) colors.accentStrong
                                else colors.textMuted
                            )
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = arSessionDisplayTitle(s.title),
                        fontSize = 12.5.sp,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (isSelected) colors.textPrimary else colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
                // 选中态仅靠颜色/字重区分，行尾改放更多操作入口
                if (showInlineActions) {
                    ArItemActionsMenu(
                        onDeleteRequest = {
                            onClose()
                            onActionRequest(s, ArItemActionKind.DELETE)
                        },
                        onRenameRequest = {
                            onClose()
                            onActionRequest(s, ArItemActionKind.RENAME)
                        },
                    )
                }
            }
        }
    }
}
