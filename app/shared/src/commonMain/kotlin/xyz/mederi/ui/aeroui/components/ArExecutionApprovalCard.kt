package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.Shield
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_execution_approval_command
import mederi.app.shared.generated.resources.ar_execution_approval_failed
import mederi.app.shared.generated.resources.ar_execution_approval_paths
import mederi.app.shared.generated.resources.ar_execution_approval_reason
import mederi.app.shared.generated.resources.ar_execution_approval_tool
import mederi.app.shared.generated.resources.ar_execution_approval_unknown_access
import mederi.app.shared.generated.resources.ar_question_submitting
import mederi.app.shared.generated.resources.execution_approval_allow_once
import mederi.app.shared.generated.resources.execution_approval_cwd
import mederi.app.shared.generated.resources.execution_approval_deny
import mederi.app.shared.generated.resources.execution_approval_network
import mederi.app.shared.generated.resources.execution_approval_outside
import mederi.app.shared.generated.resources.execution_approval_title
import mederi.app.shared.generated.resources.execution_approval_unsandboxed
import mederi.app.shared.generated.resources.plan_approval_approved
import mederi.app.shared.generated.resources.plan_approval_rejected
import mederi.app.shared.generated.resources.plan_status_pending
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.core.contract.models.ExecutionApprovalRequest
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.ArType
import xyz.mederi.ui.aeroui.theme.LocalArColors

@Composable
internal fun ArExecutionApprovalCard(
    request: ExecutionApprovalRequest,
    decision: Boolean?,
    submitting: Boolean,
    failed: Boolean,
    onDecision: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalArColors.current
    val status = when {
        decision == true -> Res.string.plan_approval_approved
        decision == false -> Res.string.plan_approval_rejected
        submitting -> Res.string.ar_question_submitting
        else -> Res.string.plan_status_pending
    }
    val scope = when (request.access.lowercase()) {
        "network" -> stringResource(Res.string.execution_approval_network)
        "unsandboxed", "off" -> stringResource(Res.string.execution_approval_unsandboxed)
        "outside" -> stringResource(Res.string.execution_approval_outside)
        else -> stringResource(Res.string.ar_execution_approval_unknown_access, request.access)
    }

    ArSurface(modifier.fillMaxWidth(), color = colors.bgSurfaceStrong) {
        ArEventCard(
            headerTag = "ar-exec-approval-header",
            bodyTag = "ar-exec-approval-body",
            leading = {
                Icon(
                    FeatherIcons.Shield,
                    contentDescription = null,
                    tint = colors.accentStrong,
                    modifier = Modifier.size(14.dp),
                )
            },
            title = {
                Text(
                    stringResource(Res.string.execution_approval_title),
                    fontSize = ArType.Body,
                    fontWeight = FontWeight.Medium,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(6.dp))
                ArBadge(
                    text = stringResource(status),
                    color = if (decision == null) colors.accentTint else colors.bgSubtle,
                    textColor = if (decision == null) colors.accentStrong else colors.textSecondary,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    stringResource(Res.string.ar_execution_approval_tool, request.toolName),
                    fontSize = ArType.Caption,
                    color = colors.textSecondary,
                    maxLines = 1,
                )
            },
            actions = {
                if (decision == null) {
                    ArButton(
                        onClick = { onDecision(false) },
                        text = stringResource(Res.string.execution_approval_deny),
                        variant = ArButtonVariant.GHOST,
                        enabled = !submitting,
                    )
                    ArButton(
                        onClick = { onDecision(true) },
                        text = stringResource(Res.string.execution_approval_allow_once),
                        enabled = !submitting,
                    )
                }
            },
            body = {
                Text(scope, color = colors.textSecondary, style = MaterialTheme.typography.bodySmall.copy(fontSize = ArType.Footnote))
                request.reason?.takeIf(String::isNotBlank)?.let {
                    Text(
                        stringResource(Res.string.ar_execution_approval_reason, it),
                        color = colors.textSecondary,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = ArType.Footnote),
                    )
                }
                ArExecutionApprovalDetails(request)
                if (decision == null && failed && !submitting) {
                    Text(
                        stringResource(Res.string.ar_execution_approval_failed),
                        color = colors.red,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = ArType.Footnote),
                    )
                }
            },
        )
    }
}

@Composable
private fun ArExecutionApprovalDetails(request: ExecutionApprovalRequest) {
    val command = request.command?.takeIf(String::isNotBlank)
    val cwd = request.cwd?.takeIf(String::isNotBlank)
    if (command == null && request.paths.isEmpty() && cwd == null) return

    val colors = LocalArColors.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(ArDimens.RadiusMd))
            .background(colors.bgSubtle)
            .padding(ArDimens.SpacingMd)
    ) {
        SelectionContainer {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(ArDimens.SpacingXs),
            ) {
                val labelStyle = MaterialTheme.typography.labelMedium
                val codeStyle = MaterialTheme.typography.bodySmall.copy(
                    fontSize = ArType.Footnote,
                    fontFamily = FontFamily.Monospace,
                )
                if (command != null) {
                    Text(stringResource(Res.string.ar_execution_approval_command), color = colors.textSecondary, style = labelStyle)
                    Text(command, color = colors.textPrimary, style = codeStyle)
                }
                if (request.paths.isNotEmpty()) {
                    Text(stringResource(Res.string.ar_execution_approval_paths), color = colors.textSecondary, style = labelStyle)
                    request.paths.forEach { path -> Text(path, color = colors.textPrimary, style = codeStyle) }
                }
                if (cwd != null) {
                    Text(stringResource(Res.string.execution_approval_cwd, cwd), color = colors.textSecondary, style = codeStyle)
                }
            }
        }
    }
}
