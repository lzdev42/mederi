package xyz.mederi.ui.aeroui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_popup_compact_confirm
import mederi.app.shared.generated.resources.ar_popup_compact_desc
import mederi.app.shared.generated.resources.ar_popup_compact_eyebrow
import mederi.app.shared.generated.resources.ar_popup_compact_title
import org.jetbrains.compose.resources.stringResource

/**
 * 压缩上下文确认弹窗：签名与文案保持不变，内部委托通用确认外壳。
 */
@Composable
fun ArCompactConfirmModal(
    isOpen: Boolean,
    onConfirm: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    ArConfirmModal(
        isOpen = isOpen,
        eyebrow = stringResource(Res.string.ar_popup_compact_eyebrow),
        title = stringResource(Res.string.ar_popup_compact_title),
        description = stringResource(Res.string.ar_popup_compact_desc),
        confirmLabel = stringResource(Res.string.ar_popup_compact_confirm),
        onConfirm = onConfirm,
        onClose = onClose,
        modifier = modifier,
    )
}
