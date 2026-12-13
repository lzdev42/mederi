package xyz.mederi.ui.aeroui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import compose.icons.FeatherIcons
import compose.icons.feathericons.Check
import compose.icons.feathericons.Copy
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.copy
import mederi.app.shared.generated.resources.copy_done
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.theme.LocalArColors
import xyz.mederi.ui.components.atoms.CopyFeedbackScope
import xyz.mederi.ui.components.atoms.rememberCopyFeedback

/**
 * 消息一键复制：把消息原文写入系统剪贴板，点击后短暂显示 Check +「已复制」（1.5s 复位）。
 * 与旧 UI 口径一致——复制正文原文（Markdown 源码），不做渲染文本转换。
 */
@Composable
internal fun ArMessageCopyButton(text: String, modifier: Modifier = Modifier) {
    if (text.isBlank()) return
    val colors = LocalArColors.current
    val feedback = rememberCopyFeedback()
    CopyFeedbackScope(feedback) { copied ->
        ArIconButton(
            icon = if (copied) FeatherIcons.Check else FeatherIcons.Copy,
            onClick = { feedback.copy(text) },
            contentDescription = stringResource(if (copied) Res.string.copy_done else Res.string.copy),
            tint = if (copied) colors.accent else colors.textMuted,
            modifier = modifier.testTag("ar-message-copy"),
        )
    }
}
