package xyz.mederi.ui.aeroui.workspace

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_overview_plans_count
import mederi.app.shared.generated.resources.ar_overview_plans_title
import mederi.app.shared.generated.resources.ar_overview_view_plan
import mederi.app.shared.generated.resources.ar_overview_view_report
import mederi.app.shared.generated.resources.ar_overview_view_spec
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.ArPlanOverviewItem
import xyz.mederi.ui.aeroui.components.ArAccordionRow
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors

@Composable
internal fun ArOverviewPlans(
    sessionId: String?,
    plans: List<ArPlanOverviewItem>,
    isExpanded: Boolean,
    onToggle: () -> Unit,
    onOpenPlan: (ArPlanOverviewItem) -> Unit = {},
    onOpenSpec: (ArPlanOverviewItem, Int, String) -> Unit = { _, _, _ -> },
    onOpenReport: (ArPlanOverviewItem) -> Unit = {},
) {
    val colors = LocalArColors.current
    val newestFirst = remember(plans) { plans.sortedByDescending { it.createdAt } }
    var expandedPlanIds by rememberSaveable(sessionId) { mutableStateOf(emptyList<String>()) }
    ArAccordionRow(
        title = stringResource(Res.string.ar_overview_plans_title),
        isExpanded = isExpanded,
        onToggle = onToggle,
        summaryContent = {
            Text(
                text = stringResource(Res.string.ar_overview_plans_count, plans.size),
                fontSize = 10.5.sp,
                color = colors.textSecondary,
            )
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm)) {
            newestFirst.forEach { plan ->
                key(plan.id) {
                    val planExpanded = plan.id in expandedPlanIds
                    ArAccordionRow(
                        title = plan.title,
                        isExpanded = planExpanded,
                        onToggle = {
                            expandedPlanIds = if (planExpanded) {
                                expandedPlanIds - plan.id
                            } else {
                                expandedPlanIds + plan.id
                            }
                        },
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(ArDimens.SpacingXs)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = stringResource(Res.string.ar_overview_view_plan),
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = colors.accentStrong,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(colors.accentTint)
                                        .clickable { onOpenPlan(plan) }
                                        .padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                                if (!plan.status.equals("pending", ignoreCase = true)) {
                                    Text(
                                        text = stringResource(Res.string.ar_overview_view_report),
                                        fontSize = 9.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = colors.textPrimary,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(colors.bgHover)
                                            .clickable { onOpenReport(plan) }
                                            .padding(horizontal = 6.dp, vertical = 2.dp),
                                    )
                                }
                            }
                            plan.subtasks.forEach { subtask ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingXs),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(5.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (subtask.status == "completed") colors.dotDone else colors.dotIdle,
                                            ),
                                    )
                                    Text(
                                        text = "${subtask.index + 1}. ${subtask.name}",
                                        fontSize = 10.5.sp,
                                        color = colors.textSecondary,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (subtask.hasSpec) {
                                        Spacer(Modifier.size(4.dp))
                                        Text(
                                            text = stringResource(Res.string.ar_overview_view_spec),
                                            fontSize = 9.sp,
                                            color = colors.accentStrong,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(4.dp))
                                                .background(colors.bgHover)
                                                .clickable { onOpenSpec(plan, subtask.index, subtask.name) }
                                                .padding(horizontal = 5.dp, vertical = 1.dp),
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
}
