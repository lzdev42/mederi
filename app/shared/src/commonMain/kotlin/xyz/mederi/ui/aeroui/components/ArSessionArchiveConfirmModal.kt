package xyz.mederi.ui.aeroui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_worktree_archive_session
import mederi.app.shared.generated.resources.ar_worktree_confirm_archive_confirm
import mederi.app.shared.generated.resources.ar_worktree_confirm_archive_session_desc
import mederi.app.shared.generated.resources.ar_worktree_confirm_archive_session_title
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.ArSessionItem

/**
 * 左栏会话归档确认弹窗：复用 [ArConfirmModal] 外壳（与删除确认同一套样式），
 * 确认后才回调 [onConfirm]（发归档意图）；恢复归档不走确认，直接执行。
 *
 * 仅展示与回调：弹窗开合由宿主局部状态托管（不落 MVI），与 [ArSessionDeleteConfirmModal] 同构。
 */
@Composable
internal fun ArSessionArchiveConfirmModal(
    session: ArSessionItem?,
    onConfirm: (ArSessionItem) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val target = session ?: return
    ArConfirmModal(
        isOpen = true,
        eyebrow = stringResource(Res.string.ar_worktree_archive_session),
        title = stringResource(Res.string.ar_worktree_confirm_archive_session_title),
        description = stringResource(
            Res.string.ar_worktree_confirm_archive_session_desc,
            arSessionDisplayTitle(target.title),
        ),
        confirmLabel = stringResource(Res.string.ar_worktree_confirm_archive_confirm),
        onConfirm = { onConfirm(target) },
        onClose = onClose,
        modifier = modifier,
    )
}
