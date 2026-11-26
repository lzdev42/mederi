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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import compose.icons.FeatherIcons
import compose.icons.feathericons.X
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_plan_read_failed
import mederi.app.shared.generated.resources.close
import mederi.app.shared.generated.resources.plan_approval_title_default
import mederi.app.shared.generated.resources.workspace_dialog_retry
import org.jetbrains.compose.resources.stringResource
import xyz.emuci.inkcompose.RenderStyle
import xyz.emuci.inkcompose.SelectionMenuAction
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors
import xyz.mederi.ui.components.atoms.WorkspaceLoadingIndicator

@Composable
internal fun ArPlanDocumentDialog(
    title: String,
    markdown: String?,
    failed: Boolean,
    onRetry: () -> Unit,
    onClose: () -> Unit,
) {
    val colors = LocalArColors.current
    val dialogTitle = if (title.isBlank()) stringResource(Res.string.plan_approval_title_default) else title
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(
            Modifier.fillMaxSize().padding(ArDimens.SpacingLg),
            contentAlignment = Alignment.Center,
        ) {
            ArSurface(
                Modifier.widthIn(max = ArDimens.ContentMaxWidth).fillMaxWidth().heightIn(max = maxHeight),
                shape = RoundedCornerShape(ArDimens.RadiusModal),
                color = colors.bgSurfaceStrong,
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(ArDimens.SpacingLg),
                    verticalArrangement = Arrangement.spacedBy(ArDimens.SpacingMd),
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            dialogTitle,
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.titleLarge,
                            color = colors.textPrimary,
                        )
                        ArIconButton(
                            icon = FeatherIcons.X,
                            onClick = onClose,
                            contentDescription = stringResource(Res.string.close),
                        )
                    }
                    HorizontalDivider(thickness = ArDimens.BorderThin, color = colors.borderSubtle)
                    when {
                        failed -> {
                            Text(
                                stringResource(Res.string.ar_plan_read_failed),
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.red,
                            )
                            ArButton(
                                onRetry,
                                variant = ArButtonVariant.OUTLINE,
                                text = stringResource(Res.string.workspace_dialog_retry),
                            )
                        }
                        markdown == null -> WorkspaceLoadingIndicator(color = colors.accentStrong)
                        else -> key(title) {
                            LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth()) {
                                item {
                                    ArMarkdown(
                                        content = markdown,
                                        style = RenderStyle.Document,
                                        selectionMenuActions = listOf(SelectionMenuAction.Copy),
                                        enableScrollOverride = false,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
