package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import compose.icons.FeatherIcons
import compose.icons.feathericons.Cpu
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_subagent_dispatch_hint
import mederi.app.shared.generated.resources.subagent_strip_dispatched_many
import mederi.app.shared.generated.resources.subagent_strip_dispatched_one
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.ArAgentDispatchItem
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors
import xyz.mederi.ui.components.hasSpecificRole

@Composable
internal fun ArSubagentDispatchCard(
    agents: List<ArAgentDispatchItem>,
    modifier: Modifier = Modifier,
    /** 当前仍处于运行中的子代理 id 集（会话 `agentJobs` 派生）；命中卡内任一条目时轮廓转光。 */
    runningAgentIds: Set<String> = emptySet(),
    reducedMotion: Boolean = false,
    onOpenAgent: (String) -> Unit = {},
) {
    if (agents.isEmpty()) return
    val colors = LocalArColors.current
    val shape = RoundedCornerShape(ArDimens.RadiusLg)
    val anyRunning = agents.any { it.id in runningAgentIds }
    val title = if (agents.size == 1) {
        stringResource(Res.string.subagent_strip_dispatched_one)
    } else {
        stringResource(Res.string.subagent_strip_dispatched_many, agents.size)
    }

    ArSurface(
        modifier
            .fillMaxWidth()
            .arBorderBeam(
                enabled = anyRunning,
                shape = shape,
                primaryColor = colors.accent,
                secondaryColor = colors.accentStrong,
                reducedMotion = reducedMotion,
            ),
        shape = shape,
        color = colors.bgSurface,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(ArDimens.SpacingMd),
            verticalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(FeatherIcons.Cpu, null, Modifier.size(ArDimens.SpacingLg), tint = colors.accentStrong)
                Text(
                    title,
                    modifier = Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.textPrimary,
                )
            }
            Column(
                modifier = Modifier.padding(start = ArDimens.SpacingXxl),
                verticalArrangement = Arrangement.spacedBy(ArDimens.SpacingXs),
            ) {
                agents.forEach { agent ->
                    key(agent.id) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(ArDimens.RadiusXs))
                                .clickable { onOpenAgent(agent.id) },
                            horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                agent.name,
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textPrimary,
                            )
                            if (hasSpecificRole(agent.role)) ArSubagentMetadata(arSubagentRoleLabel(agent.role))
                        }
                    }
                }
                ArSubagentMetadata(stringResource(Res.string.ar_subagent_dispatch_hint))
            }
        }
    }
}
