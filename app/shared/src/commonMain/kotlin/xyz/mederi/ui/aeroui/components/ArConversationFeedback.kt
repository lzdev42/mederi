package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
import mederi.app.shared.generated.resources.errorboard_close
import mederi.app.shared.generated.resources.errorboard_continue
import mederi.app.shared.generated.resources.errorboard_detail_report
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors
import xyz.mederi.ui.common.CopyFeedbackScope
import xyz.mederi.ui.common.rememberCopyFeedback

@Immutable
data class ArConversationFeedback(
    val id: String,
    val summary: String,
    val diagnostic: String = "",
    val isStreamInterrupted: Boolean = false,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ArConversationFeedbackBar(
    feedback: ArConversationFeedback,
    onDetails: () -> Unit,
    onDismiss: () -> Unit,
    onContinue: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalArColors.current
    val summary = feedback.summary.ifBlank { stringResource(Res.string.error_report_fallback_summary) }

    ArSurface(
        modifier = modifier.fillMaxWidth().testTag("ar-conversation-feedback-bar"),
        shape = RoundedCornerShape(ArDimens.RadiusMd),
        color = colors.bgSurface,
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = ArDimens.SpacingSm, vertical = ArDimens.SpacingXs)) {
            val compact = maxWidth < 360.dp
            val details: @Composable (Modifier) -> Unit = { contentModifier ->
                Row(
                    modifier = contentModifier,
                    horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        FeatherIcons.AlertCircle, contentDescription = null,
                        modifier = Modifier.size(16.dp), tint = colors.red,
                    )
                    Text(
                        summary,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textPrimary,
                        maxLines = if (compact) 2 else 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            val actions: @Composable () -> Unit = {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingXs),
                    verticalArrangement = Arrangement.spacedBy(ArDimens.SpacingXs),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    ArButton(
                        onClick = onDetails, variant = ArButtonVariant.GHOST,
                        text = stringResource(Res.string.errorboard_detail_report),
                    )
                    if (feedback.isStreamInterrupted) {
                        ArButton(
                            onClick = onContinue, variant = ArButtonVariant.OUTLINE,
                            text = stringResource(Res.string.errorboard_continue),
                        )
                    }
                    ArIconButton(
                        icon = FeatherIcons.X, onClick = onDismiss,
                        contentDescription = stringResource(Res.string.errorboard_close),
                    )
                }
            }

            if (compact) {
                Column(verticalArrangement = Arrangement.spacedBy(ArDimens.SpacingXs)) {
                    details(Modifier.fillMaxWidth())
                    actions()
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    details(Modifier.weight(1f))
                    actions()
                }
            }
        }
    }
}
