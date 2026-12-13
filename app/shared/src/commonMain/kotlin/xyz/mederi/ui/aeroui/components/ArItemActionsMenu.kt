package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.DropdownMenu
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.Edit2
import compose.icons.feathericons.MoreVertical
import compose.icons.feathericons.Trash2
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_common_cancel
import mederi.app.shared.generated.resources.ar_common_done
import mederi.app.shared.generated.resources.ar_menu_delete
import mederi.app.shared.generated.resources.ar_menu_rename
import mederi.app.shared.generated.resources.ar_more_actions
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors

/** 顶栏项目/会话 ⋮ 菜单选中的瞬态动作（不进 VM）。 */
enum class ArItemActionKind { DELETE, RENAME }

/**
 * ⋮ 更多操作按钮：菜单顺序固定为「删除 → 改名」，只上报动作选择。
 * 菜单展开状态属于本 Composable；确认/改名弹窗由调用方在下拉 popup 之外渲染，
 * 避免弹窗被限制在下拉列表的小窗口内。
 */
@Composable
fun ArItemActionsMenu(
    onDeleteRequest: () -> Unit,
    onRenameRequest: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalArColors.current
    var menuExpanded by remember { mutableStateOf(false) }

    Box(modifier = modifier) {
        ArIconButton(
            icon = FeatherIcons.MoreVertical,
            onClick = { menuExpanded = true },
            contentDescription = stringResource(Res.string.ar_more_actions),
            size = 20.dp,
            iconSize = 12.dp,
            tint = colors.textMuted,
        )
        DropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { menuExpanded = false },
            offset = DpOffset(0.dp, 2.dp),
            modifier = Modifier.width(168.dp).background(colors.bgSurfaceStrong),
            shape = RoundedCornerShape(12.dp),
            containerColor = colors.bgSurfaceStrong,
            tonalElevation = 0.dp,
            shadowElevation = 8.dp,
            border = BorderStroke(1.dp, colors.borderStrong)
        ) {
            ArMenuItem(
                isSelected = false,
                onClick = {
                    menuExpanded = false
                    onDeleteRequest()
                },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)
            ) {
                Icon(
                    imageVector = FeatherIcons.Trash2,
                    contentDescription = null,
                    tint = colors.textMuted,
                    modifier = Modifier.size(13.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(Res.string.ar_menu_delete),
                    fontSize = 12.5.sp,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f)
                )
            }
            ArMenuItem(
                isSelected = false,
                onClick = {
                    menuExpanded = false
                    onRenameRequest()
                },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)
            ) {
                Icon(
                    imageVector = FeatherIcons.Edit2,
                    contentDescription = null,
                    tint = colors.textMuted,
                    modifier = Modifier.size(13.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(Res.string.ar_menu_rename),
                    fontSize = 12.5.sp,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

/**
 * ⋮ 菜单对应的删除确认/改名弹窗；由调用方在普通组合层持有 [action] 瞬态状态。
 * 文案由调用方用 stringResource 传入；失败 toast 由 VM Effect 统一处理。
 */
@Composable
fun ArItemActionModals(
    action: ArItemActionKind?,
    currentName: String,
    deleteTitle: String,
    deleteMessage: String,
    renameTitle: String,
    onDelete: () -> Unit,
    onRename: (String) -> Unit,
    onClose: () -> Unit,
) {
    ArConfirmModal(
        isOpen = action == ArItemActionKind.DELETE,
        eyebrow = stringResource(Res.string.ar_menu_delete),
        title = deleteTitle,
        description = deleteMessage,
        confirmLabel = stringResource(Res.string.ar_menu_delete),
        onConfirm = onDelete,
        onClose = onClose,
    )
    ArRenameModal(
        isOpen = action == ArItemActionKind.RENAME,
        currentName = currentName,
        title = renameTitle,
        onRename = onRename,
        onClose = onClose,
    )
}

/** 极简改名弹窗：复用通用模态外壳，草稿 trim 后非空才允许提交。 */
@Composable
private fun ArRenameModal(
    isOpen: Boolean,
    currentName: String,
    title: String,
    onRename: (String) -> Unit,
    onClose: () -> Unit
) {
    var draft by remember(isOpen, currentName) { mutableStateOf(currentName) }
    if (!isOpen) return
    val colors = LocalArColors.current
    ArModalShell(
        eyebrow = stringResource(Res.string.ar_menu_rename),
        onClose = onClose,
    ) {
        Text(
            text = title,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            color = colors.textPrimary
        )
        Spacer(modifier = Modifier.size(6.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(colors.bgInput)
                .border(ArDimens.BorderThin, colors.borderStrong, RoundedCornerShape(8.dp))
                .padding(horizontal = 10.dp, vertical = 7.dp)
        ) {
            BasicTextField(
                value = draft,
                onValueChange = { draft = it },
                singleLine = true,
                textStyle = TextStyle(fontSize = 12.sp, color = colors.textPrimary),
                cursorBrush = SolidColor(colors.accentStrong),
                modifier = Modifier.fillMaxWidth().testTag("ar-rename-input"),
            )
        }
        Spacer(modifier = Modifier.size(18.dp))
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            ArButton(
                text = stringResource(Res.string.ar_common_cancel),
                variant = ArButtonVariant.GHOST,
                onClick = onClose
            )
            Spacer(modifier = Modifier.width(8.dp))
            ArButton(
                text = stringResource(Res.string.ar_common_done),
                variant = ArButtonVariant.PRIMARY,
                enabled = draft.trim().isNotEmpty(),
                onClick = {
                    onRename(draft.trim())
                    onClose()
                }
            )
        }
    }
}
