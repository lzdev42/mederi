package xyz.mederi.ui.aeroui.board

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.MessageSquare
import compose.icons.feathericons.Trash2
import compose.icons.feathericons.X
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_task_drawer_change_status
import mederi.app.shared.generated.resources.ar_task_drawer_delete
import mederi.app.shared.generated.resources.ar_task_drawer_desc_placeholder
import mederi.app.shared.generated.resources.ar_task_drawer_eyebrow
import mederi.app.shared.generated.resources.ar_task_drawer_session
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.ArRequirementItem
import xyz.mederi.ui.aeroui.ArRequirementStatus
import xyz.mederi.ui.aeroui.components.ArBadge
import xyz.mederi.ui.aeroui.components.ArButton
import xyz.mederi.ui.aeroui.components.ArButtonVariant
import xyz.mederi.ui.aeroui.components.ArIconButton
import xyz.mederi.ui.aeroui.components.ArRequirementStatusDot
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors

/**
 * Aero UI 需求详情抽屉面板（完全对齐 mederi.html 原型 taskDrawer）
 */
@Composable
fun ArTaskDrawer(
    requirement: ArRequirementItem?,
    onClose: () -> Unit,
    onUpdateRequirement: ((ArRequirementItem) -> Unit)? = null,
    onDeleteRequirement: ((String) -> Unit)? = null,
    onStatusChange: ((ArRequirementStatus) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val colors = LocalArColors.current

    if (requirement == null) return

    var currentTitle by remember(requirement) { mutableStateOf(requirement.title) }
    var currentDesc by remember(requirement) { mutableStateOf(requirement.description) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.bgBase.copy(alpha = 0.5f))
            .clickable(onClick = onClose),
        contentAlignment = Alignment.CenterEnd
    ) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .width(ArDimens.TaskDrawerWidth)
                .background(colors.bgSurfaceStrong)
                .border(
                    width = ArDimens.BorderThin,
                    color = colors.borderStrong,
                    shape = RoundedCornerShape(ArDimens.RadiusLg, 0.dp, 0.dp, ArDimens.RadiusLg)
                )
                .clickable(enabled = false) {}
                .padding(ArDimens.SpacingXl)
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = if (onDeleteRequirement != null) 48.dp else 0.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                // 抽屉顶栏
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(Res.string.ar_task_drawer_eyebrow),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textMuted,
                        letterSpacing = 1.sp
                    )

                    ArIconButton(
                        icon = FeatherIcons.X,
                        onClick = onClose,
                        size = 26.dp
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))

                // 状态徽标与分类
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ArBadge(text = requirement.category)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(start = 4.dp)
                    ) {
                        ArRequirementStatusDot(status = requirement.status)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = requirement.status.label,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.textPrimary
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // 需求标题编辑
                OutlinedTextField(
                    value = currentTitle,
                    onValueChange = {
                        currentTitle = it
                        onUpdateRequirement?.invoke(requirement.copy(title = it))
                    },
                    textStyle = TextStyle(
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary
                    ),
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = colors.accent,
                        unfocusedBorderColor = colors.borderSubtle
                    )
                )

                Spacer(modifier = Modifier.height(10.dp))

                // 详细描述编辑
                OutlinedTextField(
                    value = currentDesc,
                    onValueChange = {
                        currentDesc = it
                        onUpdateRequirement?.invoke(requirement.copy(description = it))
                    },
                    textStyle = TextStyle(
                        fontSize = 12.sp,
                        color = colors.textSecondary,
                        lineHeight = 18.sp
                    ),
                    placeholder = { Text(stringResource(Res.string.ar_task_drawer_desc_placeholder), fontSize = 12.sp) },
                    minLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = colors.accent,
                        unfocusedBorderColor = colors.borderSubtle
                    )
                )

                Spacer(modifier = Modifier.height(16.dp))
                HorizontalDivider(thickness = ArDimens.BorderThin, color = colors.borderSubtle)
                Spacer(modifier = Modifier.height(14.dp))

                // 更改状态单选行
                Text(
                    text = stringResource(Res.string.ar_task_drawer_change_status),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textMuted,
                    letterSpacing = 0.5.sp
                )

                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ArRequirementStatus.values().forEach { status ->
                        val isCurrent = requirement.status == status
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (isCurrent) colors.accentTint else colors.bgSubtle)
                                .border(
                                    1.dp,
                                    if (isCurrent) colors.accentStrong else colors.borderSubtle,
                                    RoundedCornerShape(8.dp)
                                )
                                .clickable {
                                    onStatusChange?.invoke(status)
                                    onUpdateRequirement?.invoke(requirement.copy(status = status))
                                }
                                .padding(vertical = 7.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = status.label,
                                fontSize = 10.5.sp,
                                fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (isCurrent) colors.accentStrong else colors.textMuted
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                // 关联会话
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(colors.bgSubtle)
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = FeatherIcons.MessageSquare,
                        contentDescription = null,
                        tint = colors.accentStrong,
                        modifier = Modifier.size(13.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(
                            text = stringResource(Res.string.ar_task_drawer_session),
                            fontSize = 9.sp,
                            color = colors.textMuted
                        )
                        Text(
                            text = requirement.sessionTitle,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.textPrimary
                        )
                    }
                }
                }

                // 底部操作：删除需求（Box 叠层底部右锚定，不用 Spacer(weight(1f)) 硬推）
                if (onDeleteRequirement != null) {
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        ArButton(
                            text = stringResource(Res.string.ar_task_drawer_delete),
                            variant = ArButtonVariant.GHOST,
                            leadingIcon = FeatherIcons.Trash2,
                            onClick = {
                                onDeleteRequirement(requirement.id)
                                onClose()
                            }
                        )
                    }
                }
            }
        }
    }
}
