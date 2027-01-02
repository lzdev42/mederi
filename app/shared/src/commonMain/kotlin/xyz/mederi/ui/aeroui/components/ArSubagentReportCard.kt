package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.ArrowUpRight
import compose.icons.feathericons.CheckCircle
import compose.icons.feathericons.Clock
import compose.icons.feathericons.MinusCircle
import compose.icons.feathericons.XCircle
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_subagent_open_panel
import mederi.app.shared.generated.resources.ar_subagent_report_tokens
import mederi.app.shared.generated.resources.subagentui_briefing
import mederi.app.shared.generated.resources.subagentui_status_completed
import mederi.app.shared.generated.resources.subagentui_status_error
import mederi.app.shared.generated.resources.subagentui_status_running
import mederi.app.shared.generated.resources.subagentui_status_stopped
import mederi.app.shared.generated.resources.worktrace_duration
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.ArAgentJob
import xyz.mederi.ui.aeroui.ArAgentStatus
import xyz.mederi.ui.aeroui.theme.ArControlSize
import xyz.mederi.ui.aeroui.theme.ArType
import xyz.mederi.ui.aeroui.theme.LocalArColors
import xyz.mederi.ui.common.hasSpecificRole

@Composable
internal fun ArSubagentReportCard(
    agent: ArAgentJob,
    modifier: Modifier = Modifier,
    onOpenAgent: () -> Unit = {},
) {
    val colors = LocalArColors.current
    val (statusRes, icon, statusColor) = when (agent.status) {
        ArAgentStatus.SUCCESS -> Triple(Res.string.subagentui_status_completed, FeatherIcons.CheckCircle, colors.accentStrong)
        ArAgentStatus.FAILED -> Triple(Res.string.subagentui_status_error, FeatherIcons.XCircle, colors.red)
        ArAgentStatus.CANCELLED -> Triple(Res.string.subagentui_status_stopped, FeatherIcons.MinusCircle, colors.textSecondary)
        ArAgentStatus.RUNNING -> Triple(Res.string.subagentui_status_running, FeatherIcons.Clock, colors.textSecondary)
    }
    val duration = agent.durationText.reportMetricOrNull()
    val tokens = agent.tokensUsed.reportMetricOrNull()
    val summary = agent.resultSummary.trim().ifEmpty {
        if (agent.status == ArAgentStatus.FAILED || agent.status == ArAgentStatus.CANCELLED) agent.description.trim() else ""
    }
    val briefing = agent.description.trim().takeIf { it.isNotEmpty() && it != summary }

    ArSurface(modifier.fillMaxWidth(), color = colors.bgSurface) {
        ArEventCard(
            headerTag = "ar-report-header",
            bodyTag = "ar-report-body",
            leading = { Icon(icon, null, Modifier.size(14.dp), tint = statusColor) },
            title = {
                Text(
                    agent.name,
                    fontSize = ArType.Body,
                    fontWeight = FontWeight.Medium,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false).semantics { heading() },
                )
                Spacer(Modifier.width(6.dp))
                ArBadge(text = stringResource(statusRes), color = colors.bgSubtle, textColor = statusColor)
                if (hasSpecificRole(agent.role)) {
                    Spacer(Modifier.width(6.dp))
                    ArSubagentMetadata(arSubagentRoleLabel(agent.role))
                }
                if (duration != null) {
                    Spacer(Modifier.width(6.dp))
                    ArSubagentMetadata(stringResource(Res.string.worktrace_duration, duration))
                }
                if (tokens != null) {
                    Spacer(Modifier.width(6.dp))
                    ArSubagentMetadata(stringResource(Res.string.ar_subagent_report_tokens, tokens))
                }
            },
            actions = {
                ArIconButton(
                    icon = FeatherIcons.ArrowUpRight,
                    onClick = onOpenAgent,
                    contentDescription = stringResource(Res.string.ar_subagent_open_panel),
                    modifier = Modifier.testTag("ar-subagent-report-open"),
                    size = ArControlSize.S,
                )
            },
            body = {
                if (summary.isNotEmpty()) {
                    Text(
                        summary,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontSize = ArType.Prose,
                            lineHeight = ArType.ProseLineHeight,
                        ),
                        color = colors.textPrimary,
                    )
                }
                if (briefing != null) {
                    Text(
                        stringResource(Res.string.subagentui_briefing, briefing),
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = ArType.Footnote),
                        color = colors.textSecondary,
                    )
                }
            },
        )
    }
}

private fun String.reportMetricOrNull(): String? =
    trim().takeIf { it.any(Char::isDigit) && !it.startsWith('-') && !it.startsWith('−') }
