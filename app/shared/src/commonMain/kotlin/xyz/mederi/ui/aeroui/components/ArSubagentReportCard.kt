package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import compose.icons.FeatherIcons
import compose.icons.feathericons.CheckCircle
import compose.icons.feathericons.ChevronDown
import compose.icons.feathericons.ChevronUp
import compose.icons.feathericons.Clock
import compose.icons.feathericons.MinusCircle
import compose.icons.feathericons.XCircle
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_subagent_report_tokens
import mederi.app.shared.generated.resources.subagentui_briefing
import mederi.app.shared.generated.resources.subagentui_status_completed
import mederi.app.shared.generated.resources.subagentui_status_error
import mederi.app.shared.generated.resources.subagentui_status_running
import mederi.app.shared.generated.resources.subagentui_status_stopped
import mederi.app.shared.generated.resources.worktrace_collapse
import mederi.app.shared.generated.resources.worktrace_duration
import mederi.app.shared.generated.resources.worktrace_expand
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.ArAgentJob
import xyz.mederi.ui.aeroui.ArAgentStatus
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors
import xyz.mederi.ui.components.hasSpecificRole

@OptIn(ExperimentalLayoutApi::class)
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
    // 子代理汇报正文默认收起：点「展开」才看，避免汇报直接占满对话流。
    var showsFeedback by remember(agent.id) { mutableStateOf(false) }

    ArSurface(modifier.fillMaxWidth(), color = colors.bgSurface, onClick = onOpenAgent) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(ArDimens.SpacingMd),
            verticalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(icon, null, Modifier.size(ArDimens.SpacingLg), tint = statusColor)
                Text(
                    agent.name,
                    modifier = Modifier.weight(1f).semantics { heading() },
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.textPrimary,
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm),
                verticalArrangement = Arrangement.spacedBy(ArDimens.SpacingXs),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                ArBadge(
                    text = stringResource(statusRes),
                    color = colors.bgSubtle,
                    textColor = statusColor,
                )
                if (hasSpecificRole(agent.role)) ArSubagentMetadata(arSubagentRoleLabel(agent.role))
                if (duration != null) ArSubagentMetadata(stringResource(Res.string.worktrace_duration, duration))
                if (tokens != null) ArSubagentMetadata(stringResource(Res.string.ar_subagent_report_tokens, tokens))
            }
            if (summary.isNotEmpty() && showsFeedback) {
                Text(summary, style = MaterialTheme.typography.bodySmall, color = colors.textPrimary)
            }
            if (summary.isNotEmpty() || briefing != null) {
                ArButton(
                    onClick = { showsFeedback = !showsFeedback },
                    variant = ArButtonVariant.GHOST,
                    leadingIcon = if (showsFeedback) FeatherIcons.ChevronUp else FeatherIcons.ChevronDown,
                    text = stringResource(if (showsFeedback) Res.string.worktrace_collapse else Res.string.worktrace_expand),
                )
            }
            if (showsFeedback && briefing != null) {
                    Text(
                        stringResource(Res.string.subagentui_briefing, briefing),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
            }
        }
    }
}

private fun String.reportMetricOrNull(): String? =
    trim().takeIf { it.any(Char::isDigit) && !it.startsWith('-') && !it.startsWith('−') }
