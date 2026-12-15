package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import compose.icons.FeatherIcons
import compose.icons.feathericons.X
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_plan_detail_completed_empty
import mederi.app.shared.generated.resources.ar_plan_detail_completed_title
import mederi.app.shared.generated.resources.ar_plan_detail_load_failed
import mederi.app.shared.generated.resources.ar_plan_detail_loading
import mederi.app.shared.generated.resources.ar_plan_detail_open_full
import mederi.app.shared.generated.resources.ar_plan_detail_version
import mederi.app.shared.generated.resources.ar_plan_detail_view_report
import mederi.app.shared.generated.resources.close
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.mvi.ArPlanDetailUi
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors

/**
 * 计划详情弹窗：像员工给老板的工作汇报——一句话说明完成到哪、已完成清单。
 * 不展示 JSON / 命令 / 机器字段名；2026-12-12 用户终裁：签认退役，人工验收归看板，
 * 弹窗只读汇报 + 查看计划全文，不再提供计划层签认入口。
 * 「查看汇报」用同一计划的 sessionId 打开统一阅读外壳的验收汇报（模态）。
 */
@Composable
internal fun ArPlanDetailDialog(
    detail: ArPlanDetailUi,
    onClose: () -> Unit,
    onOpenFull: () -> Unit,
    onOpenReport: () -> Unit = {},
) {
    val colors = LocalArColors.current

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        BoxWithConstraints(
            Modifier.fillMaxSize().padding(ArDimens.SpacingLg),
            contentAlignment = Alignment.Center,
        ) {
            val dialogMaxHeight = maxHeight
            ArSurface(
                Modifier
                    .widthIn(max = ArDimens.ContentMaxWidth)
                    .fillMaxWidth()
                    .heightIn(max = dialogMaxHeight)
                    .testTag("ar-plan-detail-dialog"),
                shape = RoundedCornerShape(ArDimens.RadiusModal),
                color = colors.bgSurfaceStrong,
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(ArDimens.SpacingLg),
                    verticalArrangement = Arrangement.spacedBy(ArDimens.SpacingMd),
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm),
                    ) {
                        Text(
                            detail.title.ifBlank { stringResource(Res.string.ar_plan_detail_load_failed) },
                            Modifier.weight(1f),
                            color = colors.textPrimary,
                            fontSize = 16.sp,
                            maxLines = 2,
                        )
                        Text(
                            stringResource(Res.string.ar_plan_detail_version, detail.version),
                            color = colors.textMuted,
                            fontSize = 11.sp,
                        )
                        ArIconButton(
                            icon = FeatherIcons.X,
                            onClick = onClose,
                            contentDescription = stringResource(Res.string.close),
                        )
                    }
                    HorizontalDivider(thickness = ArDimens.BorderThin, color = colors.borderSubtle)
                    when {
                        detail.loading -> Text(
                            stringResource(Res.string.ar_plan_detail_loading),
                            color = colors.textSecondary,
                            fontSize = 12.sp,
                        )
                        detail.loadError != null -> Text(
                            detail.loadError!!,
                            color = colors.red,
                            fontSize = 12.sp,
                            modifier = Modifier.testTag("ar-plan-detail-load-error"),
                        )
                        else -> Column(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(max = (dialogMaxHeight - 180.dp).coerceAtLeast(80.dp))
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(ArDimens.SpacingMd),
                        ) {
                            Text(
                                detail.summaryLine,
                                color = colors.accentStrong,
                                fontSize = 13.sp,
                                modifier = Modifier.testTag("ar-plan-detail-summary"),
                            )
                            SectionTitle(stringResource(Res.string.ar_plan_detail_completed_title), colors.textSecondary)
                            if (detail.completedLines.isEmpty()) {
                                EmptyLine(stringResource(Res.string.ar_plan_detail_completed_empty), colors.textMuted)
                            } else {
                                detail.completedLines.forEach { line ->
                                    Text("• $line", color = colors.textPrimary, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ArButton(
                            onClick = onOpenReport,
                            enabled = !detail.loading && detail.loadError == null && detail.sessionId.isNotBlank(),
                            variant = ArButtonVariant.OUTLINE,
                            text = stringResource(Res.string.ar_plan_detail_view_report),
                            modifier = Modifier.testTag("ar-plan-detail-view-report"),
                        )
                        Spacer(Modifier.width(8.dp))
                        ArButton(
                            onClick = onOpenFull,
                            enabled = !detail.loading && detail.loadError == null && detail.sessionId.isNotBlank(),
                            variant = ArButtonVariant.GHOST,
                            text = stringResource(Res.string.ar_plan_detail_open_full),
                            modifier = Modifier.testTag("ar-plan-detail-open-full"),
                        )
                        Spacer(Modifier.width(8.dp))
                        ArButton(
                            onClick = onClose,
                            variant = ArButtonVariant.OUTLINE,
                            text = stringResource(Res.string.close),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String, color: androidx.compose.ui.graphics.Color) {
    Text(text, color = color, fontSize = 12.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
}

@Composable
private fun EmptyLine(text: String, color: androidx.compose.ui.graphics.Color) {
    Text(text, color = color, fontSize = 11.sp)
}
