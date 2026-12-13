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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import compose.icons.FeatherIcons
import compose.icons.feathericons.FileText
import compose.icons.feathericons.X
import mederi.app.shared.generated.resources.*
import org.jetbrains.compose.resources.stringResource
import xyz.emuci.inkcompose.RenderStyle
import xyz.emuci.inkcompose.SelectionMenuAction
import xyz.mederi.core.contract.models.PlanApprovalRequest
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors
import xyz.mederi.ui.components.atoms.WorkspaceLoadingIndicator

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ArPlanApprovalCard(
    request: PlanApprovalRequest,
    submitting: Boolean,
    failed: Boolean,
    onView: () -> Unit,
    onDecision: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalArColors.current
    val status = request.status.trim().uppercase()
    val pending = status == "PENDING" || status == "PENDING_APPROVAL"
    val statusResource = when (status) {
        "PENDING", "PENDING_APPROVAL" -> Res.string.plan_status_pending
        "APPROVED", "AUTO_APPROVED" -> Res.string.plan_approval_approved
        "IN_PROGRESS" -> Res.string.plan_status_in_progress
        "COMPLETED" -> Res.string.plan_status_completed
        "VOIDED" -> Res.string.plan_status_voided
        "REJECTED" -> Res.string.plan_approval_rejected
        else -> null
    }
    val statusLabel = if (statusResource == null) {
        stringResource(Res.string.plan_approval_status_other, request.status)
    } else {
        stringResource(statusResource)
    }
    val title = if (request.title.isBlank()) stringResource(Res.string.plan_approval_title_default)
        else stringResource(Res.string.plan_approval_title, request.title)
    val subtaskCount = maxOf(request.subtaskCount, request.subtasks.size)

    ArSurface(
        modifier = modifier.fillMaxWidth(),
        color = colors.bgSurfaceStrong,
    ) {
        Column(
            Modifier.fillMaxWidth().padding(ArDimens.SpacingLg),
            verticalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = FeatherIcons.FileText,
                    contentDescription = null,
                    tint = colors.accentStrong,
                    modifier = Modifier.size(ArDimens.SpacingLg),
                )
                Text(title, style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
            }
            Text(
                text = if (pending && request.version > 1) {
                    stringResource(Res.string.plan_version_reapproval, request.version)
                } else stringResource(Res.string.plan_version_label, request.version),
                style = MaterialTheme.typography.labelMedium,
                color = if (pending && request.version > 1) colors.accentStrong else colors.textSecondary,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm),
                verticalArrangement = Arrangement.spacedBy(ArDimens.SpacingXs),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                ArBadge(
                    text = statusLabel,
                    color = if (pending) colors.accentTint else colors.bgSubtle,
                    textColor = if (pending) colors.accentStrong else colors.textSecondary,
                )
                Text(
                    stringResource(Res.string.ar_plan_subtask_count, subtaskCount),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textSecondary,
                )
            }
            if (request.summary.isNotBlank()) {
                Text(request.summary, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            }
            if (pending && failed) {
                Text(
                    stringResource(Res.string.ar_plan_decision_failed),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.red,
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm),
                verticalArrangement = Arrangement.spacedBy(ArDimens.SpacingXs),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                ArButton(onView, variant = ArButtonVariant.OUTLINE, text = stringResource(Res.string.plan_read_full))
                if (pending) {
                    ArButton(
                        onClick = { onDecision(false) },
                        variant = ArButtonVariant.GHOST,
                        enabled = !submitting,
                        text = stringResource(Res.string.execution_approval_deny),
                    )
                    ArButton(
                        onClick = { onDecision(true) },
                        enabled = !submitting,
                        text = stringResource(Res.string.dock_plan_approve),
                    )
                    WorkspaceLoadingIndicator(color = colors.accentStrong, running = submitting)
                }
            }
        }
    }
}
