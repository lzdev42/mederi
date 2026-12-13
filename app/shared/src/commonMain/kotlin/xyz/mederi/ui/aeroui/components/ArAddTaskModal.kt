package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.X
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_board_add_requirement
import mederi.app.shared.generated.resources.ar_common_cancel
import mederi.app.shared.generated.resources.ar_common_close
import mederi.app.shared.generated.resources.ar_popup_requirement_eyebrow
import mederi.app.shared.generated.resources.ar_popup_requirement_summary_hint
import mederi.app.shared.generated.resources.ar_popup_requirement_title
import mederi.app.shared.generated.resources.ar_popup_requirement_title_hint
import mederi.app.shared.generated.resources.ar_task_drawer_detail_hint_bug
import mederi.app.shared.generated.resources.ar_task_drawer_detail_hint_requirement
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.ArRequirementStatus
import xyz.mederi.ui.aeroui.ArRequirementType
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors

/**
 * 快速记录需求模态弹窗
 *
 * 表单字段：类型（需求 / 缺陷）+ 标题（必填）+ 一句话摘要（可选）+ 长文详情（占位随类型切换）。
 * 提交后清空表单；关闭（isOpen=false）时 compose 销毁子树亦会重置状态。
 */
@Composable
fun ArAddTaskModal(
    isOpen: Boolean,
    onConfirm: (type: ArRequirementType, title: String, summary: String, detail: String, status: ArRequirementStatus) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalArColors.current
    if (!isOpen) return

    var type by remember { mutableStateOf(ArRequirementType.REQUIREMENT) }
    var title by remember { mutableStateOf("") }
    var summary by remember { mutableStateOf("") }
    var detail by remember { mutableStateOf("") }
    val status = ArRequirementStatus.BACKLOG

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.bgBase.copy(alpha = 0.72f))
            .clickable(onClick = onClose),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = 440.dp)
                .fillMaxWidth(0.9f)
                .clip(RoundedCornerShape(ArDimens.RadiusModal))
                .background(colors.bgSurfaceStrong)
                .border(ArDimens.BorderThin, colors.borderStrong, RoundedCornerShape(ArDimens.RadiusModal))
                .clickable(enabled = false) {}
                .padding(ArDimens.SpacingXxl)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(Res.string.ar_popup_requirement_eyebrow),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textMuted,
                        letterSpacing = 1.sp
                    )
                    ArIconButton(
                        icon = FeatherIcons.X,
                        onClick = onClose,
                        contentDescription = stringResource(Res.string.ar_common_close),
                        size = 26.dp
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                Text(
                    text = stringResource(Res.string.ar_popup_requirement_title),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary
                )

                Spacer(modifier = Modifier.height(14.dp))

                // 类型切换（需求 / 缺陷），两列等宽
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ArRequirementType.values().forEach { item ->
                        val isCurrent = type == item
                        val isBug = item == ArRequirementType.BUG
                        val selectedBg = if (isBug) colors.redTint else colors.accentTint
                        val selectedInk = if (isBug) colors.red else colors.accentStrong
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (isCurrent) selectedBg else colors.bgSubtle)
                                .border(
                                    1.dp,
                                    if (isCurrent) selectedInk else colors.borderSubtle,
                                    RoundedCornerShape(8.dp)
                                )
                                .clickable { type = item }
                                .padding(vertical = 7.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = item.localizedLabel(),
                                fontSize = 11.sp,
                                fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (isCurrent) selectedInk else colors.textMuted
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // 标题（必填；确认按钮在空白时禁用）
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    placeholder = { Text(stringResource(Res.string.ar_popup_requirement_title_hint), fontSize = 12.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = colors.accent,
                        unfocusedBorderColor = colors.borderSubtle
                    )
                )

                Spacer(modifier = Modifier.height(10.dp))

                // 一句话摘要（可选）
                OutlinedTextField(
                    value = summary,
                    onValueChange = { summary = it },
                    placeholder = { Text(stringResource(Res.string.ar_popup_requirement_summary_hint), fontSize = 12.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = colors.accent,
                        unfocusedBorderColor = colors.borderSubtle
                    )
                )

                Spacer(modifier = Modifier.height(10.dp))

                // 长文详情（占位随类型切换：需求逻辑 vs 缺陷症状+复现步骤）
                OutlinedTextField(
                    value = detail,
                    onValueChange = { detail = it },
                    placeholder = {
                        Text(
                            stringResource(
                                if (type == ArRequirementType.BUG) Res.string.ar_task_drawer_detail_hint_bug
                                else Res.string.ar_task_drawer_detail_hint_requirement
                            ),
                            fontSize = 12.sp
                        )
                    },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = colors.accent,
                        unfocusedBorderColor = colors.borderSubtle
                    )
                )

                Spacer(modifier = Modifier.height(16.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ArButton(
                        text = stringResource(Res.string.ar_common_cancel),
                        variant = ArButtonVariant.GHOST,
                        onClick = onClose
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    ArButton(
                        text = stringResource(Res.string.ar_board_add_requirement),
                        variant = ArButtonVariant.PRIMARY,
                        enabled = title.isNotBlank(),
                        onClick = {
                            onConfirm(type, title, summary, detail, status)
                            // 提交后显式清空表单（关闭时 compose 销毁子树亦会重置）
                            type = ArRequirementType.REQUIREMENT
                            title = ""
                            summary = ""
                            detail = ""
                            onClose()
                        }
                    )
                }
            }
        }
    }
}
