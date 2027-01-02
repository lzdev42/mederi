package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.File
import compose.icons.feathericons.Slash
import mederi.app.shared.generated.resources.*
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.interaction.ArPlanVoidOutcome
import xyz.mederi.ui.aeroui.theme.ArType
import xyz.mederi.ui.aeroui.theme.LocalArColors
import xyz.mederi.ui.common.WorkspaceLoadingIndicator

/**
 * 会话流中的「作废计划」审批卡。
 *
 * - 待批：展示理由与提示，右侧三动作（查看 / 保留 / 批准作废）；提交中收起动作只留呼吸点；
 * - 已解决（已作废 / 已保留 / 已失效）：收成一行只读，不渲染任何动作按钮。
 *
 * 配色沿用 [xyz.mederi.ui.aeroui.theme.ArColors] 既有令牌：琥珀用于待批徽标与图标，
 * 告警主按钮取 [ArButtonVariant.PRIMARY] 实心变体（ArButton 无独立告警变体，不另造色彩体系）。
 */
@Suppress("UNUSED_PARAMETER")
@Composable
internal fun ArPlanVoidCard(
    planId: String,
    title: String,
    reason: String,
    version: Int,
    outcome: ArPlanVoidOutcome,
    submitting: Boolean,
    failed: Boolean,
    failureReason: String?,
    onView: () -> Unit,
    onDecision: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalArColors.current
    val pending = outcome == ArPlanVoidOutcome.PENDING
    val shortTitle = title.substringBefore("：").ifBlank { stringResource(Res.string.ar_plan_void_title_default) }
    val (titleResource, badgeResource, tailResource, iconTint) = when (outcome) {
        ArPlanVoidOutcome.PENDING -> Quad(
            Res.string.ar_plan_void_pending_title,
            Res.string.ar_plan_void_badge_pending,
            null,
            colors.amber,
        )
        ArPlanVoidOutcome.VOIDED -> Quad(
            Res.string.ar_plan_void_resolved_voided,
            Res.string.ar_plan_void_badge_voided,
            Res.string.ar_plan_void_tail_voided,
            colors.textSecondary,
        )
        ArPlanVoidOutcome.RETAINED -> Quad(
            Res.string.ar_plan_void_resolved_retained,
            Res.string.ar_plan_void_badge_retained,
            Res.string.ar_plan_void_tail_retained,
            colors.textSecondary,
        )
        ArPlanVoidOutcome.EXPIRED -> Quad(
            Res.string.ar_plan_void_resolved_expired,
            Res.string.ar_plan_void_badge_expired,
            Res.string.ar_plan_void_tail_expired,
            colors.textMuted,
        )
    }
    val tail = when {
        tailResource == null -> null
        outcome == ArPlanVoidOutcome.VOIDED -> stringResource(tailResource, shortTitle, reason)
        outcome == ArPlanVoidOutcome.RETAINED -> stringResource(tailResource, shortTitle)
        else -> stringResource(tailResource, shortTitle)
    }

    ArSurface(
        modifier = modifier.fillMaxWidth().testTag("ar-plan-void-card"),
        color = colors.bgSurfaceStrong,
    ) {
        ArEventCard(
            headerTag = "ar-plan-void-header",
            bodyTag = "ar-plan-void-body",
            initiallyExpanded = pending,
            leading = {
                Box(Modifier.size(14.dp), contentAlignment = Alignment.Center) {
                    Icon(FeatherIcons.File, contentDescription = null, tint = iconTint, modifier = Modifier.size(14.dp))
                    Icon(FeatherIcons.Slash, contentDescription = null, tint = iconTint, modifier = Modifier.size(12.dp))
                }
            },
            title = {
                Text(
                    text = stringResource(titleResource, shortTitle),
                    fontSize = ArType.Body,
                    fontWeight = FontWeight.Medium,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(6.dp))
                ArBadge(
                    text = stringResource(badgeResource),
                    color = if (pending) colors.amberTint else colors.bgSubtle,
                    textColor = if (pending) colors.amber else colors.textSecondary,
                )
                if (pending) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(Res.string.ar_plan_void_version, version),
                        fontSize = ArType.Caption,
                        color = colors.textMuted,
                        maxLines = 1,
                    )
                } else if (tail != null) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = tail,
                        fontSize = ArType.Footnote,
                        color = colors.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
            },
            actions = {
                if (pending) {
                    if (submitting) {
                        WorkspaceLoadingIndicator(color = colors.amber, running = true)
                    } else {
                        ArButton(
                            onClick = onView,
                            modifier = Modifier.testTag("ar-plan-void-view"),
                            variant = ArButtonVariant.OUTLINE,
                            text = stringResource(Res.string.ar_plan_void_view),
                        )
                        ArButton(
                            onClick = { onDecision(false) },
                            modifier = Modifier.testTag("ar-plan-void-reject"),
                            variant = ArButtonVariant.GHOST,
                            enabled = !submitting,
                            text = stringResource(Res.string.ar_plan_void_reject),
                        )
                        ArButton(
                            onClick = { onDecision(true) },
                            modifier = Modifier.testTag("ar-plan-void-approve"),
                            variant = ArButtonVariant.PRIMARY,
                            enabled = !submitting,
                            text = stringResource(Res.string.ar_plan_void_approve),
                        )
                    }
                }
            },
            body = {
                if (pending) {
                    Row(verticalAlignment = Alignment.Top) {
                        Text(
                            stringResource(Res.string.ar_plan_void_reason_label),
                            fontSize = ArType.Caption,
                            color = colors.textMuted,
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = reason,
                            fontSize = ArType.Body,
                            color = colors.textPrimary,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Text(
                        text = stringResource(Res.string.ar_plan_void_hint),
                        fontSize = ArType.Footnote,
                        color = colors.textMuted,
                    )
                    if (failed) {
                        Text(
                            text = failureReason?.takeIf { it.isNotBlank() }
                                ?.let { stringResource(Res.string.ar_plan_void_failed_reason, it) }
                                ?: stringResource(Res.string.ar_plan_void_failed_generic),
                            fontSize = ArType.Footnote,
                            color = colors.red,
                        )
                    }
                }
            },
        )
    }
}

private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
