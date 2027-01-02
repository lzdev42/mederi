package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.FileText
import mederi.app.shared.generated.resources.*
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.core.contract.models.PlanApprovalRequest
import xyz.mederi.ui.aeroui.theme.ArType
import xyz.mederi.ui.aeroui.theme.LocalArColors
import xyz.mederi.ui.common.WorkspaceLoadingIndicator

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
        ArEventCard(
            headerTag = "ar-plan-approval-header",
            bodyTag = "ar-plan-approval-body",
            leading = {
                Icon(
                    imageVector = FeatherIcons.FileText,
                    contentDescription = null,
                    tint = colors.accentStrong,
                    modifier = Modifier.size(14.dp),
                )
            },
            title = {
                Text(
                    text = title,
                    fontSize = ArType.Body,
                    fontWeight = FontWeight.Medium,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (pending && request.version > 1) {
                        stringResource(Res.string.plan_version_reapproval, request.version)
                    } else {
                        stringResource(Res.string.plan_version_label, request.version)
                    },
                    fontSize = ArType.Caption,
                    color = if (pending && request.version > 1) colors.accentStrong else colors.textMuted,
                    maxLines = 1,
                )
                Spacer(Modifier.width(6.dp))
                ArBadge(
                    text = statusLabel,
                    color = if (pending) colors.accentTint else colors.bgSubtle,
                    textColor = if (pending) colors.accentStrong else colors.textSecondary,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    stringResource(Res.string.ar_plan_subtask_count, subtaskCount),
                    fontSize = ArType.Caption,
                    color = colors.textSecondary,
                    maxLines = 1,
                )
            },
            actions = {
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
            },
            body = {
                if (request.summary.isNotBlank()) {
                    Text(request.summary, fontSize = ArType.Footnote, color = colors.textSecondary)
                }
                if (pending && failed) {
                    Text(
                        stringResource(Res.string.ar_plan_decision_failed),
                        fontSize = ArType.Footnote,
                        color = colors.red,
                    )
                }
            },
        )
    }
}
