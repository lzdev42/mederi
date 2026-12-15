package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_reader_error_title
import mederi.app.shared.generated.resources.ar_reader_missing
import mederi.app.shared.generated.resources.ar_reader_open_session
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.mvi.ArReaderRequest
import xyz.mederi.ui.aeroui.mvi.ArReaderUiState
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors
import xyz.mederi.ui.aeroui.tools.ArDrawerSide
import xyz.mederi.ui.aeroui.tools.ArResizableDrawer

/**
 * 右侧抽屉阅读壳：覆盖在页面之上，只负责容器与标题；正文永远由 [ArReaderContent] 渲染。
 */
@Composable
internal fun ArReaderDrawer(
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

    ArResizableDrawer(
        visible = true,
        onClose = onClose,
        side = ArDrawerSide.END,
        initialWidth = ArDimens.DocDrawerWidth,
        widthKey = "ar-reader-drawer",
        scrim = true,
        modifier = Modifier.testTag("ar-reader-drawer"),
    ) {
        Column(
            Modifier.fillMaxSize(),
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
