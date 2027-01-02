package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.X
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_reader_error_title
import mederi.app.shared.generated.resources.ar_reader_footer_progress
import mederi.app.shared.generated.resources.ar_reader_missing
import mederi.app.shared.generated.resources.ar_reader_open_session
import mederi.app.shared.generated.resources.ar_task_drawer_view_report
import mederi.app.shared.generated.resources.close
import mederi.app.shared.generated.resources.dock_plan_approve
import mederi.app.shared.generated.resources.execution_approval_deny
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.mvi.ArReaderFooter
import xyz.mederi.ui.aeroui.mvi.ArReaderFooterKind
import xyz.mederi.ui.aeroui.mvi.ArReaderRequest
import xyz.mederi.ui.aeroui.mvi.ArReaderUiState
import xyz.mederi.ui.aeroui.theme.ArControlSize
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
    footer: ArReaderFooter? = null,
    onDecidePlan: ((ArReaderFooter, Boolean) -> Unit)? = null,
    onOpenReport: ((ArReaderFooter) -> Unit)? = null,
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
            if (footer != null && footer.kind != ArReaderFooterKind.NONE) {
                HorizontalDivider(thickness = ArDimens.BorderThin, color = colors.borderSubtle)
                Row(
                    modifier = Modifier.fillMaxWidth().testTag("ar-reader-footer"),
                    horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    when (footer.kind) {
                        ArReaderFooterKind.APPROVE -> {
                            ArButton(
                                onClick = { onDecidePlan?.invoke(footer, false) },
                                variant = ArButtonVariant.GHOST,
                                size = ArControlSize.S,
                                text = stringResource(Res.string.execution_approval_deny),
                                modifier = Modifier.testTag("ar-reader-footer-deny"),
                            )
                            ArButton(
                                onClick = { onDecidePlan?.invoke(footer, true) },
                                size = ArControlSize.S,
                                text = stringResource(Res.string.dock_plan_approve),
                                modifier = Modifier.testTag("ar-reader-footer-approve"),
                            )
                        }
                        ArReaderFooterKind.PROGRESS -> {
                            Text(
                                text = stringResource(
                                    Res.string.ar_reader_footer_progress,
                                    footer.completedSubtasks,
                                    footer.totalSubtasks,
                                ),
                                fontSize = 11.sp,
                                color = colors.textSecondary,
                                modifier = Modifier.testTag("ar-reader-footer-progress"),
                            )
                        }
                        ArReaderFooterKind.REPORT -> {
                            ArButton(
                                onClick = { onOpenReport?.invoke(footer) },
                                variant = ArButtonVariant.OUTLINE,
                                size = ArControlSize.S,
                                text = stringResource(Res.string.ar_task_drawer_view_report),
                                modifier = Modifier.testTag("ar-reader-footer-report"),
                            )
                        }
                        ArReaderFooterKind.NONE -> Unit
                    }
                }
            }
        }
    }
}

/** 阅读壳标题栏：标题 + 关闭图标。 */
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
            maxLines = 3,
        )
        ArIconButton(
            icon = FeatherIcons.X,
            onClick = onClose,
            contentDescription = stringResource(Res.string.close),
        )
    }
}
