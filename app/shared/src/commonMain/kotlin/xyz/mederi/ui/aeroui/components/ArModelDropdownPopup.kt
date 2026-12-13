package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.Check
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_popup_select_model
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.core.contract.models.ModelOption
import xyz.mederi.ui.aeroui.theme.LocalArColors

/**
 * 模型选择气泡（按供应商分组）
 *
 * 启用模型按 [ModelOption.provider]（供应商 ID）分组渲染（首现顺序保留，LinkedHashMap groupBy）：
 * 每组头部显示名经 [providerNames] 按 ID 映射（真路径 provider 为 ID、Fake 为名字，映射不到回落分组键本身）；
 * 组头 = 供应商名 + 模型数；组间 1dp 分隔线；组内为模型行（名称 + 选中 Check）。
 * models 为空时组列表自然为空，仅保留顶部「选择模型」标题（无演示假数据）。
 */
@Composable
fun ArModelDropdownPopup(
    isOpen: Boolean,
    currentModel: String,
    onSelectModel: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    models: List<ModelOption> = emptyList(),
    /** 供应商 ID → 显示名映射（由上层 providers 现推；缺失时回落分组键本身，与老 UI ModelPickerList 同口径）。 */
    providerNames: Map<String, String> = emptyMap(),
) {
    val colors = LocalArColors.current

    val groups = models.filter { it.isEnabled }.groupBy { it.provider }

    DropdownMenu(
        expanded = isOpen,
        onDismissRequest = onClose,
        offset = DpOffset(0.dp, 6.dp),
        modifier = modifier
            .widthIn(min = 200.dp, max = 280.dp)
            .background(colors.bgSurfaceStrong),
        shape = RoundedCornerShape(12.dp),
        containerColor = colors.bgSurfaceStrong,
        tonalElevation = 0.dp,
        shadowElevation = 8.dp,
        border = BorderStroke(1.dp, colors.borderStrong)
    ) {
        Text(
            text = stringResource(Res.string.ar_popup_select_model),
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            color = colors.textMuted,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp)
                .padding(top = 0.dp, bottom = 2.dp)
        )
        groups.entries.forEachIndexed { index, (providerId, groupModels) ->
            if (index > 0) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .height(1.dp)
                        .background(colors.borderSubtle),
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    .padding(top = 6.dp, bottom = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = providerNames[providerId] ?: providerId,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = groupModels.size.toString(),
                    fontSize = 9.5.sp,
                    color = colors.textMuted.copy(alpha = 0.6f),
                )
            }
            groupModels.forEach { model ->
                val isSelected = model.id == currentModel ||
                    model.providerModelId == currentModel ||
                    model.name == currentModel
                ArMenuItem(
                    isSelected = isSelected,
                    onClick = {
                        onClose()
                        onSelectModel(model.id)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = model.name,
                            fontSize = 11.5.sp,
                            color = colors.textPrimary,
                        )
                    }
                    if (isSelected) {
                        Icon(
                            imageVector = FeatherIcons.Check,
                            contentDescription = null,
                            tint = colors.accentStrong,
                            modifier = Modifier.size(12.dp)
                        )
                    }
                }
            }
        }
    }
}
