package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import compose.icons.FeatherIcons
import compose.icons.feathericons.X
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_reader_error_title
import mederi.app.shared.generated.resources.ar_reader_missing
import mederi.app.shared.generated.resources.ar_reader_open_session
import mederi.app.shared.generated.resources.close
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.mvi.ArReaderRequest
import xyz.mederi.ui.aeroui.mvi.ArReaderUiState
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors

/**
 * 模态阅读壳：只负责容器、标题与会话入口，正文永远由 [ArReaderContent] 渲染。
 */
@Composable
internal fun ArReaderDialog(
    reader: ArReaderUiState,
    onClose: () -> Unit,
    onRetry: () -> Unit,
    onOpenSession: ((String) -> Unit)? = null,
) {
    val colors = LocalArColors.current
    val errorTitle = stringResource(
        if (reader.missing) Res.string.ar_reader_missing else Res.string.ar_reader_error_title,
    )
    val sessionId = (reader.request as? ArReaderRequest.PlanReport)?.sessionId
        ?.takeIf { it.isNotBlank() && onOpenSession != null }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(
            Modifier.fillMaxSize().padding(ArDimens.SpacingLg),
            contentAlignment = Alignment.Center,
        ) {
            ArSurface(
                Modifier
                    .widthIn(max = ArDimens.ContentMaxWidth)
                    .fillMaxWidth()
                    .heightIn(max = maxHeight)
                    .testTag("ar-reader-dialog"),
                shape = RoundedCornerShape(ArDimens.RadiusModal),
                color = colors.bgSurfaceStrong,
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(ArDimens.SpacingLg),
                    verticalArrangement = Arrangement.spacedBy(ArDimens.SpacingMd),
                ) {
                    ArReaderShellHeader(title = reader.request.title, onClose = onClose)
                    HorizontalDivider(thickness = ArDimens.BorderThin, color = colors.borderSubtle)
                    ArReaderContent(
                        markdown = reader.markdown,
                        loading = reader.loading,
                        error = reader.error,
                        errorTitle = errorTitle,
                        onRetry = onRetry,
                        contentKey = reader.request.key,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        trailingAction = sessionId?.let { sid ->
                            {
                                ArButton(
                                    onClick = { onOpenSession?.invoke(sid) },
                                    variant = ArButtonVariant.GHOST,
                                    text = stringResource(Res.string.ar_reader_open_session),
                                )
                            }
                        },
                    )
                }
            }
        }
    }
}

/** 两壳共用的标题栏：标题 + 关闭图标。 */
@Composable
internal fun ArReaderShellHeader(title: String, onClose: () -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            Modifier.weight(1f),
            color = LocalArColors.current.textPrimary,
            fontSize = 16.sp,
            maxLines = 2,
        )
        ArIconButton(
            icon = FeatherIcons.X,
            onClick = onClose,
            contentDescription = stringResource(Res.string.close),
        )
    }
}
