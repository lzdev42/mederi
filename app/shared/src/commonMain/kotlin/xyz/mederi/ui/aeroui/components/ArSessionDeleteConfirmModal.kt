package xyz.mederi.ui.aeroui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_session_delete
import mederi.app.shared.generated.resources.sidebar_confirm_delete
import mederi.app.shared.generated.resources.sidebar_delete_conversation_message
import mederi.app.shared.generated.resources.sidebar_delete_conversation_title
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.ArSessionItem

/**
 * 左栏会话删除确认弹窗：复用 [ArConfirmModal] 外壳（与压缩确认同一套样式），
 * 文案取既有资源（标题 / 说明带会话名 / 确认删除）。
 *
 * 仅展示与回调：弹窗开合由宿主局部状态托管（不落 MVI），确认才回调 [onConfirm]。
 */
@Composable
internal fun ArSessionDeleteConfirmModal(
    session: ArSessionItem?,
    onConfirm: (ArSessionItem) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val target = session ?: return
    ArConfirmModal(
        isOpen = true,
        eyebrow = stringResource(Res.string.ar_session_delete),
        title = stringResource(Res.string.sidebar_delete_conversation_title),
        description = stringResource(
            Res.string.sidebar_delete_conversation_message,
            arSessionDisplayTitle(target.title),
        ),
        confirmLabel = stringResource(Res.string.sidebar_confirm_delete),
        onConfirm = { onConfirm(target) },
        onClose = onClose,
        modifier = modifier,
    )
}
