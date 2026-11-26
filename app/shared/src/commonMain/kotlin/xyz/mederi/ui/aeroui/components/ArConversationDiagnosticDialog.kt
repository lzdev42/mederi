package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import compose.icons.FeatherIcons
import compose.icons.feathericons.AlertCircle
import compose.icons.feathericons.X
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.close
import mederi.app.shared.generated.resources.copy_done
import mederi.app.shared.generated.resources.error_report_copy_logs
import mederi.app.shared.generated.resources.error_report_fallback_summary
import mederi.app.shared.generated.resources.error_report_logs_title
import mederi.app.shared.generated.resources.error_report_no_logs
import mederi.app.shared.generated.resources.error_report_title
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors
import xyz.mederi.ui.components.atoms.CopyFeedbackScope
import xyz.mederi.ui.components.atoms.rememberCopyFeedback

@Composable
internal fun ArConversationDiagnosticDialog(
    feedback: ArConversationFeedback,
    onDismiss: () -> Unit,
) {
    val colors = LocalArColors.current
    val summary = feedback.summary.ifBlank { stringResource(Res.string.error_report_fallback_summary) }
    val diagnostic = feedback.diagnostic.ifBlank { stringResource(Res.string.error_report_no_logs) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(
            Modifier.fillMaxSize().padding(ArDimens.SpacingLg),
            contentAlignment = Alignment.Center,
        ) {
            ArSurface(
                modifier = Modifier.widthIn(max = ArDimens.ModalMaxWidth).fillMaxWidth().heightIn(max = maxHeight),
                shape = RoundedCornerShape(ArDimens.RadiusModal),
                color = colors.bgSurfaceStrong,
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(ArDimens.SpacingLg),
                    verticalArrangement = Arrangement.spacedBy(ArDimens.SpacingMd),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            FeatherIcons.AlertCircle,
                            contentDescription = null,
                            modifier = Modifier.size(ArDimens.SpacingLg),
                            tint = colors.red,
                        )
                        Text(
                            stringResource(Res.string.error_report_title),
                            modifier = Modifier.weight(1f).semantics { heading() },
                            style = MaterialTheme.typography.titleLarge,
                            color = colors.textPrimary,
                        )
                        ArIconButton(
                            icon = FeatherIcons.X,
                            onClick = onDismiss,
                            contentDescription = stringResource(Res.string.close),
                        )
                    }
                    Text(summary, style = MaterialTheme.typography.bodyMedium, color = colors.textPrimary)
                    Text(
                        stringResource(Res.string.error_report_logs_title),
                        modifier = Modifier.semantics { heading() },
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textSecondary,
                    )
                    ArSurface(
                        modifier = Modifier.weight(1f, fill = false).fillMaxWidth(),
                        shape = RoundedCornerShape(ArDimens.RadiusMd),
                        color = colors.bgInput,
                    ) {
                        SelectionContainer {
                            Text(
                                diagnostic,
                                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                                    .padding(ArDimens.SpacingMd),
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = colors.textSecondary,
                            )
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        key(feedback.id) {
                            val copyFeedback = rememberCopyFeedback()
                            CopyFeedbackScope(copyFeedback) { copied ->
                                ArButton(
                                    onClick = { copyFeedback.copy(feedback.diagnostic) },
                                    variant = ArButtonVariant.OUTLINE,
                                    enabled = feedback.diagnostic.isNotBlank(),
                                    text = stringResource(if (copied) Res.string.copy_done else Res.string.error_report_copy_logs),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
